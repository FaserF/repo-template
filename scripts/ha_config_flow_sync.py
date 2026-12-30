"""Sync helper for Home Assistant integration config_flow_base, helpers, introspection & translations."""

from __future__ import annotations

import json
from pathlib import Path
from typing import Any

__version__ = "12.6.10"

PRIVACY_TRANSLATION_FRAGMENTS: dict[str, dict[str, Any]] = {
    "en": {
        "step": {
            "privacy": {
                "title": "Data Processing & Optional Community Support",
                "description": (
                    "**{integration_name}** — Transparency Summary:\n\n"
                    "- **Data processed:** {data_scope}\n"
                    "- **External APIs / Data sources:** {external_apis}\n"
                    "- **Destination:** {destination}\n"
                    "- **Update frequency:** {frequency}\n"
                    "- **Local storage:** {storage}\n\n"
                    "{sentinel_status_hint}"
                ),
                "data": {
                    "privacy_accepted": "I understand and accept this data processing",
                    "sentinel_issues_opt_in": "Optional: Share redacted error & diagnostic reports via HA Sentinel",
                    "sentinel_analytics_opt_in": "Optional: Share anonymous usage counters via HA Sentinel",
                },
            }
        },
        "progress": {
            "connecting": "Connecting and validating configuration...",
            "discovering": "Searching for local services and devices...",
            "searching": "Searching available entries...",
            "validating": "Validating credentials and fetching metadata...",
            "authenticating": "Authenticating with service...",
            "loading": "Loading options and service capabilities...",
        },
        "error": {
            "privacy_required": "Please confirm the data processing notice to continue.",
            "cannot_connect": "Failed to connect. Please check host, network, or service availability.",
            "invalid_auth": "Invalid authentication credentials.",
            "timeout": "Connection timed out. Please try again.",
            "invalid_url": "Invalid URL format.",
            "no_results": "No matching results found. Please adjust your search.",
            "unknown": "Unexpected error occurred.",
        },
        "abort": {
            "already_configured": "This service is already configured.",
            "reauth_successful": "Re-authentication succeeded.",
            "reconfigure_successful": "Configuration updated successfully.",
            "single_instance_allowed": "Only a single instance is supported.",
            "unknown": "Unexpected error occurred.",
        },
    },
    "de": {
        "step": {
            "privacy": {
                "title": "Datenverarbeitung & Optionale Community-Hilfe",
                "description": (
                    "**{integration_name}** — Transparenz-Übersicht:\n\n"
                    "- **Verarbeitete Daten:** {data_scope}\n"
                    "- **Externe APIs / Datenquellen:** {external_apis}\n"
                    "- **Ziel:** {destination}\n"
                    "- **Aktualisierung:** {frequency}\n"
                    "- **Lokale Speicherung:** {storage}\n\n"
                    "{sentinel_status_hint}"
                ),
                "data": {
                    "privacy_accepted": "Ich habe die Datenverarbeitung verstanden und akzeptiere sie",
                    "sentinel_issues_opt_in": "Optional: Geschwärzte Fehler- & Diagnoseberichte über HA Sentinel teilen",
                    "sentinel_analytics_opt_in": "Optional: Anonyme Nutzungszähler über HA Sentinel teilen",
                },
            }
        },
        "progress": {
            "connecting": "Verbindung wird hergestellt und Konfiguration wird geprüft...",
            "discovering": "Suche nach lokalen Diensten und Geräten...",
            "searching": "Suche verfügbare Einträge...",
            "validating": "Zugangsdaten werden geprüft und Metadaten geladen...",
            "authenticating": "Authentifizierung läuft...",
            "loading": "Optionen und Dienstfunktionen werden geladen...",
        },
        "error": {
            "privacy_required": "Bitte bestätige den Datenschutzhinweis, um fortzufahren.",
            "cannot_connect": "Verbindung fehlgeschlagen. Bitte Host, Netzwerk oder Dienst prüfen.",
            "invalid_auth": "Ungültige Zugangsdaten.",
            "timeout": "Zeitüberschreitung bei der Verbindung. Bitte erneut versuchen.",
            "invalid_url": "Ungültiges URL-Format.",
            "no_results": "Keine passenden Ergebnisse gefunden. Bitte Suche anpassen.",
            "unknown": "Ein unerwarteter Fehler ist aufgetreten.",
        },
        "abort": {
            "already_configured": "Dieser Dienst ist bereits eingerichtet.",
            "reauth_successful": "Erneute Authentifizierung erfolgreich.",
            "reconfigure_successful": "Konfiguration erfolgreich aktualisiert.",
            "single_instance_allowed": "Es wird nur eine Instanz unterstützt.",
            "unknown": "Ein unerwarteter Fehler ist aufgetreten.",
        },
    },
}

