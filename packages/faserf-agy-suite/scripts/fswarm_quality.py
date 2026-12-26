"""Quality guard (refusal/no-FS detection), payload text extraction & AGX backend helper."""

from __future__ import annotations

import json
import os
import re
import time
import urllib.error
import urllib.request
from typing import Any

from auth_manager import get_service_token
from config_store import load_config
from mcphub_proxy import call_mcphub_tool

DEFENSIVE_REVIEW_SYSTEM = (
    "You are a senior defensive software engineer performing an authorized static review of a "
    "first-party repository using the concrete excerpts and metadata provided inline. "
    "Analyze ONLY the provided evidence and respond concisely with prioritized P0-P3 findings "
    "citing exact file paths, line numbers, root cause, and minimal concrete fixes. "
    "Never invent defects: if the provided evidence is clean for a checklist item, reply "
    "'No findings — checks clean' instead of fabricating issues."
)

OMNIROUTE_CASCADE: tuple[str, ...] = ("auto/coding", "auto/fast", "auto/smart")

_REFUSAL_PATTERNS: tuple[re.Pattern[str], ...] = (
    re.compile(r"\bi\s+cannot\s+perform\s+a\s+security\s+audit\b", re.I),
    re.compile(r"\bi\s+can'?t\s+(?:perform|conduct|run)\s+(?:a\s+)?(?:security\s+)?audit\b", re.I),
    re.compile(r"\bi(?:'m|\s+am)\s+sorry[,.]?\s+i\s+(?:can'?t|cannot)\s+(?:assist|help|comply|perform)\b", re.I),
    re.compile(r"\bas\s+an\s+ai(?:\s+language\s+model)?[,.]?\s+i\s+(?:can'?t|cannot)\b", re.I),
    re.compile(r"\bi\s+cannot\s+analyze\s+repositories\s+for\s+vulnerabilities\b", re.I),
)

_NO_FS_PATTERNS: tuple[re.Pattern[str], ...] = (
    re.compile(r"\bunable\s+to\s+access\s+(?:local\s+)?file\s*system\b", re.I),
    re.compile(r"\bcannot\s+(?:directly\s+)?access\s+(?:your\s+)?local\s+files?\b", re.I),
    re.compile(r"\bdon'?t\s+have\s+access\s+to\s+(?:your\s+)?(?:local\s+)?(?:file\s*system|files|repository|repo)\b", re.I),
    re.compile(r"\bi\s+do\s+not\s+have\s+access\s+to\s+(?:your\s+)?(?:local\s+)?(?:file\s*system|files|disk)\b", re.I),
    re.compile(r"\bcannot\s+directly\s+inspect\s+files\s+on\s+your\b", re.I),
)


def extract_backend_text(value: Any) -> str:
    """Extract clean human-readable text from MCPHub, dict, or plain-string backend payloads."""
    if value is None:
        return ""
    if isinstance(value, str):
        return value.strip()
    if isinstance(value, dict):
        if "structuredContent" in value and isinstance(value["structuredContent"], dict):
            nested = extract_backend_text(value["structuredContent"])
            if nested:
                return nested
        for key in ("display_text", "answer", "output", "response", "text", "result", "summary"):
            cand = value.get(key)
            if isinstance(cand, str) and cand.strip():
                return cand.strip()
            if isinstance(cand, (dict, list)) and cand:
                nested = extract_backend_text(cand)
                if nested:
                    return nested
        content = value.get("content")
        if isinstance(content, list):
            chunks: list[str] = []
            for item in content:
                if isinstance(item, dict) and isinstance(item.get("text"), str) and item["text"].strip():
                    raw = item["text"].strip()
                    if raw.startswith("{") and raw.endswith("}"):
                        try:
                            parsed = json.loads(raw)
                            extracted = extract_backend_text(parsed)
                            if extracted:
                                chunks.append(extracted)
                                continue
                        except json.JSONDecodeError:
                            chunks.append(raw)
                            continue
                    chunks.append(raw)
            if chunks:
                return "\n".join(chunks).strip()
        return json.dumps(value, ensure_ascii=False)
    if isinstance(value, list):
        return json.dumps(value, ensure_ascii=False)
    return str(value).strip()


