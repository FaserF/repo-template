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
    assert "monitor" in sp["tasks"]
    assert "verifier" in sp["tasks"]
    assert "final-reviewer" in sp["tasks"]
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
    assert len(captured["subtasks"]) == 2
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

