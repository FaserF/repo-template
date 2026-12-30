#!/usr/bin/env python3
"""Deterministic Plugin Standard v2.1 quality scorer & system_component validator (pure stdlib)."""

from __future__ import annotations

import re
import xml.etree.ElementTree as ET
from pathlib import Path
from typing import Any

__version__ = "12.6.10"

QUALITY_TIER_ORDER: dict[str, int] = {
    "bronze": 0,
    "silver": 1,
    "gold": 2,
    "platinum": 3,
}
VALID_LIFECYCLE_HOOKS = frozenset({"pre_init", "post_init", "pre_shutdown", "post_shutdown"})
_PLACEHOLDER_RE = re.compile(r"(\bTODO\b|\bTBD\b|\{\{[^}]+\}\})")
_CODE_BLOCK_RE = re.compile(r"```")
_JS_EXPORT_RE = re.compile(r"\bfunction\s+on[A-Z]\w*\s*\(")
_SECRET_KEY_RE = re.compile(r"(token|secret|password|api_?key|private_?key)", re.IGNORECASE)


def score_to_scale(score: int) -> str:
    """Map a 0..100 numeric score to a quality tier."""
    clamped = max(0, min(100, int(score)))
    if clamped >= 90:
        return "platinum"
    if clamped >= 70:
        return "gold"
    if clamped >= 40:
        return "silver"
    return "bronze"


def _leaf_keys(node: dict[str, Any], prefix: str = "") -> set[str]:
    keys: set[str] = set()
    for k, v in node.items():
        path = f"{prefix}.{k}" if prefix else str(k)
        if isinstance(v, dict):
            keys.update(_leaf_keys(v, path))
        else:
            keys.add(path)
    return keys


def _parse_yaml_safe(path: Path) -> dict[str, Any]:
    """Minimal nested YAML reader matching validate_plugins.parse_simple_yaml."""
    if not path.is_file():
        return {}
    try:
        from validate_plugins import parse_simple_yaml

        return parse_simple_yaml(path.read_text(encoding="utf-8"))
    except (ImportError, OSError, ValueError):
        return {}


def _score_manifest(cfg: dict[str, Any], repo_entry: dict[str, Any] | None) -> tuple[int, list[str]]:
    pts = 0
    warns: list[str] = []
    if str(cfg.get("schema_version", "")) == "2.1":
        pts += 4
    else:
        warns.append("schema_version is not 2.1")
    for req in ("integration_type", "iot_class", "kind", "platforms", "facets"):
        if cfg.get(req) is not None:
            pts += 1
    if isinstance(cfg.get("entities"), list) and cfg["entities"]:
        pts += 3
    if isinstance(cfg.get("actions"), dict) and cfg["actions"]:
        pts += 3
    if isinstance(cfg.get("events"), list) and cfg["events"]:
        pts += 2
    if isinstance(cfg.get("platform_capabilities"), dict) or isinstance(cfg.get("preset_defaults"), dict):
        pts += 2
    elif repo_entry and repo_entry.get("availability") == "default_on":
        pts += 1
    if str(cfg.get("description") or "").strip():
        pts += 1
    return min(20, pts), warns


def _score_docs(plugin_dir: Path) -> tuple[int, list[str]]:
    pts = 0
    warns: list[str] = []
    readme = plugin_dir / "README.md"
    docs = plugin_dir / "DOCS.md"
    if readme.is_file():
        rtxt = readme.read_text(encoding="utf-8")
        lines = [ln for ln in rtxt.splitlines() if ln.strip()]
        if lines and lines[0].startswith("# "):
            pts += 2
        if len(lines) >= 6:
            pts += 2
        if not _PLACEHOLDER_RE.search(rtxt):
            pts += 1
    else:
        warns.append("missing README.md")

    if docs.is_file():
        dtxt = docs.read_text(encoding="utf-8")
        lines = [ln for ln in dtxt.splitlines() if ln.strip()]
        h2_count = sum(1 for ln in lines if ln.startswith("## "))
        if lines and lines[0].startswith("# "):
            pts += 3
        if len(lines) >= 20:
            pts += 4
        elif len(lines) >= 12:
            pts += 2
        if h2_count >= 3:
            pts += 3
        elif h2_count >= 2:
            pts += 2
        if len(_CODE_BLOCK_RE.findall(dtxt)) >= 2:
            pts += 3
        if not _PLACEHOLDER_RE.search(dtxt):
            pts += 2
        else:
            warns.append("DOCS.md contains placeholder text")
    else:
        warns.append("missing DOCS.md")
    return min(20, pts), warns


