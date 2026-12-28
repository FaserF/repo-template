"""Unit tests for v8 workflow optimizations: green-SHA CI reuse, fleet_sweep, deprecated-only sync."""

from __future__ import annotations

import datetime as dt
import io
import json
from pathlib import Path
from unittest.mock import patch

from scripts import fleet_sweep, release_packaging
from scripts.fleet_sync.callers_bots import (
    get_caller_workflow_close_fixed_issues,
    get_caller_workflow_maintenance,
    get_caller_workflow_pr_automation,
    get_caller_workflow_security_scanner,
)
from scripts.fleet_sync.callers_ci import (
    get_caller_workflow_codeql,
    get_caller_workflow_ha_config_test,
    get_caller_workflow_scheduled_beta,
)
from scripts.fleet_sync.sync_apply import apply_sync_to_clone

REPO_ROOT = Path(__file__).resolve().parents[1]


def test_load_active_repos_skips_excluded_ignored_deprecated_and_forks(
    tmp_path: Path,
) -> None:
    manifest = tmp_path / "fleet.yml"
    manifest.write_text(
        "owner: FaserF\n"
        "exclude:\n  - repo-template\n"
        "ignored:\n  - name: SwitchCraft\n    reason: ignored\n"
        "repos:\n"
        "  - name: ha-openwrt\n"
        "  - name: ha-aldi\n    deprecated: true\n"
        "  - name: hass-valetudo\n    fork: true\n"
        "  - name: SwitchCraft\n"
        "  - name: repo-template\n",
        encoding="utf-8",
    )
    assert fleet_sweep.load_active_repos(manifest) == ["FaserF/ha-openwrt"]


def test_resolve_plan_reuses_green_ci_for_exact_sha(
    tmp_path: Path, monkeypatch
) -> None:
    out_file = tmp_path / "gh_output.txt"
    monkeypatch.setenv("GITHUB_OUTPUT", str(out_file))
    monkeypatch.setenv("IN_CHANNEL", "stable")
    monkeypatch.setenv("IN_TAG", "v1.2.3")
    monkeypatch.setenv("IN_VERIFY_MODE", "auto")
    monkeypatch.setenv("HEAD_SHA", "a" * 40)
    monkeypatch.setenv("GITHUB_REPOSITORY", "FaserF/demo")
    monkeypatch.setenv("GH_TOKEN", "tok")

    fake_resp = io.BytesIO(
        json.dumps(
            {
                "workflow_runs": [
                    {
                        "name": "CI",
                        "path": ".github/workflows/ci.yml",
                        "event": "push",
                        "conclusion": "success",
                        "run_number": 42,
                    }
                ]
            }
        ).encode("utf-8")
    )

    class _Ctx:
        def __enter__(self):
            return fake_resp

        def __exit__(self, *args):
            return False

    with patch("urllib.request.urlopen", return_value=_Ctx()):
        assert release_packaging.cmd_resolve_plan() == 0

    data = dict(
        line.split("=", 1) for line in out_file.read_text(encoding="utf-8").splitlines()
    )
    # Normal push CI must NOT bypass full-tier + live-E2E stable release gate.
    assert data["run_ci_gate"] == "true"
    assert data["effective_channel"] == "stable"

    full_resp = io.BytesIO(
        json.dumps(
            {
                "workflow_runs": [
                    {
                        "name": "CI",
                        "path": ".github/workflows/ci.yml",
                        "event": "schedule",
                        "conclusion": "success",
                        "run_number": 43,
                    }
                ]
            }
        ).encode("utf-8")
    )
    with patch("urllib.request.urlopen", return_value=full_resp):
        assert release_packaging.cmd_resolve_plan() == 0

    data_full = dict(
        line.split("=", 1) for line in out_file.read_text(encoding="utf-8").splitlines()
    )
    assert data_full["run_ci_gate"] == "false"
    assert data_full["effective_channel"] == "stable"


