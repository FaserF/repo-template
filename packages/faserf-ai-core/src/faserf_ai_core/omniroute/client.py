"""Synchronous (stdlib) and asynchronous (aiohttp) OmniRoute clients."""

from __future__ import annotations

import asyncio
import json
import time
import urllib.error
import urllib.request
from collections.abc import Awaitable, Callable, Mapping, Sequence
from typing import Any

from ._transport import (
    CircuitBreaker,
    build_cache_key,
    build_headers,
    build_payload,
    compute_backoff_seconds,
    negotiate_payload_on_400,
    resolve_models,
)
from .cache import TTLLRUCache
from .models import (
    AICascadeRole,
    ChatResponse,
    CircuitOpenError,
    OmniRouteConfig,
    OmniRouteError,
)
from .parser import extract_choice_content, parse_llm_json, strip_think_tags

# Transport contract: (url, headers, payload, timeout_s) -> (status, resp_headers, body_text)
SyncTransport = Callable[[str, dict[str, str], dict[str, Any], float], tuple[int, Mapping[str, str], str]]
AsyncTransport = Callable[
    [str, dict[str, str], dict[str, Any], float],
    Awaitable[tuple[int, Mapping[str, str], str]],
]


def _default_sync_transport(
    url: str,
    headers: dict[str, str],
    payload: dict[str, Any],
    timeout_s: float,
) -> tuple[int, Mapping[str, str], str]:
    body = json.dumps(payload, ensure_ascii=False).encode("utf-8")
    req = urllib.request.Request(url, data=body, headers=headers, method="POST")
    try:
        with urllib.request.urlopen(req, timeout=timeout_s) as resp:
            raw = resp.read().decode("utf-8", errors="replace")
            status = int(getattr(resp, "status", getattr(resp, "code", 200)))
            hdrs = dict(resp.headers.items()) if getattr(resp, "headers", None) else {}
            return status, hdrs, raw
    except urllib.error.HTTPError as exc:
        err_body = exc.read().decode("utf-8", errors="replace") if exc.fp else ""
        return exc.code, dict(exc.headers.items()) if exc.headers else {}, err_body


async def _default_async_transport(
    url: str,
    headers: dict[str, str],
    payload: dict[str, Any],
    timeout_s: float,
) -> tuple[int, Mapping[str, str], str]:
    try:
        import aiohttp
    except ImportError as exc:
        raise ImportError(
            "Install faserf-ai-core[http] (aiohttp) to use AsyncOmniRouteClient without a custom transport"
        ) from exc
    timeout = aiohttp.ClientTimeout(total=timeout_s)
    async with aiohttp.ClientSession(timeout=timeout) as session:
        async with session.post(url, json=payload, headers=headers) as resp:
            text = await resp.text(encoding="utf-8", errors="replace")
            return resp.status, dict(resp.headers), text


def _get_header_ci(headers: Mapping[str, str], name: str) -> str | None:
    target = name.lower()
    for key, val in headers.items():
        if key.lower() == target:
            return val
    return None


def _parse_chat_response(body: str, model: str, role: str, attempts: int) -> ChatResponse:
    raw = json.loads(body) if body else {}
    if not isinstance(raw, dict):
        raise OmniRouteError("Invalid JSON object returned by OmniRoute")
    content = strip_think_tags(extract_choice_content(raw))
    usage = raw.get("usage") if isinstance(raw.get("usage"), dict) else {}
    return ChatResponse(
        content=content,
        model=str(raw.get("model") or model),
        raw=raw,
        from_cache=False,
        usage=usage,
        attempts=attempts,
        role=role,
    )


