#!/usr/bin/env python3
"""Scaffold new or existing repositories and FaserF/hassio-addons entries from canonical presets."""

from __future__ import annotations

import argparse
import json
import re
from pathlib import Path
from typing import Any

import yaml

try:
    from scripts.render_readme import render_readme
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
    from template_sync_lib import (  # type: ignore[import-not-found,no-redef]
        TEMPLATE_REPO,
        TEMPLATE_VERSION,
        get_caller_workflow_ci,
        get_caller_workflow_deploy_docs,
        get_caller_workflow_linter,
        get_caller_workflow_release,
    )

SLUG_RE = re.compile(r"^[a-z0-9][a-z0-9_-]{1,63}$")
DOMAIN_RE = re.compile(r"^[a-z][a-z0-9_]{1,49}$")
__version__ = "1.5.0"


def _write_if_missing_or_forced(path: Path, content: str, *, overwrite: bool) -> bool:
    if path.exists() and not overwrite:
        return False
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_text(content, encoding="utf-8", newline="\n")
    return True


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
        "pages": {"enabled": bool(payload.get("pages_enabled", repo_type != "android"))},
        "frontend": {
            "enabled": bool(payload.get("frontend_enabled", False)),
            "mode": str(payload.get("frontend_mode") or ("ha-panel" if repo_type == "ha-integration" else "addon-ui")),
        },
        "issue_templates": {"enabled": True},
        "renovate": {"enabled": True},
    }
    if repo_type == "ha-integration":
        domain = str(payload.get("domain") or name.removeprefix("ha-").replace("-", "_")).lower()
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


