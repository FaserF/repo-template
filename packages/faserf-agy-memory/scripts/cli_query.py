#!/usr/bin/env python3
"""CLI for hybrid pgvector search and explicit lesson pinning."""

from __future__ import annotations

import argparse
import json
import sys
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
from vector_client import (  # noqa: E402
    DEFAULT_SOURCES,
    hybrid_search,
    load_config,
    make_chunk_id,
    redact_secrets,
    upsert_chunks,
)


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(
        description="Query or remember lessons in AGY Vector Memory"
    )
    parser.add_argument(
        "text", help="Search query or lesson text (when --remember is used)"
    )
    parser.add_argument(
        "--source",
        default="all",
        help="Filter source_type (all, agy_lesson, agy_artifact, agy_chat, infra_doc, openwiki, episodic_chat)",
    )
    parser.add_argument("--limit", type=int, default=6, help="Max results (default 6)")
    parser.add_argument("--json", action="store_true", help="Output raw JSON")
    parser.add_argument(
        "--remember", action="store_true", help="Store text as a durable agy_lesson"
    )
    parser.add_argument("--title", default="", help="Title for --remember lesson")
    args = parser.parse_args(argv)

    cfg = load_config()
    if args.remember:
        if not cfg.is_db_configured:
            print("Vector DB is not configured.", file=sys.stderr)
            return 1
        title = redact_secrets(args.title or args.text.splitlines()[0][:80])
        chunk = {
            "chunk_id": make_chunk_id("agy_les", f"manual:{title}:{args.text[:80]}"),
            "source_type": "agy_lesson",
            "source_id": "manual",
            "title": f"Lesson: {title}",
            "content": redact_secrets(args.text),
            "metadata": {"extractor": "manual"},
        }
        written = upsert_chunks([chunk], cfg)
        print(
            json.dumps({"ok": written > 0, "written": written, "title": chunk["title"]})
        )
        return 0 if written > 0 else 1

    sources = (
        None
        if args.source == "all"
        else tuple(s.strip() for s in args.source.split(",") if s.strip())
    )
    hits = hybrid_search(
        args.text,
        cfg,
        sources=sources or DEFAULT_SOURCES,
        limit=args.limit,
        timeout=2.5,
    )
    if args.json:
        print(
            json.dumps(
                {"count": len(hits), "results": hits}, indent=2, ensure_ascii=False
            )
        )
        return 0

    if not hits:
        print("No matching vector memory entries found.")
        return 0

    for idx, h in enumerate(hits, 1):
        snippet = " ".join(str(h.get("content") or "").split())[:320]
        print(
            f"{idx}. [{h['source_type']}] score={h['score']:.3f} — {h['title']}\n   {snippet}"
        )
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
