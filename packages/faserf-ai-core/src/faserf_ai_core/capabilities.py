"""Cross-platform capability bridge for MCP, Home Assistant, and Android AppFunctions."""

from __future__ import annotations

import copy
import json
import re
from collections.abc import Mapping
from dataclasses import dataclass
from pathlib import Path
from typing import Any

MCP_PROTOCOL_VERSION = "2025-03-26"
CAPABILITY_PLATFORMS: tuple[str, ...] = (
    "mcp",
    "ha",
    "android",
    "desktop",
    "web",
    "cli",
)
RISK_LEVELS: tuple[str, ...] = ("low", "medium", "high", "critical")

_CAPABILITY_ID_RE = re.compile(r"^[a-z][a-z0-9_.-]*$")
_HA_SLUG_RE = re.compile(r"^[a-z0-9_]+$")

_REPO_SCHEMA_PATH = (
    Path(__file__).resolve().parents[4]
    / "shared"
    / "ecosystem"
    / "capability-bridge.schema.json"
)


@dataclass(frozen=True, slots=True)
class CapabilitySpec:
    """Unified capability declaration convertible to MCP, HA, and Android schemas."""

    id: str
    title: str
    description: str
    parameters: dict[str, Any]
    ha_domain: str | None = None
    ha_service: str | None = None
    locus_tag: str | None = None
    risk_level: str = "low"
    requires_confirmation: bool = False
    platforms: tuple[str, ...] = ("mcp", "ha", "android")

    def to_dict(self) -> dict[str, Any]:
        """Serialize back to the canonical capability manifest entry shape."""
        return {
            "id": self.id,
            "title": self.title,
            "description": self.description,
            "parameters": copy.deepcopy(self.parameters),
            "ha_domain": self.ha_domain,
            "ha_service": self.ha_service,
            "locus_tag": self.locus_tag,
            "risk_level": self.risk_level,
            "requires_confirmation": self.requires_confirmation,
            "platforms": list(self.platforms),
        }

    @classmethod
    def from_dict(cls, data: Mapping[str, Any]) -> CapabilitySpec:
        """Construct a ``CapabilitySpec`` from a validated manifest entry."""
        raw_params = data.get("parameters")
        params: dict[str, Any] = (
            copy.deepcopy(dict(raw_params))
            if isinstance(raw_params, Mapping)
            else {"type": "object", "properties": {}}
        )
        raw_platforms = data.get("platforms", ("mcp", "ha", "android"))
        platforms = tuple(str(p) for p in raw_platforms)
        ha_domain = data.get("ha_domain")
        ha_service = data.get("ha_service")
        locus_tag = data.get("locus_tag")
        return cls(
            id=str(data["id"]),
            title=str(data["title"]),
            description=str(data["description"]),
            parameters=params,
            ha_domain=str(ha_domain) if ha_domain is not None else None,
            ha_service=str(ha_service) if ha_service is not None else None,
            locus_tag=str(locus_tag) if locus_tag is not None else None,
            risk_level=str(data.get("risk_level", "low")),
            requires_confirmation=bool(data.get("requires_confirmation", False)),
            platforms=platforms,
        )


def _resolve_schema_path(schema_path: str | Path | None) -> Path | None:
    if schema_path is not None:
        return Path(schema_path)
    if _REPO_SCHEMA_PATH.is_file():
        return _REPO_SCHEMA_PATH
    return None


def _validate_with_jsonschema(
    manifest: Mapping[str, Any], schema_path: Path
) -> list[str]:
    try:
        from jsonschema import Draft202012Validator  # type: ignore[import-untyped]
    except ImportError:
        return []
    schema = json.loads(schema_path.read_text(encoding="utf-8"))
    validator = Draft202012Validator(schema)
    errors: list[str] = []
    for err in sorted(validator.iter_errors(dict(manifest)), key=lambda e: list(e.path)):
        loc = ".".join(str(part) for part in err.path) or "$"
        errors.append(f"{loc}: {err.message}")
    return errors


