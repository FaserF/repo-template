"""Zero-dependency OpenAI-compatible OmniRoute client for weak-AI offloading."""

from __future__ import annotations

import json
import os
import threading
import urllib.error
import urllib.request
from typing import Any

from auth_manager import get_service_token
from config_store import load_config

DEFAULT_MODELS: tuple[str, ...] = ("auto/fast", "auto/coding", "auto/smart")
_LAST_USAGE = threading.local()


def get_last_usage() -> dict[str, int]:
    """Return token usage from the last chat_completion call on this thread."""
    u = getattr(_LAST_USAGE, "data", None)
    return dict(u) if isinstance(u, dict) else {}


def _base_url() -> str:
    url = os.environ.get("OMNIROUTE_URL", "").strip().rstrip("/")
    if not url:
        url = str(load_config().get("services", {}).get("omniroute_url") or "").strip().rstrip("/")
    if not url:
        raise RuntimeError("OMNIROUTE_URL is not set (configure in Settings UI or env).")
    return url if url.endswith("/v1") else f"{url}/v1"


def _auth_headers(*, json_body: bool = False) -> dict[str, str]:
    headers = {"Accept": "application/json"}
    if json_body:
        headers["Content-Type"] = "application/json"
    api_key = os.environ.get("OMNIROUTE_API_KEY", "").strip() or get_service_token("omniroute")
    if api_key:
        headers["Authorization"] = f"Bearer {api_key}"
    return headers


def _read_json_response(resp: Any) -> dict[str, Any]:
    return json.loads(resp.read().decode("utf-8", errors="replace"))


def list_models(*, timeout: int = 10) -> list[str]:
    """Return available OmniRoute model IDs, falling back to default auto tiers."""
    try:
        req = urllib.request.Request(f"{_base_url()}/models", headers=_auth_headers(), method="GET")
        with urllib.request.urlopen(req, timeout=timeout) as resp:
            data = json.loads(resp.read().decode("utf-8", errors="replace"))
        items = data.get("data") if isinstance(data, dict) else []
        models = [str(m["id"]) for m in items if isinstance(m, dict) and m.get("id")]
        return models or list(DEFAULT_MODELS)
    except (RuntimeError, urllib.error.URLError, TimeoutError, OSError, json.JSONDecodeError):
        return list(DEFAULT_MODELS)


def chat_completion(
    prompt: str,
    *,
    model: str = "auto/fast",
    system: str = "Be concise and factual. Output only the requested result.",
    timeout: int = 30,
    max_tokens: int = 2400,
) -> str:
    """Send a chat completion request to OmniRoute and return the text reply."""
    payload: dict[str, Any] = {
        "model": model,
        "messages": [
            {"role": "system", "content": system},
            {"role": "user", "content": prompt},
        ],
        "max_tokens": max_tokens,
    }
    req = urllib.request.Request(
        f"{_base_url()}/chat/completions",
        data=json.dumps(payload).encode("utf-8"),
        headers=_auth_headers(json_body=True),
        method="POST",
    )
    try:
        _LAST_USAGE.data = {}
        with urllib.request.urlopen(req, timeout=timeout) as resp:
            data = json.loads(resp.read().decode("utf-8", errors="replace"))
        raw_usage = data.get("usage") if isinstance(data, dict) else None
        if isinstance(raw_usage, dict):
            _LAST_USAGE.data = {
                "prompt_tokens": int(raw_usage.get("prompt_tokens") or 0),
                "completion_tokens": int(raw_usage.get("completion_tokens") or 0),
                "total_tokens": int(raw_usage.get("total_tokens") or 0),
            }
    except urllib.error.HTTPError as exc:
        body = exc.read().decode("utf-8", errors="ignore")[:240]
        raise RuntimeError(f"OmniRoute HTTP {exc.code}: {body}") from exc
    except urllib.error.URLError as exc:
        raise RuntimeError(f"OmniRoute unreachable: {exc.reason}") from exc
    except (TimeoutError, OSError) as exc:
        raise RuntimeError(f"OmniRoute timeout: {exc}") from exc
    choices = data.get("choices") or []
    if not choices:
        raise RuntimeError("OmniRoute returned no choices.")
    raw_content = (choices[0].get("message") or {}).get("content")
    if isinstance(raw_content, list):
        content = "".join(
            str(part.get("text") or "")
            for part in raw_content
            if isinstance(part, dict) and part.get("text")
        ).strip()
    else:
        raw_str = str(raw_content or "").strip()
        if raw_str.startswith("[{") and "'type': 'text'" in raw_str:
            import ast

            try:
                parsed = ast.literal_eval(raw_str)
                if isinstance(parsed, list):
                    content = "".join(
                        str(p.get("text") or "") for p in parsed if isinstance(p, dict) and p.get("text")
                    ).strip()
                else:
                    content = raw_str
            except (ValueError, SyntaxError):
                content = raw_str
        else:
            content = raw_str
    if not content:
        raise RuntimeError("OmniRoute returned empty content (reasoning token budget exhausted).")
    return content


def triage_text(text: str, *, model: str = "auto/fast") -> str:
    """Classify severity and propose the next single action for a log or error snippet."""
    prompt = (
        "Classify severity (CRITICAL/WARN/INFO), list root cause in 1 line, "
        "and suggest 1 concise next action.\n\n" + text[:6000]
    )
    return chat_completion(prompt, model=model, max_tokens=250)


def summarize_text(text: str, *, model: str = "auto/fast") -> str:
    """Condense raw output into at most 5 concise bullet points."""
    prompt = "Summarize in <= 5 short bullet points, preserving key errors/counts/paths:\n\n" + text[:12000]
    return chat_completion(prompt, model=model, max_tokens=400)
