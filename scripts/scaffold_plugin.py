#!/usr/bin/env python3
"""Scaffold a Plugin Standard v2.0 plugin (inside a monorepo or standalone custom GitHub repo)."""

from __future__ import annotations

import argparse
import json
import re
from pathlib import Path

SLUG_RE = re.compile(r"^[a-z0-9][a-z0-9-]{1,62}[a-z0-9]$")
__version__ = "12.5.3"
TEMPLATES_DIR = Path(__file__).resolve().parent.parent / "templates" / "launcher-plugin"


def _render(template_path: Path, tokens: dict[str, str]) -> str:
    text = template_path.read_text(encoding="utf-8")
    for k, v in tokens.items():
        text = text.replace(f"{{{{{k}}}}}", v)
    return text


def scaffold_plugin(
    slug: str,
    name: str,
    description: str,
    target_dir: Path,
    *,
    standalone_repo: bool = False,
    author: str = "Community",
    repo_url: str = "",
    kind: str = "virtual_app",
    category: str = "community",
) -> Path:
    """Render a complete Plugin Standard v2.0 bundle from templates/launcher-plugin/."""
    if not SLUG_RE.match(slug):
        raise ValueError(f"Invalid slug {slug!r} (must match {SLUG_RE.pattern})")
    clean_url = repo_url or f"https://github.com/example/{slug}"
    tokens = {
        "SLUG": slug,
        "NAME": name,
        "DESCRIPTION": description,
        "AUTHOR": author,
        "REPO_URL": clean_url.rstrip("/"),
        "KIND": kind,
        "CATEGORY": category,
    }
    plugins_root = (target_dir / "plugins") if standalone_repo else target_dir
    plugin_dir = plugins_root / slug
    if plugin_dir.exists():
        raise FileExistsError(f"Target plugin directory already exists: {plugin_dir}")

    (plugin_dir / "translations").mkdir(parents=True, exist_ok=True)
    file_map = {
        "plugin/config.yaml.tmpl": plugin_dir / "config.yaml",
        "plugin/DOCS.md.tmpl": plugin_dir / "DOCS.md",
        "plugin/README.md.tmpl": plugin_dir / "README.md",
        "plugin/plugin.js.tmpl": plugin_dir / "plugin.js",
        "plugin/icon.svg": plugin_dir / "icon.svg",
        "plugin/translations/en.yaml.tmpl": plugin_dir / "translations" / "en.yaml",
        "plugin/translations/de.yaml.tmpl": plugin_dir / "translations" / "de.yaml",
    }
    for src_rel, dest in file_map.items():
        src = TEMPLATES_DIR / src_rel
        dest.write_text(_render(src, tokens), encoding="utf-8")

    if standalone_repo:
        (plugins_root / "repository.json").write_text(
            _render(TEMPLATES_DIR / "repository.json.tmpl", tokens),
            encoding="utf-8",
        )
        wf_dir = target_dir / ".github" / "workflows"
        wf_dir.mkdir(parents=True, exist_ok=True)
        (wf_dir / "validate-plugins.yml").write_text(
            _render(TEMPLATES_DIR / ".github/workflows/validate-plugins.yml.tmpl", tokens),
            encoding="utf-8",
        )
    else:
        repo_json = plugins_root / "repository.json"
        if repo_json.is_file():
            data = json.loads(repo_json.read_text(encoding="utf-8"))
            if not any(p.get("slug") == slug for p in data.get("plugins", [])):
                data.setdefault("plugins", []).append({
                    "slug": slug,
                    "name": name,
                    "version": "1.0.0",
                    "description": description,
                    "path": slug,
                    "engine": f"js:{slug}",
                    "kind": kind,
                    "category": category,
                    "integration_type": "virtual_app" if kind == "virtual_app" else "service",
                    "iot_class": "local_push",
                    "quality_scale": "silver",
                    "platforms": ["android_tv", "android_phone", "windows", "web"],
                    "facets": [kind] if kind == "virtual_app" else ["connector_interface"],
                    "builtin": False,
                    "default_enabled": True,
                    "core_protected": False,
                    "removable": True,
                    "channel": "stable",
                    "availability": "default_on",
                })
                repo_json.write_text(json.dumps(data, indent=2, ensure_ascii=False) + "\n", encoding="utf-8")
    return plugin_dir


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description="Scaffold a Plugin Standard v2.0 plugin or standalone repo.")
    parser.add_argument("slug")
    parser.add_argument("--name", required=True)
    parser.add_argument("--description", default="Custom Cevlon plugin.")
    parser.add_argument("--target-dir", type=Path, default=Path.cwd() / "plugins")
    parser.add_argument("--standalone-repo", action="store_true")
    parser.add_argument("--author", default="Community")
    parser.add_argument("--repo-url", default="")
    parser.add_argument("--kind", default="virtual_app")
    parser.add_argument("--category", default="community")
    args = parser.parse_args(argv)
    out = scaffold_plugin(
        args.slug, args.name, args.description, args.target_dir.resolve(),
        standalone_repo=args.standalone_repo, author=args.author,
        repo_url=args.repo_url, kind=args.kind, category=args.category,
    )
    print(f"scaffold_plugin: created {out}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
