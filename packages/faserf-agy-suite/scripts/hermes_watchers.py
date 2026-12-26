"""4 supervised background watcher loops spawned via Hermes `ctx.spawn_task`."""

from __future__ import annotations

import asyncio
import logging
import time
from typing import Any

from aegisbot_bridge import asend_card, render_approval_card
from agy_node_client import aall_nodes_status, alist_permissions
from config_store import get_telegram_control_config
from hermes_tools import dispatch_approval_resolution
from paseo_ws_watcher import PaseoWsWatcher
from unified_approvals import ApprovalLedger, generate_safe_omniroute_reply
from unified_quota import collect_quota_overview, evaluate_quota_alerts, set_relay_mode

logger = logging.getLogger("faserf_agy_suite.hermes_watchers")


async def _push_approval_card(ledger: ApprovalLedger, record: dict[str, Any], tg_cfg: dict[str, Any]) -> None:
    title, body, kb, details = render_approval_card(record, card_style=tg_cfg.get("card_style"))
    topic = str(tg_cfg.get("topic_infra") if record.get("source") == "gaming_pc" else tg_cfg.get("topic_code") or "code")
    res = await asend_card(title, body, inline_keyboard=kb, expandable_details=details, topic=topic, tag=f"appr_{record['approval_id']}")
    msg_id = res.get("message_id") or (res.get("result") or {}).get("message_id")
    chat_id = res.get("chat_id") or (res.get("result") or {}).get("chat_id")
    if msg_id:
        ledger.attach_message(str(record["approval_id"]), chat_id or "", int(msg_id))


async def handle_paseo_event(ledger: ApprovalLedger, event: dict[str, Any]) -> None:
    """Process a normalized Paseo WS/webhook event into approvals + Telegram cards."""
    tg_cfg = get_telegram_control_config()
    alerts = tg_cfg.get("proactive_alerts") or {}
    kind = str(event.get("event") or "")
    node = str(event.get("node") or "paseo")
    aid = str(event.get("agent_id") or "")
    req_id = str(event.get("request_id") or "")

    if kind == "permission_request" and alerts.get("permissions", True):
        dedup = f"paseo_perm:{node}:{aid}:{req_id or event.get('prompt', '')[:40]}"
        rec, created = ledger.create_or_dedup(
            source="paseo_permission",
            dedup_key=dedup,
            node=node,
            agent_id=aid,
            request_id=req_id,
            title=str(event.get("title") or "Paseo permission"),
            prompt=str(event.get("prompt") or "Permission requested"),
            idle_auto_reply_enabled=False,
            never_auto_approve_destructive=True,
            extra_destructive_patterns=tg_cfg.get("extra_destructive_patterns"),
        )
        if created:
            await _push_approval_card(ledger, rec, tg_cfg)
    elif kind == "agent_completed" and alerts.get("session_completed", True):
        await asend_card(f"✅ Paseo finished ({node})", str(event.get("prompt") or aid)[:500], topic=str(tg_cfg.get("topic_code") or "code"), tag=f"paseo_done_{aid[:8]}")
    elif kind == "agent_failed" and alerts.get("session_failed", True):
        await asend_card(f"❌ Paseo failed ({node})", str(event.get("prompt") or aid)[:500], topic=str(tg_cfg.get("topic_code") or "code"), tag=f"paseo_fail_{aid[:8]}")


async def paseo_ws_loop(ledger: ApprovalLedger) -> None:
    tg_cfg = get_telegram_control_config()
    if not tg_cfg.get("paseo_ws_enabled", True):
        return
    watcher = PaseoWsWatcher(lambda ev: handle_paseo_event(ledger, ev))
    try:
        await watcher.run_forever()
    except asyncio.CancelledError:
        watcher.stop()
        raise