def _score_i18n(plugin_dir: Path, cfg: dict[str, Any]) -> tuple[int, list[str]]:
    warns: list[str] = []
    en_path = plugin_dir / "translations" / "en.yaml"
    de_path = plugin_dir / "translations" / "de.yaml"
    if not (en_path.is_file() and de_path.is_file()):
        return 0, ["missing EN/DE translation file(s)"]
    en_keys = _leaf_keys(_parse_yaml_safe(en_path))
    de_keys = _leaf_keys(_parse_yaml_safe(de_path))
    pts = 0
    if en_keys and en_keys == de_keys:
        pts += 7
    elif en_keys & de_keys:
        pts += 3
        warns.append("EN/DE translation key mismatch")

    options = cfg.get("options") if isinstance(cfg.get("options"), dict) else {}
    secrets = cfg.get("secrets") if isinstance(cfg.get("secrets"), list) else []
    needed = [f"configuration.{k}" for k in options] + [f"secrets.{k}" for k in secrets]
    if not needed:
        pts += 8
    else:
        names_ok = sum(1 for p in needed if f"{p}.name" in en_keys)
        descs_ok = sum(1 for p in needed if f"{p}.description" in en_keys)
        pts += round(4 * (names_ok / len(needed)))
        pts += round(4 * (descs_ok / len(needed)))
        if descs_ok < len(needed):
            warns.append("some options/secrets lack translation descriptions")
    return min(15, pts), warns


def _score_security(plugin_dir: Path, cfg: dict[str, Any]) -> tuple[int, list[str]]:
    pts = 0
    warns: list[str] = []
    perms = cfg.get("permissions")
    if isinstance(perms, list):
        pts += 4
    domains = cfg.get("allowed_domains")
    if isinstance(domains, list):
        if any(str(d).strip() == "*" for d in domains):
            warns.append("wildcard '*' in allowed_domains")
        else:
            pts += 5
    options = cfg.get("options") if isinstance(cfg.get("options"), dict) else {}
    secrets = set(cfg.get("secrets") or []) if isinstance(cfg.get("secrets"), list) else set()
    leaked_opts = [k for k in options if _SECRET_KEY_RE.search(str(k)) and k not in secrets]
    if not leaked_opts:
        pts += 6
    else:
        warns.append(f"secret-like key(s) in options instead of secrets: {leaked_opts}")
    icon = plugin_dir / "icon.svg"
    if icon.is_file():
        try:
            root = ET.fromstring(icon.read_text(encoding="utf-8"))
            if root.tag.endswith("svg"):
                pts += 5
        except (ET.ParseError, OSError):
            warns.append("invalid icon.svg")
    return min(20, pts), warns


def _score_code_and_hygiene(plugin_dir: Path, cfg: dict[str, Any]) -> tuple[int, list[str]]:
    pts = 0
    warns: list[str] = []
    engine = str(cfg.get("engine") or "").strip()
    if engine.startswith("js:"):
        js_file = plugin_dir / "plugin.js"
        if js_file.is_file():
            txt = js_file.read_text(encoding="utf-8")
            pts += 10
            if _JS_EXPORT_RE.search(txt):
                pts += 8
            if "SPDX-License-Identifier" in txt or len(txt.splitlines()) >= 10:
                pts += 3
        else:
            warns.append("missing plugin.js for js: engine")
    elif engine.startswith("native:"):
        pts += 15
        if isinstance(cfg.get("actions"), dict) and cfg["actions"]:
            pts += 4
        if (plugin_dir / "config.yaml").is_file() and (plugin_dir / "DOCS.md").is_file():
            pts += 2
    else:
        warns.append(f"unknown engine prefix: {engine!r}")

    oversized = [
        p.name
        for p in plugin_dir.rglob("*")
        if p.is_file()
        and p.suffix in {".js", ".py", ".md", ".yaml", ".yml", ".svg"}
        and len(p.read_text(encoding="utf-8", errors="replace").splitlines()) > 500
    ]
    if not oversized:
        pts += 4
    else:
        warns.append(f"file(s) exceed 500 lines: {oversized}")
    return min(25, pts), warns


