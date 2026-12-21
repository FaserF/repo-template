"""Sync helper for Home Assistant integration config_flow_base and privacy translations."""

from __future__ import annotations

import json
from pathlib import Path
from typing import Any

__version__ = "1.0.0"

PRIVACY_TRANSLATION_FRAGMENTS: dict[str, dict[str, Any]] = {
    "en": {
        "step": {
            "privacy": {
                "title": "Data Processing & Privacy",
                "description": (
                    "**{integration_name}** — Transparency Summary:\n\n"
                    "- **Data processed:** {data_scope}\n"
                    "- **Destination:** {destination}\n"
                    "- **Update frequency:** {frequency}\n"
                    "- **Local storage:** {storage}"
                ),
                "data": {
                    "privacy_accepted": "I understand and accept this data processing",
                },
            }
        },
        "progress": {
            "connecting": "Connecting and validating configuration...",
        },
        "error": {
            "privacy_required": "Please confirm the data processing notice to continue.",
            "cannot_connect": "Failed to connect. Please check host, network, or service availability.",
            "invalid_auth": "Invalid authentication credentials.",
            "unknown": "Unexpected error occurred.",
        },
        "abort": {
            "already_configured": "This service is already configured.",
        },
    },
    "de": {
        "step": {
            "privacy": {
                "title": "Datenverarbeitung & Datenschutz",
                "description": (
                    "**{integration_name}** — Transparenz-Übersicht:\n\n"
                    "- **Verarbeitete Daten:** {data_scope}\n"
                    "- **Ziel:** {destination}\n"
                    "- **Aktualisierung:** {frequency}\n"
                    "- **Lokale Speicherung:** {storage}"
                ),
                "data": {
                    "privacy_accepted": "Ich habe die Datenverarbeitung verstanden und akzeptiere sie",
                },
            }
        },
        "progress": {
            "connecting": "Verbindung wird hergestellt und Konfiguration wird geprüft...",
        },
        "error": {
            "privacy_required": "Bitte bestätige den Datenschutzhinweis, um fortzufahren.",
            "cannot_connect": "Verbindung fehlgeschlagen. Bitte Host, Netzwerk oder Dienst prüfen.",
            "invalid_auth": "Ungültige Zugangsdaten.",
            "unknown": "Ein unerwarteter Fehler ist aufgetreten.",
        },
        "abort": {
            "already_configured": "Dieser Dienst ist bereits eingerichtet.",
        },
    },
}


def _merge_missing(target: dict[str, Any], defaults: dict[str, Any]) -> bool:
    """Recursively insert missing keys from defaults into target without overwriting."""
    changed = False
    for key, val in defaults.items():
        if key not in target:
            target[key] = val
            changed = True
        elif (
            isinstance(val, dict)
            and isinstance(target[key], dict)
            and _merge_missing(target[key], val)
        ):
            changed = True
    return changed


def _merge_translation_file(
    file_path: Path,
    lang: str,
    *,
    include_privacy: bool,
    include_progress: bool = True,
) -> bool:
    """Merge standard config_flow translation keys into a JSON file if present."""
    if not file_path.is_file():
        return False
    try:
        data = json.loads(file_path.read_text(encoding="utf-8"))
    except (OSError, ValueError):
        return False
    if not isinstance(data, dict):
        return False

    frag = PRIVACY_TRANSLATION_FRAGMENTS.get(lang, PRIVACY_TRANSLATION_FRAGMENTS["en"])
    cfg_section = data.setdefault("config", {})
    if not isinstance(cfg_section, dict):
        return False

    to_merge: dict[str, Any] = {
        "error": {
            k: v
            for k, v in frag["error"].items()
            if include_privacy or k != "privacy_required"
        },
        "abort": dict(frag["abort"]),
    }
    if include_privacy:
        to_merge["step"] = dict(frag["step"])
    if include_progress and "progress" in frag:
        to_merge["progress"] = dict(frag["progress"])

    if not _merge_missing(cfg_section, to_merge):
        return False

    file_path.write_text(
        json.dumps(data, indent=2, ensure_ascii=False) + "\n",
        encoding="utf-8",
        newline="\n",
    )
    return True


def sync_ha_config_flow_base(
    clone_path: Path,
    repo_type: str,
    hermes_cfg: dict[str, Any],
    changes: Any,
    change_entry_cls: Any,
    template_root: Path | None = None,
) -> None:
    """Sync config_flow_base.py and standard privacy translations into HA integrations."""
    if repo_type != "ha-integration":
        return
    custom_components = clone_path / "custom_components"
    if not custom_components.is_dir():
        return

    raw_cf = hermes_cfg.get("config_flow")
    cf_cfg: dict[str, Any] = raw_cf if isinstance(raw_cf, dict) else {}
    if cf_cfg.get("sync_base", True) is False:
        return

    include_privacy = cf_cfg.get("privacy_step", True) is not False
    include_progress = cf_cfg.get("progress_step", True) is not False
    tpl_root = template_root or Path(__file__).resolve().parent.parent
    src_base = tpl_root / "templates" / "ha-integration" / "config_flow_base.py"
    src_helpers = tpl_root / "templates" / "ha-integration" / "config_flow_helpers.py"
    if not src_base.is_file():
        return
    base_txt = src_base.read_text(encoding="utf-8")
    helpers_txt = (
        src_helpers.read_text(encoding="utf-8") if src_helpers.is_file() else ""
    )

    for comp_dir in sorted(custom_components.iterdir()):
        if not comp_dir.is_dir() or not (comp_dir / "manifest.json").is_file():
            continue
        dst_base = comp_dir / "config_flow_base.py"
        if not dst_base.is_file() or dst_base.read_text(encoding="utf-8") != base_txt:
            action = "updated" if dst_base.is_file() else "added"
            dst_base.write_text(base_txt, encoding="utf-8", newline="\n")
            changes.scripts.append(
                change_entry_cls(
                    name=dst_base.relative_to(clone_path).as_posix(),
                    action=action,
                    note="Synced centralized HA ConfigFlow/OptionsFlow & privacy base",
                )
            )
        if helpers_txt:
            dst_helpers = comp_dir / "config_flow_helpers.py"
            if (
                not dst_helpers.is_file()
                or dst_helpers.read_text(encoding="utf-8") != helpers_txt
            ):
                action = "updated" if dst_helpers.is_file() else "added"
                dst_helpers.write_text(helpers_txt, encoding="utf-8", newline="\n")
                changes.scripts.append(
                    change_entry_cls(
                        name=dst_helpers.relative_to(clone_path).as_posix(),
                        action=action,
                        note="Synced centralized HA ConfigFlow discovery & privacy helpers",
                    )
                )

        for rel_path, lang in (
            (comp_dir / "strings.json", "en"),
            (comp_dir / "translations" / "en.json", "en"),
            (comp_dir / "translations" / "de.json", "de"),
        ):
            if _merge_translation_file(
                rel_path,
                lang,
                include_privacy=include_privacy,
                include_progress=include_progress,
            ):
                changes.configs.append(
                    change_entry_cls(
                        name=rel_path.relative_to(clone_path).as_posix(),
                        action="updated",
                        note="Merged standardized config_flow & privacy translation keys",
                    )
                )
