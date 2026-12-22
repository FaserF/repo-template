"""Validate cross-platform Material You / M3 Expressive + Glassmorphism design tokens."""

from __future__ import annotations

import json
import re
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
TOKENS_JSON = ROOT / "shared" / "design" / "m3-expressive-tokens.json"
TOKENS_CSS = ROOT / "shared" / "design" / "m3-expressive.css"
TOKENS_KT = ROOT / "templates" / "android-core" / "theme" / "M3ExpressiveTokens.kt"

HEX_RE = re.compile(r"^#[0-9A-Fa-f]{6}$")


def test_m3_expressive_tokens_json_valid() -> None:
    data = json.loads(TOKENS_JSON.read_text(encoding="utf-8"))
    assert data["name"] == "faserf-m3-expressive-glass"
    for key in ("pill", "xl", "lg", "md", "sm"):
        assert isinstance(data["radii_dp"][key], int) and data["radii_dp"][key] > 0
    for name, value in data["colors_dark"].items():
        assert HEX_RE.match(value), f"Invalid hex color for {name}: {value}"
    assert data["glass"]["disable_blur_on_low_ram_tv"] is True


def test_css_and_kotlin_mirror_primary_colors() -> None:
    data = json.loads(TOKENS_JSON.read_text(encoding="utf-8"))
    css = TOKENS_CSS.read_text(encoding="utf-8")
    kt = TOKENS_KT.read_text(encoding="utf-8")
    for key in (
        "surface_base",
        "accent_primary",
        "accent_secondary",
        "accent_tertiary",
    ):
        hex_val = data["colors_dark"][key]
        assert hex_val.lower() in css.lower(), f"Missing {hex_val} in CSS"
        assert f"0xFF{hex_val[1:].upper()}" in kt, f"Missing {hex_val} in Kotlin"