def test_resolve_plan_force_full_ignores_green_ci(tmp_path: Path, monkeypatch) -> None:
    out_file = tmp_path / "gh_output.txt"
    monkeypatch.setenv("GITHUB_OUTPUT", str(out_file))
    monkeypatch.setenv("IN_CHANNEL", "stable")
    monkeypatch.setenv("IN_TAG", "v1.2.3")
    monkeypatch.setenv("IN_VERIFY_MODE", "full")
    monkeypatch.setenv("HEAD_SHA", "a" * 40)
    monkeypatch.setenv("GITHUB_REPOSITORY", "FaserF/demo")
    monkeypatch.setenv("GH_TOKEN", "tok")

    assert release_packaging.cmd_resolve_plan() == 0
    data = dict(
        line.split("=", 1) for line in out_file.read_text(encoding="utf-8").splitlines()
    )
    assert data["run_ci_gate"] == "true"
    assert data["ci_tier"] == "full"


def test_resolve_plan_tiered_by_visibility_channel_and_bump(
    tmp_path: Path, monkeypatch
) -> None:
    cases = [
        # (is_private, channel, bump_level, tag, exp_tier, exp_e2e, exp_ai)
        ("false", "stable", "patch", "v1.2.3", "full", "true", "true"),
        ("false", "stable", "minor", "v1.3.0", "full", "true", "true"),
        ("false", "stable", "major", "v2.0.0", "full", "true", "true"),
        ("false", "beta", "patch", "v1.2.3-beta.1", "short", "false", "false"),
        ("false", "stable", "patch", "v1.2.3-dev0", "short", "false", "false"),
        ("true", "stable", "major", "v2.0.0", "full", "true", "true"),
        ("true", "stable", "minor", "v1.3.0", "full", "true", "true"),
        ("true", "stable", "patch", "v1.2.4", "normal", "false", "false"),
        ("true", "stable", "", "v1.2.4", "normal", "false", "false"),
        ("true", "stable", "", "v1.3.0", "full", "true", "true"),
        ("true", "stable", "", "v2.0.0", "full", "true", "true"),
        ("true", "beta", "minor", "v1.3.0-beta.1", "short", "false", "false"),
        ("true", "nightly", "", "v1.3.0-dev0", "short", "false", "false"),
    ]
    for is_priv, ch, bump, tag, exp_tier, exp_e2e, exp_ai in cases:
        out_file = tmp_path / f"out_{is_priv}_{ch}_{bump}_{tag}.txt"
        monkeypatch.setenv("GITHUB_OUTPUT", str(out_file))
        monkeypatch.setenv("IS_PRIVATE", is_priv)
        monkeypatch.setenv("IN_CHANNEL", ch)
        monkeypatch.setenv("IN_BUMP_LEVEL", bump)
        monkeypatch.setenv("IN_TAG", tag)
        monkeypatch.setenv("IN_VERIFY_MODE", "auto")
        monkeypatch.setenv("IN_SKIP_GATES", "false")
        monkeypatch.setenv("IN_AI_VERIFY", "false")
        monkeypatch.setenv("IN_DRAFT", "false")
        monkeypatch.setenv("HEAD_SHA", "")
        monkeypatch.setenv("GITHUB_REPOSITORY", "FaserF/demo")
        monkeypatch.setenv("GH_TOKEN", "")
        assert release_packaging.cmd_resolve_plan() == 0
        data = dict(
            line.split("=", 1)
            for line in out_file.read_text(encoding="utf-8").splitlines()
        )
        assert data["ci_tier"] == exp_tier, (is_priv, ch, bump, tag, data)
        assert data["run_live_e2e"] == exp_e2e, (is_priv, ch, bump, tag, data)
        assert data["run_ai_verify"] == exp_ai, (is_priv, ch, bump, tag, data)


def test_staggered_crons_are_deterministic_and_varied() -> None:
    b1 = get_caller_workflow_scheduled_beta("FaserF/ha-openwrt")
    b2 = get_caller_workflow_scheduled_beta("FaserF/AegisBot")
    assert b1 == get_caller_workflow_scheduled_beta("FaserF/ha-openwrt")
    assert b1 != b2
    c1 = get_caller_workflow_codeql("python", "FaserF/ha-openwrt")
    c2 = get_caller_workflow_codeql("python", "FaserF/AegisBot")
    assert c1 != c2
    s1 = get_caller_workflow_security_scanner("FaserF/ha-openwrt")
    s2 = get_caller_workflow_security_scanner("FaserF/AegisBot")
    assert s1 != s2
    assert "mode: " in s1
    assert "schedule:" not in get_caller_workflow_close_fixed_issues()
    assert "schedule:" not in get_caller_workflow_maintenance()
    assert "pull_request:" not in get_caller_workflow_maintenance()


