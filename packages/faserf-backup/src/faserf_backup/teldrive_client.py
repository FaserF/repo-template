"""Pure stdlib REST client for TelDrive v2 OpenAPI endpoints."""

from __future__ import annotations

import json
import urllib.error
import urllib.request
import uuid
from typing import Any


class TelDriveApiError(RuntimeError):
    """Raised when a TelDrive API call returns an HTTP error."""

    def __init__(self, status: int, message: str) -> None:
        super().__init__(f"TelDrive API HTTP {status}: {message}")
        self.status = status
        self.message = message


class TelDriveClient:
    """Minimal HTTP client matching TelDrive v2 OpenAPI specifications."""

    def __init__(self, base_url: str, *, bearer_token: str = "", api_key: str = "", timeout_s: int = 30) -> None:
        self.base_url = base_url.rstrip("/")
        self.bearer_token = bearer_token
        self.api_key = api_key
        self.timeout_s = timeout_s

    def _request(
        self,
        method: str,
        path: str,
        payload: dict[str, Any] | None = None,
        *,
        idempotent: bool = False,
        auth_mode: str = "auto",
    ) -> tuple[int, dict[str, Any]]:
        url = f"{self.base_url}{path}"
        headers: dict[str, str] = {"Accept": "application/json"}
        data: bytes | None = None
        if payload is not None:
            data = json.dumps(payload).encode("utf-8")
            headers["Content-Type"] = "application/json"
        if idempotent:
            headers["Idempotency-Key"] = str(uuid.uuid4())
        if auth_mode == "bearer" or (auth_mode == "auto" and self.bearer_token):
            if self.bearer_token:
                headers["Authorization"] = f"Bearer {self.bearer_token}"
        elif auth_mode == "apikey" or (auth_mode == "auto" and self.api_key):
            if self.api_key:
                headers["X-Api-Key"] = self.api_key

        req = urllib.request.Request(url, data=data, method=method, headers=headers)
        try:
            with urllib.request.urlopen(req, timeout=self.timeout_s) as resp:
                raw = resp.read().decode("utf-8", errors="replace").strip()
                parsed = json.loads(raw) if raw else {}
                return int(resp.status), parsed if isinstance(parsed, dict) else {"data": parsed}
        except urllib.error.HTTPError as exc:
            body = exc.read().decode("utf-8", errors="replace").strip()
            msg = body[:400]
            try:
                err_obj = json.loads(body)
                if isinstance(err_obj, dict) and isinstance(err_obj.get("error"), dict):
                    msg = str(err_obj["error"].get("message", msg))
            except ValueError:
                msg = body[:400]
            raise TelDriveApiError(exc.code, msg) from exc

    def health_ready(self) -> dict[str, Any]:
        _, body = self._request("GET", "/health/ready", auth_mode="none")
        return body

    def qr_start(self) -> dict[str, Any]:
        _, body = self._request("POST", "/v1/auth/telegram/qr/start", idempotent=True, auth_mode="none")
        return body

    def qr_poll(self, flow_id: str) -> tuple[int, dict[str, Any]]:
        return self._request(
            "POST",
            "/v1/auth/telegram/qr/poll",
            {"flowId": flow_id},
            idempotent=True,
            auth_mode="none",
        )

    def phone_start(self, phone_number: str) -> dict[str, Any]:
        _, body = self._request(
            "POST",
            "/v1/auth/telegram/start",
            {"phoneNumber": phone_number},
            idempotent=True,
            auth_mode="none",
        )
        return body

    def verify_code(self, flow_id: str, code: str) -> tuple[int, dict[str, Any]]:
        return self._request(
            "POST",
            "/v1/auth/telegram/verify-code",
            {"flowId": flow_id, "code": code},
            idempotent=True,
            auth_mode="none",
        )

    def verify_password(self, flow_id: str, password: str) -> dict[str, Any]:
        _, body = self._request(
            "POST",
            "/v1/auth/telegram/verify-password",
            {"flowId": flow_id, "password": password},
            idempotent=True,
            auth_mode="none",
        )
        return body

    def refresh_session(self, refresh_token: str) -> dict[str, Any]:
        _, body = self._request(
            "POST",
            "/v1/auth/refresh",
            {"refreshToken": refresh_token},
            auth_mode="none",
        )
        return body

    def create_api_key(self, name: str) -> dict[str, Any]:
        _, body = self._request("POST", "/v1/api-keys", {"name": name}, idempotent=True, auth_mode="bearer")
        return body

    def list_channels(self) -> list[dict[str, Any]]:
        _, body = self._request("GET", "/v1/channels", auth_mode="bearer")
        items = body.get("items", [])
        return [x for x in items if isinstance(x, dict)] if isinstance(items, list) else []

    def create_channel(self, name: str, *, selected: bool = True) -> dict[str, Any]:
        _, body = self._request(
            "POST",
            "/v1/channels",
            {"name": name, "selected": selected},
            idempotent=True,
            auth_mode="bearer",
        )
        return body

    def select_channel(self, channel_id: int) -> dict[str, Any]:
        _, body = self._request("POST", f"/v1/channels/{channel_id}/select", auth_mode="bearer")
        return body

    def list_bots(self) -> list[dict[str, Any]]:
        _, body = self._request("GET", "/v1/bots", auth_mode="bearer")
        items = body.get("items", [])
        return [x for x in items if isinstance(x, dict)] if isinstance(items, list) else []

    def add_bots(self, tokens: list[str]) -> dict[str, Any]:
        _, body = self._request("POST", "/v1/bots", {"tokens": tokens}, idempotent=True, auth_mode="bearer")
        return body

    def provision_bots(self) -> dict[str, Any]:
        _, body = self._request("POST", "/v1/bots/provision", idempotent=True, auth_mode="bearer")
        return body
