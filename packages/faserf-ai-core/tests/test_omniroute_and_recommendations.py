"""Conformance tests for OmniRoute and Recommendations v2.0 specs."""

from __future__ import annotations

import asyncio
import json
from pathlib import Path
from typing import Any

import faserf_ai_core
import pytest
from faserf_ai_core.omniroute import (
    CASCADE_MODELS,
    ActivityAdaptiveRefreshGate,
    AdaptiveRefreshInput,
    AICascadeRole,
    AsyncOmniRouteClient,
    CircuitOpenError,
    OmniRouteConfig,
    OmniRouteError,
    SyncOmniRouteClient,
    TTLLRUCache,
    extract_balanced_json,
    extract_choice_content,
    parse_llm_json,
    strip_code_fences,
    strip_think_tags,
)
from faserf_ai_core.omniroute._transport import CircuitBreaker
from faserf_ai_core.recommendations import (
    ContinuingSeriesDetector,
    ContinuingSeriesInput,
    EpisodeRelease,
    EveningPresetSelector,
    LibraryEngagementInput,
    ProportionalLibraryWeighter,
    RankedRecommendation,
    RatioQuotaSelector,
    RecommendationCandidate,
    RecommendationProfileConfig,
    TasteScorer,
    UserTasteSummary,
    WatchDepthAnalyzer,
    WatchHistoryEntry,
    has_excluded_tag,
)

REPO_ROOT = Path(__file__).resolve().parents[3]
OMNIROUTE_SPEC = json.loads(
    (REPO_ROOT / "shared" / "ai-spec" / "omniroute-spec.json").read_text(encoding="utf-8")
)
REC_SPEC = json.loads(
    (REPO_ROOT / "shared" / "recommendation-spec" / "recommendation-spec.json").read_text(encoding="utf-8")
)


def _get_vector(spec: dict[str, Any], vector_id: str) -> dict[str, Any]:
    return next(v for v in spec["testVectors"] if v["id"] == vector_id)


def test_version_and_cascade_roles_match_spec() -> None:
    assert faserf_ai_core.__version__ == "11.1.0"
    for role_name, models in OMNIROUTE_SPEC["cascadeRoles"].items():
        assert list(CASCADE_MODELS[AICascadeRole(role_name)]) == models


def test_parser_helpers() -> None:
    raw = '<think>internal "plan" {bad}</think>\n```json\n{"ok": true, "msg": "hi {there}"}\n```'
    assert strip_think_tags(raw).startswith("```json")
    assert strip_code_fences(strip_think_tags(raw)) == '{"ok": true, "msg": "hi {there}"}'
    assert extract_balanced_json('prefix {"a": [1, {"b": "}"}]} suffix') == '{"a": [1, {"b": "}"}]}'
    assert parse_llm_json(raw) == {"ok": True, "msg": "hi {there}"}
    assert parse_llm_json("no json here", default={"fallback": 1}) == {"fallback": 1}

    assert extract_choice_content({"choices": [{"message": {"content": "hello"}}]}) == "hello"
    assert (
        extract_choice_content(
            {"choices": [{"message": {"content": [{"type": "text", "text": "part1 "}, {"text": "part2"}]}}]}
        )
        == "part1 part2"
    )
    assert (
        extract_choice_content({"choices": [{"message": {"content": "", "reasoning_content": "thought"}}]})
        == "thought"
    )
    assert extract_choice_content({"choices": [{"text": "legacy"}]}) == "legacy"


def test_cache_persistence_ttl_lru_and_coalescing(tmp_path: Path) -> None:
    now = 1000.0
    persist_file = tmp_path / "cache.json"
    cache = TTLLRUCache(max_entries=2, default_ttl_seconds=10.0, persist_path=persist_file, clock=lambda: now)
    cache.set("a", {"v": 1})
    cache.set("b", {"v": 2})
    assert cache.get("a") == {"v": 1}
    cache.set("c", {"v": 3})  # evicts LRU "b"
    assert cache.get("b") is None

    reloaded = TTLLRUCache(max_entries=2, default_ttl_seconds=10.0, persist_path=persist_file, clock=lambda: now)
    assert reloaded.get("c") == {"v": 3}

    now = 1020.0
    assert reloaded.get("c") is None

    calls = 0

    async def _run() -> list[Any]:
        nonlocal calls

        async def _factory() -> dict[str, int]:
            nonlocal calls
            calls += 1
            await asyncio.sleep(0.02)
            return {"computed": calls}

        return list(await asyncio.gather(*(cache.get_or_compute("shared", _factory) for _ in range(4))))

    results = asyncio.run(_run())
    assert calls == 1
    assert all(r == {"computed": 1} for r in results)
    assert cache.stats()["coalesced"] == 3


