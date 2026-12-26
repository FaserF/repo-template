"""OpenAI-compatible OmniRoute client delegating to faserf_ai_core.omniroute when available."""

from __future__ import annotations

import ast
import hashlib
import json
import os
import re
import threading
import time
import urllib.error
import urllib.request
from collections import OrderedDict
from typing import Any

from auth_manager import get_service_token
from config_store import load_config

try:
    from faserf_ai_core.omniroute import OmniRouteConfig as _CoreConfig
    from faserf_ai_core.omniroute import OmniRouteError as _CoreError
    from faserf_ai_core.omniroute import SyncOmniRouteClient as _CoreSyncClient
    from faserf_ai_core.omniroute import TTLLRUCache as _CoreTTLLRUCache
    from faserf_ai_core.omniroute import parse_llm_json as _core_parse_llm_json
    from faserf_ai_core.omniroute import strip_think_tags as _core_strip_think_tags

    _HAS_AI_CORE_OMNIROUTE = True
except ImportError:  # pragma: no cover - standalone bootstrap fallback
    _CoreConfig = None  # type: ignore[assignment,misc]
    _CoreError = None  # type: ignore[assignment,misc]
    _CoreSyncClient = None  # type: ignore[assignment,misc]
    _CoreTTLLRUCache = None  # type: ignore[assignment,misc]
    _core_parse_llm_json = None  # type: ignore[assignment]
    _core_strip_think_tags = None  # type: ignore[assignment]
    _HAS_AI_CORE_OMNIROUTE = False

DEFAULT_MODELS: tuple[str, ...] = ("auto/fast", "auto/coding", "auto/smart")
_LAST_USAGE = threading.local()
_THINK_RE = re.compile(r"<think\b[^>]*>.*?</think>", re.IGNORECASE | re.DOTALL)
_UNCLOSED_THINK_RE = re.compile(r"<think\b[^>]*>.*$", re.IGNORECASE | re.DOTALL)
_FENCE_RE = re.compile(r"^\s*```(?:[a-zA-Z0-9_+-]+)?\s*\r?\n?(.*?)\r?\n?```\s*$", re.DOTALL)


class _FallbackTTLCache:
    """Minimal stdlib TTL/LRU cache used when faserf_ai_core.omniroute is unavailable."""

    def __init__(self, *, max_entries: int = 256, default_ttl_seconds: float = 3600.0) -> None:
        self._max_entries = max(1, max_entries)
        self._default_ttl = float(default_ttl_seconds)
        self._entries: OrderedDict[str, tuple[float, Any]] = OrderedDict()

    def get(self, key: str) -> Any | None:
        entry = self._entries.get(key)
        if entry is None:
            return None
        expires_at, value = entry
        if expires_at <= time.time():
            self._entries.pop(key, None)
            return None
        self._entries.move_to_end(key)
        return value

    def set(self, key: str, value: Any, *, ttl_seconds: float | None = None) -> None:
        ttl = self._default_ttl if ttl_seconds is None else float(ttl_seconds)
        if ttl <= 0:
            self._entries.pop(key, None)
            return
        self._entries[key] = (time.time() + ttl, value)
        self._entries.move_to_end(key)
        while len(self._entries) > self._max_entries:
            self._entries.popitem(last=False)

    def clear(self) -> None:
        self._entries.clear()


_CACHE_LOCK = threading.Lock()
_CACHE_INSTANCE: Any = None
_CACHE_PERSIST_PATH: str | None = None


def _get_cache() -> Any:
    """Return shared TTL/LRU cache (disk-backed only when OMNIROUTE_CACHE_PATH is set)."""
    global _CACHE_INSTANCE, _CACHE_PERSIST_PATH
    persist_path = os.environ.get("OMNIROUTE_CACHE_PATH", "").strip() or None
    with _CACHE_LOCK:
        if _CACHE_INSTANCE is None or _CACHE_PERSIST_PATH != persist_path:
            _CACHE_PERSIST_PATH = persist_path
            if _HAS_AI_CORE_OMNIROUTE and _CoreTTLLRUCache is not None:
                _CACHE_INSTANCE = _CoreTTLLRUCache(
                    max_entries=256,
                    default_ttl_seconds=3600.0,
                    persist_path=persist_path,
                )
            else:
                _CACHE_INSTANCE = _FallbackTTLCache(max_entries=256, default_ttl_seconds=3600.0)
        return _CACHE_INSTANCE


