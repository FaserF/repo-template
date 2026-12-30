#!/usr/bin/env python3
"""Universal HA Dev Live Testbed Verifier (with mutex lock, rollback & fallback signal).

Exit codes:
  0  - Verification succeeded on live HA Dev instance
  1  - Deployment or verification failed (after automatic rollback when applicable)
  42 - HA Dev URL unset or unreachable (triggers ephemeral HA Core Docker fallback)
"""

from __future__ import annotations

import argparse
import json
import os
import time
import urllib.error
import urllib.request
from pathlib import Path
from typing import Any

__version__ = "12.6.10"

EXIT_FALLBACK = 42
USER_AGENT = "faserf-ha-dev-verify/7.0.0 (+https://github.com/FaserF/repo-template)"


def _http_json(
    url: str,
    *,
    method: str = "GET",
    headers: dict[str, str] | None = None,
    payload: dict[str, Any] | None = None,
    timeout: int = 30,
) -> tuple[int, dict[str, Any], dict[str, str]]:
    data = json.dumps(payload).encode("utf-8") if payload is not None else None
    req_headers = {"User-Agent": USER_AGENT, "Accept": "application/json"}
    if data is not None:
        req_headers["Content-Type"] = "application/json"
    if headers:
        req_headers.update(headers)
    req = urllib.request.Request(url, data=data, headers=req_headers, method=method)
    try:
        with urllib.request.urlopen(req, timeout=timeout) as resp:
            raw = resp.read().decode("utf-8", errors="replace")
            parsed = json.loads(raw) if raw.strip() else {}
            return (
                resp.status,
                parsed if isinstance(parsed, dict) else {"data": parsed},
                dict(resp.headers),
            )
    except urllib.error.HTTPError as exc:
        raw = exc.read().decode("utf-8", errors="replace") if exc.fp else ""
        try:
            parsed = json.loads(raw) if raw.strip() else {"error": exc.reason}
        except json.JSONDecodeError:
            parsed = {"error": raw[:300] or exc.reason}
        return (
            exc.code,
            parsed if isinstance(parsed, dict) else {"error": str(parsed)},
            dict(exc.headers or {}),
        )


def _http_json_retry(
    url: str,
    *,
    method: str = "GET",
    headers: dict[str, str] | None = None,
    payload: dict[str, Any] | None = None,
    timeout: int = 30,
    max_attempts: int = 2,
    backoff_s: int = 15,
) -> tuple[int, dict[str, Any], dict[str, str]]:
    """Retry transient network/timeout errors once before propagating."""
    for attempt in range(1, max_attempts + 1):
        try:
            return _http_json(
                url,
                method=method,
                headers=headers,
                payload=payload,
                timeout=timeout,
            )
        except (urllib.error.URLError, TimeoutError, OSError) as exc:
            if attempt >= max_attempts:
                raise
            print(
                f"::warning::Transient error on {method} {url} ({type(exc).__name__}: {exc}); "
                f"retrying in {backoff_s}s ({attempt}/{max_attempts})..."
            )
            time.sleep(backoff_s)
    raise RuntimeError("unreachable retry state")


def _write_summary(lines: list[str]) -> None:
    summary_path = os.environ.get("GITHUB_STEP_SUMMARY")
    if summary_path:
        with open(summary_path, "a", encoding="utf-8") as fh:
            fh.write("\n".join(lines) + "\n\n")


def _read_local_manifest_version(domain: str) -> str:
    manifest = Path("custom_components") / domain / "manifest.json"
    if not manifest.is_file():
        return ""
    try:
        return str(
            json.loads(manifest.read_text(encoding="utf-8-sig")).get("version") or ""
        ).lstrip("vV")
    except (OSError, json.JSONDecodeError):
        return ""


