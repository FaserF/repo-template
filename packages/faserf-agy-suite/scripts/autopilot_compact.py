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

from autopilot_compact_ops import (
    resolve_agy_bin,
    resume_autopilot_session,
    run_cli_compact,
    run_headless_slash_compact,
)
from autopilot_state import load_autopilot_session
from config_store import suite_data_dir
from workspace_state import resolve_repo_root

logger = logging.getLogger("faserf_agy_suite.autopilot_compact")

_SAFE_CONV_RE = re.compile(r"[^A-Za-z0-9._-]+")


def _default_api_port() -> int:
    raw = (os.environ.get("AGY_PORT") or os.environ.get("PORT") or "7681").strip()
    try:
        return max(1, min(65535, int(raw)))
    except ValueError:
        return 7681


def _ls_base_url(ls_addr: str) -> str:
    clean = str(ls_addr or "").strip().rstrip("/")
    if not clean:
        return ""
    if clean.startswith(("http://", "https://")):
        return clean
    return f"http://{clean}"


def _safe_conv(conv_id: str) -> str:
    return (
        _SAFE_CONV_RE.sub("_", str(conv_id or "default")).strip("_")[:64] or "default"
    )


def _compact_dir() -> Path:
    d = suite_data_dir() / "compact-watch"
    d.mkdir(parents=True, exist_ok=True)
    return d


def has_pending_compact(conv_id: str, *, max_age_s: int = 240) -> bool:
    """Return True when a detached idle-compact helper is waiting for `conv_id`."""
    cid = str(conv_id or "").strip()
    pf = _compact_dir() / f"{_safe_conv(cid)}.pending" if cid else None
    try:
        return bool(pf and pf.is_file() and (time.time() - pf.stat().st_mtime) < max(30, int(max_age_s)))
    except OSError:
        return False


def clear_compact_markers(conv_id: str) -> None:
    """Remove pending/resume compact markers cleanly when a session stops."""
    cid = str(conv_id or "").strip()
    if not cid:
        return
    safe = _safe_conv(cid)
    for ext in (".pending", ".resume"):
        fp = _compact_dir() / f"{safe}{ext}"
        try:
            fp.unlink(missing_ok=True)
        except OSError as exc:
            logger.debug("Compact marker cleanup skipped for %s: %s", fp.name, exc)


def _is_headless_active(conv_id: str) -> bool | None:
    """Return True if running, False if idle, None if state cannot be queried."""
    ls_base = _ls_base_url(os.environ.get("ANTIGRAVITY_LS_ADDRESS", ""))
    csrf = os.environ.get("ANTIGRAVITY_CSRF_TOKEN", "").strip()
    if ls_base and csrf and conv_id:
        req = urllib.request.Request(
            f"{ls_base}/product.v1.ConversationService/GetConversation",
            data=json.dumps({"conversationId": conv_id}).encode("utf-8"),
            headers={
                "Content-Type": "application/json",
                "Connect-Protocol-Version": "1",
                "x-antigravity-csrf-token": csrf,
            },
            method="POST",
        )
        try:
            with urllib.request.urlopen(req, timeout=5) as resp:
                data = json.loads(resp.read().decode("utf-8", errors="replace"))
            run_state = str(
                ((data.get("state") or {}) if isinstance(data, dict) else {}).get(
                    "runState"
                )
                or ""
            )
            if run_state == "RUN_STATE_IDLE":
                return False
            if run_state in ("RUN_STATE_RUNNING", "RUN_STATE_CANCELLING"):
                return True
        except (urllib.error.URLError, TimeoutError, OSError, ValueError) as exc:
            logger.debug("GetConversation idle check skipped: %s", exc)

    try:
        req = urllib.request.Request(
            f"http://127.0.0.1:{_default_api_port()}/api/sessions",
            headers={"Accept": "application/json"},
        )
        tok = os.environ.get("AGY_API_TOKEN", "").strip()
        if tok:
            req.add_header("Authorization", f"Bearer {tok}")
        with urllib.request.urlopen(req, timeout=5) as resp:
            data = json.loads(resp.read().decode("utf-8", errors="replace"))
        for s in (data.get("sessions") if isinstance(data, dict) else None) or []:
            if (
                isinstance(s, dict)
                and str(s.get("id") or s.get("session_id") or "") == conv_id
            ):
                if s.get("is_running") or s.get("running"):
                    return True
                status = str(s.get("status") or "").upper()
                if status in (
                    "CASCADE_RUN_STATUS_RUNNING",
                    "RUN_STATE_RUNNING",
                    "RUNNING",
                ):
                    return True
                if str(s.get("state") or "").lower() == "running":
                    return True
                return False
        return None
    except (urllib.error.URLError, TimeoutError, OSError, ValueError) as exc:
        logger.debug("Local headless API idle check skipped: %s", exc)
    return None