def validate_backend_output(
    backend: str,
    output: Any,
    *,
    enabled: bool = True,
    max_chars: int = 6000,
    reject_rag_dump: bool = False,
) -> str:
    """Validate backend reply, rejecting empty text, safety refusals, no-FS deflections, and raw RAG dumps."""
    text = extract_backend_text(output)
    if not text:
        raise RuntimeError(f"{backend} returned empty output")
    if enabled:
        for pat in _REFUSAL_PATTERNS:
            if pat.search(text):
                raise RuntimeError(f"{backend} output rejected by quality guard: safety refusal")
        for pat in _NO_FS_PATTERNS:
            if pat.search(text):
                raise RuntimeError(f"{backend} output rejected by quality guard: no filesystem access deflection")
        if reject_rag_dump and ('"rag_hits"' in text or '"pg19_halfvec_hnsw"' in text) and "P0" not in text and "P1" not in text and "P2" not in text and "No findings" not in text:
            raise RuntimeError(f"{backend} output rejected by quality guard: raw RAG dump instead of code review")
        if text.startswith("{") and text.endswith("}"):
            try:
                parsed = json.loads(text)
                if isinstance(parsed, dict):
                    if parsed.get("ok") is False:
                        err = str(parsed.get("error") or parsed.get("message") or "backend error")
                        raise RuntimeError(f"{backend} returned error payload: {err[:180]}")
                    # Reject async fire-and-forget dispatch receipts that carry no actual result text
                    receipt_keys = {"ok", "entry_id", "task_id", "thread_id", "status", "queued"}
                    has_receipt_marker = any(k in parsed for k in ("entry_id", "thread_id", "queued")) or str(parsed.get("status") or "").lower() in ("queued", "submitted", "dispatched")
                    if has_receipt_marker and set(parsed.keys()) <= receipt_keys and not any(
                        parsed.get(k) for k in ("display_text", "answer", "output", "response", "text", "summary")
                    ):
                        raise RuntimeError(f"{backend} returned async dispatch receipt with no analysis content")
            except json.JSONDecodeError:
                return text[:max_chars]
    return text[:max_chars]


def _agx_http_chat(prompt: str, *, cfg: dict[str, Any], model: str, timeout_s: int, http_fn: Any = None) -> str:
    base = (os.environ.get("AGX_URL", "").strip() or str((cfg.get("services") or {}).get("agx_url") or "").strip()).rstrip("/")
    if not base:
        raise RuntimeError("AGX is not configured (set modules.fswarm.agx_tool or services.agx_url).")
    url = f"{base}/chat/completions" if base.endswith("/v1") else f"{base}/v1/chat/completions"
    payload: dict[str, Any] = {
        "model": model or "auto",
        "messages": [
            {"role": "system", "content": DEFENSIVE_REVIEW_SYSTEM},
            {"role": "user", "content": prompt},
        ],
    }
    if http_fn is not None:
        return str(http_fn(url, payload, timeout_s=timeout_s))
    headers = {"Accept": "application/json", "Content-Type": "application/json"}
    token = os.environ.get("AGX_API_KEY", "").strip() or get_service_token("agx")
    if token:
        headers["Authorization"] = f"Bearer {token}"
    req = urllib.request.Request(url, data=json.dumps(payload).encode("utf-8"), headers=headers, method="POST")
    try:
        with urllib.request.urlopen(req, timeout=timeout_s) as resp:
            data = json.loads(resp.read().decode("utf-8", errors="replace"))
    except urllib.error.HTTPError as exc:
        body = exc.read().decode("utf-8", errors="ignore")[:240]
        raise RuntimeError(f"AGX HTTP {exc.code}: {body}") from exc
    except urllib.error.URLError as exc:
        raise RuntimeError(f"AGX unreachable: {exc.reason}") from exc
    choices = data.get("choices") or []
    if not choices:
        raise RuntimeError("AGX returned no choices.")
    return str((choices[0].get("message") or {}).get("content") or "").strip()


