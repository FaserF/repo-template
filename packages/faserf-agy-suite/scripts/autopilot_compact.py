"""Autonomous idle compaction and resume bridge for agy-headless Docker nodes."""

from __future__ import annotations

import argparse
import fcntl
import json
import logging
import os
import re
import shutil
import subprocess
import sys
import time
import urllib.error
import urllib.request
from pathlib import Path
from typing import Any

from config_store import suite_data_dir

logger = logging.getLogger("faserf_agy_suite.autopilot_compact")

_SAFE_CONV_RE = re.compile(r"[^A-Za-z0-9._-]+")
_DEFAULT_API_PORT = int(os.environ.get("AGY_PORT") or os.environ.get("PORT") or "7681")


def _safe_conv(conv_id: str) -> str:
    return _SAFE_CONV_RE.sub("_", str(conv_id or "default")).strip("_")[:64] or "default"


def _compact_dir() -> Path:
    d = suite_data_dir() / "compact-watch"
    d.mkdir(parents=True, exist_ok=True)
    return d


def _is_headless_active(conv_id: str) -> bool | None:
    """Return True if running, False if idle, None if state cannot be queried."""
    ls_addr = os.environ.get("ANTIGRAVITY_LS_ADDRESS", "").strip()
    csrf = os.environ.get("ANTIGRAVITY_CSRF_TOKEN", "").strip()
    if ls_addr and csrf and conv_id:
        req = urllib.request.Request(
            f"http://{ls_addr}/product.v1.ConversationService/GetConversation",
            data=json.dumps({"conversationId": conv_id}).encode("utf-8"),
            headers={"Content-Type": "application/json", "Connect-Protocol-Version": "1", "x-antigravity-csrf-token": csrf},
            method="POST",
        )
        try:
            with urllib.request.urlopen(req, timeout=5) as resp:
                data = json.loads(resp.read().decode("utf-8", errors="replace"))
            run_state = str(((data.get("state") or {}) if isinstance(data, dict) else {}).get("runState") or "")
            if run_state == "RUN_STATE_IDLE":
                return False
            if run_state in ("RUN_STATE_RUNNING", "RUN_STATE_CANCELLING"):
                return True
        except (urllib.error.URLError, TimeoutError, OSError, ValueError) as exc:
            logger.debug("GetConversation idle check skipped: %s", exc)

    try:
        req = urllib.request.Request(f"http://127.0.0.1:{_DEFAULT_API_PORT}/api/sessions", headers={"Accept": "application/json"})
        tok = os.environ.get("AGY_API_TOKEN", "").strip()
        if tok:
            req.add_header("Authorization", f"Bearer {tok}")
        with urllib.request.urlopen(req, timeout=5) as resp:
            data = json.loads(resp.read().decode("utf-8", errors="replace"))
        for s in (data.get("sessions") if isinstance(data, dict) else None) or []:
            if isinstance(s, dict) and str(s.get("id") or s.get("session_id") or "") == conv_id:
                return bool(s.get("running") or str(s.get("state") or "").lower() == "running")
        return False
    except (urllib.error.URLError, TimeoutError, OSError, ValueError) as exc:
        logger.debug("Local headless API idle check skipped: %s", exc)
    return None


def _run_cli_compact(conv_id: str, *, dry_run: bool = False) -> dict[str, Any]:
    agy_bin = shutil.which("agy") or shutil.which("agy-bin")
    if not agy_bin:
        return {"ok": False, "error": "agy_cli_unavailable"}
    cmd = [agy_bin, "conversations", "compact", "--dry-run" if dry_run else "--yes", conv_id]
    try:
        res = subprocess.run(cmd, capture_output=True, text=True, encoding="utf-8", errors="replace", timeout=90, check=False)
        out_txt = (res.stdout or "")[-800:]
        low_out = out_txt.lower()
        skipped = res.returncode == 0 and ("no conversations to compact" in low_out or "skipping " in low_out)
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


