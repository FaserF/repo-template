#!/usr/bin/env python3
"""Deterministic generator for docs/reference/plugins-catalog.md (zero external deps, zero timestamps)."""

from __future__ import annotations

import argparse
import difflib
import json
import sys
from collections import Counter
from pathlib import Path
from typing import Any

try:
    from scripts.plugin_quality_score import compute_plugin_quality
    from scripts.validate_plugins import parse_simple_yaml
except ImportError:
    sys.path.insert(0, str(Path(__file__).resolve().parent))
    from plugin_quality_score import compute_plugin_quality  # type: ignore[no-redef]
    from validate_plugins import parse_simple_yaml  # type: ignore[no-redef]

__version__ = "12.6.10"


def _resolve_availability(cfg: dict[str, Any], entry: dict[str, Any]) -> str:
    if cfg.get("core_protected") is True or cfg.get("removable") is False:
        return "core_os"
    raw = str(cfg.get("availability") or entry.get("availability") or "").strip().lower()
    if raw in {"core_os", "default_on", "opt_in"}:
        return raw
    return "default_on" if cfg.get("default_enabled", entry.get("default_enabled", True)) else "opt_in"


def _escape_cell(text: str) -> str:
    return " ".join(str(text).replace("|", "\\|").splitlines()).strip()


def _format_preset_defaults(raw: Any) -> str:
    if not isinstance(raw, dict) or not raw:
        return "—"
    return ", ".join(f"`{k}: {str(bool(v)).lower()}`" for k, v in raw.items())


def _format_platform_caps(raw: Any) -> str:
    if not isinstance(raw, dict) or not raw:
        return "—"
    return ", ".join(f"`{k}: {v}`" for k, v in raw.items())


def _format_companions(raw: Any) -> str:
    if not isinstance(raw, list) or not raw:
        return "None"
    return ", ".join(f"`{item}`" for item in raw)


def _format_counts(counter: Counter[str], order: tuple[str, ...]) -> str:
    parts = [f"`{counter[k]}` `{k}`" for k in order if counter[k] > 0]
    for k in sorted(counter):
        if k not in order and counter[k] > 0:
            parts.append(f"`{counter[k]}` `{k}`")
    return ", ".join(parts)


