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

    def list_mailboxes(
        self,
        token: str,
        *,
        top: int = 50,
        search: str = "",
    ) -> list[dict[str, Any]]:
        """List tenant user mailboxes via Microsoft Graph REST."""
        headers = self._headers(token)
        params: dict[str, Any] = {
            "$top": max(1, min(int(top), 200)),
            "$select": "id,displayName,mail,userPrincipalName,proxyAddresses,accountEnabled",
        }
        if search.strip():
            escaped = search.strip().replace('"', "")
            params["$search"] = f'"displayName:{escaped}" OR "mail:{escaped}"'
            headers["ConsistencyLevel"] = "eventual"
        resp = self._session.get(f"{GRAPH_V1}/users", headers=headers, params=params, timeout=self._timeout)
        resp.raise_for_status()
        return list(resp.json().get("value") or [])

    def get_mailbox_details(self, token: str, mailbox: str) -> dict[str, Any]:
        """Fetch user profile, mailboxSettings (purpose, OOF, tz), and mailFolder stats."""
        encoded = quote(mailbox, safe="@.")
        headers = self._headers(token)
        user_resp = self._session.get(
            f"{GRAPH_V1}/users/{encoded}",
            headers=headers,
            params={"$select": "id,displayName,mail,userPrincipalName,proxyAddresses,accountEnabled"},
            timeout=self._timeout,
        )
        user_resp.raise_for_status()
        user_data = user_resp.json()
        settings: dict[str, Any] = {}
        settings_resp = self._session.get(
            f"{GRAPH_V1}/users/{encoded}/mailboxSettings", headers=headers, timeout=self._timeout
        )
        if settings_resp.status_code == 200:
            settings = settings_resp.json()
        folders: list[dict[str, Any]] = []
        folders_resp = self._session.get(
            f"{GRAPH_V1}/users/{encoded}/mailFolders",
            headers=headers,
            params={"$select": "displayName,totalItemCount,unreadItemCount,sizeInBytes", "$top": 25},
            timeout=self._timeout,
        )
        if folders_resp.status_code == 200:
            folders = list(folders_resp.json().get("value") or [])
        return {"mailbox": user_data, "settings": settings, "folders": folders}

    def update_mailbox_settings(
        self,
        token: str,
        mailbox: str,
        settings_patch: dict[str, Any],
    ) -> dict[str, Any]:
        """Patch mailboxSettings (e.g., automaticRepliesSetting, timeZone, language)."""
        encoded = quote(mailbox, safe="@.")
        resp = self._session.patch(
            f"{GRAPH_V1}/users/{encoded}/mailboxSettings",
            headers=self._headers(token),
            json=settings_patch,
            timeout=self._timeout,
        )
        resp.raise_for_status()
        return resp.json() if resp.content else settings_patch

    def list_group_mailboxes(self, token: str, *, top: int = 50) -> list[dict[str, Any]]:
        """List mail-enabled M365 Unified Group (shared) mailboxes via Graph REST."""
        params = {
            "$filter": "mailEnabled eq true",
            "$top": max(1, min(int(top), 200)),
            "$select": "id,displayName,mail,mailNickname,description,groupTypes",
        }
        resp = self._session.get(
            f"{GRAPH_V1}/groups", headers=self._headers(token), params=params, timeout=self._timeout
        )
        resp.raise_for_status()
        return list(resp.json().get("value") or [])

    def create_group_mailbox(
        self,
        token: str,
        *,
        display_name: str,
        mail_nickname: str,
        description: str = "",
    ) -> dict[str, Any]:
        """Create a mail-enabled Microsoft 365 Unified Group mailbox."""
        payload = {
            "displayName": display_name,
            "mailNickname": mail_nickname,
            "description": description,
            "mailEnabled": True,
            "securityEnabled": False,
            "groupTypes": ["Unified"],
        }
        resp = self._session.post(
            f"{GRAPH_V1}/groups", headers=self._headers(token), json=payload, timeout=self._timeout
        )
        resp.raise_for_status()
        return resp.json()

    def list_group_mailbox_members(self, token: str, group_id: str) -> list[dict[str, Any]]:
        resp = self._session.get(
            f"{GRAPH_V1}/groups/{quote(group_id, safe='')}/members",
            headers=self._headers(token),
            params={"$select": "id,displayName,mail,userPrincipalName"},
            timeout=self._timeout,
        )
        resp.raise_for_status()
        return list(resp.json().get("value") or [])

    def add_group_mailbox_member(self, token: str, group_id: str, user_id: str) -> bool:
        resp = self._session.post(
            f"{GRAPH_V1}/groups/{quote(group_id, safe='')}/members/$ref",
            headers=self._headers(token),
            json={"@odata.id": f"{GRAPH_V1}/directoryObjects/{user_id}"},
            timeout=self._timeout,
        )
        resp.raise_for_status()
        return True

    def remove_group_mailbox_member(self, token: str, group_id: str, user_id: str) -> bool:
        resp = self._session.delete(
            f"{GRAPH_V1}/groups/{quote(group_id, safe='')}/members/{quote(user_id, safe='')}/$ref",
            headers=self._headers(token),
            timeout=self._timeout,
        )
        resp.raise_for_status()
        return True
