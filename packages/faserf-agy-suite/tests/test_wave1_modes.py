"""Unit tests for v1.5 modes, polyglot monorepo sharding, BrokenPipe safety, AGX auth & deep-review skill."""

from __future__ import annotations

import json
import subprocess
import sys
from pathlib import Path

SCRIPTS_DIR = Path(__file__).resolve().parent.parent / "scripts"
sys.path.insert(0, str(SCRIPTS_DIR))

import auth_manager  # noqa: E402
import config_store  # noqa: E402
import fswarm_orchestrator as fo  # noqa: E402
import hook_pre_invocation as hpi  # noqa: E402
import suite_logger  # noqa: E402
import swarm_review as sr  # noqa: E402
import swarm_review_profiles as srp  # noqa: E402


def test_default_config_and_schema_parity() -> None:
    cfg = config_store.default_config()
    schema = json.loads((SCRIPTS_DIR.parent / "config.schema.json").read_text(encoding="utf-8"))
    sr_props = schema["properties"]["modules"]["properties"]["swarm_review"]["properties"]
    for key in ("write_swarm_pane", "screenshot_timeline", "allow_fork_workers", "model_hotswap_on_quota", "auto_deep_sharded_surfaces", "archetype_override", "live_adapters"):
        assert key in sr_props, f"Missing {key} in config.schema.json"
    assert "android" in sr_props["live_adapters"]["properties"]
    assert "subagent_hybrid" in schema["properties"]["modules"]["properties"]["fswarm"]["properties"]["mode"]["enum"]
    assert "deep-sharded" in sr_props["default_mode"]["enum"]
    assert "agx" in schema["properties"]["modules"]["properties"]["relay"]["properties"]["mode"]["enum"]
    pruned = {"tdd-bdd", "bug-fix", "verify", "git-pr-workflow", "suite-plan", "investigate", "deep-review"}
    assert pruned.isdisjoint(config_store.RECOMMENDED_SKILLS)
    assert pruned.isdisjoint(config_store.ALL_KNOWN_SKILLS)
    for sk in pruned:
        assert not (SCRIPTS_DIR.parent / "skills" / sk).exists(), f"Pruned skill still exists: {sk}"
    for kept in ("fswarm", "swarm-review"):
        assert kept in config_store.RECOMMENDED_SKILLS
        assert (SCRIPTS_DIR.parent / "skills" / kept / "SKILL.md").is_file()
    for opt_in in ("mcp-builder", "pict-test-designer"):
        assert opt_in in config_store.ALL_KNOWN_SKILLS
        assert opt_in not in config_store.RECOMMENDED_SKILLS
        assert (SCRIPTS_DIR.parent / "skills.disabled" / opt_in / "SKILL.md").is_file()
    assert cfg["version"] == "1.7.0"


def test_subagent_hybrid_and_relay_agx(monkeypatch, tmp_path: Path) -> None:
    cfg = config_store.default_config()
    cfg["modules"]["fswarm"]["mode"] = "subagent_hybrid"
    assert fo.resolve_execution_mode(cfg, local_quota_pct=90.0) == "subagent_hybrid"
    plan = fo.plan_fswarm("Audit local module; Summarize logs", cfg=cfg, local_quota_pct=90.0)
    assert plan["mode"] == "subagent_hybrid"
    assert isinstance(plan.get("subagent_tasks"), list)

    monkeypatch.setenv("AGY_SUITE_DATA_DIR", str(tmp_path))
    cfg["modules"]["relay"]["mode"] = "agx"
    assert fo.resolve_execution_mode(cfg, local_quota_pct=90.0) == "zero_host_dag"
    msg = hpi._handle_relay_slash("/relay-agx", config_store.default_config())
    assert msg and "AGX" in msg
    assert config_store.load_config(include_env=False)["modules"]["relay"]["mode"] == "agx"


