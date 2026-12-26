"""ToS-safe OmniRoute Prompt Optimizer & Enricher (cascade: auto/fast -> auto/smart).

Runs strictly inside Antigravity's documented PreInvocation hook lifecycle.
Compresses filler words (optional caveman mode) and enriches prompts with
structured intent/constraints WITHOUT dropping technical facts or code details.
Always falls back cleanly to passthrough on timeout or error.
"""

from __future__ import annotations

import json
import logging
import time
import urllib.error
import urllib.request
from typing import Any

from auth_manager import get_service_token
from config_store import load_config

logger = logging.getLogger("faserf_agy_suite.prompt_optimizer")

_SYSTEM_PROMPT = (
    "You are a lossless prompt optimizer for an AI coding assistant. "
    "Rewrite the user's prompt so it is concise, structured, and unambiguous. "
    "STRICT RULES: Preserve EVERY file path, identifier, URL, flag, version, number, constraint, "
    "and error snippet verbatim. Do NOT answer the prompt, do NOT invent facts, and keep the "
    "original language (DE/EN). Output ONLY the optimized prompt text."
)

_CAVEMAN_SUFFIX = " Use terse, high-signal phrasing (remove filler/greetings, keep all technical precision)."


def _resolve_omniroute_url(cfg: dict[str, Any]) -> str:
    return str(cfg.get("services", {}).get("omniroute_url") or "").strip().rstrip("/")


def _is_already_structured(text: str) -> bool:
    """Skip already-dense prompts (URLs, code fences, or single-line paths)."""
    if text.count("```") >= 2 and len("".join(text.split("```")[1::2])) > len(text) * 0.55:
        return True
    lines = [ln.strip() for ln in text.splitlines() if ln.strip()]
    return len(lines) == 1 and (" " not in lines[0] or lines[0].startswith(("http://", "https://", "/")))


def _call_chat(
    base_url: str,
    api_key: str,
    model: str,
    prompt: str,
    *,
    caveman_mode: bool,
    timeout_s: float,
) -> tuple[str, dict[str, int]]:
    url = base_url if base_url.endswith("/chat/completions") else f"{base_url}/chat/completions"
    if "/v1/" not in url and not base_url.endswith("/v1"):
        url = f"{base_url}/v1/chat/completions"
    sys_msg = _SYSTEM_PROMPT + (_CAVEMAN_SUFFIX if caveman_mode else "")
    payload = {
        "model": model,
        "temperature": 0.1,
        "max_tokens": 512,
        "messages": [
            {"role": "system", "content": sys_msg},
            {"role": "user", "content": prompt},
        ],
    }
    headers = {"Content-Type": "application/json", "Accept": "application/json", "User-Agent": "faserf-agy-suite/1.0"}
    if api_key:
        headers["Authorization"] = f"Bearer {api_key}"
    req = urllib.request.Request(url, data=json.dumps(payload).encode("utf-8"), headers=headers, method="POST")
    with urllib.request.urlopen(req, timeout=timeout_s) as resp:
        data = json.loads(resp.read().decode("utf-8"))
    choices = data.get("choices") or []
    if not choices:
        return "", {}
    content = str(choices[0].get("message", {}).get("content") or "").strip()
    raw_usage = data.get("usage") if isinstance(data.get("usage"), dict) else {}
    usage: dict[str, int] = {}
    if raw_usage:
        in_tok = int(raw_usage.get("prompt_tokens") or raw_usage.get("input_tokens") or 0)
        out_tok = int(raw_usage.get("completion_tokens") or raw_usage.get("output_tokens") or 0)
        if in_tok > 0 or out_tok > 0:
            usage = {"prompt_tokens": in_tok, "completion_tokens": out_tok}
    return content, usage


