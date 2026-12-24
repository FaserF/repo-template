"""Validate unified v10 FaserF DTCG design tokens across CSS, Dart, and Kotlin targets."""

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
    / "compose-designsystem"
    / "src"
    / "main"
    / "kotlin"
    / "de"
    / "faserf"
    / "designsystem"
    / "tokens"
    / "FaserfColorTokens.kt"
)


def test_v10_tokens_ssot_valid() -> None:
    data = json.loads(TOKENS_JSON.read_text(encoding="utf-8"))
    assert data["meta"]["version"] == "10.0.0"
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
    }


def test_generated_targets_aligned_with_v10_ssot() -> None:
    css = TOKENS_CSS.read_text(encoding="utf-8")
    themes = THEMES_CSS.read_text(encoding="utf-8")
    dart = TOKENS_DART.read_text(encoding="utf-8")
    kt = TOKENS_KT.read_text(encoding="utf-8")

    assert "FaserF Design Tokens v10.0.0" in css
    assert "--faserf-surface-2: var(--faserf-surface);" not in css
    assert '[data-amoled="true"]' not in css
    for eco in ("app", "ha", "jellyfin", "infra", "nexscore", "switchcraft"):
        assert f'[data-faserf-eco="{eco}"]' in themes
    for brand in ("indigo-emerald", "navy-cyan", "fintech", "media", "infra"):
        assert f'[data-faserf-brand="{brand}"]' in themes
    assert "FaserF Design Tokens v10.0.0" in dart
    assert "FaserF Design Tokens v10.0.0" in kt
    assert "object FaserfEcoAccents" in kt
