"""File hashing, OSV.dev batch vulnerability lookup, and VirusTotal v3 scanner."""

from __future__ import annotations

import hashlib
import logging
from pathlib import Path
from typing import Any

from faserf_packaging.models import SecurityFinding, SecurityReport

logger = logging.getLogger(__name__)

try:
    import requests
except ImportError:
    requests = None  # type: ignore[assignment]

OSV_BATCH_URL = "https://api.osv.dev/v1/querybatch"
VIRUSTOTAL_FILE_URL = "https://www.virustotal.com/api/v3/files"


def _default_session() -> Any:
    if requests is None:
        raise ImportError(
            "requests is required when no http_session is supplied; install faserf-packaging-core[graph]"
        )
    return requests.Session()


def compute_file_hashes(file_path: str | Path) -> dict[str, str]:
    """Compute streaming SHA-256, SHA-1, and MD5 digests for a file."""
    path = Path(file_path)
    sha256 = hashlib.sha256()
    sha1 = hashlib.sha1(usedforsecurity=False)
    md5 = hashlib.md5(usedforsecurity=False)
    with path.open("rb") as fh:
        for chunk in iter(lambda: fh.read(65536), b""):
            sha256.update(chunk)
            sha1.update(chunk)
            md5.update(chunk)
    return {
        "sha256": sha256.hexdigest(),
        "sha1": sha1.hexdigest(),
        "md5": md5.hexdigest(),
    }


def parse_osv_package_spec(spec: str | dict[str, str]) -> dict[str, str] | None:
    """Parse ``ecosystem:name@version``, ``name@version``, or dict into OSV query fields."""
    if isinstance(spec, dict):
        name = str(spec.get("name") or "").strip()
        version = str(spec.get("version") or "").strip()
        ecosystem = str(spec.get("ecosystem") or "").strip()
        if not name or not version:
            return None
        out = {"name": name, "version": version}
        if ecosystem and ecosystem.lower() != "auto":
            out["ecosystem"] = ecosystem
        return out
    raw = str(spec).strip()
    if "@" not in raw:
        return None
    left, version = raw.rsplit("@", 1)
    version = version.strip()
    left = left.strip()
    if not left or not version:
        return None
    if ":" in left:
        eco, name = left.split(":", 1)
        out = {"name": name.strip(), "version": version}
        if eco.strip() and eco.strip().lower() != "auto":
            out["ecosystem"] = eco.strip()
        return out
    return {"name": left, "version": version}


def query_osv_batch(
    packages: list[dict[str, str]],
    *,
    http_session: Any | None = None,
    timeout: int = 15,
) -> list[SecurityFinding]:
    """Query OSV.dev batch API for vulnerabilities without forcing PyPI when ecosystem is absent."""
    if not packages:
        return []
    session = http_session if http_session is not None else _default_session()
    queries: list[dict[str, Any]] = []
    normalized: list[dict[str, str]] = []
    for pkg in packages:
        parsed = parse_osv_package_spec(pkg)
        if not parsed:
            continue
        pkg_obj: dict[str, str] = {"name": parsed["name"]}
        if parsed.get("ecosystem"):
            pkg_obj["ecosystem"] = parsed["ecosystem"]
        queries.append({"package": pkg_obj, "version": parsed["version"]})
        normalized.append(parsed)
    if not queries:
        return []
    resp = session.post(OSV_BATCH_URL, json={"queries": queries}, timeout=timeout)
    resp.raise_for_status()
    results = resp.json().get("results", [])

    findings: list[SecurityFinding] = []
    for idx, result in enumerate(results):
        if idx >= len(normalized):
            break
        pkg = normalized[idx]
        for vuln in result.get("vulns", []):
            raw_id = str(vuln.get("id", "UNKNOWN"))
            aliases = vuln.get("aliases") or []
            cves = [str(a) for a in aliases if str(a).startswith("CVE-")]
            finding_id = cves[0] if cves else raw_id
            summary = str(vuln.get("summary") or vuln.get("details", "")[:120])
            db_specific = vuln.get("database_specific") or {}
            severity = str(db_specific.get("severity") or "UNKNOWN").upper()
            findings.append(
                SecurityFinding(
                    source="osv",
                    finding_id=finding_id,
                    summary=summary,
                    severity=severity,
                    package=pkg["name"],
                    version=pkg["version"],
                    details_url=f"https://osv.dev/vulnerability/{raw_id}",
                )
            )
    return findings


def query_virustotal_hash(
    sha256_hash: str,
    *,
    api_key: str | None = None,
    http_session: Any | None = None,
    timeout: int = 15,
) -> tuple[bool, dict[str, int], list[SecurityFinding], str | None]:
    """Query VirusTotal API v3 for a SHA-256 hash.

    Returns ``(checked, stats, findings, skipped_reason)``.
    Gracefully skips when ``api_key`` is missing or blank.
    """
    if not api_key or not api_key.strip():
        return False, {}, [], "VirusTotal API key not configured"

    session = http_session if http_session is not None else _default_session()
    resp = session.get(
        f"{VIRUSTOTAL_FILE_URL}/{sha256_hash}",
        headers={"x-apikey": api_key.strip()},
        timeout=timeout,
    )
    if resp.status_code == 404:
        return True, {}, [], None
    resp.raise_for_status()

    attributes = (resp.json().get("data") or {}).get("attributes") or {}
    raw_stats = attributes.get("last_analysis_stats") or {}
    stats = {str(k): int(v) for k, v in raw_stats.items()}
    findings: list[SecurityFinding] = []
    malicious = stats.get("malicious", 0)
    suspicious = stats.get("suspicious", 0)
    if malicious > 0 or suspicious > 0:
        severity = "HIGH" if malicious > 0 else "MEDIUM"
        findings.append(
            SecurityFinding(
                source="virustotal",
                finding_id=sha256_hash[:16],
                summary=f"VirusTotal detections: malicious={malicious}, suspicious={suspicious}",
                severity=severity,
                details_url=f"https://www.virustotal.com/gui/file/{sha256_hash}",
            )
        )
    return True, stats, findings, None


def scan_file(
    file_path: str | Path,
    *,
    packages: list[dict[str, str]] | None = None,
    virustotal_api_key: str | None = None,
    http_session: Any | None = None,
    timeout: int = 15,
) -> SecurityReport:
    """Run hashing, optional OSV.dev batch check, and optional VirusTotal hash lookup."""
    path = Path(file_path)
    hashes = compute_file_hashes(path)
    report = SecurityReport(
        file_path=str(path),
        sha256=hashes["sha256"],
        sha1=hashes["sha1"],
        md5=hashes["md5"],
    )

    if packages:
        try:
            report.findings.extend(
                query_osv_batch(packages, http_session=http_session, timeout=timeout)
            )
            report.osv_checked = True
        except Exception as exc:
            logger.warning("OSV.dev query failed: %s", exc)
            report.errors.append(f"osv: {exc}")

    try:
        checked, stats, vt_findings, skipped = query_virustotal_hash(
            hashes["sha256"],
            api_key=virustotal_api_key,
            http_session=http_session,
            timeout=timeout,
        )
        report.virustotal_checked = checked
        report.virustotal_stats = stats
        report.virustotal_skipped_reason = skipped
        report.findings.extend(vt_findings)
    except Exception as exc:
        logger.warning("VirusTotal query failed: %s", exc)
        report.errors.append(f"virustotal: {exc}")

    return report
