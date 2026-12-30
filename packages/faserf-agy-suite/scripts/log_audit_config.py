"""Configuration schema defaults and area resolution for cross-host log audits."""

from __future__ import annotations

import copy
from typing import Any

DEFAULT_AREA_ORDER: tuple[str, ...] = ("ha", "jellyfin", "shielddns", "aegisbot", "cevlon")

DEFAULT_LOG_AUDIT_CONFIG: dict[str, Any] = {
    "enabled": True,
    "default_mode": "autofix",
    "window_hours": 24,
    "max_lines_per_source": 500,
    "dedup_enabled": True,
    "check_central_logging": True,
    "check_uniform_format": True,
    "allow_live_config_edit": True,
    "allow_live_restart": True,
    "max_parallel_probes": 8,
    "probe_timeout_s": 25,
    "ignore_patterns": [],
    "central_sink": {
        "enabled": True,
        "expected_docker_drivers": ["json-file", "journald", "syslog", "fluentd", "loki"],
        "require_log_rotation": True,
        "check_suite_logs_jsonl": True,
        "suite_logs_containers": {
            "oracle": "antigravity-remote",
            "dell": "",
            "ha": "app_605cee21_antigravity-headless",
        },
    },
    "areas": {
        "ha": {
            "enabled": True,
            "label": "Home Assistant (Core, FaserF integrations & add-ons)",
            "description": "HA Core, Supervisor/DNS, FaserF custom_components, FaserF add-ons, and HA bridge interfaces.",
            "hosts": ["ha", "oracle", "dell"],
            "ignore_patterns": [],
            "repo_map": {
                "ha_core": "ha-config",
                "custom_component": "ha-{name}",
                "ha_addon": "addon-{name}",
            },
            "backup_command": "ha backups new --name pre-log-audit-fix",
            "verify_command": "ha core check",
            "restart_command": "ha core restart",
            "sources": [
                {
                    "id": "ha-core",
                    "type": "ha_core",
                    "host": "ha",
                    "label": "HA Core & FaserF custom_components",
                    "components": [],
                    "faserf_only": True,
                },
                {
                    "id": "ha-supervisor",
                    "type": "ha_supervisor",
                    "host": "ha",
                    "label": "HA Supervisor & DNS",
                },
                {
                    "id": "ha-addons",
                    "type": "ha_addons",
                    "host": "ha",
                    "label": "FaserF HA Add-ons",
                    "addon_prefixes": [],
                    "addons": [],
                },
                {
                    "id": "ha-bridge-mcphub",
                    "type": "docker",
                    "host": "oracle",
                    "container": "mcphub",
                    "label": "MCPHub (HA bridge)",
                    "optional": True,
                },
                {
                    "id": "ha-bridge-hermes",
                    "type": "docker",
                    "host": "oracle",
                    "container": "hermes",
                    "label": "Hermes (HA bridge)",
                    "optional": True,
                },
                {
                    "id": "ha-bridge-agy-dell",
                    "type": "suite_logs",
                    "host": "dell",
                    "label": "AGY Suite logs (dell)",
                    "optional": True,
                },
            ],
        },
        "jellyfin": {
            "enabled": True,
            "label": "Jellyfin (server, FaserF plugins & media workers)",
            "description": "Jellyfin server & plugins on oracle, companion workers on dell, and jellyha integration on ha.",
            "hosts": ["oracle", "dell", "ha"],
            "ignore_patterns": [],
            "repo_map": {
                "jellyfin_plugin": "jellyfin-plugin-{name}",
                "jellyha": "ha-jellyha",
            },
            "backup_command": "",
            "verify_command": "docker exec jellyfin test -d /config/data/plugins",
            "restart_command": "docker restart jellyfin",
            "sources": [
                {
                    "id": "jellyfin-server",
                    "type": "jellyfin_logs",
                    "host": "oracle",
                    "container": "jellyfin",
                    "label": "Jellyfin Server & Plugins",
                    "plugins_dir": "/config/data/plugins",
                    "plugin_keywords": ["faserf", "animemultisource", "streamhub", "issuereporter", "federation"],
                },
                {
                    "id": "jellyseerr",
                    "type": "docker",
                    "host": "oracle",
                    "container": "jellyseerr",
                    "label": "Jellyseerr",
                    "optional": True,
                },
                {
                    "id": "dell-tdarr-node",
                    "type": "docker",
                    "host": "dell",
                    "container": "dell-tdarr-node",
                    "label": "Tdarr Node (dell)",
                    "optional": True,
                },
                {
                    "id": "dell-sabnzbd",
                    "type": "docker",
                    "host": "dell",
                    "container": "dell-sabnzbd",
                    "label": "SABnzbd (dell)",
                    "optional": True,
                },
                {
                    "id": "dell-anime-render-worker",
                    "type": "docker",
                    "host": "dell",
                    "container": "anime-render-worker",
                    "label": "Anime Render Worker (dell)",
                    "optional": True,
                },
                {
                    "id": "ha-jellyha",
                    "type": "ha_core",
                    "host": "ha",
                    "label": "HA jellyha Integration",
                    "components": ["jellyha"],
                    "faserf_only": False,
                    "optional": True,
                },
            ],
        },
        "shielddns": {
            "enabled": True,
            "label": "ShieldDNS (oracle container, HA add-on & integration)",
            "description": "ShieldDNS across oracle server, HA add-on, HA integration, and dell DNS client probe.",
            "hosts": ["oracle", "ha", "dell"],
            "ignore_patterns": [],
            "repo_map": {
                "shielddns": "shielddns",
                "ha_integration": "ha-shielddns",
            },
            "backup_command": "",
            "verify_command": "docker inspect shielddns --format '{{.State.Status}}'",
            "restart_command": "docker restart shielddns",
            "sources": [
                {
                    "id": "shielddns-oracle",
                    "type": "docker",
                    "host": "oracle",
                    "container": "shielddns",
                    "label": "ShieldDNS (oracle)",
                },
                {
                    "id": "shielddns-ha-addon",
                    "type": "ha_addons",
                    "host": "ha",
                    "label": "ShieldDNS HA Add-on",
                    "addons": ["shielddns"],
                    "addon_prefixes": [],
                    "optional": True,
                },
                {
                    "id": "shielddns-ha-integration",
                    "type": "ha_core",
                    "host": "ha",
                    "label": "ShieldDNS HA Integration",
                    "components": ["shielddns"],
                    "faserf_only": False,
                    "optional": True,
                },
                {
                    "id": "shielddns-dell-suite",
                    "type": "suite_logs",
                    "host": "dell",
                    "label": "AGY Suite logs (dell DNS interface)",
                    "optional": True,
                },
            ],
        },
        "aegisbot": {
            "enabled": True,
            "label": "AegisBot (oracle bot, bridges & cross-host AGY interfaces)",
            "description": "AegisBot, Cevlon Hub, Hermes, MCPHub on oracle, HA integration/AGY add-on on ha, AGY/Paseo on dell.",
            "hosts": ["oracle", "ha", "dell"],
            "ignore_patterns": [],
            "repo_map": {
                "aegisbot": "aegisbot",
                "ha_integration": "ha-aegisbot",
            },
            "backup_command": "",
            "verify_command": "docker inspect aegisbot --format '{{.State.Status}}'",
            "restart_command": "docker restart aegisbot",
            "sources": [
                {
                    "id": "aegisbot-oracle",
                    "type": "docker",
                    "host": "oracle",
                    "container": "aegisbot",
                    "label": "AegisBot (oracle)",
                },
                {
                    "id": "cevlon-hub-oracle",
                    "type": "docker",
                    "host": "oracle",
                    "container": "cevlon-hub",
                    "label": "Cevlon Hub (oracle)",
                    "optional": True,
                },
                {
                    "id": "hermes-oracle",
                    "type": "docker",
                    "host": "oracle",
                    "container": "hermes",
                    "label": "Hermes (oracle)",
                    "optional": True,
                },
                {
                    "id": "mcphub-oracle",
                    "type": "docker",
                    "host": "oracle",
                    "container": "mcphub",
                    "label": "MCPHub (oracle)",
                    "optional": True,
                },
                {
                    "id": "aegisbot-ha-integration",
                    "type": "ha_core",
                    "host": "ha",
                    "label": "AegisBot HA Integration",
                    "components": ["aegisbot", "agy_headless"],
                    "faserf_only": False,
                    "optional": True,
                },
                {
                    "id": "agy-ha-addon",
                    "type": "ha_addons",
                    "host": "ha",
                    "label": "AGY Headless HA Add-on",
                    "addons": ["antigravity-headless"],
                    "addon_prefixes": [],
                    "optional": True,
                },
                {
                    "id": "agy-dell",
                    "type": "docker",
                    "host": "dell",
                    "container": "antigravity-remote",
                    "label": "AGY Remote (dell)",
                    "optional": True,
                },
                {
                    "id": "paseo-dell",
                    "type": "docker",
                    "host": "dell",
                    "container": "paseo",
                    "label": "Paseo (dell)",
                    "optional": True,
                },
            ],
        },
        "cevlon": {
            "enabled": True,
            "label": "Cevlon (cevlon-hub, ha-cevlon & cross-host interfaces)",
            "description": "Cevlon Hub and Android virtual client on oracle, ha-cevlon integration on ha, and AGY suite logs on dell.",
            "hosts": ["oracle", "ha", "dell"],
            "ignore_patterns": [],
            "repo_map": {
                "cevlon": "Cevlon",
                "ha_integration": "ha-cevlon",
            },
            "backup_command": "",
            "verify_command": "docker inspect cevlon-hub --format '{{.State.Health.Status}}'",
            "restart_command": "docker restart cevlon-hub",
            "sources": [
                {
                    "id": "cevlon-hub-oracle",
                    "type": "docker",
                    "host": "oracle",
                    "container": "cevlon-hub",
                    "label": "Cevlon Hub (oracle)",
                },
                {
                    "id": "cevlon-android-virtual-oracle",
                    "type": "docker",
                    "host": "oracle",
                    "container": "hermes-android-virtual",
                    "label": "Hermes Android Virtual (oracle)",
                    "optional": True,
                },
                {
                    "id": "cevlon-ha-integration",
                    "type": "ha_core",
                    "host": "ha",
                    "label": "HA cevlon Integration",
                    "components": ["cevlon", "ha_cevlon"],
                    "faserf_only": False,
                    "optional": True,
                },
                {
                    "id": "cevlon-dell-suite",
                    "type": "suite_logs",
                    "host": "dell",
                    "label": "AGY Suite logs (dell Cevlon interface)",
                    "optional": True,
                },
            ],
        },
    },
}


