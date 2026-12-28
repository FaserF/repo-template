"""End-to-end v6 release-train tests: Renovate preset, fleet_template_sync, codemods, and drift."""

from __future__ import annotations

import json
from pathlib import Path

from scripts.check_template_drift import _check_renovate_preset, check_policy_drift
from scripts.fleet_sync import (
    RENOVATE_JELLYFIN_PRESET,
    RENOVATE_PRESET,
    TEMPLATE_VERSION,
    SyncChangeSet,
    ensure_renovate_template_rule,
)
from scripts.fleet_sync.callers_ci import get_caller_workflow_deploy_docs
from scripts.fleet_sync.sync_apply import apply_sync_to_clone

ROOT = Path(__file__).resolve().parents[1]


def test_renovate_default_preset_contract() -> None:
    preset_path = ROOT / "renovate" / "default.json"
    assert preset_path.is_file()
    cfg = json.loads(preset_path.read_text(encoding="utf-8"))

    assert "config:recommended" in cfg["extends"]
    assert ":semanticCommits" in cfg["extends"]
    assert ":dependencyDashboard" in cfg["extends"]
    assert cfg["timezone"] == "Europe/Berlin"

    rules = cfg["packageRules"]
    groups = {r.get("groupName"): r for r in rules if r.get("groupName")}
    assert "FaserF stack (major)" in groups
    assert groups["FaserF stack (major)"]["automerge"] is False
    assert "needs-review" in groups["FaserF stack (major)"]["addLabels"]

    # Check disabling rules exist for npm devDeps, requirements_test/dev, github-actions, and non-major FaserF updates
    disabled_rules = [r for r in rules if r.get("enabled") is False]
    assert any(
        r.get("matchManagers") == ["npm"]
        and r.get("matchDepTypes") == ["devDependencies"]
        for r in disabled_rules
    )
    assert any(
        "requirements_test.txt" in (r.get("matchFileNames") or [])
        for r in disabled_rules
    )
    assert any(
        r.get("matchManagers") == ["github-actions"]
        and "!/^FaserF\\//i" in (r.get("matchPackageNames") or [])
        for r in disabled_rules
    )
    assert any(
        "/^@faserf\\//" in (r.get("matchPackageNames") or [])
        and "/^FaserF\\//i" in (r.get("matchPackageNames") or [])
        and {"minor", "patch", "pin", "digest"}.issubset(
            set(r.get("matchUpdateTypes") or [])
        )
        for r in disabled_rules
    )

    mgrs = cfg["customManagers"]
    assert any("template-sync" in str(m.get("managerFilePatterns")) for m in mgrs)
    assert any("releases/download/v" in str(m.get("matchStrings")) for m in mgrs)


