"""Validate unified v11 FaserF DTCG design tokens across CSS, Dart, and Kotlin targets."""

from __future__ import annotations

import json
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
TOKENS_JSON = ROOT / "frontend-template" / "shared-tokens" / "faserf-tokens.json"
TOKENS_CSS = ROOT / "frontend-template" / "shared-tokens" / "faserf-tokens.css"
THEMES_CSS = ROOT / "frontend-template" / "shared-tokens" / "faserf-themes.css"
TOKENS_DART = ROOT / "frontend-template" / "shared-tokens" / "faserf_tokens.dart"
TOKENS_KT = (
    ROOT
    / "android-packages"
    / "design-tokens"
    / "src"
    / "main"
    / "kotlin"
    / "de"
    / "faserf"
    / "tokens"
    / "FaserfColorTokens.kt"
)


def test_v11_tokens_ssot_valid() -> None:
    expected_ver = (ROOT / "VERSION").read_text(encoding="utf-8").strip()
    data = json.loads(TOKENS_JSON.read_text(encoding="utf-8"))
    assert data["meta"]["version"] == expected_ver
    assert set(data["color"]["eco"].keys()) == {
        "app",
        "ha",
        "jellyfin",
        "infra",
        "nexscore",
        "switchcraft",
    }
    assert set(data["color"]["brand"].keys()) == {
        "indigo-emerald",
        "navy-cyan",
        "fintech",
        "media",
        "infra",
        "coral",
    }


def test_generated_targets_aligned_with_v11_ssot() -> None:
    expected_ver = (ROOT / "VERSION").read_text(encoding="utf-8").strip()
    css = TOKENS_CSS.read_text(encoding="utf-8")
    themes = THEMES_CSS.read_text(encoding="utf-8")
    dart = TOKENS_DART.read_text(encoding="utf-8")
    kt = TOKENS_KT.read_text(encoding="utf-8")

    assert f"FaserF Design Tokens v{expected_ver}" in css
    assert "--faserf-surface-2: var(--faserf-surface);" not in css
    assert '[data-amoled="true"]' not in css
    for eco in ("app", "ha", "jellyfin", "infra", "nexscore", "switchcraft"):
        assert f'[data-faserf-eco="{eco}"]' in themes
    for brand in ("indigo-emerald", "navy-cyan", "fintech", "media", "infra"):
        assert f'[data-faserf-brand="{brand}"]' in themes
    assert f"FaserF Design Tokens v{expected_ver}" in dart
    assert f"FaserF Design Tokens v{expected_ver}" in kt
    assert "object FaserfEcoAccents" in kt
