"""Unit tests for duplicate data_description detection in check_ha_integration."""

from __future__ import annotations

import json
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
SCRIPTS_DIR = ROOT / "scripts"
if str(SCRIPTS_DIR) not in sys.path:
    sys.path.insert(0, str(SCRIPTS_DIR))

from check_ha_integration import _check_translation_schema  # noqa: E402


def test_check_translation_schema_flags_duplicate_data_description(tmp_path: Path) -> None:
    comp = tmp_path / "custom_components" / "demo"
    (comp / "translations").mkdir(parents=True)
    payload = {
        "config": {
            "step": {
                "tr_hint": {
                    "data": {"tr_method": "Connection Method"},
                    "data_description": {"tr_method": "Connection Method"},
                }
            }
        }
    }
    (comp / "strings.json").write_text(json.dumps(payload), encoding="utf-8")
    errors = _check_translation_schema(comp, "custom_components/demo")
    assert any("duplicates data label verbatim" in e and "tr_method" in e for e in errors)

    payload["config"]["step"]["tr_hint"]["data_description"]["tr_method"] = (
        "Choose companion add-on, direct REST, or PSD2."
    )
    (comp / "strings.json").write_text(json.dumps(payload), encoding="utf-8")
    assert _check_translation_schema(comp, "custom_components/demo") == []