def strip_think_tags(text: str) -> str:
    """Strip reasoning ``<think>...</think>`` blocks (including unclosed trailing tags)."""
    if _core_strip_think_tags is not None:
        return str(_core_strip_think_tags(text))
    if not text:
        return ""
    cleaned = _THINK_RE.sub("", text)
    cleaned = _UNCLOSED_THINK_RE.sub("", cleaned)
    return cleaned.strip()


def parse_llm_json(text: str, *, default: Any = None) -> Any:
    """Parse JSON from raw LLM output, delegating to faserf_ai_core.omniroute when present."""
    if _core_parse_llm_json is not None:
        return _core_parse_llm_json(text, default=default)
    cleaned = strip_think_tags(text)
    if not cleaned:
        return default
    match = _FENCE_RE.match(cleaned)
    if match:
        cleaned = match.group(1).strip()
    try:
        return json.loads(cleaned)
    except json.JSONDecodeError:
        decoder = json.JSONDecoder()
        for idx, ch in enumerate(cleaned):
            if ch not in "{[":
                continue
            try:
                parsed, _ = decoder.raw_decode(cleaned, idx)
                return parsed
            except json.JSONDecodeError:
                continue
        return default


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


def _api_key() -> str:
    return os.environ.get("OMNIROUTE_API_KEY", "").strip() or get_service_token("omniroute")


def _auth_headers(*, json_body: bool = False) -> dict[str, str]:
    headers = {"Accept": "application/json"}
    if json_body:
        headers["Content-Type"] = "application/json"
    api_key = _api_key()
    if api_key:
        headers["Authorization"] = f"Bearer {api_key}"
    return headers


def _read_json_response(resp: Any) -> dict[str, Any]:
    return json.loads(resp.read().decode("utf-8", errors="replace"))


def _store_usage(raw_usage: Any) -> None:
    if isinstance(raw_usage, dict):
        _LAST_USAGE.data = {
            "prompt_tokens": int(raw_usage.get("prompt_tokens") or 0),
            "completion_tokens": int(raw_usage.get("completion_tokens") or 0),
            "total_tokens": int(raw_usage.get("total_tokens") or 0),
        }
    else:
        _LAST_USAGE.data = {}


def _extract_content(raw_content: Any) -> str:
    if isinstance(raw_content, list):
        content = "".join(
            str(part.get("text") or "")
            for part in raw_content
            if isinstance(part, dict) and part.get("text")
        ).strip()
    else:
        raw_str = str(raw_content or "").strip()
        if raw_str.startswith("[{") and "'type': 'text'" in raw_str:
            try:
                parsed = ast.literal_eval(raw_str)
                if isinstance(parsed, list):
                    content = "".join(
                        str(p.get("text") or "")
                        for p in parsed
                        if isinstance(p, dict) and p.get("text")
                    ).strip()
                else:
                    content = raw_str
            except (ValueError, SyntaxError):
                content = raw_str
        else:
            content = raw_str
    return strip_think_tags(content)


def _cache_key(model: str, system: str, prompt: str, max_tokens: int) -> str:
    raw = json.dumps(
        {"model": model, "system": system, "prompt": prompt, "max_tokens": max_tokens},
        sort_keys=True,
        ensure_ascii=False,
    )
    return f"agy:omniroute:{hashlib.sha256(raw.encode('utf-8')).hexdigest()}"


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


def _chat_completion_via_core(
    base_url: str,
    api_key: str,
    messages: list[dict[str, str]],
    *,
    model: str,
    timeout: int,
    max_tokens: int,
    cache_ttl_seconds: float,
) -> str:
    cache_key = ""
    if cache_ttl_seconds > 0:
        sys_text = next((m.get("content", "") for m in messages if m.get("role") == "system"), "")
        usr_text = next((m.get("content", "") for m in messages if m.get("role") == "user"), "")
        cache_key = _cache_key(model, sys_text, usr_text, max_tokens)
    if cache_key:
        cached = _get_cache().get(cache_key)
        if isinstance(cached, dict) and isinstance(cached.get("content"), str) and cached["content"]:
            _store_usage(cached.get("usage"))
            return cached["content"]
        if isinstance(cached, str) and cached:
            return cached
    cfg = _CoreConfig(
        base_url=base_url,
        api_key=api_key,
        session_source="faserf-agy-suite",
        read_timeout_ms=max(1000, int(timeout) * 1000),
        max_retries_per_model=1,
        default_ttl_seconds=max(1.0, float(cache_ttl_seconds)) if cache_ttl_seconds > 0 else 1.0,
    )
    client = _CoreSyncClient(cfg, cache=None)
    try:
        resp = client.chat(
            messages,
            models=(model,),
            max_tokens=max_tokens,
            use_cache=False,
        )
    except _CoreError as exc:
        if exc.status is not None:
            raise RuntimeError(f"OmniRoute HTTP {exc.status}: {exc}") from exc
        raise RuntimeError(f"OmniRoute unreachable: {exc}") from exc
    except urllib.error.HTTPError as exc:
        body = exc.read().decode("utf-8", errors="ignore")[:240]
        raise RuntimeError(f"OmniRoute HTTP {exc.code}: {body}") from exc
    except urllib.error.URLError as exc:
        raise RuntimeError(f"OmniRoute unreachable: {exc.reason}") from exc
    except (TimeoutError, OSError) as exc:
        raise RuntimeError(f"OmniRoute timeout: {exc}") from exc

    _store_usage(resp.usage)
    raw_choices = resp.raw.get("choices") if isinstance(resp.raw, dict) else None
    if isinstance(raw_choices, list) and not raw_choices:
        raise RuntimeError("OmniRoute returned no choices.")
    content = _extract_content(resp.content)
    if not content:
        raise RuntimeError("OmniRoute returned empty content (reasoning token budget exhausted).")
    if cache_key:
        _get_cache().set(
            cache_key,
            {"content": content, "usage": get_last_usage()},
            ttl_seconds=cache_ttl_seconds,
        )
    return content


