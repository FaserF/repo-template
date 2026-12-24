#!/usr/bin/env python3
"""Antigravity PreInvocation hook: Turn-0 Vector-First auto-context injection."""

from __future__ import annotations

import json
import os
import re
import sys
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
from vector_client import hybrid_search, load_config  # noqa: E402

_TRIVIAL_RE = re.compile(
    r"^(?:/(?:toggle|status|reload|debug|compact|fleet|help|clear)\b|"
    r"(?:yes|no|ok|okay|ja|nein|weiter|proceed|continue|approved?|lgtm|thanks?|danke|done)[\s!.?]*$|"
    r"git\s+(?:status|diff|log|branch)\b)",
    re.I,
)
_USER_REQ_RE = re.compile(r"<USER_REQUEST>\s*(.*?)\s*</USER_REQUEST>", re.S)
_MIN_SCORE = 0.52
_MAX_INJECT_CHARS = 2200
_MIN_PROMPT_LEN = 18


def _extract_latest_user_prompt(payload: dict) -> str:
    direct = str(payload.get("lastUserInput") or "").strip()
    if direct:
        m = _USER_REQ_RE.search(direct)
        return (m.group(1) if m else direct).strip()
    tp = str(payload.get("transcriptPath") or "").strip()
    if not tp or not os.path.isfile(tp):
        return ""
    try:
        with open(tp, encoding="utf-8", errors="replace") as fh:
            for line in reversed(fh.readlines()[-80:]):
                if "USER_INPUT" not in line:
                    continue
                obj = json.loads(line)
                if obj.get("type") == "USER_INPUT":
                    c = str(obj.get("content") or "")
                    m = _USER_REQ_RE.search(c)
                    return (m.group(1) if m else c).strip()
    except (OSError, ValueError):
        return ""
    return ""


def should_skip_prompt(prompt: str) -> bool:
    """Return True for trivial/short/slash prompts that should bypass vector lookup."""
    clean = (prompt or "").strip()
    if len(clean) < _MIN_PROMPT_LEN:
        return True
    return bool(_TRIVIAL_RE.match(clean))


def _keywords(text: str) -> set[str]:
    return set(re.findall(r"[a-zA-Z0-9äöüÄÖÜß_-]{4,}", text.lower()))


def _is_topic_shift(prev_prompt: str, curr_prompt: str) -> bool:
    if not prev_prompt:
        return True
    old_kw = _keywords(prev_prompt)
    new_kw = _keywords(curr_prompt)
    if not new_kw or not old_kw:
        return True
    overlap = len(old_kw & new_kw) / max(1, min(len(old_kw), len(new_kw)))
    return overlap < 0.35


def _state_path(payload: dict) -> Path | None:
    art = str(payload.get("artifactDirectoryPath") or "").strip()
    if not art:
        return None
    p = Path(art) / "scratch" / ".vector_hook_state.json"
    p.parent.mkdir(parents=True, exist_ok=True)
    return p


def _load_state(path: Path | None) -> dict:
    if path is None or not path.is_file():
        return {}
    try:
        data = json.loads(path.read_text(encoding="utf-8"))
        return data if isinstance(data, dict) else {}
    except (OSError, ValueError):
        return {}


def _save_state(path: Path | None, state: dict) -> None:
    if path is None:
        return
    try:
        path.write_text(json.dumps(state, ensure_ascii=False), encoding="utf-8")
    except OSError:
        pass


def main() -> int:
    try:
        raw = sys.stdin.read()
        payload = json.loads(raw) if raw.strip() else {}
    except (OSError, ValueError):
        print('{"terminationBehavior": ""}')
        return 0

    if not isinstance(payload, dict) or int(payload.get("invocationNum", 0)) != 0:
        print('{"terminationBehavior": ""}')
        return 0

    cfg = load_config()
    if not cfg.query_enabled or not cfg.is_db_configured:
        print('{"terminationBehavior": ""}')
        return 0

    prompt = _extract_latest_user_prompt(payload)
    if should_skip_prompt(prompt):
        print('{"terminationBehavior": ""}')
        return 0

    conv_id = str(payload.get("conversationId") or "default")
    st_path = _state_path(payload)
    state = _load_state(st_path)
    conv_state = state.get(conv_id) if isinstance(state.get(conv_id), dict) else {}
    prev_prompt = str(conv_state.get("last_prompt") or "")

    if not _is_topic_shift(prev_prompt, prompt):
        print('{"terminationBehavior": ""}')
        return 0

    hits = hybrid_search(prompt, cfg, limit=4, timeout=0.85)
    good = [h for h in hits if float(h.get("score") or 0.0) >= _MIN_SCORE]
    conv_state.update(
        {
            "last_prompt": prompt[:500],
            "blind_reads": 0,
            "vector_searched": bool(good),
            "nudged": False,
        }
    )
    state[conv_id] = conv_state
    _save_state(st_path, state)

    if not good:
        print('{"terminationBehavior": ""}')
        return 0

    lines = ["<VECTOR_MEMORY_CONTEXT source=\"pgvector\">"]
    total = len(lines[0])
    for idx, hit in enumerate(good, 1):
        snippet = " ".join(str(hit.get("content") or "").split())[:520]
        entry = f"{idx}. [{hit['source_type']}] (score={hit['score']:.2f}) {hit['title']}: {snippet}"
        if total + len(entry) > _MAX_INJECT_CHARS:
            break
        lines.append(entry)
        total += len(entry)
    lines.append(
        "Use these prior facts/paths first to save tokens. Run `agy-vector-query` only if deeper detail is needed."
    )
    lines.append("</VECTOR_MEMORY_CONTEXT>")

    result = {
        "injectSteps": [{"systemMessage": {"systemMessage": "\n".join(lines)}}],
        "terminationBehavior": "",
    }
    print(json.dumps(result, ensure_ascii=False))
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
