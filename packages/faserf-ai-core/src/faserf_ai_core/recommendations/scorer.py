"""Taste scoring (v1 + v2 curves), 2D ratio quota selection, and evening quick presets."""

from __future__ import annotations

import math
from collections.abc import Collection

from .helpers import (
    expand_canonical_genres,
    is_likely_anime,
    is_series_media_type,
    normalize_franchise_key,
)
from .models import (
    DEFAULT_EVENING_PRESETS,
    EveningPreset,
    LibraryWeightResult,
    RankedRecommendation,
    RecommendationCandidate,
    RecommendationProfileConfig,
    ResolvedQuotaTargets,
    UserTasteSummary,
)

PRIOR_MEAN = 6.8
CONFIDENCE_VOTES = 180.0
UNKNOWN_VOTE_WEIGHT = 0.25
MISSING_RATING_PENALTY = 0.8
RATING_MULTIPLIER = 5.0
GENRE_AFFINITY_WEIGHT = 26.0
AFFINITY_SATURATION_DIVISOR = 2.2
ANIME_AFFINITY_THRESHOLD = 0.35
ANIME_BONUS = 6.0
EARLY_DROP_GENRE_PENALTY_WEIGHT = 8.0
EARLY_DROP_MAX_GENRE_PENALTY = 12.0
EARLY_DROP_FRANCHISE_PENALTY = 30.0
MIN_FRANCHISE_KEY_LEN = 5

YEAR_MAX_BONUS = 3.0
YEAR_MIN_PENALTY = -2.0
YEAR_MIN_IQR = 4.0
YEAR_IQR_MULTIPLIER = 1.5
EPISODE_MAX_BONUS = 3.0
EPISODE_MIN_PENALTY = -3.0
EPISODE_LOG_SPREAD = 2.5

AUTO_SENTINEL = -1
AUTO_SERIES_FALLBACK_PCT = 50