def validate_capability_manifest(
    manifest: Mapping[str, Any],
    *,
    schema_path: str | Path | None = None,
) -> list[str]:
    """Validate a capability manifest dict and return human-readable error strings."""
    errors: list[str] = []
    if not isinstance(manifest, Mapping):
        return ["$: manifest must be a JSON object"]

    resolved = _resolve_schema_path(schema_path)
    used_jsonschema = False
    if resolved is not None:
        if not resolved.is_file():
            return [f"schema not found: {resolved}"]
        import importlib.util

        if importlib.util.find_spec("jsonschema") is not None:
            used_jsonschema = True
            errors.extend(_validate_with_jsonschema(manifest, resolved))
            if errors:
                raw_caps = manifest.get("capabilities")
                if not isinstance(raw_caps, list):
                    return errors

    raw_caps = manifest.get("capabilities")
    if not isinstance(raw_caps, list):
        msg = "capabilities: must be a list"
        if msg not in errors:
            errors.append(msg)
        return errors

    seen_ids: set[str] = set()
    for idx, entry in enumerate(raw_caps):
        prefix = f"capabilities[{idx}]"
        if not isinstance(entry, Mapping):
            if not errors:
                errors.append(f"{prefix}: must be an object")
            continue

        cap_id = entry.get("id")
        if isinstance(cap_id, str) and cap_id:
            if cap_id in seen_ids:
                errors.append(f"{prefix}.id: duplicate capability id '{cap_id}'")
            seen_ids.add(cap_id)
            if not _CAPABILITY_ID_RE.match(cap_id) and not any(
                f"capabilities.{idx}.id" in e for e in errors
            ):
                errors.append(f"{prefix}.id: invalid capability id '{cap_id}'")
        elif not any(f"capabilities.{idx}" in e for e in errors):
            errors.append(f"{prefix}.id: required non-empty string")

        ha_domain = entry.get("ha_domain")
        ha_service = entry.get("ha_service")
        if (ha_domain is None) != (ha_service is None):
            errors.append(
                f"{prefix}: ha_domain and ha_service must both be set or both be null"
            )
        if isinstance(ha_domain, str) and not _HA_SLUG_RE.match(ha_domain):
            msg = f"{prefix}.ha_domain: invalid slug '{ha_domain}'"
            if not any(f"capabilities.{idx}.ha_domain" in e for e in errors):
                errors.append(msg)
        if isinstance(ha_service, str) and not _HA_SLUG_RE.match(ha_service):
            msg = f"{prefix}.ha_service: invalid slug '{ha_service}'"
            if not any(f"capabilities.{idx}.ha_service" in e for e in errors):
                errors.append(msg)

        # Fallback structural checks when jsonschema is unavailable or schema omitted.
        if not used_jsonschema:
            for field in ("title", "description"):
                val = entry.get(field)
                if not isinstance(val, str) or not val.strip():
                    errors.append(f"{prefix}.{field}: required non-empty string")
            params = entry.get("parameters")
            if not isinstance(params, Mapping) or params.get("type") != "object":
                errors.append(
                    f"{prefix}.parameters: must be a JSON Schema object with type='object'"
                )
            risk = entry.get("risk_level")
            if risk not in RISK_LEVELS:
                errors.append(f"{prefix}.risk_level: must be one of {RISK_LEVELS}")
            if not isinstance(entry.get("requires_confirmation"), bool):
                errors.append(f"{prefix}.requires_confirmation: must be a boolean")
            platforms = entry.get("platforms")
            if (
                not isinstance(platforms, list)
                or not platforms
                or any(p not in CAPABILITY_PLATFORMS for p in platforms)
            ):
                errors.append(
                    f"{prefix}.platforms: must be a non-empty subset of {CAPABILITY_PLATFORMS}"
                )

    return errors


def load_capability_manifest(
    source: str | Path | Mapping[str, Any],
    *,
    validate: bool = True,
    schema_path: str | Path | None = None,
) -> tuple[CapabilitySpec, ...]:
    """Load and optionally validate a capability manifest from a file path or dict."""
    if isinstance(source, Mapping):
        data: Any = source
    else:
        path = Path(source)
        data = json.loads(path.read_text(encoding="utf-8"))

    if validate:
        errors = validate_capability_manifest(data, schema_path=schema_path)
        if errors:
            raise ValueError(
                "Invalid capability manifest:\n- " + "\n- ".join(errors)
            )

    raw_caps = data.get("capabilities", [])
    return tuple(CapabilitySpec.from_dict(item) for item in raw_caps)


