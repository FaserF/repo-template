#!/usr/bin/env python3
"""Centralized strict Plugin Standard v2.0 validator (zero external deps, no v1.0 compat)."""

from __future__ import annotations

import argparse
import json
import re
import sys
import xml.etree.ElementTree as ET
from pathlib import Path
from typing import Any

_SELF_DIR = str(Path(__file__).resolve().parent)
if _SELF_DIR not in sys.path:
    sys.path.insert(0, _SELF_DIR)

from plugin_defaults import ISO_DATE_RE, SLUG_RE, apply_manifest_defaults  # noqa: E402
from plugin_quality_score import (  # noqa: E402
    QUALITY_TIER_ORDER,
    compute_plugin_quality,
    detect_dependency_cycles,
    format_quality_summary,
    validate_system_component,
)

REQUIRED_PLUGIN_FILES = (
    "config.yaml", "DOCS.md", "README.md", "icon.svg",
    "translations/en.yaml", "translations/de.yaml",
)
LEGACY_BRAND_TOKENS = ("Smart Home Launcher", "SmartHome Launcher")
PLACEHOLDER_DOC_RE = re.compile(r"(\bTODO\b|\bTBD\b|\{\{[^}]+\}\})")
SETUP_HEADING_RE = re.compile(r"^##\s+.*(setup|prerequisite|install|requirement)", re.IGNORECASE)
DETAIL_HEADING_RE = re.compile(r"^##\s+.*(config|option|usage|secret|quick\s*start|feature|hook)", re.IGNORECASE)
SUPPORTED_SCHEMA_VERSION = "2.1"
__version__ = "12.6.10"
VALID_KINDS = frozenset({
    "virtual_app", "audio_provider", "media_provider",
    "interface", "system_feature", "hybrid", "autonomous_assistant",
    "notification_source", "update_source",
})
VALID_INTEGRATION_TYPES = frozenset({
    "core_system", "hub", "service", "device", "virtual_app", "assistant", "source",
})
VALID_IOT_CLASSES = frozenset({
    "local_push", "local_polling", "cloud_polling", "cloud_push", "calculated", "assumed_state",
})
VALID_QUALITY_SCALES = frozenset({"internal", "platinum", "gold", "silver", "bronze"})
INTERNAL_DOC_HEADINGS = (
    "## Entities & State",
    "## Actions & Services",
    "## Diagnostics & Troubleshooting",
)
VALID_PLATFORMS = frozenset({"android_tv", "android_phone", "windows", "web"})
VALID_AVAILABILITY = frozenset({"core_os", "default_on", "opt_in"})
VALID_PRESETS = frozenset({"minimal_standalone", "default", "faserf_default"})
VALID_PLATFORM_CAPABILITIES = frozenset({"native", "remote_relay", "unsupported"})
VALID_FACETS = frozenset({
    "home_shelves", "virtual_app", "audio_provider",
    "media_provider", "connector_interface", "search_provider",
    "notification_assistant", "notification_source", "update_source", "inline_preview",
})


def _parse_scalar(raw: str) -> Any:
    val = raw.strip()
    if (val.startswith('"') and val.endswith('"')) or (val.startswith("'") and val.endswith("'")):
        return val[1:-1]
    low = val.lower()
    if low == "true":
        return True
    if low == "false":
        return False
    if val == "[]":
        return []
    try:
        return int(val)
    except ValueError:
        return val


def parse_simple_yaml(text: str) -> dict[str, Any]:
    """Parse nested maps and string lists for config.yaml and translation files."""
    lines = [
        (len(raw) - len(raw.lstrip(" ")), raw.strip())
        for raw in text.splitlines()
        if raw.strip() and not raw.lstrip().startswith("#")
    ]
    root: dict[str, Any] = {}
    stack: list[tuple[int, Any]] = [(-1, root)]
    for idx, (indent, line) in enumerate(lines):
        while len(stack) > 1 and indent <= stack[-1][0]:
            stack.pop()
        parent = stack[-1][1]
        if line.startswith("- "):
            if not isinstance(parent, list):
                raise ValueError(f"Unexpected list item: {line}")
            parent.append(_parse_scalar(line[2:]))
            continue
        if ":" not in line:
            raise ValueError(f"Invalid YAML line: {line}")
        key, rest = line.split(":", 1)
        key, rest = key.strip(), rest.strip()
        if rest == "":
            is_list = (
                idx + 1 < len(lines)
                and lines[idx + 1][0] > indent
                and lines[idx + 1][1].startswith("- ")
            )
            child: Any = [] if is_list else {}
            parent[key] = child
            stack.append((indent, child))
        else:
            parent[key] = _parse_scalar(rest)
    return root


