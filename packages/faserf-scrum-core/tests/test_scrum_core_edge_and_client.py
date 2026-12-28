"""Extended regression and coverage tests for faserf-scrum-core."""

from __future__ import annotations

import http.client
import json
import sys
import threading
import urllib.error
from pathlib import Path
from typing import Any
from unittest.mock import patch

import pytest

SRC = Path(__file__).resolve().parents[1] / "src"
if str(SRC) not in sys.path:
    sys.path.insert(0, str(SRC))

from faserf_scrum_core import (  # noqa: E402
    ScrumHttpClient,
    UnifiedScrumStore,
    build_agy_task_url,
    build_cevlon_board_url,
    build_cevlon_issue_url,
    build_sentinel_issue_url,
    build_task_jump_links,
    classify_version_channel,
    extract_internal_issue_refs,
    infer_area_labels,
    is_internal_only_task,
    is_valid_internal_key,
    normalize_labels,
    normalize_repo_slug,
    resolve_repo_prefix,
    sanitize_base_url,
    set_exclusive_label,
    severity_to_priority,
    severity_to_priority_label,
    status_to_label,
    strip_internal_issue_refs,
)
from faserf_scrum_core.schema import _translate_placeholders_mariadb  # noqa: E402
from faserf_scrum_core.version_map import (  # noqa: E402
    apply_channel_label,
    compute_commit_transition,
    compute_release_promotion,
)


def test_mariadb_placeholder_translator_preserves_literals() -> None:
    sql = "SELECT * FROM t WHERE a = ? AND note = 'why?' AND tag LIKE '%foo%' AND b = ?"
    assert _translate_placeholders_mariadb(sql) == (
        "SELECT * FROM t WHERE a = %s AND note = 'why?' AND tag LIKE '%%foo%%' AND b = %s"
    )
    assert _translate_placeholders_mariadb("SELECT 'it''s?' AS q, ?") == "SELECT 'it''s?' AS q, %s"


def test_keys_extended_extraction_and_stripping() -> None:
    assert normalize_repo_slug("https://github.com/FaserF/Cevlon.git") == "faserf/cevlon"
    assert normalize_repo_slug("") == ""
    assert is_valid_internal_key("CEV-1") is True
    assert is_valid_internal_key("CEV-0") is False
    assert is_valid_internal_key("UTF-8") is False
    assert is_valid_internal_key("CEV-1", valid_prefixes={"SEN"}) is False
    assert resolve_repo_prefix("FaserF/ha-app") == "SCR" or len(resolve_repo_prefix("FaserF/ha-app")) >= 2
    assert resolve_repo_prefix("FaserF/api") not in {"API"}

    refs = extract_internal_issue_refs("Fixes CEV-1, CEV-2 and SEN-3; relates to TPL-4 & NEX-5")
    assert refs["fixes"] == ["CEV-1", "CEV-2", "SEN-3"]
    assert refs["refs"] == ["TPL-4", "NEX-5"]
    stripped = strip_internal_issue_refs("fix: bug [CEV-1] (Fixes CEV-2 and SEN-3) refs TPL-4 UTF-8")
    assert all(k not in stripped for k in ("CEV-1", "CEV-2", "SEN-3", "TPL-4"))
    assert "UTF-8" in stripped


def test_labels_and_area_inference_coverage() -> None:
    assert normalize_labels('["Bug", "area:ci", "bug"]') == ["bug", "area:ci"]
    assert normalize_labels("not-json, bug, ui") == ["not-json", "bug", "ui"]
    assert normalize_labels("[broken") == ["[broken"]
    assert set_exclusive_label(["status:ai-ready", "bug"], "status:", None) == ["bug"]
    assert status_to_label("running") == "status:in-progress"
    assert severity_to_priority_label("critical") == "priority:p0"
    assert severity_to_priority_label("info") is None
    assert severity_to_priority("fatal") == "P0"
    assert severity_to_priority("warn") == "P2"
    assert severity_to_priority("debug") == "P3"

    areas = infer_area_labels([
        "web/src/App.tsx",
        "packages/foo/bar.py",
        "android-packages/core/Main.kt",
        ".github/workflows/ci.yml",
        "custom_components/demo/sensor.py",
    ])
    assert set(areas) == {"area:frontend", "area:backend", "area:android", "area:ci", "area:ha"}
    assert "area:android" in infer_area_labels("Android Compose APK")
    assert "area:ci" in infer_area_labels("GitHub Actions workflow")
    assert "area:ha" in infer_area_labels("Home Assistant integration")


