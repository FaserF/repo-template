"""Compaction and resume execution operations for autopilot_compact."""

from __future__ import annotations

import json
import logging
import os
import shutil
import subprocess
import time
import urllib.error
import urllib.request
from collections.abc import Callable
from pathlib import Path
from typing import Any

logger = logging.getLogger("faserf_agy_suite.autopilot_compact")


def run_headless_slash_compact(
    conv_id: str,
    cwd: str,
    preserve_text: str,
    *,
    api_port: int,
    parse_skip_fn: Callable[[str], tuple[bool, str]],
) -> dict[str, Any]:
    """Compact via `/api/sessions/{id}/compact` (409 backoff), falling back to `/answer` `/compact`."""
    del cwd
    base = f"http://127.0.0.1:{api_port}"
    headers = {"Content-Type": "application/json", "Accept": "application/json"}
    tok = os.environ.get("AGY_API_TOKEN", "").strip()
    if tok:
        headers["Authorization"] = f"Bearer {tok}"

    last_err = ""
    compact_url = f"{base}/api/sessions/{conv_id}/compact"
    for attempt in range(3):
        req = urllib.request.Request(
            compact_url, data=b"{}", headers=headers, method="POST"
        )
        try:
            with urllib.request.urlopen(req, timeout=25) as resp:
                raw = resp.read().decode("utf-8", errors="replace")
                body = json.loads(raw) if raw.strip().startswith("{") else {}
                stdout_txt = (
                    str(body.get("stdout") or "") if isinstance(body, dict) else ""
                )
                skipped, skip_reason = parse_skip_fn(stdout_txt)
                if 200 <= resp.status < 300 and (
                    not isinstance(body, dict) or body.get("ok", True)
                ):
                    if skipped:
                        return {
                            "ok": True,
                            "skipped": True,
                            "skip_reason": skip_reason,
                            "method": "headless_session_compact",
                            "status_code": resp.status,
                            "stdout": stdout_txt[-400:],
                        }
                    return {
                        "ok": True,
                        "skipped": False,
                        "method": "headless_session_compact",
                        "status_code": resp.status,
                    }
                last_err = str(
                    (body.get("error") if isinstance(body, dict) else "")
                    or f"HTTP {resp.status}"
                )[:160]
                break
        except urllib.error.HTTPError as exc:
            last_err = f"HTTP Error {exc.code}: {exc.reason}"[:160]
            if exc.code == 409 and attempt < 2:
                time.sleep(4.0)
                continue
            break
        except (urllib.error.URLError, TimeoutError, OSError, ValueError) as exc:
            last_err = str(exc)[:160]
            break

    compact_prompt = (
        f"/compact {preserve_text.strip()[:2400]}"
        if preserve_text.strip()
        else "/compact"
    )
    ans_req = urllib.request.Request(
        f"{base}/api/sessions/{conv_id}/answer",
        data=json.dumps({"text": compact_prompt}).encode("utf-8"),
        headers=headers,
        method="POST",
    )
    try:
        with urllib.request.urlopen(ans_req, timeout=25) as resp:
            if 200 <= resp.status < 300:
                return {
                    "ok": True,
                    "skipped": False,
                    "method": "headless_answer_compact",
                    "status_code": resp.status,
                }
    except (urllib.error.URLError, TimeoutError, OSError) as exc:
        last_err = (
            f"{last_err}; answer={str(exc)[:120]}" if last_err else str(exc)[:160]
        )
    return {
        "ok": False,
        "skipped": False,
        "method": "headless_session_compact",
        "error": last_err,
    }


def resolve_agy_bin(*, shutil_mod: Any = shutil) -> str | None:
    for name in ("agy", "agy-bin"):
        found = shutil_mod.which(name)
        if found:
            return found
    for candidate in (
        Path.home() / ".gemini/bin/agy",
        Path("/usr/local/bin/agy"),
        Path.home() / ".local/bin/agy",
    ):
        if candidate.is_file():
            return str(candidate)
    return None