def test_apply_sync_v6_full_ha_integration_converges_with_zero_drift(
    tmp_path: Path,
) -> None:
    repo = tmp_path / "ha-demo"
    gh = repo / ".github"
    wf = gh / "workflows"
    cc = repo / "custom_components" / "demo_hub"
    fe = repo / "frontend"
    wf.mkdir(parents=True)
    cc.mkdir(parents=True)
    fe.mkdir(parents=True)

    (cc / "manifest.json").write_text(
        json.dumps({"domain": "demo_hub", "name": "Demo Hub", "version": "1.0.0"}),
        encoding="utf-8",
    )
    (gh / "repo-config.yml").write_text(
        "type: ha-integration\n"
        "ha_integration:\n"
        "  domain: demo_hub\n"
        "keep_local_workflows:\n"
        "  - custom_sync.yml\n"
        "frontend:\n"
        "  enabled: true\n"
        "  mode: ha-panel\n"
        "readme:\n"
        "  managed: false\n",
        encoding="utf-8",
    )
    # Retired files to be deleted
    (repo / "renovate.json").write_text("{}", encoding="utf-8")
    (repo / "uv.lock").write_text("version = 1\n", encoding="utf-8")
    (repo / "mypy.ini").write_text("[mypy]\n", encoding="utf-8")
    (repo / "pytest.ini").write_text("[pytest]\n", encoding="utf-8")
    (repo / ".pre-commit-config.yaml").write_text("repos: []\n", encoding="utf-8")
    (wf / "auto-labeler.yml").write_text("name: old\n", encoding="utf-8")
    (wf / "fleet-sync.yml").write_text("name: old\n", encoding="utf-8")
    (wf / "custom_sync.yml").write_text(
        "name: Custom\non: workflow_dispatch\njobs:\n  run:\n    runs-on: ubuntu-latest\n    steps:\n      - run: echo ok\n",
        encoding="utf-8",
    )

    # Frontend package.json & legacy vite config
    (fe / "package.json").write_text(
        json.dumps(
            {
                "name": "demo-panel",
                "dependencies": {"lit": "3.3.3", "@faserf/ha-ui": "^5.0.1"},
                "devDependencies": {
                    "vite": "8.4.4",
                    "vitest": "5.1.2",
                    "typescript": "7.1.2",
                    "happy-dom": "21.0.4",
                },
            }
        ),
        encoding="utf-8",
    )
    (fe / "vite.panel.config.ts").write_text(
        "// legacy 100-line vite config\nexport default {};\n", encoding="utf-8"
    )
    (repo / "requirements_test.txt").write_text(
        "curl_cffi==0.17.1\n"
        "pytest==9.0.0\n"
        "ruff==0.17.0\n"
        "faserf-ha-templates@https://github.com/FaserF/repo-template/releases/download/v2.8.0/faserf_ha_templates-2.8.0-py3-none-any.whl\n",
        encoding="utf-8",
    )

    changes = apply_sync_to_clone(repo, "FaserF/ha-demo", template_dir=ROOT)
    assert changes.has_changes()

    # Retired files deleted
    for retired in (
        "renovate.json",
        "uv.lock",
        "mypy.ini",
        "pytest.ini",
        ".pre-commit-config.yaml",
        ".github/workflows/auto-labeler.yml",
        ".github/workflows/fleet-sync.yml",
    ):
        assert not (repo / retired).exists(), f"{retired} should be deleted"

    # keep_local_workflows preserved
    assert (wf / "custom_sync.yml").is_file()

    # Thin callers generated at @v6
    for caller in (
        "ci.yml",
        "linter.yml",
        "labeler.yml",
        "deprecated-guard.yml",
        "maintenance.yml",
        "pr-automation.yml",
        "codeql.yml",
        "template-sync-pr.yml",
    ):
        txt = (wf / caller).read_text(encoding="utf-8")
        assert f"@{TEMPLATE_VERSION}" in txt

    # Python config synced
    assert (gh / "faserf" / "ruff.toml").is_file()
    assert (gh / "faserf" / "mypy.ini").is_file()

    # Renovate preset written
    ren_cfg = json.loads((gh / "renovate.json").read_text(encoding="utf-8"))
    assert ren_cfg["extends"] == [RENOVATE_PRESET]

    from scripts.fleet_sync.constants import TEMPLATE_MAJOR

    # frontend/package.json rewritten
    pkg = json.loads((fe / "package.json").read_text(encoding="utf-8"))
    assert "lit" not in pkg.get("dependencies", {})
    assert "vite" not in pkg.get("devDependencies", {})
    assert pkg["dependencies"]["@faserf/ha-ui"] == f"^{TEMPLATE_MAJOR}.0.0"
    assert pkg["devDependencies"]["@faserf/toolchain"] == f"^{TEMPLATE_MAJOR}.0.0"

    # vite.panel.config.ts replaced with 3-line helper
    vite_cfg = (fe / "vite.panel.config.ts").read_text(encoding="utf-8")
    assert "@faserf/toolchain/vite/ha-panel" in vite_cfg
    assert 'defineHaPanelConfig({ domain: "demo_hub" })' in vite_cfg

    # requirements_test.txt rewritten preserving curl_cffi
    reqs = (repo / "requirements_test.txt").read_text(encoding="utf-8")
    assert "faserf-ha-templates[test] @" in reqs
    expected_v = (ROOT / "VERSION").read_text(encoding="utf-8").strip()
    assert f"/v{expected_v}/faserf_ha_templates-{expected_v}-py3-none-any.whl" in reqs
    assert "curl_cffi==0.17.1" in reqs
    assert "pytest==" not in reqs
    assert "ruff==" not in reqs

    # template-sync.json pinned to current major template version
    expected_major = f"v{expected_v.split('.')[0]}"
    manifest = json.loads((gh / "template-sync.json").read_text(encoding="utf-8"))
    assert manifest["template_ref"] == expected_major

    # Zero policy drift after sync!
    assert check_policy_drift(repo) == []


