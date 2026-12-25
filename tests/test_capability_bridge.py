"""Unit tests for the Cross-Platform Capability Bridge schema and converters."""

from __future__ import annotations

import json
import sys
from pathlib import Path
from typing import Any

import pytest

ROOT = Path(__file__).resolve().parents[1]
AI_CORE_SRC = ROOT / "packages" / "faserf-ai-core" / "src"
if str(AI_CORE_SRC) not in sys.path:
    sys.path.insert(0, str(AI_CORE_SRC))

from faserf_ai_core import (  # noqa: E402
    MCP_PROTOCOL_VERSION,
    CapabilitySpec,
    load_capability_manifest,
    to_android_app_function_spec,
    to_ha_service_schema,
    to_mcp_tool,
    validate_capability_manifest,
)

SCHEMA_PATH = ROOT / "shared" / "ecosystem" / "capability-bridge.schema.json"


def _sample_manifest() -> dict[str, Any]:
    return {
        "$schema": "https://raw.githubusercontent.com/FaserF/repo-template/main/shared/ecosystem/capability-bridge.schema.json",
        "version": "1.0.0",
        "namespace": "faserf.smarthome",
        "description": "Sample cross-platform capability manifest",
        "capabilities": [
            {
                "id": "light.set_brightness",
                "title": "Set Light Brightness",
                "description": "Adjust brightness and optional preset mode for a room light.",
                "parameters": {
                    "type": "object",
                    "properties": {
                        "entity_id": {
                            "type": "string",
                            "description": "Target light entity ID",
                        },
                        "brightness_pct": {
                            "type": "integer",
                            "description": "Brightness percentage",
                            "minimum": 0,
                            "maximum": 100,
                            "default": 80,
                        },
                        "mode": {
                            "type": "string",
                            "enum": ["warm", "neutral", "cool"],
                            "description": "Color temperature preset",
                        },
                        "transition": {
                            "type": "boolean",
                            "description": "Fade smoothly",
                        },
                    },
                    "required": ["entity_id", "brightness_pct"],
                    "additionalProperties": False,
                },
                "ha_domain": "light",
                "ha_service": "turn_on",
                "locus_tag": "smarthome.light.brightness",
                "risk_level": "low",
                "requires_confirmation": False,
                "platforms": ["mcp", "ha", "android", "desktop"],
            },
            {
                "id": "system.reboot_node",
                "title": "Reboot Fleet Node",
                "description": "Restart a managed infrastructure host.",
                "parameters": {
                    "type": "object",
                    "properties": {
                        "node": {"type": "string", "description": "Host alias"},
                        "metadata": {"type": "object", "description": "Audit tags"},
                    },
                    "required": ["node"],
                },
                "ha_domain": None,
                "ha_service": None,
                "locus_tag": None,
                "risk_level": "critical",
                "requires_confirmation": True,
                "platforms": ["mcp", "android", "cli"],
            },
        ],
    }


def test_schema_is_valid_draft_2020_12() -> None:
    jsonschema = pytest.importorskip("jsonschema")
    schema = json.loads(SCHEMA_PATH.read_text(encoding="utf-8"))
    assert schema["$schema"] == "https://json-schema.org/draft/2020-12/schema"
    jsonschema.Draft202012Validator.check_schema(schema)


def test_validate_and_load_manifest_from_file(tmp_path: Path) -> None:
    manifest = _sample_manifest()
    assert validate_capability_manifest(manifest, schema_path=SCHEMA_PATH) == []

    manifest_file = tmp_path / "capabilities.json"
    manifest_file.write_text(json.dumps(manifest), encoding="utf-8")
    specs = load_capability_manifest(manifest_file, schema_path=SCHEMA_PATH)
    assert len(specs) == 2
    assert isinstance(specs[0], CapabilitySpec)
    assert specs[0].to_dict() == manifest["capabilities"][0]
    assert CapabilitySpec.from_dict(specs[1].to_dict()) == specs[1]


