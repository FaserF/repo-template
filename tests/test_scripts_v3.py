"""Tests for v3.0 universal scripts (collect_stats, generate_manifest, preflight, api_smoke, sync)."""

from __future__ import annotations

from pathlib import Path

from scripts.collect_stats import collect_stats
from scripts.fleet_template_sync import detect_repo_type
from scripts.generate_manifest import build_manifest
from scripts.preflight import build_preflight_plan
from scripts.template_sync_lib import get_caller_workflow_ci


def test_collect_stats_counts_multi_language(tmp_path: Path) -> None:
    (tmp_path / "VERSION").write_text("1.2.3\n", encoding="utf-8")
    (tmp_path / "app.py").write_text("def hello():\n    return 1\n", encoding="utf-8")
    (tmp_path / "test_app.py").write_text(
        "def test_one():\n    assert True\n", encoding="utf-8"
    )
    (tmp_path / "main_test.go").write_text(
        "package main\nfunc TestA(t *testing.T) {}\n", encoding="utf-8"
    )
    stats = collect_stats(tmp_path)
    assert stats["version"] == "1.2.3"
    assert stats["tests"]["files"] == 2
    assert stats["tests"]["cases"] == 2
    assert stats["code"]["by_group"]["python"]["files"] == 2
    assert stats["code"]["by_group"]["go"]["files"] == 1


def test_generate_manifest_extracts_routes(tmp_path: Path) -> None:
    (tmp_path / "api.py").write_text(
        "@app.get('/health')\nasync def health():\n    return {'ok': True}\n",
        encoding="utf-8",
    )
    manifest = build_manifest(tmp_path)
    assert any(
        r["method"] == "GET" and r["path"] == "/health" for r in manifest["routes"]
    )


def test_preflight_plan_respects_tiers(tmp_path: Path) -> None:
    (tmp_path / "pyproject.toml").write_text("[project]\nname='x'\n", encoding="utf-8")
    (tmp_path / "tests").mkdir()
    short_plan = build_preflight_plan(tmp_path, "short")
    full_plan = build_preflight_plan(tmp_path, "full")
    pytest_short = next(cmd for label, cmd, _ in short_plan if label == "Pytest")
    pytest_full = next(cmd for label, cmd, _ in full_plan if label == "Pytest")
    assert "--maxfail=3" in pytest_short
    assert "-v" in pytest_full


def test_detect_repo_type_and_caller_workflow(tmp_path: Path) -> None:
    (tmp_path / "pubspec.yaml").write_text(
        "dependencies:\n  flutter:\n    sdk: flutter\n", encoding="utf-8"
    )
    assert detect_repo_type("NexScore", tmp_path) == "flutter"
    caller = get_caller_workflow_ci("flutter")
    assert "tier:" in caller
    assert "labeled" in caller
    assert "release:" in caller
    from scripts.fleet_sync import TEMPLATE_VERSION

    assert f"reusable-ci.yml@{TEMPLATE_VERSION}" in caller