def prune_compact_watch_dir(max_age_days: int = 7) -> int:
    """Remove stale compact-watch files older than `max_age_days` days."""
    d = _compact_dir()
    cutoff = time.time() - (max(1, int(max_age_days)) * 86400)
    removed = 0
    for fpath in d.iterdir():
        if not fpath.is_file():
            continue
        if fpath.suffix not in (".json", ".lock", ".txt", ".resume", ".pending"):
            continue
        try:
            if fpath.stat().st_mtime < cutoff:
                fpath.unlink()
                removed += 1
        except OSError as exc:
            logger.debug("Prune compact-watch skipped for %s: %s", fpath.name, exc)
    return removed


def _transcript_age_s(conv_id: str) -> float | None:
    """Return age in seconds of `conv_id`'s transcript.jsonl, or None if missing."""
    cid = str(conv_id or "").strip()
    if not cid or "/" in cid or ".." in cid:
        return None
    tp = (
        Path.home()
        / ".gemini"
        / "antigravity-cli"
        / "brain"
        / cid
        / ".system_generated"
        / "logs"
        / "transcript.jsonl"
    )
    try:
        return max(0.0, time.time() - tp.stat().st_mtime) if tp.is_file() else None
    except OSError:
        return None


def _parse_compact_stdout_skip(stdout_text: str) -> tuple[bool, str]:
    low = (stdout_text or "").lower()
    if "no conversations to compact" in low or "skipping " in low:
        if "modified in the last" in low:
            return True, "recently_modified"
        if "open in another process" in low:
            return True, "open_in_another_process"
        return True, "no_conversations_eligible"
    return False, ""


def _run_headless_slash_compact(conv_id: str, cwd: str, preserve_text: str) -> dict[str, Any]:
    """Compact via `/api/sessions/{id}/compact` (409 backoff), falling back to `/answer` `/compact`."""
    return run_headless_slash_compact(conv_id, cwd, preserve_text, api_port=_default_api_port(), parse_skip_fn=_parse_compact_stdout_skip)


def _resolve_agy_bin() -> str | None:
    return resolve_agy_bin(shutil_mod=shutil)


def _run_cli_compact(conv_id: str, *, dry_run: bool = False) -> dict[str, Any]:
    return run_cli_compact(conv_id, dry_run=dry_run, resolve_bin_fn=_resolve_agy_bin, subprocess_mod=subprocess)


