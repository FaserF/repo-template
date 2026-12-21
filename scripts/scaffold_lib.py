#!/usr/bin/env python3
"""Scaffold new or existing repositories and FaserF/hassio-addons entries from canonical presets."""

from __future__ import annotations

import argparse
import json
import re
import sys
from pathlib import Path
from typing import Any

import yaml

_HERE = Path(__file__).resolve().parent
if str(_HERE) not in sys.path:
    sys.path.insert(0, str(_HERE))

try:
    from scripts.render_readme import render_readme
    from scripts.scaffold_archetypes import (
        SLUG_RE,
        _write_if_missing_or_forced,
        scaffold_ha_panel,
        scaffold_hassio_addon,
    )
    from scripts.template_sync_lib import (
        TEMPLATE_REPO,
        TEMPLATE_VERSION,
        get_caller_workflow_ci,
        get_caller_workflow_deploy_docs,
        get_caller_workflow_linter,
        get_caller_workflow_release,
    )
except ImportError:
    from render_readme import render_readme  # type: ignore[import-not-found,no-redef]
    from scaffold_archetypes import (  # type: ignore[import-not-found,no-redef]
        SLUG_RE,
        _write_if_missing_or_forced,
        scaffold_ha_panel,
        scaffold_hassio_addon,
    )
    from template_sync_lib import (  # type: ignore[import-not-found,no-redef]
        TEMPLATE_REPO,
        TEMPLATE_VERSION,
        get_caller_workflow_ci,
        get_caller_workflow_deploy_docs,
        get_caller_workflow_linter,
        get_caller_workflow_release,
    )

DOMAIN_RE = re.compile(r"^[a-z][a-z0-9_]{1,49}$")
__version__ = "1.5.0"

__all__ = [
    "DOMAIN_RE",
    "SLUG_RE",
    "build_repo_config",
    "main",
    "scaffold_ha_panel",
    "scaffold_hassio_addon",
    "scaffold_repository",
]


def build_repo_config(payload: dict[str, Any]) -> dict[str, Any]:
    """Build normalized .github/repo-config.yml dictionary from wizard payload."""
    repo_type = str(payload.get("type") or "generic").strip().lower()
    name = str(payload.get("repo") or "my-project").strip()
    title = str(payload.get("title") or name).strip()
    tagline = str(payload.get("tagline") or f"{title} repository.").strip()

    cfg: dict[str, Any] = {
        "type": repo_type,
        "profile": str(payload.get("profile") or "full"),
        "readme": {
            "managed": True,
            "title": title,
            "tagline": tagline,
            "quick_links": bool(payload.get("quick_links", True)),
        },
        "pages": {
            "enabled": bool(payload.get("pages_enabled", repo_type != "android"))
        },
        "frontend": {
            "enabled": bool(payload.get("frontend_enabled", False)),
            "mode": str(
                payload.get("frontend_mode")
                or ("ha-panel" if repo_type == "ha-integration" else "addon-ui")
            ),
        },
        "issue_templates": {"enabled": True},
        "renovate": {"enabled": True},
    }
    if repo_type == "ha-integration":
        domain = str(
            payload.get("domain") or name.removeprefix("ha-").replace("-", "_")
        ).lower()
        if not DOMAIN_RE.match(domain):
            raise ValueError(f"Invalid HA domain: {domain}")
        cfg["ha_integration"] = {"domain": domain}
    if repo_type == "docker":
        cfg["docker"] = {
            "base_image": str(payload.get("base_image") or "python:3.14-alpine"),
            "port": int(payload.get("port") or 8080),
            "healthcheck_path": str(payload.get("healthcheck_path") or "/health"),
        }
    if payload.get("sponsors_enabled"):
        cfg["sponsors"] = {
            "enabled": True,
            "github": str(payload.get("owner") or "FaserF"),
        }
    return cfg


