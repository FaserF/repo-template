"""Zero-dependency OpenAI-compatible OmniRoute client for weak-AI offloading."""

from __future__ import annotations

import json
import os
import urllib.error
import urllib.request
from typing import Any


def _base_url() -> str:
    url = os.environ.get("OMNIROUTE_URL", "").strip().rstrip("/")
    if not url:
        raise RuntimeError("OMNIROUTE_URL is not set (e.g. http://localhost:20128/v1).")
    return url if url.endswith("/v1") else f"{url}/v1"


def chat_completion(
    prompt: str,
    *,
    model: str = "auto/fast",
    system: str = "Be concise and factual. Output only the requested result.",
    timeout: int = 30,
    max_tokens: int = 800,
) -> str:
    """Send a chat completion request to OmniRoute and return the text reply."""
    url = f"{_base_url()}/chat/completions"
    headers = {"Content-Type": "application/json"}
    api_key = os.environ.get("OMNIROUTE_API_KEY", "").strip()
    if api_key:
        headers["Authorization"] = f"Bearer {api_key}"
    payload: dict[str, Any] = {
        "model": model,
        "messages": [
            {"role": "system", "content": system},
            {"role": "user", "content": prompt},
        ],
        "max_tokens": max_tokens,
    }
    req = urllib.request.Request(
        url,
        data=json.dumps(payload).encode("utf-8"),
        headers=headers,
        method="POST",
    )
    try:
        with urllib.request.urlopen(req, timeout=timeout) as resp:
            data = json.loads(resp.read().decode("utf-8"))
    except urllib.error.HTTPError as exc:
        body = exc.read().decode("utf-8", errors="ignore")[:240]
        raise RuntimeError(f"OmniRoute HTTP {exc.code}: {body}") from exc
    except urllib.error.URLError as exc:
        raise RuntimeError(f"OmniRoute unreachable: {exc.reason}") from exc
    choices = data.get("choices") or []
    if not choices:
        raise RuntimeError("OmniRoute returned no choices.")
    return str((choices[0].get("message") or {}).get("content") or "").strip()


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