def _leaf_keys(node: dict[str, Any], prefix: str = "") -> set[str]:
    keys: set[str] = set()
    for k, v in node.items():
        path = f"{prefix}.{k}" if prefix else k
        if isinstance(v, dict):
            keys.update(_leaf_keys(v, path))
        else:
            keys.add(path)
    return keys


def _validate_svg(path: Path, errors: list[str]) -> None:
    try:
        root = ET.fromstring(path.read_text(encoding="utf-8"))
    except (ET.ParseError, OSError) as exc:
        errors.append(f"{path}: invalid SVG ({exc})")
        return
    if not root.tag.endswith("svg"):
        errors.append(f"{path}: root element is '{root.tag}', expected svg")


def _validate_v21_metadata(label: str, data: dict[str, Any], errors: list[str]) -> None:
    kind = data.get("kind")
    if kind not in VALID_KINDS:
        errors.append(f"{label}: invalid kind {kind!r} (expected one of {sorted(VALID_KINDS)})")

    platforms = data.get("platforms")
    if not isinstance(platforms, list) or not platforms:
        errors.append(f"{label}: platforms must be a non-empty list")
    else:
        invalid = [p for p in platforms if p not in VALID_PLATFORMS]
        if invalid:
            errors.append(f"{label}: invalid platform(s) {invalid}")
        if len(set(platforms)) != len(platforms):
            errors.append(f"{label}: duplicate entries in platforms {platforms}")

    facets = data.get("facets")
    if not isinstance(facets, list):
        errors.append(f"{label}: facets must be a list")
    else:
        invalid_f = [f for f in facets if f not in VALID_FACETS]
        if invalid_f:
            errors.append(f"{label}: invalid facet(s) {invalid_f}")

    if not isinstance(data.get("default_enabled"), bool):
        errors.append(f"{label}: default_enabled must be a boolean")

    availability = data.get("availability", "default_on")
    if availability not in VALID_AVAILABILITY:
        errors.append(f"{label}: invalid availability {availability!r}")
    preset_defaults = data.get("preset_defaults")
    if availability == "opt_in" and not isinstance(preset_defaults, dict):
        errors.append(f"{label}: opt_in plugins must define preset_defaults mapping")
    elif preset_defaults is not None:
        if not isinstance(preset_defaults, dict):
            errors.append(f"{label}: preset_defaults must be a mapping")
        else:
            bad_p = sorted(set(preset_defaults) - VALID_PRESETS)
            if bad_p:
                errors.append(f"{label}: unknown preset_defaults key(s) {bad_p}")
            if availability == "opt_in" and set(preset_defaults) != VALID_PRESETS:
                errors.append(f"{label}: opt_in preset_defaults must cover {sorted(VALID_PRESETS)}")
            for pk, pv in preset_defaults.items():
                if not isinstance(pv, bool):
                    errors.append(f"{label}: preset_defaults.{pk} must be a boolean")

    plat_caps = data.get("platform_capabilities")
    if plat_caps is not None:
        if not isinstance(plat_caps, dict):
            errors.append(f"{label}: platform_capabilities must be a mapping")
        else:
            for pk, pv in plat_caps.items():
                if pk not in VALID_PLATFORMS:
                    errors.append(f"{label}: invalid platform_capabilities key {pk!r}")
                if pv not in VALID_PLATFORM_CAPABILITIES:
                    errors.append(f"{label}: invalid platform_capabilities.{pk} value {pv!r}")

    if data.get("core_protected") is True and data.get("removable") is True:
        errors.append(f"{label}: core_protected=true cannot set removable=true")
    if availability == "default_on" and data.get("default_enabled") is False:
        errors.append(f"{label}: availability='default_on' conflicts with default_enabled=false")

    it = data.get("integration_type")
    if it not in VALID_INTEGRATION_TYPES:
        errors.append(f"{label}: invalid integration_type {it!r} (expected one of {sorted(VALID_INTEGRATION_TYPES)})")
    iot = data.get("iot_class")
    if iot not in VALID_IOT_CLASSES:
        errors.append(f"{label}: invalid iot_class {iot!r} (expected one of {sorted(VALID_IOT_CLASSES)})")
    qs = data.get("quality_scale")
    if qs not in VALID_QUALITY_SCALES:
        errors.append(f"{label}: invalid quality_scale {qs!r} (expected one of {sorted(VALID_QUALITY_SCALES)})")