def test_deep_links_edge_cases_and_userinfo_strip() -> None:
    assert sanitize_base_url("http://[::1]:8080/api/") == "http://[::1]:8080/api"
    assert sanitize_base_url("//evil.example.com/path") == ""
    assert build_cevlon_board_url("https://hub.example.org", repo="FaserF/Cevlon", status="planned") == (
        "https://hub.example.org/#/scrum?repo=FaserF%2FCevlon&status=planned"
    )
    assert build_cevlon_issue_url("", "") == "#/scrum"
    assert build_agy_task_url("") == ""
    assert build_sentinel_issue_url("https://sen.example.org", repo="FaserF/Cevlon") == (
        "https://sen.example.org?repo=FaserF%2FCevlon"
    )
    links = build_task_jump_links(
        {
            "issue_key": "CEV-1",
            "issue_url": "https://user:pass@github.com/FaserF/Cevlon/issues/1",
            "issue_number": 1,
            "pr_url": "https://github.com/FaserF/Cevlon/pull/2",
            "release_url": "https://evil.example.com/rel",
        }
    )
    assert "github_issue" not in links
    assert links["github_pr"] == "https://github.com/FaserF/Cevlon/pull/2"
    assert "github_release" not in links


def test_version_map_build_metadata_and_monotonic_comments() -> None:
    assert classify_version_channel("1.2.3+build.1") == "stable"
    assert classify_version_channel("1.2.3-rc.1+abc") == "rc"
    assert classify_version_channel("1.2.3-nightly.2") == "dev"
    assert classify_version_channel("1.2.3-alpha.1") == "beta"
    assert classify_version_channel(None) == "unknown"
    assert apply_channel_label(["fixed:stable"], "dev") == ["fixed:stable"]
    assert apply_channel_label(["bug"], "invalid") == ["bug"]

    done_task = {
        "issue_key": "CEV-9",
        "status": "done",
        "fixed_channel": "stable",
        "labels": ["fixed:stable"],
    }
    patch_c, cmt_c = compute_commit_transition(done_task, sha="abc1234", message="   \n  ", action="fixes")
    assert "status" not in patch_c
    assert "Channel: `stable`" in cmt_c and "Status: `done`" in cmt_c

    patch_r, cmt_r = compute_release_promotion(done_task, version="1.0.0-beta.1", channel="beta")
    assert "fixed_channel" not in patch_r
    assert "done (`fixed:stable`)" in cmt_r


def test_post_done_recurrence_and_cross_repo_release_isolation(tmp_path: Path) -> None:
    store = UnifiedScrumStore(sqlite_path=tmp_path / "scrum.db")
    r1 = store.report_internal_issue({"repo": "FaserF/ha", "title": "Crash A", "fingerprint": "fp-same", "app_version": "1.0.0"})
    assert r1["issue_key"] == "HAX-1" or r1["issue_key"].endswith("-1")
    store.upsert_task({"task_id": r1["task_id"], "status": "done", "fixed_channel": "stable"})

    # Recurrence after "done" must create a NEW task instead of overwriting the closed task
    r2 = store.report_internal_issue({"repo": "FaserF/ha", "title": "Crash A returns", "fingerprint": "fp-same", "app_version": "1.1.0"})
    assert r2["task_id"] != r1["task_id"]
    assert r2["commented"] is False and r2["occurrence_count"] == 1
    assert store.get_task(r1["task_id"])["status"] == "done"  # type: ignore[index]

    # Exact repo match in promote_release_event must NOT promote FaserF/ha-sentinel when releasing FaserF/ha
    t_ha = store.upsert_task({"repo_full_name": "FaserF/ha", "title": "HA fix", "status": "awaiting_release"})
    t_sen = store.upsert_task({"repo_full_name": "FaserF/ha-sentinel", "title": "Sentinel fix", "status": "awaiting_release"})
    promo = store.promote_release_event(repo_full_name="FaserF/ha", version="2.0.0", channel="stable")
    assert t_ha["issue_key"] in promo["promoted"]
    assert t_sen["issue_key"] not in promo["promoted"]
    assert store.get_task(t_sen["task_id"])["status"] == "awaiting_release"  # type: ignore[index]

    # Empty repo with no issue_keys must NOT promote everything
    assert store.promote_release_event(repo_full_name="", version="9.9.9", channel="stable")["promoted"] == []