def _chat_completion_stdlib(
    base_url: str,
    messages: list[dict[str, str]],
    *,
    model: str,
    timeout: int,
    max_tokens: int,
) -> str:
    payload: dict[str, Any] = {"model": model, "messages": messages, "max_tokens": max_tokens}
    req = urllib.request.Request(
        f"{base_url}/chat/completions",
        data=json.dumps(payload, ensure_ascii=False).encode("utf-8"),
        headers=_auth_headers(json_body=True),
        method="POST",
    )
    try:
        with urllib.request.urlopen(req, timeout=timeout) as resp:
            data = _read_json_response(resp)
        _store_usage(data.get("usage") if isinstance(data, dict) else None)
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
    content = _extract_content((choices[0].get("message") or {}).get("content"))
    if not content:
        raise RuntimeError("OmniRoute returned empty content (reasoning token budget exhausted).")
    return content


def chat_completion(
    prompt: str,
    *,
    model: str = "auto/fast",
    system: str = "Be concise and factual. Output only the requested result.",
    timeout: int = 30,
    max_tokens: int = 2400,
    cache_ttl_seconds: float = 0.0,
) -> str:
    """Send a chat completion request to OmniRoute and return the text reply."""
    _LAST_USAGE.data = {}
    messages = [
        {"role": "system", "content": system},
        {"role": "user", "content": prompt},
    ]
    base_url = _base_url()
    if _HAS_AI_CORE_OMNIROUTE and _CoreSyncClient is not None and _CoreConfig is not None:
        return _chat_completion_via_core(
            base_url,
            _api_key(),
            messages,
            model=model,
            timeout=timeout,
            max_tokens=max_tokens,
            cache_ttl_seconds=cache_ttl_seconds,
        )

    ck = _cache_key(model, system, prompt, max_tokens) if cache_ttl_seconds > 0 else ""
    if ck:
        cached = _get_cache().get(ck)
        if isinstance(cached, dict) and isinstance(cached.get("content"), str) and cached["content"]:
            _store_usage(cached.get("usage"))
            return cached["content"]
        if isinstance(cached, str) and cached:
            return cached
    content = _chat_completion_stdlib(
        base_url,
        messages,
        model=model,
        timeout=timeout,
        max_tokens=max_tokens,
    )
    if ck:
        _get_cache().set(
            ck,
            {"content": content, "usage": get_last_usage()},
            ttl_seconds=cache_ttl_seconds,
        )
    return content


def triage_text(
    text: str,
    *,
    model: str = "auto/fast",
    cache_ttl_seconds: float = 3600.0,
) -> str:
    """Classify severity and propose the next single action for a log or error snippet."""
    prompt = (
        "Classify severity (CRITICAL/WARN/INFO), list root cause in 1 line, "
        "and suggest 1 concise next action.\n\n" + text[:6000]
    )
    return chat_completion(
        prompt, model=model, max_tokens=250, cache_ttl_seconds=cache_ttl_seconds
    )


def summarize_text(
    text: str,
    *,
    model: str = "auto/fast",
    cache_ttl_seconds: float = 3600.0,
) -> str:
    """Condense raw output into at most 5 concise bullet points."""
    prompt = "Summarize in <= 5 short bullet points, preserving key errors/counts/paths:\n\n" + text[:12000]
    return chat_completion(
        prompt, model=model, max_tokens=400, cache_ttl_seconds=cache_ttl_seconds
    )