class SyncOmniRouteClient:
    """Zero-dependency OmniRoute client using stdlib ``urllib.request``."""

    def __init__(
        self,
        config: OmniRouteConfig | None = None,
        *,
        cache: TTLLRUCache | None = None,
        transport: SyncTransport | None = None,
        breaker: CircuitBreaker | None = None,
        sleep_fn: Callable[[float], None] = time.sleep,
    ) -> None:
        self.config = config or OmniRouteConfig()
        self.cache = cache
        self._transport = transport or _default_sync_transport
        self._breaker = breaker or CircuitBreaker(
            failure_threshold=self.config.circuit_breaker_failure_threshold,
            cooldown_seconds=self.config.circuit_breaker_cooldown_seconds,
        )
        self._sleep = sleep_fn

    def chat(
        self,
        messages: Sequence[Mapping[str, Any]],
        role: AICascadeRole | str = AICascadeRole.SMART,
        *,
        models: Sequence[str] | None = None,
        temperature: float | None = None,
        max_tokens: int | None = None,
        response_format: Mapping[str, Any] | None = None,
        extra: Mapping[str, Any] | None = None,
        cache_key: str | None = None,
        cache_ttl_seconds: float | None = None,
        use_cache: bool = True,
    ) -> ChatResponse:
        candidates = resolve_models(role, models)
        role_name = role.value if isinstance(role, AICascadeRole) else role.lower()
        key = cache_key or build_cache_key(
            role_name,
            candidates,
            messages,
            temperature=temperature,
            max_tokens=max_tokens,
            response_format=response_format,
        )
        if use_cache and self.cache is not None:
            cached = self.cache.get(key)
            if isinstance(cached, ChatResponse):
                return ChatResponse(
                    content=cached.content,
                    model=cached.model,
                    raw=cached.raw,
                    from_cache=True,
                    usage=cached.usage,
                    attempts=0,
                    role=cached.role,
                )

        response = self._execute_cascade(
            candidates,
            role_name,
            messages,
            temperature=temperature,
            max_tokens=max_tokens,
            response_format=response_format,
            extra=extra,
        )
        if use_cache and self.cache is not None:
            self.cache.set(key, response, ttl_seconds=cache_ttl_seconds)
        return response

    def chat_json(
        self,
        messages: Sequence[Mapping[str, Any]],
        role: AICascadeRole | str = AICascadeRole.SMART,
        *,
        default: Any = None,
        **kwargs: Any,
    ) -> Any:
        resp = self.chat(messages, role, **kwargs)
        return parse_llm_json(resp.content, default=default)

    def _execute_cascade(
        self,
        candidates: tuple[str, ...],
        role_name: str,
        messages: Sequence[Mapping[str, Any]],
        *,
        temperature: float | None,
        max_tokens: int | None,
        response_format: Mapping[str, Any] | None,
        extra: Mapping[str, Any] | None,
    ) -> ChatResponse:
        url = f"{self.config.base_url.rstrip('/')}/chat/completions"
        headers = build_headers(self.config)
        timeout_s = max(1.0, self.config.read_timeout_ms / 1000.0)
        tried: list[str] = []
        attempts = 0
        last_status: int | None = None
        last_error = "all candidate models skipped by circuit breaker"

        for model in candidates:
            if self._breaker.is_open(model):
                continue
            tried.append(model)
            payload = build_payload(
                model,
                messages,
                temperature=temperature,
                max_tokens=max_tokens,
                response_format=response_format,
                extra=extra,
            )
            negotiated = False
            retry = 0
            while True:
                attempts += 1
                try:
                    status, resp_headers, body = self._transport(url, headers, payload, timeout_s)
                except (TimeoutError, OSError) as exc:
                    last_error = str(exc)
                    if retry < self.config.max_retries_per_model:
                        self._sleep(compute_backoff_seconds(retry, self.config))
                        retry += 1
                        continue
                    self._breaker.record_failure(model)
                    break

                if 200 <= status < 300:
                    self._breaker.record_success(model)
                    return _parse_chat_response(body, model, role_name, attempts)

                last_status = status
                last_error = f"HTTP {status}: {body[:200]}"
                if status == 400 and not negotiated:
                    adjusted = negotiate_payload_on_400(payload, body, self.config)
                    if adjusted is not None:
                        payload = adjusted
                        negotiated = True
                        continue
                if status in self.config.retry_status_codes and retry < self.config.max_retries_per_model:
                    retry_after = _get_header_ci(resp_headers, "Retry-After")
                    self._sleep(compute_backoff_seconds(retry, self.config, retry_after_header=retry_after))
                    retry += 1
                    continue
                self._breaker.record_failure(model)
                break

        if not tried:
            raise CircuitOpenError(last_error, models_tried=candidates)
        raise OmniRouteError(last_error, status=last_status, models_tried=tuple(tried))


