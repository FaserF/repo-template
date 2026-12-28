"""Sanity / ROI critic and delivery-mode policy gate for /autopilot candidates."""

from __future__ import annotations

import json
import logging
import time
from pathlib import Path
from typing import Any

logger = logging.getLogger("faserf_agy_suite.autopilot_sanity")

_ANTI_PATTERNS = ("rewrite entire", "migrate framework", "breaking api change", "cosmetic rename", "reformat everything", "drop database")


def classify_delivery_mode(*, domain: str, complexity_tier: str, estimated_files: int, max_direct_main_files: int = 6) -> str:
    dom, tier = str(domain or "").lower(), str(complexity_tier or "small_medium").lower()
    if dom == "new-features":
        return "board_proposal_only" if tier in ("complex_epic", "epic", "large") else "branch_pr_review"
    if tier in ("small", "small_medium") and estimated_files <= max_direct_main_files:
        return "direct_main"
    return "branch_pr_automerge"


def _heuristic_score(candidate: dict[str, Any], *, max_direct_main_files: int) -> dict[str, Any]:
    blob = f"{candidate.get('title', '')} {candidate.get('description', '')}".lower()
    dom = str(candidate.get("domain") or "optimizations").lower()
    src = str(candidate.get("source") or "")
    est = max(1, int(candidate.get("estimated_files") or 1))
    hint = str(candidate.get("complexity_hint") or "").lower()

    if any(p in blob for p in _ANTI_PATTERNS):
        return {"sanity_score": 0.25, "complexity_tier": "complex_epic", "estimated_files": est, "rationale": "Rejected: speculative rewrite, breaking API change, or cosmetic churn.", "acceptance_criteria": [], "critic_backend": "heuristic"}

    base = {"ci_failure": 0.96, "pr_review": 0.93, "scrum_board": 0.86, "static_scan": 0.80, "roadmap_analysis": 0.78}.get(src, 0.72)
    if dom == "security":
        base = max(base, 0.88)
    elif dom == "bugs":
        base = max(base, 0.82)
    elif dom == "optimizations" and est > 10:
        base -= 0.12

    if hint == "complex_epic" or est > 12:
        tier = "complex_epic"
    elif est <= 2:
        tier = "small"
    elif est <= max_direct_main_files:
        tier = "small_medium"
    elif est <= 12:
        tier = "medium"
    else:
        tier = "large"

    return {
        "sanity_score": round(max(0.0, min(1.0, base)), 2),
        "complexity_tier": tier,
        "estimated_files": est,
        "rationale": f"Deterministic ROI check passed for {dom} ({src}, ~{est} file(s)).",
        "acceptance_criteria": [
            "Minimal targeted diff adhering to <=500 line limit",
            "No silent failures, comment drift, or unsafe eval/exec/shell=True/innerHTML APIs",
            "Relevant unit/regression tests pass and no privacy leaks introduced",
        ],
        "critic_backend": "heuristic",
    }


def _extract_json_dict(raw: str) -> dict[str, Any] | None:
    text = (raw or "").strip()
    if not text:
        return None
    decoder = json.JSONDecoder()
    idx = 0
    while True:
        start = text.find("{", idx)
        if start == -1:
            return None
        try:
            obj, end = decoder.raw_decode(text, start)
            if isinstance(obj, dict) and "sanity_score" in obj:
                return obj
            idx = end
        except ValueError:
            idx = start + 1


def _ask_external_critic(prompt: str) -> tuple[dict[str, Any] | None, str]:
    try:
        from omniroute_client import chat_completion

        raw = chat_completion(prompt, model="auto/smart", timeout=20)
        parsed = _extract_json_dict(raw or "")
        if parsed is not None:
            return parsed, "omniroute:auto/smart"
    except Exception as exc:  # noqa: BLE001
        logger.debug("OmniRoute sanity critic skipped: %s", exc)
    try:
        from fswarm_backends import exec_agx

        raw = exec_agx({"id": "ap-critic", "title": "Sanity Critic", "prompt": prompt, "domain": "research"}, timeout_s=20)
        parsed = _extract_json_dict(raw or "")
        if parsed is not None:
            return parsed, "agx"
    except Exception as exc:  # noqa: BLE001
        logger.debug("AGX sanity critic skipped: %s", exc)
    return None, "heuristic"


def evaluate_candidate_sanity(
    candidate: dict[str, Any],
    repo_root: Path,
    memory_ctx: dict[str, Any] | None = None,
    *,
    min_score: float = 0.70,
    max_direct_main_files: int = 6,
    use_external_critic: bool = True,
) -> dict[str, Any]:
    """Score candidate ROI vs. blast radius and assign delivery_mode."""
    heur = _heuristic_score(candidate, max_direct_main_files=max_direct_main_files)
    result = dict(heur)
    if use_external_critic and candidate.get("source") not in ("ci_failure", "pr_review"):
        pinned = [str(h.get("title") or "") for h in (memory_ctx or {}).get("pinned") or []][:4]
        prompt = (
            "You are a strict engineering sanity critic. Reject speculative rewrites, cosmetic churn, "
            "or breaking API changes. Return ONLY compact JSON with keys: sanity_score (0.0-1.0 float), "
            "complexity_tier (small|small_medium|medium|large|complex_epic), estimated_files (int), "
            "rationale (short string), acceptance_criteria (list of 2-3 strings).\n"
            f"Repo: {repo_root.name}\nDomain: {candidate.get('domain')}\nTitle: {candidate.get('title')}\n"
            f"Description: {str(candidate.get('description') or '')[:400]}\nFiles: {', '.join((candidate.get('files') or [])[:8])}\nPinned: {'; '.join(pinned)}"
        )
        t0 = time.monotonic()
        parsed, backend = _ask_external_critic(prompt)
        result["critic_elapsed_ms"] = int((time.monotonic() - t0) * 1000)
        if parsed is not None:
            try:
                result["sanity_score"] = round(max(0.0, min(1.0, float(parsed.get("sanity_score", heur["sanity_score"])))), 2)
                tier = str(parsed.get("complexity_tier") or heur["complexity_tier"]).lower()
                if tier in ("small", "small_medium", "medium", "large", "complex_epic"):
                    result["complexity_tier"] = tier
                result["estimated_files"] = max(1, int(parsed.get("estimated_files") or heur["estimated_files"]))
                result["rationale"] = str(parsed.get("rationale") or heur["rationale"])[:240]
                if isinstance(parsed.get("acceptance_criteria"), list) and parsed["acceptance_criteria"]:
                    result["acceptance_criteria"] = [str(x)[:140] for x in parsed["acceptance_criteria"][:4]]
                result["critic_backend"] = backend
            except (TypeError, ValueError) as exc:
                logger.debug("Critic JSON malformed; keeping heuristic: %s", exc)

    if any(p in f"{candidate.get('title', '')} {candidate.get('description', '')}".lower() for p in _ANTI_PATTERNS):
        result["sanity_score"] = min(float(result["sanity_score"]), 0.30)
    if str(candidate.get("complexity_hint") or "").lower() == "complex_epic":
        result["complexity_tier"] = "complex_epic"

    delivery_mode = classify_delivery_mode(domain=str(candidate.get("domain") or "optimizations"), complexity_tier=str(result["complexity_tier"]), estimated_files=int(result["estimated_files"]), max_direct_main_files=max_direct_main_files)
    return {**result, "approved": float(result["sanity_score"]) >= float(min_score), "min_score": float(min_score), "delivery_mode": delivery_mode}
