# SPDX-License-Identifier: MIT
"""3-tier Winget lookup (winget.run, winget-pkgs YAML, offline catalog), SHA-256 & export."""

from __future__ import annotations

import hashlib
import ipaddress
import logging
import socket
from collections.abc import Sequence
from typing import Any
from urllib.parse import quote, urlparse

import yaml

from faserf_packaging.models import WingetPackage

logger = logging.getLogger(__name__)

try:
    import requests
except ImportError:
    requests = None  # type: ignore[assignment]

WINGET_RUN_API = "https://api.winget.run/v2"
WINGET_PKGS_GITHUB_API = "https://api.github.com/repos/microsoft/winget-pkgs/contents/manifests"
WINGET_PKGS_RAW_BASE = "https://raw.githubusercontent.com/microsoft/winget-pkgs/master/manifests"

_OFFLINE_CATALOG: tuple[dict[str, Any], ...] = (
    {"id": "7zip.7zip", "name": "7-Zip", "publisher": "Igor Pavlov", "version": "24.09", "switches": ["/S"], "type": "exe"},
    {"id": "Git.Git", "name": "Git", "publisher": "The Git Development Community", "version": "2.48.1", "switches": ["/VERYSILENT", "/NORESTART"], "type": "inno"},
    {"id": "Microsoft.VisualStudioCode", "name": "Visual Studio Code", "publisher": "Microsoft", "version": "1.97.2", "switches": ["/VERYSILENT", "/MERGETASKS=!runcode"], "type": "inno"},
    {"id": "VideoLAN.VLC", "name": "VLC media player", "publisher": "VideoLAN", "version": "3.0.21", "switches": ["/S"], "type": "nullsoft"},
    {"id": "Notepad++.Notepad++", "name": "Notepad++", "publisher": "Notepad++ Team", "version": "8.7.7", "switches": ["/S"], "type": "nullsoft"},
    {"id": "Mozilla.Firefox", "name": "Mozilla Firefox", "publisher": "Mozilla", "version": "135.0", "switches": ["-ms"], "type": "exe"},
    {"id": "Google.Chrome", "name": "Google Chrome", "publisher": "Google", "version": "133.0", "switches": ["/qn", "/norestart"], "type": "msi"},
    {"id": "Microsoft.Edge", "name": "Microsoft Edge", "publisher": "Microsoft", "version": "133.0", "switches": ["/qn", "/norestart"], "type": "msi"},
    {"id": "Adobe.Acrobat.Reader.64-bit", "name": "Adobe Acrobat Reader", "publisher": "Adobe", "version": "24.005", "switches": ["/sAll", "/rs", "/rps"], "type": "exe"},
    {"id": "Python.Python.3.14", "name": "Python 3.14", "publisher": "Python Software Foundation", "version": "3.14.0", "switches": ["/quiet", "InstallAllUsers=1"], "type": "burn"},
    {"id": "OpenJS.NodeJS.LTS", "name": "Node.js LTS", "publisher": "OpenJS Foundation", "version": "22.14.0", "switches": ["/qn", "/norestart"], "type": "msi"},
    {"id": "Microsoft.PowerToys", "name": "PowerToys", "publisher": "Microsoft", "version": "0.88.0", "switches": ["/quiet", "/norestart"], "type": "burn"},
    {"id": "KeePassXCTeam.KeePassXC", "name": "KeePassXC", "publisher": "KeePassXC Team", "version": "2.7.9", "switches": ["/qn", "/norestart"], "type": "msi"},
    {"id": "WiresharkFoundation.Wireshark", "name": "Wireshark", "publisher": "Wireshark Foundation", "version": "4.4.3", "switches": ["/S"], "type": "nullsoft"},
    {"id": "TimKosse.FileZilla.Client", "name": "FileZilla Client", "publisher": "Tim Kosse", "version": "3.68.1", "switches": ["/S"], "type": "nullsoft"},
    {"id": "PuTTY.PuTTY", "name": "PuTTY", "publisher": "Simon Tatham", "version": "0.83", "switches": ["/qn", "/norestart"], "type": "msi"},
    {"id": "WinSCP.WinSCP", "name": "WinSCP", "publisher": "Martin Prikryl", "version": "6.3.7", "switches": ["/VERYSILENT", "/NORESTART"], "type": "inno"},
    {"id": "TeamViewer.TeamViewer", "name": "TeamViewer", "publisher": "TeamViewer", "version": "15.62.4", "switches": ["/S"], "type": "nullsoft"},
    {"id": "Zoom.Zoom", "name": "Zoom Workplace", "publisher": "Zoom", "version": "6.3.5", "switches": ["/qn", "/norestart"], "type": "msi"},
    {"id": "SlackTechnologies.Slack", "name": "Slack", "publisher": "Slack Technologies", "version": "4.41.105", "switches": ["--silent"], "type": "exe"},
    {"id": "TheDocumentFoundation.LibreOffice", "name": "LibreOffice", "publisher": "The Document Foundation", "version": "25.2.0", "switches": ["/qn", "/norestart"], "type": "msi"},
    {"id": "Docker.DockerDesktop", "name": "Docker Desktop", "publisher": "Docker", "version": "4.38.0", "switches": ["install", "--quiet"], "type": "exe"},
    {"id": "Postman.Postman", "name": "Postman", "publisher": "Postman", "version": "11.31.0", "switches": ["--silent"], "type": "exe"},
    {"id": "Microsoft.Sysinternals.ProcessExplorer", "name": "Process Explorer", "publisher": "Microsoft", "version": "17.06", "switches": [], "type": "zip"},
    {"id": "Greenshot.Greenshot", "name": "Greenshot", "publisher": "Greenshot", "version": "1.2.10", "switches": ["/VERYSILENT", "/NORESTART"], "type": "inno"},
)