def test_agx_service_credentials(monkeypatch, tmp_path: Path) -> None:
    monkeypatch.setenv("AGY_SUITE_DATA_DIR", str(tmp_path))
    res = auth_manager.set_service_credentials("agx", url="https://agx.example.invalid", token="tok-test")
    assert res == {"service": "agx", "has_url": True, "has_token": True}
    assert "agx" in auth_manager.redacted_status()["services"]


def test_polyglot_monorepo_deep_sharded_and_android_live_ops(tmp_path: Path) -> None:
    (tmp_path / "settings.gradle.kts").write_text('include(":app", ":app-desktop")\n', encoding="utf-8")
    (tmp_path / "app" / "src" / "main").mkdir(parents=True)
    (tmp_path / "app" / "build.gradle.kts").write_text("productFlavors { create(\"standard\") {} }\n", encoding="utf-8")
    (tmp_path / "feature" / "alpha").mkdir(parents=True)
    (tmp_path / "feature" / "alpha" / "A.kt").write_text("@Composable fun A() { java.util.Locale.getDefault() }\n", encoding="utf-8")
    (tmp_path / "web").mkdir()
    (tmp_path / "web" / "package.json").write_text('{"name":"w","scripts":{"typecheck":"tsc","test":"vitest"}}\n', encoding="utf-8")
    (tmp_path / "server").mkdir()
    (tmp_path / "server" / "app.py").write_text("async def f():\n    open('x')\n", encoding="utf-8")
    (tmp_path / "desktop" / "app").mkdir(parents=True)
    (tmp_path / "desktop" / "app" / "build.gradle.kts").write_text("", encoding="utf-8")
    (tmp_path / "Dockerfile").write_text("FROM python:3.14-slim\n", encoding="utf-8")

    cfg = config_store.default_config()
    plan = sr.plan_swarm_review(tmp_path, mode="autopilot", cfg=cfg)
    assert plan["repo_profile"]["repo_type"] == "polyglot-monorepo"
    assert "android-app" in plan["repo_profile"]["archetypes"]
    assert "web-pwa" in plan["repo_profile"]["archetypes"]
    assert "python-backend" in plan["repo_profile"]["archetypes"]
    assert plan["mode"] == "deep-sharded"
    assert len(plan["surface_shards"]) >= 4
    assert "android-live-ops" not in plan["pillars"]

    cfg["modules"]["swarm_review"]["live_adapters"]["android"]["adb_host"] = "127.0.0.1:5555"
    selected, _ = srp.select_pillars_for_profile(plan["repo_profile"], "all", cfg=cfg)
    assert "android-live-ops" in selected
    pre = srp.build_live_prechecks(plan["repo_profile"], srp.default_live_adapters(cfg))
    assert any(p["id"] == "android-adb-check" for p in pre)


def test_broken_pipe_exempted_from_critical_log(monkeypatch) -> None:
    events: list[str] = []
    monkeypatch.setattr(suite_logger, "log_event", lambda level, *_a, **_kw: events.append(level))
    suite_logger._HOOKS_INSTALLED = False
    orig = sys.excepthook
    sys.excepthook = lambda *_a: None
    try:
        suite_logger.install_global_excepthooks("test")
        sys.excepthook(BrokenPipeError, BrokenPipeError("pipe closed"), None)
        assert "critical" not in events
    finally:
        sys.excepthook = orig
        suite_logger._HOOKS_INSTALLED = False


def test_cli_broken_pipe_clean_exit() -> None:
    proc = subprocess.Popen(
        [sys.executable, str(SCRIPTS_DIR / "suite_cli.py"), "review", "plan", str(SCRIPTS_DIR.parent)],
        stdout=subprocess.PIPE,
        stderr=subprocess.PIPE,
        text=True,
    )
    assert proc.stdout is not None
    proc.stdout.readline()
    proc.stdout.close()
    stderr = proc.stderr.read() if proc.stderr else ""
    rc = proc.wait(timeout=15)
    assert rc == 0
    assert "Traceback" not in stderr
