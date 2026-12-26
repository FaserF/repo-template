"""Public-API-only Hermes PluginContext wiring for faserf-agy-suite."""

from __future__ import annotations

import asyncio
import logging
import threading
import time
from typing import Any

from aegisbot_bridge import asend_card, render_approval_card
from agy_node_client import all_nodes_status
from config_store import get_telegram_control_config
from hermes_callbacks import build_platform_handler_factory
from hermes_commands import register_hermes_commands
from hermes_tools import register_hermes_tools
from hermes_watchers import (
    agy_poll_loop,
    approval_timer_loop,
    paseo_ws_loop,
    quota_watch_loop,
)
from unified_approvals import ApprovalLedger
from unified_quota import collect_quota_overview

logger = logging.getLogger("faserf_agy_suite.hermes_entry")

_SUMMARY_CACHE: dict[str, Any] = {"ts": 0.0, "text": ""}


def _build_live_summary(ledger: ApprovalLedger) -> str:
    now = time.time()
    if now - float(_SUMMARY_CACHE["ts"]) < 60.0 and _SUMMARY_CACHE["text"]:
        return str(_SUMMARY_CACHE["text"])
    try:
        nodes = all_nodes_status(timeout=3.0)
        online = sum(1 for n in nodes if n.get("ok"))
        pending = len(ledger.list_pending())
        snap = collect_quota_overview(timeout=3.0)
        best = snap.get("best_available_pct")
        q_str = f"{best:.0f}%" if isinstance(best, (int, float)) else "n/a"
        text = (
            f"AGY Fleet: {online}/{len(nodes)} online | Best quota: {q_str} "
            f"(relay={snap.get('relay_mode', 'off')}) | Pending approvals: {pending}."
        )
    except Exception as exc:
        logger.debug("Live summary unavailable: %s", exc)
        text = f"Pending AGY/Paseo approvals: {len(ledger.list_pending())}."
    _SUMMARY_CACHE["ts"] = now
    _SUMMARY_CACHE["text"] = text[:800]
    return _SUMMARY_CACHE["text"]


def register_plugin(ctx: Any) -> dict[str, Any]:
    """Wire faserf-agy-suite onto a Hermes PluginContext using strictly public APIs."""
    raw_settings = ctx.get_config("telegram_control", None) if hasattr(ctx, "get_config") else None
    tg_cfg = get_telegram_control_config(raw_settings if isinstance(raw_settings, dict) else None)
    if not tg_cfg.get("enabled", True):
        logger.info("faserf-agy-suite telegram_control disabled by config.")
        return {"enabled": False}

    ledger = ApprovalLedger()
    tools_count = register_hermes_tools(ctx, ledger)
    commands = register_hermes_commands(ctx, tg_cfg, ledger)

    # Register interactive callbacks + ForceReply handlers on BOTH telegram and aegisbot.
    factory = build_platform_handler_factory(ledger)
    if hasattr(ctx, "register_telegram_handler"):
        ctx.register_telegram_handler(factory)
    if hasattr(ctx, "register_platform_handler"):
        ctx.register_platform_handler("aegisbot", factory)

    if tg_cfg.get("system_prompt_summary_enabled", True) and hasattr(ctx, "register_system_prompt_section"):
        ctx.register_system_prompt_section(
            "faserf_agy_suite_live",
            lambda _meta=None: _build_live_summary(ledger),
            position="after_memory",
            max_chars=800,
        )

    if tg_cfg.get("approval_transport_enabled", True) and hasattr(ctx, "register_approval_transport"):
        async def _present_approval(req: dict[str, Any]) -> Any:
            rec, _ = ledger.create_or_dedup(
                source=str(req.get("source") or "guardian"),
                dedup_key=str(req.get("dedup_key") or f"hermes_appr:{req.get('id') or time.time()}"),
                title=str(req.get("title") or "Hermes Approval"),
                prompt=str(req.get("prompt") or req.get("summary") or "Approval requested"),
                idle_auto_reply_enabled=False,
                never_auto_approve_destructive=True,
            )
            title, body, kb, details = render_approval_card(rec, card_style=tg_cfg.get("card_style"))
            return await asend_card(title, body, inline_keyboard=kb, expandable_details=details, topic=str(tg_cfg.get("topic_infra") or "infra"))

        ctx.register_approval_transport("agy_paseo_telegram", _present_approval)

    if tg_cfg.get("delegation_provider_enabled", True) and hasattr(ctx, "register_delegation_provider"):
        class _FSwarmDelegationProvider:
            name = "faserf-fswarm"
            description = "Delegate coding tasks across AGY/Paseo/OmniRoute via /fswarm."

            def is_available(self) -> bool:
                return True

            def delegate(self, goal: str, **kwargs: Any) -> dict[str, Any]:
                from fswarm_orchestrator import dispatch_fswarm

                return dispatch_fswarm(goal, repo=str(kwargs.get("repo") or ""), dry_run=bool(kwargs.get("dry_run", False)))

        ctx.register_delegation_provider(_FSwarmDelegationProvider())

    tasks: list[Any] = []
    watcher_loop: asyncio.AbstractEventLoop | None = None
    watcher_thread: threading.Thread | None = None
    watcher_stop: asyncio.Event | None = None
    watcher_specs = (
        ("faserf-agy-paseo-ws", lambda: paseo_ws_loop(ledger)),
        ("faserf-agy-poll", lambda: agy_poll_loop(ledger)),
        ("faserf-agy-quota", quota_watch_loop),
        ("faserf-agy-approvals", lambda: approval_timer_loop(ledger)),
    )

    running_loop: asyncio.AbstractEventLoop | None = None
    try:
        running_loop = asyncio.get_running_loop()
    except RuntimeError:
        running_loop = None

    if running_loop is not None and hasattr(ctx, "spawn_task"):
        for name, coro_fn in watcher_specs:
            tasks.append(ctx.spawn_task(coro_fn(), name=name))
    else:
        started_evt = threading.Event()

        def _run_watchers() -> None:
            nonlocal watcher_loop, watcher_stop
            loop = asyncio.new_event_loop()
            asyncio.set_event_loop(loop)
            watcher_loop = loop
            watcher_stop = asyncio.Event()
            bg_tasks = [loop.create_task(coro_fn(), name=name) for name, coro_fn in watcher_specs]
            tasks.extend(bg_tasks)
            started_evt.set()

            async def _supervise() -> None:
                assert watcher_stop is not None
                await watcher_stop.wait()
                for t in bg_tasks:
                    t.cancel()
                await asyncio.gather(*bg_tasks, return_exceptions=True)

            try:
                loop.run_until_complete(_supervise())
            finally:
                loop.close()

        watcher_thread = threading.Thread(target=_run_watchers, name="faserf-agy-suite-watchers", daemon=True)
        watcher_thread.start()
        started_evt.wait(timeout=2.0)

    def _cleanup() -> None:
        if watcher_loop is not None and watcher_stop is not None and not watcher_loop.is_closed():
            watcher_loop.call_soon_threadsafe(watcher_stop.set)
            if watcher_thread is not None and watcher_thread.is_alive():
                watcher_thread.join(timeout=2.0)
        else:
            for task in tasks:
                if hasattr(task, "cancel"):
                    task.cancel()
        ledger.close()

    if hasattr(ctx, "on_unload"):
        ctx.on_unload(_cleanup)

    watcher_count = len(watcher_specs)
    logger.info("faserf-agy-suite loaded: %d tools, %d commands, %d watchers", tools_count, len(commands), watcher_count)
    return {"enabled": True, "tools": tools_count, "commands": commands, "watchers": watcher_count}