def compute_plugin_quality(
    plugin_dir: Path,
    cfg: dict[str, Any],
    repo_entry: dict[str, Any] | None = None,
) -> dict[str, Any]:
    """Compute a deterministic 0..100 quality score and tier for a v2.1 plugin."""
    declared = str(cfg.get("quality_scale") or (repo_entry or {}).get("quality_scale") or "").strip().lower()
    if declared == "internal" or (cfg.get("integration_type") == "core_system" and declared == "internal"):
        return {
            "score": 100,
            "scale": "internal",
            "declared_scale": "internal",
            "breakdown": {
                "manifest": 20,
                "docs": 20,
                "i18n": 15,
                "security": 20,
                "code_hygiene": 25,
            },
            "warnings": [],
        }

    m_pts, m_w = _score_manifest(cfg, repo_entry)
    d_pts, d_w = _score_docs(plugin_dir)
    i_pts, i_w = _score_i18n(plugin_dir, cfg)
    s_pts, s_w = _score_security(plugin_dir, cfg)
    c_pts, c_w = _score_code_and_hygiene(plugin_dir, cfg)
    total = max(0, min(100, m_pts + d_pts + i_pts + s_pts + c_pts))
    scale = score_to_scale(total)
    warnings = [*m_w, *d_w, *i_w, *s_w, *c_w]
    if declared in QUALITY_TIER_ORDER and QUALITY_TIER_ORDER[scale] < QUALITY_TIER_ORDER[declared]:
        warnings.append(f"computed scale '{scale}' ({total}) is below declared '{declared}'")
    return {
        "score": total,
        "scale": scale,
        "declared_scale": declared or scale,
        "breakdown": {
            "manifest": m_pts,
            "docs": d_pts,
            "i18n": i_pts,
            "security": s_pts,
            "code_hygiene": c_pts,
        },
        "warnings": warnings,
    }


def validate_system_component(
    label: str,
    cfg: dict[str, Any],
    known_slugs: set[str] | None,
    errors: list[str],
) -> None:
    """Validate optional system_component metadata block on a plugin manifest."""
    sc = cfg.get("system_component")
    if sc is None:
        return
    if not isinstance(sc, dict):
        errors.append(f"{label}: system_component must be a mapping")
        return
    order = sc.get("initialization_order", 100)
    if isinstance(order, bool) or not isinstance(order, int) or not (0 <= order <= 999):
        errors.append(f"{label}: system_component.initialization_order must be an int in 0..999")
    if "required_for_startup" in sc and not isinstance(sc["required_for_startup"], bool):
        errors.append(f"{label}: system_component.required_for_startup must be a boolean")
    deps = sc.get("system_dependencies")
    if deps is not None:
        if not isinstance(deps, list) or not all(isinstance(d, str) and d.strip() for d in deps):
            errors.append(f"{label}: system_component.system_dependencies must be a list of non-empty strings")
        elif known_slugs is not None:
            for dep in deps:
                if dep not in known_slugs:
                    errors.append(f"{label}: unknown system_component.system_dependencies entry {dep!r}")
    hooks = sc.get("lifecycle_hooks")
    if hooks is not None:
        if not isinstance(hooks, dict):
            errors.append(f"{label}: system_component.lifecycle_hooks must be a mapping")
        else:
            bad = sorted(set(hooks) - VALID_LIFECYCLE_HOOKS)
            if bad:
                errors.append(f"{label}: invalid lifecycle_hooks key(s) {bad}")
            for hk, hv in hooks.items():
                if not isinstance(hv, str) or not hv.strip():
                    errors.append(f"{label}: lifecycle_hooks.{hk} must be a non-empty string")


def detect_dependency_cycles(graph: dict[str, list[str]], errors: list[str]) -> None:
    """Detect directed cycles in plugin system_dependencies."""
    visiting: set[str] = set()
    visited: set[str] = set()

    def _dfs(node: str, trail: list[str]) -> None:
        visiting.add(node)
        for dep in graph.get(node, ()):
            if dep in visiting:
                cycle = " -> ".join([*trail[trail.index(dep):], dep]) if dep in trail else f"{node} -> {dep}"
                errors.append(f"system_component dependency cycle detected: {cycle}")
            elif dep not in visited and dep in graph:
                _dfs(dep, [*trail, dep])
        visiting.remove(node)
        visited.add(node)

    for slug in sorted(graph):
        if slug not in visited:
            _dfs(slug, [slug])


def format_quality_summary(report: list[dict[str, Any]]) -> list[str]:
    """Build compact human-readable quality score summary lines."""
    if not report:
        return []
    below = [
        r
        for r in report
        if r["declared_scale"] != "internal"
        and QUALITY_TIER_ORDER.get(r["scale"], 0) < QUALITY_TIER_ORDER.get(r["declared_scale"], 0)
    ]
    avg = round(sum(r["score"] for r in report) / len(report), 1)
    lines = [f"validate_plugins: quality avg={avg}/100 ({len(report)} plugins, {len(below)} below declared tier)"]
    for r in below:
        lines.append(f"  WARN {r['slug']}: declared={r['declared_scale']} computed={r['scale']} ({r['score']})")
    return lines
