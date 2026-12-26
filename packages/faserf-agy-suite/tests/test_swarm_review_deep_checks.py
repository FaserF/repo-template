"""Unit tests for swarm_review_deep_checks (Milestone D0)."""

from __future__ import annotations

import json
import sys
from pathlib import Path

SUITE_ROOT = Path(__file__).resolve().parent.parent
sys.path.insert(0, str(SUITE_ROOT / "scripts"))

import swarm_review_deep_checks as deep  # noqa: E402
import swarm_review_scan  # noqa: E402


def _empty_signals() -> dict[str, list[str]]:
    return {"feature-parity": [], "docs-readme": [], "ci-tests-coverage": []}


def test_route_and_gateway_parity_flawed_and_clean(tmp_path: Path) -> None:
    flawed = tmp_path / "flawed"
    (flawed / "server" / "media").mkdir(parents=True)
    (flawed / "server" / "hermes_hub").mkdir(parents=True)
    (flawed / "server" / "tests").mkdir(parents=True)
    (flawed / "web" / "src").mkdir(parents=True)
    (flawed / "server" / "gateway.py").write_text(
        'MEDIA_HUB_PREFIXES = ("/api/v1/media",)\n@app.get("/api/v1/health")\ndef h(): pass\n',
        encoding="utf-8",
    )
    (flawed / "server" / "media" / "api.py").write_text(
        '@router.get("/api/v1/media/list")\n@router.get("/api/v1/secret_mod/info")\n',
        encoding="utf-8",
    )
    (flawed / "server" / "hermes_hub" / "hub.py").write_text('PATH = "/api/v1/ignored_hub/x"\n', encoding="utf-8")
    (flawed / "server" / "tests" / "t.py").write_text('PATH = "/api/v1/ignored_test/x"\n', encoding="utf-8")
    (flawed / "web" / "src" / "app.ts").write_text(
        "fetch('/api/v1/media/list');\n"
        "fetch(`/api/v1/media/${id}`);\n"
        "fetch('/api/v1/ghost/missing');\n",
        encoding="utf-8",
    )
    sigs = _empty_signals()
    deep.run_deep_checks(flawed, sigs)
    parity = sigs["feature-parity"]
    assert any("secret_mod" in h and "MEDIA_HUB_PREFIXES" in h for h in parity)
    assert not any("ignored_hub" in h or "ignored_test" in h or "health" in h for h in parity)
    assert any("/api/v1/ghost/missing" in h for h in parity)
    assert not any("/api/v1/media/${id}" in h for h in parity)

    clean = tmp_path / "clean"
    (clean / "server" / "media").mkdir(parents=True)
    (clean / "web" / "src").mkdir(parents=True)
    (clean / "server" / "gateway.py").write_text('MEDIA_HUB_PREFIXES = ("/api/v1/media",)\n', encoding="utf-8")
    (clean / "server" / "media" / "api.py").write_text(
        '@router.get("/api/v1/media/list")\n@router.get("/api/v1/media/{item_id}")\n',
        encoding="utf-8",
    )
    (clean / "web" / "src" / "app.ts").write_text(
        "fetch('/api/v1/media/list');\nfetch(`/api/v1/media/${itemId}`);\n",
        encoding="utf-8",
    )
    csigs = _empty_signals()
    deep.run_deep_checks(clean, csigs)
    assert csigs["feature-parity"] == []


def test_feature_flag_parity_flawed_and_clean(tmp_path: Path) -> None:
    flawed = tmp_path / "flawed"
    (flawed / "server" / "mod").mkdir(parents=True)
    (flawed / "docker-compose.yml").write_text(
        "services:\n  app:\n    environment:\n      - ALPHA_ENABLED=true\n      - BETA_ENABLED=false\n",
        encoding="utf-8",
    )
    (flawed / "server" / "mod" / "core_service.py").write_text("GAMMA_ENABLED = True\n", encoding="utf-8")
    (flawed / "server" / "config.py").write_text('FEATURE_FLAG_KEYS = ("ALPHA_ENABLED",)\n', encoding="utf-8")
    (flawed / "server" / "entrypoint.py").write_text("FLAGS = ('ALPHA_ENABLED', 'BETA_ENABLED')\n", encoding="utf-8")

    sigs = _empty_signals()
    deep.run_deep_checks(flawed, sigs)
    parity = sigs["feature-parity"]
    assert any("BETA_ENABLED" in h and "server/config.py" in h for h in parity)
    assert any("GAMMA_ENABLED" in h and "server/config.py" in h and "server/entrypoint.py" in h for h in parity)
    assert not any("ALPHA_ENABLED" in h for h in parity)

    clean = tmp_path / "clean"
    (clean / "server" / "mod").mkdir(parents=True)
    (clean / "docker-compose.yml").write_text("environment:\n  - ALPHA_ENABLED=true\n", encoding="utf-8")
    (clean / "server" / "config.py").write_text('FEATURE_FLAG_KEYS = ("ALPHA_ENABLED",)\n', encoding="utf-8")
    (clean / "server" / "entrypoint.py").write_text("if ALPHA_ENABLED: pass\n", encoding="utf-8")
    csigs = _empty_signals()
    deep.run_deep_checks(clean, csigs)
    assert csigs["feature-parity"] == []


