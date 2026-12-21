"""Shared loader for canonical `tests/fixtures/demo-data.json` fixtures.

Allows pytest suites, Vitest panel tests, and the Astro Starlight GitHub Pages
`/preview/` workbench to consume the exact same dummy data as a single source of truth.
"""

from __future__ import annotations

import copy
import json
from pathlib import Path
from typing import Any

DEFAULT_FIXTURE_CANDIDATES: tuple[str, ...] = (
    "tests/fixtures/demo-data.json",
    "frontend/fixtures/demo-data.json",
)


def resolve_demo_fixture_path(root_or_file: str | Path) -> Path:
    """Resolve a fixture JSON file from either a direct file path or a repository root."""
    target = Path(root_or_file)
    if target.is_file():
        return target
    for rel in DEFAULT_FIXTURE_CANDIDATES:
        candidate = target / rel
        if candidate.is_file():
            return candidate
    raise FileNotFoundError(
        f"No demo-data.json fixture found under {target} "
        f"(checked {', '.join(DEFAULT_FIXTURE_CANDIDATES)})"
    )


def load_demo_fixture(
    root_or_file: str | Path, *, scenario: str | None = None
) -> dict[str, Any]:
    """Load and optionally apply a named scenario patch to a `demo-data.json` fixture."""
    path = resolve_demo_fixture_path(root_or_file)
    data = json.loads(path.read_text(encoding="utf-8"))
    if not isinstance(data, dict):
        raise ValueError(f"Demo fixture must be a JSON object: {path}")
    if scenario:
        data = apply_demo_scenario(data, scenario)
    return data


def apply_demo_scenario(fixture: dict[str, Any], scenario_id: str) -> dict[str, Any]:
    """Return a deep copy of `fixture` with the named scenario's state/WS overrides applied."""
    scenarios = fixture.get("scenarios") or {}
    if scenario_id not in scenarios:
        raise KeyError(f"Unknown demo scenario {scenario_id!r}")
    out = copy.deepcopy(fixture)
    patch = scenarios[scenario_id]
    states = out.setdefault("states", {})
    for entity_id, override in (patch.get("states") or {}).items():
        current = states.get(
            entity_id, {"entity_id": entity_id, "state": "unknown", "attributes": {}}
        )
        merged_attrs = {
            **current.get("attributes", {}),
            **override.get("attributes", {}),
        }
        states[entity_id] = {
            **current,
            **override,
            "entity_id": entity_id,
            "attributes": merged_attrs,
        }
    if patch.get("ws_responses"):
        out.setdefault("ws_responses", {}).update(copy.deepcopy(patch["ws_responses"]))
    return out


def build_mock_hass_states(fixture: dict[str, Any]) -> dict[str, dict[str, Any]]:
    """Return a clean deep-copied `entity_id -> state_dict` mapping ready for pytest hass setup."""
    raw = fixture.get("states") or {}
    result: dict[str, dict[str, Any]] = {}
    for entity_id, state_obj in raw.items():
        if not isinstance(state_obj, dict):
            continue
        result[entity_id] = {
            "entity_id": entity_id,
            "state": str(state_obj.get("state", "unknown")),
            "attributes": copy.deepcopy(state_obj.get("attributes") or {}),
        }
    return result