def _validate_ha_fields(label: str, data: dict[str, Any], errors: list[str]) -> None:
    """Validate optional/required HA-style entities, actions, and events in config.yaml."""
    for field in ("entities", "events"):
        val = data.get(field)
        if val is not None and (not isinstance(val, list) or not all(isinstance(x, str) for x in val)):
            errors.append(f"{label}: '{field}' must be a list of strings")
    actions = data.get("actions")
    if actions is not None:
        if not isinstance(actions, dict):
            errors.append(f"{label}: 'actions' must be a mapping of 'domain.action: description'")
        else:
            for ak, av in actions.items():
                if "." not in str(ak) or not isinstance(av, str):
                    errors.append(f"{label}: invalid action entry {ak!r} (expected 'domain.action: description')")
    is_internal = data.get("integration_type") == "core_system" or data.get("quality_scale") == "internal"
    if is_internal and (not isinstance(actions, dict) or not actions):
        errors.append(f"{label}: core_system/internal plugins must declare non-empty 'actions'")


def _validate_plugin_docs(pdir: Path, slug: str, errors: list[str], *, require_internal_sections: bool = False) -> None:
    """Validate plugin README.md and DOCS.md quality, headings, placeholders, and branding."""
    readme_file = pdir / "README.md"
    if readme_file.is_file():
        readme_text = readme_file.read_text(encoding="utf-8")
        non_empty = [ln.strip() for ln in readme_text.splitlines() if ln.strip()]
        if not non_empty or not non_empty[0].startswith("# "):
            errors.append(f"{slug}/README.md: must start with an H1 heading ('# ...')")
        if len(non_empty) < 4:
            errors.append(f"{slug}/README.md: too short ({len(non_empty)} non-empty lines; minimum 4)")
        if PLACEHOLDER_DOC_RE.search(readme_text):
            errors.append(f"{slug}/README.md: contains unresolved placeholder (TODO/TBD/{{{{...}}}})")
        for legacy in LEGACY_BRAND_TOKENS:
            if legacy in readme_text:
                errors.append(f"{slug}/README.md: contains legacy brand name '{legacy}' (use 'Cevlon')")

    docs_file = pdir / "DOCS.md"
    if docs_file.is_file():
        docs_text = docs_file.read_text(encoding="utf-8")
        non_empty = [ln.strip() for ln in docs_text.splitlines() if ln.strip()]
        if not non_empty or not non_empty[0].startswith("# "):
            errors.append(f"{slug}/DOCS.md: must start with an H1 heading ('# ...')")
        if len(non_empty) < 10:
            errors.append(f"{slug}/DOCS.md: too short ({len(non_empty)} non-empty lines; minimum 10)")
        h2_lines = [ln for ln in non_empty if ln.startswith("## ")]
        if len(h2_lines) < 2:
            errors.append(f"{slug}/DOCS.md: must contain at least 2 '## ' sections")
        if not any(SETUP_HEADING_RE.match(ln) for ln in h2_lines):
            errors.append(f"{slug}/DOCS.md: missing a setup/prerequisites/installation '## ' section")
        if not any(DETAIL_HEADING_RE.match(ln) for ln in h2_lines):
            errors.append(f"{slug}/DOCS.md: missing a configuration/options/secrets/usage '## ' section")
        if PLACEHOLDER_DOC_RE.search(docs_text):
            errors.append(f"{slug}/DOCS.md: contains unresolved placeholder (TODO/TBD/{{{{...}}}})")
        for legacy in LEGACY_BRAND_TOKENS:
            if legacy in docs_text:
                errors.append(f"{slug}/DOCS.md: contains legacy brand name '{legacy}' (use 'Cevlon')")
        if require_internal_sections:
            for req_h in INTERNAL_DOC_HEADINGS:
                if req_h not in h2_lines:
                    errors.append(f"{slug}/DOCS.md: core_system/internal plugin missing '{req_h}' section")