def optimize_prompt(
    prompt: str,
    *,
    cfg: dict[str, Any] | None = None,
    force: bool = False,
    max_total_timeout_s: float | None = None,
) -> dict[str, Any]:
    """Optimize a prompt through the configured OmniRoute auto/smart cascade."""
    conf = cfg or load_config()
    opt = conf.get("modules", {}).get("prompt_optimizer", {})
    if not force and not opt.get("enabled", False):
        return {"optimized": False, "reason": "disabled", "text": prompt}

    clean = (prompt or "").strip()
    if clean.startswith("/"):
        return {"optimized": False, "reason": "slash_command", "text": prompt}
    min_chars = max(1, int(opt.get("min_prompt_chars") or 300))
    if not force and len(clean) < min_chars:
        return {"optimized": False, "reason": "too_short", "text": prompt}
    if not force and _is_already_structured(clean):
        return {"optimized": False, "reason": "already_structured", "text": prompt}

    base_url = _resolve_omniroute_url(conf)
    if not base_url:
        return {"optimized": False, "reason": "omniroute_url_missing", "text": prompt}

    cascade = [str(m).strip() for m in (opt.get("cascade") or ["auto/fast", "auto/smart"]) if str(m).strip()]
    if not cascade:
        cascade = ["auto/fast", "auto/smart"]
    # Restrict cascade strictly to auto/smart routing aliases
    allowed_cascade = [m for m in cascade if m.startswith(("auto/", "smart/")) or m in {"auto", "smart"}]
    if not allowed_cascade:
        allowed_cascade = ["auto/fast", "auto/smart"]

    api_key = get_service_token("omniroute")
    timeout_s = float(opt.get("timeout_seconds") or 1.5)
    if max_total_timeout_s is not None:
        timeout_s = min(timeout_s, max_total_timeout_s)
    caveman = bool(opt.get("caveman_mode", True))
    min_saved_pct = float(opt.get("min_saved_pct") or 5.0)

    last_err = ""
    t0 = time.monotonic()
    deadline = (t0 + max_total_timeout_s) if max_total_timeout_s is not None else None
    for model in allowed_cascade:
        call_timeout = timeout_s
        if deadline is not None:
            remaining = deadline - time.monotonic()
            if remaining <= 0.15:
                break
            call_timeout = min(timeout_s, remaining)
        try:
            call_out = _call_chat(
                base_url,
                api_key,
                model,
                clean,
                caveman_mode=caveman,
                timeout_s=call_timeout,
            )
            if isinstance(call_out, tuple):
                rewritten, usage = call_out
            else:
                rewritten, usage = str(call_out or ""), {}
            if rewritten:
                elapsed_ms = int((time.monotonic() - t0) * 1000)
                delta_chars = len(clean) - len(rewritten)
                delta_tokens = delta_chars // 4
                saved_pct = round((delta_chars / len(clean)) * 100, 1) if clean else 0.0
                has_usage = bool(usage)
                in_tok = int(usage.get("prompt_tokens") or max(1, len(clean) // 4))
                out_tok = int(usage.get("completion_tokens") or max(1, len(rewritten) // 4))
                from telemetry_store import record_event

                if delta_chars <= 0 or (not force and saved_pct < min_saved_pct):
                    record_event(
                        category="optimizer", action="optimize", backend=model,
                        status="skipped_no_gain", ok=True, elapsed_ms=elapsed_ms,
                        wasted_ms=elapsed_ms, input_tokens=in_tok, output_tokens=out_tok,
                        saved_tokens=0, saved_usd=0.0, is_estimated=not has_usage,
                        meta={"saved_pct": saved_pct, "delta_chars": delta_chars, "delta_tokens": delta_tokens, "rejected": True},
                    )
                    return {
                        "optimized": False,
                        "reason": "no_net_reduction",
                        "model": model,
                        "original_chars": len(clean),
                        "optimized_chars": len(rewritten),
                        "saved_pct": saved_pct,
                        "delta_tokens": delta_tokens,
                        "text": prompt,
                    }
                record_event(
                    category="optimizer", action="optimize", backend=model, status="ok", ok=True,
                    elapsed_ms=elapsed_ms, input_tokens=in_tok, output_tokens=out_tok,
                    saved_tokens=delta_tokens, is_estimated=not has_usage,
                    meta={"saved_pct": saved_pct, "delta_chars": delta_chars, "delta_tokens": delta_tokens, "rejected": False},
                )
                return {
                    "optimized": True,
                    "model": model,
                    "original_chars": len(clean),
                    "optimized_chars": len(rewritten),
                    "saved_pct": saved_pct,
                    "delta_tokens": delta_tokens,
                    "text": rewritten,
                }
        except (urllib.error.URLError, TimeoutError, OSError, json.JSONDecodeError, KeyError) as exc:
            last_err = str(exc)
            logger.debug("Prompt optimizer model %s failed: %s", model, exc)
            continue

    from telemetry_store import record_event

    elapsed_ms = int((time.monotonic() - t0) * 1000)
    record_event(
        category="optimizer", action="optimize", backend=allowed_cascade[-1], status="failed",
        ok=False, elapsed_ms=elapsed_ms, wasted_ms=elapsed_ms, error_msg=last_err,
    )
    return {"optimized": False, "reason": "all_models_failed", "error": last_err, "text": prompt}
