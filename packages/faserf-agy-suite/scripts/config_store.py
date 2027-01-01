"""Atomic config store, skill/theme opt-out toggling, and env overrides."""

from __future__ import annotations

import copy
import json
import logging
import os
import shutil
import threading
from pathlib import Path
from typing import Any

from autopilot_config import DEFAULT_AUTOPILOT_CONFIG
from log_audit_config import DEFAULT_LOG_AUDIT_CONFIG
from telegram_control_config import (
    DEFAULT_TELEGRAM_CONTROL,
    merge_telegram_control_config,
)

logger = logging.getLogger("faserf_agy_suite.config")

_CONFIG_CACHE_LOCK = threading.Lock()
_CONFIG_CACHE: tuple[tuple[str, int, int], dict[str, Any]] | None = None

PLUGIN_NAME = "faserf-agy-suite"
LEGACY_PLUGINS: tuple[str, ...] = (
    "agy-fleet",
    "faserf-agy-memory",
    "faserf-agy-offload",
    "faserf-agy-theme",
)
DEFAULT_OIDC_CLIENT_ID = "https://raw.githubusercontent.com/FaserF/repo-template/main/packages/faserf-agy-suite/oauth-client.json"

RECOMMENDED_SKILLS: frozenset[str] = frozenset({
    "suite-settings", "vector-memory", "fleet", "delegate", "paseo", "a2a",
    "offload", "omniroute", "relay", "fswarm", "swarm-review", "log-audit", "autopilot", "quota-burn", "audit-docs",
    "project-setup", "simplify", "consolidate-memory", "ssh-remote",
    "prompt-playbooks", "repo-template-preflight", "quotanap",
    "python-quality", "security-and-guardrails",
})

ALL_KNOWN_SKILLS: tuple[str, ...] = (
    "suite-settings", "vector-memory", "fleet", "delegate", "paseo", "a2a",
    "offload", "omniroute", "relay", "fswarm", "swarm-review", "log-audit", "autopilot", "quota-burn", "audit-docs",
    "project-setup", "simplify", "consolidate-memory", "benchmark",
    "ssh-remote", "prompt-playbooks", "repo-template-preflight", "quotanap",
    "python-quality", "security-and-guardrails",
    "ha-integration", "ha-testing", "athena-cognitive-governance",
    "cloud-pool-ops", "docker-komodo-ops", "gitnexus-code-intelligence",
    "openwiki", "playwright-e2e-verification", "apple-design",
    "design-taste-frontend", "emil-design-eng", "fix-layout-shift",
    "frontend-design", "impeccable", "reverse-engineer-anything",
    "mcp-builder", "pict-test-designer",
)