def run_cli_compact(
    conv_id: str,
    *,
    dry_run: bool = False,
    resolve_bin_fn: Callable[[], str | None] = resolve_agy_bin,
    subprocess_mod: Any = subprocess,
) -> dict[str, Any]:
    agy_bin = resolve_bin_fn()
    if not agy_bin:
        return {"ok": False, "error": "agy_cli_unavailable"}
    cmd = [
        agy_bin,
        "conversations",
        "compact",
        "--dry-run" if dry_run else "--yes",
        conv_id,
    ]
    try:
        res = subprocess_mod.run(
            cmd,
            capture_output=True,
            text=True,
            encoding="utf-8",
            errors="replace",
            timeout=90,
            check=False,
        )
        out_txt = (res.stdout or "")[-800:]
        low_out = out_txt.lower()
        skipped = res.returncode == 0 and (
            "no conversations to compact" in low_out or "skipping " in low_out
        )
        skip_reason = ""
        if skipped:
            if "modified in the last" in low_out:
                skip_reason = "recently_modified"
            elif "open in another process" in low_out:
                skip_reason = "open_in_another_process"
            else:
                skip_reason = "no_conversations_eligible"
        return {
            "ok": res.returncode == 0,
            "skipped": skipped,
            "skip_reason": skip_reason,
            "method": "agy_cli",
            "exit_code": res.returncode,
            "stdout": out_txt,
            "stderr": (res.stderr or "")[-400:],
        }
    except (OSError, subprocess.SubprocessError) as exc:
        return {"ok": False, "method": "agy_cli", "error": str(exc)[:200]}


def resume_autopilot_session(
    conv_id: str,
    cwd: str,
    preserve_text: str,
    *,
    api_port: int,
    ls_base_url_fn: Callable[[str], str],
) -> dict[str, Any]:
    prompt = "/autopilot resume\n" + (
        preserve_text.strip()[:2400]
        if preserve_text.strip()
        else "Continue from .quotanap/handoff.json."
    )
    base = f"http://127.0.0.1:{api_port}"
    headers = {"Content-Type": "application/json", "Accept": "application/json"}
    tok = os.environ.get("AGY_API_TOKEN", "").strip()
    if tok:
        headers["Authorization"] = f"Bearer {tok}"
    ans_req = urllib.request.Request(
        f"{base}/api/sessions/{conv_id}/answer",
        data=json.dumps({"text": prompt}).encode("utf-8"),
        headers=headers,
        method="POST",
    )
    try:
        with urllib.request.urlopen(ans_req, timeout=20) as resp:
            if 200 <= resp.status < 300:
                return {
                    "ok": True,
                    "method": "headless_answer_resume",
                    "status_code": resp.status,
                }
    except (urllib.error.URLError, TimeoutError, OSError) as exc:
        logger.debug("Local headless answer resume skipped: %s", exc)
    req = urllib.request.Request(
        f"{base}/api/sdk/run",
        data=json.dumps({"prompt": prompt, "session_id": conv_id, "cwd": cwd}).encode(
            "utf-8"
        ),
        headers=headers,
        method="POST",
    )
    try:
        with urllib.request.urlopen(req, timeout=20) as resp:
            return {
                "ok": 200 <= resp.status < 300,
                "method": "headless_sdk_run",
                "status_code": resp.status,
            }
    except (urllib.error.URLError, TimeoutError, OSError) as exc:
        logger.debug("Local headless SDK resume skipped: %s", exc)
    ls_base = ls_base_url_fn(os.environ.get("ANTIGRAVITY_LS_ADDRESS", ""))
    csrf = os.environ.get("ANTIGRAVITY_CSRF_TOKEN", "").strip()
    if ls_base and csrf:
        req2 = urllib.request.Request(
            f"{ls_base}/product.v1.ConversationService/CreateConversation",
            data=json.dumps(
                {
                    "title": "Autopilot (Compacted Resume)",
                    "tags": ["autopilot"],
                    "prompt": [{"text": prompt}],
                }
            ).encode("utf-8"),
            headers={
                "Content-Type": "application/json",
                "Connect-Protocol-Version": "1",
                "x-antigravity-csrf-token": csrf,
            },
            method="POST",
        )
        try:
            with urllib.request.urlopen(req2, timeout=15) as resp:
                return {
                    "ok": 200 <= resp.status < 300,
                    "method": "conversation_service",
                    "status_code": resp.status,
                }
        except (urllib.error.URLError, TimeoutError, OSError) as exc:
            return {
                "ok": False,
                "method": "conversation_service",
                "error": str(exc)[:160],
            }
    return {"ok": False, "method": "none", "error": "no_resume_endpoint"}
