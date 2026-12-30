#!/usr/bin/env python3
"""Centralized Komodo Core stack deploy and post-deploy health verification."""

from __future__ import annotations

import hashlib
import hmac
import json
import os
import sys
import time
import urllib.error
import urllib.request
from typing import Any

__version__ = "12.6.10"


def _kcall(base: str, path: str, payload: dict[str, Any], headers: dict[str, str]) -> Any:
    req = urllib.request.Request(
        f"{base}/{path}",
        data=json.dumps(payload).encode("utf-8"),
        headers=headers,
        method="POST",
    )
    with urllib.request.urlopen(req, timeout=30) as resp:
        return json.loads(resp.read().decode("utf-8") or "{}")


def _send_alert(
    event_type: str,
    detail: str,
    *,
    stack_id: str,
    prev_info: str = "",
) -> None:
    wh = os.environ.get("HERMES_WEBHOOK_URL", "").strip()
    if not wh:
        return
    body = json.dumps(
        {
            "type": event_type,
            "repo": os.environ.get("REPO_NAME", ""),
            "version": os.environ.get("RELEASE_VER", ""),
            "stack_id": stack_id,
            "detail": detail,
            "previous_state": prev_info,
        }
    ).encode("utf-8")
    wh_headers = {"Content-Type": "application/json", "User-Agent": "Fleet-Docker-Release/12"}
    sec = os.environ.get("HERMES_WEBHOOK_SECRET", "").strip()
    if sec:
        sig = hmac.new(sec.encode("utf-8"), body, hashlib.sha256).hexdigest()
        wh_headers["X-Hub-Signature-256"] = f"sha256={sig}"
    try:
        urllib.request.urlopen(
            urllib.request.Request(wh, data=body, headers=wh_headers, method="POST"),
            timeout=10,
        )
    except (urllib.error.URLError, TimeoutError, OSError) as exc:
        print(f"::warning::Webhook alert failed: {exc}")


def main() -> int:
    base = os.environ.get("KOMODO_URL", "").strip().rstrip("/")
    key = os.environ.get("KOMODO_KEY", "").strip()
    secret = os.environ.get("KOMODO_SECRET", "").strip()
    stack_id = os.environ.get("STACK_ID", "").strip()
    if not base or not key or not secret or not stack_id:
        print("::error::komodo_stack_id is configured, but KOMODO_URL/KOMODO_API_KEY/KOMODO_API_SECRET are missing.")
        return 1

    headers = {
        "Content-Type": "application/json",
        "User-Agent": "Fleet-Docker-Release/12",
        "X-Api-Key": key,
        "X-Api-Secret": secret,
    }
    prev_name = ""
    try:
        prev = _kcall(base, "read", {"type": "GetStack", "params": {"stack": stack_id}}, headers)
        prev_name = str(prev.get("name") or "") if isinstance(prev, dict) else ""
        print(f"Snapshotted Komodo stack: {prev_name or stack_id}")
    except (urllib.error.URLError, OSError, json.JSONDecodeError) as exc:
        print(f"::warning::Could not snapshot GetStack: {exc}")

    _kcall(base, "execute", {"type": "PullStack", "params": {"stack": stack_id}}, headers)
    _kcall(base, "execute", {"type": "DeployStack", "params": {"stack": stack_id}}, headers)

    timeout_s = int(os.environ.get("TIMEOUT_S", "120"))
    health_url = os.environ.get("HEALTH_URL", "").strip()
    deadline = time.time() + timeout_s
    healthy = False
    last_err = "timeout"

    while time.time() < deadline:
        time.sleep(5)
        if health_url:
            try:
                with urllib.request.urlopen(health_url, timeout=8) as r:
                    if 200 <= r.status < 400:
                        healthy = True
                        break
                    last_err = f"HTTP {r.status}"
            except (urllib.error.URLError, TimeoutError, OSError) as exc:
                last_err = str(exc)
        else:
            try:
                containers = _kcall(base, "read", {"type": "ListAllContainers", "params": {}}, headers)
                items = containers if isinstance(containers, list) else containers.get("containers", [])
                matched = [
                    c for c in items
                    if isinstance(c, dict) and prev_name and prev_name.lower() in str(c.get("name", "")).lower()
                ]
                if matched and all(str(c.get("state", "")).lower() == "running" for c in matched):
                    healthy = True
                    break
                last_err = f"containers not running yet (matched={len(matched)})"
            except (urllib.error.URLError, TimeoutError, OSError, json.JSONDecodeError) as exc:
                last_err = str(exc)

    if healthy:
        print("Komodo deploy health verification PASSED.")
        _send_alert("deployment_verified", f"Stack {prev_name or stack_id} healthy after deploy.", stack_id=stack_id)
        return 0

    msg = f"Komodo deploy health check FAILED for {prev_name or stack_id}: {last_err}"
    print(f"::error::{msg}")
    _send_alert("deployment_failed", msg, stack_id=stack_id, prev_info=prev_name)
    if os.environ.get("ROLLBACK_ON_FAIL", "true").lower() == "true":
        print("::warning::Rollback required: redeploy previous pinned image tag via Komodo or revert release.")
    return 1


if __name__ == "__main__":
    sys.exit(main())