def default_config() -> dict[str, Any]:
    """Return a clean default configuration dictionary."""
    return {
        "version": "1.7.0",
        "platform": "agy",
        "modules": {
            "memory": {"enabled": True, "sync_enabled": False, "learn_lessons": True},
            "scrum": {"enabled": True, "inject_on_session_start": True, "default_visibility": "internal"},
            "fleet": {"enabled": True, "auto_compact_pct": 75, "prefer_transport": "mcphub-first"},
            "fswarm": {
                "enabled": True,
                "mode": "hybrid",
                "low_quota_threshold_pct": 15,
                "max_load_ratio": 4.0,
                "max_output_chars": 6000,
                "task_timeout_s": 115,
                "backend_timeouts_s": {
                    "agx": 30,
                    "hermes": 55,
                    "omniroute": 50,
                    "paseo": 90,
                    "remote_a2a": 60,
                },
                "readonly_audit_chains": {
                    "docs": ["omniroute", "hermes", "agx", "local_flash"],
                    "security": ["omniroute", "hermes", "agx", "local_flash"],
                    "default": ["omniroute", "hermes", "agx", "local_flash"],
                },
                "paseo_provider": "",
                "agx_tool": "",
                "agx_status_tool": "",
                "agx_cancel_tool": "",
                "agx_model": "neon",
                "agx_effort": "high",
                "agx_feature_mode": "chat",
                "agx_model_ladder": ["neon", "helium", "auto"],
                "quality_guard": True,
                "strict_zero_host": False,
                "default_wake_tool": "",
                "fleet_status_tool": "",
                "fleet_dispatch_tool": "",
                "hermes_tool": "",
                "hermes_rag_tool": "",
                "hermes_status_tool": "",
                "hermes_profiles": {},
                "approval_keywords": ["gpu", "cuda", "workstation", "desktop"],
                "auto_wake_nodes": True,
                "auto_idle_stop": True,
                "write_swarm_pane": True,
                "max_parallel_external": 6,
                "backends": {
                    "agx": True,
                    "omniroute": True,
                    "paseo": True,
                    "hermes": True,
                    "remote_a2a": True,
                },
            },
            "swarm_review": {
                "enabled": True,
                "default_mode": "autopilot",
                "auto_select_by_archetype": True,
                "auto_deep_sharded_surfaces": 3,
                "archetype_override": "auto",
                "default_pillars": [
                    "ui-ux-motion",
                    "security-guard",
                    "docs-readme",
                    "feature-parity",
                    "bugs-logic-flow",
                    "ci-tests-coverage",
                    "efficiency-power",
                ],
                "enable_browser_checks": True,
                "enable_monitor": True,
                "enable_final_reviewer": True,
                "write_swarm_pane": True,
                "screenshot_timeline": True,
                "allow_fork_workers": True,
                "model_hotswap_on_quota": True,
                "live_adapters": {
                    "ha": {"ssh_host": "", "backup_tool": "", "check_config_tool": "", "restart_tool": "", "allow_live_restart": False},
                    "ha_dev": {"ssh_host": "", "config_dir": "", "container_name": "", "url": "", "check_config_tool": "", "logs_tool": "", "prod_ssh_host": "", "allow_deploy_reload": False},
                    "jellyfin": {"ssh_host": "", "plugin_dir": "", "info_tool": "", "libraries_tool": "", "sessions_tool": "", "restart_tool": "", "allow_deploy_restart": False},
                    "seerr": {"status_tool": ""},
                    "android": {"adb_host": "", "adb_tool": "", "package_id": "", "apk_build_cmd": "", "allow_install_smoke": False},
                },
            },
            "repo_scaffold": {
                "enabled": True,
                "template_repo": "FaserF/repo-template",
                "default_owner": "",
                "default_visibility": "private",
            },
            "build_runners": {
                "enabled": True,
                "enforce_queue": True,
                "url": "",
                "timeout_s": 1200,
                "poll_interval_s": 2.0,
            },
            "offload": {"enabled": True, "default_model": "auto/fast"},
            "prompt_optimizer": {
                "enabled": False,
                "cascade": ["auto/fast", "auto/smart"],
                "caveman_mode": True,
                "min_prompt_chars": 300,
                "timeout_seconds": 1.5,
            },
            "relay": {"mode": "off", "omniroute_model": "auto/smart", "paseo_repo": ""},
            "theme": {
                "enabled": True,
                "variant": "faserf-dark",
                "live_mascot": True,
                "mascot_hat": "seasonal_auto",
                "mascot_perch": "auto",
                "mascot_glint_eyes": True,
            },
            "standards": {"enabled": True},
            "logging": {"level": "info", "format": "ha", "frontend_forwarding": True},
            "log_audit": copy.deepcopy(DEFAULT_LOG_AUDIT_CONFIG),
            "telemetry": {
                "enabled": True,
                "pg_sync": True,
                "include_external_sources": True,
                "retention_days": 365,
                "usd_per_1m_input": 2.0,
                "usd_per_1m_output": 12.0,
            },
            "issue_reporter": {
                "enabled": False,
                "mode": "preview",
                "repo": "FaserF/repo-template",
                "max_per_hour": 5,
                "dedup_window_seconds": 3600,
                "github_device_client_id": "",
            },
            "guardrails": {
                "command_guard_enabled": True,
                "reviewer_gate_enabled": False,
                "require_explicit_swarm_model": False,
                "stop_gate_enabled": True,
                "stop_gate_max_blocks": 2,
                "compaction_watch_enabled": True,
                "auto_compact_headless": True,
                "compaction_threshold_kb": 550,
                "compaction_cooldown_kb": 150,
                "post_tool_audit_enabled": True,
                "post_edit_guard_enabled": True,
                "pre_commit_gate_enabled": True,
                "protocol_413_guard_enabled": True,
                "pull_rebase_nudge_enabled": True,
            },
            "workspace": {
                "enabled": True,
                "dir_name": ".faserf-swarm",
                "surface_on_session_start": True,
                "brief_mode": "committed",
            },
            "review_lens": {
                "enabled": True,
                "plan_review_enabled": False,
                "effort": "medium",
                "timeout_s": 120,
                "max_diff_bytes": 4_194_304,
                "fallback_chain": [
                    {"backend": "omniroute", "model": "auto/coding", "effort": "medium"},
                    {"backend": "agx", "model": "neon", "effort": "high"},
                    {"backend": "hermes", "model": "code-reviewer", "effort": "medium"},
                    {"backend": "agy", "model": "gemini-4-neon-high", "effort": "high"},
                ],
            },
            "updates": {
                "enabled": False,
                "repo": "FaserF/repo-template",
                "check_interval_hours": 24,
                "skipped_version": "",
            },
            "telegram_control": copy.deepcopy(DEFAULT_TELEGRAM_CONTROL),
            "autopilot": copy.deepcopy(DEFAULT_AUTOPILOT_CONFIG),
        },
        "services": {
            "mcphub_url": "",
            "omniroute_url": "",
            "paseo_url": "",
            "opencode_url": "",
            "agx_url": "",
            "aegisbot_url": "",
            "embed_url": "",
            "oidc_issuer_url": "",
            "oidc_client_id": DEFAULT_OIDC_CLIENT_ID,
            "agy_nodes": [],
            "fleet_nodes": [],
        },
        "ssh": {
            "connect_timeout_s": 8,
            "default_timeout_s": 45,
            "retries": 2,
            "retry_backoff_s": 0.8,
            "alive_interval_s": 5,
            "alive_count_max": 2,
            "hosts": [],
        },
        "skills": {name: (name in RECOMMENDED_SKILLS) for name in ALL_KNOWN_SKILLS},
    }


