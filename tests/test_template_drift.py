"""Tests for scripts/check_template_drift.py."""

from __future__ import annotations

from pathlib import Path
from unittest import mock

from scripts.check_template_drift import check_and_revert_drift, is_exempt_context


def test_exempt_contexts() -> None:
    assert is_exempt_context("FaserF/repo-template", "FaserF", "main") is True
    assert is_exempt_context("FaserF/ha-openwrt", "renovate[bot]", "main") is True
    assert is_exempt_context("FaserF/ha-openwrt", "FaserF", "renovate/faserf-repo-template") is True
    assert is_exempt_context("FaserF/ha-openwrt", "FaserF", "main") is False


def test_detects_and_reverts_template_drift(tmp_path: Path) -> None:
    tpl_root = tmp_path / "tpl"
    (tpl_root / "scripts").mkdir(parents=True)
    (tpl_root / "scripts" / "fleet_template_sync.py").write_text("# mock", encoding="utf-8")

    with mock.patch("scripts.check_template_drift.subprocess.run") as run_mock:
        run_mock.side_effect = [
            mock.Mock(returncode=0, stderr=""),  # fleet_template_sync.py
            mock.Mock(returncode=0, stdout=" M .github/workflows/ci.yml\n"),  # git status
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
        assert "TEMPLATE_DRIFT.html" in commit_call[-1]