def probe_health(base_url: str, timeout: int = 95) -> tuple[bool, str]:
    """Probe HA Dev control API health endpoint (waits up to 95s for cold wake)."""
    try:
        status, body, _ = _http_json(f"{base_url}/_dev_control/health", timeout=timeout)
        if status == 200 and body.get("status") == "ok":
            return True, f"healthy (ha_version={body.get('ha_version', 'unknown')})"
        return False, f"unexpected HTTP {status}: {body.get('error', '')}"
    except (urllib.error.URLError, TimeoutError, OSError) as exc:
        return False, f"unreachable: {type(exc).__name__}: {exc}"


def acquire_lock(
    base_url: str,
    ctrl_headers: dict[str, str],
    owner: str,
    wait_seconds: int = 300,
) -> tuple[bool, str]:
    """Acquire HA Dev deploy mutex with exponential backoff on HTTP 409 contention."""
    deadline = time.time() + wait_seconds
    delay = 5
    while True:
        status, body, resp_headers = _http_json(
            f"{base_url}/_dev_control/lock",
            method="POST",
            headers=ctrl_headers,
            payload={"owner": owner, "ttl_seconds": 600},
            timeout=20,
        )
        if status == 200 and body.get("ok"):
            return True, f"acquired by {owner}"
        if status == 404:
            # Older add-on version (<1.3.0) without /lock endpoint: proceed gracefully
            return True, "lock endpoint unavailable (legacy add-on)"
        if status != 409:
            return False, f"lock failed HTTP {status}: {body}"
        if time.time() >= deadline:
            return False, f"lock timeout waiting for {body.get('owner', 'other')}"
        retry_after = int(
            resp_headers.get("Retry-After") or body.get("retry_after") or delay
        )
        sleep_s = max(2, min(retry_after, delay, 30))
        print(f"HA Dev locked by {body.get('owner')}; retrying in {sleep_s}s...")
        time.sleep(sleep_s)
        delay = min(delay * 2, 30)


def release_lock(base_url: str, ctrl_headers: dict[str, str], owner: str) -> None:
    try:
        _http_json(
            f"{base_url}/_dev_control/unlock",
            method="POST",
            headers=ctrl_headers,
            payload={"owner": owner},
            timeout=15,
        )
    except (urllib.error.URLError, TimeoutError, OSError) as exc:
        print(f"::warning::Failed to release HA Dev lock: {exc}")


def wait_ha_running(
    base_url: str, ha_token: str, timeout_s: int = 180
) -> tuple[bool, str]:
    deadline = time.time() + timeout_s
    ha_headers = {"Authorization": f"Bearer {ha_token}"} if ha_token else {}
    time.sleep(6)
    while time.time() < deadline:
        try:
            status, body, _ = _http_json(
                f"{base_url}/api/config", headers=ha_headers, timeout=15
            )
            if status == 200 and body.get("state") == "RUNNING":
                return True, str(body.get("version", "unknown"))
        except (urllib.error.URLError, TimeoutError, OSError) as exc:
            _ = exc
        time.sleep(5)
    return False, "timeout"


