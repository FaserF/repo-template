"""Distill Antigravity chat transcripts & brain artifacts into high-signal RAG chunks."""

from __future__ import annotations

import json
import logging
import re
import urllib.error
import urllib.request
from pathlib import Path
from typing import Any

from vector_client import VectorConfig, make_chunk_id, redact_secrets

log = logging.getLogger("faserf.agy_memory.distiller")

_USER_REQ_RE = re.compile(r"<USER_REQUEST>\s*(.*?)\s*</USER_REQUEST>", re.S)
_PATH_KEYS = ("Path", "path", "TargetFile", "file_path")
_MAX_ARTIFACT_CHUNK_CHARS = 2400
_MAX_TURNS_PER_CHAT = 12


def _clean_user_request(raw: str) -> str:
    match = _USER_REQ_RE.search(raw or "")
    text = match.group(1) if match else (raw or "")
    text = re.sub(
        r"<ADDITIONAL_METADATA>.*?</ADDITIONAL_METADATA>", "", text, flags=re.S
    )
    return redact_secrets(text).strip()


def _extract_modified_files(obj: dict[str, Any]) -> list[str]:
    found: list[str] = []
    for tc in obj.get("tool_calls") or []:
        name = str(tc.get("name") or tc.get("tool_name") or "")
        if name not in {
            "edit_file",
            "write_file",
            "replace_file_content",
            "multi_replace_file_content",
        }:
            continue
        args = tc.get("args") or tc.get("arguments") or {}
        if isinstance(args, dict):
            for key in _PATH_KEYS:
                val = args.get(key)
                if isinstance(val, str) and val.strip():
                    found.append(val.strip().strip('"'))
    return found


def parse_transcript_turns(transcript_path: Path) -> tuple[bool, list[dict[str, Any]]]:
    """Return (is_user_explicit, turns) from a transcript.jsonl file."""
    if not transcript_path.is_file():
        return False, []
    is_user = False
    turns: list[dict[str, Any]] = []
    current: dict[str, Any] | None = None
    try:
        lines = transcript_path.read_text(
            encoding="utf-8", errors="replace"
        ).splitlines()
    except OSError as exc:
        log.debug("Failed reading %s: %s", transcript_path, exc)
        return False, []

    for line in lines:
        try:
            obj = json.loads(line)
        except ValueError:
            continue
        ev_type = obj.get("type")
        if ev_type == "USER_INPUT" and obj.get("source") == "USER_EXPLICIT":
            is_user = True
            prompt = _clean_user_request(str(obj.get("content") or ""))
            if not prompt:
                continue
            if current is not None:
                turns.append(current)
            current = {
                "prompt": prompt,
                "response": "",
                "files": [],
                "created_at": str(obj.get("created_at") or ""),
            }
        elif ev_type == "PLANNER_RESPONSE" and current is not None:
            resp = str(obj.get("content") or "").strip()
            if resp:
                current["response"] = redact_secrets(resp)
            files = _extract_modified_files(obj)
            if files:
                current["files"].extend(files)

    if current is not None:
        turns.append(current)
    return is_user, turns


def chunk_markdown_artifact(conv_id: str, md_path: Path) -> list[dict[str, Any]]:
    """Split a brain Markdown artifact into compact searchable chunks."""
    try:
        text = redact_secrets(
            md_path.read_text(encoding="utf-8", errors="replace")
        ).strip()
    except OSError as exc:
        log.debug("Failed reading artifact %s: %s", md_path, exc)
        return []
    if len(text) < 60:
        return []

    sections = re.split(r"(?m)(?=^#{1,2}\s+)", text)
    chunks: list[dict[str, Any]] = []
    buf = ""
    part = 0
    for sec in sections:
        sec_clean = sec.strip()
        if not sec_clean:
            continue
        if buf and len(buf) + len(sec_clean) + 2 > _MAX_ARTIFACT_CHUNK_CHARS:
            part += 1
            title = f"{md_path.name} (part {part})"
            chunks.append(
                {
                    "chunk_id": make_chunk_id(
                        "agy_art", f"{conv_id}:{md_path.name}:{part}"
                    ),
                    "source_type": "agy_artifact",
                    "source_id": conv_id,
                    "title": title,
                    "content": buf[:_MAX_ARTIFACT_CHUNK_CHARS],
                    "metadata": {
                        "conversation_id": conv_id,
                        "artifact": md_path.name,
                        "part": part,
                    },
                }
            )
            buf = sec_clean
        else:
            buf = f"{buf}\n\n{sec_clean}".strip() if buf else sec_clean
    if buf:
        part += 1
        chunks.append(
            {
                "chunk_id": make_chunk_id(
                    "agy_art", f"{conv_id}:{md_path.name}:{part}"
                ),
                "source_type": "agy_artifact",
                "source_id": conv_id,
                "title": f"{md_path.name}"
                if part == 1
                else f"{md_path.name} (part {part})",
                "content": buf[:_MAX_ARTIFACT_CHUNK_CHARS],
                "metadata": {
                    "conversation_id": conv_id,
                    "artifact": md_path.name,
                    "part": part,
                },
            }
        )
    return chunks


