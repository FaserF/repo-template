"""Pre-Release & Nightly AI Verification Gate for @FaserF Fleet."""

from __future__ import annotations

import json
import os
import re
import sys
import urllib.error
import urllib.request
from pathlib import Path

_HERE = Path(__file__).resolve().parent
if str(_HERE) not in sys.path:
    sys.path.insert(0, str(_HERE))

from ai_context_helpers import REPO_ROOT, call_omniroute, run_cmd  # noqa: E402
from ai_critic_gate import run_programmatic_checks  # noqa: E402

__version__ = "12.6.10"


def _write_output(status: str, summary: str) -> None:
    out_file = os.environ.get("GITHUB_OUTPUT")
    if out_file:
        clean = summary.strip().replace("\n", " ")[:1000]
        with open(out_file, "a", encoding="utf-8") as fh:
            fh.write(f"verify_status={status}\nverify_summary={clean}\n")
    step_summary = os.environ.get("GITHUB_STEP_SUMMARY")
    if step_summary:
        with open(step_summary, "a", encoding="utf-8") as fh:
            fh.write(f"### AI Release Verification Gate: `{status}`\n\n{summary}\n")


def main() -> int:
    """Run deterministic test/lint/secret gates and OmniRoute release-readiness review."""
    base_url = (os.environ.get("OMNIROUTE_BASE_URL") or "").strip()
    api_key = (os.environ.get("OMNIROUTE_API_KEY") or "").strip()
    model = os.environ.get("MODEL", "auto/smart") or "auto/smart"
    target_version = os.environ.get("TARGET_VERSION", "").strip()

    _, tracked_out, _ = run_cmd(["git", "ls-files"])
    tracked = [f for f in tracked_out.splitlines() if f.strip()][:200]
    ok, prog_report = run_programmatic_checks(REPO_ROOT, tracked)
    if not ok:
        _write_output(
            "failed", f"Deterministic verification gate failed:\n{prog_report}"
        )
        print(f"Verification failed:\n{prog_report}")
        return 1

    if not base_url or not api_key:
        _write_output(
            "passed",
            f"Deterministic checks passed ({prog_report}); OmniRoute AI gate skipped (no credentials).",
        )
        return 0

    _, last_tag, _ = run_cmd(["git", "describe", "--tags", "--abbrev=0"])
    if last_tag:
        _, log_out, _ = run_cmd(
            ["git", "log", f"{last_tag}..HEAD", "--oneline", "--stat"]
        )
    else:
        _, log_out, _ = run_cmd(["git", "log", "-n", "20", "--oneline"])
    changelog_path = REPO_ROOT / "CHANGELOG.md"
    changelog_head = (
        changelog_path.read_text(encoding="utf-8", errors="replace")[:2500]
        if changelog_path.is_file()
        else "(no CHANGELOG.md)"
    )
    prompt = (
        "You are a Release Verification Gate.\n"
        "Inspect the recent commits, deterministic test report, and CHANGELOG excerpt.\n"
        "Approve unless there is a clear release blocker (broken migration, missing critical fix, "
        "leaked private host/secret, or corrupted version).\n"
        'Return strict JSON: {"approved": true|false, "risk_level": "low|medium|high", "warnings": ["..."], "summary": "..."}\n\n'
        f"Target Version: {target_version or '(auto)'}\n"
        f"Previous Tag: {last_tag or '(none)'}\n"
        f"Deterministic Checks: {prog_report}\n\n"
        f"Recent Commits:\n{log_out[:2500]}\n\n"
        f"CHANGELOG.md:\n{changelog_head}"
    )
    try:
        resp = call_omniroute(
            base_url,
            api_key,
            model,
            [{"role": "user", "content": prompt}],
            tools=[],
            response_format={"type": "json_object"},
        )
        raw = ((resp.get("choices") or [{}])[0].get("message") or {}).get(
            "content"
        ) or "{}"
        m = re.search(r"\{.*\}", raw, re.DOTALL)
        parsed = json.loads(m.group(0) if m else raw)
        approved = bool(parsed.get("approved", True))
        risk_level = str(parsed.get("risk_level") or "low").lower()
        if risk_level == "high":
            approved = False
        summary = f"[risk={risk_level}] " + str(
            parsed.get("summary") or "Release verification passed."
        )
        warnings = parsed.get("warnings") or []
        if warnings:
            summary += " Warnings: " + "; ".join(str(w) for w in warnings[:3])
        _write_output("passed" if approved else "failed", summary)
        return 0 if approved else 1
    except (
        urllib.error.URLError,
        json.JSONDecodeError,
        OSError,
        TimeoutError,
        RuntimeError,
    ) as exc:
        _write_output(
            "passed",
            f"Deterministic checks passed; AI gate bypassed on transport error: {exc}",
        )
        return 0


if __name__ == "__main__":
    raise SystemExit(main())
