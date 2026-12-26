"""Unit tests for universal 6-pillar /swarm-review planner, scanner, CLI, and MCP tools."""

from __future__ import annotations

import json
import sys
from pathlib import Path

SUITE_ROOT = Path(__file__).resolve().parent.parent
sys.path.insert(0, str(SUITE_ROOT / "scripts"))

import config_store  # noqa: E402
import mcp_server  # noqa: E402
import suite_cli  # noqa: E402
import swarm_review  # noqa: E402


def _make_sample_repo(tmp_path: Path) -> Path:
    repo = tmp_path / "demo-ha-repo"
    (repo / "custom_components" / "demo").mkdir(parents=True)
    (repo / "frontend").mkdir(parents=True)
    (repo / ".github" / "workflows").mkdir(parents=True)
    (repo / "tests").mkdir(parents=True)
    (repo / "hacs.json").write_text('{"name":"Demo"}', encoding="utf-8")
    (repo / "README.md").write_text("# Demo\n[Broken](./missing-doc.md)\n", encoding="utf-8")
    (repo / "pyproject.toml").write_text(
        '[project]\nname = "demo"\ndependencies = [\n  "pytest-asyncio==1.5.0",\n  "aiohttp>=3.14",\n]\n',
        encoding="utf-8",
    )
    (repo / "custom_components" / "demo" / "client.py").write_text(
        "\n".join(
            [
                "# TODO: handle retry properly",
                "def run():",
                "    try:",
                "        x = 1",
                "    except Exception as e:",
                "        raise e",
                "    try:",
                "        y = 2",
                "    except Exception: pass",
                "    host = '" + "100." + "64.0.9'",
                "    p = '/ro" + "ot/secret.txt'",
                *(f"v{i} = {i}" for i in range(505)),
            ]
        ),
        encoding="utf-8",
    )
    (repo / "frontend" / "app.css").write_text(
        ".box{animation:fade 1s ease;color:#111;background:#222;border-color:#333;outline:#444;fill:#555;stroke:#666}\n",
        encoding="utf-8",
    )
    (repo / "frontend" / "package.json").write_text('{"name":"demo-fe"}', encoding="utf-8")
    (repo / ".github" / "workflows" / "ci.yml").write_text(
        "name: CI\non: push\njobs:\n  test:\n    runs-on: ubuntu-latest\n    permissions: write-all\n    steps:\n      - uses: actions/checkout@v4\n",
        encoding="utf-8",
    )
    return repo


def test_detect_and_scan_catches_all_six_pillars(tmp_path: Path) -> None:
    repo = _make_sample_repo(tmp_path)
    profile = swarm_review.detect_repo_profile(repo)
    assert profile["repo_type"] == "ha-integration"
    assert profile["has_ui"] is True
    assert "npm --prefix frontend run build" in profile["verify_commands"]

    signals = swarm_review.scan_repo_signals(repo, profile)
    assert any("prefers-reduced-motion" in h for h in signals["ui-ux-motion"]["hits"])
    assert any("raw hex" in h for h in signals["ui-ux-motion"]["hits"])
    assert any("unpinned action" in h for h in signals["security-guard"]["hits"])
    assert any("write-all" in h for h in signals["security-guard"]["hits"])
    assert any("Tailscale" in h or "IP literal" in h for h in signals["security-guard"]["hits"])
    assert any("broken relative link" in h for h in signals["docs-readme"]["hits"])
    assert any("AGENTS.md" in h for h in signals["docs-readme"]["hits"])
    assert any("ha-marketplace:exclude" in h for h in signals["docs-readme"]["hits"])
    assert any("TODO" in h for h in signals["feature-parity"]["hits"])
    assert any("500-line" in h for h in signals["bugs-logic-flow"]["hits"])
    assert any("raise e" in h for h in signals["bugs-logic-flow"]["hits"])
    assert any("except: pass" in h for h in signals["bugs-logic-flow"]["hits"])
    assert any("pytest-asyncio" in h for h in signals["bugs-logic-flow"]["hits"])
    assert any("timeout-minutes" in h for h in signals["ci-tests-coverage"]["hits"])
    assert any("outdated action" in h for h in signals["ci-tests-coverage"]["hits"])


