"""Fast Talker-Reasoner classification and speech-text helpers."""

from __future__ import annotations

import re

HEAVY_WORK_RE = re.compile(
    r"\b(?:"
    r"implement(?:ier\w*)?|programmier\w*|refactor\w*|baue?\s+ein\w*|erstell\w*\s+ein\s+(?:pr|pull\s+request|skript|feature|repo)|"
    r"fix(?:e)?\s+(?:den\s+bug|das\s+problem|die\s+ci|den\s+fehler)|"
    r"analysier\w*\s+(?:das\s+repo|alle\s+dateien|die\s+logs)|"
    r"deploy\w*|\s*f[üu]hre?\s+(?:pytest|tests|build)\s+aus|"
    r"recherchier\w*\s+ausf[üu]hrlich|deep\s+research|starte?\s+einen?\s+agent(?:en)?"
    r")\b",
    re.IGNORECASE,
)

_MD_LINK_RE = re.compile(r"\[([^\]]+)\]\([^)]+\)")
_CODE_BLOCK_RE = re.compile(r"```.*?```", re.DOTALL)
_INLINE_MD_RE = re.compile(r"[`*_~#>]+")
_MULTI_SPACE_RE = re.compile(r"\s+")


def classify_needs_background_worker(prompt: str, *, max_inline_chars: int = 220) -> bool:
    """Return True if a spoken prompt should hand off to an asynchronous background worker."""
    text = (prompt or "").strip()
    if len(text) > max_inline_chars:
        return True
    return bool(HEAVY_WORK_RE.search(text))


def sanitize_text_for_speech(text: str, *, max_chars: int = 320) -> str:
    """Strip markdown blocks, links, and formatting symbols for clean TTS playback."""
    cleaned = _CODE_BLOCK_RE.sub(" ", text or "")
    cleaned = _MD_LINK_RE.sub(r"\1", cleaned)
    cleaned = _INLINE_MD_RE.sub(" ", cleaned)
    cleaned = _MULTI_SPACE_RE.sub(" ", cleaned).strip()
    return cleaned[:max_chars]