def test_ui_stub_fake_engine_and_not_implemented_detector(tmp_path: Path) -> None:
    flawed = tmp_path / "flawed"
    (flawed / "web" / "src").mkdir(parents=True)
    (flawed / "server").mkdir(parents=True)
    (flawed / "web" / "src" / "gameEngine.ts").write_text(
        "export const rand = (s: number) => Math.sin(s) * 10000;\n",
        encoding="utf-8",
    )
    (flawed / "web" / "src" / "Controls.tsx").write_text(
        '<button>Log Round</button><button>Step Bot Turn</button>\n',
        encoding="utf-8",
    )
    (flawed / "server" / "worker.py").write_text("def run():\n    raise NotImplementedError('todo')\n", encoding="utf-8")
    (flawed / "server" / "base.py").write_text(
        "from abc import ABC, abstractmethod\nclass Base(ABC):\n    @abstractmethod\n    def go(self):\n        raise NotImplementedError()\n",
        encoding="utf-8",
    )
    (flawed / "server" / "test_worker.py").write_text("raise NotImplementedError()\n", encoding="utf-8")

    sigs = _empty_signals()
    deep.run_deep_checks(flawed, sigs)
    parity = sigs["feature-parity"]
    assert any("Math.sin" in h and "gameEngine.ts" in h for h in parity)
    assert any("Log Round" in h and "Controls.tsx" in h for h in parity)
    assert any("worker.py" in h and "NotImplementedError" in h for h in parity)
    assert not any("base.py" in h or "test_worker.py" in h for h in parity)

    clean = tmp_path / "clean"
    (clean / "web" / "src").mkdir(parents=True)
    (clean / "server").mkdir(parents=True)
    (clean / "web" / "src" / "chart.ts").write_text("export const wave = (x: number) => Math.sin(x);\n", encoding="utf-8")
    (clean / "web" / "src" / "Controls.tsx").write_text("<button>Start Match</button>\n", encoding="utf-8")
    (clean / "server" / "base.py").write_text(
        "class Base:\n    @abstractmethod\n    def go(self):\n        raise NotImplementedError()\n",
        encoding="utf-8",
    )
    csigs = _empty_signals()
    deep.run_deep_checks(clean, csigs)
    assert csigs["feature-parity"] == []


def test_docs_plugin_freshness_slug_collision_and_root_paths(tmp_path: Path) -> None:
    flawed = tmp_path / "flawed"
    (flawed / "plugins").mkdir(parents=True)
    (flawed / "docs" / "plugins").mkdir(parents=True)
    (flawed / "docs" / "reference").mkdir(parents=True)
    (flawed / "demo-site").mkdir(parents=True)
    (flawed / "scripts").mkdir(parents=True)
    (flawed / "tests").mkdir(parents=True)

    (flawed / "plugins" / "repository.json").write_text(json.dumps([{"id": "a"}, {"id": "b"}, {"id": "c"}]), encoding="utf-8")
    (flawed / "README.md").write_text("Ships with 5 modular plugins.\nSelect 2 plugins to enable.\n", encoding="utf-8")
    (flawed / ".website.yml").write_text("tagline: 4 official plugins\n", encoding="utf-8")
    (flawed / "docs" / "plugins.md").write_text("Total: 3 plugins.\n", encoding="utf-8")
    (flawed / "docs" / "plugins" / "index.md").write_text("# Index\n", encoding="utf-8")
    (flawed / "docs" / "reference" / "plugins-catalog.md").write_text("All 6 built-in plugins\n", encoding="utf-8")
    (flawed / "demo-site" / "demo-data.json").write_text('{"summary": "7 plugins ready"}\n', encoding="utf-8")
    root_lit = "/ro" + "ot/app"
    (flawed / "scripts" / "run.sh").write_text(f"cd {root_lit}\n", encoding="utf-8")
    (flawed / "tests" / "test_x.py").write_text(f"P = '{root_lit}'\n", encoding="utf-8")

    sigs = _empty_signals()
    deep.run_deep_checks(flawed, sigs)
    docs = sigs["docs-readme"]
    assert any("slug collision" in h for h in docs)
    assert any("README.md" in h and "5 plugins" in h for h in docs)
    assert not any("2 plugins" in h for h in docs)
    assert any(".website.yml" in h and "4 plugins" in h for h in docs)
    assert any("plugins-catalog.md" in h and "6 plugins" in h for h in docs)
    assert any("demo-data.json" in h and "7 plugins" in h for h in docs)
    assert not any("docs/plugins.md" in h and "stale plugin count" in h for h in docs)
    assert any("scripts/run.sh" in h for h in docs)
    assert any("tests/test_x.py" in h for h in docs)

    clean = tmp_path / "clean"
    (clean / "plugins").mkdir(parents=True)
    (clean / "docs" / "plugins").mkdir(parents=True)
    (clean / "plugins" / "repository.json").write_text(json.dumps({"plugins": [{"id": "a"}, {"id": "b"}, {"id": "c"}]}), encoding="utf-8")
    (clean / "README.md").write_text("Includes 3 modular plugins.\n", encoding="utf-8")
    (clean / "docs" / "plugins" / "index.md").write_text("# 3 official plugins\n", encoding="utf-8")
    csigs = _empty_signals()
    deep.run_deep_checks(clean, csigs)
    assert csigs["docs-readme"] == []


def test_playwright_e2e_readiness_and_scan_integration(tmp_path: Path) -> None:
    flawed = tmp_path / "web-no-e2e"
    (flawed / "web" / "src").mkdir(parents=True)
    (flawed / "web" / "src" / "main.ts").write_text("export const ok = true;\n", encoding="utf-8")
    res = swarm_review_scan.scan_repo_signals(flawed)
    assert any("Playwright E2E" in h for h in res["ci-tests-coverage"]["hits"])

    clean = tmp_path / "web-with-e2e"
    (clean / "web" / "e2e").mkdir(parents=True)
    (clean / "web" / "e2e" / "home.spec.ts").write_text("test('ok', () => {});\n", encoding="utf-8")
    cres = swarm_review_scan.scan_repo_signals(clean)
    assert not any("Playwright E2E" in h for h in cres["ci-tests-coverage"]["hits"])