_SYNC_FILES: tuple[tuple[str, str], ...] = (
    (
        "config_flow_base.py",
        "Synced centralized HA ConfigFlow/OptionsFlow & privacy base",
    ),
    (
        "config_flow_helpers.py",
        "Synced centralized HA ConfigFlow discovery & caching helpers",
    ),
    (
        "config_flow_introspection.py",
        "Synced package-scoped external API introspection",
    ),
    ("config_flow_privacy.py", "Synced dynamic privacy & start-banner formatting"),
    ("config_flow_progress.py", "Synced smart threshold progress flow mixin"),
    ("config_flow_selectors.py", "Synced standardized HA ConfigFlow selector helpers"),
    (
        "ha_sentinel_discovery.py",
        "Synced optional HA Sentinel discovery & opt-in helper",
    ),
    (
        "github_api_base.py",
        "Synced centralized GitHub API helper (local token -> HA Sentinel -> anonymous)",
    ),
    (
        "device_identity.py",
        "Synced centralized MAC merge, auto-naming & RouterPeerBridge helpers",
    ),
)

ADDON_LIFECYCLE_ISSUES_TRANSLATIONS: dict[str, dict[str, Any]] = {
    "en": {
        "issues": {
            "addon_stopped": {
                "title": "Paired add-on {addon_name} is {state}",
                "description": (
                    "The paired Home Assistant add-on **{addon_name}** (`{addon_slug}`) is currently **{state}**. "
                    "This integration stays configured safely and resumes automatically once the add-on is started "
                    "in **Settings → Add-ons**."
                ),
            }
        }
    },
    "de": {
        "issues": {
            "addon_stopped": {
                "title": "Zugehöriges Add-on {addon_name} ist {state}",
                "description": (
                    "Das zugehörige Home-Assistant-Add-on **{addon_name}** (`{addon_slug}`) ist aktuell **{state}**. "
                    "Die Integration bleibt sauber eingerichtet und läuft automatisch weiter, sobald das Add-on unter "
                    "**Einstellungen → Add-ons** gestartet wird."
                ),
            }
        }
    },
}

