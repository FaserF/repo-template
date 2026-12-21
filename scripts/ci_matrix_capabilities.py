"""Extended capability, E2E strategy, and deploy-hint detection for ci_matrix_detect."""

from __future__ import annotations

import json
from pathlib import Path
from typing import Any

__version__ = "1.0.0"


def detect_ha_domain(repo_root: Path, cfg: dict[str, Any]) -> str:
    """Resolve Home Assistant custom integration domain from repo-config or manifest."""
    ha_cfg = cfg.get("ha_integration")
    if isinstance(ha_cfg, dict) and ha_cfg.get("domain"):
        return str(ha_cfg["domain"]).strip()
    cc_dir = repo_root / "custom_components"
    if not cc_dir.is_dir():
        return ""
    for manifest in sorted(cc_dir.glob("*/manifest.json")):
        try:
            data = json.loads(manifest.read_text(encoding="utf-8-sig"))
            domain = str(data.get("domain") or manifest.parent.name).strip()
            if domain:
                return domain
        except (OSError, json.JSONDecodeError):
            return manifest.parent.name
    return ""


def detect_has_ha_panel(
    repo_root: Path, cfg: dict[str, Any], is_ha: bool
) -> bool:
    """Return True if an HA integration includes a custom frontend/panel bundle."""
    if not is_ha:
        return False
    raw_fe = cfg.get("frontend")
    fe_cfg: dict[str, Any] = raw_fe if isinstance(raw_fe, dict) else {}
    if str(fe_cfg.get("mode") or "") == "ha-panel":
        return True
    if (repo_root / "frontend" / "package.json").is_file():
        return True
    cc_dir = repo_root / "custom_components"
    if cc_dir.is_dir() and any(cc_dir.rglob("*.js")):
        return True
    return False


def detect_has_jellyfin_plugin(repo_root: Path) -> bool:
    """Return True when the repository follows FaserF's Jellyfin plugin layout."""
    return (
        (repo_root / "meta.json").is_file()
        and (repo_root / "manifest.json").is_file()
        and any(repo_root.glob("*.sln"))
    )


def resolve_e2e_strategy(
    *,
    archetype: str,
    is_ha: bool,
    is_addon: bool,
    has_jellyfin_plugin: bool,
    is_docker: bool,
    is_flutter: bool,
    is_node: bool,
    frontends: list[dict[str, Any]],
    testing: dict[str, Any],
) -> str:
    """Determine the canonical E2E verification strategy for a repository."""
    if is_ha:
        return "ha-dev"
    if archetype == "ha-config":
        return "ha-config"
    if is_addon:
        return "ha-addon"
    if has_jellyfin_plugin:
        return "jellyfin"
    if is_docker and testing.get("container_e2e", True) is not False:
        return "container-web"
    if is_flutter:
        return "flutter"
    if is_node and any(
        fe.get("mode") in {"astro", "pages", "web-spa"} for fe in frontends
    ):
        return "web-static"
    return "none"


def build_extended_outputs(
    repo_root: Path,
    cfg: dict[str, Any],
    *,
    archetype: str,
    caps: dict[str, bool],
    frontends: list[dict[str, Any]],
    testing: dict[str, Any],
) -> dict[str, Any]:
    """Build v4 extended capability, E2E, runner-routing, and deploy fields."""
    ha_domain = detect_ha_domain(repo_root, cfg) if caps["is_ha"] else ""
    has_ha_panel = detect_has_ha_panel(repo_root, cfg, caps["is_ha"])
    has_jf = detect_has_jellyfin_plugin(repo_root)
    e2e_strategy = resolve_e2e_strategy(
        archetype=archetype,
        is_ha=caps["is_ha"],
        is_addon=caps["is_addon"],
        has_jellyfin_plugin=has_jf,
        is_docker=caps["is_docker"],
        is_flutter=caps["is_flutter"],
        is_node=caps["is_node"],
        frontends=frontends,
        testing=testing,
    )
    heavy_job_hint = bool(
        caps["is_docker"]
        or caps["is_dotnet"]
        or caps["is_flutter"]
        or caps["is_addon"]
        or archetype == "android"
    )
    raw_deploy = cfg.get("deploy")
    deploy_cfg: dict[str, Any] = raw_deploy if isinstance(raw_deploy, dict) else {}
    container_env = testing.get("container_env")
    container_env_json = (
        json.dumps(container_env, separators=(",", ":"))
        if isinstance(container_env, dict)
        else "{}"
    )
    return {
        "ha_domain": ha_domain,
        "has_ha_panel": has_ha_panel,
        "has_jellyfin_plugin": has_jf,
        "e2e_strategy": e2e_strategy,
        "heavy_job_hint": heavy_job_hint,
        "deploy_komodo_stack_id": str(deploy_cfg.get("komodo_stack_id") or ""),
        "testing_ext": {
            "ha_dev_on_pr": bool(testing.get("ha_dev_on_pr", False)),
            "container_e2e": bool(
                testing.get("container_e2e", caps["is_docker"])
            ),
            "container_port": str(testing.get("container_port") or ""),
            "container_env": container_env_json,
        },
    }
