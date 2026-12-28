"""Version-channel classification and monotonic Scrum lifecycle transitions."""

from __future__ import annotations

import json
import logging
import re
from typing import Any

from .labels import normalize_labels, sanitize_labels, set_exclusive_label

__all__ = [
    "CHANNEL_LABELS",
    "CHANNEL_RANK",
    "apply_channel_label",
    "classify_version_channel",
    "compute_commit_transition",
    "compute_release_promotion",
    "severity_to_priority",
]

logger = logging.getLogger("faserf_scrum_core.version_map")

CHANNEL_RANK: dict[str, int] = {"": 0, "unknown": 0, "dev": 1, "beta": 2, "rc": 3, "stable": 4}
CHANNEL_LABELS: dict[str, str] = {
    "dev": "fixed:dev",
    "beta": "fixed:beta",
    "rc": "fixed:rc",
    "stable": "fixed:stable",
}
_FIXED_LABEL_SET = frozenset(CHANNEL_LABELS.values())


def severity_to_priority(severity: str) -> str:
    """Map severity strings to P0-P3 Scrum priorities."""
    low = str(severity or "error").strip().lower()
    if low in ("critical", "fatal", "crash", "p0"):
        return "P0"
    if low in ("error", "anr", "p1"):
        return "P1"
    if low in ("warning", "warn", "ui_bug", "anomaly", "p2"):
        return "P2"
    return "P3"


def classify_version_channel(version: str | None) -> str:
    """Classify a version string into dev, beta, rc, stable, or unknown."""
    raw = str(version or "").strip().lstrip("vV").split("+", 1)[0].strip()
    if not raw or raw.lower() == "unknown":
        return "unknown"
    low = raw.lower()
    if re.match(r"^\d+\.\d+\.\d+(?:\.\d+)?$", low):
        return "stable"
    if re.search(r"(?:^|[-._\d])rc\.?\d*$", low):
        return "rc"
    if re.search(r"(?:^|[-._\d])(?:beta|alpha|b|a)\.?(\d*)$", low):
        return "beta"
    if re.search(r"(?:^|[-._\d])(?:dev|nightly|edge|snapshot)\.?(\d*)$", low):
        return "dev"
    return "unknown"


def apply_channel_label(labels: list[str], channel: str) -> list[str]:
    """Replace lower-channel `fixed:*` label monotonically with target channel label."""
    ch = str(channel or "").strip().lower()
    base = sanitize_labels(labels)
    if ch not in CHANNEL_LABELS:
        return base
    target_rank = CHANNEL_RANK[ch]
    current_max = 0
    for lbl in base:
        if lbl in _FIXED_LABEL_SET:
            ch_name = lbl.removeprefix("fixed:")
            current_max = max(current_max, CHANNEL_RANK.get(ch_name, 0))
    final_ch = ch
    if current_max > target_rank:
        for name, rank in CHANNEL_RANK.items():
            if rank == current_max and name in CHANNEL_LABELS:
                final_ch = name
                break
    return set_exclusive_label(base, "fixed:", CHANNEL_LABELS[final_ch])


def _parse_commits(raw: Any) -> list[dict[str, Any]]:
    if isinstance(raw, list):
        return [c for c in raw if isinstance(c, dict)]
    if isinstance(raw, str) and raw.strip():
        try:
            parsed = json.loads(raw)
            return [c for c in parsed if isinstance(c, dict)] if isinstance(parsed, list) else []
        except ValueError as exc:
            logger.debug("Skipping malformed commits_json: %s", exc)
            return []
    return []


