"""Unit tests for faserf-scrum-core: keys, labels, deep links, dedup, commit & release mapping."""

from __future__ import annotations

import sys
from pathlib import Path

SRC = Path(__file__).resolve().parents[1] / "src"
if str(SRC) not in sys.path:
    sys.path.insert(0, str(SRC))

from faserf_scrum_core import (  # noqa: E402
    UnifiedScrumStore,
    build_task_jump_links,
    classify_version_channel,
    extract_internal_issue_refs,
    is_internal_only_task,
    resolve_repo_prefix,
    sanitize_base_url,
    sanitize_labels,
    strip_internal_issue_refs,
)


def test_repo_prefix_resolution_and_blocklist() -> None:
    assert resolve_repo_prefix("FaserF/Cevlon") == "CEV"
    assert resolve_repo_prefix("FaserF/smarthome-launcher") == "CEV"
    assert resolve_repo_prefix("FaserF/ha-sentinel") == "SEN"
    assert resolve_repo_prefix("FaserF/repo-template") == "TPL"
    assert resolve_repo_prefix("FaserF/hassio-addons") == "ADD"
    assert resolve_repo_prefix("FaserF/ha-agy-headless") == "AGY"
    assert resolve_repo_prefix("FaserF/custom-demo-app") == "CDE"
    assert resolve_repo_prefix("FaserF/foo-bar-baz") == "FBB"
    assert resolve_repo_prefix("FaserF/custom", custom_map={"FaserF/custom": "CUS"}) == "CUS"


def test_extract_and_strip_internal_issue_refs() -> None:
    msg = "fix(ui): repair focus ring (Fixes CEV-42, SEN-7) refs TPL-3 UTF-8 SHA-256 #111"
    refs = extract_internal_issue_refs(msg)
    assert refs["fixes"] == ["CEV-42", "SEN-7"]
    assert refs["refs"] == ["TPL-3"]
    assert refs["all"] == ["CEV-42", "SEN-7", "TPL-3"]
    stripped = strip_internal_issue_refs(msg)
    assert "CEV-42" not in stripped and "SEN-7" not in stripped and "TPL-3" not in stripped
    assert "UTF-8" in stripped and "SHA-256" in stripped and "#111" in stripped


def test_canonical_labels_and_mutual_exclusion() -> None:
    cleaned = sanitize_labels(
        ["bug", "auto-reported", "ai:ready", "status:in-progress", "status:in-review", "fixed:dev", "fixed:stable", "priority:p1", "priority:p0", "area:addon/antigravity-headless"]
    )
    assert "auto-reported" not in cleaned
    assert "ai:ready" not in cleaned
    assert "status:in-review" in cleaned and "status:in-progress" not in cleaned
    assert "fixed:stable" in cleaned and "fixed:dev" not in cleaned
    assert "priority:p0" in cleaned and "priority:p1" not in cleaned
    assert "area:addon/antigravity-headless" in cleaned


def test_deep_links_sanitize_secrets() -> None:
    assert sanitize_base_url("https://user:pass@hub.example.org:8090/?token=secret#foo") == "https://hub.example.org:8090"
    assert sanitize_base_url("javascript:alert(1)") == ""
    assert sanitize_base_url("/ha-sentinel?x=1") == "/ha-sentinel"

    links = build_task_jump_links(
        {"issue_key": "CEV-42", "repo_full_name": "FaserF/Cevlon", "session_id": "sess_1", "issue_url": "https://github.com/FaserF/Cevlon/issues/1", "issue_number": 1},
        {"cevlon_board_url": "https://hub.example.org", "agy_headless_url": "https://agy.example.org", "ha_sentinel_url": "/ha-sentinel"},
    )
    assert links["cevlon"] == "https://hub.example.org/#/scrum/CEV-42"
    assert links["agy"] == "https://agy.example.org?task=CEV-42&session=sess_1"
    assert "issue=CEV-42" in links["sentinel"]
    assert links["github_issue"] == "https://github.com/FaserF/Cevlon/issues/1"


def test_classify_version_channel() -> None:
    assert classify_version_channel("1.2.3-dev1") == "dev"
    assert classify_version_channel("1.2.3-beta.2") == "beta"
    assert classify_version_channel("1.2.3b1") == "beta"
    assert classify_version_channel("1.2.3-rc.1") == "rc"
    assert classify_version_channel("1.2.3") == "stable"
    assert classify_version_channel("v2.0.0.1") == "stable"


