#!/usr/bin/env python3
"""CLI for opt-in Antigravity chat & artifact distillation into PostgreSQL pgvector."""

from __future__ import annotations

import argparse
import json
import os
import sys
import time
from pathlib import Path
from typing import Any

sys.path.insert(0, str(Path(__file__).resolve().parent))
from distiller import distill_conversation_dir  # noqa: E402
from vector_client import get_vector_stats, load_config, upsert_chunks  # noqa: E402


def _default_brain_dir() -> Path:
    gemini_dir = Path(os.environ.get("AGY_GEMINI_DIR") or Path.home() / ".gemini")
    for name in ("antigravity-cli", "antigravity", "antigravity-ide"):
        cand = gemini_dir / name / "brain"
        if cand.is_dir():
            return cand
    return gemini_dir / "antigravity-cli" / "brain"


def _state_file() -> Path:
    base = (
        Path("/data")
        if Path("/data").is_dir() and os.access("/data", os.W_OK)
        else Path.home() / ".gemini"
    )
    return base / ".agy_vector_state.json"


def _load_watermarks() -> dict[str, float]:
    sf = _state_file()
    if not sf.is_file():
        return {}
    try:
        data = json.loads(sf.read_text(encoding="utf-8"))
        return (
            {str(k): float(v) for k, v in data.items()}
            if isinstance(data, dict)
            else {}
        )
    except (OSError, ValueError):
        return {}


def _save_watermarks(wm: dict[str, float]) -> None:
    sf = _state_file()
    sf.parent.mkdir(parents=True, exist_ok=True)
    sf.write_text(json.dumps(wm, indent=2, sort_keys=True), encoding="utf-8")


def _conv_mtime(conv_dir: Path) -> float:
    mt = 0.0
    tf = conv_dir / ".system_generated" / "logs" / "transcript.jsonl"
    if tf.is_file():
        mt = max(mt, tf.stat().st_mtime)
    for md in conv_dir.glob("*.md"):
        mt = max(mt, md.stat().st_mtime)
    return mt


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description="Opt-in AGY chat -> pgvector sync")
    parser.add_argument("--conversation-id", help="Sync a single conversation ID")
    parser.add_argument("--transcript", help="Optional explicit transcript.jsonl path")
    parser.add_argument("--brain-dir", help="Override brain directory path")
    parser.add_argument(
        "--backfill", action="store_true", help="Scan & sync all explicit user chats"
    )
    parser.add_argument(
        "--dry-run",
        action="store_true",
        help="Report what would be indexed without DB writes",
    )
    parser.add_argument(
        "--force", action="store_true", help="Ignore mtime watermark cache"
    )
    parser.add_argument(
        "--no-llm", action="store_true", help="Use heuristic lesson extraction only"
    )
    parser.add_argument(
        "--status", action="store_true", help="Print JSON sync telemetry"
    )
    args = parser.parse_args(argv)

    cfg = load_config()
    if args.status:
        print(json.dumps(get_vector_stats(cfg), indent=2, ensure_ascii=False))
        return 0

    if not args.dry_run and (not cfg.sync_enabled or not cfg.is_db_configured):
        print(
            json.dumps(
                {
                    "ok": False,
                    "skipped": True,
                    "reason": "sync disabled (set AGY_VECTOR_SYNC_ENABLED=true) or DB env missing",
                }
            )
        )
        return 0

    brain_dir = Path(args.brain_dir) if args.brain_dir else _default_brain_dir()
    targets: list[Path] = []
    if args.conversation_id:
        cand = brain_dir / args.conversation_id
        if not cand.is_dir() and args.transcript:
            cand = Path(args.transcript).resolve().parents[2]
        if cand.is_dir():
            targets.append(cand)
    elif args.backfill and brain_dir.is_dir():
        targets = sorted(d for d in brain_dir.iterdir() if d.is_dir())
    else:
        parser.print_help()
        return 1

    watermarks = _load_watermarks()
    stats: dict[str, Any] = {
        "ok": True,
        "dry_run": args.dry_run,
        "scanned_dirs": len(targets),
        "explicit_chats": 0,
        "skipped_subagents": 0,
        "skipped_unchanged": 0,
        "chunks_prepared": 0,
        "chunks_written": 0,
    }
    t0 = time.monotonic()

    for conv_dir in targets:
        cid = conv_dir.name
        mt = _conv_mtime(conv_dir)
        if not args.force and not args.dry_run and watermarks.get(cid, 0.0) >= mt > 0:
            stats["skipped_unchanged"] += 1
            continue
        is_user, chunks = distill_conversation_dir(
            conv_dir,
            cfg,
            extract_lessons=(not args.no_llm and not args.dry_run),
        )
        if not is_user:
            stats["skipped_subagents"] += 1
            continue
        stats["explicit_chats"] += 1
        stats["chunks_prepared"] += len(chunks)
        if not args.dry_run and chunks:
            stats["chunks_written"] += upsert_chunks(chunks, cfg)
            watermarks[cid] = mt

    if not args.dry_run and stats["chunks_written"] > 0:
        _save_watermarks(watermarks)
    stats["elapsed_ms"] = int((time.monotonic() - t0) * 1000)
    print(json.dumps(stats, indent=2, ensure_ascii=False))
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