def test_plan_swarm_review_official_pattern_and_aliases(tmp_path: Path) -> None:
    repo = _make_sample_repo(tmp_path)
    cfg = config_store.default_config()
    plan = swarm_review.plan_swarm_review(repo, pillars="ui,sec,ci", mode="autopilot", cfg=cfg)
    assert plan["pillars"] == ["ui-ux-motion", "security-guard", "ci-tests-coverage"]
    assert len(plan["phase1_audits"]) == 3
    assert len(plan["phase3_fixers"]) == 3
    assert plan["enable_monitor"] is True
    assert plan["enable_final_reviewer"] is True
    sp = plan["swarm_pane_plan"]
    pfx = plan["worker_prefix"]
    assert f"{pfx}-monitor" in sp["tasks"]
    assert f"{pfx}-verifier" in sp["tasks"]
    assert f"{pfx}-reviewer" in sp["tasks"]
    assert all(len(t["tasks"]) > 0 for t in sp["threads"])


def test_run_swarm_review_dry_run_and_mocked_dispatch(tmp_path: Path, monkeypatch) -> None:
    repo = _make_sample_repo(tmp_path)
    dry = swarm_review.run_swarm_review(repo, pillars="bugs,docs", dry_run=True, cfg=config_store.default_config())
    assert dry["dry_run"] is True
    assert "## Swarm Review" in dry["markdown"]
    assert "`bugs-logic-flow`" in dry["markdown"]

    captured: dict = {}

    def _fake_dispatch(goal, *, subtasks=None, **kwargs):
        captured["subtasks"] = subtasks
        captured["repo"] = kwargs.get("repo")
        return {
            "ok": False,
            "results": [
                {"id": "audit-bugs-logic-flow", "ok": True, "backend_used": "omniroute", "needs_local_fallback": False, "output": "Found raise e"},
                {"id": "audit-docs-readme", "ok": False, "backend_used": "local_flash", "needs_local_fallback": True, "output": "fallback needed"},
            ],
            "fallback_tasks": [{"id": "audit-docs-readme"}],
        }

    monkeypatch.setattr(swarm_review, "dispatch_fswarm", _fake_dispatch)
    res = swarm_review.run_swarm_review(repo, pillars="bugs,docs", dry_run=False, cfg=config_store.default_config())
    assert len(captured["subtasks"]) == 1
    assert captured["subtasks"][0]["id"].endswith("-audit-docs-readme")
    assert len(res["native_swarm_audits"]) == 1
    assert res["native_swarm_audits"][0]["pillar"] == "bugs-logic-flow"
    assert captured["repo"] == str(repo.resolve())
    assert "LOCAL_FALLBACK" in res["markdown"]
    assert "Found raise e" in res["markdown"]


def test_cli_and_mcp_swarm_review_entrypoints(tmp_path: Path, capsys) -> None:
    repo = _make_sample_repo(tmp_path)
    rc = suite_cli.main(["review", "plan", str(repo), "--pillars", "ui,ci"])
    assert rc == 0
    out = json.loads(capsys.readouterr().out)
    assert out["pillars"] == ["ui-ux-motion", "ci-tests-coverage"]

    rc2 = suite_cli.main(["review", "run", str(repo), "--pillars", "docs", "--dry-run", "--format", "markdown"])
    assert rc2 == 0
    md = capsys.readouterr().out
    assert "## Swarm Review" in md

    resp = mcp_server.handle_request(
        {"jsonrpc": "2.0", "id": 11, "method": "tools/call", "params": {"name": "suite_swarm_review_plan", "arguments": {"repo_path": str(repo), "pillars": "security"}}}
    )
    assert resp is not None
    assert resp["result"]["structuredContent"]["pillars"] == ["security-guard"]


