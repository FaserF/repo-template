"""Unit tests for scripts/ci_affected_gradle.py."""

from __future__ import annotations

import pathlib
import sys

SCRIPTS_DIR = pathlib.Path(__file__).resolve().parent.parent / "scripts"
if str(SCRIPTS_DIR) not in sys.path:
    sys.path.insert(0, str(SCRIPTS_DIR))

import ci_affected_gradle as cag  # noqa: E402


def _make_sample_repo(root: pathlib.Path) -> None:
    (root / "settings.gradle.kts").write_text(
        'include(":app", ":core:ambilight-core", ":core:faserf-common", ":feature:nexscore", ":feature:cinema")\n'
        'include(":app-desktop")\n'
        'project(":app-desktop").projectDir = file("desktop/app")\n',
        encoding="utf-8",
    )
    files = {
        "app/build.gradle.kts": (
            'productFlavors { create("standard"); create("fullFleet") }\n'
            'dependencies {\n'
            '  implementation(project(":core:ambilight-core"))\n'
            '  implementation(project(":core:faserf-common"))\n'
            '  implementation(project(":feature:nexscore"))\n'
            '  implementation(project(":feature:cinema"))\n'
            '}\n'
        ),
        "core/ambilight-core/build.gradle.kts": 'plugins { kotlin("jvm") }\n',
        "core/faserf-common/build.gradle.kts": 'plugins { id("com.android.library") }\n',
        "feature/nexscore/build.gradle.kts": 'dependencies { implementation(project(":core:faserf-common")) }\n',
        "feature/cinema/build.gradle.kts": 'dependencies { implementation(project(":core:faserf-common")) }\n',
        "desktop/app/build.gradle.kts": 'plugins { kotlin("jvm") }\ndependencies { implementation(project(":core:ambilight-core")) }\n',
    }
    for rel, content in files.items():
        p = root / rel
        p.parent.mkdir(parents=True, exist_ok=True)
        p.write_text(content, encoding="utf-8")
    for d in ("desktop/omnidesk", "web", "server", "plugins"):
        (root / d).mkdir(parents=True, exist_ok=True)


def test_single_feature_module_change(tmp_path: pathlib.Path) -> None:
    _make_sample_repo(tmp_path)
    out = cag.compute_affected(tmp_path, ["feature/nexscore/src/main/Score.kt"])
    assert out["is_full"] == "false"
    assert out["changed_modules"] == "app feature:nexscore"
    assert ":feature:nexscore:testDebugUnitTest" in out["gradle_test_tasks"]
    assert ":feature:cinema:testDebugUnitTest" not in out["gradle_test_tasks"]
    assert out["run_android_apk"] == "true"
    assert out["run_desktop"] == "false"
    assert out["run_web"] == "false"
    assert out["run_e2e_android"] == "true"
    assert out["run_e2e_desktop"] == "false"
    assert out["run_e2e_web"] == "false"


def test_shared_ambilight_core_triggers_desktop_and_android(tmp_path: pathlib.Path) -> None:
    _make_sample_repo(tmp_path)
    out = cag.compute_affected(tmp_path, ["core/ambilight-core/src/main/Color.kt"])
    assert out["run_android_checks"] == "true"
    assert out["run_desktop"] == "true"
    assert out["run_desktop_rust"] == "false"
    assert out["changed_modules"] == "app core:ambilight-core"
    assert ":core:ambilight-core:test" in out["gradle_test_tasks"]


def test_faserf_common_fans_out_to_dependents(tmp_path: pathlib.Path) -> None:
    _make_sample_repo(tmp_path)
    out = cag.compute_affected(tmp_path, ["core/faserf-common/src/main/Base.kt"])
    assert "feature:nexscore" in out["changed_modules"]
    assert "feature:cinema" in out["changed_modules"]
    assert "core:ambilight-core" not in out["changed_modules"]


def test_web_only_skips_android_and_desktop(tmp_path: pathlib.Path) -> None:
    _make_sample_repo(tmp_path)
    out = cag.compute_affected(tmp_path, ["web/src/App.tsx"])
    assert out["run_android_checks"] == "false"
    assert out["run_android_apk"] == "false"
    assert out["run_desktop"] == "false"
    assert out["run_web"] == "true"
    assert out["run_e2e_web"] == "true"
    assert out["gradle_test_tasks"] == ""


def test_desktop_app_vs_omnidesk_rust(tmp_path: pathlib.Path) -> None:
    _make_sample_repo(tmp_path)
    out_ui = cag.compute_affected(tmp_path, ["desktop/app/src/main/Main.kt"])
    assert out_ui["run_desktop"] == "true"
    assert out_ui["run_desktop_rust"] == "false"
    assert out_ui["run_android_checks"] == "false"

    out_rust = cag.compute_affected(tmp_path, ["desktop/omnidesk/src/main.rs"])
    assert out_rust["run_desktop"] == "true"
    assert out_rust["run_desktop_rust"] == "true"
    assert out_rust["run_android_checks"] == "false"


def test_server_only(tmp_path: pathlib.Path) -> None:
    _make_sample_repo(tmp_path)
    out = cag.compute_affected(tmp_path, ["server/gateway.py"])
    assert out["run_server"] == "true"
    assert out["run_e2e_web"] == "true"
    assert out["run_web"] == "false"
    assert out["run_android_checks"] == "false"
    assert out["run_desktop"] == "false"


def test_docs_only_skips_everything(tmp_path: pathlib.Path) -> None:
    _make_sample_repo(tmp_path)
    out = cag.compute_affected(tmp_path, ["docs/guide.md", "README.md"])
    assert out["reason"] == "docs-only"
    assert out["run_fast_gates"] == "false"
    assert out["run_android_checks"] == "false"
    assert out["run_desktop"] == "false"
    assert out["run_web"] == "false"


def test_release_tag_and_root_build_force_full(tmp_path: pathlib.Path) -> None:
    _make_sample_repo(tmp_path)
    out_tag = cag.compute_affected(tmp_path, ["docs/guide.md"], ref_name="refs/tags/v1.0.0")
    assert out_tag["is_full"] == "true"
    assert "lintFullFleetRelease" in out_tag["gradle_lint_tasks"]

    out_root = cag.compute_affected(tmp_path, ["gradle/libs.versions.toml"])
    assert out_root["is_full"] == "true"

    out_nodiff = cag.compute_affected(tmp_path, [])
    assert out_nodiff["is_full"] == "true"


def test_self_test() -> None:
    assert cag._run_self_test() == 0
