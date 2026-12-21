"""Manifest, HTML shell, Service Worker, and session asset builders for Standalone PWAs."""

from __future__ import annotations

import hashlib
import html
from dataclasses import dataclass
from typing import TYPE_CHECKING, Any, Final

if TYPE_CHECKING:
    from collections.abc import Awaitable, Callable
    from pathlib import Path

    from aiohttp import web
    from homeassistant.core import HomeAssistant

    type AuthenticateFn = Callable[
        [HomeAssistant, web.Request, StandalonePwaConfig],
        Awaitable[tuple[bool, dict[str, Any] | None, str]],
    ]
    type AuthErrorFn = Callable[[str], web.Response]

NO_CACHE_HEADERS: Final[dict[str, str]] = {
    "Cache-Control": "no-store, no-cache, must-revalidate",
}


@dataclass(frozen=True, slots=True)
class StandalonePwaConfig:
    """Declarative config for a standalone HA integration PWA."""

    domain: str
    title: str
    short_name: str
    element: str
    static_pwa_dir: Path
    entry_js: str
    ws_prefix: str
    icon_192_url: str
    icon_512_url: str
    get_auth_mode: Callable[[HomeAssistant], str]
    get_allowed_groups: Callable[[HomeAssistant], tuple[str, ...]]
    get_oidc_issuer: Callable[[HomeAssistant], str | None] | None = None
    theme_color: str = "#03a9f4"
    background_color: str = "#070a0f"
    version: str = "1.0.0"


def _file_hash(path: Path) -> str | None:
    if not path.is_file():
        return None
    return hashlib.sha256(path.read_bytes()).hexdigest()[:16]


def _serialize_user(user: Any | None, claims: dict[str, Any]) -> dict[str, Any]:
    if user is not None:
        return {
            "id": getattr(user, "id", ""),
            "name": getattr(user, "name", "") or claims.get("name") or "User",
            "is_admin": bool(
                getattr(user, "is_admin", False) or getattr(user, "is_owner", False)
            ),
        }
    return {
        "id": str(claims.get("sub") or ""),
        "name": str(claims.get("name") or claims.get("email") or "Standalone User"),
        "is_admin": False,
    }


def _build_shell_html(config: StandalonePwaConfig, entry_hash: str) -> str:
    title = html.escape(config.title)
    short = html.escape(config.short_name)
    theme = html.escape(config.theme_color)
    bg = html.escape(config.background_color)
    icon_192 = html.escape(config.icon_192_url)
    elem = html.escape(config.element)
    entry_url = f"/api/{config.domain}/static/pwa/{config.entry_js}?v={entry_hash}"
    return f"""<!doctype html>
<html lang="en">
<head>
  <meta charset="utf-8" />
  <meta name="viewport" content="width=device-width, initial-scale=1, viewport-fit=cover" />
  <meta name="theme-color" content="{theme}" />
  <meta name="apple-mobile-web-app-capable" content="yes" />
  <meta name="apple-mobile-web-app-status-bar-style" content="black-translucent" />
  <meta name="apple-mobile-web-app-title" content="{short}" />
  <title>{title}</title>
  <link rel="manifest" href="manifest.webmanifest" />
  <link rel="apple-touch-icon" href="{icon_192}" />
  <style>
    html, body {{ margin: 0; padding: 0; min-height: 100%; background: {bg}; color: #f3f6fb; font-family: system-ui, -apple-system, sans-serif; }}
  </style>
  <script type="module" src="{entry_url}"></script>
</head>
<body>
  <{elem} standalone></{elem}>
</body>
</html>"""


def build_manifest_payload(config: StandalonePwaConfig) -> dict[str, Any]:
    """Build the Web App Manifest JSON payload for a standalone PWA."""
    return {
        "name": config.title,
        "short_name": config.short_name,
        "start_url": "/",
        "scope": "/",
        "display": "standalone",
        "background_color": config.background_color,
        "theme_color": config.theme_color,
        "icons": [
            {
                "src": config.icon_192_url,
                "sizes": "192x192",
                "type": "image/png",
                "purpose": "any maskable",
            },
            {
                "src": config.icon_512_url,
                "sizes": "512x512",
                "type": "image/png",
                "purpose": "any maskable",
            },
        ],
    }


def read_sw_asset(config: StandalonePwaConfig) -> str | None:
    """Read sw.js from the configured static PWA directory if present."""
    sw_path = config.static_pwa_dir / "sw.js"
    if not sw_path.is_file():
        return None
    return sw_path.read_text(encoding="utf-8")


def build_session_payload(
    config: StandalonePwaConfig,
    ctx: dict[str, Any],
    language: str,
) -> dict[str, Any]:
    """Build the JSON payload returned by the standalone PWA session endpoint."""
    return {
        "ok": True,
        "domain": config.domain,
        "version": config.version,
        "auth_mode": ctx["auth_mode"],
        "user": _serialize_user(ctx.get("user"), ctx.get("claims") or {}),
        "locale": {"language": language},
    }


def build_pwa_asset_views(
    hass: HomeAssistant,
    config: StandalonePwaConfig,
    *,
    base: str,
    authenticate_fn: AuthenticateFn,
    auth_error_fn: AuthErrorFn,
) -> list[Any]:
    """Build the manifest, HTML shell, and Service Worker HomeAssistantView instances."""
    from aiohttp import web
    from homeassistant.components.http import HomeAssistantView

    class StandaloneManifestView(HomeAssistantView):
        url = f"{base}/manifest.webmanifest"
        name = f"api:{config.domain}:pwa:manifest"
        requires_auth = False

        async def get(self, _request: web.Request) -> web.Response:
            return web.json_response(
                build_manifest_payload(config),
                content_type="application/manifest+json",
                headers=NO_CACHE_HEADERS,
            )

    class StandaloneShellView(HomeAssistantView):
        url = f"{base}/"
        name = f"api:{config.domain}:pwa:shell"
        requires_auth = False

        async def get(self, request: web.Request) -> web.Response:
            ok, _ctx, reason = await authenticate_fn(hass, request, config)
            if not ok:
                return auth_error_fn(reason)
            entry_path = config.static_pwa_dir / config.entry_js
            entry_hash = (
                await hass.async_add_executor_job(_file_hash, entry_path) or "dev"
            )
            return web.Response(
                text=_build_shell_html(config, entry_hash),
                content_type="text/html",
                headers=NO_CACHE_HEADERS,
            )

    class StandaloneSwView(HomeAssistantView):
        url = f"{base}/sw.js"
        name = f"api:{config.domain}:pwa:sw"
        requires_auth = False

        async def get(self, request: web.Request) -> web.Response:
            ok, _ctx, reason = await authenticate_fn(hass, request, config)
            if not ok:
                return auth_error_fn(reason)
            body = await hass.async_add_executor_job(read_sw_asset, config)
            if body is None:
                return web.Response(
                    status=404, text="sw.js not built", headers=NO_CACHE_HEADERS
                )
            headers = {**NO_CACHE_HEADERS, "Service-Worker-Allowed": "/"}
            return web.Response(
                text=body, content_type="application/javascript", headers=headers
            )

    return [StandaloneManifestView(), StandaloneShellView(), StandaloneSwView()]


__all__ = [
    "NO_CACHE_HEADERS",
    "StandalonePwaConfig",
    "build_manifest_payload",
    "build_pwa_asset_views",
    "build_session_payload",
    "read_sw_asset",
]