def test_modular_archetype_profiles_and_efficiency_signals(tmp_path: Path) -> None:
    cfg = config_store.default_config()

    # 1. ha-config repo -> auto-selects ha-live-ops, skips SPA ui-ux-motion & feature-parity
    ha_repo = tmp_path / "ha-conf"
    ha_repo.mkdir()
    (ha_repo / "configuration.yaml").write_text("homeassistant:\n", encoding="utf-8")
    (ha_repo / "automations.yaml").write_text("- trigger:\n    - platform: time_pattern\n      minutes: '/1'\n", encoding="utf-8")
    ha_plan = swarm_review.plan_swarm_review(ha_repo, pillars="all", cfg=cfg)
    assert ha_plan["repo_profile"]["repo_type"] == "ha-config"
    assert "ha-live-ops" in ha_plan["pillars"]
    assert "efficiency-power" in ha_plan["pillars"]
    assert "ui-ux-motion" in ha_plan["skipped_pillars"]
    assert any("time_pattern" in h for h in ha_plan["signals"]["ha-live-ops"]["hits"])
    assert any("tight poll" in h for h in ha_plan["signals"]["efficiency-power"]["hits"])

    # 2. jellyfin-plugin repo -> auto-selects jellyfin-live-ops + flags .Result blocking call
    jf_repo = tmp_path / "jf-plug"
    jf_repo.mkdir()
    (jf_repo / "Plugin.csproj").write_text('<Project><ItemGroup><PackageReference Include="Jellyfin.Controller" Version="10.10.0" /></ItemGroup></Project>', encoding="utf-8")
    (jf_repo / "Service.cs").write_text("public string Load() { return FetchAsync().Result; }\n", encoding="utf-8")
    jf_plan = swarm_review.plan_swarm_review(jf_repo, pillars="all", cfg=cfg)
    assert jf_plan["repo_profile"]["repo_type"] == "jellyfin-plugin"
    assert "jellyfin-live-ops" in jf_plan["pillars"]
    assert "ui-ux-motion" in jf_plan["skipped_pillars"]
    assert any(".Result" in h for h in jf_plan["signals"]["jellyfin-live-ops"]["hits"])

    # 3. android-app repo -> keeps ui-ux-motion + efficiency-power + detects WakeLock
    and_repo = tmp_path / "android-app"
    (and_repo / "app" / "src" / "main").mkdir(parents=True)
    (and_repo / "settings.gradle.kts").write_text('rootProject.name = "launcher"\n', encoding="utf-8")
    (and_repo / "app" / "src" / "main" / "Worker.kt").write_text("val wl = pm.newWakeLock(1, \"tag\"); wl.acquire()\n", encoding="utf-8")
    and_plan = swarm_review.plan_swarm_review(and_repo, pillars="all", cfg=cfg)
    assert and_plan["repo_profile"]["repo_type"] == "android-app"
    assert "ui-ux-motion" in and_plan["pillars"]
    assert "efficiency-power" in and_plan["pillars"]
    assert any("wake-lock" in h for h in and_plan["signals"]["efficiency-power"]["hits"])

    # 4. pure backend python repo -> skips ui-ux-motion automatically
    py_repo = tmp_path / "py-lib"
    py_repo.mkdir()
    (py_repo / "pyproject.toml").write_text('[project]\nname="pylib"\n', encoding="utf-8")
    py_plan = swarm_review.plan_swarm_review(py_repo, pillars="all", cfg=cfg)
    assert py_plan["repo_profile"]["repo_type"] == "python"
    assert "ui-ux-motion" in py_plan["skipped_pillars"]


def test_reusable_caller_workflow_not_flagged_for_timeout(tmp_path: Path) -> None:
    repo = tmp_path / "caller-repo"
    (repo / ".github" / "workflows").mkdir(parents=True)
    (repo / ".github" / "workflows" / "caller.yml").write_text(
        "name: Caller\non: push\nconcurrency:\n  group: x\n  cancel-in-progress: true\njobs:\n  run:\n    uses: ./.github/workflows/reusable-ci.yml\n",
        encoding="utf-8",
    )
    sigs = swarm_review.scan_repo_signals(repo)
    assert not any("timeout-minutes" in h for h in sigs["ci-tests-coverage"]["hits"])


