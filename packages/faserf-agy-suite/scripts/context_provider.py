#!/usr/bin/env python3
"""Antigravity @contextProviders implementation for faserf-agy-suite."""

from __future__ import annotations

import json
import sys
from pathlib import Path
from typing import Any

sys.path.insert(0, str(Path(__file__).resolve().parent))
from auth_manager import redacted_status  # noqa: E402
from config_store import list_skill_states, load_config  # noqa: E402
from ssh_client import discover_ssh_hosts  # noqa: E402


def build_items(provider: str, query: str = "") -> list[dict[str, Any]]:
    """Return context provider items filtered by query."""
    cfg = load_config()
    q = (query or "").strip().lower()
    items: list[dict[str, Any]] = []

    if provider == "suite":
        relay = cfg["modules"]["relay"]["mode"]
        opt = "ON" if cfg["modules"]["prompt_optimizer"]["enabled"] else "OFF"
        theme = "ON" if cfg["modules"]["theme"]["enabled"] else "OFF"
        skills = list_skill_states()
        enabled_cnt = sum(1 for v in skills.values() if v)
        items.append(
            {
                "id": "suite-status",
                "title": f"AGY Suite (Relay: {relay}, Optimizer: {opt}, Theme: {theme})",
                "description": f"{enabled_cnt}/{len(skills)} skills enabled | platform: {cfg['platform']}",
                "content": json.dumps(
                    {
                        "platform": cfg["platform"],
                        "relay_mode": relay,
                        "prompt_optimizer": opt,
                        "theme_enabled": theme,
                        "skills_enabled": enabled_cnt,
                        "auth": redacted_status(),
                    },
                    indent=2,
                ),
            }
        )
    elif provider == "ssh":
        for host in discover_ssh_hosts():
            alias = host["alias"]
            if q and q not in alias.lower() and q not in str(host.get("role", "")).lower():
                continue
            items.append(
                {
                    "id": f"ssh-{alias}",
                    "title": alias,
                    "description": f"{host.get('role', 'node')} ({host.get('source', 'config')})",
                    "content": f"SSH target: {alias} (ssh_host={host.get('ssh_host')}, approval={host.get('require_approval')})",
                }
            )
    elif provider == "omniroute":
        for model, desc in (
            ("auto/fast", "Ultra-fast triage, log summaries, prompt optimization"),
            ("auto/coding", "Multi-file coding & PR refactoring"),
            ("auto/smart", "Deep reasoning & architecture fallback"),
        ):
            if q and q not in model and q not in desc.lower():
                continue
            items.append(
                {
                    "id": f"omniroute-{model}",
                    "title": model,
                    "description": desc,
                    "content": f"Use OmniRoute model tier `{model}` ({desc}).",
                }
            )
    elif provider == "fleet":
        items.append(
            {
                "id": "fleet-hint",
                "title": "Fleet Status & Routing",
                "description": f"transport: {cfg['modules']['fleet']['prefer_transport']}",
                "content": "Run `python3 scripts/suite_cli.py fleet status` for live node headroom.",
            }
        )
    elif provider == "fswarm":
        from fswarm_orchestrator import get_fswarm_status

        fs = get_fswarm_status()
        items.append(
            {
                "id": "fswarm-status",
                "title": f"/fswarm ({fs['effective_mode']})",
                "description": f"threshold <{fs['low_quota_threshold_pct']}% | auto_wake={fs['auto_wake_nodes']}",
                "content": json.dumps(fs, indent=2),
            }
        )
    elif provider == "autopilot":
        from autopilot_engine import get_autopilot_status

        ap = get_autopilot_status(".")
        sess = ap.get("session") or {}
        items.append(
            {
                "id": "autopilot-status",
                "title": f"/autopilot ({'ACTIVE' if ap.get('active') else 'idle'})",
                "description": f"mode={sess.get('mode', 'full')} | waves={sess.get('waves_completed', 0)} | rem={ap.get('remaining_minutes', 0)}m",
                "content": json.dumps(ap, indent=2),
            }
        )
    elif provider == "memory":
        items.append(
            {
                "id": "memory-hint",
                "title": f"Vector Memory query: {query or '<topic>'}",
                "description": "Search pgvector lessons & artifacts",
                "content": f'Run `python3 scripts/suite_cli.py memory query "{query or "topic"}"`.',
            }
        )
    return items[:12]


def main() -> int:
    provider = sys.argv[1] if len(sys.argv) > 1 else "suite"
    query = " ".join(sys.argv[2:]) if len(sys.argv) > 2 else ""
    print(json.dumps({"items": build_items(provider, query)}))
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
