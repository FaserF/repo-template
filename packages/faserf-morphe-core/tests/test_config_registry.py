"""Tests for de-personalized app/source registry and override merging."""

from __future__ import annotations

import json
from pathlib import Path

import pytest

from faserf_morphe.engine.config_registry import (
    DEFAULT_APPS,
    DEFAULT_SOURCES,
    load_app_registry,
)


def test_default_registry_matches_open_source_catalog() -> None:
    registry = load_app_registry()
    assert set(registry.apps) == {
        "youtube",
        "youtube-music",
        "reddit",
        "soundcloud",
        "google-photos",
    }
    assert registry.apps["youtube"].source == "morphe"
    assert registry.apps["youtube-music"].source == "morphe"
    assert registry.apps["reddit"].source == "morphe"
    assert registry.apps["soundcloud"].source == "longthree1"
    assert registry.apps["google-photos"].source == "akash-photos"

    assert registry.sources["morphe"].patches_repo == "MorpheApp/morphe-patches"
    assert registry.sources["longthree1"].patches_repo == "longthree1/morphe-patches"
    assert registry.sources["akash-photos"].patches_repo == "Akash-Sriram/morphe-google-photos"

    targets = registry.to_target_specs()
    assert len(targets) == 5
    assert {t.app_name for t in targets} == set(DEFAULT_APPS)
    assert all(t.arch == "arm64-v8a" for t in targets)


def test_override_merges_sources_and_apps_without_mutating_defaults(tmp_path: Path) -> None:
    override_file = tmp_path / "apps.json"
    override_file.write_text(
        json.dumps(
            {
                "sources": {
                    "custom-revanced": {
                        "cli_repo": "ReVanced/revanced-cli",
                        "patches_repo": "ReVanced/revanced-patches",
                        "patches_asset_glob": "*.rvp",
                    },
                    "morphe": {
                        "patches_tag": "v5.0.0",
                    },
                },
                "apps": {
                    "reddit": {"enabled": False},
                    "youtube": {"version": "20.12.34", "arches": ["arm64-v8a", "armeabi-v7a"]},
                    "demo-app": {
                        "source": "custom-revanced",
                        "package_name": "com.example.demo",
                        "arches": ["universal"],
                    },
                },
            }
        ),
        encoding="utf-8",
    )

    registry = load_app_registry(override_file)
    assert registry.sources["morphe"].patches_tag == "v5.0.0"
    assert registry.sources["custom-revanced"].patches_asset_glob == "*.rvp"
    assert registry.apps["reddit"].enabled is False
    assert registry.apps["youtube"].version == "20.12.34"
    assert registry.apps["demo-app"].package_name == "com.example.demo"

    enabled_names = [app.app_name for app in registry.enabled_apps()]
    assert "reddit" not in enabled_names
    assert "demo-app" in enabled_names

    # Ensure module-level defaults remain untouched.
    assert DEFAULT_SOURCES["morphe"].patches_tag == "latest"
    assert DEFAULT_APPS["reddit"].enabled is True
    assert DEFAULT_APPS["youtube"].version == ""
    assert "demo-app" not in DEFAULT_APPS


def test_env_data_dir_override_and_legacy_patch_list(
    tmp_path: Path,
    monkeypatch: pytest.MonkeyPatch,
) -> None:
    morphe_dir = tmp_path / "morphe"
    morphe_dir.mkdir(parents=True)
    (morphe_dir / "apps.json").write_text(
        json.dumps(
            {
                "patch_list": [
                    {"app_name": "soundcloud", "enabled": False},
                    {"app_name": "alt-app", "source": "morphe", "package": "com.example.alt"},
                ]
            }
        ),
        encoding="utf-8",
    )
    monkeypatch.setenv("DATA_DIR", str(tmp_path))

    registry = load_app_registry()
    assert registry.apps["soundcloud"].enabled is False
    assert registry.apps["alt-app"].package_name == "com.example.alt"


def test_missing_override_and_invalid_schema(tmp_path: Path) -> None:
    missing = load_app_registry(tmp_path / "nonexistent.json")
    assert set(missing.apps) == set(DEFAULT_APPS)

    bad = tmp_path / "bad.json"
    bad.write_text("[]", encoding="utf-8")
    with pytest.raises(ValueError, match="must be a JSON object"):
        load_app_registry(bad)

    bad_src = tmp_path / "bad_src.json"
    bad_src.write_text(json.dumps({"sources": {"broken": {"cli_repo": "a/b"}}}), encoding="utf-8")
    with pytest.raises(ValueError, match="requires both 'cli_repo' and 'patches_repo'"):
        load_app_registry(bad_src)
