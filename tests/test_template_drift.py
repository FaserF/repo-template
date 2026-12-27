"""Tests for scripts/check_template_drift.py (auto-revert + v6 policy checks)."""

from __future__ import annotations

import json
from pathlib import Path
from unittest import mock

from scripts.check_template_drift import (
    check_and_revert_drift,
    check_policy_drift,
    is_exempt_context,
)
from scripts.fleet_sync.constants import RENOVATE_PRESET


def test_exempt_contexts() -> None:
    assert is_exempt_context("FaserF/repo-template", "FaserF", "main") is True
    assert is_exempt_context("FaserF/ha-openwrt", "renovate[bot]", "main") is True
    assert (
        is_exempt_context(
            "FaserF/ha-openwrt", "FaserF", "renovate/faserf-repo-template"
        )
        is True
    )
    assert is_exempt_context("FaserF/ha-openwrt", "FaserF", "main") is False


def test_detects_and_reverts_template_drift(tmp_path: Path) -> None:
    tpl_root = tmp_path / "tpl"
    (tpl_root / "scripts").mkdir(parents=True)
    (tpl_root / "scripts" / "fleet_template_sync.py").write_text(
        "# mock", encoding="utf-8"
    )

    with mock.patch("scripts.check_template_drift.subprocess.run") as run_mock:
        run_mock.side_effect = [
            mock.Mock(returncode=0, stderr=""),  # fleet_template_sync.py
            mock.Mock(
                returncode=0, stdout=" M .github/workflows/ci.yml\n"
            ),  # git status
            mock.Mock(returncode=0),  # git config name
            mock.Mock(returncode=0),  # git config email
            mock.Mock(returncode=0),  # git add
            mock.Mock(returncode=0),  # git commit
            mock.Mock(returncode=0),  # git push
        ]
        had_drift, changed = check_and_revert_drift(
            repo_root=tmp_path,
            template_root=tpl_root,
            repo_full_name="FaserF/ha-openwrt",
            auto_revert=True,
        )
        assert had_drift is True
        assert changed == [".github/workflows/ci.yml"]
        commit_call = run_mock.call_args_list[5][0][0]
        assert "template_drift/" in commit_call[-1]


def test_check_mode_never_mutates_repo_root(tmp_path: Path) -> None:
    repo = tmp_path / "caller"
    tpl_root = tmp_path / "tpl"
    repo.mkdir()
    (tpl_root / "scripts").mkdir(parents=True)
    marker = repo / "managed.txt"
    marker.write_text("original", encoding="utf-8")
    (tpl_root / "scripts" / "fleet_template_sync.py").write_text(
        "import argparse, pathlib\n"
        "p = argparse.ArgumentParser()\n"
        "p.add_argument('--local', action='store_true')\n"
        "p.add_argument('--repo-path')\n"
        "p.add_argument('--repos')\n"
        "p.add_argument('--apply', action='store_true')\n"
        "a = p.parse_args()\n"
        "pathlib.Path(a.repo_path, 'managed.txt').write_text('mutated', encoding='utf-8')\n",
        encoding="utf-8",
    )
    import subprocess

    orig_run = subprocess.run

    def fake_run(cmd, *args, **kwargs):
        if cmd[:2] == ["git", "-C"] and "status" in cmd:
            return mock.Mock(returncode=0, stdout=" M managed.txt\n")
        return orig_run(cmd, *args, **kwargs)

    with mock.patch("scripts.check_template_drift.subprocess.run", side_effect=fake_run):
        had_drift, changed = check_and_revert_drift(
            repo_root=repo,
            template_root=tpl_root,
            repo_full_name="FaserF/caller",
            auto_revert=False,
        )
    assert had_drift is True
    assert changed == ["managed.txt"]
    assert marker.read_text(encoding="utf-8") == "original"


