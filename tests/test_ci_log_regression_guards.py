"""Regression tests for centralized CI log-bug guards (HA, Python, Android Manifest)."""

from __future__ import annotations

import pathlib
import sys

SCRIPTS_DIR = pathlib.Path(__file__).resolve().parents[1] / "scripts"
if str(SCRIPTS_DIR) not in sys.path:
    sys.path.insert(0, str(SCRIPTS_DIR))

from check_python_hygiene import check_file as check_py_file  # noqa: E402
from ha_integration_runtime_rules import check_ha_runtime_rules  # noqa: E402


def test_ha_runtime_rules_catch_standby_and_double_polling(tmp_path: pathlib.Path) -> None:
    comp = tmp_path / "custom_components" / "demo"
    comp.mkdir(parents=True)
    (comp / "media_player.py").write_text("x = MediaPlayerState.STANDBY\n", encoding="utf-8")
    (comp / "update.py").write_text(
        "class MyUpd(UpdateEntity):\n    async def async_added_to_hass(self):\n        async_track_time_interval(self.hass, fn, 60)\n",
        encoding="utf-8",
    )
    errs = check_ha_runtime_rules(comp, tmp_path)
    assert any("removed-ha-enum" in e for e in errs)
    assert any("update-entity-double-poll" in e for e in errs)

    (comp / "media_player.py").write_text("x = MediaPlayerState.OFF\n", encoding="utf-8")
    (comp / "update.py").write_text(
        "class MyUpd(UpdateEntity):\n    _attr_should_poll = False\n    async def async_added_to_hass(self):\n        async_track_time_interval(self.hass, fn, 60)\n",
        encoding="utf-8",
    )
    assert check_ha_runtime_rules(comp, tmp_path) == []


def test_python_hygiene_catches_bare_fast_and_deprecated_pychromecast(tmp_path: pathlib.Path) -> None:
    bad = tmp_path / "svc.py"
    bad.write_text(
        'import os\nfrom pychromecast.discovery import discover_chromecasts\nM = os.getenv("HUB_SUMMARY_MODEL", "fast")\nfn(model="fast")\n',
        encoding="utf-8",
    )
    rules = {v.rule for v in check_py_file(bad, repo_root=tmp_path)}
    assert "no-deprecated-pychromecast-discovery" in rules
    assert "no-bare-fast-omniroute-model" in rules

    good = tmp_path / "svc_ok.py"
    good.write_text(
        'import os\nfrom pychromecast.discovery import CastBrowser\nM = os.getenv("HUB_SUMMARY_MODEL", "auto/fast")\nfn(model="auto/fast")\n',
        encoding="utf-8",
    )
    assert check_py_file(good, repo_root=tmp_path) == []