class TasteScorer:
    """Scores candidates using Bayesian shrinkage, genre affinity, early drops, and v2 curves."""

    @staticmethod
    def bayesian_rating(
        rating: float | None,
        vote_count: int | None,
        *,
        prior_mean: float = PRIOR_MEAN,
        confidence_votes: float = CONFIDENCE_VOTES,
    ) -> float:
        if rating is None or rating <= 0.0:
            return prior_mean - MISSING_RATING_PENALTY
        if vote_count is None or vote_count <= 0:
            return (rating * UNKNOWN_VOTE_WEIGHT) + (prior_mean * (1.0 - UNKNOWN_VOTE_WEIGHT))
        votes = float(max(0, vote_count))
        return ((votes / (votes + confidence_votes)) * rating) + (
            (confidence_votes / (votes + confidence_votes)) * prior_mean
        )

    @staticmethod
    def compute_genre_affinity(
        candidate_genres: Collection[str] | None,
        genre_weights: dict[str, float],
    ) -> float:
        if not candidate_genres or not genre_weights:
            return 0.0
        canonical = expand_canonical_genres(candidate_genres)
        if not canonical:
            return 0.0
        max_weight = max(genre_weights.values(), default=0.0)
        if max_weight <= 0.0:
            return 0.0
        norm = {k.lower(): v for k, v in genre_weights.items()}
        matched = sum(norm.get(g.lower(), 0.0) / max_weight for g in canonical)
        return min(1.0, matched / AFFINITY_SATURATION_DIVISOR)

    @staticmethod
    def compute_early_drop_penalty(
        candidate: RecommendationCandidate,
        taste: UserTasteSummary,
    ) -> float:
        penalty = 0.0
        if taste.early_drop_genre_penalties and candidate.genres:
            norm_drops = {k.lower(): v for k, v in taste.early_drop_genre_penalties.items()}
            raw_sum = sum(norm_drops.get(g.lower(), 0.0) for g in expand_canonical_genres(candidate.genres))
            penalty += min(EARLY_DROP_MAX_GENRE_PENALTY, raw_sum * EARLY_DROP_GENRE_PENALTY_WEIGHT)
        franchise_key = normalize_franchise_key(candidate.title)
        if len(franchise_key) >= MIN_FRANCHISE_KEY_LEN and franchise_key in taste.dropped_franchise_keys:
            penalty += EARLY_DROP_FRANCHISE_PENALTY
        return penalty

    @staticmethod
    def score_era_affinity(
        year: int | float | None,
        *,
        p25_year: float | None,
        median_year: float | None,
        p75_year: float | None,
    ) -> float:
        if year is None or p25_year is None or median_year is None or p75_year is None:
            return 0.0
        iqr = max(YEAR_MIN_IQR, p75_year - p25_year)
        max_dist = iqr * YEAR_IQR_MULTIPLIER
        t = min(1.0, abs(float(year) - median_year) / max_dist)
        return YEAR_MAX_BONUS + (t * (YEAR_MIN_PENALTY - YEAR_MAX_BONUS))

    @staticmethod
    def score_length_affinity(
        episode_count: int | None,
        *,
        median_episodes: float | None,
    ) -> float:
        if not episode_count or episode_count <= 0 or not median_episodes or median_episodes <= 0:
            return 0.0
        log_dist = abs(math.log2(float(episode_count) / float(median_episodes)))
        raw = EPISODE_MAX_BONUS * (1.0 - (log_dist / EPISODE_LOG_SPREAD))
        return max(EPISODE_MIN_PENALTY, min(EPISODE_MAX_BONUS, raw))

    def score(
        self,
        candidate: RecommendationCandidate,
        taste: UserTasteSummary,
        config: RecommendationProfileConfig | None = None,
        *,
        library_weights: dict[str, LibraryWeightResult] | None = None,
    ) -> RankedRecommendation:
        cfg = config or RecommendationProfileConfig()
        bayes = self.bayesian_rating(candidate.rating, candidate.vote_count)
        affinity = self.compute_genre_affinity(candidate.genres, taste.genre_weights)
        is_series = is_series_media_type(candidate.media_type)
        is_anime = candidate.is_anime or is_likely_anime(
            candidate.genres,
            original_language=candidate.original_language,
            source=candidate.metadata_source,
        )

        completeness = (
            (6.0 if candidate.genres else -8.0)
            + (5.0 if (candidate.overview and candidate.overview.strip()) else -6.0)
            + (3.0 if (candidate.tmdb_id is not None and candidate.tmdb_id > 0) else 0.0)
            + (2.5 if candidate.is_local_library else 0.0)
        )
        anime_bonus = ANIME_BONUS if (is_anime and taste.anime_affinity_ratio >= ANIME_AFFINITY_THRESHOLD) else 0.0
        episode_bonus = 0.0
        if is_series and candidate.episode_count is not None:
            if candidate.episode_count >= max(10, cfg.min_episodes):
                episode_bonus = 3.0
            elif candidate.episode_count < 4:
                episode_bonus = -4.0

        year_bonus = 0.0
        if candidate.year is not None:
            if candidate.year >= 2018:
                year_bonus = 2.5
            elif candidate.year >= 2010:
                year_bonus = 1.0

        era_bonus = self.score_era_affinity(
            candidate.year,
            p25_year=taste.p25_year,
            median_year=taste.median_year,
            p75_year=taste.p75_year,
        )
        length_bonus = (
            self.score_length_affinity(candidate.episode_count, median_episodes=taste.median_episodes)
            if is_series
            else 0.0
        )
        lib_boost = 0.0
        if library_weights and candidate.library_name:
            weight_entry = library_weights.get(candidate.library_name)
            if weight_entry is not None:
                lib_boost = weight_entry.boost

        drop_penalty = self.compute_early_drop_penalty(candidate, taste) if cfg.early_drop_penalty else 0.0
        total = (
            (bayes * RATING_MULTIPLIER)
            + (affinity * GENRE_AFFINITY_WEIGHT)
            + completeness
            + anime_bonus
            + episode_bonus
            + year_bonus
            + era_bonus
            + length_bonus
            + lib_boost
            - drop_penalty
        )
        return RankedRecommendation(
            candidate=candidate,
            score=total,
            genre_affinity=affinity,
            is_anime=is_anime,
            is_series=is_series,
            bayesian_rating=bayes,
            early_drop_penalty_applied=drop_penalty,
            era_bonus_applied=era_bonus,
            length_bonus_applied=length_bonus,
            library_boost_applied=lib_boost,
        )

    def rank(
        self,
        candidates: list[RecommendationCandidate],
        taste: UserTasteSummary,
        config: RecommendationProfileConfig | None = None,
        *,
        library_weights: dict[str, LibraryWeightResult] | None = None,
    ) -> list[RankedRecommendation]:
        scored = [self.score(c, taste, config, library_weights=library_weights) for c in candidates]
        scored.sort(key=lambda r: r.score, reverse=True)
        return scored