def test_policy_drift_detects_all_v6_violations(tmp_path: Path) -> None:
    gh = tmp_path / ".github"
    wf = gh / "workflows"
    fe = tmp_path / "frontend"
    wf.mkdir(parents=True)
    fe.mkdir(parents=True)

    # 1. renovate-preset violation: root renovate.json + missing preset
    (tmp_path / "renovate.json").write_text("{}", encoding="utf-8")
    (gh / "renovate.json").write_text(
        json.dumps({"extends": ["config:recommended"]}), encoding="utf-8"
    )

    # 2. no-duplicate-toolchain-deps + 3. faserf-version-floor
    (fe / "package.json").write_text(
        json.dumps(
            {
                "dependencies": {"@faserf/ha-ui": "^5.0.0", "lit": "3.3.3"},
                "devDependencies": {"vite": "8.4.4", "vitest": "5.1.2"},
            }
        ),
        encoding="utf-8",
    )
    (tmp_path / "requirements_test.txt").write_text(
        "pytest==9.0.0\nfaserf-ha-templates @ https://github.com/FaserF/repo-template/releases/download/v2.8.0/faserf_ha_templates-2.8.0-py3-none-any.whl\n",
        encoding="utf-8",
    )
    (gh / "template-sync.json").write_text(
        json.dumps({"template_ref": "v5"}), encoding="utf-8"
    )

    # 4. caller-only-workflows (inline steps not in keep_local_workflows)
    (wf / "custom.yml").write_text(
        "name: Custom\non: push\njobs:\n  build:\n    runs-on: ubuntu-latest\n    steps:\n      - run: echo hi\n",
        encoding="utf-8",
    )

    findings = check_policy_drift(tmp_path)
    checks = {f.check for f in findings}
    assert checks == {
        "renovate-preset",
        "no-duplicate-toolchain-deps",
        "faserf-version-floor",
        "caller-only-workflows",
    }


def test_policy_drift_passes_clean_v6_repo_with_keep_local_workflows(
    tmp_path: Path,
) -> None:
    gh = tmp_path / ".github"
    wf = gh / "workflows"
    fe = tmp_path / "frontend"
    wf.mkdir(parents=True)
    fe.mkdir(parents=True)

    (gh / "repo-config.yml").write_text(
        "type: ha-integration\nkeep_local_workflows:\n  - update_rewe_certs.yml\n",
        encoding="utf-8",
    )
    (gh / "renovate.json").write_text(
        json.dumps({"extends": [RENOVATE_PRESET]}), encoding="utf-8"
    )
    from scripts.fleet_sync.constants import TEMPLATE_MAJOR, TEMPLATE_VERSION

    ver = f"{TEMPLATE_MAJOR}.0.0"
    (gh / "template-sync.json").write_text(
        json.dumps({"template_ref": TEMPLATE_VERSION}), encoding="utf-8"
    )
    (fe / "package.json").write_text(
        json.dumps(
            {
                "dependencies": {"@faserf/ha-ui": f"^{ver}"},
                "devDependencies": {"@faserf/toolchain": f"^{ver}"},
            }
        ),
        encoding="utf-8",
    )
    (tmp_path / "requirements_test.txt").write_text(
        f"faserf-ha-templates[test] @ https://github.com/FaserF/repo-template/releases/download/v{ver}/faserf_ha_templates-{ver}-py3-none-any.whl\n"
        "curl_cffi==0.17.1\n",
        encoding="utf-8",
    )
    (wf / "ci.yml").write_text(
        f"name: CI\non: push\njobs:\n  ci:\n    uses: FaserF/repo-template/.github/workflows/reusable-ci.yml@{TEMPLATE_VERSION}\n",
        encoding="utf-8",
    )
    (wf / "update_rewe_certs.yml").write_text(
        "name: Certs\non: workflow_dispatch\njobs:\n  run:\n    runs-on: ubuntu-latest\n    steps:\n      - run: echo ok\n",
        encoding="utf-8",
    )

    assert check_policy_drift(tmp_path) == []
