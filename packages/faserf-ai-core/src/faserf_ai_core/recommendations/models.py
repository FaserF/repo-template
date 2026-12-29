"""Dataclasses and constants matching ``shared/recommendation-spec/recommendation-spec.json`` v2.1."""

from __future__ import annotations

from dataclasses import dataclass, field

TMDB_GENRE_MAP: dict[int, str] = {
    28: "Action",
    12: "Adventure",
    16: "Animation",
    35: "Comedy",
    80: "Crime",
    99: "Documentary",
    18: "Drama",
    10751: "Family",
    14: "Fantasy",
    36: "History",
    27: "Horror",
    10402: "Music",
    9648: "Mystery",
    10749: "Romance",
    878: "Science Fiction",
    10770: "TV Movie",
    53: "Thriller",
    10752: "War",
    37: "Western",
    10759: "Action & Adventure",
    10762: "Kids",
    10763: "News",
    10764: "Reality",
    10765: "Sci-Fi & Fantasy",
    10766: "Soap",
    10767: "Talk",
    10768: "War & Politics",
}

GENRE_NORMALIZATION: dict[str, tuple[str, ...]] = {
    "krimi": ("Crime",),
    "sci-fi": ("Science Fiction",),
    "sci-fi & fantasy": ("Science Fiction", "Fantasy"),
    "action & adventure": ("Action", "Adventure"),
    "war & politics": ("War", "Drama"),
}

DEFAULT_NOISE_GENRES: tuple[str, ...] = (
    "News",
    "Talk",
    "Reality",
    "Soap",
    "Kids",
    "Variety",
    "Game Show",
    "Documentary",
)


@dataclass(frozen=True, slots=True)
class EveningPreset:
    """Quick filter preset definition matching ``eveningQuickPresets`` in spec v2.1."""

    id: str
    label: str
    media_types: tuple[str, ...]
    anime_only: bool = False
    max_episode_runtime_min: int | None = None
    min_episode_count: int | None = None
    min_bayesian_rating: float | None = None
    aliases: tuple[str, ...] = ()


DEFAULT_EVENING_PRESETS: tuple[EveningPreset, ...] = (
    EveningPreset("all", "All Picks", ("movie", "series")),
    EveningPreset("catch_up_new", "New Episodes", ("series",)),
    EveningPreset("anime", "Anime", ("movie", "series"), anime_only=True, aliases=("quick_anime",)),
    EveningPreset("binge_series", "Binge Series", ("series",), min_episode_count=8),
    EveningPreset("movie_night", "Movie Night", ("movie",), min_bayesian_rating=7.0),
    EveningPreset("hidden_gems", "Hidden Gems", ("movie", "series"), min_bayesian_rating=7.2),
    EveningPreset("surprise", "Surprise", ("movie", "series")),
)


@dataclass(slots=True)
class RecommendationProfileConfig:
    """Public Auto recommendation profile defaults matching spec v2.0."""

    series_ratio_pct: int = -1
    anime_ratio_pct: int = -1
    exclude_watched: bool = True
    exclude_in_progress: bool = True
    early_drop_penalty: bool = True
    min_rating: float = 6.8
    min_episodes: int = 6
    min_year: int = 0
    max_year: int = 0
    excluded_tags: tuple[str, ...] = ()
    excluded_genres: tuple[str, ...] = DEFAULT_NOISE_GENRES
    excluded_languages: tuple[str, ...] = ()
    subscribed_streaming_providers: tuple[str, ...] = ()
    exclude_subscribed_providers: bool = False
    manual_scroll_pause_sec: int = 20
    source_mode: str = "hybrid"


@dataclass(slots=True)
class WatchHistoryEntry:
    """Normalized movie or series watch-history record."""

    title: str
    media_type: str
    genres: list[str] = field(default_factory=list)
    tags: list[str] = field(default_factory=list)
    tmdb_id: int | None = None
    year: int | None = None
    is_anime: bool = False
    is_favorite: bool = False
    is_played: bool = False
    play_count: int = 0
    played_episodes: int = 0
    total_episodes: int = 0
    max_episode_play_count: int = 0
    rewatch_episode_count: int = 0
    has_partial_playback: bool = False
    last_played_epoch_ms: int | None = None
    original_language: str | None = None
    path: str | None = None
    is_primary_library: bool = True