def _resume_autopilot_session(conv_id: str, cwd: str, preserve_text: str) -> dict[str, Any]:
    return resume_autopilot_session(conv_id, cwd, preserve_text, api_port=_default_api_port(), ls_base_url_fn=_ls_base_url)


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
            return {
                "ok": True,
                "skipped": True,
                "reason": "compact_already_running",
                "conv_id": conv_id,
            }
        try:
            if not dry_run and wait_timeout_s > 0:
                deadline = time.monotonic() + wait_timeout_s
                time.sleep(2.0)
                active: bool | None = None
                while time.monotonic() < deadline:
                    active = _is_headless_active(conv_id)
                    if active is False:
                        break
                    time.sleep(3.0)
                if active is not False:
                    skip_reason = (
                        "still_active_timeout"
                        if active is True
                        else "activity_unknown_timeout"
                    )
                    out_skip: dict[str, Any] = {
                        "ok": True,
                        "skipped": True,
                        "conv_id": conv_id,
                        "dry_run": dry_run,
                        "compact": {
                            "ok": True,
                            "skipped": True,
                            "skip_reason": skip_reason,
                            "method": "preflight",
                        },
                        "elapsed_ms": 0,
                        "ts": int(time.time()),
                    }
                    result_path.write_text(
                        json.dumps(out_skip, indent=2, ensure_ascii=False) + "\n",
                        encoding="utf-8",
                    )
                    return out_skip
            t0 = time.monotonic()
            res: dict[str, Any]
            if not dry_run:
                prune_compact_watch_dir(max_age_days=7)
                slash_res = _run_headless_slash_compact(conv_id, cwd, preserve_text)
                if slash_res.get("ok"):
                    res = slash_res
                else:
                    age_s = _transcript_age_s(conv_id)
                    if age_s is not None and age_s < 600.0:
                        res = {
                            "ok": True,
                            "skipped": True,
                            "skip_reason": "recently_modified_preflight",
                            "method": "agy_cli",
                            "age_s": round(age_s, 1),
                            "headless_error": str(slash_res.get("error") or ""),
                        }
                    else:
                        res = _run_cli_compact(conv_id, dry_run=False)
            else:
                res = _run_cli_compact(conv_id, dry_run=True)
            compact_ms = int((time.monotonic() - t0) * 1000)
            out: dict[str, Any] = {
                "ok": bool(res.get("ok")),
                "skipped": bool(res.get("skipped")),
                "conv_id": conv_id,
                "dry_run": dry_run,
                "compact": res,
                "elapsed_ms": compact_ms,
                "ts": int(time.time()),
            }
            if not dry_run:
                try:
                    from autopilot_telemetry import record_autopilot_event

                    c_status = (
                        "skipped"
                        if res.get("skipped")
                        else ("ok" if res.get("ok") else "failed")
                    )
                    record_autopilot_event(
                        "compact",
                        session={
                            "repo_root": cwd,
                            "repo_name": Path(cwd).resolve().name,
                            "session_id": conv_id,
                        },
                        status=c_status,
                        ok=bool(res.get("ok")),
                        backend=str(res.get("method") or "agy_cli"),
                        elapsed_ms=compact_ms,
                        wasted_ms=0
                        if (res.get("ok") or res.get("skipped"))
                        else compact_ms,
                        error_msg=str(res.get("skip_reason") or "")
                        if res.get("skipped")
                        else (
                            ""
                            if res.get("ok")
                            else str(res.get("error") or res.get("stderr") or "")
                        ),
                    )
                except Exception as exc:  # noqa: BLE001
                    logger.debug("Compact telemetry skipped: %s", exc)
            resume_flag = _compact_dir() / f"{safe}.resume"
            should_resume = resume_autopilot or resume_flag.is_file()
            if (
                should_resume
                and not dry_run
                and res.get("ok")
                and not res.get("skipped")
            ):
                ap_sess = load_autopilot_session(cwd, conversation_id=conv_id)
                still_active = bool(ap_sess and ap_sess.get("status") == "active")
                if still_active:
                    out["resume"] = _resume_autopilot_session(conv_id, str(resolve_repo_root(cwd)), preserve_text)
                if resume_flag.is_file():
                    try:
                        resume_flag.unlink()
                    except OSError as exc:
                        logger.debug("Resume flag cleanup skipped: %s", exc)
            result_path.write_text(json.dumps(out, indent=2, ensure_ascii=False) + "\n", encoding="utf-8")
            return out
        finally:
            try:
                (_compact_dir() / f"{safe}.pending").unlink(missing_ok=True)
                fcntl.flock(lfh.fileno(), fcntl.LOCK_UN)
            except OSError as exc:
                logger.debug("Unlock/cleanup skipped: %s", exc)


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
    if not _resolve_agy_bin():
        return {"ok": False, "error": "agy_cli_unavailable"}
    prune_compact_watch_dir(max_age_days=7)
    safe = _safe_conv(cid)
    preserve_file = _compact_dir() / f"{safe}.preserve.txt"
    if preserve_text:
        preserve_file.write_text(preserve_text[:4000] + "\n", encoding="utf-8")
        try:
            preserve_file.chmod(0o600)
        except OSError as exc:
            logger.debug("preserve chmod skipped: %s", exc)
    if resume_autopilot:
        (_compact_dir() / f"{safe}.resume").write_text("1\n", encoding="utf-8")
    (_compact_dir() / f"{safe}.pending").write_text(f"{int(time.time())}\n", encoding="utf-8")
    resolved_cwd = str(resolve_repo_root(cwd))
    cmd = [
        sys.executable,
        str(Path(__file__).resolve()),
        "--conv-id",
        cid,
        "--cwd",
        resolved_cwd,
        "--wait-idle",
    ]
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
        return {
            "ok": True,
            "spawned": True,
            "pid": proc.pid,
            "preserve_file": str(preserve_file),
        }
    except OSError as exc:
        return {"ok": False, "error": str(exc)[:160]}


def main(argv: list[str] | None = None) -> int:
    p = argparse.ArgumentParser(
        description="Autonomous wait-idle compact helper for agy-headless."
    )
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
        preserve = Path(args.preserve_file).read_text(
            encoding="utf-8", errors="replace"
        )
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
