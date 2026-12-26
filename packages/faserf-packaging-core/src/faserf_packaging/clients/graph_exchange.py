"""Exchange Online / Microsoft Graph mail-flow client."""

from __future__ import annotations

import csv
import datetime
import io
import logging
from typing import Any
from urllib.parse import quote

logger = logging.getLogger(__name__)

try:
    import requests
except ImportError:
    requests = None  # type: ignore[assignment]

GRAPH_V1 = "https://graph.microsoft.com/v1.0"
GRAPH_BETA = "https://graph.microsoft.com/beta"


def _default_session() -> Any:
    if requests is None:
        raise ImportError(
            "requests is required when no http_session is supplied; install faserf-packaging-core[graph]"
        )
    return requests.Session()


class GraphExchangeClient:
    """Client for Exchange Online mail-flow checks, OOF settings, and delegates."""

    def __init__(self, http_session: Any | None = None, timeout: int = 30) -> None:
        self._session = http_session if http_session is not None else _default_session()
        self._timeout = timeout

    @staticmethod
    def _headers(token: str) -> dict[str, str]:
        return {
            "Authorization": f"Bearer {token}",
            "Content-Type": "application/json",
        }

    def authenticate(self, tenant_id: str, client_id: str, client_secret: str) -> str:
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

    def send_test_email(
        self,
        token: str,
        sender: str,
        recipient: str,
        subject: str = "Packaging Mail Flow Test",
        body: str | None = None,
    ) -> bool:
        url = f"{GRAPH_V1}/users/{quote(sender, safe='@.')}/sendMail"
        timestamp = datetime.datetime.now(tz=datetime.UTC).isoformat()
        payload = {
            "message": {
                "subject": subject,
                "body": {
                    "contentType": "Text",
                    "content": body or f"Automated mail flow test sent at {timestamp}.",
                },
                "toRecipients": [{"emailAddress": {"address": recipient}}],
            },
            "saveToSentItems": False,
        }
        resp = self._session.post(url, headers=self._headers(token), json=payload, timeout=self._timeout)
        resp.raise_for_status()
        return True

    def search_messages(
        self,
        token: str,
        mailbox: str,
        query: str | None = None,
        *,
        top: int = 20,
    ) -> list[dict[str, Any]]:
        url = f"{GRAPH_V1}/users/{quote(mailbox, safe='@.')}/messages"
        params: dict[str, Any] = {
            "$top": top,
            "$select": "subject,from,receivedDateTime,hasAttachments",
        }
        if query:
            params["$search"] = f'"{query}"'
        resp = self._session.get(url, headers=self._headers(token), params=params, timeout=self._timeout)
        resp.raise_for_status()
        return resp.json().get("value", [])

    def get_oof_settings(self, token: str, mailbox: str) -> dict[str, Any]:
        url = f"{GRAPH_V1}/users/{quote(mailbox, safe='@.')}/mailboxSettings/automaticRepliesSetting"
        resp = self._session.get(url, headers=self._headers(token), timeout=self._timeout)
        resp.raise_for_status()
        return resp.json()

    def set_oof_settings(self, token: str, mailbox: str, oof_data: dict[str, Any]) -> bool:
        url = f"{GRAPH_V1}/users/{quote(mailbox, safe='@.')}/mailboxSettings"
        resp = self._session.patch(
            url,
            headers=self._headers(token),
            json={"automaticRepliesSetting": oof_data},
            timeout=self._timeout,
        )
        resp.raise_for_status()
        return True

    def get_delegates(self, token: str, mailbox: str) -> list[dict[str, Any]]:
        url = f"{GRAPH_BETA}/users/{quote(mailbox, safe='@.')}/delegates"
        resp = self._session.get(url, headers=self._headers(token), timeout=self._timeout)
        if resp.status_code == 404:
            return []
        resp.raise_for_status()
        return resp.json().get("value", [])

    def get_mail_traffic_stats(
        self,
        token: str,
        *,
        period: str = "D7",
    ) -> list[dict[str, Any]]:
        """Query Graph email activity counts CSV report and return parsed rows."""
        if period not in {"D7", "D30", "D90", "D180"}:
            raise ValueError(f"Unsupported Graph report period: {period}")
        url = f"{GRAPH_V1}/reports/getEmailActivityCounts(period='{period}')"
        resp = self._session.get(url, headers=self._headers(token), timeout=self._timeout)
        resp.raise_for_status()
        text = resp.text.lstrip("\ufeff")
        if not text.strip():
            return []
        reader = csv.DictReader(io.StringIO(text))
        rows: list[dict[str, Any]] = []
        for row in reader:
            rows.append(
                {
                    "date": row.get("Report Date", ""),
                    "sent": int(row.get("Send") or 0),
                    "received": int(row.get("Receive") or 0),
                    "read": int(row.get("Read") or 0),
                }
            )
        return rows
