"""HA integration (HACS / HA 2026.12+) deep static checks for /swarm-review."""

from __future__ import annotations

import json
import re
from pathlib import Path
from typing import Any

from swarm_review_profiles import IGNORE_DIRS, is_test_file

_MAX_HITS = 12
_MAX_BYTES = 300_000
_SYNC_IO_RE = re.compile(r"\b(?:\.read_text\s*\(|\.write_text\s*\(|requests\.(?:get|post|put|delete|head)\s*\(|open\s*\()")
_HASS_DATA_RE = re.compile(r"\bhass\.data\s*\[\s*DOMAIN\s*\]")
_ASYNC_DEF_RE = re.compile(r"^\s*async\s+def\s+(\w+)")
_DATA_KEY_RE = re.compile(r"\.data\.([^.]+)$")


def _safe_read(path: Path) -> str:
    try:
        if path.is_file() and path.stat().st_size <= _MAX_BYTES:
            return path.read_text(encoding="utf-8", errors="replace")
    except OSError:
        return ""
    return ""


def _safe_json(path: Path) -> dict[str, Any] | None:
    raw = _safe_read(path)
    if not raw:
        return None
    try:
        data = json.loads(raw)
        return data if isinstance(data, dict) else None
    except json.JSONDecodeError:
        return None


def _flatten_json(obj: Any, prefix: str = "") -> dict[str, str]:
    out: dict[str, str] = {}
    if isinstance(obj, dict):
        for key, val in obj.items():
            nk = f"{prefix}.{key}" if prefix else str(key)
            if isinstance(val, dict):
                out.update(_flatten_json(val, nk))
            else:
                out[nk] = "" if val is None else str(val)
    return out


def _add(bucket: list[str], rel: str, line_no: int, note: str, added: list[int]) -> None:
    if added[0] >= _MAX_HITS:
        return
    entry = f"{rel}:{line_no}: {note[:120]}" if line_no > 0 else f"{rel}: {note[:120]}"
    if entry not in bucket:
        bucket.append(entry)
        added[0] += 1


def has_ha_custom_ui(root: Path) -> bool:
    """Return True if an HA integration repo contains custom Lovelace cards, panels, or JS/TS UI."""
    cc = root / "custom_components"
    if not cc.is_dir():
        return False
    for comp in sorted(cc.iterdir()):
        if not comp.is_dir() or comp.name in IGNORE_DIRS:
            continue
        if (comp / "www").is_dir() or (comp / "frontend").is_dir():
            return True
        if any(comp.glob("*.js")) or any(comp.glob("**/*.js")):
            return True
    return False


def _check_translations(root: Path, comp: Path, ha_hits: list[str], docs_hits: list[str]) -> None:
    rel_comp = comp.relative_to(root).as_posix()
    strings_data = _safe_json(comp / "strings.json")
    en_data = _safe_json(comp / "translations" / "en.json")
    de_data = _safe_json(comp / "translations" / "de.json")
    added_ha, added_docs = [0], [0]

    if strings_data is None:
        _add(ha_hits, f"{rel_comp}/strings.json", 0, "missing or invalid strings.json", added_ha)
        return
    s_flat = _flatten_json(strings_data)
    if en_data is None:
        _add(docs_hits, f"{rel_comp}/translations/en.json", 0, "missing translations/en.json", added_docs)
    else:
        miss_en = sorted(set(s_flat) - set(_flatten_json(en_data)))
        if miss_en:
            _add(docs_hits, f"{rel_comp}/translations/en.json", 0, f"{len(miss_en)} keys missing vs strings.json (e.g. {miss_en[0]})", added_docs)
    if de_data is None:
        _add(docs_hits, f"{rel_comp}/translations/de.json", 0, "missing translations/de.json", added_docs)
    else:
        miss_de = sorted(set(s_flat) - set(_flatten_json(de_data)))
        if miss_de:
            _add(docs_hits, f"{rel_comp}/translations/de.json", 0, f"{len(miss_de)} keys missing vs strings.json (e.g. {miss_de[0]})", added_docs)

    desc_keys = {k.replace(".data_description.", ".data.") for k in s_flat if ".data_description." in k}
    missing_descs = [
        k for k in s_flat
        if ".data." in k and ".data_description." not in k and k not in desc_keys
    ]
    if missing_descs:
        sample = missing_descs[0].split(".data.")[-1]
        _add(docs_hits, f"{rel_comp}/strings.json", 0, f"{len(missing_descs)} config/options fields missing data_description (e.g. {sample})", added_docs)

    weak_descs: list[str] = []
    for k, val in s_flat.items():
        if ".data_description." not in k:
            continue
        cleaned = val.strip()
        leaf = k.rsplit(".", 1)[-1].replace("_", " ").lower()
        if not cleaned or cleaned.lower() in (leaf, "todo", "tbd", "-"):
            weak_descs.append(k.rsplit(".", 1)[-1])
    if weak_descs:
        _add(docs_hits, f"{rel_comp}/strings.json", 0, f"{len(weak_descs)} empty/key-echoing data_description entries (e.g. {weak_descs[0]})", added_docs)

    for k, val in s_flat.items():
        if _DATA_KEY_RE.search(k) and not val.strip():
            _add(docs_hits, f"{rel_comp}/strings.json", 0, f"empty label for {k}", added_docs)
            break