def test_validate_rejects_invalid_manifests() -> None:
    bad_dup = _sample_manifest()
    bad_dup["capabilities"].append(dict(bad_dup["capabilities"][0]))
    dup_errors = validate_capability_manifest(bad_dup, schema_path=SCHEMA_PATH)
    assert any("duplicate capability id" in e for e in dup_errors)

    bad_pair = _sample_manifest()
    bad_pair["capabilities"][1]["ha_domain"] = "homeassistant"
    pair_errors = validate_capability_manifest(bad_pair, schema_path=SCHEMA_PATH)
    assert any("ha_domain and ha_service must both be set" in e for e in pair_errors)

    bad_platform = _sample_manifest()
    bad_platform["capabilities"][0]["platforms"] = ["toaster"]
    plat_errors = validate_capability_manifest(bad_platform, schema_path=SCHEMA_PATH)
    assert plat_errors

    bad_risk = _sample_manifest()
    bad_risk["capabilities"][0]["risk_level"] = "extreme"
    with pytest.raises(ValueError, match="Invalid capability manifest"):
        load_capability_manifest(bad_risk, schema_path=SCHEMA_PATH)


def test_to_mcp_tool_conversion() -> None:
    light, reboot = load_capability_manifest(_sample_manifest(), schema_path=SCHEMA_PATH)
    tool = to_mcp_tool(light)
    assert tool["name"] == "light.set_brightness"
    assert tool["title"] == "Set Light Brightness"
    assert tool["inputSchema"]["type"] == "object"
    assert tool["annotations"]["readOnlyHint"] is True
    assert tool["annotations"]["destructiveHint"] is False
    assert tool["_meta"]["protocolVersion"] == MCP_PROTOCOL_VERSION
    assert tool["_meta"]["haDomain"] == "light"
    assert tool["_meta"]["haService"] == "turn_on"
    assert tool["_meta"]["locusTag"] == "smarthome.light.brightness"

    reboot_tool = to_mcp_tool(reboot)
    assert reboot_tool["annotations"]["readOnlyHint"] is False
    assert reboot_tool["annotations"]["destructiveHint"] is True
    assert "haDomain" not in reboot_tool["_meta"]


def test_to_ha_service_schema_conversion() -> None:
    light, reboot = load_capability_manifest(_sample_manifest(), schema_path=SCHEMA_PATH)
    ha_light = to_ha_service_schema(light)
    assert ha_light["domain"] == "light"
    assert ha_light["service"] == "turn_on"
    assert ha_light["fields"]["entity_id"]["required"] is True
    assert ha_light["fields"]["entity_id"]["selector"] == {"text": {}}
    assert ha_light["fields"]["brightness_pct"]["default"] == 80
    assert ha_light["fields"]["brightness_pct"]["selector"] == {
        "number": {"mode": "box", "min": 0, "max": 100}
    }
    assert ha_light["fields"]["mode"]["selector"] == {
        "select": {"options": ["warm", "neutral", "cool"]}
    }
    assert ha_light["fields"]["transition"]["selector"] == {"boolean": {}}

    ha_reboot = to_ha_service_schema(reboot)
    assert ha_reboot["domain"] == "system"
    assert ha_reboot["service"] == "reboot_node"
    assert ha_reboot["fields"]["metadata"]["selector"] == {"object": {}}
    assert ha_reboot["requires_confirmation"] is True


def test_to_android_app_function_spec_conversion() -> None:
    light, reboot = load_capability_manifest(_sample_manifest(), schema_path=SCHEMA_PATH)
    af_light = to_android_app_function_spec(light)
    assert af_light["functionId"] == "light.set_brightness"
    assert af_light["title"] == "Set Light Brightness"
    assert af_light["locusTag"] == "smarthome.light.brightness"
    assert json.loads(af_light["parametersSchemaJson"]) == light.parameters

    af_reboot = to_android_app_function_spec(reboot)
    assert af_reboot["locusTag"] == "faserf.capability.system.reboot_node"
    assert af_reboot["riskLevel"] == "critical"
    assert af_reboot["requiresConfirmation"] is True