def _default_session() -> Any:
    if requests is None:
        raise ImportError(
            "requests is required when no http_session is supplied; install faserf-packaging-core[graph]"
        )
    return requests.Session()


def _validate_public_https_url(url: str) -> str:
    parsed = urlparse(url.strip())
    if parsed.scheme.lower() != "https" or not parsed.hostname:
        raise ValueError("Only public HTTPS URLs are permitted")
    host = parsed.hostname
    if host.lower() in {"localhost", "localhost.localdomain"}:
        raise ValueError("Loopback host is not allowed")
    try:
        infos = socket.getaddrinfo(host, parsed.port or 443, type=socket.SOCK_STREAM)
    except OSError as exc:
        raise ValueError(f"Unable to resolve host '{host}': {exc}") from exc
    for info in infos:
        addr = ipaddress.ip_address(info[4][0])
        if addr.is_private or addr.is_loopback or addr.is_link_local or addr.is_multicast or addr.is_reserved:
            raise ValueError(f"Blocked non-public address for host '{host}'")
    return url.strip()


def _extract_installers_from_yaml(text: str) -> list[dict[str, Any]]:
    data = yaml.safe_load(text)
    if not isinstance(data, dict):
        return []
    default_type = str(data.get("InstallerType") or "")
    default_switches = data.get("InstallerSwitches") or {}
    entries: list[dict[str, Any]] = []
    for item in data.get("Installers") or []:
        if not isinstance(item, dict):
            continue
        switches = item.get("InstallerSwitches") or default_switches
        silent_list: list[str] = []
        if isinstance(switches, dict) and switches.get("Silent"):
            silent_list = [str(switches["Silent"])]
        entries.append(
            {
                "architecture": str(item.get("Architecture") or ""),
                "installer_type": str(item.get("InstallerType") or default_type),
                "scope": str(item.get("Scope") or ""),
                "url": str(item.get("InstallerUrl") or ""),
                "sha256": str(item.get("InstallerSha256") or ""),
                "silent_switches": silent_list,
            }
        )
    return entries


def build_winget_export_json(
    package_ids: Sequence[str],
    *,
    source: str = "winget",
) -> dict[str, Any]:
    """Build a standard ``winget import`` v2.0 JSON document."""
    unique_ids = list(dict.fromkeys(str(pid).strip() for pid in package_ids if str(pid).strip()))
    return {
        "$schema": "https://aka.ms/winget-packages.schema.2.0.json",
        "CreationDate": "",
        "Sources": [
            {
                "Packages": [{"PackageIdentifier": pid} for pid in unique_ids],
                "SourceDetails": {
                    "Argument": "https://cdn.winget.microsoft.com/cache",
                    "Identifier": "Microsoft.Winget.Source_8wekyb3d8bbwe",
                    "Name": source,
                    "Type": "Microsoft.PreIndexed.Package",
                },
            }
        ],
    }


def compute_remote_installer_sha256(
    url: str,
    *,
    http_session: Any | None = None,
    max_bytes: int = 262_144_000,
    timeout: int = 30,
    max_redirects: int = 5,
) -> dict[str, Any]:
    """Download an HTTPS installer with SSRF checks and return its streaming SHA-256."""
    if max_redirects < 0:
        raise ValueError("Too many HTTP redirects while downloading remote installer")
    safe_url = _validate_public_https_url(url)
    session = http_session if http_session is not None else _default_session()
    sha = hashlib.sha256()
    total = 0
    with session.get(safe_url, stream=True, timeout=timeout, allow_redirects=False) as resp:
        if 300 <= resp.status_code < 400 and resp.headers.get("Location"):
            next_url = _validate_public_https_url(resp.headers["Location"])
            return compute_remote_installer_sha256(
                next_url,
                http_session=session,
                max_bytes=max_bytes,
                timeout=timeout,
                max_redirects=max_redirects - 1,
            )
        resp.raise_for_status()
        for chunk in resp.iter_content(chunk_size=65536):
            if not chunk:
                continue
            total += len(chunk)
            if total > max_bytes:
                raise ValueError(f"Remote installer exceeds max allowed size ({max_bytes} bytes)")
            sha.update(chunk)
    return {
        "url": safe_url,
        "sha256": sha.hexdigest().upper(),
        "size_bytes": total,
    }


