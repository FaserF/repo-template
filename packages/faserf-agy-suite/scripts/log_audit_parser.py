"""Log line classification, format detection, signature normalization & secret scanning."""

from __future__ import annotations

import hashlib
import json
import re

_ERROR_RE = re.compile(
    r"\b(?:ERROR|CRITICAL|FATAL|ERR|Unhandled exception|Traceback \(most recent call last\)|Exception:|System\.[A-Za-z.]+Exception)\b",
    re.IGNORECASE,
)
_WARN_RE = re.compile(r"\b(?:WARNING|WARN|DeprecationWarning)\b", re.IGNORECASE)
_SECRET_LEAK_RE = re.compile(
    r"(?:ghp_[A-Za-z0-9]{20,}|gho_[A-Za-z0-9]{20,}|sk-[A-Za-z0-9]{20,}|Bearer\s+[A-Za-z0-9._\-]{24,}|password\s*[:=]\s*['\"]?[^'\"\s]{8,}|[?&](?:token|api[_-]?key|apikey|access[_-]?token|secret)=(?!\[REDACTED\])[A-Za-z0-9._\-]{16,})",
    re.IGNORECASE,
)
_EXPLICIT_LEVEL_RE = re.compile(
    r"^(?:\[\d{4}-\d{2}-\d{2}[^\]]*\]|\d{4}-\d{2}-\d{2}[T\s]\d{2}:\d{2}:\d{2}(?:[.,]\d+)?(?:Z|[+-]\d{2}:?\d{2})?)\s+(?:\[(DEBUG|INFO|WARNING|WARN|ERROR|CRITICAL|FATAL|INF|WRN|ERR|FTL|DBG|VRB)\]|(DEBUG|INFO|WARNING|WARN|ERROR|CRITICAL|FATAL)\b)",
    re.IGNORECASE,
)
_TS_ISO_RE = re.compile(r"\b\d{4}-\d{2}-\d{2}[T\s]\d{2}:\d{2}:\d{2}(?:[.,]\d+)?(?:Z|[+-]\d{2}:?\d{2})?\b")
_TS_SYSLOG_RE = re.compile(r"^[A-Z][a-z]{2}\s+\d{1,2}\s+\d{2}:\d{2}:\d{2}\b")
_TS_HA_RE = re.compile(
    r"^\d{4}-\d{2}-\d{2}\s+\d{2}:\d{2}:\d{2}(?:\.\d+)?(?:Z|[+-]\d{2}:?\d{2})?\s+(?:DEBUG|INFO|WARNING|ERROR|CRITICAL)\b"
)
_TS_SERILOG_RE = re.compile(r"^\[?\d{2}:\d{2}:\d{2}\]?\s*\[(?:INF|WRN|ERR|FTL|DBG|VRB)\]")
_SYNTHETIC_HEADER_RE = re.compile(r"^(?:===\s+\S+\s+===|\[(?:supervisor|dns)\])$")
_UUID_RE = re.compile(r"\b[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}\b", re.IGNORECASE)
_HEX_RE = re.compile(r"\b0x[0-9a-f]+\b", re.IGNORECASE)
_BARE_HEX_RE = re.compile(r"\b[0-9a-f]{12,32}\b", re.IGNORECASE)
_NUM_RE = re.compile(r"\b\d{2,}\b")

_LVL_MAP = {
    "error": "error",
    "err": "error",
    "critical": "error",
    "fatal": "error",
    "ftl": "error",
    "warning": "warning",
    "warn": "warning",
    "wrn": "warning",
    "info": "info",
    "inf": "info",
    "debug": "info",
    "dbg": "info",
    "trace": "info",
    "vrb": "info",
}


def _normalize_signature(line: str) -> str:
    txt = _TS_ISO_RE.sub("<TS>", line)
    txt = _UUID_RE.sub("<UUID>", txt)
    txt = _HEX_RE.sub("<HEX>", txt)
    txt = _BARE_HEX_RE.sub("<HEX>", txt)
    txt = _NUM_RE.sub("<N>", txt)
    return re.sub(r"\s+", " ", txt).strip()[:220]


def _fingerprint(area: str, source_id: str, kind: str, sig: str) -> str:
    digest = hashlib.sha256(f"{area}|{source_id}|{kind}|{sig}".encode("utf-8", errors="replace")).hexdigest()
    return digest[:12]


def _is_synthetic_header(line: str) -> bool:
    return bool(_SYNTHETIC_HEADER_RE.match(line.strip()))


def _detect_format(lines: list[str]) -> str:
    sample = [ln for ln in lines if not _is_synthetic_header(ln)][:40]
    if not sample:
        return "empty"
    counts = {"json": 0, "ha": 0, "serilog": 0, "syslog": 0, "iso": 0, "plain": 0}
    for ln in sample:
        s = ln.strip()
        if s.startswith("{") and s.endswith("}"):
            try:
                json.loads(s)
                counts["json"] += 1
                continue
            except json.JSONDecodeError:
                counts["plain"] += 1
                continue
        if _TS_HA_RE.search(s):
            counts["ha"] += 1
        elif _TS_SERILOG_RE.search(s):
            counts["serilog"] += 1
        elif _TS_SYSLOG_RE.search(s):
            counts["syslog"] += 1
        elif _TS_ISO_RE.search(s):
            counts["iso"] += 1
        else:
            counts["plain"] += 1
    structured = {k: v for k, v in counts.items() if k != "plain"}
    best_k, best_v = max(structured.items(), key=lambda item: item[1])
    return best_k if best_v > 0 and best_v >= max(1, counts["plain"] // 2) else "plain"


def _compile_ignores(global_patterns: list[str], area_patterns: list[str]) -> list[re.Pattern[str]]:
    out: list[re.Pattern[str]] = []
    for raw in (*global_patterns, *area_patterns):
        if not (pat := str(raw or "").strip()):
            continue
        try:
            out.append(re.compile(pat, re.IGNORECASE))
        except re.error:
            out.append(re.compile(re.escape(pat), re.IGNORECASE))
    return out


def _classify_json_level(raw_level: object) -> str | None:
    if isinstance(raw_level, bool) or raw_level is None:
        return None
    if isinstance(raw_level, (int, float)):
        if raw_level >= 50:
            return "error"
        if raw_level >= 40:
            return "warning"
        return "info"
    text = str(raw_level).strip().lower()
    if text.isdigit():
        return _classify_json_level(int(text))
    return _LVL_MAP.get(text)


def _classify_line_level(line: str) -> str:
    s = line.strip()
    if s.startswith("{") and s.endswith("}"):
        try:
            lvl = _classify_json_level(json.loads(s).get("level"))
            if lvl:
                return lvl
        except json.JSONDecodeError:
            return "info"
    if (m := _EXPLICIT_LEVEL_RE.search(s)):
        token = (m.group(1) or m.group(2) or "").lower()
        lvl = _LVL_MAP.get(token, "info")
        if lvl != "info" or ("Traceback (most recent call last)" not in s and "Unhandled exception" not in s):
            return lvl
    return "error" if _ERROR_RE.search(line) else ("warning" if _WARN_RE.search(line) else "info")