def test_v141_hybrid_first_prefix_and_test_vendor_detection(tmp_path: Path, monkeypatch) -> None:
    repo = tmp_path / "smarthome-launcher"
    (repo / "app" / "src" / "main").mkdir(parents=True)
    (repo / "app" / "src" / "test").mkdir(parents=True)
    (repo / "ui").mkdir(parents=True)
    (repo / "settings.gradle.kts").write_text('rootProject.name = "sl"\n', encoding="utf-8")
    (repo / "app" / "src" / "main" / "Main.kt").write_text("fun main() {}\n", encoding="utf-8")
    (repo / "app" / "src" / "test" / "MainTest.kt").write_text("class MainTest {}\n", encoding="utf-8")
    (repo / "ui" / "ui-core.js").write_text("eval('x');\n" * 520, encoding="utf-8")

    cfg = config_store.default_config()
    cfg["modules"]["relay"]["mode"] = "off"
    monkeypatch.setattr(swarm_review, "resolve_execution_mode", lambda *_a, **_kw: "hybrid_native_swarm")
    plan = swarm_review.plan_swarm_review(repo, pillars="all", cfg=cfg)
    assert plan["worker_prefix"] == "sl"
    assert plan["is_external_repo"] is True
    assert plan["repo_profile"]["has_tests"] is True
    assert plan["signals"]["ci-tests-coverage"]["test_files"] == 1
    assert not any("ui-core.js" in h for h in plan["signals"]["bugs-logic-flow"]["hits"])
    assert all(f["workspace"] == "inherit" and f["disjoint_ownership_required"] for f in plan["phase3_fixers"])
    by_pillar = {a["pillar"]: a["execution"] for a in plan["phase1_audits"]}
    assert by_pillar["docs-readme"] == "fswarm"
    assert by_pillar["security-guard"] == "fswarm"
    assert by_pillar["bugs-logic-flow"] == "native_swarm"
    assert any(k.startswith("sl-") for k in plan["swarm_pane_plan"]["tasks"])

    calls: list[list[dict]] = []

    def _fake_dispatch(_goal, *, subtasks, **_kw):
        calls.append(subtasks)
        return {"ok": True, "results": [], "fallback_tasks": []}

    monkeypatch.setattr(swarm_review, "dispatch_fswarm", _fake_dispatch)
    res = swarm_review.run_swarm_review(repo, pillars="all", cfg=cfg)
    assert len(calls) == 1
    assert {s["id"] for s in calls[0]} == {f"sl-audit-{p}" for p in plan["hybrid_offload_pillars"]}
    assert any(a["pillar"] == "bugs-logic-flow" for a in res["native_swarm_audits"])


def test_monorepo_balanced_scan_compose_ui_and_grounded_context(tmp_path: Path) -> None:
    repo = tmp_path / "big-mono"
    (repo / "app" / "src" / "main").mkdir(parents=True)
    (repo / "web").mkdir(parents=True)
    (repo / "server").mkdir(parents=True)
    (repo / "core").mkdir(parents=True)
    (repo / "settings.gradle.kts").write_text('rootProject.name = "big"\n', encoding="utf-8")
    (repo / "app" / "src" / "main" / "HomeScreen.kt").write_text(
        "@Composable\nfun HomeScreen() { val a by animateFloatAsState(1f) }\n// TODO: wire settings\n",
        encoding="utf-8",
    )
    (repo / "web" / "package.json").write_text('{"scripts":{"typecheck":"tsc","build":"vite build"}}', encoding="utf-8")
    (repo / "web" / "index.ts").write_text("export const x = 1;\n", encoding="utf-8")
    (repo / "server" / "app.py").write_text("def run():\n    raise NotImplementedError()\n", encoding="utf-8")
    # Create 700 files in core/ to verify round-robin traversal still catches web/ and server/
    for i in range(700):
        (repo / "core" / f"f{i:04d}.kt").write_text("val v = 1\n", encoding="utf-8")

    profile = swarm_review.detect_repo_profile(repo)
    assert profile["repo_type"] == "polyglot-monorepo"
    assert "android-app" in profile["archetypes"]
    assert {"kotlin/android", "javascript/typescript", "python"}.issubset(set(profile["languages"]))
    assert "npm --prefix web run typecheck" in profile["verify_commands"]

    sigs = swarm_review.scan_repo_signals(repo, profile)
    assert sigs["ui-ux-motion"]["ui_files"] >= 1
    assert sigs["ui-ux-motion"]["has_motion"] is True
    assert any("HomeScreen.kt" in h for h in sigs["feature-parity"]["hits"])
    assert any("server/app.py" in h for h in sigs["feature-parity"]["hits"])

    plan = swarm_review.plan_swarm_review(repo, pillars="feature-parity,security-guard", force_fswarm_mode="zero_host_dag")
    assert all("GROUNDED REPO EVIDENCE:" in a["prompt"] for a in plan["phase1_audits"])
    assert all(a["execution"] == "fswarm" for a in plan["phase1_audits"])
    sec = next(a for a in plan["phase1_audits"] if a["pillar"] == "security-guard")
    assert sec["domain"] == "security"
    assert "defensive" in sec["prompt"].lower()