def test_issue_key_allocation_dedup_and_internal_only_guard(tmp_path: Path) -> None:
    store = UnifiedScrumStore(sqlite_path=tmp_path / "scrum.db")
    r1 = store.report_internal_issue(
        {"repo": "FaserF/Cevlon", "title": "Crash in audio api", "body": "Stacktrace", "fingerprint": "abc123def456", "severity": "error", "app_version": "0.9.1-dev1", "source_app": "Cevlon"}
    )
    assert r1["issue_key"] == "CEV-1" and r1["commented"] is False
    assert "priority:p1" in r1["labels"] and "status:ai-ready" in r1["labels"] and "auto-reported" not in r1["labels"]

    r2 = store.report_internal_issue(
        {"repo": "FaserF/Cevlon", "title": "Crash in audio api", "body": "Stacktrace 2", "fingerprint": "abc123def456", "severity": "error", "app_version": "0.9.2-dev0", "source_app": "Cevlon"}
    )
    assert r2["issue_key"] == "CEV-1" and r2["commented"] is True and r2["occurrence_count"] == 2
    task = store.get_task("cev-1")
    assert task is not None and is_internal_only_task(task) is True
    assert task["affected_versions"] == ["0.9.1-dev1", "0.9.2-dev0"]
    assert task["comments"][0]["visibility"] == "internal"

    assert store.report_internal_issue({"repo": "FaserF/ha-sentinel", "title": "Webhook 500", "fingerprint": "sen1"})["issue_key"] == "SEN-1"
    assert store.report_internal_issue({"repo": "FaserF/Cevlon", "title": "Second issue", "fingerprint": "cev2"})["issue_key"] == "CEV-2"


def test_commit_and_release_monotonic_lifecycle(tmp_path: Path) -> None:
    store = UnifiedScrumStore(sqlite_path=tmp_path / "scrum.db")
    key = store.report_internal_issue({"repo": "FaserF/Cevlon", "title": "Focus bug", "fingerprint": "f1"})["issue_key"]

    ref_res = store.record_commit_event(repo_full_name="FaserF/Cevlon", branch="feat/focus", repo_version="0.9.2-dev0", commits=[{"sha": "1111111aaaa", "message": f"chore: inspect {key}"}])
    assert ref_res["referenced"] == [key] and store.get_task(key)["status"] != "awaiting_release"

    fix_res = store.record_commit_event(repo_full_name="FaserF/Cevlon", branch="main", repo_version="0.9.2-dev1", commits=[{"sha": "2222222bbbb", "message": f"fix(ui): repair focus\n\nFixes {key}"}])
    assert fix_res["updated"] == [key]
    t = store.get_task(key)
    assert t["status"] == "awaiting_release" and t["fixed_channel"] == "dev" and "fixed:dev" in t["labels"]
    assert "status:ai-ready" not in t["labels"]

    store.promote_release_event(repo_full_name="FaserF/Cevlon", version="0.9.2-beta.1", channel="beta", tag="v0.9.2-beta.1")
    t = store.get_task(key)
    assert t["status"] == "awaiting_release" and t["fixed_channel"] == "beta" and "fixed:beta" in t["labels"] and "fixed:dev" not in t["labels"]

    store.promote_release_event(repo_full_name="FaserF/Cevlon", version="0.9.2", channel="stable", tag="v0.9.2")
    t = store.get_task(key)
    assert t["status"] == "done" and t["fixed_channel"] == "stable" and "fixed:stable" in t["labels"]

    store.record_commit_event(repo_full_name="FaserF/Cevlon", branch="backport", repo_version="0.9.1-dev2", commits=[{"sha": "3333333cccc", "message": f"fix: tweak Fixes {key}"}])
    t = store.get_task(key)
    assert t["status"] == "done" and t["fixed_channel"] == "stable" and "fixed:stable" in t["labels"]


def test_proposal_fields_and_approve_transition(tmp_path: Path) -> None:
    store = UnifiedScrumStore(sqlite_path=tmp_path / "scrum.db")
    labels = sanitize_labels(["proposal", "area:backend", "bogus-tag"])
    assert "proposal" in labels and "area:backend" in labels and "bogus-tag" not in labels

    created = store.upsert_task(
        {
            "title": "Epic: Real-time telemetry sync",
            "prompt": "Plan WebSocket delta sync",
            "repo_full_name": "FaserF/Cevlon",
            "kind": "proposal",
            "status": "planned",
            "labels": ["proposal", "area:backend"],
            "complexity_tier": "complex_epic",
            "sanity_score": 0.84,
            "design_spec_md": "## Spec\n- Add delta cursor",
            "autopilot_session_id": "ap_test123",
        }
    )
    assert created["kind"] == "proposal"
    assert created["complexity_tier"] == "complex_epic"
    assert created["sanity_score"] == 0.84
    assert "## Spec" in created["design_spec_md"]
    assert created["autopilot_session_id"] == "ap_test123"

    approved = store.approve_proposal(created["issue_key"], reviewer="fabian", note="Ship it")
    assert approved["ok"] is True
    task = approved["task"]
    assert task["status"] == "queued"
    assert task["kind"] == "feature"
    assert "status:ai-ready" in task["labels"]
    assert "enhancement" in task["labels"]
    assert any(c["kind"] == "approval" for c in task["comments"])