def test_renovate_jellyfin_plugin_preset_contract(tmp_path: Path) -> None:
    preset_path = ROOT / "renovate" / "jellyfin-plugin.json"
    assert preset_path.is_file()
    cfg = json.loads(preset_path.read_text(encoding="utf-8"))

    rules = cfg["packageRules"]
    assert any(
        r.get("allowedVersions") == "<=10.0.14"
        and "Microsoft.Data.Sqlite" in (r.get("matchPackageNames") or [])
        and r"/^Microsoft\.EntityFrameworkCore/" in (r.get("matchPackageNames") or [])
        for r in rules
    )
    assert any(
        r.get("allowedVersions") == "<=10.0.2"
        and r.get("matchPackageNames") == ["Npgsql.EntityFrameworkCore.PostgreSQL"]
        for r in rules
    )
    assert any(
        r.get("allowedVersions") == "<=10.0.3"
        and r.get("matchPackageNames") == ["Npgsql"]
        for r in rules
    )
    assert any(
        r.get("allowedVersions") == "<11.0.0"
        and r.get("matchPackageNames") == [r"/^Microsoft\.Extensions\./"]
        for r in rules
    )

    repo = tmp_path / "jellyfin-demo"
    proj = repo / "Jellyfin.Plugin.Demo"
    proj.mkdir(parents=True)
    (proj / "Jellyfin.Plugin.Demo.csproj").write_text(
        "<Project><PropertyGroup><TargetFramework>net10.0</TargetFramework>"
        "</PropertyGroup><ItemGroup>"
        '<PackageReference Include="Jellyfin.Controller" Version="12.4.0" />'
        "</ItemGroup></Project>\n",
        encoding="utf-8",
    )

    changes = SyncChangeSet(
        repo_full_name="FaserF/jellyfin-demo", repo_type="jellyfin-plugin"
    )
    ensure_renovate_template_rule(repo, changes)

    ren_cfg = json.loads(
        (repo / ".github" / "renovate.json").read_text(encoding="utf-8")
    )
    assert ren_cfg["extends"] == [RENOVATE_PRESET, RENOVATE_JELLYFIN_PRESET]
    assert "packageRules" not in ren_cfg
    assert _check_renovate_preset(repo, {}) == []