def plugin_root() -> Path:
    """Return the root directory of the installed or source plugin."""
    return Path(__file__).resolve().parent.parent


def gemini_dir() -> Path:
    """Return the effective ~/.gemini directory."""
    env_dir = os.environ.get("AGY_GEMINI_DIR", "").strip()
    if env_dir:
        return Path(env_dir).expanduser()
    return Path.home() / ".gemini"


def suite_data_dir() -> Path:
    """Return the private local state directory for config and auth."""
    env_dir = os.environ.get("AGY_SUITE_DATA_DIR", "").strip()
    if env_dir:
        return Path(env_dir).expanduser()
    return gemini_dir() / "config" / PLUGIN_NAME


def config_path() -> Path:
    """Return path to config.json."""
    return suite_data_dir() / "config.json"


def _deep_merge(base: dict[str, Any], override: dict[str, Any]) -> dict[str, Any]:
    out = copy.deepcopy(base)
    for k, v in override.items():
        if isinstance(v, dict) and isinstance(out.get(k), dict):
            out[k] = _deep_merge(out[k], v)
        else:
            out[k] = copy.deepcopy(v)
    return out


def _parse_bool(raw: str | None) -> bool | None:
    if raw is None or raw == "":
        return None
    val = raw.strip().lower()
    if val in {"1", "true", "yes", "on"}:
        return True
    if val in {"0", "false", "no", "off"}:
        return False
    return None


