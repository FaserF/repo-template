"""Watch-depth analysis, continuing-series detection, and proportional library weighting."""

from __future__ import annotations

import time
from dataclasses import dataclass

from .helpers import (
    clean_display_title,
    expand_canonical_genres,
    has_excluded_tag,
    is_likely_anime,
    is_noise_genre,
    is_series_media_type,
    linear_percentile,
    normalize_franchise_key,
    normalize_title_key,
)
from .models import (
    ContinuingSeriesInput,
    ContinuingSeriesMatch,
    LibraryEngagementInput,
    LibraryWeightResult,
    UserTasteSummary,
    WatchHistoryEntry,
)

MS_PER_DAY = 86_400_000.0
STALE_DROP_DAYS = 45.0
EPISODE_DEPTH_PER_EP = 0.6
EPISODE_DEPTH_CAP = 80
COMPLETION_RATIO_WEIGHT = 25.0
MAX_TRACKED_GENRES = 15
MIN_FRANCHISE_KEY_LEN = 5
MIN_SAMPLES_FOR_CURVE = 3

REWATCH_EXTRA_BONUS = 10.0
REWATCH_EXTRA_CAP = 4
REWATCH_EPISODE_BONUS = 0.75
REWATCH_EPISODE_CAP = 20

MOVIE_ENGAGEMENT_UNITS = 4.0
OBSERVED_SHARE_WEIGHT = 0.85
UNIFORM_SHARE_WEIGHT = 0.15
DEDUP_ONLY_FLOOR_SHARE = 0.02
MAX_LIBRARY_BOOST = 8.0
EXCLUDED_COLLECTION_TYPES: frozenset[str] = frozenset(
    {"books", "playlists", "music", "photos", "boxsets"}
)
EXCLUDED_NAME_PATTERNS: tuple[str, ...] = ("misc", "z-misc", "youtube", "podcasts")
MIRROR_SUFFIX_PATTERNS: tuple[str, ...] = ("(emby)", "(silo)", "(mirror)", "(archive)")


@dataclass(slots=True)
class _EngagedHit:
    score: float
    label: str
    is_series: bool
    is_anime: bool
    is_empty_shell: bool
    genres: list[str]
    year: int | None
    episode_count: int | None