def scaffold_repository(
    target_dir: Path, payload: dict[str, Any], *, overwrite: bool = False
) -> list[str]:
    """Generate .github/repo-config.yml, callers, renovate.json, README, and archetype starter files."""
    written: list[str] = []
    cfg = build_repo_config(payload)
    repo_type = cfg["type"]
    owner = str(payload.get("owner") or "FaserF").strip()
    repo = str(payload.get("repo") or target_dir.name).strip()

    if _write_if_missing_or_forced(
        target_dir / ".github" / "repo-config.yml",
        yaml.safe_dump(cfg, sort_keys=False),
        overwrite=True,
    ):
        written.append(".github/repo-config.yml")
    callers: dict[str, str] = {
        "ci.yml": get_caller_workflow_ci(repo_type),
        "linter.yml": get_caller_workflow_linter(),
        "release.yml": get_caller_workflow_release(),
    }
    if cfg["pages"]["enabled"]:
        callers["deploy_docs.yml"] = get_caller_workflow_deploy_docs()
    for rel_wf, wf_content in callers.items():
        if _write_if_missing_or_forced(
            target_dir / ".github" / "workflows" / rel_wf, wf_content, overwrite=True
        ):
            written.append(f".github/workflows/{rel_wf}")

    tpl_root = Path(__file__).resolve().parent.parent
    ren_src = tpl_root / ".github" / "renovate.json"
    if ren_src.is_file() and _write_if_missing_or_forced(
        target_dir / ".github" / "renovate.json",
        ren_src.read_text(encoding="utf-8"),
        overwrite=overwrite,
    ):
        written.append(".github/renovate.json")

    if repo_type == "docker":
        docker_cfg = cfg["docker"]
        port, hp = docker_cfg["port"], docker_cfg["healthcheck_path"]
        dockerfile = (
            f"FROM {docker_cfg['base_image']}\nWORKDIR /app\nRUN addgroup -S app && adduser -S app -G app\nCOPY . .\nUSER app\n"
            f"EXPOSE {port}\nHEALTHCHECK --interval=30s --timeout=5s CMD wget -qO- http://127.0.0.1:{port}{hp} || exit 1\n"
            f'CMD ["python3", "-m", "http.server", "{port}"]\n'
        )
        compose = f'services:\n  {repo.lower()}:\n    build: .\n    restart: unless-stopped\n    ports:\n      - "{port}:{port}"\n'
        for rel, content in (
            ("Dockerfile", dockerfile),
            ("compose.yaml", compose),
            (".dockerignore", ".git\n.github\n__pycache__\n.venv\n"),
        ):
            if _write_if_missing_or_forced(
                target_dir / rel, content, overwrite=overwrite
            ):
                written.append(rel)
    elif repo_type == "ha-integration":
        domain = cfg["ha_integration"]["domain"]
        comp_dir = target_dir / "custom_components" / domain
        manifest = {
            "domain": domain,
            "name": cfg["readme"]["title"],
            "codeowners": [f"@{owner}"],
            "config_flow": True,
            "dependencies": ["http", "panel_custom"]
            if cfg["frontend"]["enabled"]
            else [],
            "documentation": f"https://github.com/{owner}/{repo}",
            "iot_class": "local_polling",
            "issue_tracker": f"https://github.com/{owner}/{repo}/issues",
            "requirements": [],
            "version": "0.1.0",
        }
        if _write_if_missing_or_forced(
            comp_dir / "manifest.json",
            json.dumps(manifest, indent=2) + "\n",
            overwrite=overwrite,
        ):
            written.append(f"custom_components/{domain}/manifest.json")
        if _write_if_missing_or_forced(
            comp_dir / "const.py",
            f'"""Constants for {domain}."""\n\nDOMAIN = "{domain}"\n',
            overwrite=overwrite,
        ):
            written.append(f"custom_components/{domain}/const.py")
        init_py = (
            f'"""The {cfg["readme"]["title"]} integration."""\n\nfrom __future__ import annotations\n\n'
            "from homeassistant.config_entries import ConfigEntry\nfrom homeassistant.core import HomeAssistant\n\n\n"
            "async def async_setup_entry(hass: HomeAssistant, entry: ConfigEntry) -> bool:\n    return True\n\n\n"
            "async def async_unload_entry(hass: HomeAssistant, entry: ConfigEntry) -> bool:\n    return True\n"
        )
        if _write_if_missing_or_forced(
            comp_dir / "__init__.py", init_py, overwrite=overwrite
        ):
            written.append(f"custom_components/{domain}/__init__.py")
        if cfg["frontend"]["enabled"]:
            panel_cfg = (
                cfg["frontend"].get("panel")
                if isinstance(cfg["frontend"].get("panel"), dict)
                else {}
            )
            written.extend(
                scaffold_ha_panel(
                    target_dir,
                    domain=domain,
                    title=cfg["readme"]["title"],
                    show_in_sidebar=bool(panel_cfg.get("show_in_sidebar", False)),
                    icon=str(panel_cfg.get("icon") or "mdi:puzzle"),
                    overwrite=overwrite,
                )
            )

    if cfg["pages"]["enabled"] and _write_if_missing_or_forced(
        target_dir / "docs" / "index.md",
        f"# {cfg['readme']['title']}\n\n{cfg['readme']['tagline']}\n",
        overwrite=overwrite,
    ):
        written.append("docs/index.md")
    (target_dir / "README.md").write_text(
        render_readme(target_dir), encoding="utf-8", newline="\n"
    )
    written.append("README.md")
    ts_path = target_dir / ".github" / "template-sync.json"
    if not ts_path.exists():
        _write_if_missing_or_forced(
            ts_path,
            json.dumps(
                {"template_repo": TEMPLATE_REPO, "template_ref": TEMPLATE_VERSION},
                indent=2,
            )
            + "\n",
            overwrite=True,
        )
        written.append(".github/template-sync.json")
    return written


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--mode", choices=["repo", "addon"], required=True)
    parser.add_argument("--target", type=Path, required=True)
    parser.add_argument("--payload-json", required=True)
    parser.add_argument("--overwrite", action="store_true")
    args = parser.parse_args(argv)
    payload = json.loads(args.payload_json)
    files = (
        scaffold_hassio_addon(args.target, payload, overwrite=args.overwrite)
        if args.mode == "addon"
        else scaffold_repository(args.target, payload, overwrite=args.overwrite)
    )
    print(json.dumps({"written": files}, indent=2))
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