class RatioQuotaSelector:
    """2D percentage quota selector with Auto (-1) resolution, backfill, and franchise dedup."""

    @staticmethod
    def resolve_targets(
        total_count: int,
        series_ratio_pct: int,
        anime_ratio_pct: int,
        taste: UserTasteSummary,
    ) -> ResolvedQuotaTargets:
        safe_total = max(0, total_count)
        if series_ratio_pct >= 0:
            resolved_series = max(0, min(100, series_ratio_pct))
        elif taste.has_history:
            resolved_series = round(max(0.0, min(1.0, taste.series_affinity_ratio)) * 100.0)
        else:
            resolved_series = AUTO_SERIES_FALLBACK_PCT

        if anime_ratio_pct >= 0:
            resolved_anime = max(0, min(100, anime_ratio_pct))
        elif taste.has_history:
            resolved_anime = round(max(0.0, min(1.0, taste.anime_affinity_ratio)) * 100.0)
        else:
            resolved_anime = 0

        target_series = max(0, min(safe_total, round(safe_total * (resolved_series / 100.0))))
        target_movies = safe_total - target_series
        target_series_anime = max(0, min(target_series, round(target_series * (resolved_anime / 100.0))))
        target_movie_anime = max(0, min(target_movies, round(target_movies * (resolved_anime / 100.0))))
        return ResolvedQuotaTargets(
            series_ratio_pct=resolved_series,
            anime_ratio_pct=resolved_anime,
            target_series_anime=target_series_anime,
            target_series_non_anime=target_series - target_series_anime,
            target_movie_anime=target_movie_anime,
            target_movie_non_anime=target_movies - target_movie_anime,
        )

    def select(
        self,
        ranked: list[RankedRecommendation],
        total_count: int,
        taste: UserTasteSummary,
        *,
        series_ratio_pct: int = AUTO_SENTINEL,
        anime_ratio_pct: int = AUTO_SENTINEL,
    ) -> list[RankedRecommendation]:
        if total_count <= 0 or not ranked:
            return []
        ordered = sorted(ranked, key=lambda r: r.score, reverse=True)
        targets = self.resolve_targets(total_count, series_ratio_pct, anime_ratio_pct, taste)
        selected: list[RankedRecommendation] = []
        used_indices: set[int] = set()
        used_franchises: set[str] = set()

        def try_add(idx: int) -> bool:
            if len(selected) >= total_count or idx in used_indices:
                return False
            key = normalize_franchise_key(ordered[idx].candidate.title)
            if len(key) >= MIN_FRANCHISE_KEY_LEN:
                if key in used_franchises:
                    return False
                used_franchises.add(key)
            used_indices.add(idx)
            selected.append(ordered[idx])
            return True

        def fill(quota: int, pred: object) -> None:
            if quota <= 0:
                return
            taken = 0
            for idx, item in enumerate(ordered):
                if taken >= quota or len(selected) >= total_count:
                    break
                if idx not in used_indices and pred(item) and try_add(idx):  # type: ignore[operator]
                    taken += 1

        fill(targets.target_series_anime, lambda r: r.is_series and r.is_anime)
        fill(targets.target_series_non_anime, lambda r: r.is_series and not r.is_anime)
        fill(targets.target_movie_anime, lambda r: not r.is_series and r.is_anime)
        fill(targets.target_movie_non_anime, lambda r: not r.is_series and not r.is_anime)

        if len(selected) < total_count:
            series_deficit = max(
                0, (targets.target_series_anime + targets.target_series_non_anime) - sum(1 for r in selected if r.is_series)
            )
            fill(series_deficit, lambda r: r.is_series)
            movie_deficit = max(
                0, (targets.target_movie_anime + targets.target_movie_non_anime) - sum(1 for r in selected if not r.is_series)
            )
            fill(movie_deficit, lambda r: not r.is_series)

        if len(selected) < total_count:
            for idx in range(len(ordered)):
                if len(selected) >= total_count:
                    break
                try_add(idx)
        return selected


class EveningPresetSelector:
    """Applies canonical ``eveningQuickPresets`` filters to ranked recommendations."""

    def __init__(self, presets: tuple[EveningPreset, ...] = DEFAULT_EVENING_PRESETS) -> None:
        self._presets = {p.id: p for p in presets}

    def get_preset(self, preset_id: str) -> EveningPreset:
        return self._presets.get(preset_id, DEFAULT_EVENING_PRESETS[0])

    def filter(
        self,
        ranked: list[RankedRecommendation],
        preset_id: str,
    ) -> list[RankedRecommendation]:
        preset = self.get_preset(preset_id)
        allowed_types = {t.lower() for t in preset.media_types}
        result: list[RankedRecommendation] = []
        for item in ranked:
            cand = item.candidate
            item_type = "series" if item.is_series else "movie"
            if item_type not in allowed_types:
                continue
            if preset.id == "catch_up_new" and not cand.is_catch_up:
                continue
            if preset.anime_only and not item.is_anime:
                continue
            if preset.max_episode_runtime_min is not None:
                if cand.episode_runtime_min is None or cand.episode_runtime_min > preset.max_episode_runtime_min:
                    continue
            if preset.min_episode_count is not None:
                if cand.episode_count is None or cand.episode_count < preset.min_episode_count:
                    continue
            if preset.min_bayesian_rating is not None and item.bayesian_rating < preset.min_bayesian_rating:
                continue
            result.append(item)
        return result