def verify_live(args: argparse.Namespace) -> int:
    base_url = (args.ha_dev_url or "").strip().rstrip("/")
    ha_token = (args.ha_dev_token or "").strip()
    ctrl_token = (args.ha_dev_control_token or "").strip()

    if not base_url or not ctrl_token:
        print("HA_DEV_URL or HA_DEV_CONTROL_TOKEN not set; signaling fallback.")
        _write_summary(
            [
                "### HA Dev Live Test",
                "Skipped primary (missing credentials) -> fallback.",
            ]
        )
        return EXIT_FALLBACK

    healthy, reason = probe_health(base_url)
    if not healthy:
        print(f"::warning::HA Dev unreachable ({reason}); signaling Docker fallback.")
        _write_summary(
            ["### HA Dev Live Test", f"Primary unreachable (`{reason}`) -> fallback."]
        )
        return EXIT_FALLBACK

    print(f"HA Dev reachable: {reason}")
    ctrl_headers = {"Authorization": f"Bearer {ctrl_token}"}
    owner = args.lock_owner or f"{args.repo}#{os.environ.get('GITHUB_RUN_ID', 'local')}"
    locked, lock_msg = acquire_lock(
        base_url, ctrl_headers, owner, args.lock_wait_seconds
    )
    if not locked:
        print(
            f"::warning::Could not acquire HA Dev lock ({lock_msg}); signaling Docker fallback."
        )
        _write_summary(
            ["### HA Dev Live Test", f"Lock busy (`{lock_msg}`) -> fallback."]
        )
        return EXIT_FALLBACK
    print(f"Lock status: {lock_msg}")

    report: dict[str, Any] = {"mode": args.mode, "target": "ha-dev-live", "ok": False}
    try:
        if args.mode == "ha-config":
            status, body, _ = _http_json_retry(
                f"{base_url}/_dev_control/check-config",
                method="POST",
                headers=ctrl_headers,
                timeout=120,
            )
            if status == 404:
                print(
                    "::warning::/check-config unavailable on HA Dev; signaling fallback."
                )
                return EXIT_FALLBACK
            ok = status == 200 and bool(body.get("ok"))
            report.update({"ok": ok, "check_config": body})
            _write_summary(
                [
                    f"### HA Dev Live Config Check: `{'PASS' if ok else 'FAIL'}`",
                    f"```\n{str(body.get('output', ''))[:1200]}\n```",
                ]
            )
            return 0 if ok else 1

        deploy_headers = {**ctrl_headers, "X-Lock-Owner": owner}
        if args.github_token:
            deploy_headers["X-GitHub-Token"] = args.github_token
        status, dep_body, _ = _http_json_retry(
            f"{base_url}/_dev_control/deploy-integration",
            method="POST",
            headers=deploy_headers,
            payload={"repo": args.repo, "ref": args.ref, "domain": args.domain},
            timeout=90,
        )
        if status != 200 or not dep_body.get("ok"):
            print(f"::error::Deploy failed HTTP {status}: {dep_body}")
            report.update({"deploy_error": dep_body, "status": status})
            return 1

        running, ha_ver = wait_ha_running(base_url, ha_token, timeout_s=180)
        if not running:
            print(
                "::warning::HA Dev did not return to RUNNING in time; rolling back and signaling Docker fallback."
            )
            try:
                _http_json(
                    f"{base_url}/_dev_control/rollback-integration",
                    method="POST",
                    headers=ctrl_headers,
                    payload={"domain": args.domain},
                    timeout=30,
                )
            except (urllib.error.URLError, TimeoutError, OSError) as exc:
                print(f"::warning::Rollback call failed: {exc}")
            _write_summary(
                [
                    "### HA Dev Live Test",
                    "HA Dev restart exceeded 180s -> rolled back & fallback.",
                ]
            )
            return EXIT_FALLBACK

        v_headers = {**ctrl_headers}
        if ha_token:
            v_headers["X-HA-Token"] = ha_token
        v_status, v_body = 0, {}
        ok = False
        for attempt in range(4):
            try:
                v_status, v_body, _ = _http_json_retry(
                    f"{base_url}/_dev_control/verify-integration?domain={args.domain}",
                    headers=v_headers,
                    timeout=60,
                )
            except (urllib.error.URLError, TimeoutError, OSError) as exc:
                v_status, v_body = (
                    0,
                    {"ok": False, "ha_state": f"unreachable:{type(exc).__name__}"},
                )
                ok = False
                if attempt < 3:
                    print(
                        f"HA Dev verify request raised {type(exc).__name__} (attempt {attempt + 1}/4); retrying in 15s..."
                    )
                    time.sleep(15)
                    continue
                break
            if v_status == 404:
                # Compatibility with HA Dev add-on <1.3.0: fall back to /logs check
                _, logs_body, _ = _http_json(
                    f"{base_url}/_dev_control/logs?lines=200&level=ERROR",
                    headers=ctrl_headers,
                    timeout=20,
                )
                marker = f"custom_components.{args.domain}"
                bad = [ln for ln in (logs_body.get("lines") or []) if marker in str(ln)]
                ok = not bad
                v_body = {
                    "ok": ok,
                    "domain_errors": bad,
                    "ha_state": "RUNNING",
                    "legacy_probe": True,
                }
                break
            ok = v_status == 200 and bool(v_body.get("ok"))
            ha_state = str(v_body.get("ha_state") or "")
            if not ok and ha_state.startswith("unreachable:") and attempt < 3:
                print(
                    f"HA Dev verify probe got ha_state={ha_state} (attempt {attempt + 1}/4); retrying in 10s..."
                )
                time.sleep(10)
                continue
            break

        if not ok and str(v_body.get("ha_state") or "").startswith("unreachable:"):
            print(
                f"::warning::HA Dev core stayed unreachable during verify ({v_body.get('ha_state')}); signaling Docker fallback."
            )
            _write_summary(
                [
                    "### HA Dev Live Test",
                    f"Verify probe unreachable (`{v_body.get('ha_state')}`) -> fallback.",
                ]
            )
            return EXIT_FALLBACK

        expected_ver = _read_local_manifest_version(args.domain)
        actual_ver = str(v_body.get("manifest_version") or "").lstrip("vV")
        if expected_ver and actual_ver and expected_ver != actual_ver:
            ok = False
            v_body.setdefault("domain_errors", []).append(
                f"Manifest version mismatch: expected {expected_ver}, deployed {actual_ver}"
            )

        report.update({"ok": ok, "ha_version": ha_ver, "verify": v_body})
        errs = v_body.get("domain_errors") or []
        summary = [
            f"### Primary: HA Dev Live — `{'PASS' if ok else 'FAIL'}`",
            f"- **Domain**: `{args.domain}` | **HA**: `{ha_ver}` | **Manifest**: `{actual_ver or expected_ver or 'n/a'}`",
            f"- **Entities**: `{v_body.get('entities_count', 0)}` (unavailable: `{v_body.get('unavailable_count', 0)}`)",
            f"- **Config Entries**: `{len(v_body.get('config_entries') or [])}`",
        ]
        if errs:
            summary.append("```\n" + "\n".join(str(e) for e in errs[:20]) + "\n```")
        _write_summary(summary)
        if not ok:
            detail = errs[:5] if errs else v_body
            print(
                f"::error::HA Dev verification failed for {args.domain} (HTTP {v_status}): {detail}"
            )
            return 1
        print(f"HA Dev live verification PASSED for {args.domain} (HA {ha_ver}).")
        return 0
    finally:
        release_lock(base_url, ctrl_headers, owner)
        if args.output_json:
            Path(args.output_json).write_text(
                json.dumps(report, indent=2), encoding="utf-8"
            )


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(
        description="Verify HA integration/config on live HA Dev."
    )
    parser.add_argument(
        "--mode", choices=["integration", "ha-config"], default="integration"
    )
    parser.add_argument("--repo", default=os.environ.get("GITHUB_REPOSITORY", ""))
    parser.add_argument("--ref", default=os.environ.get("GITHUB_SHA", "main"))
    parser.add_argument("--domain", default="")
    parser.add_argument("--ha-dev-url", default=os.environ.get("HA_DEV_URL", ""))
    parser.add_argument("--ha-dev-token", default=os.environ.get("HA_DEV_TOKEN", ""))
    parser.add_argument(
        "--ha-dev-control-token", default=os.environ.get("HA_DEV_CONTROL_TOKEN", "")
    )
    parser.add_argument("--github-token", default=os.environ.get("GITHUB_TOKEN", ""))
    parser.add_argument("--lock-owner", default="")
    parser.add_argument("--lock-wait-seconds", type=int, default=300)
    parser.add_argument("--output-json", default="")
    args = parser.parse_args(argv)
    if args.mode == "integration" and not args.domain:
        print("::error::--domain is required when --mode=integration")
        return 1
    return verify_live(args)


if __name__ == "__main__":
    raise SystemExit(main())
