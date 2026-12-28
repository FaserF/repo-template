"""Internal issue reporting and commit/release lifecycle operations for UnifiedScrumStore."""

from __future__ import annotations

from typing import TYPE_CHECKING, Any

from .deep_links import build_cevlon_issue_url
from .keys import extract_internal_issue_refs, normalize_repo_slug, resolve_repo_prefix
from .labels import (
    infer_area_labels,
    sanitize_labels,
    set_exclusive_label,
    severity_to_priority_label,
    status_to_label,
)
from .version_map import (
    classify_version_channel,
    compute_commit_transition,
    compute_release_promotion,
    severity_to_priority,
)

if TYPE_CHECKING:
    from .store import UnifiedScrumStore

__all__ = [
    "approve_proposal",
    "apply_triage_action",
    "create_idea",
    "list_open_internal_issues",
    "promote_idea",
    "promote_release_event",
    "record_commit_event",
    "report_internal_issue",
]


def report_internal_issue(
    store: UnifiedScrumStore,
    payload: dict[str, Any],
    *,
    ui_base_url: str = "",
) -> dict[str, Any]:
    """1:1 GitHub issue parity: dedup by fingerprint, append occurrence comment, or allocate PREFIX-N."""
    repo = str(payload.get("repo") or payload.get("repo_full_name") or "").strip()
    fp = str(payload.get("fingerprint") or "").strip()
    title = str(payload.get("title") or "Internal Issue").strip()[:200]
    body = str(payload.get("body") or title).strip()
    severity = str(payload.get("severity") or "error").strip().lower()
    app_version = str(payload.get("app_version") or payload.get("reported_version") or "").strip()
    source_app = str(payload.get("source_app") or payload.get("app_name") or "").strip()
    env = payload.get("environment") if isinstance(payload.get("environment"), dict) else {}

    raw_labels = list(sanitize_labels(payload.get("labels") or ["bug"]))
    if "bug" not in raw_labels and str(payload.get("kind") or "bug").lower() == "bug":
        raw_labels.append("bug")
    prio_lbl = severity_to_priority_label(severity)
    if prio_lbl:
        raw_labels = set_exclusive_label(raw_labels, "priority:", prio_lbl)
    for area in infer_area_labels(f"{title} {body[:300]} {source_app}"):
        if area not in raw_labels:
            raw_labels.append(area)
    labels = sanitize_labels(raw_labels)

    with store._lock:  # noqa: SLF001 - atomic dedup + upsert + comment under store lock
        dup = store.find_task_by_fingerprint(repo, fp, open_only=True) if (fp and repo) else None
        if dup is not None:
            key = str(dup.get("issue_key") or dup["task_id"])
            affected = list(dup.get("affected_versions") or [])
            if app_version and app_version not in affected:
                affected.append(app_version)
            occ = int(dup.get("occurrence_count") or 1) + 1
            merged_labels = sanitize_labels([*(dup.get("labels") or []), *labels])
            store.upsert_task(
                {
                    "task_id": dup["task_id"],
                    "occurrence_count": occ,
                    "affected_versions": affected,
                    "labels": merged_labels,
                }
            )
            cmt_note = f"Occurrence #{occ}"
            if app_version:
                cmt_note += f" (version `{app_version}`)"
            store.add_comment(
                key,
                f"{cmt_note}:\n\n{body[:3500]}",
                author=source_app or "issue-reporter",
                visibility="internal",
                kind="occurrence",
            )
            url = build_cevlon_issue_url(ui_base_url, key)
            return {
                "ok": True,
                "status": "submitted",
                "commented": True,
                "target": "scrum",
                "issue_key": key,
                "task_id": dup["task_id"],
                "scrum_url": url,
                "issue_url": url,
                "occurrence_count": occ,
                "fingerprint": fp,
                "labels": merged_labels,
            }

        prio = str(payload.get("priority") or severity_to_priority(severity)).upper()
        status = str(payload.get("status") or ("planned" if prio in ("P0", "P1") else "backlog")).lower()
        st_lbl = status_to_label(status)
        if st_lbl:
            labels = set_exclusive_label(labels, "status:", st_lbl)
        affected = [app_version] if app_version else []
        task = store.upsert_task(
            {
                "title": title,
                "prompt": body,
                "raw_prompt": body,
                "repo_full_name": repo,
                "priority": prio,
                "status": status,
                "source": "internal_issue",
                "kind": str(payload.get("kind") or "bug").lower(),
                "severity": severity,
                "labels": labels,
                "fingerprint": fp,
                "internal_only": True,
                "reported_version": app_version,
                "reported_channel": classify_version_channel(app_version),
                "affected_versions": affected,
                "occurrence_count": 1,
                "source_app": source_app,
                "environment": env,
                "dedup_key": f"int:{normalize_repo_slug(repo)}:{fp}" if (fp and repo) else "",
                "_skip_done_dedup": True,
            }
        )
    key = str(task.get("issue_key") or task["task_id"])
    url = build_cevlon_issue_url(ui_base_url, key)
    return {
        "ok": True,
        "status": "submitted",
        "commented": False,
        "target": "scrum",
        "issue_key": key,
        "task_id": task["task_id"],
        "scrum_url": url,
        "issue_url": url,
        "occurrence_count": 1,
        "fingerprint": fp,
        "labels": list(task.get("labels") or []),
    }


