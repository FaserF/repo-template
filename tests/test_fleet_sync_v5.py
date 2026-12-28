"""Unit tests for W0-E: version_stamp, fleet_sync v5, codemod, manifest, addon_auth shim."""

from __future__ import annotations

import json
from pathlib import Path

from scripts import version_stamp
from scripts.fleet_sync import (
    TEMPLATE_VERSION,
    ChangeEntry,
    SyncChangeSet,
    apply_v5_frontend_codemod,
    get_caller_workflow_ci,
    get_caller_workflow_release,
    load_fleet_manifest,
    resolve_all_targets,
    sync_addon_ui_kit,
)
from scripts.fleet_sync.repo_files import sync_repo_config_yml

ROOT = Path(__file__).resolve().parents[1]


def test_template_version_matches_root_version() -> None:
    expected_major = (
        f"v{(ROOT / 'VERSION').read_text(encoding='utf-8').strip().split('.')[0]}"
    )
    assert TEMPLATE_VERSION == expected_major
    assert f"@{TEMPLATE_VERSION}" in get_caller_workflow_ci("python")
    assert f"@{TEMPLATE_VERSION}" in get_caller_workflow_release()


def test_version_stamp_write_and_check(tmp_path: Path) -> None:
    (tmp_path / "VERSION").write_text("5.0.0\n", encoding="utf-8")
    (tmp_path / "pyproject.toml").write_text(
        '[project]\nname = "faserf-repo-template"\nversion = "1.5.0"\n',
        encoding="utf-8",
    )
    fe_pkg = tmp_path / "frontend-template" / "ha-ui"
    fe_pkg.mkdir(parents=True)
    (tmp_path / "frontend-template" / "package.json").write_text(
        json.dumps({"name": "fe", "version": "3.0.0"}), encoding="utf-8"
    )
    (fe_pkg / "package.json").write_text(
        json.dumps(
            {
                "name": "@faserf/ha-ui",
                "version": "4.0.0",
                "peerDependencies": {"@faserf/tokens": "^4.0.0"},
            }
        ),
        encoding="utf-8",
    )
    pages_dir = tmp_path / "pages-template"
    pages_dir.mkdir()
    (pages_dir / "package.json").write_text(
        json.dumps({"name": "pages", "version": "2.3.0"}), encoding="utf-8"
    )
    sdk_dir = tmp_path / "packages" / "faserf-addon-sdk"
    sdk_dir.mkdir(parents=True)
    sdk_pyproject = sdk_dir / "pyproject.toml"
    sdk_pyproject.write_text(
        '[project]\nname = "faserf-addon-sdk"\nversion = "2.4.0"\n',
        encoding="utf-8",
    )
    sync_py = tmp_path / "scripts" / "fleet_template_sync.py"
    sync_py.parent.mkdir(parents=True)
    sync_py.write_text('__version__ = "1.5.0"\n', encoding="utf-8")
    const_py = tmp_path / "scripts" / "fleet_sync" / "constants.py"
    const_py.parent.mkdir(parents=True)
    const_py.write_text('TEMPLATE_VERSION = "v1"\n', encoding="utf-8")
    docs_dir = tmp_path / "docs"
    docs_dir.mkdir()
    (docs_dir / "FRONTEND_UI.md").write_text(
        "# Universal Frontend UI Kits (`@faserf/tokens`) — v4.0.0\n",
        encoding="utf-8",
    )

    drift_before = version_stamp.stamp_all(root=tmp_path, check=True)
    assert drift_before
    version_stamp.stamp_all(root=tmp_path, check=False)
    drift_after = version_stamp.stamp_all(root=tmp_path, check=True)
    assert drift_after == []

    # Python SDK is stamped lockstep with VERSION
    assert 'version = "5.0.0"' in sdk_pyproject.read_text(encoding="utf-8")
    ha_ui_json = json.loads((fe_pkg / "package.json").read_text(encoding="utf-8"))
    assert ha_ui_json["version"] == "5.0.0"
    assert ha_ui_json["peerDependencies"]["@faserf/tokens"] == "^5.0.0"
    assert 'TEMPLATE_VERSION = "v5"' in const_py.read_text(encoding="utf-8")


