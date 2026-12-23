"""Reusable async HTTP client base for Home Assistant add-on integrations.

Zero external runtime dependencies (uses HA-bundled ``aiohttp``). Designed for
direct copying/syncing into ``custom_components/<domain>/`` from
``FaserF/repo-template``.
"""

from __future__ import annotations

import asyncio
import logging
from typing import Any

import aiohttp

_LOGGER = logging.getLogger(__name__)

_TRANSIENT_STATUSES = frozenset({502, 503, 504})


class AddonClientError(Exception):
    """Base error for add-on HTTP client failures."""


class AddonConnectionError(AddonClientError):
    """Raised when the add-on endpoint is unreachable or times out."""


class AddonAuthError(AddonClientError):
    """Raised when authentication fails (HTTP 401/403)."""


class AddonRateLimitError(AddonClientError):
    """Raised when the add-on returns HTTP 429 Too Many Requests."""

    def __init__(self, message: str, retry_after: float | None = None) -> None:
        super().__init__(message)
        self.retry_after = retry_after


class AddonHttpClient:
    """Async ``aiohttp`` client with retry, backoff, auth headers, and Supervisor support."""

    def __init__(
        self,
        base_url: str,
        *,
        session: aiohttp.ClientSession | None = None,
        api_token: str = "",
        timeout_seconds: float = 15.0,
        max_retries: int = 2,
        backoff_base: float = 0.5,
        extra_headers: dict[str, str] | None = None,
    ) -> None:
        self.base_url = base_url.rstrip("/")
        self._external_session = session
        self._own_session: aiohttp.ClientSession | None = None
        self.api_token = api_token.strip()
        self.timeout_seconds = max(1.0, float(timeout_seconds))
        self.max_retries = max(0, int(max_retries))
        self.backoff_base = max(0.1, float(backoff_base))
        self.extra_headers = dict(extra_headers or {})

    async def _get_session(self) -> aiohttp.ClientSession:
        if self._external_session is not None and not self._external_session.closed:
            return self._external_session
        if self._own_session is None or self._own_session.closed:
            timeout = aiohttp.ClientTimeout(total=self.timeout_seconds)
            self._own_session = aiohttp.ClientSession(timeout=timeout)
        return self._own_session

    async def close(self) -> None:
        """Close internally managed aiohttp session, if any."""
        if self._own_session is not None and not self._own_session.closed:
            await self._own_session.close()
            self._own_session = None

    def _build_headers(self, headers: dict[str, str] | None = None) -> dict[str, str]:
        merged = dict(self.extra_headers)
        if self.api_token:
            merged.setdefault("Authorization", f"Bearer {self.api_token}")
            merged.setdefault("X-Auth-Token", self.api_token)
        if headers:
            merged.update(headers)
        return merged

    def build_url(self, path: str) -> str:
        """Join base_url and relative endpoint path."""
        clean_path = path if path.startswith("/") else f"/{path}"
        return f"{self.base_url}{clean_path}"

    async def request_json(
        self,
        method: str,
        path: str,
        *,
        json_body: Any = None,
        params: dict[str, Any] | None = None,
        headers: dict[str, str] | None = None,
        timeout_seconds: float | None = None,
    ) -> dict[str, Any]:
        """Execute an HTTP request returning parsed JSON with automatic transient retries."""
        url = self.build_url(path)
        req_headers = self._build_headers(headers)
        req_timeout = aiohttp.ClientTimeout(
            total=timeout_seconds or self.timeout_seconds
        )
        session = await self._get_session()

        last_exc: Exception | None = None
        for attempt in range(self.max_retries + 1):
            try:
                async with session.request(
                    method.upper(),
                    url,
                    json=json_body,
                    params=params,
                    headers=req_headers,
                    timeout=req_timeout,
                    allow_redirects=False,
                ) as resp:
                    if resp.status in (301, 302, 303, 307, 308):
                        loc = resp.headers.get("Location", "")
                        raise AddonAuthError(
                            f"Auth redirect ({resp.status}) to {loc} for {path}"
                        )
                    if resp.status in (401, 403):
                        raise AddonAuthError(
                            f"Authentication failed ({resp.status}) for {path}"
                        )
                    if resp.status == 429:
                        raw_retry = resp.headers.get("Retry-After")
                        retry_after = (
                            float(raw_retry)
                            if raw_retry and raw_retry.isdigit()
                            else None
                        )
                        raise AddonRateLimitError(
                            f"Rate limited (429) on {path}", retry_after=retry_after
                        )
                    if (
                        resp.status in _TRANSIENT_STATUSES
                        and attempt < self.max_retries
                    ):
                        await asyncio.sleep(self.backoff_base * (2**attempt))
                        continue
                    text = await resp.text()
                    if resp.status >= 400:
                        raise AddonClientError(
                            f"HTTP {resp.status} on {path}: {text[:300]}"
                        )
                    if not text.strip():
                        return {}
                    data = await resp.json(content_type=None)
                    return data if isinstance(data, dict) else {"data": data}
            except (AddonAuthError, AddonRateLimitError):
                raise
            except (aiohttp.ClientError, TimeoutError) as err:
                last_exc = err
                if attempt < self.max_retries:
                    await asyncio.sleep(self.backoff_base * (2**attempt))
                    continue
                raise AddonConnectionError(
                    f"Failed connecting to {url}: {err}"
                ) from err
        raise AddonConnectionError(f"Failed connecting to {url}: {last_exc}")

    async def get_json(
        self,
        path: str,
        *,
        params: dict[str, Any] | None = None,
        headers: dict[str, str] | None = None,
        timeout_seconds: float | None = None,
    ) -> dict[str, Any]:
        """Perform an async GET request and parse JSON."""
        return await self.request_json(
            "GET",
            path,
            params=params,
            headers=headers,
            timeout_seconds=timeout_seconds,
        )

    async def post_json(
        self,
        path: str,
        *,
        json_body: Any = None,
        params: dict[str, Any] | None = None,
        headers: dict[str, str] | None = None,
        timeout_seconds: float | None = None,
    ) -> dict[str, Any]:
        """Perform an async POST request with JSON payload."""
        return await self.request_json(
            "POST",
            path,
            json_body=json_body,
            params=params,
            headers=headers,
            timeout_seconds=timeout_seconds,
        )

    async def delete_json(
        self,
        path: str,
        *,
        params: dict[str, Any] | None = None,
        headers: dict[str, str] | None = None,
        timeout_seconds: float | None = None,
    ) -> dict[str, Any]:
        """Perform an async DELETE request and parse JSON."""
        return await self.request_json(
            "DELETE",
            path,
            params=params,
            headers=headers,
            timeout_seconds=timeout_seconds,
        )
