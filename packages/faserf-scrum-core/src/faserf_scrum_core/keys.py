"""Repo-prefixed Jira-style internal Scrum issue key helpers (e.g. CEV-42, SEN-12)."""

from __future__ import annotations

import re

DEFAULT_REPO_PREFIXES: dict[str, str] = {
    "faserf/cevlon": "CEV",
    "faserf/smarthome-launcher": "CEV",
    "faserf/ha-cevlon": "CEV",
    "faserf/ha-sentinel": "SEN",
    "faserf/repo-template": "TPL",
    "faserf/hassio-addons": "ADD",
    "faserf/ha-agy-headless": "AGY",
    "faserf/nexscore": "NEX",
    "faserf/shielddns": "SHD",
    "faserf/aegisbot": "AEG",
    "faserf/jellyfin-streamhub": "JSH",
    "faserf/jellyfin-plugin-issue-reporter": "JIR",
}

BLOCKED_PREFIXES: frozenset[str] = frozenset(
    {
        "UTF",
        "ISO",
        "SHA",
        "MD",
        "HTTP",
        "HTTPS",
        "TLS",
        "SSL",
        "AES",
        "RSA",
        "CVE",
        "CWE",
        "RFC",
        "PEP",
        "PSR",
        "IEEE",
        "HDMI",
        "USB",
        "API",
        "SDK",
        "CPU",
        "GPU",
        "RAM",
        "SSD",
        "NVME",
        "ARM",
        "WIN",
        "MAC",
        "IOS",
        "PR",
        "GH",
    }
)

__all__ = [
    "BLOCKED_PREFIXES",
    "DEFAULT_REPO_PREFIXES",
    "INTERNAL_KEY_RE",
    "extract_internal_issue_refs",
    "is_valid_internal_key",
    "normalize_repo_slug",
    "resolve_repo_prefix",
    "strip_internal_issue_refs",
]

INTERNAL_KEY_RE = re.compile(r"(?<![A-Za-z0-9#/_-])([A-Z]{2,6}-\d+)(?![A-Za-z0-9_-])")
_KEY_LIST_SEP = r"(?:\s*(?:,|&|\band\b)\s*[A-Z]{2,6}-\d+)*"
_FIX_MULTI_RE = re.compile(
    rf"\b(?:fix(?:e[sd])?|close[sd]?|resolve[sd]?)\s*:?\s+([A-Z]{{2,6}}-\d+{_KEY_LIST_SEP})",
    re.IGNORECASE,
)
_REF_MULTI_RE = re.compile(
    rf"\b(?:refs?|see|part\s+of|relates?\s+to|related\s+to)\s*:?\s+([A-Z]{{2,6}}-\d+{_KEY_LIST_SEP})",
    re.IGNORECASE,
)
_PAREN_FIX_RE = re.compile(
    rf"\s*\(\s*(?:fix(?:e[sd])?|close[sd]?|resolve[sd]?|refs?|see|part\s+of|relates?\s+to|related\s+to)\s*:?\s+[A-Z]{{2,6}}-\d+{_KEY_LIST_SEP}\s*\)",
    re.IGNORECASE,
)
_BRACKET_KEY_RE = re.compile(r"\s*\[\s*([A-Z]{2,6}-\d+)\s*\]")
_INLINE_KEYWORD_RE = re.compile(
    rf"(?:^|\s)(?:fix(?:e[sd])?|close[sd]?|resolve[sd]?|refs?|see|part\s+of|relates?\s+to|related\s+to)\s*:?\s+([A-Z]{{2,6}}-\d+{_KEY_LIST_SEP})(?=\s|$|[,.;:])",
    re.IGNORECASE,
)


def normalize_repo_slug(repo: str) -> str:
    """Normalize repo slug (URL or owner/name) to lowercase `owner/name`."""
    raw = str(repo or "").strip()
    if not raw:
        return ""
    raw = re.sub(r"^https?://github\.com/", "", raw, flags=re.IGNORECASE)
    raw = raw.removesuffix(".git").strip("/")
    return raw.lower()


def _is_allowed_prefix(prefix: str, valid_prefixes: set[str] | None = None) -> bool:
    up = prefix.upper()
    if up in BLOCKED_PREFIXES:
        return False
    if valid_prefixes is not None:
        return up in {p.upper() for p in valid_prefixes}
    return True


def is_valid_internal_key(key: str, valid_prefixes: set[str] | None = None) -> bool:
    """Return True when `key` matches PREFIX-NUMBER and avoids blocked prefixes."""
    raw = str(key or "").strip()
    m = re.fullmatch(r"([A-Z]{2,6})-(\d+)", raw)
    if not m:
        return False
    if int(m.group(2)) <= 0:
        return False
    return _is_allowed_prefix(m.group(1), valid_prefixes)