def _resume_autopilot_session(conv_id: str, cwd: str, preserve_text: str) -> dict[str, Any]:
    prompt = "/autopilot resume\n" + (preserve_text.strip()[:2400] if preserve_text.strip() else "Continue from .quotanap/handoff.json.")
    api_url = f"http://127.0.0.1:{_DEFAULT_API_PORT}/api/sdk/run"
    headers = {"Content-Type": "application/json", "Accept": "application/json"}
    tok = os.environ.get("AGY_API_TOKEN", "").strip()
    if tok:
        headers["Authorization"] = f"Bearer {tok}"
    req = urllib.request.Request(
        api_url,
        data=json.dumps({"prompt": prompt, "session_id": conv_id, "cwd": cwd}).encode("utf-8"),
        headers=headers,
        method="POST",
    )
    try:
        with urllib.request.urlopen(req, timeout=20) as resp:
            return {"ok": 200 <= resp.status < 300, "method": "headless_sdk_run", "status_code": resp.status}
    except (urllib.error.URLError, TimeoutError, OSError) as exc:
        logger.debug("Local headless resume skipped: %s", exc)
    ls_addr = os.environ.get("ANTIGRAVITY_LS_ADDRESS", "").strip()
    csrf = os.environ.get("ANTIGRAVITY_CSRF_TOKEN", "").strip()
    if ls_addr and csrf:
        req2 = urllib.request.Request(
            f"http://{ls_addr}/product.v1.ConversationService/CreateConversation",
            data=json.dumps({"title": "Autopilot (Compacted Resume)", "tags": ["autopilot"], "prompt": [{"text": prompt}]}).encode("utf-8"),
            headers={"Content-Type": "application/json", "Connect-Protocol-Version": "1", "x-antigravity-csrf-token": csrf},
            method="POST",
        )
        try:
            with urllib.request.urlopen(req2, timeout=15) as resp:
                return {"ok": 200 <= resp.status < 300, "method": "conversation_service", "status_code": resp.status}
        except (urllib.error.URLError, TimeoutError, OSError) as exc:
            return {"ok": False, "method": "conversation_service", "error": str(exc)[:160]}
    return {"ok": False, "method": "none", "error": "no_resume_endpoint"}


def compact_conversation_when_idle(
    conv_id: str,
    *,
    preserve_text: str = "",
    resume_autopilot: bool = False,
    cwd: str = ".",
    wait_timeout_s: int = 180,
    dry_run: bool = False,
) -> dict[str, Any]:
    """Wait until `conv_id` is idle, compact via native CLI, optionally resume /autopilot."""
    safe = _safe_conv(conv_id)
    lock_path = _compact_dir() / f"{safe}.lock"
    result_path = _compact_dir() / f"{safe}.result.json"

    with open(lock_path, "a+b") as lfh:
        try:
            fcntl.flock(lfh.fileno(), fcntl.LOCK_EX | fcntl.LOCK_NB)
        except OSError:
            return {"ok": True, "skipped": True, "reason": "compact_already_running", "conv_id": conv_id}
        try:
            if not dry_run and wait_timeout_s > 0:
                deadline = time.monotonic() + wait_timeout_s
                time.sleep(2.0)
                while time.monotonic() < deadline:
                    active = _is_headless_active(conv_id)
                    if active is False:
                        break
                    time.sleep(3.0)
            t0 = time.monotonic()
            res = _run_cli_compact(conv_id, dry_run=dry_run)
            compact_ms = int((time.monotonic() - t0) * 1000)
            out: dict[str, Any] = {"ok": bool(res.get("ok")), "skipped": bool(res.get("skipped")), "conv_id": conv_id, "dry_run": dry_run, "compact": res, "elapsed_ms": compact_ms, "ts": int(time.time())}
            if not dry_run:
                try:
                    from autopilot_telemetry import record_autopilot_event

                    c_status = "skipped" if res.get("skipped") else ("ok" if res.get("ok") else "failed")
                    record_autopilot_event(
                        "compact",
                        session={"repo_root": cwd, "repo_name": Path(cwd).resolve().name, "session_id": conv_id},
                        status=c_status,
                        ok=bool(res.get("ok")),
                        backend=str(res.get("method") or "agy_cli"),
                        elapsed_ms=compact_ms,
                        wasted_ms=0 if res.get("ok") and not res.get("skipped") else compact_ms,
                        error_msg=str(res.get("skip_reason") or "") if res.get("skipped") else ("" if res.get("ok") else str(res.get("error") or res.get("stderr") or "")),
                    )
                except Exception as exc:  # noqa: BLE001
                    logger.debug("Compact telemetry skipped: %s", exc)
            if resume_autopilot and not dry_run and res.get("ok") and not res.get("skipped"):
                sess_file = Path(cwd) / ".faserf-swarm" / "autopilot" / "session.json"
                still_active = False
                if sess_file.is_file():
                    try:
                        still_active = json.loads(sess_file.read_text(encoding="utf-8")).get("status") == "active"
                    except (OSError, ValueError):
                        still_active = False
                if still_active:
                    out["resume"] = _resume_autopilot_session(conv_id, cwd, preserve_text)
            result_path.write_text(json.dumps(out, indent=2, ensure_ascii=False) + "\n", encoding="utf-8")
            return out
        finally:
            try:
                fcntl.flock(lfh.fileno(), fcntl.LOCK_UN)
            except OSError as exc:
                logger.debug("Unlock skipped: %s", exc)


