#!/usr/bin/env python3
"""Unified PreInvocation hook for faserf-agy-suite.

Order (all gated by config.json & env overrides; zero network calls when disabled):
1. Emergency Relay mode (`/relay-omniroute`, `/relay-paseo`, `/relay-agx`, `/relay-off`, or active config)
2. ToS-safe OmniRoute Prompt Optimizer (cascade: auto/fast -> auto/smart, lossless)
3. Turn-0 Vector Memory context injection (when pgvector configured)
4. Non-blocking Offload hint (only for long prompts when offload enabled)
"""

from __future__ import annotations

import json
import os
import re
import sys
from pathlib import Path
from typing import Any

sys.path.insert(0, str(Path(__file__).resolve().parent))
from config_store import load_config, save_config  # noqa: E402
from prompt_optimizer import optimize_prompt  # noqa: E402

_USER_REQ_RE = re.compile(r"<USER_REQUEST>\s*(.*?)\s*</USER_REQUEST>", re.S)
_RELAY_SLASH_RE = re.compile(r"(?<!\S)(/relay-(?:omniroute|paseo|agx|off))(?!\S)", re.I)
_TRIVIAL_RE = re.compile(
    r"^(?:/(?:toggle|status|reload|debug|compact|fleet|fswarm|help|clear|suite-settings)\b|"
    r"(?:yes|no|ok|okay|ja|nein|weiter|proceed|continue|approved?|lgtm|thanks?|danke|done)[\s!.?]*$|"
    r"git\s+(?:status|diff|log|branch)\b)",
    re.I,
)
_OFFLOAD_HINTS: tuple[tuple[re.Pattern[str], str], ...] = (
    (re.compile(r"(?:\blogs?\b|\btraceback\b|summariz|zusammenfass|\btriage\b|changelog)", re.I), "Consider OmniRoute auto/fast via suite_cli.py offload."),
    (re.compile(r"(?:architektur|\barchitecture\b|\btrade-?offs?\b|\bsecond opinion\b|recherche|\bresearch\b)", re.I), "Consider AGX offload via flash_lite subagent."),
    (re.compile(r"(?:\bpaseo\b|\bopencode\b|multi-repo|background refactor)", re.I), "Consider Paseo/OpenCode async delegation via suite_cli.py offload."),
)


def _extract_prompt(payload: dict[str, Any]) -> str:
    direct = str(payload.get("lastUserInput") or payload.get("prompt") or payload.get("userPrompt") or "").strip()
    if direct:
        m = _USER_REQ_RE.search(direct)
        return (m.group(1) if m else direct).strip()
    tp = str(payload.get("transcriptPath") or "").strip()
    if not tp or not os.path.isfile(tp):
        return ""
    try:
        with open(tp, encoding="utf-8", errors="replace") as fh:
            for line in reversed(fh.readlines()[-80:]):
                if "USER_INPUT" not in line:
                    continue
                obj = json.loads(line)
                if obj.get("type") == "USER_INPUT":
                    c = str(obj.get("content") or "")
                    m = _USER_REQ_RE.search(c)
                    return (m.group(1) if m else c).strip()
    except (OSError, ValueError):
        return ""
    return ""


def _handle_relay_slash(prompt: str, cfg: dict[str, Any]) -> str | None:
    matches = _RELAY_SLASH_RE.findall(prompt)
    if not matches:
        return None
    token = matches[-1].lower()
    if token == "/relay-omniroute":
        cfg["modules"]["relay"]["mode"] = "omniroute"
        save_config(cfg)
        return "[faserf-agy-suite] Emergency Relay enabled -> OmniRoute (all prompts forwarded via omniroute-relay)."
    if token == "/relay-paseo":
        cfg["modules"]["relay"]["mode"] = "paseo"
        save_config(cfg)
        return "[faserf-agy-suite] Emergency Relay enabled -> Paseo (all prompts forwarded via paseo-relay)."
    if token == "/relay-agx":
        cfg["modules"]["relay"]["mode"] = "agx"
        save_config(cfg)
        return "[faserf-agy-suite] Emergency Relay enabled -> AGX (all prompts forwarded via gemini-web relay)."
    if token == "/relay-off":
        cfg["modules"]["relay"]["mode"] = "off"
        save_config(cfg)
        return "[faserf-agy-suite] Emergency Relay disabled -> normal host model resumed."
    return None


def _detect_offload_hint(prompt: str) -> str:
    text = str(prompt or "")
    if len(text) < 40:
        return ""
    for rx, hint in _OFFLOAD_HINTS:
        if rx.search(text):
            return hint
    return ""