def test_verify_review_outputs_flags_hallucinated_paths_and_comments(tmp_path: Path) -> None:
    import swarm_review_context

    (tmp_path / "README.md").write_text("<!-- start -->\n# Title\n<!-- end -->\n", encoding="utf-8")
    (tmp_path / "app.py").write_text("x = 1\n", encoding="utf-8")
    qr = swarm_review_context.verify_review_outputs(
        tmp_path,
        [
            {"id": "docs", "ok": True, "output": "README.md has unclosed comment missing --> on exclude-end"},
            {"id": "bugs", "ok": True, "output": "See `missing/fake_file.py` and `app.py`"},
        ],
    )
    assert qr["grounding_ok"] is False
    kinds = {f["kind"] for f in qr["flagged_hallucinations"]}
    assert "false_unclosed_comment" in kinds
    assert "missing_path" in kinds


def test_v141_cli_mcphub_call(monkeypatch, capsys) -> None:
    import suite_cli

    monkeypatch.setattr(suite_cli, "call_mcphub_tool", lambda name, args, timeout_s=30: {"ok": True, "tool": name, "args": args, "timeout": timeout_s})
    rc = suite_cli.main(["mcphub", "call", "jellyfin-info", '{"x":1}', "--timeout", "12"])
    assert rc == 0
    out = json.loads(capsys.readouterr().out)
    assert out == {"ok": True, "tool": "jellyfin-info", "args": {"x": 1}, "timeout": 12}


def test_wall_clock_budget_and_agx_ladder_shared_deadline(monkeypatch) -> None:
    import time

    import fswarm_orchestrator
    import fswarm_quality

    cfg = config_store.default_config()
    cfg["modules"]["fswarm"].update({"agx_tool": "agx-relay", "agx_status_tool": "agx-status", "agx_cancel_tool": "agx-cancel", "agx_model": "neon", "agx_model_ladder": ["neon", "helium", "auto"], "task_timeout_s": 15})
    clock = [100.0]
    monkeypatch.setattr(fswarm_quality.time, "monotonic", lambda: clock[0])
    seen_timeouts: list[int] = []

    def _slow_agx(tool: str, args: dict, timeout_s: int = 30):
        seen_timeouts.append(timeout_s)
        clock[0] += 7.0
        return {"ok": False, "error": "timeout"}

    try:
        fswarm_quality.exec_agx({"id": "t1"}, "audit", timeout_s=15, cfg=cfg, mcphub_fn=_slow_agx)
        raise AssertionError("Expected AGX ladder budget exhaustion")
    except RuntimeError:
        pass
    assert len(seen_timeouts) == 2  # 3rd model skipped once remaining budget <= 2s
    assert all(t <= 17 for t in seen_timeouts)

    # Dispatch enforces task_timeout_s & skips downstream backends when budget exhausted
    real_mono = time.monotonic
    dclock = [real_mono()]
    monkeypatch.setattr(fswarm_orchestrator.time, "monotonic", lambda: dclock[0])
    called: list[str] = []

    def _slow_exec(backend: str, *_a, timeout_s: int = 30, **_kw):
        called.append(f"{backend}:{timeout_s}")
        dclock[0] += 14.0
        raise RuntimeError("boom")

    monkeypatch.setattr(fswarm_orchestrator, "_exec_backend", _slow_exec)
    res = fswarm_orchestrator.dispatch_fswarm(
        "audit",
        subtasks=[{"id": "s1", "title": "Sec", "prompt": "check", "domain": "security", "read_only": True}],
        cfg=cfg, force_mode="zero_host_dag", strict_zero_host=True, persist=False, timeout_s=15,
    )
    assert res["ok"] is False
    assert res["results"][0]["needs_local_fallback"] is False
    assert res["results"][0]["strict_zero_host"] is True
    assert len(called) == 1
    assert any(a.get("skipped") == "budget_exhausted" for a in res["results"][0]["attempts"])


