"""HA panel & hassio add-on scaffold generators extracted from scaffold_lib.py."""

from __future__ import annotations

import json
import re
from pathlib import Path
from typing import Any

import yaml

__version__ = "12.6.10"

SLUG_RE = re.compile(r"^[a-z0-9][a-z0-9_-]{1,63}$")


def _write_if_missing_or_forced(path: Path, content: str, *, overwrite: bool) -> bool:
    if path.exists() and not overwrite:
        return False
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_text(content, encoding="utf-8", newline="\n")
    return True


def scaffold_ha_panel(
    target_dir: Path,
    *,
    domain: str,
    title: str,
    show_in_sidebar: bool = False,
    icon: str = "mdi:puzzle",
    overwrite: bool = False,
) -> list[str]:
    """Scaffold canonical Lit 3 HA panel + Python loader for an integration."""
    written: list[str] = []
    tpl_root = Path(__file__).resolve().parent.parent / "frontend-template"
    scaffold_dir = tpl_root / "scaffold"
    slug = domain.replace("_", "-")
    panel_entry = f"{slug}-panel.js"
    panel_element = f"{slug}-panel"
    replacements = {
        "__PKG_NAME__": f"{slug}-panel",
        "__DOMAIN__": domain,
        "__PANEL_ENTRY__": panel_entry,
    }

    def _render_tpl(src_rel: str) -> str:
        txt = (scaffold_dir / src_rel).read_text(encoding="utf-8")
        for k, v in replacements.items():
            txt = txt.replace(k, v)
        return txt

    fe_dir = target_dir / "frontend"
    file_map = {
        fe_dir / "package.json": _render_tpl("package.json.template"),
        fe_dir / "tsconfig.json": _render_tpl("tsconfig.json"),
        fe_dir / "vitest.config.ts": _render_tpl("vitest.config.ts"),
        fe_dir / "vite.panel.config.ts": _render_tpl("vite.panel.config.ts.template"),
        fe_dir / "scripts" / "check-size.mjs": _render_tpl("check-size.mjs.template"),
        fe_dir / "panel" / "src" / "env.d.ts": _render_tpl("panel/src/env.d.ts"),
        fe_dir / "panel" / "src" / "index.ts": _render_tpl(
            "panel/src/index.ts"
        ).replace("ha-integration-panel", panel_element),
        fe_dir / "panel" / "src" / "views" / "home-view.ts": _render_tpl(
            "panel/src/views/home-view.ts"
        ),
        fe_dir / "panel" / "src" / "views" / "custom-view.ts": _render_tpl(
            "panel/src/views/custom-view.ts"
        ),
    }
    for dst, content in file_map.items():
        if _write_if_missing_or_forced(dst, content, overwrite=overwrite):
            written.append(dst.relative_to(target_dir).as_posix())

    shared_dir = fe_dir / "shared"
    ha_ui_dest = shared_dir / "ha-ui"
    ha_ui_dest.mkdir(parents=True, exist_ok=True)
    for root_file in ("ha-panel-shell.ts", "vite-repo-meta.ts"):
        src_p = tpl_root / root_file
        if src_p.is_file() and _write_if_missing_or_forced(
            shared_dir / root_file, src_p.read_text(encoding="utf-8"), overwrite=True
        ):
            written.append((shared_dir / root_file).relative_to(target_dir).as_posix())
    for src_file in (tpl_root / "ha-ui").glob("*.ts"):
        dst = ha_ui_dest / src_file.name
        if _write_if_missing_or_forced(
            dst, src_file.read_text(encoding="utf-8"), overwrite=True
        ):
            written.append(dst.relative_to(target_dir).as_posix())
    for tok_file in ("faserf-tokens.css", "faserf-themes.css"):
        src_p = tpl_root / "shared-tokens" / tok_file
        if src_p.is_file() and _write_if_missing_or_forced(
            shared_dir / tok_file, src_p.read_text(encoding="utf-8"), overwrite=True
        ):
            written.append((shared_dir / tok_file).relative_to(target_dir).as_posix())

    py_fe_dir = target_dir / "custom_components" / domain / "frontend"
    loader_txt = (scaffold_dir / "panel_loader.py.template").read_text(encoding="utf-8")
    if _write_if_missing_or_forced(
        py_fe_dir / "panel_loader.py", loader_txt, overwrite=True
    ):
        written.append(f"custom_components/{domain}/frontend/panel_loader.py")
    panel_py = (
        f'"""Embedded HA-UI panel registration for {title}."""\n\n'
        "from __future__ import annotations\n\nfrom typing import TYPE_CHECKING, Final\n\n"
        "from .panel_loader import async_setup_ha_panel_frontend\n\n"
        "if TYPE_CHECKING:\n    from homeassistant.core import CALLBACK_TYPE, HomeAssistant\n\n"
        f'DOMAIN: Final = "{domain}"\nPANEL_URL_PATH: Final = "{slug}"\n'
        f"PANEL_TITLE: Final = {json.dumps(title)}\nPANEL_ICON: Final = {json.dumps(icon)}\n"
        f'PANEL_ELEMENT: Final = "{panel_element}"\nPANEL_ENTRY: Final = "{panel_entry}"\n'
        f"DEFAULT_SHOW_IN_SIDEBAR: Final = {show_in_sidebar}\n\n\n"
        "async def async_setup_panel(\n    hass: HomeAssistant, *, show_in_sidebar: bool | None = None\n) -> CALLBACK_TYPE:\n"
        f'    """Register embedded {title} custom panel."""\n'
        "    sidebar = DEFAULT_SHOW_IN_SIDEBAR if show_in_sidebar is None else show_in_sidebar\n"
        "    return await async_setup_ha_panel_frontend(\n        hass, domain=DOMAIN, url_path=PANEL_URL_PATH,\n"
        "        title=PANEL_TITLE, icon=PANEL_ICON, element=PANEL_ELEMENT, entry=PANEL_ENTRY, show_in_sidebar=sidebar,\n    )\n"
    )
    if _write_if_missing_or_forced(
        py_fe_dir / "panel.py", panel_py, overwrite=overwrite
    ):
        written.append(f"custom_components/{domain}/frontend/panel.py")
    fe_init = (
        f'"""Frontend bootstrap for {title}."""\n\nfrom __future__ import annotations\n\n'
        "from typing import TYPE_CHECKING\n\nfrom .panel import async_setup_panel\n\n"
        "if TYPE_CHECKING:\n    from homeassistant.core import CALLBACK_TYPE, HomeAssistant\n\n\n"
        "async def async_setup_frontend(\n    hass: HomeAssistant, *, show_in_sidebar: bool | None = None\n) -> CALLBACK_TYPE:\n"
        f'    """Set up the {title} custom panel."""\n'
        "    return await async_setup_panel(hass, show_in_sidebar=show_in_sidebar)\n"
    )
    if _write_if_missing_or_forced(
        py_fe_dir / "__init__.py", fe_init, overwrite=overwrite
    ):
        written.append(f"custom_components/{domain}/frontend/__init__.py")
    return written