@dataclass(slots=True)
class UserTasteSummary:
    """Aggregated taste profile including v2 era/length quantiles and rewatch signals."""

    genre_weights: dict[str, float] = field(default_factory=dict)
    early_drop_genre_penalties: dict[str, float] = field(default_factory=dict)
    dropped_franchise_keys: set[str] = field(default_factory=set)
    watched_keys: set[str] = field(default_factory=set)
    in_progress_keys: set[str] = field(default_factory=set)
    series_affinity_ratio: float = 0.5
    anime_affinity_ratio: float = 0.0
    completed_hits: list[str] = field(default_factory=list)
    in_progress_titles: list[str] = field(default_factory=list)
    dropped_early: list[str] = field(default_factory=list)
    has_history: bool = False
    p25_year: float | None = None
    median_year: float | None = None
    p75_year: float | None = None
    median_episodes: float | None = None
    anime_median_episodes: float | None = None
    live_median_episodes: float | None = None
    explicit_ratings: dict[str, float] = field(default_factory=dict)
    preferred_languages: dict[str, float] = field(default_factory=dict)
    language_tagged_watch_count: int = 0
    favorite_people: set[str] = field(default_factory=set)
    library_weights: dict[str, LibraryWeightResult] = field(default_factory=dict)


@dataclass(slots=True)
class RecommendationCandidate:
    """Candidate media item eligible for taste scoring and quota selection."""

    id: str
    title: str
    media_type: str
    genres: list[str] = field(default_factory=list)
    tags: list[str] = field(default_factory=list)
    tmdb_id: int | None = None
    year: int | None = None
    rating: float | None = None
    vote_count: int | None = None
    episode_count: int | None = None
    episode_runtime_min: int | None = None
    overview: str | None = None
    poster_url: str | None = None
    original_language: str | None = None
    is_anime: bool = False
    is_local_library: bool = False
    library_name: str | None = None
    is_catch_up: bool = False
    reason: str = ""
    metadata_source: str = "local"
    slug: str = ""
    streaming_providers: list[str] = field(default_factory=list)
    people: list[str] = field(default_factory=list)
    latest_season: int | None = None
    latest_episode: int | None = None
    latest_added_utc: str | None = None


@dataclass(slots=True)
class RankedRecommendation:
    """Scored candidate with component breakdown."""

    candidate: RecommendationCandidate
    score: float
    genre_affinity: float
    is_anime: bool
    is_series: bool
    bayesian_rating: float = 0.0
    early_drop_penalty_applied: float = 0.0
    era_bonus_applied: float = 0.0
    length_bonus_applied: float = 0.0
    library_boost_applied: float = 0.0
    match_percent: int | None = None


@dataclass(frozen=True, slots=True)
class EpisodeRelease:
    """Single new episode candidate for continuing-series detection."""

    season: int
    episode: int
    added_days_ago: float | None = None
    premiere_days_ago: float | None = None


@dataclass(slots=True)
class ContinuingSeriesInput:
    """Input describing a previously watched series and newly added/aired episodes."""

    title: str
    is_anime: bool = False
    is_favorite: bool = False
    last_played_days_ago: float | None = None
    played_regular_episodes: int = 0
    total_regular_episodes: int = 0
    max_episode_play_count: int = 1
    new_regular_episodes: list[EpisodeRelease] = field(default_factory=list)
    new_special_episodes: list[EpisodeRelease] = field(default_factory=list)
    tags: list[str] = field(default_factory=list)


@dataclass(frozen=True, slots=True)
class ContinuingSeriesMatch:
    """Output of :class:`ContinuingSeriesDetector.evaluate`."""

    title: str
    eligible: bool
    new_episode_count: int
    window_days: int
    prior_completion_ratio: float
    reason: str


@dataclass(frozen=True, slots=True)
class LibraryEngagementInput:
    """Per-library engagement counts consumed by :class:`ProportionalLibraryWeighter`."""

    name: str
    collection_type: str
    watched_episodes: int = 0
    watched_movies: int = 0


@dataclass(frozen=True, slots=True)
class LibraryWeightResult:
    """Computed weighting mode, share, and boost for a single library."""

    name: str
    collection_type: str
    mode: str
    engagement_units: float
    observed_share: float
    effective_share: float
    boost: float


@dataclass(frozen=True, slots=True)
class ResolvedQuotaTargets:
    """Resolved 2D quota bucket counts for :class:`RatioQuotaSelector`."""

    series_ratio_pct: int
    anime_ratio_pct: int
    target_series_anime: int
    target_series_non_anime: int
    target_movie_anime: int
    target_movie_non_anime: int