def scaffold_repository(target_dir: Path, payload: dict[str, Any], *, overwrite: bool = False) -> list[str]:
    """Generate .github/repo-config.yml, callers, renovate.json, README, and archetype starter files."""
    written: list[str] = []
    cfg = build_repo_config(payload)
    repo_type = cfg["type"]
    owner = str(payload.get("owner") or "FaserF").strip()
    repo = str(payload.get("repo") or target_dir.name).strip()

    cfg_path = target_dir / ".github" / "repo-config.yml"
    if _write_if_missing_or_forced(cfg_path, yaml.safe_dump(cfg, sort_keys=False), overwrite=True):
        written.append(".github/repo-config.yml")

    # Caller workflows pinned to @major (@v1)
    callers: dict[str, str] = {
        "ci.yml": get_caller_workflow_ci(repo_type),
        "linter.yml": get_caller_workflow_linter(),
        "release.yml": get_caller_workflow_release(),
    }
    if cfg["pages"]["enabled"]:
        callers["deploy_docs.yml"] = get_caller_workflow_deploy_docs()
    for rel_wf, wf_content in callers.items():
        if _write_if_missing_or_forced(target_dir / ".github" / "workflows" / rel_wf, wf_content, overwrite=True):
            written.append(f".github/workflows/{rel_wf}")

    # Copy canonical renovate.json if missing
    tpl_root = Path(__file__).resolve().parent.parent
    ren_src = tpl_root / ".github" / "renovate.json"
    if ren_src.is_file() and _write_if_missing_or_forced(target_dir / ".github" / "renovate.json", ren_src.read_text(encoding="utf-8"), overwrite=overwrite):
        written.append(".github/renovate.json")

    if repo_type == "docker":
        docker_cfg = cfg["docker"]
        port = docker_cfg["port"]
        hp = docker_cfg["healthcheck_path"]
        dockerfile = (
            f"FROM {docker_cfg['base_image']}\n"
            "WORKDIR /app\n"
            "RUN addgroup -S app && adduser -S app -G app\n"
            "COPY . .\n"
            "USER app\n"
            f"EXPOSE {port}\n"
            f'HEALTHCHECK --interval=30s --timeout=5s CMD wget -qO- http://127.0.0.1:{port}{hp} || exit 1\n'
            'CMD ["python3", "-m", "http.server", "' + str(port) + '"]\n'
        )
        compose = (
            "services:\n"
            f"  {repo.lower()}:\n"
            "    build: .\n"
            "    restart: unless-stopped\n"
            "    ports:\n"
            f'      - "{port}:{port}"\n'
        )
        if _write_if_missing_or_forced(target_dir / "Dockerfile", dockerfile, overwrite=overwrite):
            written.append("Dockerfile")
        if _write_if_missing_or_forced(target_dir / "compose.yaml", compose, overwrite=overwrite):
            written.append("compose.yaml")
        if _write_if_missing_or_forced(target_dir / ".dockerignore", ".git\n.github\n__pycache__\n.venv\n", overwrite=overwrite):
            written.append(".dockerignore")

    elif repo_type == "ha-integration":
        domain = cfg["ha_integration"]["domain"]
        comp_dir = target_dir / "custom_components" / domain
        manifest = {
            "domain": domain,
            "name": cfg["readme"]["title"],
            "codeowners": [f"@{owner}"],
            "config_flow": True,
            "dependencies": ["http", "panel_custom"] if cfg["frontend"]["enabled"] else [],
            "documentation": f"https://github.com/{owner}/{repo}",
            "iot_class": "local_polling",
            "issue_tracker": f"https://github.com/{owner}/{repo}/issues",
            "requirements": [],
            "version": "0.1.0",
        }
        if _write_if_missing_or_forced(comp_dir / "manifest.json", json.dumps(manifest, indent=2) + "\n", overwrite=overwrite):
            written.append(f"custom_components/{domain}/manifest.json")
        if _write_if_missing_or_forced(comp_dir / "const.py", f'"""Constants for {domain}."""\n\nDOMAIN = "{domain}"\n', overwrite=overwrite):
            written.append(f"custom_components/{domain}/const.py")
        init_py = (
            f'"""The {cfg["readme"]["title"]} integration."""\n\n'
            "from __future__ import annotations\n\n"
            "from homeassistant.config_entries import ConfigEntry\n"
            "from homeassistant.core import HomeAssistant\n\n\n"
            "async def async_setup_entry(hass: HomeAssistant, entry: ConfigEntry) -> bool:\n"
            "    return True\n\n\n"
            "async def async_unload_entry(hass: HomeAssistant, entry: ConfigEntry) -> bool:\n"
            "    return True\n"
        )
        if _write_if_missing_or_forced(comp_dir / "__init__.py", init_py, overwrite=overwrite):
            written.append(f"custom_components/{domain}/__init__.py")

    if cfg["pages"]["enabled"]:
        idx_md = f"# {cfg['readme']['title']}\n\n{cfg['readme']['tagline']}\n"
        if _write_if_missing_or_forced(target_dir / "docs" / "index.md", idx_md, overwrite=overwrite):
            written.append("docs/index.md")

    # Render README.md & template-sync.json
    readme_out = render_readme(target_dir)
    (target_dir / "README.md").write_text(readme_out, encoding="utf-8", newline="\n")
    written.append("README.md")

    ts_path = target_dir / ".github" / "template-sync.json"
    if not ts_path.exists():
        ts_data = {"template_repo": TEMPLATE_REPO, "template_ref": TEMPLATE_VERSION}
        _write_if_missing_or_forced(ts_path, json.dumps(ts_data, indent=2) + "\n", overwrite=True)
        written.append(".github/template-sync.json")

    return written