def validate_plugin_bundle(
    pdir: Path,
    slug: str,
    errors: list[str],
    *,
    known_slugs: set[str] | None = None,
    require_js: bool = False,
) -> dict[str, Any]:
    """Validate a single Plugin Standard v2.1 directory."""
    if not SLUG_RE.match(slug):
        errors.append(f"{slug}: invalid slug (must match {SLUG_RE.pattern})")
    if not pdir.is_dir():
        errors.append(f"{slug}: missing plugin directory {pdir}")
        return {}
    for rel in REQUIRED_PLUGIN_FILES:
        if not (pdir / rel).is_file():
            errors.append(f"{slug}: missing required file '{rel}'")
    icon_file = pdir / "icon.svg"
    if icon_file.is_file():
        _validate_svg(icon_file, errors)

    cfg_file = pdir / "config.yaml"
    if not cfg_file.is_file():
        _validate_plugin_docs(pdir, slug, errors)
        return {}
    try:
        cfg = apply_manifest_defaults(parse_simple_yaml(cfg_file.read_text(encoding="utf-8")))
    except (OSError, ValueError) as exc:
        errors.append(f"{slug}/config.yaml: {exc}")
        return {}

    sv = str(cfg.get("schema_version", ""))
    if sv != SUPPORTED_SCHEMA_VERSION:
        errors.append(f"{slug}/config.yaml: schema_version must be '{SUPPORTED_SCHEMA_VERSION}' (got {sv!r}; v1.0/v2.0 unsupported)")
    _validate_v21_metadata(f"{slug}/config.yaml", cfg, errors)
    _validate_ha_fields(f"{slug}/config.yaml", cfg, errors)
    validate_system_component(f"{slug}/config.yaml", cfg, known_slugs, errors)
    is_internal = cfg.get("integration_type") == "core_system" or cfg.get("quality_scale") == "internal"
    _validate_plugin_docs(pdir, slug, errors, require_internal_sections=is_internal)

    options = cfg.get("options") if isinstance(cfg.get("options"), dict) else {}
    if isinstance(cfg.get("default_enabled"), bool) and "enabled" in options:
        if bool(options["enabled"]) != cfg["default_enabled"]:
            errors.append(f"{slug}/config.yaml: default_enabled conflicts with options.enabled")

    for dep in cfg.get("requires_plugins", []) if isinstance(cfg.get("requires_plugins"), list) else []:
        if known_slugs is not None and dep not in known_slugs:
            errors.append(f"{slug}/config.yaml: unknown requires_plugins dependency {dep!r}")

    engine = str(cfg.get("engine", "")).strip()
    if (require_js or engine.startswith("js:")) and not (pdir / "plugin.js").is_file():
        errors.append(f"{slug}: engine '{engine}' requires 'plugin.js'")

    en_file, de_file = pdir / "translations/en.yaml", pdir / "translations/de.yaml"
    if en_file.is_file() and de_file.is_file():
        en_keys = _leaf_keys(parse_simple_yaml(en_file.read_text(encoding="utf-8")))
        de_keys = _leaf_keys(parse_simple_yaml(de_file.read_text(encoding="utf-8")))
        if en_keys != de_keys:
            errors.append(f"{slug}: EN/DE translation mismatch (diff={sorted(en_keys ^ de_keys)})")
        for opt_key in options:
            if f"configuration.{opt_key}.name" not in en_keys:
                errors.append(f"{slug}: missing translation configuration.{opt_key}.name")
        for sec_key in cfg.get("secrets", []) if isinstance(cfg.get("secrets"), list) else []:
            if f"secrets.{sec_key}.name" not in en_keys:
                errors.append(f"{slug}: missing translation secrets.{sec_key}.name")
    return cfg