def _apply_env_overrides(cfg: dict[str, Any]) -> dict[str, Any]:
    env_bool_map = (
        ("AGY_FASERF_THEME", ("modules", "theme", "enabled")),
        ("AGY_FASERF_LIVE_MASCOT", ("modules", "theme", "live_mascot")),
        ("AGY_VECTOR_QUERY_ENABLED", ("modules", "memory", "enabled")),
        ("AGY_VECTOR_SYNC_ENABLED", ("modules", "memory", "sync_enabled")),
        ("AGY_VECTOR_LEARN_LESSONS", ("modules", "memory", "learn_lessons")),
        ("AGY_FASERF_OFFLOAD", ("modules", "offload", "enabled")),
        ("AGY_FASERF_FLEET", ("modules", "fleet", "enabled")),
        ("AGY_FSWARM_ENABLED", ("modules", "fswarm", "enabled")),
        ("AGY_SWARM_REVIEW_ENABLED", ("modules", "swarm_review", "enabled")),
        ("AGY_REPO_SCAFFOLD_ENABLED", ("modules", "repo_scaffold", "enabled")),
        ("AGY_FASERF_STANDARDS", ("modules", "standards", "enabled")),
        ("AGY_PROMPT_OPTIMIZER_ENABLED", ("modules", "prompt_optimizer", "enabled")),
        ("AGY_ISSUE_REPORTER_ENABLED", ("modules", "issue_reporter", "enabled")),
    )
    for env_key, path in env_bool_map:
        parsed = _parse_bool(os.environ.get(env_key))
        if parsed is not None:
            cfg[path[0]][path[1]][path[2]] = parsed

    env_str_map = (
        ("MCPHUB_URL", ("services", "mcphub_url")),
        ("OMNIROUTE_URL", ("services", "omniroute_url")),
        ("PASEO_URL", ("services", "paseo_url")),
        ("OPENCODE_URL", ("services", "opencode_url")),
        ("AGX_URL", ("services", "agx_url")),
        ("AEGISBOT_URL", ("services", "aegisbot_url")),
        ("AGY_VECTOR_EMBED_URL", ("services", "embed_url")),
        ("OIDC_ISSUER_URL", ("services", "oidc_issuer_url")),
        ("OIDC_CLIENT_ID", ("services", "oidc_client_id")),
        ("AGY_SUITE_PLATFORM", ("platform",)),
        ("AGY_RELAY_MODE", ("modules", "relay", "mode")),
        ("AGY_FSWARM_MODE", ("modules", "fswarm", "mode")),
        ("AGY_LOG_LEVEL", ("modules", "logging", "level")),
        ("AGY_LOG_FORMAT", ("modules", "logging", "format")),
        ("AGY_ISSUE_REPORTER_MODE", ("modules", "issue_reporter", "mode")),
        ("AGY_ISSUE_REPORTER_REPO", ("modules", "issue_reporter", "repo")),
    )
    for env_key, path in env_str_map:
        raw = os.environ.get(env_key, "").strip()
        if raw:
            if len(path) == 1:
                cfg[path[0]] = raw
            elif len(path) == 2:
                cfg[path[0]][path[1]] = raw
            else:
                cfg[path[0]][path[1]][path[2]] = raw
    return cfg


def load_config(*, include_env: bool = True) -> dict[str, Any]:
    """Load merged defaults + disk config.json + optional env overrides."""
    global _CONFIG_CACHE
    cfg = default_config()
    p = config_path()
    if p.is_file():
        try:
            st = p.stat()
            cache_key = (str(p), st.st_mtime_ns, st.st_size)
            loaded: dict[str, Any] | None = None
            with _CONFIG_CACHE_LOCK:
                if _CONFIG_CACHE is not None and _CONFIG_CACHE[0] == cache_key:
                    loaded = _CONFIG_CACHE[1]
            if loaded is None:
                parsed = json.loads(p.read_text(encoding="utf-8"))
                if isinstance(parsed, dict):
                    loaded = parsed
                    with _CONFIG_CACHE_LOCK:
                        _CONFIG_CACHE = (cache_key, parsed)
            if loaded is not None:
                cfg = _deep_merge(cfg, loaded)
        except (OSError, json.JSONDecodeError) as exc:
            logger.warning("Failed reading %s: %s", p, exc)
    if include_env:
        cfg = _apply_env_overrides(cfg)
    return cfg


