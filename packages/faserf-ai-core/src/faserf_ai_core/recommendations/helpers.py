"""Genre normalization, key helpers, anime detection, and quantile math."""

from __future__ import annotations

import re
from collections.abc import Collection, Iterable, Sequence

from .models import DEFAULT_NOISE_GENRES, GENRE_NORMALIZATION, TMDB_GENRE_MAP

_BRACKET_METADATA_RE = re.compile(
    r"\s*\[(tmdbid|tvdbid|imdbid|embymovie|embyseries)-[^\]]+\]",
    re.IGNORECASE,
)
_TRAILING_BRACKET_RE = re.compile(r"\s*\[[^\]]+\]\s*$")
_YEAR_PAREN_RE = re.compile(r"\s*\(\d{4}\)\s*")
_NON_ALNUM_RE = re.compile(r"[^a-z0-9]+")
_FRANCHISE_SUFFIX_RE = re.compile(
    r"\s+(kai|one pace|season\s*\d+|part\s*\d+|movie\s*\d*|0)$",
    re.IGNORECASE,
)

_NOISE_GENRE_SET: frozenset[str] = frozenset(g.lower() for g in DEFAULT_NOISE_GENRES)


def map_tmdb_genre_ids(genre_ids: Collection[int] | None) -> list[str]:
    """Map numeric TMDB genre IDs to deduplicated canonical English names."""
    if not genre_ids:
        return []
    seen: dict[str, None] = {}
    for gid in genre_ids:
        name = TMDB_GENRE_MAP.get(gid)
        if name is not None:
            seen.setdefault(name, None)
    return list(seen.keys())


def expand_canonical_genres(genres: Iterable[str] | None) -> list[str]:
    """Expand German and combined TMDB genre labels to canonical English tokens."""
    if genres is None:
        return []
    result: dict[str, None] = {}
    for raw in genres:
        trimmed = raw.strip()
        if not trimmed:
            continue
        mapped = GENRE_NORMALIZATION.get(trimmed.lower())
        if mapped is not None:
            for item in mapped:
                result.setdefault(item, None)
        else:
            result.setdefault(trimmed, None)
    return list(result.keys())


def is_noise_genre(genre: str | None) -> bool:
    return bool(genre and genre.strip().lower() in _NOISE_GENRE_SET)


def has_noise_genre(
    genres: Collection[str] | None,
    excluded_genres: Collection[str] = DEFAULT_NOISE_GENRES,
) -> bool:
    if not genres or not excluded_genres:
        return False
    excluded = {g.strip().lower() for g in excluded_genres if g.strip()}
    if not excluded:
        return False
    if any(g.strip().lower() in excluded for g in genres):
        return True
    return any(g.lower() in excluded for g in expand_canonical_genres(genres))


def has_excluded_tag(
    item_tags: Collection[str] | None,
    excluded_tags: Collection[str] | None,
) -> bool:
    if not item_tags or not excluded_tags:
        return False
    excluded = {t.strip().lower() for t in excluded_tags if t.strip()}
    return bool(excluded and any(t.strip().lower() in excluded for t in item_tags))


def clean_display_title(title: str | None) -> str:
    if not title:
        return ""
    return _BRACKET_METADATA_RE.sub("", title).strip()


def normalize_title_key(title: str | None) -> str:
    if not title or not title.strip():
        return ""
    clean = _YEAR_PAREN_RE.sub("", clean_display_title(title))
    return _NON_ALNUM_RE.sub(" ", clean.lower()).strip()


def strip_franchise_suffix(title: str | None) -> str:
    if not title or not title.strip():
        return ""
    cleaned = _YEAR_PAREN_RE.sub(" ", clean_display_title(title))
    cleaned = _TRAILING_BRACKET_RE.sub("", cleaned).strip()
    colon_idx = cleaned.find(":")
    if colon_idx > 3:
        cleaned = cleaned[:colon_idx].strip()
    dash_idx = cleaned.find(" -")
    if dash_idx > 4:
        cleaned = cleaned[:dash_idx].strip()
    return _FRANCHISE_SUFFIX_RE.sub("", cleaned).strip()


def normalize_franchise_key(title: str | None) -> str:
    return normalize_title_key(strip_franchise_suffix(title))


def is_series_media_type(media_type: str | None) -> bool:
    return (media_type or "").strip().lower() != "movie"


def is_likely_anime(
    genres: Collection[str] | None,
    *,
    original_language: str | None = None,
    path: str | None = None,
    source: str | None = None,
) -> bool:
    src = (source or "").strip().lower()
    if src in {"jikan", "consumet"}:
        return True
    if path and "anime" in path.lower():
        return True
    if genres and any(g.lower() == "anime" for g in genres):
        return True
    return bool(
        (original_language or "").lower() == "ja"
        and genres
        and any(g.lower() == "animation" for g in genres)
    )


def compute_match_percent(score: float, min_score: float, max_score: float) -> int:
    """Map raw score in [min_score, max_score] linearly to [55, 99] (Spec v2.1)."""
    if max_score <= min_score:
        return max(55, min(99, round(score)))
    ratio = max(0.0, min(1.0, (score - min_score) / (max_score - min_score)))
    return round(55 + (ratio * (99 - 55)))


def linear_percentile(values: Sequence[float], pct: float) -> float:
    """Compute linear-interpolated percentile for non-empty sorted/unsorted sequence."""
    ordered = sorted(values)
    if len(ordered) == 1:
        return float(ordered[0])
    pos = max(0.0, min(1.0, pct)) * (len(ordered) - 1)
    low = int(pos)
    high = min(len(ordered) - 1, low + 1)
    frac = pos - low
    return float(ordered[low] + (ordered[high] - ordered[low]) * frac)
