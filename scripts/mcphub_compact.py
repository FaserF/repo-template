"""Output compaction helpers for scripts/mcphub_remote.py."""

from __future__ import annotations

import os
import re
import tempfile
from pathlib import Path

__version__ = "12.6.10"

DEFAULT_MAX_LINES = 60
DEFAULT_MAX_CHARS = 4000

_HIGH_SIGNAL_RE = re.compile(
    r"(?i)(\berror\b|\bexception\b|\btraceback\b|\bfatal\b|\bfail(?:ed|ure)?\b|"
    r"\bwarn(?:ing)?\b|\bcritical\b|\bdenied\b|\btimeout\b|\brefused\b|"
    r"\bnot found\b|\bexit(?:ed)? (?:code|status|with)\b|^diff --git |^@@ |\+\+\+ |--- )"
)


def _write_raw_output(raw_text: str) -> str:
    """Persist full uncompacted output to a temp ``.raw`` file and return its path."""
    fd, path = tempfile.mkstemp(prefix="mcphub-remote-", suffix=".raw")
    try:
        with os.fdopen(fd, "w", encoding="utf-8", errors="replace") as handle:
            handle.write(raw_text)
    except OSError:
        Path(path).unlink(missing_ok=True)
        return ""
    return path


def compact_output(
    text: str,
    *,
    exit_code: int = 0,
    max_lines: int = DEFAULT_MAX_LINES,
    max_chars: int = DEFAULT_MAX_CHARS,
    raw_dir_write: bool = True,
) -> tuple[str, str | None, bool, int]:
    """Compact verbose command output while keeping errors, warnings, diffs, head, and tail.

    Returns ``(compacted_text, raw_path, was_compacted, saved_pct)``.
    """
    normalized = text.replace("\r\n", "\n").replace("\r", "\n")
    lines = normalized.split("\n")
    if len(lines) <= max_lines and len(normalized) <= max_chars:
        return normalized, None, False, 0

    head_count = max(5, min(15, max_lines // 4))
    tail_count = max(5, min(20, max_lines // 3))
    head_idx = set(range(min(head_count, len(lines))))
    tail_idx = set(range(max(0, len(lines) - tail_count), len(lines)))

    signal_idx: list[int] = [
        idx
        for idx, line in enumerate(lines)
        if idx not in head_idx and idx not in tail_idx and _HIGH_SIGNAL_RE.search(line)
    ]
    max_signals = max(0, max_lines - len(head_idx) - len(tail_idx))
    kept_signals = set(signal_idx[:max_signals])
    kept = sorted(head_idx | kept_signals | tail_idx)

    out_lines: list[str] = []
    prev = -1
    for idx in kept:
        if prev != -1 and idx > prev + 1:
            skipped = idx - prev - 1
            out_lines.append(f"... [{skipped} lines omitted] ...")
        out_lines.append(lines[idx])
        prev = idx

    body = "\n".join(out_lines)
    if len(body) > max_chars:
        head_budget = max(200, max_chars // 2)
        tail_budget = max(200, max_chars - head_budget - 80)
        body = (
            body[:head_budget].rstrip()
            + "\n... [char budget truncated] ...\n"
            + body[-tail_budget:].lstrip()
        )

    raw_path = _write_raw_output(normalized) if raw_dir_write else ""
    orig_len = max(1, len(normalized))
    saved_pct = max(0, min(99, round((1 - len(body) / orig_len) * 100)))
    footer = f"[compacted {len(lines)} -> {len(out_lines)} lines ({saved_pct}% saved)"
    if exit_code != 0:
        footer += f" | exit={exit_code}"
    if raw_path:
        footer += f" | raw: {raw_path}"
    footer += "]"
    return f"{body}\n{footer}", (raw_path or None), True, saved_pct
