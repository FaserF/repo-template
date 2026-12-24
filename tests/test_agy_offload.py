"""Unit tests for packages/faserf-agy-offload."""

from __future__ import annotations

import importlib.util
import io
import json
import re
import sys
from pathlib import Path
from unittest.mock import patch

import pytest

PLUGIN_DIR = Path(__file__).resolve().parent.parent / "packages" / "faserf-agy-offload"
SCRIPTS_DIR = PLUGIN_DIR / "scripts"
if str(SCRIPTS_DIR) not in sys.path:
    sys.path.insert(0, str(SCRIPTS_DIR))


def _load_mod(name: str):
    spec = importlib.util.spec_from_file_location(name, SCRIPTS_DIR / f"{name}.py")
    assert spec and spec.loader
    mod = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(mod)
    return mod


def test_plugin_manifest_valid_fields() -> None:
    manifest = json.loads((PLUGIN_DIR / "plugin.json").read_text(encoding="utf-8"))
    allowed = {
        "name", "displayName", "version", "description", "logo",
        "suggestedPrompts", "author", "homepage", "repository", "disabled",
    }
    assert set(manifest).issubset(allowed)
    assert manifest["name"] == "faserf-agy-offload"
    assert 1 <= len(manifest["suggestedPrompts"]) <= 3


def test_line_limits_and_no_private_data() -> None:
    for f in PLUGIN_DIR.rglob("*"):
        if not f.is_file():
            continue
        txt = f.read_text(encoding="utf-8")
        assert len(txt.splitlines()) <= 500, f"{f} exceeds 500 lines"
        assert "fabiseitz.de" not in txt, f"private domain in {f}"
        assert not re.search(r"\b100\.64\.\d+\.\d+\b", txt), f"tailscale IP in {f}"


def test_omniroute_missing_env_raises(monkeypatch: pytest.MonkeyPatch) -> None:
    monkeypatch.delenv("OMNIROUTE_URL", raising=False)
    mod = _load_mod("omniroute_client")
    with pytest.raises(RuntimeError, match="OMNIROUTE_URL"):
        mod.chat_completion("hello")


def test_omniroute_chat_completion_mocked(monkeypatch: pytest.MonkeyPatch) -> None:
    monkeypatch.setenv("OMNIROUTE_URL", "http://localhost:20128")
    mod = _load_mod("omniroute_client")

    class FakeResp(io.BytesIO):
        def __enter__(self):
            return self
        def __exit__(self, *args):
            return False

    body = json.dumps({"choices": [{"message": {"content": "TRIAGE_OK"}}]}).encode("utf-8")
    with patch("urllib.request.urlopen", return_value=FakeResp(body)):
        assert mod.triage_text("ERROR: boom") == "TRIAGE_OK"


def test_paseo_missing_env_raises(monkeypatch: pytest.MonkeyPatch) -> None:
    monkeypatch.delenv("PASEO_URL", raising=False)
    mod = _load_mod("paseo_client")
    with pytest.raises(RuntimeError, match="PASEO_URL"):
        mod.paseo_list()


def test_fleet_status_empty_without_env(monkeypatch: pytest.MonkeyPatch) -> None:
    monkeypatch.delenv("FLEET_NODES_JSON", raising=False)
    mod = _load_mod("fleet_client")
    assert mod.fleet_status() == []


def test_hook_pre_invocation_detects_hint() -> None:
    mod = _load_mod("hook_pre_invocation")
    assert mod.detect_hint("hi") == ""
    assert "OmniRoute" in mod.detect_hint("Please summarize and triage this long build log traceback now")
    assert "AGX" in mod.detect_hint("Can you do a deep architecture research trade-off analysis?")
