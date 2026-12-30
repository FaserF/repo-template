"""Regression tests for unique faserf-agy-suite fixes layered on top of 3fcb5b60."""

from __future__ import annotations

import json
import subprocess
import sys
from pathlib import Path
from unittest.mock import MagicMock, patch

sys.path.insert(0, str(Path(__file__).resolve().parents[1] / "scripts"))

import autopilot_config as ap_cfg  # noqa: E402
import autopilot_git_ci as ap_ci  # noqa: E402
import hook_pre_invocation as h_pi  # noqa: E402
import mcp_build_handlers as mbh  # noqa: E402
import mcp_workflow_handlers as mwh  # noqa: E402
import quality_guards as qg  # noqa: E402


def test_build_status_truncates_tail_and_exits_fast_on_errors() -> None:
    calls = iter([
        {"job_id": "j1", "status": "running", "log_tail": [f"line {i} " + ("x" * 260) for i in range(50)]},
        {"job_id": "j1", "status": "succeeded", "exit_code": 0, "log_tail": [f"line {i} " + ("x" * 260) for i in range(50)]},
    ])
    mock_brc = MagicMock()
    mock_brc.get_job_status.side_effect = lambda _jid: next(calls)
    with patch.dict(sys.modules, {"build_runner_client": mock_brc}), patch.object(mbh.time, "sleep"):
        out = mbh.handle_build_tool("suite_build_status", {"action": "status", "job_id": "j1", "tail_lines": 5, "wait_s": 10})
    sc = out["structuredContent"]
    assert sc["status"] == "succeeded" and sc["log_tail_truncated"] is True
    assert len(sc["log_tail"]) == 5 and all(len(ln) <= 200 for ln in sc["log_tail"])

    # tail_lines=0 clamps to 1 (not default 20) and ok=False exits wait loop immediately.
    mock_brc.get_job_status.side_effect = lambda _jid: {"ok": False, "error": "not found", "log_tail": ["a", "b", "c"]}
    with patch.dict(sys.modules, {"build_runner_client": mock_brc}), patch.object(mbh.time, "sleep") as mock_sleep:
        err_out = mbh.handle_build_tool("suite_build_status", {"action": "status", "job_id": "missing", "tail_lines": 0, "wait_s": 30})
    assert not mock_sleep.called and len(err_out["structuredContent"]["log_tail"]) == 1

    # bool values must be rejected and uppercase terminal status exits wait_s loop immediately.
    mock_brc.get_job_status.side_effect = lambda _jid: {"job_id": "j2", "status": "SUCCEEDED", "log_tail": ["a", "b", "c", "d"]}
    with patch.dict(sys.modules, {"build_runner_client": mock_brc}), patch.object(mbh.time, "sleep") as mock_sleep:
        up_out = mbh.handle_build_tool("suite_build_status", {"action": "status", "job_id": "j2", "tail_lines": True, "wait_s": True})
    assert not mock_sleep.called and len(up_out["structuredContent"]["log_tail"]) == 4


def test_worktree_manage_rejects_empty_whitespace_or_escape_worker_id(tmp_path: Path) -> None:
    for action in ("create", "diff", "apply", "remove"):
        res = mwh.handle_workflow_mcp_tool("suite_worktree_manage", {"cwd": str(tmp_path), "action": action, "worker_id": "   "})
        assert res["structuredContent"]["ok"] is False
    res_bad = mwh.handle_workflow_mcp_tool("suite_worktree_manage", {"cwd": str(tmp_path), "action": "diff", "worker_id": "../escape"})
    assert res_bad["structuredContent"]["ok"] is False


def test_offload_hint_word_boundaries_and_domain_aliases() -> None:
    assert h_pi._detect_offload_hint("Keine Logik oder Ablauffehler im letzten Dialog mit login und catalog prüfen") == ""
    assert "OmniRoute" in h_pi._detect_offload_hint("Please inspect this long log traceback and summarize the root cause")
    assert "AGX" in h_pi._detect_offload_hint("Review Systemarchitektur and trade-offs for this Webrecherche service")
    doms = ap_cfg._extract_domains("Stelle sicher dass alles fehlt und jede Funktionalität prüfen")
    assert "incomplete-todos" in doms and "new-features" in doms
    assert "incomplete-todos" in ap_cfg._extract_domains("fehlende Tests prüfen")
    assert "incomplete-todos" not in ap_cfg._extract_domains("vollständig testen und megapixel kamera prüfen")
    assert "new-features" not in ap_cfg._extract_domains("bereits implementiert aber crasht")