def test_commit_event_fallback_prefix_and_store_crud(tmp_path: Path) -> None:
    store = UnifiedScrumStore(sqlite_path=tmp_path / "scrum.db")
    assert store.backend_info()["backend"] == "sqlite"
    assert store.set_repo_prefixes({"FaserF/bad": "API", "FaserF/good": "GOO"})["faserf/good"] == "GOO"
    assert "faserf/bad" not in store.get_repo_prefixes()

    t = store.upsert_task({"repo_full_name": "FaserF/custom-demo-app", "title": "Demo bug", "prompt": "NeedleTerm", "status": "planned"})
    key = t["issue_key"]
    assert key.startswith("CDE-")
    res = store.record_commit_event(
        repo_full_name="FaserF/custom-demo-app",
        branch="main",
        repo_version="0.1.0-dev1",
        commits=[{"sha": "deadbeef123", "message": f"fix: resolve {key}"}],
    )
    assert res["updated"] == [key]

    # Search `q` runs in SQL before LIMIT
    for i in range(5):
        store.upsert_task({"repo_full_name": "FaserF/custom-demo-app", "title": f"Noise {i}", "status": "backlog"})
    found = store.list_tasks(q="needleterm", limit=1)
    assert len(found) == 1 and found[0]["issue_key"] == key

    # Proposal approval handles note=None and removes "proposal" label
    prop = store.upsert_task({"title": "Epic", "kind": "proposal", "status": "planned", "labels": ["proposal"]})
    assert store.approve_proposal(prop["issue_key"], note=None)["ok"] is True  # type: ignore[arg-type]
    updated = store.get_task(prop["issue_key"])
    assert updated is not None and "proposal" not in updated["labels"] and "enhancement" in updated["labels"]
    assert store.approve_proposal(prop["issue_key"])["ok"] is False
    with pytest.raises(ValueError, match="task_not_found"):
        store.approve_proposal("MISSING-999")

    # Subtasks, comments, open internal issues, explicit key counter advance, delete
    sub = store.add_subtask(key, "Write tests")
    store.update_subtask(sub["subtask_id"], status="done", acp_queue_id="q1")
    cmt = store.add_comment(key, "Looks good", visibility="external")
    store.mark_comment_synced(cmt["comment_id"], "gh_42")
    assert store.list_comments(key, unsynced_only=True)[0]["comment_id"] != cmt["comment_id"]
    open_res = store.list_open_internal_issues(repo="FaserF/Cevlon")
    assert open_res["ok"] is True and is_internal_only_task({"source": "manual"}) is False
    store.upsert_task({"repo_full_name": "FaserF/Cevlon", "issue_key": "CEV-10", "title": "Seed"})
    assert store.allocate_issue_key("FaserF/Cevlon") == "CEV-11"
    assert store.delete_task(key) is True
    assert store.get_task(key) is None


def test_concurrent_key_allocation_is_unique(tmp_path: Path) -> None:
    store = UnifiedScrumStore(sqlite_path=tmp_path / "scrum.db")
    keys: list[str] = []
    lock = threading.Lock()

    def worker() -> None:
        for _ in range(10):
            k = store.allocate_issue_key("FaserF/Cevlon")
            with lock:
                keys.append(k)

    threads = [threading.Thread(target=worker) for _ in range(4)]
    for th in threads:
        th.start()
    for th in threads:
        th.join()
    assert len(keys) == 40 and len(set(keys)) == 40


class _FakeResp:
    def __init__(self, body: bytes) -> None:
        self._body = body

    def read(self, amt: int = -1) -> bytes:
        return self._body if amt < 0 else self._body[:amt]

    def __enter__(self) -> _FakeResp:
        return self

    def __exit__(self, *args: Any) -> None:
        return None


def test_scrum_http_client_security_and_error_handling() -> None:
    assert ScrumHttpClient("file:///etc/passwd").get_state()["error"] == "missing_or_invalid_scrum_url"
    cli = ScrumHttpClient("https://user:pass@hub.example.org:8443/?x=1", token="tok")
    assert cli.base_url == "https://hub.example.org:8443"

    with patch.object(cli._opener, "open", return_value=_FakeResp(json.dumps({"ok": True}).encode("utf-8"))):
        assert cli.get_state() == {"ok": True}
        assert cli.upsert_task({"title": "A"}) == {"ok": True}
        assert cli.add_comment("CEV-1", "hi") == {"ok": True}
        assert cli.report_issue({"title": "bug"}) == {"ok": True}
        assert cli.list_open_issues(repo="FaserF/Cevlon", limit=500) == {"ok": True}
        assert cli.record_commits(repo_full_name="FaserF/Cevlon", commits=[]) == {"ok": True}
        assert cli.promote_release(repo_full_name="FaserF/Cevlon", version="1.0.0", issue_keys=["CEV-1"]) == {"ok": True}

    with patch.object(cli._opener, "open", side_effect=http.client.RemoteDisconnected("bye")):
        res = cli.get_state()
        assert res["ok"] is False and "bye" in res["error"]

    err = urllib.error.HTTPError("https://hub.example.org", 401, "Unauthorized", {}, None)  # type: ignore[arg-type]
    with patch.object(cli._opener, "open", side_effect=err):
        assert "HTTP 401" in cli.get_state()["error"]
