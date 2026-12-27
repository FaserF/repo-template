#!/usr/bin/env python3
"""Rule definitions and path classifiers for scripts/check_docs_quality.py."""

from __future__ import annotations

import re

__version__ = "12.0.4"

SKIP_DIR_NAMES: frozenset[str] = frozenset(
    {
        ".git",
        "node_modules",
        "vendor",
        ".venv",
        "venv",
        "build",
        "dist",
        ".faserf-swarm",
        "__pycache__",
        "skills.disabled",
        ".pytest_cache",
        ".ruff_cache",
    }
)

SKIP_FILENAMES: frozenset[str] = frozenset(
    {
        "CHANGELOG.md",
        "THIRD_PARTY_NOTICES.md",
        "AGENTS.md",
        "CLAUDE.md",
        "SKILL.md",
        "LICENSE.md",
    }
)

SKIP_PATH_PREFIXES: tuple[str, ...] = (
    ".github/ISSUE_TEMPLATE/",
    ".github/PULL_REQUEST_TEMPLATE/",
    "docs/adr/",
    "docs/bdr/",
    "docs/de/",
)

# Leading emoji check for README.md H2 headings (allows standard symbols/pictographs)
HEADING_EMOJI_RE = re.compile(
    r"^[\U0001F300-\U0001FAFF\U00002600-\U000027BF\U00002300-\U000023FF\U0001F1E6-\U0001F1FF]"
)

# Unmistakable German headings/words in public English documentation
GERMAN_WORD_RE = re.compile(
    r"\b(?:Übersicht|Einrichtung|Voraussetzungen|Konfiguration|Fehlerbehebung|"
    r"Anleitung|Beispiele|Hinweis|Warnung|Unterstützung|Schnellstart|"
    r"Funktionen|Verwendung|Änderungen)\b"
)

GERMAN_STOPWORDS: frozenset[str] = frozenset(
    {
        "und",
        "oder",
        "für",
        "mit",
        "nicht",
        "keine",
        "kein",
        "wird",
        "werden",
        "kann",
        "können",
        "über",
        "zum",
        "zur",
        "diese",
        "dieser",
        "dieses",
        "bitte",
        "auch",
        "aber",
        "wenn",
        "weil",
        "sind",
        "einen",
        "einem",
        "einer",
    }
)

# Meta, defensive, or capture-process disclaimers unsuitable for public docs
META_DISCLAIMER_PATTERNS: tuple[tuple[str, re.Pattern[str]], ...] = (
    (
        "meta screenshot disclaimer ('sanitized capture')",
        re.compile(r"\bsanitized\s+captures?\b", re.IGNORECASE),
    ),
    (
        "meta privacy disclaimer ('zero personal data')",
        re.compile(r"\bzero\s+personal\s+data\b", re.IGNORECASE),
    ),
    (
        "meta state disclaimer ('unconfigured state')",
        re.compile(r"\bunconfigured\s+state\b", re.IGNORECASE),
    ),
    (
        "meta capture disclaimer ('dark/light demo data')",
        re.compile(r"\b(?:dark|light)\s+demo\s+data\b", re.IGNORECASE),
    ),
    (
        "meta capture process ('captures via ADB')",
        re.compile(r"\bcaptures?\s+via\s+adb\b", re.IGNORECASE),
    ),
    (
        "informal label ('Friend Quickstart')",
        re.compile(r"\bfriend\s+quickstart\b", re.IGNORECASE),
    ),
    (
        "defensive disclaimer ('zero hardcoded personal...')",
        re.compile(r"\bzero\s+hardcoded\s+(?:personal|secrets|endpoints|hosts)\b", re.IGNORECASE),
    ),
    (
        "defensive disclaimer ('no personal endpoints required')",
        re.compile(r"\bno\s+personal\s+endpoints\s+required\b", re.IGNORECASE),
    ),
    (
        "meta capture disclaimer ('privacy-safe ... screenshot')",
        re.compile(r"\bprivacy-safe\s+[^\n]{0,30}screenshot", re.IGNORECASE),
    ),
    (
        "auto-generator boilerplate ('Detected API Endpoints / CLI Flags')",
        re.compile(r"\bdetected\s+(?:api\s+endpoints|cli\s+flags)\b", re.IGNORECASE),
    ),
    (
        "auto-generator boilerplate ('Automatic FaserF Ecosystem Connectors')",
        re.compile(r"\bautomatic\s+faserf\s+ecosystem\s+connectors\b", re.IGNORECASE),
    ),
    (
        "raw screen resolution spec in prose/caption",
        re.compile(r"\(\d{3,4}[×x]\d{3,4}\b"),
    ),
)