def _heuristic_lessons(
    conv_id: str, turns: list[dict[str, Any]]
) -> list[dict[str, Any]]:
    """Fallback lesson extractor when OmniRoute is unavailable."""
    lessons: list[dict[str, Any]] = []
    markers = (
        "root cause",
        "fixed by",
        "workaround",
        "lesson",
        "ursache",
        "lösung",
        "wichtig",
    )
    for idx, turn in enumerate(turns[-5:]):
        resp = turn.get("response") or ""
        if len(resp) < 80:
            continue
        low = resp.lower()
        if any(m in low for m in markers):
            snippet = resp[:900].strip()
            title = turn["prompt"].splitlines()[0][:80]
            lessons.append(
                {
                    "chunk_id": make_chunk_id("agy_les", f"{conv_id}:h{idx}:{title}"),
                    "source_type": "agy_lesson",
                    "source_id": conv_id,
                    "title": f"Lesson: {title}",
                    "content": snippet,
                    "metadata": {"conversation_id": conv_id, "extractor": "heuristic"},
                }
            )
    return lessons[:3]


def extract_lessons_with_llm(
    conv_id: str, turns: list[dict[str, Any]], cfg: VectorConfig
) -> list[dict[str, Any]]:
    """Use OmniRoute fast model to distill durable lessons learned from a conversation."""
    if not cfg.learn_lessons or not turns:
        return []
    if not cfg.omniroute_url or not cfg.omniroute_api_key:
        return _heuristic_lessons(conv_id, turns)

    digest_parts: list[str] = []
    for t in turns[-6:]:
        files = sorted(set(t.get("files") or []))[:6]
        f_txt = f"\nFiles: {', '.join(files)}" if files else ""
        digest_parts.append(
            f"USER: {t['prompt'][:400]}\nRESOLUTION: {t['response'][:700]}{f_txt}"
        )
    prompt = (
        "Extract 0 to 3 durable, reusable engineering lessons (root cause, bug->fix pattern, "
        "architectural invariant, or CLI gotcha) from the conversation below. "
        "Skip trivial acknowledgements. Never include secrets, tokens, or personal domains. "
        'Return strict JSON array: [{"title": "...", "lesson": "..."}].\n\n'
        + "\n---\n".join(digest_parts)
    )
    url = f"{cfg.omniroute_url}/chat/completions"
    body = json.dumps(
        {
            "model": "auto/fast",
            "temperature": 0.1,
            "max_tokens": 450,
            "messages": [{"role": "user", "content": prompt}],
        }
    ).encode("utf-8")
    req = urllib.request.Request(
        url,
        data=body,
        headers={
            "Content-Type": "application/json",
            "Authorization": f"Bearer {cfg.omniroute_api_key}",
        },
        method="POST",
    )
    try:
        with urllib.request.urlopen(req, timeout=8.0) as resp:
            data = json.loads(resp.read(100_000).decode("utf-8", errors="replace"))
        content = str(
            (((data.get("choices") or [{}])[0]).get("message") or {}).get("content")
            or ""
        )
        arr_match = re.search(r"\[.*\]", content, re.S)
        if not arr_match:
            return _heuristic_lessons(conv_id, turns)
        items = json.loads(arr_match.group(0))
        if not isinstance(items, list):
            return _heuristic_lessons(conv_id, turns)
        out: list[dict[str, Any]] = []
        for row in items[:3]:
            if not isinstance(row, dict):
                continue
            title = redact_secrets(str(row.get("title") or "").strip())[:100]
            lesson = redact_secrets(str(row.get("lesson") or "").strip())[:1200]
            if len(lesson) < 20:
                continue
            out.append(
                {
                    "chunk_id": make_chunk_id(
                        "agy_les", f"{conv_id}:{title}:{lesson[:80]}"
                    ),
                    "source_type": "agy_lesson",
                    "source_id": conv_id,
                    "title": f"Lesson: {title or 'Pattern'}",
                    "content": lesson,
                    "metadata": {
                        "conversation_id": conv_id,
                        "extractor": "omniroute_fast",
                    },
                }
            )
        return out
    except (urllib.error.URLError, TimeoutError, ValueError, KeyError) as exc:
        log.debug("LLM lesson extraction fallback to heuristic: %s", exc)
        return _heuristic_lessons(conv_id, turns)


def distill_conversation_dir(
    conv_dir: Path,
    cfg: VectorConfig,
    *,
    extract_lessons: bool = True,
) -> tuple[bool, list[dict[str, Any]]]:
    """Distill one brain conversation dir into (is_explicit_user_chat, chunks)."""
    conv_id = conv_dir.name
    transcript = conv_dir / ".system_generated" / "logs" / "transcript.jsonl"
    is_user, turns = parse_transcript_turns(transcript)
    if not is_user:
        return False, []

    chunks: list[dict[str, Any]] = []
    for idx, turn in enumerate(turns[-_MAX_TURNS_PER_CHAT:]):
        if len(turn["prompt"]) < 12 and len(turn["response"]) < 40:
            continue
        uniq_files = sorted(set(turn.get("files") or []))[:12]
        files_block = f"\nModified files: {', '.join(uniq_files)}" if uniq_files else ""
        content = (
            f"User request: {turn['prompt'][:900]}\n"
            f"Resolution: {turn['response'][:1600]}{files_block}"
        ).strip()
        title = turn["prompt"].splitlines()[0][:100]
        chunks.append(
            {
                "chunk_id": make_chunk_id("agy_chat", f"{conv_id}:t{idx}"),
                "source_type": "agy_chat",
                "source_id": conv_id,
                "title": f"Chat: {title}",
                "content": content,
                "metadata": {
                    "conversation_id": conv_id,
                    "turn_index": idx,
                    "created_at": turn.get("created_at", ""),
                    "files": uniq_files,
                },
            }
        )

    for md_path in sorted(conv_dir.glob("*.md")):
        chunks.extend(chunk_markdown_artifact(conv_id, md_path))

    if extract_lessons and cfg.learn_lessons:
        chunks.extend(extract_lessons_with_llm(conv_id, turns, cfg))

    return True, chunks