def test_ttl_lru_cache_single_caller_error_does_not_log_unretrieved_future() -> None:
    import gc

    unretrieved: list[dict[str, Any]] = []

    async def _run() -> None:
        loop = asyncio.get_running_loop()
        prev_handler = loop.get_exception_handler()
        loop.set_exception_handler(lambda _loop, ctx: unretrieved.append(ctx))
        try:
            cache = TTLLRUCache(max_entries=4, default_ttl_seconds=60.0)

            async def _boom() -> dict[str, str]:
                raise RuntimeError("boom")

            with pytest.raises(RuntimeError, match="boom"):
                await cache.get_or_compute("err-key", _boom)
            gc.collect()
            await asyncio.sleep(0)
        finally:
            loop.set_exception_handler(prev_handler)

    asyncio.run(_run())
    assert unretrieved == []


def test_adaptive_refresh_policy_vector() -> None:
    gate = ActivityAdaptiveRefreshGate()
    vec = _get_vector(OMNIROUTE_SPEC, "adaptive_refresh_decisions")
    for case in vec["cases"]:
        res = gate.evaluate(
            AdaptiveRefreshInput(
                username=case["username"],
                is_hidden=case["isHidden"],
                is_disabled=case["isDisabled"],
                last_activity_days_ago=case["lastActivityDaysAgo"],
                last_feature_access_days_ago=case["lastFeatureAccessDaysAgo"],
                has_cache=case["hasCache"],
                cache_age_hours=case["cacheAgeHours"],
                watched_items_delta=case["watchedItemsDelta"],
                dismissals_delta=case["dismissalsDelta"],
                profile_hash_changed=case["profileHashChanged"],
            )
        )
        assert res.decision.value == case["expectedDecision"], case["name"]
        assert res.tier.value == case["expectedTier"], case["name"]


def test_sync_client_retry_negotiation_fallback_and_headers() -> None:
    seen: list[tuple[dict[str, str], dict[str, Any]]] = []
    sleeps: list[float] = []
    responses = [
        (400, {}, '{"error": "use max_completion_tokens; temperature unsupported"}'),
        (429, {"Retry-After": "1"}, "rate limited"),
        (502, {}, "bad gateway"),
        (503, {}, "unavailable"),
        (
            200,
            {},
            json.dumps(
                {
                    "model": "chat-cascade",
                    "choices": [{"message": {"content": '<think>x</think>```json\n{"answer": 42}\n```'}}],
                }
            ),
        ),
    ]

    def fake_transport(
        url: str, headers: dict[str, str], payload: dict[str, Any], timeout_s: float
    ) -> tuple[int, dict[str, str], str]:
        assert url.endswith("/chat/completions")
        seen.append((headers, payload))
        return responses.pop(0)

    cfg = OmniRouteConfig(
        api_key="test-key",
        session_source="unit-test",
        cache_strategy="test-ttl",
        max_retries_per_model=1,
    )
    cache = TTLLRUCache(max_entries=16, default_ttl_seconds=60.0)
    client = SyncOmniRouteClient(cfg, cache=cache, transport=fake_transport, sleep_fn=sleeps.append)
    result = client.chat_json(
        [{"role": "user", "content": "hi"}],
        AICascadeRole.SMART,
        temperature=0.5,
        max_tokens=128,
    )
    assert result == {"answer": 42}
    assert seen[0][0]["X-Session-Source"] == "unit-test"
    assert seen[0][0]["X-Cache-Strategy"] == "test-ttl"
    assert seen[0][0]["X-Failover-Zero-Delay"] == "1"
    assert "max_completion_tokens" in seen[1][1]
    assert "temperature" not in seen[1][1]
    assert sleeps[0] == 1.0
    # Second call hits cache with zero extra transport invocations
    cached = client.chat(
        [{"role": "user", "content": "hi"}],
        AICascadeRole.SMART,
        temperature=0.5,
        max_tokens=128,
    )
    assert cached.from_cache is True
    assert len(seen) == 5