def render_catalog(plugins_dir: Path, output_path: Path | None = None) -> str:
    """Render deterministic Markdown catalog from plugins/repository.json and config.yaml files."""
    repo_file = plugins_dir / "repository.json"
    if not repo_file.is_file():
        raise FileNotFoundError(f"Missing {repo_file}")
    repo = json.loads(repo_file.read_text(encoding="utf-8"))
    entries = repo.get("plugins", [])

    # Compute relative prefix from output doc location back to plugins_dir
    rel_prefix = "../../plugins"
    if output_path is not None:
        try:
            rel_dir = Path(
                __import__("os").path.relpath(plugins_dir.resolve(), output_path.resolve().parent)
            ).as_posix()
            rel_prefix = rel_dir.rstrip("/")
        except ValueError:
            rel_prefix = "../../plugins"

    kind_counts: Counter[str] = Counter()
    avail_counts: Counter[str] = Counter()
    rows: list[str] = []
    opt_in_rows: list[str] = []

    for entry in entries:
        if not isinstance(entry, dict):
            continue
        slug = str(entry.get("slug", "")).strip()
        rel_path = str(entry.get("path", slug)).strip().strip("/")
        cfg_file = plugins_dir / rel_path / "config.yaml"
        cfg = parse_simple_yaml(cfg_file.read_text(encoding="utf-8")) if cfg_file.is_file() else {}
        name = _escape_cell(cfg.get("name") or entry.get("name") or slug)
        kind = str(cfg.get("kind") or entry.get("kind") or "hybrid")
        avail = _resolve_availability(cfg, entry)
        removable = bool(cfg.get("removable", entry.get("removable", True)))
        platforms_raw = cfg.get("platforms") or entry.get("platforms") or []
        platforms = ", ".join(str(p) for p in platforms_raw)
        desc = _escape_cell(cfg.get("description") or entry.get("description") or slug)
        docs_link = f"[{name}]({rel_prefix}/{rel_path}/DOCS.md)"

        kind_counts[kind] += 1
        avail_counts[avail] += 1
        rem_str = "No (core)" if not removable else "Yes"
        q_info = compute_plugin_quality(plugins_dir / rel_path, cfg, entry)
        q_str = "internal" if q_info["scale"] == "internal" else f"{q_info['scale']} ({q_info['score']})"
        rows.append(f"| **{docs_link}** | `{slug}` | `{kind}` | `{avail}` | `{q_str}` | {platforms} | {rem_str} | {desc} |")

        if avail == "opt_in":
            opt_in_rows.append(
                f"| `{slug}` | {_format_preset_defaults(cfg.get('preset_defaults'))} "
                f"| {_format_platform_caps(cfg.get('platform_capabilities'))} "
                f"| {_format_companions(cfg.get('companion_requirements'))} |"
            )

    kind_order = (
        "hybrid",
        "virtual_app",
        "interface",
        "system_feature",
        "notification_source",
        "update_source",
        "autonomous_assistant",
    )
    total = sum(avail_counts.values())
    lines = [
        "# Built-In Plugins Catalog (Schema v2.1)",
        "",
        f"Generated deterministically from `plugins/repository.json` via `python3 scripts/generate-plugins-catalog.py`. "
        f"All **{total} official modular plugins** ({_format_counts(kind_counts, kind_order)}).",
        f"Lifecycle split: **{avail_counts['core_os']} core OS / non-removable** (`core_protected: true` or `removable: false`), "
        f"**{avail_counts['default_on']} default-on**, and **{avail_counts['opt_in']} opt-in** (`availability: \"opt_in\"`).",
        "",
        "| Plugin | Slug | Kind | Availability | Quality | Platforms | Removable | Description |",
        "| :--- | :--- | :--- | :--- | :--- | :--- | :--- | :--- |",
        *rows,
    ]

    if opt_in_rows:
        lines.extend([
            "",
            "## Opt-In Plugins — Schema v2.0 Metadata",
            "",
            "| Slug | `preset_defaults` | `platform_capabilities` | `companion_requirements` |",
            "| :--- | :--- | :--- | :--- |",
            *opt_in_rows,
        ])

    examples_dir = plugins_dir / "examples"
    if examples_dir.is_dir():
        ex_rows: list[str] = []
        for child in sorted(examples_dir.iterdir()):
            cfg_file = child / "config.yaml"
            if not child.is_dir() or not cfg_file.is_file():
                continue
            cfg = parse_simple_yaml(cfg_file.read_text(encoding="utf-8"))
            kind = str(cfg.get("kind") or "virtual_app")
            desc = _escape_cell(cfg.get("description") or child.name)
            ex_rows.append(
                f"| [`{child.name}`]({rel_prefix}/examples/{child.name}/DOCS.md) | `{kind}` | {desc} |"
            )
        if ex_rows:
            lines.extend([
                "",
                "## Reference Example Plugins (`plugins/examples/`)",
                "",
                "| Slug | Kind | Description |",
                "| :--- | :--- | :--- |",
                *ex_rows,
            ])

    lines.extend([
        "",
        "## Network Permission Guardrail (`allow_private_network`)",
        "",
        "Sandboxed JS plugins (`plugin-core`) block RFC1918 and Tailscale private hosts by default. "
        "To access LAN or Tailnet endpoints, a plugin must declare `allow_private_network` in `config.yaml` "
        "and receive explicit user approval. Link-local (`169.254.0.0/16`), cloud metadata (`fd00:ec2::254`), "
        "and loopback addresses remain permanently blocked.",
        "",
    ])
    return "\n".join(lines)


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description="Generate deterministic docs/reference/plugins-catalog.md.")
    parser.add_argument("--plugins-dir", type=Path, default=Path.cwd() / "plugins")
    parser.add_argument("--output", type=Path, default=Path.cwd() / "docs" / "reference" / "plugins-catalog.md")
    parser.add_argument("--check", action="store_true", help="Exit non-zero if output is out of date.")
    args = parser.parse_args(argv)

    rendered = render_catalog(args.plugins_dir.resolve(), args.output.resolve())
    if args.check:
        if not args.output.is_file():
            print(f"generate_plugins_catalog: MISSING {args.output}", file=sys.stderr)
            return 1
        current = args.output.read_text(encoding="utf-8")
        if current != rendered:
            diff = "".join(
                difflib.unified_diff(
                    current.splitlines(keepends=True),
                    rendered.splitlines(keepends=True),
                    fromfile=str(args.output),
                    tofile=f"{args.output} (generated)",
                    n=2,
                )
            )
            print(diff, file=sys.stderr)
            print("generate_plugins_catalog: OUT OF DATE (run without --check to regenerate)", file=sys.stderr)
            return 1
        print(f"generate_plugins_catalog: OK ({args.output})")
        return 0

    args.output.parent.mkdir(parents=True, exist_ok=True)
    args.output.write_text(rendered, encoding="utf-8")
    print(f"generate_plugins_catalog: WROTE {args.output} ({len(rendered.splitlines())} lines)")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