def test_fleet_manifest_loads_and_warns_missing(tmp_path: Path) -> None:
    manifest = load_fleet_manifest(ROOT / "fleet.yml")
    assert manifest["owner"] == "FaserF"
    assert "repo-template" in manifest["exclude"]
    assert len(manifest["repos"]) >= 45
    ignored_names = {entry["name"] for entry in manifest["ignored"]}
    for expected_ignored in (
        "ha-aldi",
        "ha-edeka",
        "ha-lidl",
        "ha-norma",
        "ha-penny",
        "ha-rewe",
        "CUSM",
        "SwitchCraft",
        "ha-komodo",
        "hass-oidc-server",
    ):
        assert expected_ignored in ignored_names
    active_names = {entry["name"] for entry in manifest["repos"]}
    for expected_active in ("ha-valetudo", "fabi" + "seitz.de", "morphe-autobuilds"):
        assert expected_active in active_names
    for excluded_active in ("ha-komodo", "hass-oidc-server", "ha-aldi", "CUSM"):
        assert excluded_active not in active_names
    grocery = next(e for e in manifest["repos"] if e["name"] == "ha-grocery-deals")
    assert set(grocery["replaces"]) == {
        "ha-aldi",
        "ha-edeka",
        "ha-lidl",
        "ha-norma",
        "ha-penny",
        "ha-rewe",
    }

    custom = tmp_path / "fleet.yml"
    custom.write_text(
        "owner: FaserF\nexclude:\n  - repo-template\nignored:\n  - name: ha-aldi\n    reason: replaced\nrepos:\n  - name: ha-openwrt\n    type: ha-integration\n    eco: ha\n",
        encoding="utf-8",
    )

    def fake_gh(cmd: list[str]) -> tuple[int, str, str]:
        return (
            0,
            json.dumps(
                [
                    {"name": "ha-openwrt"},
                    {"name": "repo-template"},
                    {"name": "ha-aldi"},
                    {"name": "new-unlisted-repo"},
                ]
            ),
            "",
        )

    targets, missing = resolve_all_targets(manifest_path=custom, gh_runner=fake_gh)
    assert targets == ["FaserF/ha-openwrt"]
    assert missing == ["FaserF/new-unlisted-repo"]


def test_addon_ui_sync_copies_pwa_core(tmp_path: Path) -> None:
    tpl = tmp_path / "frontend-template"
    addon_src = tpl / "addon-ui"
    addon_src.mkdir(parents=True)
    (addon_src / "App.tsx").write_text(
        "export const App = () => null;\n", encoding="utf-8"
    )
    pwa_src = tpl / "pwa-core" / "src"
    pwa_src.mkdir(parents=True)
    (tpl / "pwa-core" / "package.json").write_text(
        '{"name":"@faserf/pwa-core"}\n', encoding="utf-8"
    )
    (pwa_src / "index.ts").write_text("export const pwa = true;\n", encoding="utf-8")

    clone = tmp_path / "repo"
    clone.mkdir()
    changes = SyncChangeSet(repo_full_name="FaserF/hassio-addons", repo_type="ha-addon")
    enabled = sync_addon_ui_kit(
        clone,
        prev_manifest={},
        repo_cfg={"frontend": {"enabled": True, "mode": "addon-ui"}},
        changes=changes,
        template_root=tpl,
    )
    assert enabled is True
    assert (clone / ".shared" / "addon_ui" / "App.tsx").is_file()
    assert (clone / ".shared" / "pwa-core" / "package.json").is_file()
    assert (clone / ".shared" / "pwa-core" / "src" / "index.ts").is_file()


def test_v5_frontend_codemod_renames_and_package_mode(tmp_path: Path) -> None:
    pkg = tmp_path / "package.json"
    pkg.write_text(
        json.dumps(
            {
                "dependencies": {
                    "@faserf/ha-ui": "^4.0.0",
                    "@faserf/tokens": "^3.1.0",
                    "react": "^19.0.0",
                }
            }
        ),
        encoding="utf-8",
    )
    app = tmp_path / "src" / "panel.ts"
    app.parent.mkdir(parents=True)
    app.write_text(
        'import { Shell } from "../../frontend/shared/ha-panel-shell";\n'
        'const attr = "data-theme";\n'
        'const el = `<html data-theme="glass">`;\n'
        'const modes = ["auto", "glass", "minimal"]; // data-faserf-theme\n',
        encoding="utf-8",
    )
    changes = SyncChangeSet(repo_full_name="FaserF/ha-demo", repo_type="ha-integration")
    count = apply_v5_frontend_codemod(
        tmp_path,
        repo_cfg={"frontend": {"package_mode": True}},
        changes=changes,
    )
    assert count == 2

    from scripts.fleet_sync.constants import TEMPLATE_MAJOR

    updated_pkg = json.loads(pkg.read_text(encoding="utf-8"))
    assert updated_pkg["dependencies"]["@faserf/ha-ui"] == f"^{TEMPLATE_MAJOR}.0.0"
    assert updated_pkg["dependencies"]["@faserf/tokens"] == f"^{TEMPLATE_MAJOR}.0.0"
    assert updated_pkg["dependencies"]["react"] == "^19.0.0"

    updated_app = app.read_text(encoding="utf-8")
    assert "data-theme" not in updated_app
    assert "data-faserf-theme" in updated_app
    assert 'data-faserf-theme="dark"' in updated_app
    assert '"@faserf/ha-ui"' in updated_app