def test_run_swarm_review_strict_zero_host_and_cli_flags(tmp_path: Path, monkeypatch) -> None:
    repo = _make_sample_repo(tmp_path)
    seen: dict = {}

    def _fake_dispatch(_goal, *, subtasks, **kwargs):
        seen["kwargs"] = kwargs
        seen["subtasks"] = subtasks
        return {"ok": True, "results": [], "fallback_tasks": []}

    monkeypatch.setattr(swarm_review, "dispatch_fswarm", _fake_dispatch)
    res = swarm_review.run_swarm_review(
        repo, pillars="bugs,docs", strict_zero_host=True, timeout_s=60, cfg=config_store.default_config(),
    )
    assert res["native_swarm_audits"] == []
    assert seen["kwargs"]["strict_zero_host"] is True
    assert seen["kwargs"]["timeout_s"] == 60
    assert {s["id"].split("-audit-")[1] for s in seen["subtasks"]} == {"bugs-logic-flow", "docs-readme"}


def test_mcp_server_concurrent_ping_not_blocked_by_slow_tool(monkeypatch) -> None:
    import io
    import time

    def _slow_handle(req: dict):
        if req.get("method") == "tools/call":
            time.sleep(0.35)
            return {"jsonrpc": "2.0", "id": req["id"], "result": {"content": []}}
        return {"jsonrpc": "2.0", "id": req["id"], "result": {}}

    monkeypatch.setattr(mcp_server, "handle_request", _slow_handle)
    stdin_data = (
        json.dumps({"jsonrpc": "2.0", "id": 1, "method": "tools/call", "params": {"name": "slow"}}) + "\n"
        + json.dumps({"jsonrpc": "2.0", "id": 2, "method": "ping"}) + "\n"
    )
    buf = io.StringIO()
    monkeypatch.setattr(mcp_server.sys, "stdin", io.StringIO(stdin_data))
    monkeypatch.setattr(mcp_server.sys, "stdout", buf)
    assert mcp_server.main() == 0
    replies = [json.loads(line) for line in buf.getvalue().splitlines() if line.strip()]
    assert [r["id"] for r in replies] == [2, 1]


def test_lit_panel_ui_context_detects_ts_modules_and_hashed_utils(tmp_path: Path) -> None:
    import swarm_review_context

    panel_dir = tmp_path / "frontend" / "panel" / "src"
    panel_dir.mkdir(parents=True)
    (panel_dir / "index.ts").write_text('export const x = "agy-u-deadbe";\n', encoding="utf-8")
    (tmp_path / "frontend" / "package.json").write_text('{"name":"fe","dependencies":{"@faserf/ha-ui":"^11.0.0"}}', encoding="utf-8")
    prof = {"name": "demo", "repo_type": "ha-integration", "languages": ["python", "javascript/typescript"], "docs": []}
    bundle = swarm_review_context.build_pillar_context_bundle(tmp_path, prof, "ui-ux-motion", {"hits": [], "ui_files": 1})
    assert "frontend/panel/src (1 TS modules): index.ts" in bundle
    assert "hashed utility class references" in bundle