def _check_manifest_and_hacs(root: Path, comp: Path, ha_hits: list[str]) -> None:
    added = [0]
    rel_m = (comp / "manifest.json").relative_to(root).as_posix()
    manifest = _safe_json(comp / "manifest.json")
    if manifest is None:
        _add(ha_hits, rel_m, 0, "missing or invalid manifest.json", added)
        return
    for req_key in ("domain", "name", "version", "documentation", "issue_tracker", "iot_class"):
        if not manifest.get(req_key):
            _add(ha_hits, rel_m, 0, f"manifest.json missing required field '{req_key}'", added)
    if "quality_scale" not in manifest:
        _add(ha_hits, rel_m, 0, "manifest.json missing quality_scale metadata", added)
    if "integration_type" not in manifest:
        _add(ha_hits, rel_m, 0, "manifest.json missing integration_type metadata", added)
    if not (root / "hacs.json").is_file():
        _add(ha_hits, "hacs.json", 0, "missing hacs.json for HACS/Marketplace compatibility", added)


def _check_component_code(root: Path, comp: Path, signals: dict[str, list[str]]) -> None:
    ha_hits = signals.setdefault("ha-integration-live-ops", [])
    bugs = signals.setdefault("bugs-logic-flow", [])
    sec = signals.setdefault("security-guard", [])
    added_ha, added_bugs, added_sec = [0], [0], [0]
    rel_comp = comp.relative_to(root).as_posix()

    diag_file = comp / "diagnostics.py"
    if not diag_file.is_file():
        _add(ha_hits, f"{rel_comp}/diagnostics.py", 0, "missing diagnostics.py (HA Quality Scale silver)", added_ha)
    else:
        diag_txt = _safe_read(diag_file)
        if "async_redact_data" not in diag_txt and "TO_REDACT" not in diag_txt:
            _add(sec, f"{rel_comp}/diagnostics.py", 0, "diagnostics.py missing async_redact_data / TO_REDACT redaction", added_sec)

    uses_update_failed = False
    uses_unreachable = False
    has_reconfigure = False
    uses_runtime_data = False
    uses_hass_data = False
    hass_data_loc = ""

    for py in sorted(comp.rglob("*.py")):
        rel = py.relative_to(root).as_posix()
        if is_test_file(rel, py.name):
            continue
        text = _safe_read(py)
        if not text:
            continue
        if "UpdateFailed" in text:
            uses_update_failed = True
        if "UpdateFailedUnreachable" in text:
            uses_unreachable = True
        if "async_step_reconfigure" in text:
            has_reconfigure = True
        if "runtime_data" in text:
            uses_runtime_data = True
        if _HASS_DATA_RE.search(text) and not uses_hass_data:
            uses_hass_data = True
            hass_data_loc = rel

        in_async = False
        async_indent = -1
        for idx, line in enumerate(text.splitlines(), 1):
            stripped = line.lstrip()
            indent = len(line) - len(stripped)
            if _ASYNC_DEF_RE.match(line):
                in_async, async_indent = True, indent
            elif in_async and stripped and not stripped.startswith("#") and indent <= async_indent:
                in_async = False
            if in_async and "load_component_manifest(" in line and "executor_job" not in line and "to_thread" not in line and "async_load_component_manifest" not in line:
                _add(bugs, rel, idx, "blocking load_component_manifest() inside async def (use async_load_component_manifest)", added_bugs)
            elif in_async and _SYNC_IO_RE.search(line) and "executor_job" not in line and "to_thread" not in line and not stripped.startswith("#"):
                if "requests." in line:
                    _add(bugs, rel, idx, "blocking requests.* call inside async def (use aiohttp)", added_bugs)

    if uses_update_failed and not uses_unreachable:
        _add(ha_hits, rel_comp, 0, "uses UpdateFailed without HA 2026.12+ UpdateFailedUnreachable", added_ha)
    if not has_reconfigure:
        _add(ha_hits, f"{rel_comp}/config_flow.py", 0, "missing async_step_reconfigure (HA Quality Scale silver)", added_ha)
    if uses_hass_data and not uses_runtime_data:
        _add(ha_hits, hass_data_loc, 0, "legacy hass.data[DOMAIN] used without config_entry.runtime_data", added_ha)


def run_ha_integration_checks(repo_path: Path, signals: dict[str, list[str]]) -> None:
    """Run deep HA integration quality, translation, redaction & async hygiene checks."""
    root = Path(repo_path).resolve()
    cc = root / "custom_components"
    if not cc.is_dir():
        return
    ha_hits = signals.setdefault("ha-integration-live-ops", [])
    docs_hits = signals.setdefault("docs-readme", [])
    for comp in sorted(cc.iterdir()):
        if not comp.is_dir() or comp.name in IGNORE_DIRS or comp.name.startswith("__"):
            continue
        if not (comp / "manifest.json").is_file() and not (comp / "__init__.py").is_file():
            continue
        _check_manifest_and_hacs(root, comp, ha_hits)
        _check_translations(root, comp, ha_hits, docs_hits)
        _check_component_code(root, comp, signals)