class WatchDepthAnalyzer:
    """Computes taste weights, recency tiers, rewatch depth, early drops, and era/length quantiles."""

    @staticmethod
    def compute_recency_boost(days_since_last_played: float | None) -> float:
        if days_since_last_played is None or days_since_last_played < 0:
            return 0.0
        if days_since_last_played <= 14.0:
            return 20.0
        if days_since_last_played <= 45.0:
            return 12.0
        if days_since_last_played <= 180.0:
            return 5.0
        return 0.0

    @staticmethod
    def compute_rewatch_bonus(max_play_count: int, rewatch_episode_count: int) -> float:
        extra_plays = min(max(0, max_play_count - 1), REWATCH_EXTRA_CAP)
        ep_bonus = min(max(0, rewatch_episode_count), REWATCH_EPISODE_CAP) * REWATCH_EPISODE_BONUS
        return (extra_plays * REWATCH_EXTRA_BONUS) + ep_bonus

    def analyze(
        self,
        history: list[WatchHistoryEntry],
        *,
        excluded_tags: tuple[str, ...] | list[str] = (),
        now_epoch_ms: int | None = None,
    ) -> UserTasteSummary:
        now_ms = int(time.time() * 1000) if now_epoch_ms is None else now_epoch_ms
        hits: list[_EngagedHit] = []
        in_progress_titles: list[tuple[int, str]] = []
        dropped_early: list[str] = []
        watched_keys: set[str] = set()
        in_progress_keys: set[str] = set()
        dropped_franchise_keys: set[str] = set()
        drop_genre_penalties: dict[str, float] = {}

        for entry in history:
            if has_excluded_tag(entry.tags, excluded_tags):
                continue
            clean_title = clean_display_title(entry.title)
            if not clean_title:
                continue
            title_key = normalize_title_key(clean_title)
            franchise_key = normalize_franchise_key(clean_title)
            is_series = is_series_media_type(entry.media_type)
            is_anime = entry.is_anime or is_likely_anime(
                entry.genres, original_language=entry.original_language, path=entry.path
            )
            label = f"{clean_title} ({entry.year})" if entry.year is not None else clean_title
            days_since = (
                (now_ms - entry.last_played_epoch_ms) / MS_PER_DAY
                if entry.last_played_epoch_ms is not None
                else None
            )
            recency_boost = self.compute_recency_boost(days_since)
            primary_bonus = 5.0 if entry.is_primary_library else 0.0

            if not is_series:
                if entry.is_favorite or entry.is_played or entry.play_count > 0:
                    _add_keys(watched_keys, title_key, franchise_key)
                    score = (
                        (100.0 if entry.is_favorite else 0.0)
                        + min(entry.play_count, 6) * 12.0
                        + (25.0 if entry.is_played else 0.0)
                        + recency_boost
                        + primary_bonus
                    )
                    hits.append(
                        _EngagedHit(score, label, False, is_anime, False, entry.genres, entry.year, None)
                    )
                elif entry.has_partial_playback:
                    _add_keys(in_progress_keys, title_key, franchise_key)
                    if days_since is not None and days_since > STALE_DROP_DAYS:
                        _record_drop(
                            entry.title, entry.genres, franchise_key,
                            dropped_early, dropped_franchise_keys, drop_genre_penalties,
                        )
                    else:
                        in_progress_titles.append((entry.last_played_epoch_ms or 0, label))
                continue

            played_ep = entry.played_episodes
            total_ep = entry.total_episodes
            is_empty_shell = total_ep == 0 and played_ep == 0
            is_recent = days_since is not None and days_since <= STALE_DROP_DAYS
            is_stale = days_since is not None and days_since > STALE_DROP_DAYS
            completion_ratio = (played_ep / total_ep) if total_ep > 0 else 0.0
            if played_ep > 0 or entry.is_played or entry.has_partial_playback:
                _add_keys(in_progress_keys, title_key, franchise_key)
            display = f"{label} [{played_ep}/{total_ep} Ep.]" if total_ep > 0 and played_ep > 0 else label
            engaged = (
                entry.is_favorite
                or played_ep >= 5
                or (played_ep >= 3 and completion_ratio >= 0.45)
                or (entry.is_played and not is_empty_shell)
            )
            if engaged:
                _add_keys(watched_keys, title_key, franchise_key)
                rewatch_bonus = self.compute_rewatch_bonus(
                    entry.max_episode_play_count, entry.rewatch_episode_count
                )
                score = (
                    (100.0 if entry.is_favorite else 0.0)
                    + (35.0 if entry.is_played else 0.0)
                    + min(played_ep, EPISODE_DEPTH_CAP) * EPISODE_DEPTH_PER_EP
                    + (completion_ratio * COMPLETION_RATIO_WEIGHT)
                    + rewatch_bonus
                    + recency_boost
                    + primary_bonus
                )
                hits.append(
                    _EngagedHit(
                        score, display, True, is_anime, False, entry.genres,
                        entry.year, total_ep if total_ep > 0 else None,
                    )
                )
                if played_ep > 0 and total_ep > played_ep and is_recent:
                    in_progress_titles.append((entry.last_played_epoch_ms or 0, display))
            elif (3 <= played_ep <= 4) or (played_ep > 0 and is_recent):
                in_progress_titles.append((entry.last_played_epoch_ms or 0, display))
            elif (1 <= played_ep <= 2 and total_ep >= 6 and is_stale) or (
                played_ep == 0 and entry.has_partial_playback and is_stale
            ):
                _record_drop(
                    entry.title, entry.genres, franchise_key,
                    dropped_early, dropped_franchise_keys, drop_genre_penalties,
                )
            elif entry.is_played and is_empty_shell:
                _add_keys(watched_keys, title_key, franchise_key)
                hits.append(_EngagedHit(12.0, label, True, is_anime, True, entry.genres, entry.year, None))

        real_hits = [h for h in hits if not h.is_empty_shell]
        scoring_hits = real_hits if len(real_hits) >= 5 else hits
        genre_weights = _aggregate_genre_weights(scoring_hits)
        years = [float(h.year) for h in scoring_hits if h.year is not None and h.year > 1900]
        ep_counts = [float(h.episode_count) for h in scoring_hits if h.is_series and h.episode_count]

        series_ratio = round(sum(1 for h in scoring_hits if h.is_series) / len(scoring_hits), 2) if scoring_hits else 0.5
        anime_ratio = round(sum(1 for h in scoring_hits if h.is_anime) / len(scoring_hits), 2) if scoring_hits else 0.0
        in_progress_titles.sort(key=lambda pair: pair[0], reverse=True)
        hits.sort(key=lambda h: h.score, reverse=True)

        return UserTasteSummary(
            genre_weights=genre_weights,
            early_drop_genre_penalties={k: round(v, 2) for k, v in drop_genre_penalties.items()},
            dropped_franchise_keys=dropped_franchise_keys,
            watched_keys=watched_keys,
            in_progress_keys=in_progress_keys,
            series_affinity_ratio=series_ratio,
            anime_affinity_ratio=anime_ratio,
            completed_hits=list(dict.fromkeys(h.label for h in hits))[:80],
            in_progress_titles=list(dict.fromkeys(t for _, t in in_progress_titles))[:25],
            dropped_early=list(dict.fromkeys(dropped_early))[:30],
            has_history=bool(scoring_hits),
            p25_year=linear_percentile(years, 0.25) if len(years) >= MIN_SAMPLES_FOR_CURVE else None,
            median_year=linear_percentile(years, 0.50) if len(years) >= MIN_SAMPLES_FOR_CURVE else None,
            p75_year=linear_percentile(years, 0.75) if len(years) >= MIN_SAMPLES_FOR_CURVE else None,
            median_episodes=(
                linear_percentile(ep_counts, 0.50) if len(ep_counts) >= MIN_SAMPLES_FOR_CURVE else None
            ),
        )


