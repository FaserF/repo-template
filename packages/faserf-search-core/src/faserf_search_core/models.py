# SPDX-License-Identifier: MIT
"""Contract constants & normalization helpers matching contracts/universal-search-v1.json."""

from __future__ import annotations

import math
import re
from datetime import datetime

APP_ONLY_MAX_LENGTH = 2
FULL_LOCAL_MIN_LENGTH = 3
EXTERNAL_MIN_LENGTH = 4
EXPLICIT_EXTERNAL_MIN_LENGTH = 2
MAX_VISIBLE_SECTIONS = 4
DEFAULT_SECTION_CAP = 4
APPS_SECTION_CAP = 8
MAX_RECENTS = 12
VECTOR_DIM = 384
MAX_RECORDS = 240

ALLOWED_CONTEXTS = frozenset({"home", "transit", "car", "work", "away", "vacation"})
ALLOWED_EVENT_TYPES = frozenset({"select", "skip"})
_SAFE_SLUG_RE = re.compile(r"[^a-zA-Z0-9_.:-]+")
_WS_RE = re.compile(r"\s+")


def clean_slug(raw: str, fallback: str = "default") -> str:
    return _SAFE_SLUG_RE.sub("_", str(raw or "").strip().lower()).strip("_")[:64] or fallback


def normalize_prefix(raw: str) -> str:
    return str(raw or "").strip().lower()[:12]


def normalize_exact_query(raw: str) -> str:
    return _WS_RE.sub(" ", str(raw or "").strip().lower())[:48]


def bucket_from_hour(hour: int) -> str:
    if 5 <= hour <= 10:
        return "MORNING"
    if 11 <= hour <= 16:
        return "DAY"
    if 17 <= hour <= 22:
        return "EVENING"
    return "NIGHT"


def day_type_bucket(raw: str | None = None) -> str:
    val = str(raw or "").strip().upper()
    if val in ("WEEKDAY", "WEEKEND"):
        return val
    return "WEEKEND" if datetime.now().weekday() >= 5 else "WEEKDAY"


def l2_normalize(vec: list[float]) -> list[float]:
    norm_sq = sum(x * x for x in vec)
    if norm_sq <= 1e-12:
        return vec
    inv = 1.0 / math.sqrt(norm_sq)
    return [round(x * inv, 6) for x in vec]


def ema_update_vector(current: list[float] | None, q_vec: list[float], lr: float = 0.30) -> list[float]:
    if not current or len(current) != len(q_vec):
        return l2_normalize(list(q_vec))
    keep = 1.0 - max(0.05, min(1.0, lr))
    return l2_normalize([(c * keep) + (v * lr) for c, v in zip(current, q_vec, strict=False)])


def cosine(a: list[float] | None, b: list[float] | None) -> float:
    if not a or not b or len(a) != len(b):
        return 0.0
    dot = sum(x * y for x, y in zip(a, b, strict=False))
    na = math.sqrt(sum(x * x for x in a))
    nb = math.sqrt(sum(y * y for y in b))
    if na <= 1e-12 or nb <= 1e-12:
        return 0.0
    return max(0.0, min(1.0, dot / (na * nb)))