def spawn_idle_compact(
    conv_id: str,
    *,
    preserve_text: str = "",
    resume_autopilot: bool = False,
    cwd: str = ".",
) -> dict[str, Any]:
    """Detach a single-instance background wait-idle-compact helper."""
    cid = str(conv_id or "").strip()
    if not cid:
        return {"ok": False, "error": "missing_conv_id"}
    if not (shutil.which("agy") or shutil.which("agy-bin")):
        return {"ok": False, "error": "agy_cli_unavailable"}
    safe = _safe_conv(cid)
    preserve_file = _compact_dir() / f"{safe}.preserve.txt"
    if preserve_text:
        preserve_file.write_text(preserve_text[:4000] + "\n", encoding="utf-8")
    cmd = [sys.executable, str(Path(__file__).resolve()), "--conv-id", cid, "--cwd", str(cwd), "--wait-idle"]
    if preserve_text:
        cmd.extend(["--preserve-file", str(preserve_file)])
    if resume_autopilot:
        cmd.append("--resume-autopilot")
    try:
        proc = subprocess.Popen(  # noqa: S603
            cmd,
            stdin=subprocess.DEVNULL,
            stdout=subprocess.DEVNULL,
            stderr=subprocess.DEVNULL,
            start_new_session=True,
            env=os.environ.copy(),
        )
        return {"ok": True, "spawned": True, "pid": proc.pid, "preserve_file": str(preserve_file)}
    except OSError as exc:
        return {"ok": False, "error": str(exc)[:160]}


def main(argv: list[str] | None = None) -> int:
    p = argparse.ArgumentParser(description="Autonomous wait-idle compact helper for agy-headless.")
    p.add_argument("--conv-id", required=True)
    p.add_argument("--cwd", default=".")
    p.add_argument("--preserve-file", default="")
    p.add_argument("--wait-idle", action="store_true")
    p.add_argument("--wait-timeout-s", type=int, default=180)
    p.add_argument("--resume-autopilot", action="store_true")
    p.add_argument("--dry-run", action="store_true")
    args = p.parse_args(argv)
    preserve = ""
    if args.preserve_file and Path(args.preserve_file).is_file():
        preserve = Path(args.preserve_file).read_text(encoding="utf-8", errors="replace")
    res = compact_conversation_when_idle(
        args.conv_id,
        preserve_text=preserve,
        resume_autopilot=args.resume_autopilot,
        cwd=args.cwd,
        wait_timeout_s=args.wait_timeout_s if args.wait_idle else 0,
        dry_run=args.dry_run,
    )
    print(json.dumps(res, indent=2, ensure_ascii=False))
    return 0 if res.get("ok") else 1


if __name__ == "__main__":
    raise SystemExit(main())