class ContinuingSeriesDetector:
    """Detects previously completed/engaged series with new regular episodes (ignoring S00)."""

    def __init__(
        self,
        *,
        min_played_regular_episodes: int = 3,
        min_prior_completion_ratio: float = 0.7,
        recent_window_days: int = 30,
        extended_favorite_window_days: int = 60,
        extended_completion_threshold: float = 0.9,
    ) -> None:
        self._min_played = min_played_regular_episodes
        self._min_completion = min_prior_completion_ratio
        self._recent_window = recent_window_days
        self._extended_window = extended_favorite_window_days
        self._extended_threshold = extended_completion_threshold

    def evaluate(self, inp: ContinuingSeriesInput) -> ContinuingSeriesMatch:
        ratio = (
            inp.played_regular_episodes / inp.total_regular_episodes
            if inp.total_regular_episodes > 0
            else 0.0
        )
        if inp.played_regular_episodes < self._min_played or ratio < self._min_completion:
            return ContinuingSeriesMatch(
                inp.title, False, 0, self._recent_window, round(ratio, 4),
                "below minimum engagement or completion threshold",
            )
        window_days = (
            self._extended_window
            if (inp.is_favorite or ratio >= self._extended_threshold)
            else self._recent_window
        )
        qualifying = [
            ep for ep in inp.new_regular_episodes
            if ep.season != 0
            and (
                (ep.added_days_ago is not None and ep.added_days_ago <= window_days)
                or (ep.premiere_days_ago is not None and ep.premiere_days_ago <= window_days)
            )
        ]
        if not qualifying:
            return ContinuingSeriesMatch(
                inp.title, False, 0, window_days, round(ratio, 4),
                "no new regular episodes inside active window",
            )
        return ContinuingSeriesMatch(
            inp.title, True, len(qualifying), window_days, round(ratio, 4),
            f"{len(qualifying)} new regular episode(s) within {window_days}d",
        )