class AsyncOmniRouteClient:
    """Async OmniRoute client using ``aiohttp`` (or injectable async transport) with coalescing."""

    def __init__(
        self,
        config: OmniRouteConfig | None = None,
        *,
        cache: TTLLRUCache | None = None,
        transport: AsyncTransport | None = None,
        breaker: CircuitBreaker | None = None,
        sleep_fn: Callable[[float], Awaitable[None]] = asyncio.sleep,
    ) -> None:
        self.config = config or OmniRouteConfig()
        self.cache = cache
        self._transport = transport or _default_async_transport
        self._breaker = breaker or CircuitBreaker(
            failure_threshold=self.config.circuit_breaker_failure_threshold,
            cooldown_seconds=self.config.circuit_breaker_cooldown_seconds,
        )
        self._sleep = sleep_fn

    async def chat(
        self,
        messages: Sequence[Mapping[str, Any]],
        role: AICascadeRole | str = AICascadeRole.SMART,
        *,
        models: Sequence[str] | None = None,
        temperature: float | None = None,
        max_tokens: int | None = None,
        response_format: Mapping[str, Any] | None = None,
        extra: Mapping[str, Any] | None = None,
        cache_key: str | None = None,
        cache_ttl_seconds: float | None = None,
        use_cache: bool = True,
    ) -> ChatResponse:
        candidates = resolve_models(role, models)
        role_name = role.value if isinstance(role, AICascadeRole) else role.lower()
        key = cache_key or build_cache_key(
            role_name,
            candidates,
            messages,
            temperature=temperature,
            max_tokens=max_tokens,
            response_format=response_format,
        )

        async def _compute() -> ChatResponse:
            return await self._execute_cascade(
                candidates,
                role_name,
                messages,
                temperature=temperature,
                max_tokens=max_tokens,
                response_format=response_format,
                extra=extra,
            )

        if use_cache and self.cache is not None:
            hit_before = self.cache.hits
            result: ChatResponse = await self.cache.get_or_compute(
                key, _compute, ttl_seconds=cache_ttl_seconds
            )
            if self.cache.hits > hit_before:
                return ChatResponse(
                    content=result.content,
                    model=result.model,
                    raw=result.raw,
                    from_cache=True,
                    usage=result.usage,
                    attempts=0,
                    role=result.role,
                )
            return result
        return await _compute()

    async def chat_json(
        self,
        messages: Sequence[Mapping[str, Any]],
        role: AICascadeRole | str = AICascadeRole.SMART,
        *,
        default: Any = None,
        **kwargs: Any,
    ) -> Any:
        resp = await self.chat(messages, role, **kwargs)
        return parse_llm_json(resp.content, default=default)

    async def _execute_cascade(
        self,
        candidates: tuple[str, ...],
        role_name: str,
        messages: Sequence[Mapping[str, Any]],
        *,
        temperature: float | None,
        max_tokens: int | None,
        response_format: Mapping[str, Any] | None,
        extra: Mapping[str, Any] | None,
    ) -> ChatResponse:
        url = f"{self.config.base_url.rstrip('/')}/chat/completions"
        headers = build_headers(self.config)
        timeout_s = max(1.0, self.config.read_timeout_ms / 1000.0)
        tried: list[str] = []
        attempts = 0
        last_status: int | None = None
        last_error = "all candidate models skipped by circuit breaker"

        for model in candidates:
            if self._breaker.is_open(model):
                continue
            tried.append(model)
            payload = build_payload(
                model,
                messages,
                temperature=temperature,
                max_tokens=max_tokens,
                response_format=response_format,
                extra=extra,
            )
            negotiated = False
            retry = 0
            while True:
                attempts += 1
                try:
                    status, resp_headers, body = await self._transport(url, headers, payload, timeout_s)
                except (TimeoutError, OSError) as exc:
                    last_error = str(exc)
                    if retry < self.config.max_retries_per_model:
                        await self._sleep(compute_backoff_seconds(retry, self.config))
                        retry += 1
                        continue
                    self._breaker.record_failure(model)
                    break

                if 200 <= status < 300:
                    self._breaker.record_success(model)
                    return _parse_chat_response(body, model, role_name, attempts)

                last_status = status
                last_error = f"HTTP {status}: {body[:200]}"
                if status == 400 and not negotiated:
                    adjusted = negotiate_payload_on_400(payload, body, self.config)
                    if adjusted is not None:
                        payload = adjusted
                        negotiated = True
                        continue
                if status in self.config.retry_status_codes and retry < self.config.max_retries_per_model:
                    retry_after = _get_header_ci(resp_headers, "Retry-After")
                    await self._sleep(
                        compute_backoff_seconds(retry, self.config, retry_after_header=retry_after)
                    )
                    retry += 1
                    continue
                self._breaker.record_failure(model)
                break

        if not tried:
            raise CircuitOpenError(last_error, models_tried=candidates)
        raise OmniRouteError(last_error, status=last_status, models_tried=tuple(tried))
