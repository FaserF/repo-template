"""Unit tests for scripts/ci_test_db.py and pgvector CI runner/workflow integration."""

from __future__ import annotations

import os
import sys
from pathlib import Path

import yaml

ROOT = Path(__file__).resolve().parent.parent
sys.path.insert(0, str(ROOT / "scripts"))

import ci_backend_runner as backend  # noqa: E402
import ci_test_db as test_db  # noqa: E402


def test_normalize_and_is_postgres_url() -> None:
    assert test_db.is_postgres_url("postgres://u:p@localhost:5432/db")
    assert test_db.is_postgres_url("postgresql+asyncpg://u:p@localhost:5432/db")
    assert not test_db.is_postgres_url("sqlite:///./test.db")
    async_url, sync_url = test_db.normalize_postgres_urls(
        "postgresql://u:p@127.0.0.1:5432/app"
    )
    assert async_url == "postgresql+asyncpg://u:p@127.0.0.1:5432/app"
    assert sync_url == "postgresql+psycopg://u:p@127.0.0.1:5432/app"


def test_detect_pgvector_required_variants(tmp_path: Path) -> None:
    assert not test_db.detect_pgvector_required(tmp_path)

    cfg = tmp_path / ".github" / "repo-config.yml"
    cfg.parent.mkdir(parents=True)
    cfg.write_text("testing:\n  database: pgvector\n", encoding="utf-8")
    assert test_db.detect_pgvector_required(tmp_path)
    cfg.unlink()

    req = tmp_path / "backend" / "requirements.txt"
    req.parent.mkdir(parents=True)
    req.write_text("# comment\npgvector>=0.3.0\n", encoding="utf-8")
    assert test_db.detect_pgvector_required(tmp_path)
    req.write_text("# pgvector>=0.3.0\nfastapi>=0.115\n", encoding="utf-8")
    assert not test_db.detect_pgvector_required(tmp_path)

    toml = tmp_path / "backend" / "pyproject.toml"
    toml.write_text('[project]\ndependencies = ["pgvector>=0.3.0"]\n', encoding="utf-8")
    assert test_db.detect_pgvector_required(tmp_path)


def test_build_pythonpath_includes_backend(monkeypatch) -> None:
    monkeypatch.delenv("PYTHONPATH", raising=False)
    parts = backend._build_pythonpath().split(os.pathsep)
    assert parts[:4] == [".", "backend", "server", "scripts"]
    assert "packages/faserf-update-core/src" in parts


def test_new_and_updated_workflows_parse_and_meet_limits() -> None:
    wf_dir = ROOT / ".github" / "workflows"
    checks = {
        "reusable-container-e2e.yml": 450,
        "reusable-docker-build.yml": 450,
        "reusable-companion-ha-test.yml": 250,
        "reusable-ha-dev-live-test.yml": 450,
        "reusable-ci-core.yml": 500,
    }
    for name, max_lines in checks.items():
        path = wf_dir / name
        lines = path.read_text(encoding="utf-8").splitlines()
        assert len(lines) <= max_lines, f"{name} has {len(lines)} > {max_lines} lines"
        data = yaml.safe_load(path.read_text(encoding="utf-8"))
        assert isinstance(data, dict) and "jobs" in data

    e2e_text = (wf_dir / "reusable-container-e2e.yml").read_text(encoding="utf-8")
    assert "pgvector/pgvector:1.0.0-pg19-bookworm" in e2e_text
    assert "NODE_AUTH_TOKEN" in e2e_text

    docker_text = (wf_dir / "reusable-docker-build.yml").read_text(encoding="utf-8")
    assert "NODE_AUTH_TOKEN" in docker_text

    companion_text = (wf_dir / "reusable-companion-ha-test.yml").read_text(
        encoding="utf-8"
    )
    assert "ci_test_db.py" in companion_text
    assert "companion_repo:" in companion_text

    ha_live_text = (wf_dir / "reusable-ha-dev-live-test.yml").read_text(
        encoding="utf-8"
    )
    assert "addon_slug:" in ha_live_text
    assert "repo_name:" in ha_live_text