def _check_entry(slug: str, meta: Any, errors: list[str]) -> None:
    if not isinstance(meta, dict):
        errors.append(f"changelog-cache.json[{slug}]: entry must be an object")
        return
    for dk in ("updated_at", "created_at"):
        val = str(meta.get(dk) or "")
        if val and not ISO_DATE_RE.match(val):
            errors.append(f"changelog-cache.json[{slug}].{dk}: invalid ISO date {val!r}")
    if not isinstance(meta.get("changelog"), list):
        errors.append(f"changelog-cache.json[{slug}].changelog: must be a list")


def validate_changelog_cache(plugins_dir: Path, known_slugs: set[str], errors: list[str]) -> None:
    """Validate plugins/changelog-cache.json strictly against schema v2.1."""
    cache_path = plugins_dir / "changelog-cache.json"
    if not cache_path.is_file():
        return
    try:
        cache = json.loads(cache_path.read_text(encoding="utf-8"))
    except (json.JSONDecodeError, OSError) as exc:
        errors.append(f"changelog-cache.json: invalid JSON ({exc})")
        return
    cached_plugins = cache.get("plugins") if isinstance(cache, dict) and cache.get("schema_version") == SUPPORTED_SCHEMA_VERSION else None
    if not isinstance(cached_plugins, dict):
        errors.append(f"changelog-cache.json: requires schema_version='{SUPPORTED_SCHEMA_VERSION}' and 'plugins' object")
        return
    missing = sorted(s for s in known_slugs if s and s not in cached_plugins)
    if missing:
        errors.append(f"changelog-cache.json: missing plugin slug(s) {missing}")
    raw_text = cache_path.read_text(encoding="utf-8").lower()
    errors.extend(f"changelog-cache.json: forbidden private marker '{m}' found" for m in ("100.64.", "tailnet.") if m in raw_text)
    for slug, meta in cached_plugins.items():
        _check_entry(slug, meta, errors)