def _vector_context(prompt: str, cfg: dict[str, Any]) -> str:
    if not cfg.get("modules", {}).get("memory", {}).get("enabled", True):
        return ""
    try:
        from vector_client import hybrid_search
        from vector_client import load_config as load_vec_cfg

        vcfg = load_vec_cfg()
        if not vcfg.query_enabled or not vcfg.is_db_configured:
            return ""
        hits = hybrid_search(prompt, limit=4, cfg=vcfg, timeout=0.5)
        if not hits:
            return ""
        lines = []
        for h in hits:
            score = float(h.get("score") or 0.0)
            if score < 0.52:
                continue
            title = str(h.get("title") or h.get("source") or "memory")[:80]
            snippet = str(h.get("content") or h.get("snippet") or "").replace("\n", " ")[:280]
            lines.append(f"- [{title}] ({score:.2f}): {snippet}")
        if not lines:
            return ""
        from telemetry_store import record_event

        record_event(
            category="vector", action="inject", backend="pgvector", status="ok", ok=True,
            saved_tokens=len(lines) * 650, is_estimated=True, meta={"hits": len(lines)},
        )
        return "<VECTOR_MEMORY_CONTEXT>\n" + "\n".join(lines)[:2000] + "\n</VECTOR_MEMORY_CONTEXT>"
    except Exception as exc:
        from suite_logger import log_event

        log_event("warning", "hook_pre_invocation.vector", f"Vector memory lookup skipped: {exc}", error=exc, emit_stderr=False)
        return ""


def main() -> int:
    try:
        raw = sys.stdin.read()
        payload = json.loads(raw) if raw.strip() else {}
    except (OSError, ValueError) as exc:
        from suite_logger import log_event

        log_event("debug", "hook_pre_invocation", f"Invalid hook stdin JSON: {exc}", emit_stderr=False)
        print('{"terminationBehavior": ""}')
        return 0
    if not isinstance(payload, dict):
        print('{"terminationBehavior": ""}')
        return 0

    from hook_mascot_tracker import notify_mascot_event

    notify_mascot_event("PreInvocation", payload)
    cfg = load_config()
    prompt = _extract_prompt(payload)
    messages: list[str] = []

    # 1. Relay & Autopilot slash commands
    slash_msg = _handle_relay_slash(prompt, cfg)
    if slash_msg:
        print(json.dumps({"injectSteps": [{"systemMessage": {"systemMessage": slash_msg}}], "terminationBehavior": ""}, ensure_ascii=False))
        return 0
    try:
        from autopilot_hooks import handle_pre_invocation_autopilot

        ap_msg = handle_pre_invocation_autopilot(prompt, payload, cfg)
        if ap_msg:
            print(json.dumps({"injectSteps": [{"systemMessage": {"systemMessage": ap_msg}}], "terminationBehavior": ""}, ensure_ascii=False))
            return 0
    except Exception as exc:
        from suite_logger import log_event

        log_event("warning", "hook_pre_invocation.autopilot", f"Autopilot slash handler skipped: {exc}", error=exc, emit_stderr=False)

    # 2. Active Emergency Relay Mode (skip self-routing when running on target runtime)
    relay_mode = str(cfg.get("modules", {}).get("relay", {}).get("mode") or "off")
    platform = str(cfg.get("platform") or "agy")
    if relay_mode in ("omniroute", "paseo", "agx") and relay_mode != platform and prompt and not prompt.startswith("/"):
        from telemetry_store import record_event

        record_event(
            category="relay", action="hook_forward", backend=relay_mode, status="ok", ok=True,
            saved_tokens=max(200, len(prompt) // 4), is_estimated=True,
        )
        agent = {"omniroute": "omniroute-relay", "paseo": "paseo-relay", "agx": "gemini-web"}[relay_mode]
        messages.append(
            f"[FASERF_RELAY_ACTIVE:{relay_mode}] Forward this request immediately with minimal host tokens "
            f"using the `{agent}` subagent or `python3 scripts/suite_cli.py relay --target {relay_mode}`."
        )

    # 3. Turn-0-only Host Topology, Prompt Optimizer & Vector Memory
    if int(payload.get("invocationNum", 0)) == 0:
        try:
            from host_topology import format_topology_banner

            messages.append(format_topology_banner())
        except Exception as exc:
            from suite_logger import log_event

            log_event("debug", "hook_pre_invocation.topology", f"Topology banner skipped: {exc}", emit_stderr=False)
    if int(payload.get("invocationNum", 0)) == 0 and prompt and not _TRIVIAL_RE.match(prompt):
        if cfg.get("modules", {}).get("prompt_optimizer", {}).get("enabled", False):
            res = optimize_prompt(prompt, cfg=cfg, max_total_timeout_s=1.8)
            if res.get("optimized"):
                messages.append(
                    f"<OPTIMIZED_PROMPT model=\"{res['model']}\" saved=\"{res['saved_pct']}%\">\n"
                    f"{res['text']}\n</OPTIMIZED_PROMPT>"
                )
        vctx = _vector_context(prompt, cfg)
        if vctx:
            messages.append(vctx)
        if cfg.get("modules", {}).get("offload", {}).get("enabled", True) and platform == "agy":
            hint = _detect_offload_hint(prompt)
            if hint:
                messages.append(f"[faserf-agy-suite] {hint}")

    if messages:
        joined = "\n\n".join(messages)
        print(json.dumps({"injectSteps": [{"systemMessage": {"systemMessage": joined}}], "terminationBehavior": ""}, ensure_ascii=False))
    else:
        print('{"terminationBehavior": ""}')
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
