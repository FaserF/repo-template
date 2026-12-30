"""MCP tool handlers for the shared Dell FIFO Build Queue."""

from __future__ import annotations

import json
import time
from typing import Any

_TERMINAL_BUILD_STATES = frozenset({"succeeded", "failed", "cancelled", "timed_out", "error"})


def _parse_bounded_int(val: Any, *, default: int, min_val: int, max_val: int) -> int:
    if val is None or isinstance(val, bool):
        return default
    try:
        return max(min_val, min(max_val, int(val)))
    except (TypeError, ValueError):
        return default


def _trim_build_payload(res: dict[str, Any], *, tail_lines: int) -> dict[str, Any]:
    if not isinstance(res, dict) or not isinstance(res.get("log_tail"), list):
        return res
    raw_tail = [str(ln) for ln in res["log_tail"]]
    trimmed = raw_tail[-tail_lines:]
    was_trimmed = len(raw_tail) > tail_lines
    out_tail: list[str] = []
    for ln in trimmed:
        if len(ln) > 200:
            out_tail.append(ln[:199] + "…")
            was_trimmed = True
        else:
            out_tail.append(ln)
    out = dict(res)
    out["log_tail"] = out_tail
    if was_trimmed:
        out["log_tail_truncated"] = True
    return out


def handle_build_tool(name: str, args: dict[str, Any]) -> dict[str, Any]:
    """Dispatch `suite_build_run` and `suite_build_status` MCP calls."""
    import build_runner_client as _brc

    tail_lines = _parse_bounded_int(args.get("tail_lines"), default=20, min_val=1, max_val=80)
    if name == "suite_build_run":
        wait = bool(args.get("wait", True))
        kwargs = {
            "cwd": str(args.get("cwd") or "."),
            "timeout_s": int(args["timeout_s"]) if args.get("timeout_s") is not None else None,
        }
        if wait:
            res = _trim_build_payload(_brc.run_and_wait(
                str(args["runner_type"]),
                str(args["command"]),
                download_dir=str(args.get("download_dir") or ""),
                **kwargs,
            ), tail_lines=tail_lines)
        else:
            res = _brc.submit_build(str(args["runner_type"]), str(args["command"]), **kwargs)
        text = json.dumps(res, indent=2, ensure_ascii=False)
        if len(text) > 4000:
            text = json.dumps(res, separators=(",", ":"), ensure_ascii=False)
        return {"content": [{"type": "text", "text": text}], "structuredContent": res}

    act = str(args.get("action") or "health")
    jid = str(args.get("job_id") or "")
    wait_s = _parse_bounded_int(args.get("wait_s"), default=0, min_val=0, max_val=55)
    if act == "health":
        res = _brc.health_check()
    elif act == "list":
        res = _brc.list_jobs()
    elif act == "logs":
        logs = _brc.get_job_logs(jid)
        return {"content": [{"type": "text", "text": logs}], "structuredContent": {"job_id": jid, "logs": logs}}
    elif act == "cancel":
        res = _trim_build_payload(_brc.cancel_job(jid), tail_lines=tail_lines)
    else:
        res = _brc.get_job_status(jid)
        if wait_s > 0:
            deadline = time.monotonic() + wait_s
            while (
                isinstance(res, dict)
                and res.get("ok") is not False
                and str(res.get("status") or "").lower() not in _TERMINAL_BUILD_STATES
                and bool(res.get("status"))
                and time.monotonic() < deadline
            ):
                remaining = deadline - time.monotonic()
                time.sleep(min(3.0, max(0.05, remaining)))
                res = _brc.get_job_status(jid)
        res = _trim_build_payload(res, tail_lines=tail_lines)
    text = json.dumps(res, indent=2, ensure_ascii=False)
    if len(text) > 4000:
        text = json.dumps(res, separators=(",", ":"), ensure_ascii=False)
    return {"content": [{"type": "text", "text": text}], "structuredContent": res}
