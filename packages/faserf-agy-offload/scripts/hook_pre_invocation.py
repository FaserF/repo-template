#!/usr/bin/env python3
"""Lightweight non-blocking PreInvocation hint suggesting offload when worthwhile."""

from __future__ import annotations

import json
import sys

_HINTS = (
    (("log", "traceback", "summarize", "zusammenfass", "triage", "changelog"), "Consider OmniRoute auto/fast via offload_cli.py omniroute."),
    (("architecture", "architektur", "trade-off", "second opinion", "research", "recherche"), "Consider AGX offload via flash_lite subagent."),
    (("paseo", "opencode", "multi-repo", "background refactor"), "Consider Paseo/OpenCode async delegation via offload_cli.py."),
)


def detect_hint(prompt: str) -> str:
    low = prompt.lower()
    if len(low) < 40:
        return ""
    for keywords, hint in _HINTS:
        if any(k in low for k in keywords):
            return hint
    return ""


def main() -> int:
    try:
        raw = sys.stdin.read()
        if not raw.strip():
            return 0
        data = json.loads(raw)
        prompt = str(data.get("prompt") or data.get("userPrompt") or "")
        hint = detect_hint(prompt)
        if hint:
            print(json.dumps({"systemMessage": f"[faserf-agy-offload] {hint}"}))
    except Exception:
        return 0
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
