"""Entra ID group, member, and user operations for Microsoft Graph."""

from __future__ import annotations

from typing import Any

from faserf_packaging.clients.graph_base import GRAPH_V1


class EntraIdMixin:
    """Mixin providing Entra ID Groups, Members, and User search methods."""

    _session: Any
    _timeout: int
    _headers: Any
    _get_paginated: Any

    def list_groups(self, token: str, filter_query: str | None = None) -> list[dict[str, Any]]:
        params = {"$filter": filter_query} if filter_query else None
        return self._get_paginated(token, f"{GRAPH_V1}/groups", params=params)

    def create_group(
        self,
        token: str,
        name: str,
        description: str,
        group_types: list[str] | None = None,
    ) -> dict[str, Any]:
        gtypes = list(group_types or [])
        is_m365 = "Unified" in gtypes
        payload = {
            "displayName": name,
            "description": description,
            "mailEnabled": is_m365,
            "securityEnabled": not is_m365,
            "mailNickname": name.replace(" ", "").lower(),
            "groupTypes": gtypes,
        }
        resp = self._session.post(
            f"{GRAPH_V1}/groups",
            headers=self._headers(token),
            json=payload,
            timeout=self._timeout,
        )
        resp.raise_for_status()
        return resp.json()

    def delete_group(self, token: str, group_id: str) -> bool:
        resp = self._session.delete(
            f"{GRAPH_V1}/groups/{group_id}",
            headers=self._headers(token),
            timeout=self._timeout,
        )
        resp.raise_for_status()
        return True

    def list_group_members(self, token: str, group_id: str) -> list[dict[str, Any]]:
        return self._get_paginated(token, f"{GRAPH_V1}/groups/{group_id}/members")

    def add_group_member(self, token: str, group_id: str, user_id: str) -> bool:
        payload = {"@odata.id": f"{GRAPH_V1}/directoryObjects/{user_id}"}
        resp = self._session.post(
            f"{GRAPH_V1}/groups/{group_id}/members/$ref",
            headers=self._headers(token),
            json=payload,
            timeout=self._timeout,
        )
        resp.raise_for_status()
        return True

    def remove_group_member(self, token: str, group_id: str, user_id: str) -> bool:
        resp = self._session.delete(
            f"{GRAPH_V1}/groups/{group_id}/members/{user_id}/$ref",
            headers=self._headers(token),
            timeout=self._timeout,
        )
        resp.raise_for_status()
        return True

    def search_users(self, token: str, query: str) -> list[dict[str, Any]]:
        escaped = query.replace("'", "''")
        headers = self._headers(token, {"ConsistencyLevel": "eventual"})
        params = {
            "$search": (
                f'"displayName:{escaped}" OR "userPrincipalName:{escaped}" OR "mail:{escaped}"'
            ),
            "$select": "id,displayName,userPrincipalName,mail,jobTitle",
        }
        resp = self._session.get(
            f"{GRAPH_V1}/users",
            headers=headers,
            params=params,
            timeout=self._timeout,
        )
        resp.raise_for_status()
        return resp.json().get("value", [])