GITHUB_API_OPTIONS_TRANSLATIONS: dict[str, dict[str, Any]] = {
    "en": {
        "options": {
            "step": {
                "init": {
                    "sections": {
                        "github_api": {
                            "name": "GitHub API (Optional)",
                            "description": (
                                "Optional GitHub API token for higher rate limits (5,000 req/h). "
                                "If HA Sentinel is installed and connected to GitHub, it is used automatically."
                            ),
                            "data": {
                                "github_token": "GitHub Personal Access Token (optional override)"
                            },
                        }
                    }
                }
            }
        }
    },
    "de": {
        "options": {
            "step": {
                "init": {
                    "sections": {
                        "github_api": {
                            "name": "GitHub API (Optional)",
                            "description": (
                                "Optionaler GitHub-API-Token für höhere Limits (5.000 Anfr./h). "
                                "Wenn HA Sentinel installiert und mit GitHub verbunden ist, wird es automatisch genutzt."
                            ),
                            "data": {
                                "github_token": "GitHub Personal Access Token (optionales Override)"
                            },
                        }
                    }
                }
            }
        }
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


def _upgrade_privacy_description(cfg_section: dict[str, Any], lang: str) -> bool:
    """Upgrade legacy privacy/user descriptions to include sentinel hint and start banner."""
    step = cfg_section.get("step")
    if not isinstance(step, dict):
        return False
    frag = PRIVACY_TRANSLATION_FRAGMENTS.get(lang, PRIVACY_TRANSLATION_FRAGMENTS["en"])
    changed = False

    priv = step.get("privacy")
    if isinstance(priv, dict):
        desc = str(priv.get("description") or "")
        if ("{external_apis}" not in desc and "{destination}" in desc) or (
            "{sentinel_status_hint}" not in desc
        ):
            priv["description"] = frag["step"]["privacy"]["description"]
            changed = True
        priv_data = priv.setdefault("data", {})
        if isinstance(priv_data, dict):
            changed = (
                _merge_missing(priv_data, frag["step"]["privacy"]["data"]) or changed
            )

    user_step = step.get("user")
    if isinstance(user_step, dict):
        udesc = str(user_step.get("description") or "")
        if "{start_banner}" not in udesc:
            user_step["description"] = (
                f"{{start_banner}}\n\n{udesc}" if udesc else "{start_banner}"
            )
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

    changed = _merge_missing(cfg_section, to_merge)
    gh_frag = GITHUB_API_OPTIONS_TRANSLATIONS.get(
        lang, GITHUB_API_OPTIONS_TRANSLATIONS["en"]
    )
    changed = _merge_missing(data, gh_frag) or changed
    addon_frag = ADDON_LIFECYCLE_ISSUES_TRANSLATIONS.get(
        lang, ADDON_LIFECYCLE_ISSUES_TRANSLATIONS["en"]
    )
    changed = _merge_missing(data, addon_frag) or changed
    if include_privacy and _upgrade_privacy_description(cfg_section, lang):
        changed = True
    if not changed:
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
    """Sync config_flow base/helpers/introspection and standard translations into HA integrations."""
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
    tpl_ha = tpl_root / "packages" / "faserf-ha-templates" / "src" / "faserf_ha_templates"
    if not tpl_ha.is_dir():
        tpl_ha = tpl_root / "templates" / "ha-integration"

    loaded_sources: list[tuple[str, str, str]] = []
    for fname, note in _SYNC_FILES:
        src = tpl_ha / fname
        if src.is_file():
            loaded_sources.append((fname, src.read_text(encoding="utf-8"), note))
    if not loaded_sources:
        return

    for comp_dir in sorted(custom_components.iterdir()):
        if not comp_dir.is_dir() or not (comp_dir / "manifest.json").is_file():
            continue
        for fname, content, note in loaded_sources:
            dst = comp_dir / fname
            if not dst.is_file() or dst.read_text(encoding="utf-8") != content:
                action = "updated" if dst.is_file() else "added"
                dst.write_text(content, encoding="utf-8", newline="\n")
                changes.scripts.append(
                    change_entry_cls(
                        name=dst.relative_to(clone_path).as_posix(),
                        action=action,
                        note=note,
                    )
                )

        # Ensure strings.json exists when translations/en.json is present
        strings_p = comp_dir / "strings.json"
        en_p = comp_dir / "translations" / "en.json"
        if not strings_p.is_file() and en_p.is_file():
            strings_p.write_text(
                en_p.read_text(encoding="utf-8"), encoding="utf-8", newline="\n"
            )
            changes.configs.append(
                change_entry_cls(
                    name=strings_p.relative_to(clone_path).as_posix(),
                    action="added",
                    note="Bootstrapped strings.json from translations/en.json",
                )
            )

        for rel_path, lang in (
            (strings_p, "en"),
            (en_p, "en"),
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