class WingetClient:
    """3-tier Winget lookup via api.winget.run/v2, microsoft/winget-pkgs, and offline catalog."""

    def __init__(self, http_session: Any | None = None, timeout: int = 20) -> None:
        self._session = http_session if http_session is not None else _default_session()
        self._timeout = timeout

    def search_packages(
        self,
        query: str,
        *,
        take: int = 10,
        include_offline_fallback: bool = True,
    ) -> list[WingetPackage]:
        clean = (query or "").strip()
        if not clean:
            return []
        try:
            resp = self._session.get(
                f"{WINGET_RUN_API}/packages",
                params={"query": clean, "take": take},
                timeout=self._timeout,
            )
            resp.raise_for_status()
            packages = resp.json().get("Packages", [])
            results = [self._parse_winget_run_item(item) for item in packages if item.get("Id")]
            if results:
                return results
        except Exception as exc:
            logger.debug("winget.run search failed for %s: %s", clean, exc)
            if not include_offline_fallback:
                raise
        return self._search_offline_catalog(clean, take=take) if include_offline_fallback else []

    @staticmethod
    def _parse_winget_run_item(item: dict[str, Any]) -> WingetPackage:
        latest = item.get("Latest") or {}
        versions = item.get("Versions") or []
        raw_installers = latest.get("Installers") or []
        installers = [
            {
                "architecture": str(i.get("Architecture") or ""),
                "installer_type": str(i.get("InstallerType") or ""),
                "scope": str(i.get("Scope") or ""),
                "url": str(i.get("InstallerUrl") or ""),
                "sha256": str(i.get("InstallerSha256") or ""),
                "silent_switches": (
                    [str(i["InstallerSwitches"]["Silent"])]
                    if isinstance(i.get("InstallerSwitches"), dict) and i["InstallerSwitches"].get("Silent")
                    else []
                ),
            }
            for i in raw_installers
            if isinstance(i, dict)
        ]
        return WingetPackage(
            package_identifier=str(item.get("Id") or ""),
            name=latest.get("Name"),
            publisher=latest.get("Publisher"),
            latest_version=versions[0] if versions else None,
            description=latest.get("Description"),
            homepage=latest.get("Homepage"),
            license=latest.get("License"),
            tags=list(latest.get("Tags") or []),
            source="winget.run",
            installers=installers,
            raw=item,
        )

    @staticmethod
    def _search_offline_catalog(query: str, *, take: int = 10) -> list[WingetPackage]:
        needle = query.lower()
        hits: list[WingetPackage] = []
        for entry in _OFFLINE_CATALOG:
            if (
                needle in entry["id"].lower()
                or needle in entry["name"].lower()
                or needle in entry["publisher"].lower()
            ):
                hits.append(
                    WingetPackage(
                        package_identifier=entry["id"],
                        name=entry["name"],
                        publisher=entry["publisher"],
                        latest_version=entry["version"],
                        description=f"{entry['name']} by {entry['publisher']} (offline catalog)",
                        source="offline_catalog",
                        installers=[
                            {
                                "architecture": "x64",
                                "installer_type": entry["type"],
                                "scope": "machine",
                                "url": "",
                                "sha256": "",
                                "silent_switches": list(entry["switches"]),
                            }
                        ],
                    )
                )
        return hits[:take]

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
        pkg = self._parse_winget_run_item(
            {
                "Id": data.get("Id") or package_identifier,
                "Versions": data.get("Versions") or [],
                "Latest": data.get("Latest") or {},
            }
        )
        if not pkg.installers and pkg.latest_version:
            pkg.installers = self.fetch_winget_pkgs_installers(pkg.package_identifier, pkg.latest_version)
        return pkg

    def lookup_winget_pkgs_versions(self, package_identifier: str) -> list[str]:
        """List available manifest version directories in microsoft/winget-pkgs."""
        if "." not in package_identifier:
            raise ValueError(f"Invalid Winget PackageIdentifier: {package_identifier}")
        parts = package_identifier.split(".")
        rel_path = "/".join([parts[0][0].lower(), *parts])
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
        return [str(entry["name"]) for entry in entries if entry.get("type") == "dir" and entry.get("name")]

    def fetch_winget_pkgs_installers(
        self,
        package_identifier: str,
        version: str,
    ) -> list[dict[str, Any]]:
        """Fetch installer URLs, SHA-256 digests, and silent switches from winget-pkgs YAML."""
        if "." not in package_identifier or not version:
            return []
        parts = package_identifier.split(".")
        rel = "/".join([parts[0][0].lower(), *parts, version, f"{package_identifier}.installer.yaml"])
        url = f"{WINGET_PKGS_RAW_BASE}/{quote(rel, safe='/')}"
        try:
            resp = self._session.get(url, timeout=self._timeout)
            if resp.status_code != 200:
                return []
            return _extract_installers_from_yaml(resp.text)
        except Exception as exc:
            logger.debug("winget-pkgs installer fetch failed for %s@%s: %s", package_identifier, version, exc)
            return []


__all__ = [
    "WingetClient",
    "build_winget_export_json",
    "compute_remote_installer_sha256",
]