def test_circuit_breaker_and_async_client() -> None:
    clock = 0.0
    breaker = CircuitBreaker(failure_threshold=5, cooldown_seconds=1800.0, monotonic=lambda: clock)
    for _ in range(5):
        breaker.record_failure("auto/fast")
    assert breaker.is_open("auto/fast") is True
    clock = 1799.0
    assert breaker.is_open("auto/fast") is True
    clock = 1801.0
    assert breaker.is_open("auto/fast") is False

    # Open circuit across all models raises CircuitOpenError
    for model in CASCADE_MODELS[AICascadeRole.VISION]:
        for _ in range(5):
            breaker.record_failure(model)
    client = SyncOmniRouteClient(
        OmniRouteConfig(max_retries_per_model=0),
        breaker=breaker,
        transport=lambda *_: (500, {}, "boom"),
    )
    with pytest.raises(CircuitOpenError):
        client.chat([{"role": "user", "content": "x"}], AICascadeRole.VISION)

    async def _async_fail() -> None:
        a_client = AsyncOmniRouteClient(
            OmniRouteConfig(max_retries_per_model=0),
            transport=_fail_async,
        )
        with pytest.raises(OmniRouteError):
            await a_client.chat([{"role": "user", "content": "x"}], AICascadeRole.VISION)

    async def _fail_async(*_: Any) -> tuple[int, dict[str, str], str]:
        return 500, {}, "err"

    asyncio.run(_async_fail())


def test_recommendation_vector_1_acclaimed_vs_fluke() -> None:
    vec = _get_vector(REC_SPEC, "scoring_acclaimed_vs_fluke")
    taste = UserTasteSummary(
        genre_weights=vec["profile"]["genreWeights"],
        anime_affinity_ratio=vec["profile"]["animeAffinityRatio"],
    )
    cfg = RecommendationProfileConfig(
        min_episodes=vec["config"]["minEpisodes"],
        early_drop_penalty=vec["config"]["earlyDropPenalty"],
    )
    scorer = TasteScorer()
    for idx, raw in enumerate(vec["candidates"]):
        cand = RecommendationCandidate(
            id=str(idx),
            title=raw["title"],
            media_type=raw["mediaType"],
            rating=raw["rating"],
            vote_count=raw["voteCount"],
            genres=raw["genres"],
            overview="Plot" if raw["hasOverview"] else "",
            tmdb_id=raw["tmdbId"],
            is_local_library=raw["isLocalLibrary"],
            is_anime=raw["isAnime"],
            episode_count=raw["episodeCount"],
            year=raw["year"],
        )
        ranked = scorer.score(cand, taste, cfg)
        assert round(ranked.score, 2) == raw["expectedScore"], raw["title"]


def test_recommendation_vector_2_early_drop() -> None:
    vec = _get_vector(REC_SPEC, "early_drop_detection_and_penalty")
    now_ms = 1_700_000_000_000
    day_ms = 86_400_000
    history = [
        WatchHistoryEntry(
            title=h["title"],
            media_type=h["mediaType"],
            played_episodes=h["playedEpisodes"],
            total_episodes=h["totalEpisodes"],
            last_played_epoch_ms=now_ms - (h["daysSinceLastPlayed"] * day_ms),
            genres=h["genres"],
        )
        for h in vec["history"]
    ]
    taste = WatchDepthAnalyzer().analyze(history, now_epoch_ms=now_ms)
    exp = vec["expected"]
    assert taste.dropped_early == exp["droppedEarly"]
    assert taste.dropped_franchise_keys == set(exp["droppedFranchiseKeys"])
    assert taste.in_progress_keys == set(exp["inProgressKeys"])
    assert taste.early_drop_genre_penalties == exp["earlyDropGenrePenalties"]

    c = exp["candidateScoreWithPenalty"]
    ranked = TasteScorer().score(
        RecommendationCandidate(
            id="drop",
            title=c["title"],
            media_type=c["mediaType"],
            rating=c["rating"],
            vote_count=c["voteCount"],
            genres=c["genres"],
            overview="Plot" if c["hasOverview"] else "",
            tmdb_id=c["tmdbId"],
            is_local_library=c["isLocalLibrary"],
            is_anime=c["isAnime"],
            episode_count=c["episodeCount"],
            year=c["year"],
        ),
        taste,
    )
    assert round(ranked.score, 2) == c["expectedScore"]