def compute_commit_transition(
    task: dict[str, Any],
    *,
    sha: str,
    message: str,
    branch: str = "",
    repo_version: str = "",
    commit_url: str = "",
    author: str = "",
    action: str = "fixes",
) -> tuple[dict[str, Any], str]:
    """Compute patch dict and comment body when a commit references an internal Scrum key."""
    short_sha = str(sha or "").strip()[:12]
    lines = str(message or "").strip().splitlines()
    clean_msg = lines[0][:200] if lines else ""
    commits = _parse_commits(task.get("commits_json") or task.get("commits"))
    existing_shas = {str(c.get("sha") or "")[:12] for c in commits}
    entry = {
        "sha": short_sha,
        "message": clean_msg,
        "branch": str(branch or "").strip(),
        "version": str(repo_version or "").strip(),
        "url": str(commit_url or "").strip(),
        "author": str(author or "").strip(),
        "action": action,
    }
    if short_sha and short_sha not in existing_shas:
        commits.append(entry)

    patch: dict[str, Any] = {"commits_json": json.dumps(commits[-50:], ensure_ascii=False)}
    issue_key = str(task.get("issue_key") or task.get("task_id") or "")
    sha_md = f"[`{short_sha[:7]}`]({commit_url})" if commit_url else f"`{short_sha[:7]}`"

    if action == "fixes":
        if short_sha:
            patch["fixed_in_commit"] = short_sha
        cur_ch = str(task.get("fixed_channel") or "").strip().lower()
        ver_ch = classify_version_channel(repo_version)
        dev_ver = str(repo_version or "").strip() or "dev"
        if not task.get("fixed_in_dev_version"):
            patch["fixed_in_dev_version"] = dev_ver
        if CHANNEL_RANK.get(cur_ch, 0) < CHANNEL_RANK["dev"]:
            patch["fixed_channel"] = "dev"
            patch["fixed_in_version"] = dev_ver
        elif ver_ch == "dev" and CHANNEL_RANK.get(cur_ch, 0) <= CHANNEL_RANK["dev"]:
            patch["fixed_in_version"] = dev_ver
        labels = apply_channel_label(normalize_labels(task.get("labels") or task.get("labels_json")), "dev")
        labels = set_exclusive_label(labels, "status:", None)
        patch["labels_json"] = json.dumps(labels, ensure_ascii=False)
        if str(task.get("status") or "").lower() != "done":
            patch["status"] = "awaiting_release"
        effective_ch = str(patch.get("fixed_channel") or cur_ch or "dev")
        effective_status = str(patch.get("status") or task.get("status") or "awaiting_release")
        comment = (
            f"Fixed in commit {sha_md} on `{branch or 'default'}`"
            f"{f' (version `{dev_ver}`)' if dev_ver else ''}: {clean_msg}\n"
            f"- Key: `{issue_key}` · Channel: `{effective_ch}` · Label: `fixed:{effective_ch}` · Status: `{effective_status}`"
        )
    else:
        comment = f"Referenced by commit {sha_md} on `{branch or 'default'}`: {clean_msg}"

    return patch, comment


def compute_release_promotion(
    task: dict[str, Any],
    *,
    version: str,
    channel: str = "",
    release_url: str = "",
    tag: str = "",
) -> tuple[dict[str, Any], str]:
    """Compute monotonic channel promotion (dev -> beta -> rc -> stable) on release."""
    clean_ver = str(version or tag or "").strip().lstrip("vV")
    resolved_ch = str(channel or "").strip().lower()
    if resolved_ch not in ("dev", "beta", "rc", "stable"):
        resolved_ch = classify_version_channel(clean_ver)
    if resolved_ch == "unknown":
        resolved_ch = "dev"

    patch: dict[str, Any] = {f"fixed_in_{resolved_ch}_version": clean_ver}
    cur_ch = str(task.get("fixed_channel") or "").strip().lower()
    if CHANNEL_RANK.get(resolved_ch, 0) >= CHANNEL_RANK.get(cur_ch, 0):
        patch["fixed_channel"] = resolved_ch
        patch["fixed_in_version"] = clean_ver
    if release_url:
        patch["release_url"] = release_url

    labels = apply_channel_label(normalize_labels(task.get("labels") or task.get("labels_json")), resolved_ch)
    labels = set_exclusive_label(labels, "status:", None)
    patch["labels_json"] = json.dumps(labels, ensure_ascii=False)

    if resolved_ch == "stable":
        patch["status"] = "done"
    elif str(task.get("status") or "").lower() != "done":
        patch["status"] = "awaiting_release"

    rel_md = f"[`{tag or f'v{clean_ver}'}`]({release_url})" if release_url else f"`{tag or clean_ver}`"
    issue_key = str(task.get("issue_key") or task.get("task_id") or "")
    effective_ch = str(patch.get("fixed_channel") or cur_ch or resolved_ch)
    effective_status = str(patch.get("status") or task.get("status") or "awaiting_release")
    if effective_status == "done":
        status_note = f"done (`fixed:{effective_ch}`)"
    else:
        status_note = f"{effective_status} (`fixed:{effective_ch}`)"
    comment = f"Released in {rel_md} (`{resolved_ch}`): `{issue_key}` -> `{status_note}`"
    return patch, comment