def save_config(cfg: dict[str, Any]) -> Path:
    """Atomically persist config.json with restricted permissions on POSIX."""
    global _CONFIG_CACHE
    p = config_path()
    p.parent.mkdir(parents=True, exist_ok=True)
    tmp = p.with_suffix(".json.tmp")
    tmp.write_text(json.dumps(cfg, indent=2, ensure_ascii=False) + "\n", encoding="utf-8")
    tmp.replace(p)
    with _CONFIG_CACHE_LOCK:
        _CONFIG_CACHE = None
    try:
        os.chmod(p, 0o600)
    except OSError as exc:
        logger.debug("chmod skipped on %s: %s", p, exc)
    return p


def set_dotted_value(cfg: dict[str, Any], dotted_key: str, value: Any) -> dict[str, Any]:
    """Set a nested key like `modules.theme.enabled` in place."""
    parts = [seg.strip() for seg in dotted_key.split(".") if seg.strip()]
    if not parts:
        raise ValueError("Empty configuration key")
    node: dict[str, Any] = cfg
    for seg in parts[:-1]:
        nxt = node.get(seg)
        if not isinstance(nxt, dict):
            nxt = {}
            node[seg] = nxt
        node = nxt
    node[parts[-1]] = value
    return cfg


def get_dotted_value(cfg: dict[str, Any], dotted_key: str, default: Any = None) -> Any:
    """Read a nested key like `modules.theme.enabled`."""
    node: Any = cfg
    for seg in dotted_key.split("."):
        if isinstance(node, dict) and seg in node:
            node = node[seg]
        else:
            return default
    return node


def apply_theme_state(enabled: bool, *, root: Path | None = None) -> dict[str, Any]:
    """Toggle theme opt-out cleanly by moving themes/ <-> themes.disabled/."""
    base = root or plugin_root()
    active = base / "themes"
    disabled = base / "themes.disabled"
    active.mkdir(parents=True, exist_ok=True)
    disabled.mkdir(parents=True, exist_ok=True)
    moved: list[str] = []
    src, dst = (disabled, active) if enabled else (active, disabled)
    for item in sorted(src.glob("*.json")):
        target = dst / item.name
        if target.exists():
            target.unlink()
        shutil.move(str(item), str(target))
        moved.append(item.name)
    return {"enabled": enabled, "moved": moved, "active_count": len(list(active.glob("*.json")))}


def apply_skill_state(skill_name: str, enabled: bool, *, root: Path | None = None) -> dict[str, Any]:
    """Toggle a single skill by moving skills/<name> <-> skills.disabled/<name>."""
    if not skill_name or "/" in skill_name or "\\" in skill_name or ".." in skill_name:
        raise ValueError(f"Invalid skill name: {skill_name}")
    base = root or plugin_root()
    active_dir = base / "skills"
    disabled_dir = base / "skills.disabled"
    active_dir.mkdir(parents=True, exist_ok=True)
    disabled_dir.mkdir(parents=True, exist_ok=True)
    src = (disabled_dir if enabled else active_dir) / skill_name
    dst = (active_dir if enabled else disabled_dir) / skill_name
    if src.is_dir():
        if dst.exists():
            shutil.rmtree(dst)
        shutil.move(str(src), str(dst))
    exists_after = (active_dir / skill_name).is_dir()
    return {"skill": skill_name, "enabled": enabled, "active_on_disk": exists_after}


def list_skill_states(*, root: Path | None = None) -> dict[str, bool]:
    """Inspect current enabled/disabled skill directories on disk."""
    base = root or plugin_root()
    states: dict[str, bool] = {}
    for folder, flag in ((base / "skills", True), (base / "skills.disabled", False)):
        if folder.is_dir():
            for child in sorted(folder.iterdir()):
                if child.is_dir() and (child / "SKILL.md").is_file():
                    states[child.name] = flag
    return dict(sorted(states.items()))


def get_telegram_control_config(
    ctx_settings: dict[str, Any] | None = None,
    *,
    include_env: bool = True,
) -> dict[str, Any]:
    """Return merged defaults -> config.json -> Hermes ctx_settings -> AGY_SUITE_TG_* env vars."""
    disk_cfg = load_config(include_env=False).get("modules", {}).get("telegram_control")
    return merge_telegram_control_config(
        disk_cfg if isinstance(disk_cfg, dict) else None,
        ctx_settings,
        include_env=include_env,
    )