def list_open_internal_issues(
    store: UnifiedScrumStore,
    *,
    repo: str = "",
    limit: int = 30,
    ui_base_url: str = "",
) -> dict[str, Any]:
    """Return open internal-only Scrum issues shaped identically to GitHub issues."""
    tasks = store.list_tasks(repo=repo or None, internal_only=True, limit=max(1, min(limit * 2, 200)))
    open_tasks = [t for t in tasks if str(t.get("status") or "").lower() != "done"][:limit]
    issues = [
        {
            "issue_key": str(t.get("issue_key") or ""),
            "task_id": str(t.get("task_id") or ""),
            "number": 0,
            "title": str(t.get("title") or ""),
            "html_url": build_cevlon_issue_url(ui_base_url, str(t.get("issue_key") or t.get("task_id"))),
            "state": "open",
            "status": str(t.get("status") or ""),
            "target": "scrum",
            "internal_only": True,
            "labels": list(t.get("labels") or []),
            "updated_at": str(t.get("updated_at") or ""),
            "comments": int(t.get("comment_count") or 0),
            "occurrence_count": int(t.get("occurrence_count") or 1),
            "reported_version": str(t.get("reported_version") or ""),
            "fixed_in_version": str(t.get("fixed_in_version") or ""),
            "fixed_channel": str(t.get("fixed_channel") or ""),
        }
        for t in open_tasks
    ]
    return {"ok": True, "repo": repo, "target": "scrum", "issues": issues, "cached": False, "error": None}


def record_commit_event(
    store: UnifiedScrumStore,
    *,
    repo_full_name: str,
    commits: list[dict[str, Any]],
    branch: str = "",
    repo_version: str = "",
) -> dict[str, Any]:
    """Scan commit messages for internal issue keys and update Scrum cards & comments."""
    repo_prefixes = store.get_repo_prefixes()
    prefixes = set(repo_prefixes.values())
    if repo_full_name:
        prefixes.add(resolve_repo_prefix(repo_full_name, custom_map=repo_prefixes))
    updated_keys: list[str] = []
    referenced_keys: list[str] = []
    for commit in commits:
        msg = str(commit.get("message") or "")
        sha = str(commit.get("sha") or commit.get("id") or "")
        url = str(commit.get("url") or "")
        author = str(commit.get("author") or "")
        refs = extract_internal_issue_refs(msg, valid_prefixes=prefixes)
        for key in refs["fixes"]:
            task = store.get_task(key)
            if not task:
                continue
            patch, cmt = compute_commit_transition(
                task, sha=sha, message=msg, branch=branch, repo_version=repo_version, commit_url=url, author=author, action="fixes"
            )
            patch["task_id"] = task["task_id"]
            store.upsert_task(patch)
            store.add_comment(key, cmt, author=author or "git-sync", visibility="internal", kind="commit")
            if key not in updated_keys:
                updated_keys.append(key)
        for key in refs["refs"]:
            task = store.get_task(key)
            if not task:
                continue
            patch, cmt = compute_commit_transition(
                task, sha=sha, message=msg, branch=branch, repo_version=repo_version, commit_url=url, author=author, action="refs"
            )
            patch["task_id"] = task["task_id"]
            store.upsert_task(patch)
            store.add_comment(key, cmt, author=author or "git-sync", visibility="internal", kind="commit")
            if key not in referenced_keys:
                referenced_keys.append(key)
    return {"ok": True, "repo": repo_full_name, "updated": updated_keys, "referenced": referenced_keys}