def test_inspect_ci_handles_in_progress_stale_sha_timed_out_and_null_jobs(tmp_path: Path) -> None:
    (tmp_path / ".git").mkdir()
    runs_payload = [
        {"databaseId": 100 + i, "name": f"WF-{i}", "workflowName": f"WF-{i}", "conclusion": "success", "headBranch": "main", "headSha": "newsha", "url": f"https://ex/{i}"}
        for i in range(6)
    ] + [
        {"databaseId": 201, "name": "Linter", "workflowName": "Linter", "conclusion": "", "headBranch": "main", "headSha": "newsha", "url": "https://ex/201"},
        {"databaseId": 200, "name": "Linter", "workflowName": "Linter", "conclusion": "timed_out", "headBranch": "main", "headSha": "newsha", "url": "https://ex/200"},
        {"databaseId": 202, "name": "NullJobs", "workflowName": "NullJobs", "conclusion": "failure", "headBranch": "main", "headSha": "newsha", "url": "https://ex/202"},
        {"databaseId": 204, "name": "FlakyWF", "workflowName": "FlakyWF", "conclusion": "cancelled", "headBranch": "main", "headSha": "newsha", "url": "https://ex/204"},
        {"databaseId": 203, "name": "FlakyWF", "workflowName": "FlakyWF", "conclusion": "failure", "headBranch": "main", "headSha": "newsha", "url": "https://ex/203"},
        {"databaseId": 199, "name": "OldFail", "workflowName": "OldFail", "conclusion": "failure", "headBranch": "main", "headSha": "oldsha", "url": "https://ex/199"},
    ]

    def fake_run(cmd, cwd, timeout=30):
        if "list" in cmd and "run" in cmd:
            return subprocess.CompletedProcess(cmd, 0, json.dumps(runs_payload), "")
        if "--log-failed" in cmd:
            return subprocess.CompletedProcess(cmd, 0, "", "")
        if "jobs" in cmd and "200" in cmd:
            return subprocess.CompletedProcess(cmd, 0, json.dumps({"jobs": [{"name": "lint", "conclusion": "timed_out", "steps": [{"name": "i18n guard", "conclusion": "timed_out"}]}]}), "")
        if "jobs" in cmd and "202" in cmd:
            return subprocess.CompletedProcess(cmd, 0, "null", "")
        return subprocess.CompletedProcess(cmd, 0, "[]", "")

    with patch.object(ap_ci, "_run", side_effect=fake_run):
        cands = ap_ci.inspect_ci_and_pr_feedback(tmp_path)
    ids = [c["id"] for c in cands]
    assert ids == ["ci:200", "ci:202", "ci:203"]
    assert "i18n guard" in cands[0]["description"]


def test_staged_i18n_gate_respects_yaml_section_and_fails_closed_on_timeout(tmp_path: Path) -> None:
    (tmp_path / ".github").mkdir()
    kt = tmp_path / "Sample.kt"
    kt.write_text('Text("Hardcoded Label")\n', encoding="utf-8")
    (tmp_path / ".github" / "repo-config.yml").write_text("docs:\n  i18n: true\nfeatures:\n  i18n: false\n", encoding="utf-8")
    assert qg._check_staged_i18n(tmp_path, ["Sample.kt"]) == []
    assert qg._is_repo_i18n_enabled("features:  # comment\n  sub:\n    i18n: true\n") is False
    assert qg._is_repo_i18n_enabled("features:  # comment\n  i18n: true  # enabled\n") is True

    (tmp_path / ".github" / "repo-config.yml").write_text("features:\n  i18n: true\n", encoding="utf-8")
    fake_res = subprocess.CompletedProcess([], 1, "[ERROR] Sample.kt:1 Hardcoded Compose Text\n", "")
    with patch.object(qg.subprocess, "run", return_value=fake_res) as mock_run:
        errs = qg._check_staged_i18n(tmp_path, ["Sample.kt"])
    assert mock_run.called and mock_run.call_args[0][0][0] == sys.executable and "[ERROR]" in errs[0]

    with patch.object(qg.subprocess, "run", side_effect=subprocess.TimeoutExpired("check_i18n", 10)):
        to_errs = qg._check_staged_i18n(tmp_path, ["Sample.kt"])
    assert to_errs and "[I18N_CHECK_ERROR]" in to_errs[0]