def resolve_repo_prefix(
    repo_full_name: str,
    custom_map: dict[str, str] | None = None,
) -> str:
    """Resolve canonical 2-6 uppercase letter prefix for a repository."""
    slug = normalize_repo_slug(repo_full_name)
    merged: dict[str, str] = {k.lower(): v.upper() for k, v in DEFAULT_REPO_PREFIXES.items()}
    if custom_map:
        for k, v in custom_map.items():
            norm_k = normalize_repo_slug(k) or k.strip().lower()
            norm_v = re.sub(r"[^A-Za-z]", "", str(v or "")).upper()[:6]
            if norm_k and 2 <= len(norm_v) <= 6 and norm_v not in BLOCKED_PREFIXES:
                merged[norm_k] = norm_v

    if slug in merged:
        return merged[slug]
    short = slug.split("/")[-1] if "/" in slug else slug
    if short in merged:
        return merged[short]

    # Deterministic fallback from repo short name (3-4 uppercase letters)
    parts = [p for p in re.split(r"[^A-Za-z0-9]+", short) if p]
    stripped_parts = [p for p in parts if p.lower() not in {"ha", "home", "assistant", "plugin", "addon", "app"}]
    chosen = stripped_parts if stripped_parts else parts
    if not chosen:
        return "SCR"
    if len(chosen) == 1:
        letters = re.sub(r"[^A-Za-z]", "", chosen[0]).upper()
        cand = letters[:3] if len(letters) >= 3 else (letters + "X")[:3]
    else:
        initials = "".join(re.sub(r"[^A-Za-z]", "", p)[:1] for p in chosen).upper()
        if len(initials) >= 3:
            cand = initials[:4]
        else:
            first_rest = re.sub(r"[^A-Za-z]", "", chosen[-1]).upper()
            cand = (initials + first_rest[1:])[:3]
    cand = re.sub(r"[^A-Z]", "", cand)[:4] or "SCR"
    if len(cand) < 2:
        cand = (cand + "SC")[:3]
    if cand in BLOCKED_PREFIXES:
        cand = (cand[:2] + "X")[:3]
    return cand


def extract_internal_issue_refs(
    text: str,
    valid_prefixes: set[str] | None = None,
) -> dict[str, list[str]]:
    """Extract internal Scrum issue keys separated into fixes, refs, and all."""
    blob = str(text or "")
    fixes: list[str] = []
    refs: list[str] = []
    all_keys: list[str] = []

    def _add(target: list[str], key: str) -> None:
        if is_valid_internal_key(key, valid_prefixes):
            if key not in target:
                target.append(key)
            if key not in all_keys:
                all_keys.append(key)

    # Multi-key lists like "Fixes CEV-1, CEV-2 and SEN-3"
    for m in _FIX_MULTI_RE.finditer(blob):
        for k in re.findall(r"[A-Z]{2,6}-\d+", m.group(1)):
            _add(fixes, k)

    for m in _REF_MULTI_RE.finditer(blob):
        for k in re.findall(r"[A-Z]{2,6}-\d+", m.group(1)):
            if k not in fixes:
                _add(refs, k)

    for m in INTERNAL_KEY_RE.finditer(blob):
        k = m.group(1)
        if k not in fixes and k not in refs:
            _add(refs, k)

    return {"fixes": fixes, "refs": refs, "all": all_keys}


def strip_internal_issue_refs(
    text: str,
    valid_prefixes: set[str] | None = None,
) -> str:
    """Strip internal Scrum keys (and surrounding keyword markers) from public text."""
    out = str(text or "")
    if not out:
        return ""

    def _paren_sub(match: re.Match[str]) -> str:
        keys = re.findall(r"[A-Z]{2,6}-\d+", match.group(0))
        if keys and all(is_valid_internal_key(k, valid_prefixes) for k in keys):
            return ""
        return match.group(0)

    def _bracket_sub(match: re.Match[str]) -> str:
        if is_valid_internal_key(match.group(1), valid_prefixes):
            return ""
        return match.group(0)

    def _inline_sub(match: re.Match[str]) -> str:
        keys = re.findall(r"[A-Z]{2,6}-\d+", match.group(1))
        if keys and all(is_valid_internal_key(k, valid_prefixes) for k in keys):
            return " " if match.group(0).startswith(" ") else ""
        return match.group(0)

    def _standalone_sub(match: re.Match[str]) -> str:
        if is_valid_internal_key(match.group(1), valid_prefixes):
            return ""
        return match.group(0)

    out = _PAREN_FIX_RE.sub(_paren_sub, out)
    out = _BRACKET_KEY_RE.sub(_bracket_sub, out)
    out = _INLINE_KEYWORD_RE.sub(_inline_sub, out)
    out = INTERNAL_KEY_RE.sub(_standalone_sub, out)
    out = re.sub(r"[ \t]{2,}", " ", out)
    out = re.sub(r"\s+([,.;:!?])", r"\1", out)
    out = re.sub(r"(\(\s*\)|\[\s*\])", "", out)
    return out.strip()