def test_recommendation_vectors_3_and_4_quotas_and_tags() -> None:
    v3 = _get_vector(REC_SPEC, "quota_2d_80_20_series_60_40_anime")
    targets = RatioQuotaSelector.resolve_targets(
        v3["totalCount"], v3["seriesRatioPct"], v3["animeRatioPct"], UserTasteSummary()
    )
    exp = v3["expectedBuckets"]
    assert targets.target_series_anime == exp["seriesAnime"]
    assert targets.target_series_non_anime == exp["seriesNonAnime"]
    assert targets.target_movie_anime == exp["movieAnime"]
    assert targets.target_movie_non_anime == exp["movieNonAnime"]

    v4 = _get_vector(REC_SPEC, "quota_auto_mode_and_tag_exclusion")
    fb = v4["fallbackWhenEmpty"]
    empty_targets = RatioQuotaSelector.resolve_targets(
        10, fb["seriesRatioPct"], fb["animeRatioPct"], UserTasteSummary(has_history=False)
    )
    assert empty_targets.series_ratio_pct == fb["resolvedSeriesRatioPct"]
    assert empty_targets.anime_ratio_pct == fb["resolvedAnimeRatioPct"]

    sample = v4["excludedItemSample"]
    assert has_excluded_tag(sample["tags"], v4["excludedTags"]) is True
    taste = WatchDepthAnalyzer().analyze(
        [WatchHistoryEntry(title=sample["title"], media_type="series", is_played=True, played_episodes=10, total_episodes=10, tags=sample["tags"])],
        excluded_tags=v4["excludedTags"],
    )
    assert taste.has_history is False