def scaffold_hassio_addon(addons_root: Path, payload: dict[str, Any], *, overwrite: bool = False) -> list[str]:
    """Scaffold a new add-on folder inside FaserF/hassio-addons matching repo standards."""
    slug = str(payload.get("slug") or "").strip().lower()
    if not SLUG_RE.match(slug):
        raise ValueError(f"Invalid add-on slug: '{slug}'")
    name = str(payload.get("name") or slug.replace("-", " ").title()).strip()
    desc = str(payload.get("description") or f"{name} Home Assistant App.").strip()
    runtime = str(payload.get("runtime") or "python").strip().lower()
    ingress = bool(payload.get("ingress", True))
    port = int(payload.get("port") or 8080)
    icon = str(payload.get("panel_icon") or "mdi:application").strip()
    arch = payload.get("arch") or ["aarch64", "amd64"]
    base_img = str(payload.get("base_image") or "ghcr.io/hassio-addons/base:21.1.1").strip()

    addon_dir = addons_root / slug
    written: list[str] = []

    config_yaml: dict[str, Any] = {
        "name": name,
        "version": "0.1.0",
        "slug": slug,
        "image": f"ghcr.io/faserf/hassio-addons-{slug}-{{arch}}",
        "description": desc,
        "url": str(payload.get("url") or f"https://github.com/FaserF/hassio-addons/tree/master/{slug}"),
        "arch": arch,
        "init": False,
        "startup": "services",
        "ingress": ingress,
        "ingress_port": port if ingress else None,
        "panel_icon": icon,
        "panel_title": name,
        "options": {"log_level": "info"},
        "schema": {"log_level": "list(trace|debug|info|notice|warning|error|fatal)?"},
    }
    config_yaml = {k: v for k, v in config_yaml.items() if v is not None}

    if _write_if_missing_or_forced(addon_dir / "config.yaml", yaml.safe_dump(config_yaml, sort_keys=False), overwrite=overwrite):
        written.append(f"{slug}/config.yaml")

    build_yaml = "---\nbuild_from:\n" + "".join(f'  {a}: "{base_img}"\n' for a in arch)
    if _write_if_missing_or_forced(addon_dir / "build.yaml", build_yaml, overwrite=overwrite):
        written.append(f"{slug}/build.yaml")

    pkg_line = {"node": "nodejs npm", "python": "python3 py3-pip", "go": "go", "bash": "curl jq"}.get(runtime, "curl")
    dockerfile = (
        f"ARG BUILD_FROM={base_img}\n"
        "# hadolint ignore=DL3006\n"
        "FROM $BUILD_FROM\n"
        'SHELL ["/bin/bash", "-o", "pipefail", "-c"]\n\n'
        'ENV APP_VERSION="0.1.0"\n'
        f'ENV APP_NAME="{name}"\n'
        f'ENV APP_SLUG="{slug}"\n'
        'ENV APP_UNSUPPORTED="false"\n\n'
        f"RUN apk add --no-cache {pkg_line} dos2unix\n"
        f"WORKDIR /opt/{slug}\n"
        "COPY . .\n"
        'RUN if [ -d "rootfs" ]; then cp -rv rootfs/* / && find /etc/s6-overlay -type f -exec dos2unix {} \\; 2>/dev/null || true; fi\n'
    )
    if _write_if_missing_or_forced(addon_dir / "Dockerfile", dockerfile, overwrite=overwrite):
        written.append(f"{slug}/Dockerfile")

    s6_run = f"#!/usr/bin/with-contenv bashio\nbashio::log.info 'Starting {name}...'\nexec sleep infinity\n"
    if _write_if_missing_or_forced(addon_dir / "rootfs" / "etc" / "s6-overlay" / "s6-rc.d" / slug / "run", s6_run, overwrite=overwrite):
        written.append(f"{slug}/rootfs/etc/s6-overlay/s6-rc.d/{slug}/run")

    docs_md = f"# {name}\n\n{desc}\n\n## Configuration\n\n- `log_level`: Controls add-on verbosity.\n"
    readme_md = f"# Home Assistant App: {name}\n\n{desc}\n\nSee [DOCS.md](DOCS.md) for configuration details.\n"
    if _write_if_missing_or_forced(addon_dir / "DOCS.md", docs_md, overwrite=overwrite):
        written.append(f"{slug}/DOCS.md")
    if _write_if_missing_or_forced(addon_dir / "README.md", readme_md, overwrite=overwrite):
        written.append(f"{slug}/README.md")
    if _write_if_missing_or_forced(addon_dir / "CHANGELOG.md", "# Changelog\n\n## 0.1.0\n- Initial release\n", overwrite=overwrite):
        written.append(f"{slug}/CHANGELOG.md")
    if _write_if_missing_or_forced(addon_dir / "translations" / "en.yaml", "configuration:\n  log_level:\n    name: Log Level\n", overwrite=overwrite):
        written.append(f"{slug}/translations/en.yaml")

    return written


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--mode", choices=["repo", "addon"], required=True)
    parser.add_argument("--target", type=Path, required=True)
    parser.add_argument("--payload-json", required=True)
    parser.add_argument("--overwrite", action="store_true")
    args = parser.parse_args(argv)

    payload = json.loads(args.payload_json)
    if args.mode == "addon":
        files = scaffold_hassio_addon(args.target, payload, overwrite=args.overwrite)
    else:
        files = scaffold_repository(args.target, payload, overwrite=args.overwrite)
    print(json.dumps({"written": files}, indent=2))
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