class ProportionalLibraryWeighter:
    """Soft-proportional (0.85/0.15) library weighting with mirror dedup and type exclusions."""

    def compute(self, libraries: list[LibraryEngagementInput]) -> list[LibraryWeightResult]:
        modes: list[tuple[LibraryEngagementInput, str, float]] = []
        primary_units_total = 0.0
        primary_count = 0

        for lib in libraries:
            ctype = lib.collection_type.strip().lower()
            lname = lib.name.strip().lower()
            units = float(max(0, lib.watched_episodes)) + (
                float(max(0, lib.watched_movies)) * MOVIE_ENGAGEMENT_UNITS
            )
            if ctype in EXCLUDED_COLLECTION_TYPES or any(p in lname for p in EXCLUDED_NAME_PATTERNS):
                modes.append((lib, "excluded", 0.0))
            elif any(p in lname for p in MIRROR_SUFFIX_PATTERNS):
                modes.append((lib, "dedup_only", units))
            else:
                modes.append((lib, "primary", units))
                primary_units_total += units
                primary_count += 1

        uniform_share = (1.0 / primary_count) if primary_count > 0 else 0.0
        results: list[LibraryWeightResult] = []
        for lib, mode, units in modes:
            if mode == "excluded":
                results.append(LibraryWeightResult(lib.name, lib.collection_type, mode, 0.0, 0.0, 0.0, 0.0))
            elif mode == "dedup_only":
                results.append(
                    LibraryWeightResult(
                        lib.name, lib.collection_type, mode, units, 0.0,
                        DEDUP_ONLY_FLOOR_SHARE, round(DEDUP_ONLY_FLOOR_SHARE * MAX_LIBRARY_BOOST, 4),
                    )
                )
            else:
                observed = (units / primary_units_total) if primary_units_total > 0 else uniform_share
                effective = (OBSERVED_SHARE_WEIGHT * observed) + (UNIFORM_SHARE_WEIGHT * uniform_share)
                results.append(
                    LibraryWeightResult(
                        lib.name, lib.collection_type, mode, units,
                        round(observed, 4), round(effective, 4),
                        round(min(MAX_LIBRARY_BOOST, effective * MAX_LIBRARY_BOOST), 4),
                    )
                )
        return results


def _add_keys(target: set[str], title_key: str, franchise_key: str) -> None:
    if title_key:
        target.add(title_key)
    if len(franchise_key) >= MIN_FRANCHISE_KEY_LEN:
        target.add(franchise_key)


def _record_drop(
    raw_title: str,
    genres: list[str],
    franchise_key: str,
    dropped_early: list[str],
    dropped_franchise_keys: set[str],
    drop_genre_penalties: dict[str, float],
) -> None:
    dropped_early.append(clean_display_title(raw_title))
    if len(franchise_key) >= MIN_FRANCHISE_KEY_LEN:
        dropped_franchise_keys.add(franchise_key)
    for genre in expand_canonical_genres(genres):
        if not is_noise_genre(genre):
            drop_genre_penalties[genre] = drop_genre_penalties.get(genre, 0.0) + 1.0


def _aggregate_genre_weights(scoring_hits: list[_EngagedHit]) -> dict[str, float]:
    raw: dict[str, float] = {}
    for hit in scoring_hits:
        weight = 0.3 if hit.is_empty_shell else max(0.5, min(4.0, hit.score / 40.0))
        for genre in expand_canonical_genres(hit.genres):
            if not is_noise_genre(genre):
                raw[genre] = raw.get(genre, 0.0) + weight
    ordered = sorted(raw.items(), key=lambda kv: kv[1], reverse=True)[:MAX_TRACKED_GENRES]
    return {k: round(v, 2) for k, v in ordered}