def test_get_caller_workflow_deploy_docs_variants() -> None:
    default_wf = get_caller_workflow_deploy_docs()
    assert f"reusable-pages.yml@{TEMPLATE_VERSION}" in default_wf
    assert "config_path: .pages.yml" in default_wf
    assert 'node_version: "24"' in default_wf
    assert "reusable-website.yml" not in default_wf

    auto_wf = get_caller_workflow_deploy_docs(has_website_yml=True)
    assert f"reusable-website.yml@{TEMPLATE_VERSION}" in auto_wf
    assert 'deploy_target: "github-pages"' in auto_wf
    assert 'config_path: ".website.yml"' in auto_wf
    assert f'template_ref: "{TEMPLATE_VERSION}"' in auto_wf
    assert 'node_version: "24"' in auto_wf
    assert "secrets: inherit" in auto_wf
    assert '".website.yml"' in auto_wf
    assert "project_name:" not in auto_wf
    assert "custom_domain:" not in auto_wf
    assert "live_url:" not in auto_wf

    full_wf = get_caller_workflow_deploy_docs(
        {
            "engine": "website",
            "deploy_target": "both",
            "project_name": "demo",
            "custom_domain": "example.org",
            "live_url": "https://example.org",
        }
    )
    assert f"reusable-website.yml@{TEMPLATE_VERSION}" in full_wf
    assert 'deploy_target: "both"' in full_wf
    assert 'project_name: "demo"' in full_wf
    assert 'custom_domain: "example.org"' in full_wf
    assert 'live_url: "https://example.org"' in full_wf
    assert "secrets: inherit" in full_wf

    override_wf = get_caller_workflow_deploy_docs(
        {"engine": "pages"}, has_website_yml=True
    )
    assert f"reusable-pages.yml@{TEMPLATE_VERSION}" in override_wf
    assert "reusable-website.yml" not in override_wf


def test_apply_sync_generates_website_caller_for_website_yml(tmp_path: Path) -> None:
    repo = tmp_path / "web-demo"
    gh = repo / ".github"
    gh.mkdir(parents=True)
    (repo / ".website.yml").write_text("site:\n  title: Demo\n", encoding="utf-8")
    (gh / "repo-config.yml").write_text(
        "type: generic\n"
        "pages:\n"
        "  deploy_target: cloudflare-pages\n"
        "  project_name: web-demo\n"
        "readme:\n"
        "  managed: false\n",
        encoding="utf-8",
    )

    apply_sync_to_clone(repo, "FaserF/web-demo", template_dir=ROOT)
    deploy_wf = (gh / "workflows" / "deploy_docs.yml").read_text(encoding="utf-8")
    assert f"reusable-website.yml@{TEMPLATE_VERSION}" in deploy_wf
    assert 'deploy_target: "cloudflare-pages"' in deploy_wf
    assert 'project_name: "web-demo"' in deploy_wf
    assert 'config_path: ".website.yml"' in deploy_wf
    assert "secrets: inherit" in deploy_wf


def test_renovate_v11_tracks_all_five_sdks_and_sha_pins_actions() -> None:
    preset = json.loads((ROOT / "renovate" / "default.json").read_text(encoding="utf-8"))
    assert TEMPLATE_VERSION in preset["description"]
    serialized = json.dumps(preset)
    assert "faserf-(ha-templates|addon-sdk|ai-core|update-core|ctl)" in serialized
    assert "faserf-(?:ha-templates|addon-sdk|ai-core|update-core|ctl)" in serialized
    assert "faserf_(?:ha_templates|addon_sdk|ai_core|update_core|ctl)" in serialized
    assert "faserf-(ha-templates|addon-sdk|ctl)" not in serialized

    repo_ren = json.loads(
        (ROOT / ".github" / "renovate.json").read_text(encoding="utf-8")
    )
    rules = repo_ren["packageRules"]
    ga_group = next(
        r for r in rules if r.get("groupName") == "github-actions dependencies"
    )
    assert ga_group["pinDigests"] is True
    assert not any(
        r.get("matchManagers") == ["github-actions"]
        and r.get("enabled") is False
        and "matchPackageNames" not in r
        and "pin" in (r.get("matchUpdateTypes") or [])
        for r in rules
    )