# Exaggerated marketing hype banned across all public docs
HYPE_ALL_PATTERNS: tuple[tuple[str, re.Pattern[str]], ...] = (
    ("hype term ('super-app')", re.compile(r"\bsuper-app\b", re.IGNORECASE)),
    ("hype term ('mini-os')", re.compile(r"\bmini-os\b", re.IGNORECASE)),
    ("hype term ('100% native')", re.compile(r"\b100%\s+native\b", re.IGNORECASE)),
    ("hype claim ('everything at home')", re.compile(r"\beverything\s+at\s+home\b", re.IGNORECASE)),
    ("hype term ('military-grade')", re.compile(r"\bmilitary-grade\b", re.IGNORECASE)),
    ("hype term ('world-class')", re.compile(r"\bworld-class\b", re.IGNORECASE)),
    ("hype term ('revolutionary')", re.compile(r"\brevolutionary\b", re.IGNORECASE)),
    ("hype term ('next-gen')", re.compile(r"\bnext-gen\b", re.IGNORECASE)),
    ("hype term ('game-changing')", re.compile(r"\bgame-changing\b", re.IGNORECASE)),
    ("hype term ('blazing fast')", re.compile(r"\bblazing(?:ly)?\s+fast\b", re.IGNORECASE)),
    ("hype term ('unrivaled')", re.compile(r"\bunrivaled\b", re.IGNORECASE)),
    ("hype term ('best-in-class')", re.compile(r"\bbest-in-class\b", re.IGNORECASE)),
    ("hype term ('zero-compromise')", re.compile(r"\bzero-compromise\b", re.IGNORECASE)),
)

# Milder hype disallowed in user-facing intro/overview docs (README.md, docs/index.md)
HYPE_USER_INTRO_PATTERNS: tuple[tuple[str, re.Pattern[str]], ...] = (
    ("hype term in user intro ('flagship')", re.compile(r"\bflagship\b", re.IGNORECASE)),
    ("hype term in user intro ('effortless')", re.compile(r"\beffortless\b", re.IGNORECASE)),
    (
        "hype term in user intro ('production-ready')",
        re.compile(r"\bproduction-ready\b", re.IGNORECASE),
    ),
)

# Volatile/hardcoded facts disallowed in user-facing intro text
INTRO_VOLATILE_PATTERNS: tuple[tuple[str, re.Pattern[str]], ...] = (
    (
        "hardcoded JSON schema version in intro ('schema_version')",
        re.compile(r"\bschema_version\b", re.IGNORECASE),
    ),
    (
        "hardcoded fleet standard version in intro ('vNN Fleet Standard')",
        re.compile(r"\bv1[0-9]\s+Fleet\s+Standard\b", re.IGNORECASE),
    ),
    (
        "hardcoded release version in intro prose",
        re.compile(r"\(`?v\d+\.\d+\.\d+(?:[-.\w]*)?`?\)"),
    ),
    (
        "hardcoded item count in intro prose",
        re.compile(
            r"\b\d{2,}\s+(?:official\s+)?(?:modular\s+)?(?:built-in\s+)?"
            r"(?:plugins|virtual\s+apps|modules|packages|workflows|shaders|games)\b",
            re.IGNORECASE,
        ),
    ),
)

