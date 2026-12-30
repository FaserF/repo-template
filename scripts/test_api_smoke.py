#!/usr/bin/env python3
"""Universal Backend & API Contract Smoke Tester for FaserF services.

Polls a health endpoint until ready, checks optional OpenAPI schema validity,
verifies configured smoke endpoints return non-5xx responses, and optionally
asserts protected endpoints reject unauthenticated requests (401/403).
"""

from __future__ import annotations

import argparse
import json
import sys
import time
import urllib.error
import urllib.request

__version__ = "12.6.10"


def _fetch(url: str, timeout: float = 5.0) -> tuple[int, str]:
    req = urllib.request.Request(url, headers={"User-Agent": "faserf-api-smoke/3.0"})
    try:
        with urllib.request.urlopen(req, timeout=timeout) as resp:
            return int(resp.status), resp.read().decode("utf-8", errors="replace")
    except urllib.error.HTTPError as err:
        body = err.read().decode("utf-8", errors="replace") if err.fp else ""
        return int(err.code), body
    except (urllib.error.URLError, TimeoutError, OSError) as err:
        return 0, str(err)


def wait_for_health(health_url: str, retries: int = 20, delay_sec: float = 1.0) -> bool:
    for _ in range(max(1, retries)):
        status, _ = _fetch(health_url)
        if 200 <= status < 300:
            return True
        time.sleep(delay_sec)
    return False


def run_smoke_checks(
    *,
    health_url: str,
    openapi_url: str = "",
    smoke_urls: list[str] | None = None,
    protected_urls: list[str] | None = None,
    retries: int = 20,
    delay_sec: float = 1.0,
) -> list[str]:
    errors: list[str] = []
    if not wait_for_health(health_url, retries=retries, delay_sec=delay_sec):
        errors.append(f"Health endpoint failed: {health_url}")
        return errors

    if openapi_url:
        status, body = _fetch(openapi_url)
        if status != 200:
            errors.append(f"OpenAPI endpoint {openapi_url} returned HTTP {status}")
        else:
            try:
                parsed = json.loads(body)
                if not isinstance(parsed, dict) or "paths" not in parsed:
                    errors.append(f"OpenAPI schema missing 'paths': {openapi_url}")
            except json.JSONDecodeError as exc:
                errors.append(f"OpenAPI invalid JSON ({openapi_url}): {exc}")

    for url in smoke_urls or []:
        status, _ = _fetch(url)
        if status == 0 or status >= 500 or status == 404:
            errors.append(f"Smoke endpoint {url} returned HTTP {status}")

    for url in protected_urls or []:
        status, _ = _fetch(url)
        if status not in {401, 403}:
            errors.append(
                f"Protected endpoint {url} expected 401/403, got HTTP {status}"
            )

    return errors


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(
        description="Universal API health & smoke verifier."
    )
    parser.add_argument("--health-url", required=True, help="Health URL to poll")
    parser.add_argument("--openapi-url", default="", help="Optional OpenAPI JSON URL")
    parser.add_argument("--smoke-urls", default="", help="Comma-separated smoke URLs")
    parser.add_argument(
        "--protected-urls", default="", help="Comma-separated URLs requiring 401/403"
    )
    parser.add_argument("--retries", type=int, default=20)
    parser.add_argument("--delay", type=float, default=1.0)
    args = parser.parse_args(argv)

    smoke = [u.strip() for u in args.smoke_urls.split(",") if u.strip()]
    protected = [u.strip() for u in args.protected_urls.split(",") if u.strip()]
    errs = run_smoke_checks(
        health_url=args.health_url,
        openapi_url=args.openapi_url,
        smoke_urls=smoke,
        protected_urls=protected,
        retries=args.retries,
        delay_sec=args.delay,
    )
    if errs:
        for e in errs:
            print(f"❌ {e}", file=sys.stderr)
        return 1
    print(f"✅ API Smoke PASS ({args.health_url})")
    return 0


if __name__ == "__main__":
    sys.exit(main())