async def agy_poll_loop(ledger: ApprovalLedger, *, interval_s: float = 30.0) -> None:
    """Poll AGY Headless nodes for pending permissions, waiting questions, and stalls."""
    seen_stalls: dict[str, float] = {}
    while True:
        try:
            tg_cfg = get_telegram_control_config()
            if tg_cfg.get("enabled", True) and tg_cfg.get("agy_ws_enabled", True):
                alerts = tg_cfg.get("proactive_alerts") or {}
                stall_min = int(tg_cfg.get("grace_stalled_minutes", 15))
                nodes = await aall_nodes_status(timeout=6.0)
                for st in nodes:
                    name = str(st.get("node") or "agy")
                    if not st.get("ok"):
                        continue
                    if alerts.get("permissions", True):
                        perms_res = await alist_permissions(name, timeout=6.0)
                        perms = perms_res.get("permissions") if isinstance(perms_res.get("permissions"), list) else []
                        for p in perms:
                            if not isinstance(p, dict):
                                continue
                            rid = str(p.get("request_id") or p.get("id") or "")
                            if not rid:
                                continue
                            rec, created = ledger.create_or_dedup(
                                source="agy_permission",
                                dedup_key=f"agy_perm:{name}:{rid}",
                                node=name,
                                request_id=rid,
                                title=str(p.get("title") or p.get("tool") or "AGY permission"),
                                prompt=str(p.get("prompt") or p.get("description") or str(p)[:400]),
                                idle_auto_reply_enabled=False,
                                never_auto_approve_destructive=True,
                                extra_destructive_patterns=tg_cfg.get("extra_destructive_patterns"),
                            )
                            if created:
                                await _push_approval_card(ledger, rec, tg_cfg)
                    if alerts.get("waiting_questions", True) and st.get("waiting_for_user"):
                        q = str(st.get("pending_question") or "").strip()
                        if q:
                            rec, created = ledger.create_or_dedup(
                                source="agy_question",
                                dedup_key=f"agy_q:{name}:{q[:60]}",
                                node=name,
                                title=f"AGY waiting ({name})",
                                prompt=q,
                                auto_reply_minutes=int(tg_cfg.get("idle_auto_reply_minutes", 20)),
                                idle_auto_reply_enabled=bool(tg_cfg.get("idle_auto_reply_enabled", True)),
                                never_auto_approve_destructive=bool(tg_cfg.get("never_auto_approve_destructive", True)),
                                extra_destructive_patterns=tg_cfg.get("extra_destructive_patterns"),
                            )
                            if created:
                                await _push_approval_card(ledger, rec, tg_cfg)
                    idle_min = st.get("idle_minutes")
                    if alerts.get("session_stalled", True) and isinstance(idle_min, (int, float)) and idle_min >= stall_min:
                        if time.time() - seen_stalls.get(name, 0) > stall_min * 60:
                            seen_stalls[name] = time.time()
                            await asend_card(f"⏳ AGY stalled ({name})", f"Idle for {idle_min:.0f}m.", topic=str(tg_cfg.get("topic_code") or "code"), tag=f"agy_stall_{name}")
        except asyncio.CancelledError:
            raise
        except Exception as exc:
            logger.debug("agy_poll_loop iteration error: %s", exc)
        await asyncio.sleep(interval_s)


async def quota_watch_loop() -> None:
    """Periodically aggregate quotas, send threshold transition alerts, and auto-relay."""
    prev_state: dict[str, Any] = {}
    while True:
        interval = 120
        try:
            tg_cfg = get_telegram_control_config()
            interval = int(tg_cfg.get("quota_poll_interval_s", 120))
            if tg_cfg.get("enabled", True):
                snap = await asyncio.to_thread(collect_quota_overview)
                events, prev_state = evaluate_quota_alerts(snap, tg_cfg, prev_state)
                topic = str(tg_cfg.get("topic_infra") or "infra")
                for ev in events:
                    kind = ev["kind"]
                    if kind == "auto_relay":
                        await asyncio.to_thread(set_relay_mode, ev["target_mode"])
                        await asend_card("🔁 Auto-Relay Switched", f"Quota {ev['pct']:.1f}% → relay mode <code>{ev['target_mode']}</code>", topic=topic, tag="auto_relay", replace_tag=True)
                    elif kind == "quota_exhausted":
                        await asend_card("🔴 Quota Exhausted", f"Best available quota dropped to <b>{ev['pct']:.1f}%</b>.", topic=topic, tag="quota_alert", replace_tag=True)
                    elif kind == "quota_low":
                        await asend_card("🟡 Quota Low", f"Best available quota at <b>{ev['pct']:.1f}%</b> ({ev['band']}).", topic=topic, tag="quota_alert", replace_tag=True)
                    elif kind == "quota_reset":
                        await asend_card("🟢 Quota Recovered", f"Best available quota back at <b>{ev['pct']:.1f}%</b>.", topic=topic, tag="quota_alert", replace_tag=True)
        except asyncio.CancelledError:
            raise
        except Exception as exc:
            logger.debug("quota_watch_loop iteration error: %s", exc)
        await asyncio.sleep(max(15, interval))


async def approval_timer_loop(ledger: ApprovalLedger, *, interval_s: float = 30.0) -> None:
    """Expire stale approvals and send safe OmniRoute auto-replies ONLY for non-destructive questions."""
    while True:
        try:
            tg_cfg = get_telegram_control_config()
            ledger.expire_stale(int(tg_cfg.get("approval_ttl_minutes", 1440)))
            if tg_cfg.get("enabled", True) and tg_cfg.get("idle_auto_reply_enabled", True):
                model = str(tg_cfg.get("idle_auto_reply_model") or "auto/fast")
                for item in ledger.pop_due_safe_auto_replies():
                    reply = await asyncio.to_thread(generate_safe_omniroute_reply, item, model=model)
                    await asyncio.to_thread(dispatch_approval_resolution, item, "reply", reply_text=reply)
                    ledger.resolve(str(item["approval_id"]), "auto_reply_ai", "timer:omniroute", reply_text=reply)
                    await asend_card(
                        f"🤖 Safe Auto-Reply Sent ({item.get('source')})",
                        f"No reply after {tg_cfg.get('idle_auto_reply_minutes', 20)}m.\n<i>{reply}</i>",
                        topic=str(tg_cfg.get("topic_code") or "code"),
                        tag=f"appr_{item['approval_id']}",
                        replace_tag=True,
                    )
        except asyncio.CancelledError:
            raise
        except Exception as exc:
            logger.debug("approval_timer_loop iteration error: %s", exc)
        await asyncio.sleep(interval_s)