# Developer/bot/implementation jargon disallowed in user-facing README.md
USER_TECH_JARGON_PATTERNS: tuple[tuple[str, re.Pattern[str]], ...] = (
    (
        "bot commands belong in CONTRIBUTING.md, not README.md",
        re.compile(r"^##\s+(?:🤖\s*)?Autonomous Agent Commands\b", re.IGNORECASE),
    ),
    (
        "bot mention belongs in CONTRIBUTING.md, not README.md",
        re.compile(r"@faserf-hermes-agent\b", re.IGNORECASE),
    ),
    (
        "internal Android receiver name in README.md",
        re.compile(r"\bFaserfConfigReceiver\b"),
    ),
    (
        "internal rule label in README.md",
        re.compile(r"\bSafety Rule 1\b", re.IGNORECASE),
    ),
    (
        "internal implementation identifier in README.md",
        re.compile(r"\b(?:gateway\.py|media_hub|hermes_hub|node:vm|Mozilla Rhino \d)\b"),
    ),
)

# Forbidden or broken badge URL patterns
BADGE_FORBIDDEN_PATTERNS: tuple[tuple[str, re.Pattern[str]], ...] = (
    (
        "retired capsule-render banner",
        re.compile(r"capsule-render\.vercel\.app", re.IGNORECASE),
    ),
    (
        "internal framework docs badge (use docs-Documentation)",
        re.compile(r"img\.shields\.io/badge/docs-(?:Astro_7_Flagship|Astro_Starlight|v\d+_Ready)", re.IGNORECASE),
    ),
    (
        "internal template/bot badge",
        re.compile(r"img\.shields\.io/badge/(?:template-v\d+_Fleet_Standard|managed_by-Hermes_Fleet_AI)", re.IGNORECASE),
    ),
    (
        "static version badge (use dynamic github/v/release badge)",
        re.compile(r"img\.shields\.io/badge/version-", re.IGNORECASE),
    ),
    (
        "unencoded parentheses inside shields.io badge URL",
        re.compile(r"img\.shields\.io/[^\s)\]]*\([^)\s]*\)"),
    ),
    (
        "invalid docs badge pointing to faserf-hermes-agent app",
        re.compile(r"docs-[^\)\s]+.*github\.com/apps/faserf-hermes-agent", re.IGNORECASE),
    ),
)


def classify_doc_tier(rel_path: str) -> str:
    """Return 'user' for README.md / docs/index.md, else 'tech'."""
    norm = rel_path.replace("\\", "/").lstrip("./")
    if norm in ("README.md", "docs/index.md"):
        return "user"
    return "tech"


def should_skip_rel_path(rel_path: str) -> bool:
    """Return True for generated/vendored/excluded markdown paths."""
    norm = rel_path.replace("\\", "/").lstrip("./")
    parts = norm.split("/")
    if any(p in SKIP_DIR_NAMES for p in parts[:-1]):
        return True
    if parts[-1] in SKIP_FILENAMES:
        return True
    return any(norm.startswith(prefix) for prefix in SKIP_PATH_PREFIXES)


__all__ = [
    "BADGE_FORBIDDEN_PATTERNS",
    "GERMAN_STOPWORDS",
    "GERMAN_WORD_RE",
    "HEADING_EMOJI_RE",
    "HYPE_ALL_PATTERNS",
    "HYPE_USER_INTRO_PATTERNS",
    "INTRO_VOLATILE_PATTERNS",
    "META_DISCLAIMER_PATTERNS",
    "SKIP_DIR_NAMES",
    "SKIP_FILENAMES",
    "SKIP_PATH_PREFIXES",
    "USER_TECH_JARGON_PATTERNS",
    "classify_doc_tier",
    "should_skip_rel_path",
]
