"""Regression tests for centralized CI log-bug guards (HA, Python, Android Manifest)."""

from __future__ import annotations

import pathlib
import sys

SCRIPTS_DIR = pathlib.Path(__file__).resolve().parents[1] / "scripts"
if str(SCRIPTS_DIR) not in sys.path:
    sys.path.insert(0, str(SCRIPTS_DIR))

from check_python_hygiene import check_file as check_py_file  # noqa: E402
from ha_integration_runtime_rules import check_ha_runtime_rules  # noqa: E402
from kotlin_safety_rules import check_android_manifest_safety  # noqa: E402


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


def test_android_manifest_safety_catches_dream_mismatch_and_missing_speech_meta(tmp_path: pathlib.Path) -> None:
    bad = tmp_path / "AndroidManifest.xml"
    bad.write_text(
        '<manifest><application>'
        '<service android:name=".D1" android:process=":dream" android:permission="android.permission.BIND_DREAM_SERVICE" />'
        '<service android:name=".D2" android:permission="android.permission.BIND_DREAM_SERVICE" />'
        '<service android:name=".R"><intent-filter><action android:name="android.speech.RecognitionService" /></intent-filter></service>'
        '</application></manifest>',
        encoding="utf-8",
    )
    errs = check_android_manifest_safety(bad)
    assert sum("DREAM_ACTIVITY_PROCESS_MISMATCH" in e for e in errs) == 2
    assert any("RECOGNITION_SERVICE_MISSING_METADATA" in e for e in errs)

    good = tmp_path / "AndroidManifestOk.xml"
    good.write_text(
        '<manifest><application>'
        '<activity android:name="android.service.dreams.DreamActivity" android:process=":dream" />'
        '<service android:name=".D1" android:process=":dream" android:permission="android.permission.BIND_DREAM_SERVICE" />'
        '<service android:name=".D2" android:process=":dream" android:permission="android.permission.BIND_DREAM_SERVICE" />'
        '<service android:name=".R"><meta-data android:name="android.speech" android:resource="@xml/r" /><intent-filter><action android:name="android.speech.RecognitionService" /></intent-filter></service>'
        '</application></manifest>',
        encoding="utf-8",
    )
    assert check_android_manifest_safety(good) == []