def test_v11_migration_codemod_upgrades_workflows_and_wheels(tmp_path: Path) -> None:
    from scripts.fleet_sync.codemod import apply_v11_migration_codemod

    wf = tmp_path / ".github" / "workflows"
    wf.mkdir(parents=True)
    caller = wf / "ci.yml"
    caller.write_text(
        "jobs:\n"
        "  ci:\n"
        "    uses: FaserF/repo-template/.github/workflows/reusable-ci.yml@v10\n"
        "  legacy:\n"
        "    uses: FaserF/repo-template/.github/workflows/reusable-ci.yml@v5\n"
        "  old:\n"
        "    uses: FaserF/repo-template/.github/workflows/reusable-openhands-resolver.yml@v9\n"
        "  links:\n"
        "    run: echo close-fixed-issues.yaml link-checker.yaml\n",
        encoding="utf-8",
    )
    cfg = tmp_path / ".github" / "repo-config.yml"
    cfg.write_text(
        "keep_local_workflows:\n  - close-fixed-issues.yaml\n  - link-checker.yaml\n",
        encoding="utf-8",
    )
    reqs = tmp_path / "requirements.txt"
    reqs.write_text(
        "faserf-ha-templates[test] @ https://github.com/FaserF/repo-template/releases/download/v10.2.0/faserf_ha_templates-10.2.0-py3-none-any.whl\n"
        "faserf-ai-core @ https://github.com/FaserF/repo-template/releases/download/v9.1.0/faserf_ai_core-9.1.0-py3-none-any.whl\n"
        "faserf-update-core @ https://github.com/FaserF/repo-template/releases/download/v8.5.0/faserf_update_core-8.5.0-py3-none-any.whl\n",
        encoding="utf-8",
    )
    changes = SyncChangeSet(repo_full_name="FaserF/demo", repo_type="python")
    # target_major < 11 is a safe no-op.
    assert apply_v11_migration_codemod(tmp_path, changes, target_major=10) == 0
    assert "@v10" in caller.read_text(encoding="utf-8")

    # Default call (TEMPLATE_MAJOR >= 11) performs full migration idempotently.
    expected_ver = (Path(__file__).resolve().parents[1] / "VERSION").read_text(encoding="utf-8").strip()
    expected_major = f"v{expected_ver.split('.', 1)[0]}"
    assert apply_v11_migration_codemod(tmp_path, changes) == 3
    wf_txt = caller.read_text(encoding="utf-8")
    assert f"reusable-ci.yml@{expected_major}" in wf_txt
    assert f"reusable-ai-solver.yml@{expected_major}" in wf_txt
    assert "reusable-openhands-resolver" not in wf_txt
    assert "close-fixed-issues.yml link-checker.yml" in wf_txt
    assert "close-fixed-issues.yml" in cfg.read_text(encoding="utf-8")
    assert "link-checker.yml" in cfg.read_text(encoding="utf-8")
    req_txt = reqs.read_text(encoding="utf-8")
    assert f"/v{expected_ver}/faserf_ha_templates-{expected_ver}-py3-none-any.whl" in req_txt
    assert f"/v{expected_ver}/faserf_ai_core-{expected_ver}-py3-none-any.whl" in req_txt
    assert f"/v{expected_ver}/faserf_update_core-{expected_ver}-py3-none-any.whl" in req_txt
    assert apply_v11_migration_codemod(tmp_path, changes, target_major=11) == 0


def test_fast_fleet_rollout_verify_remote_template_tag(monkeypatch) -> None:
    import subprocess

    from scripts import fast_fleet_rollout

    def fake_ok(cmd, timeout=30):
        assert cmd == [
            "git",
            "ls-remote",
            "--tags",
            "https://github.com/FaserF/repo-template.git",
            "refs/tags/v11",
        ]
        return subprocess.CompletedProcess(
            cmd, 0, stdout="deadbeef1234\trefs/tags/v11\n", stderr=""
        )

    monkeypatch.setattr(fast_fleet_rollout, "_run", fake_ok)
    ok, sha = fast_fleet_rollout.verify_remote_template_tag("v11")
    assert ok is True
    assert sha == "deadbeef1234"

    def fake_miss(cmd, timeout=30):
        return subprocess.CompletedProcess(
            cmd, 0, stdout="deadbeef1234\trefs/tags/v11.0.0-alpha\n", stderr=""
        )

    monkeypatch.setattr(fast_fleet_rollout, "_run", fake_miss)
    ok, msg = fast_fleet_rollout.verify_remote_template_tag("v11")
    assert ok is False
    assert "not found" in msg