def test_regex_exec_ignored_and_lit_ts_ui_scanned_and_context_enriched(tmp_path: Path) -> None:
    repo = _make_sample_repo(tmp_path)
    (repo / "frontend" / "panel.ts").write_text(
        "@customElement('demo-panel')\nexport class DemoPanel {\n"
        "  static styles = css`:host { color:#111; background:#222; border:#333; fill:#444; stroke:#555; outline:#666; transition:opacity .2s; }`;\n"
        "  parse(s: string) { return /tab=([a-z]+)/i.exec(s); }\n}\n",
        encoding="utf-8",
    )
    (repo / "frontend" / "shared").mkdir(parents=True)
    (repo / "frontend" / "shared" / "old.ts").write_text("export const x = 1;\n", encoding="utf-8")
    profile = swarm_review.detect_repo_profile(repo)
    signals = swarm_review.scan_repo_signals(repo, profile)
    assert not any(".exec(" in h for h in signals["security-guard"]["hits"])
    assert any("frontend/panel.ts" in h for h in signals["ui-ux-motion"]["hits"])
    assert signals["ui-ux-motion"]["ui_files"] >= 1
    plan = swarm_review.plan_swarm_review(repo, pillars="ui,parity", cfg=config_store.default_config())
    ui_prompt = next(a["prompt"] for a in plan["phase1_audits"] if a["pillar"] == "ui-ux-motion")
    assert "frontend/shared/" in ui_prompt
    assert "demo-fe" in ui_prompt


def test_mcp_server_handles_broken_pipe(monkeypatch) -> None:
    import io

    class _BrokenOut:
        def write(self, _s: str) -> int:
            raise BrokenPipeError(32, "Broken pipe")

        def flush(self) -> None:
            pass

    monkeypatch.setattr(mcp_server.sys, "stdin", io.StringIO(json.dumps({"jsonrpc": "2.0", "id": 1, "method": "ping"}) + "\n"))
    monkeypatch.setattr(mcp_server.sys, "stdout", _BrokenOut())
    assert mcp_server.main() == 0


def test_health_aware_ranking_and_fast_fail_circuit_breaker(monkeypatch) -> None:
    import fswarm_features
    import fswarm_orchestrator

    reordered = fswarm_features.reorder_chain_by_health(
        ["agx", "hermes", "omniroute", "local_flash"],
        {
            "agx": {"ok": 0, "fail": 2, "avg_ms": 40000, "last_error": "timed out"},
            "hermes": {"ok": 0, "fail": 1, "avg_ms": 30000, "last_error": "HTTP 504 gateway timeout"},
            "omniroute": {"ok": 4, "fail": 0, "avg_ms": 2200, "last_error": ""},
        },
    )
    assert reordered == ["omniroute", "hermes", "agx", "local_flash"]
    assert fswarm_features.is_deterministic_infra_error("OpenCode binary not found") is True
    assert fswarm_features.is_deterministic_infra_error("Jarvis MCP Error: HTTP 504") is True
    assert fswarm_features.is_deterministic_infra_error("temporary network blip") is False

    cfg = config_store.default_config()
    cfg["modules"]["fswarm"]["max_parallel_external"] = 1
    cfg["modules"]["fswarm"]["readonly_audit_chains"] = {"default": ["agx", "omniroute", "hermes", "local_flash"]}
    calls: list[str] = []

    def _boom(backend, task, **_kw):
        calls.append(f"{backend}:{task['id']}")
        if backend == "agx":
            raise RuntimeError("HTTP 504 gateway timeout")
        return True, "ok from omniroute"

    monkeypatch.setattr(fswarm_orchestrator, "_load_state", lambda: {"runs": []})
    monkeypatch.setattr(fswarm_orchestrator, "_exec_backend", _boom)
    res = fswarm_orchestrator.dispatch_fswarm(
        "audit",
        subtasks=[
            {"id": "t1", "title": "A1", "prompt": "p", "domain": "research", "read_only": True, "fallback_chain": ["agx", "omniroute", "local_flash"]},
            {"id": "t2", "title": "A2", "prompt": "p", "domain": "research", "read_only": True, "fallback_chain": ["agx", "omniroute", "local_flash"]},
        ],
        cfg=cfg, force_mode="zero_host_dag", persist=False,
    )
    assert res["ok"] is True
    assert calls.count("agx:t1") == 1 and calls.count("agx:t2") == 0
    assert calls.count("omniroute:t1") == 1 and calls.count("omniroute:t2") == 1

