"""Shared HTTP, OAuth2, pagination, and chunked Azure Blob helpers for Graph clients."""

from __future__ import annotations

import base64
import time
from pathlib import Path
from typing import Any
from urllib.parse import quote

try:
    import requests
except ImportError:
    requests = None  # type: ignore[assignment]

GRAPH_V1 = "https://graph.microsoft.com/v1.0"
GRAPH_BETA = "https://graph.microsoft.com/beta"
DEFAULT_CHUNK_SIZE = 4 * 1024 * 1024  # 4 MiB Azure BlockBlob chunk size


def default_http_session() -> Any:
    if requests is None:
        raise ImportError(
            "requests is required when no http_session is supplied; install faserf-packaging-core[graph]"
        )
    return requests.Session()


class GraphBaseClient:
    """Base Microsoft Graph client supporting injectable HTTP sessions."""

    def __init__(self, http_session: Any | None = None, timeout: int = 30) -> None:
        self._session = http_session if http_session is not None else default_http_session()
        self._timeout = timeout

    @staticmethod
    def _headers(token: str, extra: dict[str, str] | None = None) -> dict[str, str]:
        headers = {
            "Authorization": f"Bearer {token}",
            "Content-Type": "application/json",
        }
        if extra:
            headers.update(extra)
        return headers

    @staticmethod
    def _b64(content: str | bytes) -> str:
        raw = content if isinstance(content, bytes) else content.encode("utf-8")
        return base64.b64encode(raw).decode("ascii")

    def authenticate(self, tenant_id: str, client_id: str, client_secret: str) -> str:
        """Obtain an OAuth2 client-credentials bearer token for Microsoft Graph."""
        url = f"https://login.microsoftonline.com/{quote(tenant_id, safe='')}/oauth2/v2.0/token"
        data = {
            "client_id": client_id,
            "scope": "https://graph.microsoft.com/.default",
            "client_secret": client_secret,
            "grant_type": "client_credentials",
        }
        resp = self._session.post(url, data=data, timeout=self._timeout)
        resp.raise_for_status()
        token = resp.json().get("access_token")
        if not token:
            raise RuntimeError("Token endpoint response did not include access_token")
        return str(token)

    def _get_paginated(
        self,
        token: str,
        url: str,
        params: dict[str, Any] | None = None,
    ) -> list[dict[str, Any]]:
        items: list[dict[str, Any]] = []
        next_url: str | None = url
        next_params = params
        while next_url:
            resp = self._session.get(
                next_url,
                headers=self._headers(token),
                params=next_params,
                timeout=self._timeout,
            )
            resp.raise_for_status()
            payload = resp.json()
            items.extend(payload.get("value", []))
            next_url = payload.get("@odata.nextLink")
            next_params = None
        return items

    def _upload_blob_chunked(
        self,
        upload_url: str,
        file_path: Path,
        chunk_size: int = DEFAULT_CHUNK_SIZE,
    ) -> None:
        total_size = file_path.stat().st_size
        if total_size <= chunk_size:
            with file_path.open("rb") as fh:
                resp = self._session.put(
                    upload_url,
                    headers={"x-ms-blob-type": "BlockBlob"},
                    data=fh.read(),
                    timeout=max(self._timeout, 300),
                )
                resp.raise_for_status()
            return

        sep = "&" if "?" in upload_url else "?"
        block_ids: list[str] = []
        with file_path.open("rb") as fh:
            index = 0
            while True:
                chunk = fh.read(chunk_size)
                if not chunk:
                    break
                block_id = base64.b64encode(f"{index:08d}".encode("ascii")).decode("ascii")
                block_url = f"{upload_url}{sep}comp=block&blockid={quote(block_id, safe='')}"
                resp = self._session.put(
                    block_url,
                    headers={"x-ms-blob-type": "BlockBlob"},
                    data=chunk,
                    timeout=max(self._timeout, 300),
                )
                resp.raise_for_status()
                block_ids.append(block_id)
                index += 1

        xml_blocks = "".join(f"<Latest>{bid}</Latest>" for bid in block_ids)
        block_list_xml = f'<?xml version="1.0" encoding="utf-8"?><BlockList>{xml_blocks}</BlockList>'
        commit_url = f"{upload_url}{sep}comp=blocklist"
        resp = self._session.put(
            commit_url,
            headers={"Content-Type": "application/xml"},
            data=block_list_xml.encode("utf-8"),
            timeout=self._timeout,
        )
        resp.raise_for_status()

    def _poll_content_file_state(
        self,
        token: str,
        file_url: str,
        target_state: str,
        *,
        initial_data: dict[str, Any] | None = None,
        timeout_s: float = 300.0,
        poll_interval_s: float = 2.0,
    ) -> dict[str, Any]:
        """Poll a Graph mobileAppContentFile until it reaches ``target_state``."""
        data = initial_data
        deadline = time.monotonic() + max(timeout_s, 1.0)
        while True:
            if data is not None:
                state = str(data.get("uploadState") or "")
                if state == target_state:
                    return data
                if target_state == "azureStorageUriRequestSuccess" and not state and (
                    data.get("azureStorageUri") or data.get("uploadUrl")
                ):
                    return data
                if state.endswith(("Failed", "TimedOut")):
                    raise RuntimeError(f"Intune content file entered terminal state: {state}")
            if time.monotonic() >= deadline:
                raise TimeoutError(
                    f"Timed out waiting for Intune content file state '{target_state}' at {file_url}"
                )
            if poll_interval_s > 0:
                time.sleep(poll_interval_s)
            resp = self._session.get(file_url, headers=self._headers(token), timeout=self._timeout)
            resp.raise_for_status()
            data = resp.json()