def get_log_audit_config(cfg: dict[str, Any] | None = None) -> dict[str, Any]:
    """Return merged modules.log_audit configuration."""
    from config_store import _deep_merge, load_config

    active = cfg if cfg is not None else load_config()
    raw = (active.get("modules") or {}).get("log_audit")
    merged = _deep_merge(copy.deepcopy(DEFAULT_LOG_AUDIT_CONFIG), raw if isinstance(raw, dict) else {})
    return merged


def parse_area_filter(area_filter: str | list[str] | tuple[str, ...] | None) -> list[str]:
    """Normalize an area filter string or sequence; empty or 'all' returns []."""
    if area_filter is None:
        return []
    if isinstance(area_filter, str):
        tokens = [tok.strip().lower() for tok in area_filter.replace(";", ",").split(",") if tok.strip()]
    else:
        tokens = [str(tok).strip().lower() for tok in area_filter if str(tok).strip()]
    if not tokens or "all" in tokens or "*" in tokens:
        return []
    return list(dict.fromkeys(tokens))


def resolve_areas(
    audit_cfg: dict[str, Any],
    area_filter: str | list[str] | tuple[str, ...] | None = None,
) -> list[tuple[str, dict[str, Any]]]:
    """Resolve enabled areas matching area_filter (empty/'all' selects all enabled areas)."""
    areas = audit_cfg.get("areas") or {}
    if not isinstance(areas, dict):
        return []
    requested = parse_area_filter(area_filter)
    ordered_keys = [k for k in DEFAULT_AREA_ORDER if k in areas] + sorted(
        k for k in areas if k not in DEFAULT_AREA_ORDER
    )
    selected: list[tuple[str, dict[str, Any]]] = []
    for key in ordered_keys:
        area_cfg = areas.get(key)
        if not isinstance(area_cfg, dict):
            continue
        if requested:
            if key.lower() not in requested:
                continue
        elif not area_cfg.get("enabled", True):
            continue
        selected.append((key, area_cfg))
    return selected