def promote_release_event(
    store: UnifiedScrumStore,
    *,
    repo_full_name: str,
    version: str,
    channel: str = "",
    release_url: str = "",
    tag: str = "",
    issue_keys: list[str] | None = None,
) -> dict[str, Any]:
    """Promote matching Scrum items monotonically to beta/rc/stable (done on stable)."""
    norm_r = normalize_repo_slug(repo_full_name)
    targets: dict[str, dict[str, Any]] = {}
    if issue_keys:
        for k in issue_keys:
            found = store.get_task(k)
            if found:
                targets[str(found["task_id"])] = found
    if norm_r:
        for t in store.list_tasks(repo=norm_r, limit=500):
            if normalize_repo_slug(str(t.get("repo_full_name") or "")) != norm_r:
                continue
            st = str(t.get("status") or "").lower()
            if st == "awaiting_release" or (t.get("fixed_in_commit") and st != "done"):
                targets[str(t["task_id"])] = t

    promoted: list[str] = []
    for task in targets.values():
        patch, cmt = compute_release_promotion(
            task, version=version, channel=channel, release_url=release_url, tag=tag
        )
        patch["task_id"] = task["task_id"]
        store.upsert_task(patch)
        key = str(task.get("issue_key") or task["task_id"])
        store.add_comment(key, cmt, author="release-sync", visibility="internal", kind="release")
        promoted.append(key)
    return {
        "ok": True,
        "repo": repo_full_name,
        "version": version,
        "channel": channel or classify_version_channel(version),
        "promoted": promoted,
    }


def approve_proposal(
    store: UnifiedScrumStore,
    key_or_id: str,
    *,
    reviewer: str = "user",
    note: str = "",
) -> dict[str, Any]:
    """Approve a planned proposal/epic into the queued execution lane."""
    task = store.get_task(key_or_id)
    if not task:
        raise ValueError("task_not_found")
    key = str(task.get("issue_key") or task["task_id"])
    cur_status = str(task.get("status") or "").lower()
    if cur_status not in ("backlog", "planned", "paused_quota"):
        return {"ok": False, "error": f"invalid_status:{cur_status}", "task": task}
    cur_kind = str(task.get("kind") or "task").lower()
    new_kind = "feature" if cur_kind == "proposal" else cur_kind
    base_labels = [lbl for lbl in (task.get("labels") or []) if not (cur_kind == "proposal" and str(lbl).lower() == "proposal")]
    labels = sanitize_labels([*base_labels, "enhancement"])
    labels = set_exclusive_label(labels, "status:", "status:ai-ready")
    updated = store.upsert_task(
        {
            "task_id": task["task_id"],
            "status": "queued",
            "kind": new_kind,
            "labels": labels,
        }
    )
    msg = f"Approved proposal `{key}` for Autopilot queue by `{reviewer}`."
    clean_note = str(note or "").strip()
    if clean_note:
        msg += f"\n\nNote: {clean_note}"
    store.add_comment(key, msg, author=reviewer or "user", visibility="internal", kind="approval")
    return {"ok": True, "task": store.get_task(str(updated["task_id"])) or updated}