def test_deprecated_repo_sync_keeps_only_guard(tmp_path: Path) -> None:
    repo = tmp_path / "ha-aldi"
    gh = repo / ".github"
    wf = gh / "workflows"
    wf.mkdir(parents=True)
    (gh / "repo-config.yml").write_text(
        "type: ha-integration\n"
        "deprecated: true\n"
        "replacement: FaserF/ha-grocery-deals\n"
        "readme:\n  managed: false\n",
        encoding="utf-8",
    )
    (wf / "ci.yml").write_text("name: CI\non: push\n", encoding="utf-8")
    (wf / "security-scanner.yml").write_text(
        "name: Sec\non: schedule\n", encoding="utf-8"
    )
    (wf / "release.yml").write_text("name: Rel\non: push\n", encoding="utf-8")

    apply_sync_to_clone(repo, "FaserF/ha-aldi", template_dir=REPO_ROOT)

    remaining = sorted(p.name for p in wf.glob("*.y*ml"))
    assert remaining == ["deprecated-guard.yml"]
    from scripts.fleet_sync import TEMPLATE_VERSION

    assert f"@{TEMPLATE_VERSION}" in (wf / "deprecated-guard.yml").read_text(
        encoding="utf-8"
    )
    _ = dt.datetime.now(dt.UTC)


def test_dynamic_pr_summary_is_deterministic_and_collapsible() -> None:
    from scripts.fleet_sync.models import ChangeEntry, SyncChangeSet
    from scripts.fleet_sync.summary import build_dynamic_pr_summary

    cs = SyncChangeSet(
        repo_full_name="FaserF/demo",
        repo_type="ha-integration",
        workflows=[
            ChangeEntry(
                name=f"wf-{i}.yml", action="updated", old_ver="v6", new_ver="v8"
            )
            for i in range(15)
        ],
    )
    t1, b1 = build_dynamic_pr_summary(cs)
    t2, b2 = build_dynamic_pr_summary(cs)
    assert t1 == t2
    assert b1 == b2
    from scripts.fleet_sync import TEMPLATE_VERSION

    assert f"<!-- faserf-template-sync:{TEMPLATE_VERSION} -->" in b1
    assert "<details><summary>Show 15 workflow change(s)</summary>" in b1
    assert "| Workflows | 15 |" in b1
    assert "<!-- rebase-check -->- [ ] If you want to rebase/retry this PR" in b1
    assert "<!-- auto-merge-check -->- [ ] Enable auto-merge" in b1
    assert "<!-- close-ignore-check -->- [ ] Close and skip this sync" in b1


def test_workflow_throttle_and_path_filter_guards() -> None:
    sec_wf = get_caller_workflow_security_scanner("FaserF/ha-openwrt")
    assert "\n  push:" in sec_wf
    assert 'paths-ignore:\n      - "docs/**"' in sec_wf
    assert "pull_request:" in sec_wf

    pr_auto = get_caller_workflow_pr_automation()
    assert 'paths:\n      - "**/*.sh"' in pr_auto

    ha_cfg = get_caller_workflow_ha_config_test()
    assert "paths-ignore:" in ha_cfg
    assert '"docs/**"' in ha_cfg

    linter_text = (REPO_ROOT / ".github/workflows/reusable-linter.yml").read_text(
        encoding="utf-8"
    )
    assert linter_text.count("actions/setup-node@") == 1

    wf_dir = REPO_ROOT / ".github/workflows"
    assert "schedule:" not in (wf_dir / "close-fixed-issues.yml").read_text(
        encoding="utf-8"
    )
    assert "schedule:" not in (wf_dir / "maintenance.yml").read_text(encoding="utf-8")
    assert "pull_request:" not in (wf_dir / "maintenance.yml").read_text(
        encoding="utf-8"
    )
    codeql_wf = (wf_dir / "codeql.yml").read_text(encoding="utf-8")
    assert "\n  push:" in codeql_wf
    assert 'paths-ignore:\n      - "*.md"\n      - "docs/**"' in codeql_wf
    assert "workflow_dispatch:" in codeql_wf
    assert '"15 5 * * *"' in (wf_dir / "workflow-health-watch.yml").read_text(
        encoding="utf-8"
    )