def test_recommendation_vectors_5_6_7_and_presets() -> None:
    v5 = _get_vector(REC_SPEC, "continuing_anime_new_episodes_after_90d_hiatus_ignoring_s00_specials")
    detector = ContinuingSeriesDetector()
    for s in v5["series"]:
        match = detector.evaluate(
            ContinuingSeriesInput(
                title=s["title"],
                is_anime=s["isAnime"],
                is_favorite=s["isFavorite"],
                last_played_days_ago=s["lastPlayedDaysAgo"],
                played_regular_episodes=s["playedRegularEpisodes"],
                total_regular_episodes=s["totalRegularEpisodes"],
                max_episode_play_count=s["maxEpisodePlayCount"],
                new_regular_episodes=[
                    EpisodeRelease(e["season"], e["episode"], e["addedDaysAgo"], e["premiereDaysAgo"])
                    for e in s["newRegularEpisodes"]
                ],
                new_special_episodes=[
                    EpisodeRelease(e["season"], e["episode"], e["addedDaysAgo"], e["premiereDaysAgo"])
                    for e in s["newSpecialEpisodes"]
                ],
            )
        )
        assert match.eligible == s["expectedEligible"], s["title"]
        assert match.new_episode_count == s["expectedNewCount"], s["title"]
        if "expectedWindowDays" in s:
            assert match.window_days == s["expectedWindowDays"], s["title"]

    v6 = _get_vector(REC_SPEC, "proportional_library_weighting_and_silo_emby_dedup")
    libs = [
        LibraryEngagementInput(lib["name"], lib["collectionType"], lib["watchedEpisodes"], lib["watchedMovies"])
        for lib in v6["libraries"]
    ]
    weighted = {r.name: r for r in ProportionalLibraryWeighter().compute(libs)}
    for lib in v6["libraries"]:
        res = weighted[lib["name"]]
        assert res.mode == lib["expectedMode"], lib["name"]
        assert res.effective_share == pytest.approx(lib["expectedEffectiveShare"], abs=1e-4), lib["name"]

    v7 = _get_vector(REC_SPEC, "rewatch_depth_and_era_length_affinity_curve")
    rw = v7["rewatchInput"]
    assert WatchDepthAnalyzer.compute_rewatch_bonus(rw["maxPlayCount"], rw["rewatchEpisodeCount"]) == rw["expectedRewatchBonus"]
    era = v7["eraCurve"]
    assert TasteScorer.score_era_affinity(
        era["candidateExactMedianYear"], p25_year=era["p25Year"], median_year=era["medianYear"], p75_year=era["p75Year"]
    ) == pytest.approx(era["expectedExactMedianBonus"], abs=1e-3)
    assert TasteScorer.score_era_affinity(
        era["candidateFarOldYear"], p25_year=era["p25Year"], median_year=era["medianYear"], p75_year=era["p75Year"]
    ) == pytest.approx(era["expectedFarOldBonus"], abs=1e-3)
    length = v7["lengthCurve"]
    assert TasteScorer.score_length_affinity(
        length["candidateAtMedianEpisodes"], median_episodes=length["medianEpisodes"]
    ) == pytest.approx(length["expectedAtMedianBonus"], abs=1e-3)
    assert TasteScorer.score_length_affinity(
        length["candidateTinyEpisodes"], median_episodes=length["medianEpisodes"]
    ) == pytest.approx(length["expectedTinyBonus"], abs=0.05)

    # EveningPresetSelector smoke check
    items = [
        RankedRecommendation(RecommendationCandidate("1", "Quick", "series", is_anime=True, episode_runtime_min=24, episode_count=12), 80.0, 0.8, True, True, 8.0),
        RankedRecommendation(RecommendationCandidate("2", "Film", "movie"), 75.0, 0.5, False, False, 7.5),
        RankedRecommendation(RecommendationCandidate("3", "CatchUp", "series", is_catch_up=True, episode_count=24), 70.0, 0.6, False, True, 7.3),
    ]
    presets = EveningPresetSelector()
    assert [i.candidate.id for i in presets.filter(items, "quick_anime")] == ["1"]
    assert [i.candidate.id for i in presets.filter(items, "anime")] == ["1"]
    assert presets.normalize_preset_id("quick_anime") == "anime"
    assert [i.candidate.id for i in presets.filter(items, "movie_night")] == ["2"]
    assert [i.candidate.id for i in presets.filter(items, "catch_up_new")] == ["3"]
    assert [i.candidate.id for i in presets.filter(items, "binge_series")] == ["1", "3"]
    assert [i.candidate.id for i in presets.filter(items, "hidden_gems")] == ["1", "2", "3"]
    assert [i.candidate.id for i in presets.filter(items, "surprise")] == ["1", "2", "3"]


def test_spec_v21_parity_vectors() -> None:
    from faserf_ai_core.recommendations import (
        compute_match_percent,
        normalize_franchise_key,
    )

    v8 = _get_vector(REC_SPEC, "v21_era_midpoint_and_bulk_import_and_keys")
    era = v8["eraMidpoint"]
    assert TasteScorer.score_era_affinity(
        era["candidateYear"],
        p25_year=era["p25Year"],
        median_year=era["medianYear"],
        p75_year=era["p75Year"],
    ) == pytest.approx(era["expectedBonus"], abs=1e-2)

    bulk = v8["bulkImportSeries"]
    bulk_eps = [EpisodeRelease(1, ep, 1.0, 1.0) for ep in range(1, bulk["newEpisodeCount"] + 1)]
    res = ContinuingSeriesDetector().evaluate(
        ContinuingSeriesInput(
            title=bulk["title"],
            played_regular_episodes=bulk["playedRegularEpisodes"],
            total_regular_episodes=bulk["totalRegularEpisodes"],
            new_regular_episodes=bulk_eps,
        )
    )
    assert res.eligible == bulk["expectedEligible"]

    emby = v8["standaloneEmbyLibrary"]
    weighted = ProportionalLibraryWeighter().compute(
        [LibraryEngagementInput(emby["name"], emby["collectionType"], 0, 1)]
    )
    assert weighted[0].mode == emby["expectedMode"]

    for fk in v8["franchiseKeys"]:
        assert normalize_franchise_key(fk["input"]) == fk["expected"]

    mp = v8["matchPercent"]
    assert compute_match_percent(mp["score"], mp["minScore"], mp["maxScore"]) == mp["expected"]
    assert EveningPresetSelector.normalize_preset_id(v8["presetAlias"]["input"]) == v8["presetAlias"]["expectedCanonicalId"]