def create_idea(
    store: UnifiedScrumStore,
    payload: dict[str, Any],
) -> dict[str, Any]:
    """Quick-capture a brainstorming idea into the Idea Inbox (dashboard or Telegram)."""
    text = str(payload.get("text") or payload.get("body") or payload.get("prompt") or "").strip()
    title = str(payload.get("title") or text[:80] or "Untitled Idea").strip()[:200]
    if not text:
        text = title
    tags = [str(t).strip().lower() for t in (payload.get("tags") or []) if str(t).strip()][:12]
    source = str(payload.get("source") or "idea_inbox").strip()[:32]
    repo = str(payload.get("repo_full_name") or payload.get("repo") or "").strip()
    task = store.upsert_task(
        {
            "title": title,
            "prompt": text,
            "raw_prompt": text,
            "status": "idea",
            "kind": "idea",
            "priority": str(payload.get("priority") or "P3").upper(),
            "source": source,
            "repo_full_name": repo,
            "idea_tags": tags,
            "labels": sanitize_labels(["idea", *tags]),
        }
    )
    return {"ok": True, "idea": task}


def promote_idea(
    store: UnifiedScrumStore,
    key_or_id: str,
    *,
    target_status: str = "planned",
    priority: str | None = None,
    repo_full_name: str | None = None,
    executor: str | None = None,
) -> dict[str, Any]:
    """Promote an idea or triage item into planned/queued execution lane."""
    task = store.get_task(key_or_id)
    if not task:
        raise ValueError("task_not_found")
    st = target_status if target_status in ("triage", "backlog", "planned", "queued") else "planned"
    patch: dict[str, Any] = {"task_id": task["task_id"], "status": st}
    if str(task.get("kind") or "") == "idea":
        patch["kind"] = "task"
    if priority:
        patch["priority"] = str(priority).upper()
    if repo_full_name is not None:
        patch["repo_full_name"] = repo_full_name.strip()
    if executor:
        patch["executor"] = executor.strip().lower()
    updated = store.upsert_task(patch)
    key = str(updated.get("issue_key") or updated["task_id"])
    store.add_comment(key, f"Promoted from `{task.get('status')}` to `{st}`.", author="user", visibility="internal", kind="promotion")
    return {"ok": True, "task": store.get_task(str(updated["task_id"])) or updated}


def apply_triage_action(
    store: UnifiedScrumStore,
    key_or_id: str,
    action: str,
    *,
    note: str = "",
) -> dict[str, Any]:
    """Apply Plane-style triage decision: accept, duplicate, snooze, or decline."""
    task = store.get_task(key_or_id)
    if not task:
        raise ValueError("task_not_found")
    act = action.strip().lower()
    key = str(task.get("issue_key") or task["task_id"])
    if act == "accept":
        res = promote_idea(store, key, target_status="planned")
        if note.strip():
            store.add_comment(key, note.strip(), author="triage", visibility="internal", kind="triage")
        return res
    if act in ("duplicate", "decline"):
        labels = sanitize_labels([*(task.get("labels") or []), act])
        updated = store.upsert_task({"task_id": task["task_id"], "status": "done", "labels": labels, "progress_summary": f"Triaged: {act}"})
        store.add_comment(key, f"Triaged as `{act}`. {note.strip()}".strip(), author="triage", visibility="internal", kind="triage")
        return {"ok": True, "task": updated}
    if act == "snooze":
        updated = store.upsert_task({"task_id": task["task_id"], "status": "backlog", "progress_summary": "Snoozed from triage"})
        store.add_comment(key, f"Snoozed from triage. {note.strip()}".strip(), author="triage", visibility="internal", kind="triage")
        return {"ok": True, "task": updated}
    return {"ok": False, "error": f"invalid_triage_action:{act}"}