def validate_plugins_dir(
    plugins_dir: Path,
    *,
    required_slugs: list[str] | None = None,
    validate_examples: bool = True,
    require_changelog_cache: bool = False,
    enforce_quality_scale: bool = False,
    write_scores: bool = False,
    quality_report: list[dict[str, Any]] | None = None,
) -> list[str]:
    """Validate a Plugin Standard v2.1 repository directory."""
    errors: list[str] = []
    repo_file = plugins_dir / "repository.json"
    if not repo_file.is_file():
        return [f"Missing {repo_file}"]
    try:
        repo = json.loads(repo_file.read_text(encoding="utf-8"))
    except (json.JSONDecodeError, OSError) as exc:
        return [f"Invalid repository.json: {exc}"]

    for field in ("name", "url", "maintainer", "schema_version", "channels", "plugins"):
        if field not in repo:
            errors.append(f"repository.json missing field '{field}'")
    if str(repo.get("schema_version", "")) != SUPPORTED_SCHEMA_VERSION:
        errors.append(f"repository.json schema_version must be '{SUPPORTED_SCHEMA_VERSION}' (got {repo.get('schema_version')!r})")

    entries = repo.get("plugins", [])
    known_slugs = {str(e.get("slug", "")).strip() for e in entries if isinstance(e, dict)}
    seen: set[str] = set()
    sys_dep_graph: dict[str, list[str]] = {}
    scores_changed = False
    for entry in entries:
        if not isinstance(entry, dict):
            continue
        slug = str(entry.get("slug", "")).strip()
        if slug in seen:
            errors.append(f"repository.json duplicate plugin slug '{slug}'")
        seen.add(slug)
        _validate_v21_metadata(f"repository.json[{slug}]", entry, errors)
        pdir = plugins_dir / str(entry.get("path", slug))
        cfg = validate_plugin_bundle(pdir, slug, errors, known_slugs=known_slugs)
        sc = cfg.get("system_component") if isinstance(cfg, dict) else None
        if isinstance(sc, dict) and isinstance(sc.get("system_dependencies"), list):
            sys_dep_graph[slug] = [str(d) for d in sc["system_dependencies"] if str(d).strip()]
        if cfg:
            q = compute_plugin_quality(pdir, cfg, entry)
            if quality_report is not None:
                quality_report.append({"slug": slug, **q})
            declared = q["declared_scale"]
            if (
                enforce_quality_scale
                and declared != "internal"
                and declared in QUALITY_TIER_ORDER
                and QUALITY_TIER_ORDER[q["scale"]] < QUALITY_TIER_ORDER[declared]
            ):
                errors.append(
                    f"{slug}: quality_scale '{declared}' exceeds computed '{q['scale']}' (score={q['score']})"
                )
            if write_scores and (
                entry.get("quality_score") != q["score"] or entry.get("computed_quality_scale") != q["scale"]
            ):
                entry["quality_score"] = q["score"]
                entry["computed_quality_scale"] = q["scale"]
                scores_changed = True
    detect_dependency_cycles(sys_dep_graph, errors)
    if write_scores and scores_changed and not errors:
        repo_file.write_text(json.dumps(repo, indent=2, ensure_ascii=False) + "\n", encoding="utf-8")

    if required_slugs:
        for req in required_slugs:
            if req not in seen:
                errors.append(f"repository.json missing required plugin '{req}'")
        for child in sorted(plugins_dir.iterdir()):
            if not child.is_dir() or child.name in {"examples", "audio-extensions"}:
                continue
            if (child / "config.yaml").is_file() and child.name not in seen:
                errors.append(f"plugins/{child.name}: orphan plugin dir missing from repository.json")

    if validate_examples and (plugins_dir / "examples").is_dir():
        for child in sorted((plugins_dir / "examples").iterdir()):
            if child.is_dir() and (child / "config.yaml").is_file():
                cfg = validate_plugin_bundle(child, child.name, errors, known_slugs=known_slugs, require_js=True)
                if cfg and cfg.get("builtin") is not False:
                    errors.append(f"examples/{child.name}/config.yaml: must set builtin=false")

    if require_changelog_cache and not (plugins_dir / "changelog-cache.json").is_file():
        errors.append("Missing required changelog-cache.json")
    validate_changelog_cache(plugins_dir, known_slugs, errors)
    return errors


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description="Validate Plugin Standard v2.1 repository.")
    parser.add_argument("--plugins-dir", type=Path, default=Path.cwd() / "plugins")
    parser.add_argument("--required-slugs-file", type=Path, default=None)
    parser.add_argument("--no-examples", action="store_true")
    parser.add_argument("--require-changelog-cache", action="store_true")
    parser.add_argument("--enforce-quality-scale", action="store_true")
    parser.add_argument("--write-scores", action="store_true")
    args = parser.parse_args(argv)
    required: list[str] | None = None
    if args.required_slugs_file and args.required_slugs_file.is_file():
        data = json.loads(args.required_slugs_file.read_text(encoding="utf-8"))
        required = list(data) if isinstance(data, list) else list(data.get("required_slugs", []))
    q_report: list[dict[str, Any]] = []
    errors = validate_plugins_dir(
        args.plugins_dir.resolve(),
        required_slugs=required,
        validate_examples=not args.no_examples,
        require_changelog_cache=args.require_changelog_cache,
        enforce_quality_scale=args.enforce_quality_scale,
        write_scores=args.write_scores,
        quality_report=q_report,
    )
    for line in format_quality_summary(q_report):
        print(line)
    if errors:
        print("\n".join(errors), file=sys.stderr)
        print(f"validate_plugins: FAILED ({len(errors)} error(s))", file=sys.stderr)
        return 1
    print(f"validate_plugins: OK ({args.plugins_dir.resolve()})")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
