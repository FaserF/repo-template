"""Tests for doctor gh_cli shim detection and pre-release command nudges."""

from __future__ import annotations

import subprocess
from pathlib import Path
from unittest.mock import patch

import command_rules
import doctor


def test_release_workflow_dispatch_nudges_preflight() -> None:
    res = command_rules.evaluate_command("gh workflow run release.yml --repo FaserF/ha-cevlon -f version_override=0.1.4")
    assert res is not None
    assert res["decision"] == "allow"
    assert "preflight.py --release" in res["reason"]


def test_release_tag_push_nudges_preflight() -> None:
    res = command_rules.evaluate_command("git push origin v12.5.2")
    assert res is not None
    assert res["decision"] == "allow"
    assert "preflight.py --release" in res["reason"]


def test_doctor_detects_unauthed_gh_plugin_shim(tmp_path: Path) -> None:
    shim_gh = "/root/.gemini/antigravity-cli/plugin_cli_shims/agy-plugin-cli-1/gh"

    def fake_run(cmd: list[str], **kwargs: object) -> subprocess.CompletedProcess[str]:
        rc = 0 if cmd[0] == "/usr/bin/gh" else 1
        return subprocess.CompletedProcess(cmd, rc, "", "")

    with (
        patch.object(doctor, "load_config", return_value={"services": {}, "modules": {"fleet": {}}}),
        patch.object(doctor, "fleet_status", return_value=[]),
        patch.object(doctor, "discover_ssh_hosts", return_value=[]),
        patch.object(doctor, "get_logging_stats", return_value={}),
        patch.object(
            doctor,
            "get_issue_reporter_status",
            return_value={
                "enabled": False,
                "mode": "preview",
                "repo": "",
                "auth": {"authenticated": False, "source": "none"},
                "drafts_count": 0,
                "outbox_count": 0,
            },
        ),
        patch.object(doctor, "redacted_status", return_value={}),
        patch("doctor.shutil.which", side_effect=lambda name: shim_gh if name == "gh" else None),
        patch("doctor.subprocess.run", side_effect=fake_run),
        patch.object(Path, "is_file", return_value=True),
    ):
        report = doctor.run_doctor()
    gh_info = report["checks"]["gh_cli"]
    assert gh_info["ok"] is False
    assert gh_info["shim_detected"] is True
    assert gh_info["fallback"] == "/usr/bin/gh"