def to_mcp_tool(spec: CapabilitySpec) -> dict[str, Any]:
    """Convert a ``CapabilitySpec`` to an MCP ``2025-03-26`` ``tools/list`` entry."""
    meta: dict[str, Any] = {
        "protocolVersion": MCP_PROTOCOL_VERSION,
        "riskLevel": spec.risk_level,
        "requiresConfirmation": spec.requires_confirmation,
        "platforms": list(spec.platforms),
    }
    if spec.ha_domain is not None:
        meta["haDomain"] = spec.ha_domain
    if spec.ha_service is not None:
        meta["haService"] = spec.ha_service
    if spec.locus_tag is not None:
        meta["locusTag"] = spec.locus_tag

    return {
        "name": spec.id,
        "title": spec.title,
        "description": spec.description,
        "inputSchema": copy.deepcopy(spec.parameters),
        "annotations": {
            "title": spec.title,
            "readOnlyHint": spec.risk_level == "low"
            and not spec.requires_confirmation,
            "destructiveHint": spec.risk_level in {"high", "critical"},
        },
        "_meta": meta,
    }


def _json_schema_to_ha_selector(prop_schema: Mapping[str, Any]) -> dict[str, Any]:
    enum_vals = prop_schema.get("enum")
    if isinstance(enum_vals, list) and enum_vals:
        return {"select": {"options": [str(v) for v in enum_vals]}}
    json_type = prop_schema.get("type")
    if json_type == "boolean":
        return {"boolean": {}}
    if json_type in {"integer", "number"}:
        num_cfg: dict[str, Any] = {"mode": "box"}
        if "minimum" in prop_schema:
            num_cfg["min"] = prop_schema["minimum"]
        if "maximum" in prop_schema:
            num_cfg["max"] = prop_schema["maximum"]
        return {"number": num_cfg}
    if json_type in {"object", "array"}:
        return {"object": {}}
    return {"text": {}}


def to_ha_service_schema(spec: CapabilitySpec) -> dict[str, Any]:
    """Convert a ``CapabilitySpec`` to a Home Assistant service / Assist schema dict."""
    if spec.ha_domain and spec.ha_service:
        domain, service = spec.ha_domain, spec.ha_service
    elif "." in spec.id:
        raw_domain, raw_service = spec.id.split(".", 1)
        domain = raw_domain.replace("-", "_")
        service = raw_service.replace("-", "_").replace(".", "_")
    else:
        domain = "faserf"
        service = spec.id.replace("-", "_").replace(".", "_")

    raw_props = spec.parameters.get("properties", {})
    props = raw_props if isinstance(raw_props, Mapping) else {}
    raw_required = spec.parameters.get("required", [])
    required_set = set(raw_required) if isinstance(raw_required, list) else set()

    fields: dict[str, dict[str, Any]] = {}
    for name, prop_schema in props.items():
        if not isinstance(prop_schema, Mapping):
            continue
        field_def: dict[str, Any] = {
            "name": str(name),
            "description": str(prop_schema.get("description", "")),
            "required": name in required_set,
            "selector": _json_schema_to_ha_selector(prop_schema),
        }
        if "default" in prop_schema:
            field_def["default"] = copy.deepcopy(prop_schema["default"])
        fields[str(name)] = field_def

    return {
        "domain": domain,
        "service": service,
        "name": spec.title,
        "description": spec.description,
        "fields": fields,
        "risk_level": spec.risk_level,
        "requires_confirmation": spec.requires_confirmation,
    }


def to_android_app_function_spec(spec: CapabilitySpec) -> dict[str, Any]:
    """Convert a ``CapabilitySpec`` to Android 17/18 ``@AppFunction`` / ``FaserfAgentToolSpec`` JSON."""
    return {
        "functionId": spec.id,
        "title": spec.title,
        "description": spec.description,
        "parametersSchemaJson": json.dumps(
            spec.parameters, sort_keys=True, ensure_ascii=False
        ),
        "locusTag": spec.locus_tag or f"faserf.capability.{spec.id}",
        "riskLevel": spec.risk_level,
        "requiresConfirmation": spec.requires_confirmation,
    }


__all__ = [
    "CAPABILITY_PLATFORMS",
    "MCP_PROTOCOL_VERSION",
    "RISK_LEVELS",
    "CapabilitySpec",
    "load_capability_manifest",
    "to_android_app_function_spec",
    "to_ha_service_schema",
    "to_mcp_tool",
    "validate_capability_manifest",
]