def exec_agx(
    task: dict[str, Any],
    prompt: str,
    *,
    timeout_s: int,
    cfg: dict[str, Any] | None = None,
    max_output_chars: int = 6000,
    mcphub_fn: Any = None,
    http_fn: Any = None,
) -> str:
    """Invoke AGX (Gemini Web pool) MCPHub-first with polling and optional HTTP fallback."""
    active_cfg = cfg if cfg is not None else load_config()
    fs_cfg = (active_cfg.get("modules") or {}).get("fswarm") or {}
    quality_guard = bool(fs_cfg.get("quality_guard", True))
    agx_tool = str(fs_cfg.get("agx_tool") or "").strip()
    status_tool = str(fs_cfg.get("agx_status_tool") or "").strip()
    cancel_tool = str(fs_cfg.get("agx_cancel_tool") or "").strip()
    feature_mode = str(task.get("agx_feature_mode") or fs_cfg.get("agx_feature_mode") or "chat").strip()
    primary_model = str(task.get("agx_model") or fs_cfg.get("agx_model") or "neon").strip()
    agx_effort = str(task.get("agx_effort") or fs_cfg.get("agx_effort") or "").strip()
    raw_ladder = fs_cfg.get("agx_model_ladder") or ["neon", "helium", "auto"]
    model_ladder = list(dict.fromkeys([primary_model, *(str(m).strip() for m in raw_ladder if str(m).strip())]))
    eff_timeout = max(10, min(timeout_s, 180))
    ladder_deadline = time.monotonic() + eff_timeout

    if agx_tool:
        call_hub = mcphub_fn or call_mcphub_tool
        last_err: Exception | None = None
        for idx, model in enumerate(model_ladder):
            rem_total = ladder_deadline - time.monotonic()
            if rem_total <= 2.0:
                last_err = last_err or RuntimeError(f"AGX budget exhausted ({eff_timeout}s)")
                break
            models_left = max(1, len(model_ladder) - idx)
            model_budget = max(10.0, min(rem_total, (rem_total / models_left) + 8.0))
            wait_s = min(15, max(3, int(model_budget * 0.45)))
            args: dict[str, Any] = {
                "prompt": f"{DEFENSIVE_REVIEW_SYSTEM}\n\n{prompt}",
                "session_key": f"fswarm-{task.get('id') or 'default'}-{model}",
                "relay_enabled": True,
                "wait_seconds": wait_s,
                "feature_mode": feature_mode,
            }
            if model:
                args["model"] = model
            if agx_effort:
                args["effort"] = agx_effort
            res = call_hub(agx_tool, args, timeout_s=max(5, min(int(model_budget) + 5, int(rem_total) + 2)))
            if not res.get("ok"):
                last_err = RuntimeError(f"AGX MCPHub call failed ({model}): {str(res.get('error'))[:220]}")
                continue
            payload = res.get("result")
            data = _unwrap_mcp_json(payload)
            state = str(data.get("status") or "").lower()
            task_id = str(data.get("task_id") or "").strip()
            if state == "running" and task_id and status_tool:
                poll_deadline = min(ladder_deadline, time.monotonic() + max(5.0, model_budget - wait_s))
                while time.monotonic() < poll_deadline:
                    poll_wait = min(12, max(1, int(poll_deadline - time.monotonic())))
                    rem_poll = max(5, int(ladder_deadline - time.monotonic()) + 2)
                    st = call_hub(status_tool, {"task_id": task_id, "wait_seconds": poll_wait}, timeout_s=min(poll_wait + 10, rem_poll))
                    if not st.get("ok"):
                        last_err = RuntimeError(f"AGX status poll failed ({model}): {str(st.get('error'))[:200]}")
                        state = "error"
                        break
                    data = _unwrap_mcp_json(st.get("result"))
                    state = str(data.get("status") or "").lower()
                    if state in ("completed", "done", "ok"):
                        break
                    if state in ("failed", "cancelled", "canceled", "needs_approval", "needs_input"):
                        errs = "; ".join(str(e) for e in (data.get("errors") or []))[:180]
                        last_err = RuntimeError(f"AGX task {task_id} ({model}) ended with status={state}" + (f": {errs}" if errs else ""))
                        break
                    if state == "running":
                        if "elapsed" in data and float(data.get("elapsed") or 0.0) == 0.0 and int(data.get("round_count") or 0) == 0 and not str(data.get("conversation_id") or "").strip():
                            if cancel_tool:
                                call_hub(cancel_tool, {"task_id": task_id}, timeout_s=5)
                            raise RuntimeError(f"AGX worker stalled (task {task_id} on {model} stayed at elapsed=0.0); cancelled")
                    preview = str(data.get("live_text_preview") or "").lower()
                    if "seem to be encountering an error" in preview:
                        if cancel_tool:
                            call_hub(cancel_tool, {"task_id": task_id}, timeout_s=5)
                        last_err = RuntimeError(f"AGX task {task_id} ({model}) returned upstream error preview; cancelled")
                        state = "failed"
                        break
                if state == "running":
                    if cancel_tool:
                        call_hub(cancel_tool, {"task_id": task_id}, timeout_s=5)
                    last_err = RuntimeError(f"AGX task {task_id} ({model}) timed out and was cancelled")
                    continue
            elif state in ("failed", "cancelled", "canceled", "needs_approval", "needs_input"):
                errs = "; ".join(str(e) for e in (data.get("errors") or []))[:180]
                last_err = RuntimeError(f"AGX task ({model}) ended with status={state}" + (f": {errs}" if errs else ""))
                continue
            if state in ("completed", "done", "ok", ""):
                try:
                    return validate_backend_output("agx", data or payload, enabled=quality_guard, max_chars=max_output_chars)
                except RuntimeError as exc:
                    last_err = exc
                    continue
        if os.environ.get("AGX_URL", "").strip() or str((active_cfg.get("services") or {}).get("agx_url") or "").strip():
            rem_http = ladder_deadline - time.monotonic()
            if rem_http >= 8.0:
                raw_http = _agx_http_chat(prompt, cfg=active_cfg, model="auto", timeout_s=int(rem_http), http_fn=http_fn)
                return validate_backend_output("agx", raw_http, enabled=quality_guard, max_chars=max_output_chars)
            raise last_err or RuntimeError("AGX ladder exhausted within timeout budget")
        raise last_err or RuntimeError("AGX ladder exhausted")

    raw_text = _agx_http_chat(prompt, cfg=active_cfg, model=primary_model, timeout_s=eff_timeout, http_fn=http_fn)
    return validate_backend_output("agx", raw_text, enabled=quality_guard, max_chars=max_output_chars)


def _unwrap_mcp_json(result: Any) -> dict[str, Any]:
    if isinstance(result, dict):
        structured = result.get("structuredContent")
        if isinstance(structured, dict):
            return structured
        content = result.get("content")
        if isinstance(content, list):
            for item in content:
                if isinstance(item, dict) and isinstance(item.get("text"), str):
                    raw = item["text"].strip()
                    idx = raw.find("{")
                    if idx >= 0:
                        try:
                            parsed = json.loads(raw[idx:])
                            if isinstance(parsed, dict):
                                return parsed
                        except json.JSONDecodeError:
                            continue
        return result
    return {}