def scaffold_hassio_addon(
    addons_root: Path, payload: dict[str, Any], *, overwrite: bool = False
) -> list[str]:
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
    base_img = str(
        payload.get("base_image") or "ghcr.io/hassio-addons/base:21.1.1"
    ).strip()
    addon_dir = addons_root / slug
    written: list[str] = []

    config_yaml = {
        k: v
        for k, v in {
            "name": name,
            "version": "0.1.0",
            "slug": slug,
            "image": f"ghcr.io/faserf/hassio-addons-{slug}-{{arch}}",
            "description": desc,
            "url": str(
                payload.get("url")
                or f"https://github.com/FaserF/hassio-addons/tree/master/{slug}"
            ),
            "arch": arch,
            "init": False,
            "startup": "services",
            "ingress": ingress,
            "ingress_port": port if ingress else None,
            "panel_icon": icon,
            "panel_title": name,
            "options": {"log_level": "info"},
            "schema": {
                "log_level": "list(trace|debug|info|notice|warning|error|fatal)?"
            },
        }.items()
        if v is not None
    }
    if _write_if_missing_or_forced(
        addon_dir / "config.yaml",
        yaml.safe_dump(config_yaml, sort_keys=False),
        overwrite=overwrite,
    ):
        written.append(f"{slug}/config.yaml")
    build_yaml = "---\nbuild_from:\n" + "".join(f'  {a}: "{base_img}"\n' for a in arch)
    if _write_if_missing_or_forced(
        addon_dir / "build.yaml", build_yaml, overwrite=overwrite
    ):
        written.append(f"{slug}/build.yaml")
    pkg_line = {
        "node": "nodejs npm",
        "python": "python3 py3-pip",
        "go": "go",
        "bash": "curl jq",
    }.get(runtime, "curl")
    dockerfile = (
        f"ARG BUILD_FROM={base_img}\n# hadolint ignore=DL3006\nFROM $BUILD_FROM\n"
        'SHELL ["/bin/bash", "-o", "pipefail", "-c"]\n\n'
        f'ENV APP_VERSION="0.1.0"\nENV APP_NAME="{name}"\nENV APP_SLUG="{slug}"\nENV APP_UNSUPPORTED="false"\n\n'
        f"RUN apk add --no-cache {pkg_line} dos2unix\nWORKDIR /opt/{slug}\nCOPY . .\n"
        'RUN if [ -d "rootfs" ]; then cp -rv rootfs/* / && find /etc/s6-overlay -type f -exec dos2unix {} \\; 2>/dev/null || true; fi\n'
    )
    if _write_if_missing_or_forced(
        addon_dir / "Dockerfile", dockerfile, overwrite=overwrite
    ):
        written.append(f"{slug}/Dockerfile")
    s6_run = f"#!/usr/bin/with-contenv bashio\nbashio::log.info 'Starting {name}...'\nexec sleep infinity\n"
    if _write_if_missing_or_forced(
        addon_dir / "rootfs/etc/s6-overlay/s6-rc.d" / slug / "run",
        s6_run,
        overwrite=overwrite,
    ):
        written.append(f"{slug}/rootfs/etc/s6-overlay/s6-rc.d/{slug}/run")
    if _write_if_missing_or_forced(
        addon_dir / "DOCS.md",
        f"# {name}\n\n{desc}\n\n## Configuration\n\n- `log_level`: Controls add-on verbosity.\n",
        overwrite=overwrite,
    ):
        written.append(f"{slug}/DOCS.md")
    if _write_if_missing_or_forced(
        addon_dir / "README.md",
        f"# Home Assistant App: {name}\n\n{desc}\n\nSee [DOCS.md](DOCS.md) for configuration details.\n",
        overwrite=overwrite,
    ):
        written.append(f"{slug}/README.md")
    if _write_if_missing_or_forced(
        addon_dir / "CHANGELOG.md",
        "# Changelog\n\n## 0.1.0\n- Initial release\n",
        overwrite=overwrite,
    ):
        written.append(f"{slug}/CHANGELOG.md")
    if _write_if_missing_or_forced(
        addon_dir / "translations/en.yaml",
        "configuration:\n  log_level:\n    name: Log Level\n",
        overwrite=overwrite,
    ):
        written.append(f"{slug}/translations/en.yaml")
    return written
