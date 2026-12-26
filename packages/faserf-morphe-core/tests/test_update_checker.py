"""Tests for incremental update checker and manifest persistence."""

from __future__ import annotations

from pathlib import Path

from faserf_morphe.engine.update_checker import (
    AppTargetSpec,
    RebuildReason,
    compare_versions,
    detect_arch_from_filename,
    extract_version_from_filename,
    load_manifest,
    make_entry_key,
    plan_incremental_updates,
    record_successful_build,
    save_manifest,
)
from faserf_morphe.models import BuildManifestEntry


def test_filename_version_and_arch_extraction() -> None:
    apk = "media-app-arm64-v8a-morphe-v19.45.38.apk"
    assert detect_arch_from_filename(apk) == "arm64-v8a"
    assert extract_version_from_filename(apk) == "19.45.38"

    apk_v7 = "media-app-armeabi-v7a-revanced-v2.1.0(1234).apk"
    assert detect_arch_from_filename(apk_v7) == "armeabi-v7a"
    assert extract_version_from_filename(apk_v7) == "2.1.0(1234)"

    assert extract_version_from_filename("no-version-arm64-v8a.apk") == ""
    assert compare_versions("19.10.0", "19.2.9") == 1
    assert compare_versions("19.2.0", "19.2") == 0
    assert compare_versions("18.9.1", "19.0.0") == -1


def test_incremental_plan_skip_rebuild_and_force() -> None:
    unchanged_target = AppTargetSpec("app-a", "morphe", "arm64-v8a")
    src_changed_target = AppTargetSpec("app-b", "revanced", "arm64-v8a")
    ver_changed_target = AppTargetSpec("app-c", "morphe", "universal")
    missing_target = AppTargetSpec("app-d", "morphe", "universal")

    entries = {
        unchanged_target.key: BuildManifestEntry(
            key=unchanged_target.key,
            app_name="app-a",
            source="morphe",
            arch="arm64-v8a",
            apk="app-a-arm64-v8a-morphe-v1.0.0.apk",
            built_version="1.0.0",
            source_sig="sig-1",
            version_agnostic=True,
            version_mode="store_latest",
        ),
        src_changed_target.key: BuildManifestEntry(
            key=src_changed_target.key,
            app_name="app-b",
            source="revanced",
            arch="arm64-v8a",
            apk="app-b-arm64-v8a-revanced-v2.0.0.apk",
            built_version="2.0.0",
            source_sig="sig-old",
        ),
        ver_changed_target.key: BuildManifestEntry(
            key=ver_changed_target.key,
            app_name="app-c",
            source="morphe",
            arch="universal",
            apk="app-c-universal-morphe-v3.0.0.apk",
            built_version="3.0.0",
            source_sig="sig-1",
            version_agnostic=True,
            version_mode="store_latest",
        ),
    }

    plan = plan_incremental_updates(
        targets=[unchanged_target, src_changed_target, ver_changed_target, missing_target],
        manifest_entries=entries,
        source_signatures={"morphe": "sig-1", "revanced": "sig-new"},
        latest_app_versions={"app-a": "1.0.0", "app-c": "3.1.0"},
        available_apks={
            "app-a-arm64-v8a-morphe-v1.0.0.apk",
            "app-b-arm64-v8a-revanced-v2.0.0.apk",
            "app-c-universal-morphe-v3.0.0.apk",
        },
    )

    assert plan.has_updates is True
    assert [e.key for e in plan.carry_over] == [unchanged_target.key]

    reasons_by_key = {item.target.key: item.reasons for item in plan.to_rebuild}
    assert reasons_by_key[src_changed_target.key] == (RebuildReason.SOURCE_CHANGED,)
    assert reasons_by_key[ver_changed_target.key] == (RebuildReason.APP_VERSION_CHANGED,)
    assert reasons_by_key[missing_target.key] == (RebuildReason.MISSING_ENTRY,)

    # Forced full rebuild schedules even unchanged entries.
    forced_plan = plan_incremental_updates(
        targets=[unchanged_target],
        manifest_entries=entries,
        source_signatures={"morphe": "sig-1"},
        force_full=True,
        available_apks={"app-a-arm64-v8a-morphe-v1.0.0.apk"},
    )
    assert len(forced_plan.to_rebuild) == 1
    assert RebuildReason.FORCED in forced_plan.to_rebuild[0].reasons


def test_manifest_roundtrip_and_record_update(tmp_path: Path) -> None:
    manifest_file = tmp_path / "manifest.json"
    key = make_entry_key("app-x", "morphe", "arm64-v8a")
    entry = BuildManifestEntry(
        key=key,
        app_name="app-x",
        source="morphe",
        arch="arm64-v8a",
        apk="app-x-arm64-v8a-morphe-v4.2.0.apk",
        built_version="4.2.0",
        source_sig="v1.5.0",
        package_name="com.example.x",
        version_code=420,
        sha256="abc123",
        size=1024,
    )
    updated = record_successful_build({}, entry)
    save_manifest(manifest_file, updated)
    loaded = load_manifest(manifest_file)
    assert key in loaded
    assert loaded[key].built_version == "4.2.0"
    assert loaded[key].package_name == "com.example.x"
    assert loaded[key].version_code == 420
