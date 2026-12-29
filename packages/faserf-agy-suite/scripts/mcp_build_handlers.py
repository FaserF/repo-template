"""MCP tool handlers for the shared Dell FIFO Build Queue."""

from __future__ import annotations

import json
from typing import Any


def handle_build_tool(name: str, args: dict[str, Any]) -> dict[str, Any]:
    """Dispatch `suite_build_run` and `suite_build_status` MCP calls."""
    import build_runner_client as _brc

    if name == "suite_build_run":
        wait = bool(args.get("wait", True))
        kwargs = {
            "cwd": str(args.get("cwd") or "."),
            "timeout_s": int(args["timeout_s"]) if args.get("timeout_s") is not None else None,
        }
        if wait:
            res = _brc.run_and_wait(
                str(args["runner_type"]),
                str(args["command"]),
                download_dir=str(args.get("download_dir") or ""),
                **kwargs,
            )
        else:
            res = _brc.submit_build(str(args["runner_type"]), str(args["command"]), **kwargs)
        return {"content": [{"type": "text", "text": json.dumps(res, indent=2, ensure_ascii=False)}], "structuredContent": res}

    act = str(args.get("action") or "health")
    jid = str(args.get("job_id") or "")
    if act == "health":
        res = _brc.health_check()
    elif act == "list":
        res = _brc.list_jobs()
    elif act == "logs":
        logs = _brc.get_job_logs(jid)
        return {"content": [{"type": "text", "text": logs}], "structuredContent": {"job_id": jid, "logs": logs}}
    elif act == "cancel":
        res = _brc.cancel_job(jid)
    else:
        res = _brc.get_job_status(jid)
    return {"content": [{"type": "text", "text": json.dumps(res, indent=2, ensure_ascii=False)}], "structuredContent": res}