def test_legacy_hermes_repo_yml_migrates(tmp_path: Path) -> None:
    gh_dir = tmp_path / ".github"
    gh_dir.mkdir()
    (gh_dir / "hermes-repo.yml").write_text(
        "type: python\nprofile: full\n", encoding="utf-8"
    )
    changes = SyncChangeSet(repo_full_name="FaserF/demo", repo_type="python")
    sync_repo_config_yml(gh_dir, "FaserF/demo", "python", changes)
    assert not (gh_dir / "hermes-repo.yml").exists()
    assert (gh_dir / "repo-config.yml").is_file()
    assert any(
        isinstance(c, ChangeEntry)
        and "hermes-repo.yml -> .github/repo-config.yml" in c.note
        for c in changes.configs
    )


def test_version_stamp_website_scaffold_and_constants(tmp_path: Path) -> None:
    (tmp_path / "VERSION").write_text("11.0.0\n", encoding="utf-8")

    website_pkg = tmp_path / "website-template" / "package.json"
    website_pkg.parent.mkdir(parents=True)
    website_pkg.write_text(
        json.dumps(
            {
                "name": "faserf-website-template",
                "version": "9.0.0",
                "dependencies": {
                    "@faserf/astro-ui": "file:../frontend-template/astro-ui",
                    "@faserf/tokens": "^9.0.0",
                },
            }
        ),
        encoding="utf-8",
    )

    scaffold_pkg = tmp_path / "frontend-template" / "scaffold" / "package.json.template"
    scaffold_pkg.parent.mkdir(parents=True)
    scaffold_pkg.write_text(
        json.dumps(
            {
                "name": "__PKG_NAME__",
                "version": "9.0.0",
                "dependencies": {"@faserf/ha-ui": "^9.0.0"},
            }
        ),
        encoding="utf-8",
    )

    addon_pkg = (
        tmp_path
        / "frontend-template"
        / "scaffold"
        / "addon-ui"
        / "package.json.template"
    )
    addon_pkg.parent.mkdir(parents=True)
    addon_pkg.write_text(
        json.dumps(
            {
                "name": "__PKG_NAME__",
                "version": "9.0.0",
                "devDependencies": {"@faserf/toolchain": "^9.0.0"},
            }
        ),
        encoding="utf-8",
    )

    const_py = tmp_path / "scripts" / "fleet_sync" / "constants.py"
    const_py.parent.mkdir(parents=True)
    const_py.write_text(
        'TEMPLATE_VERSION = "v9"\n'
        "TEMPLATE_MAJOR = 9\n"
        'TEMPLATE_RELEASE_FALLBACK = "9.0.0"\n',
        encoding="utf-8",
    )

    assert version_stamp.stamp_all(root=tmp_path, check=True)
    version_stamp.stamp_all(root=tmp_path, check=False)
    assert version_stamp.stamp_all(root=tmp_path, check=True) == []

    website_data = json.loads(website_pkg.read_text(encoding="utf-8"))
    assert website_data["version"] == "11.0.0"
    assert (
        website_data["dependencies"]["@faserf/astro-ui"]
        == "file:../frontend-template/astro-ui"
    )
    assert website_data["dependencies"]["@faserf/tokens"] == "^11.0.0"

    scaffold_data = json.loads(scaffold_pkg.read_text(encoding="utf-8"))
    assert scaffold_data["name"] == "__PKG_NAME__"
    assert scaffold_data["version"] == "11.0.0"
    assert scaffold_data["dependencies"]["@faserf/ha-ui"] == "^11.0.0"

    addon_data = json.loads(addon_pkg.read_text(encoding="utf-8"))
    assert addon_data["version"] == "11.0.0"
    assert addon_data["devDependencies"]["@faserf/toolchain"] == "^11.0.0"

    const_text = const_py.read_text(encoding="utf-8")
    assert 'TEMPLATE_VERSION = "v11"' in const_text
    assert "TEMPLATE_MAJOR = 11" in const_text
    assert 'TEMPLATE_RELEASE_FALLBACK = "11.0.0"' in const_text


def test_agents_md_v11_ssot_and_no_legacy_appends(tmp_path: Path) -> None:
    from scripts.fleet_sync.agents_md import render_agents_md
    from scripts.fleet_sync.codemod import (
        apply_v6_codemod,
        ensure_agent_tooling_and_template_rules,
        ensure_agx_offload_rule,
    )

    rendered = render_agents_md("FaserF/demo-web", "web")
    assert "@faserf/tokens@12" in rendered
    assert "@v12" in rendered
    assert "faserf-agy-suite" in rendered

    agents = tmp_path / "AGENTS.md"
    agents.write_text(rendered, encoding="utf-8")
    changes = SyncChangeSet(repo_full_name="FaserF/demo-web", repo_type="web")

    assert ensure_agx_offload_rule(tmp_path, changes) == 0
    apply_v6_codemod(tmp_path, "web", {}, changes)
    content = agents.read_text(encoding="utf-8")
    assert "faserf-agx-offload-v1" not in content
    assert "faserf-agy-memory" not in content
    assert "agy-vector-query" not in content

    ensure_agent_tooling_and_template_rules(tmp_path, changes)
    updated = agents.read_text(encoding="utf-8")
    assert "faserf-agy-memory" not in updated
    assert "agy-vector-query" not in updated

