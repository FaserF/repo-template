"""Winget REST (api.winget.run/v2) and GitHub winget-pkgs lookup client."""

from __future__ import annotations

import logging
from typing import Any
from urllib.parse import quote

from faserf_packaging.models import WingetPackage

logger = logging.getLogger(__name__)

try:
    import requests
except ImportError:
    requests = None  # type: ignore[assignment]

WINGET_RUN_API = "https://api.winget.run/v2"
WINGET_PKGS_GITHUB_API = "https://api.github.com/repos/microsoft/winget-pkgs/contents/manifests"


def _default_session() -> Any:
    if requests is None:
        raise ImportError(
            "requests is required when no http_session is supplied; install faserf-packaging-core[graph]"
        )
    return requests.Session()


class WingetClient:
    """Lookup Winget packages via api.winget.run/v2 and microsoft/winget-pkgs."""

    def __init__(self, http_session: Any | None = None, timeout: int = 20) -> None:
        self._session = http_session if http_session is not None else _default_session()
        self._timeout = timeout

    def search_packages(self, query: str, *, take: int = 10) -> list[WingetPackage]:
        if not query or not query.strip():
            return []
        url = f"{WINGET_RUN_API}/packages"
        resp = self._session.get(
            url,
            params={"query": query.strip(), "take": take},
            timeout=self._timeout,
        )
        resp.raise_for_status()
        packages = resp.json().get("Packages", [])
        results: list[WingetPackage] = []
        for item in packages:
            latest = item.get("Latest") or {}
            pkg_id = item.get("Id") or ""
            if not pkg_id:
                continue
            versions = item.get("Versions") or []
            results.append(
                WingetPackage(
                    package_identifier=pkg_id,
                    name=latest.get("Name"),
                    publisher=latest.get("Publisher"),
                    latest_version=versions[0] if versions else None,
                    description=latest.get("Description"),
                    homepage=latest.get("Homepage"),
                    license=latest.get("License"),
                    tags=list(latest.get("Tags") or []),
                    source="winget.run",
                    raw=item,
                )
            )
        return results

    def get_package(self, package_identifier: str) -> WingetPackage | None:
        if "/" in package_identifier or "." not in package_identifier:
            raise ValueError(f"Invalid Winget PackageIdentifier: {package_identifier}")
        publisher, package_name = package_identifier.split(".", 1)
        url = f"{WINGET_RUN_API}/packages/{quote(publisher, safe='')}/{quote(package_name, safe='')}"
        resp = self._session.get(url, timeout=self._timeout)
        if resp.status_code == 404:
            return None
        resp.raise_for_status()
        data = resp.json().get("Package") or resp.json()
        latest = data.get("Latest") or {}
        versions = data.get("Versions") or []
        return WingetPackage(
            package_identifier=data.get("Id") or package_identifier,
            name=latest.get("Name"),
            publisher=latest.get("Publisher") or publisher,
            latest_version=versions[0] if versions else None,
            description=latest.get("Description"),
            homepage=latest.get("Homepage"),
            license=latest.get("License"),
            tags=list(latest.get("Tags") or []),
            source="winget.run",
            raw=data,
        )

    def lookup_winget_pkgs_versions(self, package_identifier: str) -> list[str]:
        """List available manifest version directories in microsoft/winget-pkgs."""
        if "." not in package_identifier:
            raise ValueError(f"Invalid Winget PackageIdentifier: {package_identifier}")
        parts = package_identifier.split(".")
        first = parts[0][0].lower()
        rel_path = "/".join([first, *parts])
        url = f"{WINGET_PKGS_GITHUB_API}/{quote(rel_path, safe='/')}"
        resp = self._session.get(
            url,
            headers={"Accept": "application/vnd.github+json"},
            timeout=self._timeout,
        )
        if resp.status_code == 404:
            return []
        resp.raise_for_status()
        entries = resp.json()
        if not isinstance(entries, list):
            return []
        return [
            str(entry["name"])
            for entry in entries
            if entry.get("type") == "dir" and entry.get("name")
        ]
