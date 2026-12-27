"""Unit tests for Wave 4 CI hardening: coverage gates, contracts, and fork fallback."""

from __future__ import annotations

import json
import sys
from pathlib import Path

import yaml

ROOT = Path(__file__).resolve().parent.parent
sys.path.insert(0, str(ROOT / "scripts"))

import check_ecosystem_contracts as contracts  # noqa: E402
import ci_backend_runner as backend  # noqa: E402


def test_build_pytest_cmd_short_skips_coverage() -> None:
    cmd = backend._build_pytest_cmd("short", is_ha=False, min_cov="70")
    assert "-m" in cmd
    assert not any(a.startswith("--cov-fail-under=") for a in cmd)


def test_build_pytest_cmd_normal_enforces_coverage(tmp_path: Path, monkeypatch) -> None:
    (tmp_path / "app").mkdir()
    (tmp_path / "app" / "main.py").write_text("x = 1\n", encoding="utf-8")
    monkeypatch.chdir(tmp_path)
    cmd = backend._build_pytest_cmd("normal", is_ha=False, min_cov="70")
    assert "--cov=app" in cmd
    assert "--cov-fail-under=70" in cmd
    assert "--cov-report=xml" in cmd


def test_build_pytest_cmd_ha_targets_custom_components(
    tmp_path: Path, monkeypatch
) -> None:
    (tmp_path / "custom_components" / "demo").mkdir(parents=True)
    (tmp_path / "custom_components" / "demo" / "__init__.py").write_text(
        "", encoding="utf-8"
    )
    monkeypatch.chdir(tmp_path)
    monkeypatch.setenv("RUNNER_TEMP", str(tmp_path))
    cmd = backend._build_pytest_cmd("normal", is_ha=True, min_cov="75")
    assert "--cov=custom_components" in cmd
    assert "--cov-fail-under=75" in cmd
    cfg_args = [a for a in cmd if a.startswith("--cov-config=")]
    assert len(cfg_args) == 1
    cfg_text = Path(cfg_args[0].split("=", 1)[1]).read_text(encoding="utf-8")
    assert "config_flow_helpers.py" in cfg_text
    assert "*_base.py" in cfg_text
    assert "api.py" not in cfg_text


def test_build_pytest_cmd_detects_backend_tests(tmp_path: Path, monkeypatch) -> None:
    (tmp_path / "backend" / "tests").mkdir(parents=True)
    (tmp_path / "backend" / "tests" / "test_api.py").write_text(
        "def test_ok(): pass\n", encoding="utf-8"
    )
    (tmp_path / "backend" / "app").mkdir(parents=True)
    (tmp_path / "backend" / "app" / "main.py").write_text("x = 1\n", encoding="utf-8")
    monkeypatch.chdir(tmp_path)
    cmd = backend._build_pytest_cmd("normal", is_ha=False, min_cov="70")
    assert "backend/tests/" in cmd
    assert "--cov=backend/app" in cmd
    assert "--cov-fail-under=70" in cmd


def test_build_pytest_cmd_detects_server_subpackages(
    tmp_path: Path, monkeypatch
) -> None:
    (tmp_path / "server" / "tests").mkdir(parents=True)
    (tmp_path / "server" / "tests" / "test_hub.py").write_text(
        "def test_ok(): pass\n", encoding="utf-8"
    )
    (tmp_path / "server" / "media_hub").mkdir(parents=True)
    (tmp_path / "server" / "media_hub" / "__init__.py").write_text(
        "x = 1\n", encoding="utf-8"
    )
    (tmp_path / "scripts").mkdir()
    (tmp_path / "scripts" / "helper.py").write_text("y = 2\n", encoding="utf-8")
    monkeypatch.chdir(tmp_path)
    cmd = backend._build_pytest_cmd("normal", is_ha=False, min_cov="25")
    assert "server/tests/" in cmd
    assert "--cov=server/media_hub" in cmd
    assert "--cov=scripts" not in cmd
    assert "--cov-fail-under=25" in cmd


def test_check_ecosystem_contracts_passes_on_repo_template() -> None:
    errors, _warnings = contracts.validate_repo(ROOT, allow_private=False)
    assert errors == []


def test_check_ecosystem_contracts_flags_private_leak(tmp_path: Path) -> None:
    (tmp_path / "config.py").write_text(
        'URL = "https://secret.tailnet.fabiseitz.de"\n', encoding="utf-8"
    )
    errors, _ = contracts.validate_repo(tmp_path, allow_private=False)
    assert len(errors) == 1
    assert "Privacy leak" in errors[0]

    errors_priv, _ = contracts.validate_repo(tmp_path, allow_private=True)
    assert errors_priv == []


def test_check_ecosystem_contracts_flags_bad_spec(tmp_path: Path) -> None:
    spec_dir = tmp_path / "shared" / "ecosystem"
    spec_dir.mkdir(parents=True)
    (spec_dir / "ha-auth-spec.json").write_text(json.dumps({}), encoding="utf-8")
    errors = contracts._check_specs({"ha-auth-spec": {}})
    assert any("supported_modes" in e for e in errors)


def test_check_health_contract_warns_when_missing(tmp_path: Path) -> None:
    (tmp_path / "server.py").write_text("print('hi')\n", encoding="utf-8")
    warnings = contracts._check_health_contract(tmp_path, "container-web")
    assert len(warnings) == 1

    (tmp_path / "server.py").write_text('route = "/api/health"\n', encoding="utf-8")
    assert contracts._check_health_contract(tmp_path, "container-web") == []


def test_reusable_workflows_have_wave4_gates() -> None:
    ci_core = (ROOT / ".github/workflows/reusable-ci-core.yml").read_text(
        encoding="utf-8"
    )
    ci = (ROOT / ".github/workflows/reusable-ci.yml").read_text(encoding="utf-8")
    ha_live = (ROOT / ".github/workflows/reusable-ha-dev-live-test.yml").read_text(
        encoding="utf-8"
    )
    assert "min_coverage:" in ci
    assert "min_coverage:" in ci_core
    assert "check_ecosystem_contracts.py" in ci_core
    assert "IS_FORK_PR:" in ha_live
    assert "needs_fallback=true" in ha_live


def test_nested_reusable_workflow_permissions_superset() -> None:
    rank = {"none": 0, "read": 1, "write": 2}
    wf_dir = ROOT / ".github" / "workflows"
    mismatches: list[str] = []

    for caller_name in ("reusable-ci.yml", "reusable-ci-core.yml"):
        caller_data = yaml.safe_load((wf_dir / caller_name).read_text(encoding="utf-8"))
        caller_top_perms = caller_data.get("permissions") or {}
        if not isinstance(caller_top_perms, dict):
            continue
        for job_id, job in (caller_data.get("jobs") or {}).items():
            uses = job.get("uses")
            if not isinstance(uses, str) or not uses.startswith("./.github/workflows/"):
                continue
            target_name = uses.removeprefix("./.github/workflows/")
            target_data = yaml.safe_load(
                (wf_dir / target_name).read_text(encoding="utf-8")
            )
            callee_perms = target_data.get("permissions") or {}
            if not isinstance(callee_perms, dict):
                continue
            effective = job.get("permissions")
            if not isinstance(effective, dict):
                effective = caller_top_perms
            for scope, need in callee_perms.items():
                have = effective.get(scope, "none")
                if rank.get(str(have), -1) < rank.get(str(need), 99):
                    mismatches.append(
                        f"{caller_name}:{job_id} -> {target_name} "
                        f"needs {scope}:{need}, has {scope}:{have}"
                    )

    assert mismatches == [], f"Permission mismatches: {mismatches}"
