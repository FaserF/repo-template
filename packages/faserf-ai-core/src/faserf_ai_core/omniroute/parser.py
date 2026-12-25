"""Robust LLM response parsing helpers aligned with ``omniroute-spec.json``."""

from __future__ import annotations

import json
import re
from collections.abc import Mapping
from typing import Any

_THINK_TAG_RE = re.compile(r"<think\b[^>]*>.*?</think>", re.IGNORECASE | re.DOTALL)
_UNCLOSED_THINK_RE = re.compile(r"<think\b[^>]*>.*$", re.IGNORECASE | re.DOTALL)
_CODE_FENCE_RE = re.compile(r"^\s*```(?:[a-zA-Z0-9_+-]+)?\s*\r?\n?(.*?)\r?\n?```\s*$", re.DOTALL)
_EMBEDDED_FENCE_RE = re.compile(r"```(?:json|[a-zA-Z0-9_+-]+)?\s*\r?\n?(.*?)\r?\n?```", re.IGNORECASE | re.DOTALL)


def strip_think_tags(text: str) -> str:
    """Remove ``<think>...</think>`` reasoning blocks (including unclosed trailing tags)."""
    if not text:
        return ""
    cleaned = _THINK_TAG_RE.sub("", text)
    cleaned = _UNCLOSED_THINK_RE.sub("", cleaned)
    return cleaned.strip()


def strip_code_fences(text: str) -> str:
    """Unwrap surrounding markdown code fences if present."""
    if not text:
        return ""
    stripped = text.strip()
    match = _CODE_FENCE_RE.match(stripped)
    if match:
        return match.group(1).strip()
    embedded = _EMBEDDED_FENCE_RE.search(stripped)
    if embedded:
        return embedded.group(1).strip()
    return stripped


def extract_balanced_json(text: str) -> str | None:
    """Extract the first balanced JSON object (``{...}``) or array (``[...]``) from text."""
    if not text:
        return None
    cleaned = strip_code_fences(strip_think_tags(text))
    start_idx = -1
    open_ch = ""
    close_ch = ""
    for i, ch in enumerate(cleaned):
        if ch == "{":
            start_idx, open_ch, close_ch = i, "{", "}"
            break
        if ch == "[":
            start_idx, open_ch, close_ch = i, "[", "]"
            break
    if start_idx == -1:
        return None

    depth = 0
    in_string = False
    escaped = False
    for i in range(start_idx, len(cleaned)):
        ch = cleaned[i]
        if in_string:
            if escaped:
                escaped = False
            elif ch == "\\":
                escaped = True
            elif ch == '"':
                in_string = False
            continue
        if ch == '"':
            in_string = True
        elif ch == open_ch:
            depth += 1
        elif ch == close_ch:
            depth -= 1
            if depth == 0:
                return cleaned[start_idx : i + 1]
    return None


def parse_llm_json(text: str, *, default: Any = None) -> Any:
    """Strip think tags and markdown fences, then parse JSON (falling back to balanced scan)."""
    if not text:
        return default
    cleaned = strip_code_fences(strip_think_tags(text))
    if not cleaned:
        return default
    try:
        return json.loads(cleaned)
    except json.JSONDecodeError:
        extracted = extract_balanced_json(cleaned)
        if extracted is None:
            return default
        try:
            return json.loads(extracted)
        except json.JSONDecodeError:
            return default


def _flatten_content_parts(value: Any) -> str:
    if isinstance(value, str):
        return value
    if isinstance(value, list):
        parts: list[str] = []
        for item in value:
            if isinstance(item, str):
                parts.append(item)
            elif isinstance(item, Mapping):
                text = item.get("text")
                if isinstance(text, str):
                    parts.append(text)
        return "".join(parts)
    return ""


def extract_choice_content(payload: Mapping[str, Any]) -> str:
    """Extract assistant text from OpenAI/OmniRoute chat or legacy completion payloads.

    Handles string ``message.content``, multimodal list parts, fallback
    ``message.reasoning_content``, and legacy ``choices[0].text``.
    """
    choices = payload.get("choices")
    if not isinstance(choices, list) or not choices:
        return ""
    first = choices[0]
    if not isinstance(first, Mapping):
        return ""
    message = first.get("message")
    if isinstance(message, Mapping):
        content = _flatten_content_parts(message.get("content"))
        if content.strip():
            return content
        reasoning = _flatten_content_parts(message.get("reasoning_content"))
        if reasoning.strip():
            return reasoning
    legacy_text = first.get("text")
    if isinstance(legacy_text, str):
        return legacy_text
    return ""
