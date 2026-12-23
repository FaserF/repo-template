"""Tests for scripts/ci_matrix_detect.py (11 archetypes & 3-tier resolution)."""

from __future__ import annotations

from pathlib import Path

from scripts.ci_matrix_detect import detect_matrix, resolve_tier


def test_tier_resolution_matrix() -> None:
    assert resolve_tier("full", "pull_request", "", True, [], ["README.md"]) == "full"
    assert resolve_tier("auto", "release", "refs/tags/v1.0.0", False, [], []) == "full"
    assert resolve_tier("auto", "schedule", "refs/heads/main", False, [], []) == "full"
    assert (
        resolve_tier("auto", "pull_request", "", False, ["full-ci"], ["a.py"]) == "full"
    )
    assert resolve_tier("auto", "pull_request", "", True, [], ["a.py"]) == "short"
    assert (
        resolve_tier(
            "auto", "push", "refs/heads/main", False, [], ["docs/a.md", "README.md"]
        )
        == "short"
    )
    assert (
        resolve_tier("auto", "pull_request", "", False, [], ["app/main.py"]) == "normal"
    )
    # Pre-release tags/events always run short (both public & private)
    assert (
        resolve_tier("auto", "release", "refs/tags/v1.2.3-beta.1", False, [], [])
        == "short"
    )
    assert (
        resolve_tier(
            "auto",
            "release",
            "refs/tags/v1.2.3-dev0",
            False,
            [],
            [],
            is_private=True,
        )
        == "short"
    )
    assert (
        resolve_tier(
            "auto", "release", "refs/tags/v1.2.3", False, [], [], is_prerelease=True
        )
        == "short"
    )
    # Private stable: minor/major => full, patch => normal
    assert (
        resolve_tier(
            "auto", "release", "refs/tags/v1.2.4", False, [], [], is_private=True
        )
        == "normal"
    )
    assert (
        resolve_tier(
            "auto",
            "release",
            "refs/tags/v1.2.0",
            False,
            [],
            [],
            is_private=True,
            bump_level="patch",
        )
        == "normal"
    )
    assert (
        resolve_tier(
            "auto", "release", "refs/tags/v1.3.0", False, [], [], is_private=True
        )
        == "full"
    )
    assert (
        resolve_tier(
            "auto", "release", "refs/tags/v2.0.0", False, [], [], is_private=True
        )
        == "full"
    )
    # Public stable: no patch vs minor/major differentiation => always full
    assert (
        resolve_tier(
            "auto", "release", "refs/tags/v1.2.4", False, [], [], is_private=False
        )
        == "full"
    )


def test_detect_all_archetypes(tmp_path: Path) -> None:
    cases = [
        ("ha-integration", {"custom_components/demo/manifest.json": "{}"}),
        ("ha-addon", {"build.yaml": "build_from: {}"}),
        ("docker-stack", {"Dockerfile": "FROM alpine", "compose.yaml": "services: {}"}),
        ("python", {"pyproject.toml": "[project]\nname='x'"}),
        ("go", {"go.mod": "module example.com/demo"}),
        ("jellyfin-plugin", {"Demo.csproj": "<Project />"}),
        ("flutter", {"pubspec.yaml": "dependencies:\n  flutter:\n    sdk: flutter\n"}),
        ("node", {"package.json": '{"name":"demo","scripts":{"test":"vitest"}}'}),
        ("php", {"composer.json": "{}"}),
        ("docs", {"mkdocs.yml": "site_name: Demo"}),
        ("ha-config", {"configuration.yaml": "homeassistant:"}),
    ]
    for expected, files in cases:
        repo = tmp_path / expected
        for rel, content in files.items():
            p = repo / rel
            p.parent.mkdir(parents=True, exist_ok=True)
            p.write_text(content, encoding="utf-8")
        res = detect_matrix(repo, requested_tier="full")
        assert res["archetype"] == expected, (
            f"Expected {expected}, got {res['archetype']}"
        )
        assert res["tier"] == "full"


def test_repo_config_testing_hooks_and_multipath_frontend(tmp_path: Path) -> None:
    (tmp_path / ".github").mkdir(parents=True)
    (tmp_path / ".github" / "repo-config.yml").write_text(
        """
type: docker-stack
testing:
  api_health_url: http://127.0.0.1:8090/api/health
  e2e_routes: /,/settings
  e2e_on_pr: true
""",
        encoding="utf-8",
    )
    (tmp_path / "web").mkdir()
    (tmp_path / "web" / "package.json").write_text(
        '{"name":"web","dependencies":{"react":"^19.0.0"},"devDependencies":{"vite-plugin-pwa":"^1.0.0"},"scripts":{"build":"vite build"}}',
        encoding="utf-8",
    )
    res = detect_matrix(
        tmp_path, requested_tier="normal", changed_files=["web/src/App.tsx"]
    )
    assert res["archetype"] == "docker-stack"
    assert res["is_node"] is True
    assert res["has_pwa"] is True
    assert res["changed_frontend"] is True
    assert res["testing"]["api_health_url"] == "http://127.0.0.1:8090/api/health"
    assert res["testing"]["e2e_on_pr"] is True
    assert res["frontend_dirs"][0]["dir"] == "web"
    assert res["frontend_dirs"][0]["mode"] == "web-spa"
