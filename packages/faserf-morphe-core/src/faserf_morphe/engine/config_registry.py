"""De-personalized default app/source/patch catalog and override registry loader."""

from __future__ import annotations

import json
import os
from collections.abc import Mapping
from dataclasses import dataclass, field, replace
from pathlib import Path
from typing import Any

from faserf_morphe.engine.update_checker import AppTargetSpec


@dataclass(frozen=True)
class PatchSourceSpec:
    """Open-source patcher CLI and patch bundle GitHub repositories."""

    name: str
    cli_repo: str
    patches_repo: str
    cli_tag: str = "latest"
    patches_tag: str = "latest"
    cli_asset_glob: str = "morphe-cli-*.jar"
    patches_asset_glob: str = "*.mpp"


@dataclass(frozen=True)
class AppCatalogSpec:
    """Single app definition tying upstream identifiers to a patch source."""

    app_name: str
    source: str
    package_name: str
    arches: tuple[str, ...] = ("arm64-v8a",)
    version: str = ""
    display_name: str = ""
    mirrors: dict[str, dict[str, str]] = field(default_factory=dict)
    include_patches: tuple[str, ...] = ()
    exclude_patches: tuple[str, ...] = ()
    enabled: bool = True


@dataclass(frozen=True)
class AppRegistry:
    """Merged patch source and application catalog."""

    sources: dict[str, PatchSourceSpec]
    apps: dict[str, AppCatalogSpec]

    def enabled_apps(self) -> list[AppCatalogSpec]:
        """Return enabled app definitions sorted deterministically by app_name."""
        return [self.apps[name] for name in sorted(self.apps) if self.apps[name].enabled]

    def to_target_specs(self) -> list[AppTargetSpec]:
        """Expand enabled apps and arches into incremental update-planner targets."""
        return [
            AppTargetSpec(app.app_name, app.source, arch, app.version, app.package_name)
            for app in self.enabled_apps()
            for arch in (app.arches or ("universal",))
        ]


DEFAULT_SOURCES: dict[str, PatchSourceSpec] = {
    "morphe": PatchSourceSpec("morphe", "MorpheApp/morphe-cli", "MorpheApp/morphe-patches"),
    "longthree1": PatchSourceSpec("longthree1", "MorpheApp/morphe-cli", "longthree1/morphe-patches"),
    "akash-photos": PatchSourceSpec("akash-photos", "MorpheApp/morphe-cli", "Akash-Sriram/morphe-google-photos"),
}

DEFAULT_APPS: dict[str, AppCatalogSpec] = {
    "youtube": AppCatalogSpec(
        "youtube", "morphe", "com.google.android.youtube", display_name="YouTube",
        mirrors={
            "apkmirror": {"org": "google-inc", "name": "youtube", "type": "APK", "dpi": "nodpi"},
            "apkpure": {"name": "youtube"},
            "uptodown": {"name": "youtube"},
        },
    ),
    "youtube-music": AppCatalogSpec(
        "youtube-music", "morphe", "com.google.android.apps.youtube.music", display_name="YouTube Music",
        mirrors={
            "apkmirror": {"org": "google-inc", "name": "youtube-music", "type": "APK", "dpi": "nodpi"},
            "apkpure": {"name": "youtube-music"},
            "uptodown": {"name": "youtube-music"},
        },
    ),
    "reddit": AppCatalogSpec(
        "reddit", "morphe", "com.reddit.frontpage", display_name="Reddit",
        mirrors={
            "apkmirror": {"org": "redditinc", "name": "reddit"},
            "apkpure": {"name": "reddit-apk"},
            "uptodown": {"name": "reddit-official-app"},
        },
    ),
    "soundcloud": AppCatalogSpec(
        "soundcloud", "longthree1", "com.soundcloud.android", display_name="SoundCloud",
        mirrors={
            "apkmirror": {
                "org": "soundcloud", "name": "soundcloud-soundcloud",
                "release_prefix": "soundcloud-the-music-you-love", "type": "BUNDLE", "dpi": "nodpi",
            },
            "apkpure": {"name": "sound-cloud-android"},
            "uptodown": {"name": "soundcloud"},
        },
    ),
    "google-photos": AppCatalogSpec(
        "google-photos", "akash-photos", "com.google.android.apps.photos", display_name="Google Photos",
        mirrors={
            "apkmirror": {"org": "google-inc", "name": "photos", "type": "BUNDLE", "dpi": "120-640dpi"},
            "apkpure": {"name": "google-photos"},
            "uptodown": {"name": "google-photos"},
        },
    ),
}


def _to_str_tuple(raw: Any, fallback: tuple[str, ...]) -> tuple[str, ...]:
    if raw is None:
        return fallback
    if not isinstance(raw, list):
        raise ValueError(f"Expected list of strings, got {type(raw).__name__}")
    return tuple(str(item).strip() for item in raw if str(item).strip())


def _merge_source(sources: dict[str, PatchSourceSpec], name: str, raw: Mapping[str, Any]) -> None:
    existing = sources.get(name)
    if existing is not None:
        sources[name] = replace(
            existing,
            cli_repo=str(raw.get("cli_repo", existing.cli_repo)),
            patches_repo=str(raw.get("patches_repo", existing.patches_repo)),
            cli_tag=str(raw.get("cli_tag", existing.cli_tag)),
            patches_tag=str(raw.get("patches_tag", existing.patches_tag)),
            cli_asset_glob=str(raw.get("cli_asset_glob", existing.cli_asset_glob)),
            patches_asset_glob=str(raw.get("patches_asset_glob", existing.patches_asset_glob)),
        )
        return
    cli_repo = str(raw.get("cli_repo", "")).strip()
    patches_repo = str(raw.get("patches_repo", "")).strip()
    if not cli_repo or not patches_repo:
        raise ValueError(f"Source {name!r} requires both 'cli_repo' and 'patches_repo'")
    sources[name] = PatchSourceSpec(
        name=name, cli_repo=cli_repo, patches_repo=patches_repo,
        cli_tag=str(raw.get("cli_tag", "latest")),
        patches_tag=str(raw.get("patches_tag", "latest")),
        cli_asset_glob=str(raw.get("cli_asset_glob", "morphe-cli-*.jar")),
        patches_asset_glob=str(raw.get("patches_asset_glob", "*.mpp")),
    )


def _merge_app(apps: dict[str, AppCatalogSpec], name: str, raw: Mapping[str, Any]) -> None:
    existing = apps.get(name)
    merged_mirrors = {k: dict(v) for k, v in existing.mirrors.items()} if existing else {}
    mirrors_raw = raw.get("mirrors")
    if isinstance(mirrors_raw, Mapping):
        for m_name, m_cfg in mirrors_raw.items():
            if isinstance(m_cfg, Mapping):
                merged_mirrors[str(m_name)] = {str(k): str(v) for k, v in m_cfg.items()}
    if existing is not None:
        apps[name] = replace(
            existing,
            source=str(raw.get("source", existing.source)),
            package_name=str(raw.get("package_name", raw.get("package", existing.package_name))),
            arches=_to_str_tuple(raw.get("arches"), existing.arches),
            version=str(raw.get("version", existing.version)),
            display_name=str(raw.get("display_name", existing.display_name)),
            mirrors=merged_mirrors,
            include_patches=_to_str_tuple(raw.get("include_patches"), existing.include_patches),
            exclude_patches=_to_str_tuple(raw.get("exclude_patches"), existing.exclude_patches),
            enabled=bool(raw.get("enabled", existing.enabled)),
        )
        return
    source = str(raw.get("source", "")).strip()
    if not source:
        raise ValueError(f"App {name!r} requires a 'source'")
    apps[name] = AppCatalogSpec(
        app_name=name, source=source,
        package_name=str(raw.get("package_name", raw.get("package", ""))),
        arches=_to_str_tuple(raw.get("arches"), ("arm64-v8a",)),
        version=str(raw.get("version", "")),
        display_name=str(raw.get("display_name", name)),
        mirrors=merged_mirrors,
        include_patches=_to_str_tuple(raw.get("include_patches"), ()),
        exclude_patches=_to_str_tuple(raw.get("exclude_patches"), ()),
        enabled=bool(raw.get("enabled", True)),
    )


def load_app_registry(override_path: Path | str | None = None) -> AppRegistry:
    """Return default catalog merged with optional ``DATA_DIR/morphe/apps.json`` overrides."""
    sources = dict(DEFAULT_SOURCES)
    apps = {
        name: replace(spec, mirrors={k: dict(v) for k, v in spec.mirrors.items()})
        for name, spec in DEFAULT_APPS.items()
    }
    if override_path is not None:
        resolved: Path | None = Path(override_path)
    else:
        data_dir = os.environ.get("DATA_DIR", "").strip()
        resolved = Path(data_dir) / "morphe" / "apps.json" if data_dir else None
    if resolved is None or not resolved.is_file():
        return AppRegistry(sources=sources, apps=apps)

    payload = json.loads(resolved.read_text(encoding="utf-8"))
    if not isinstance(payload, dict):
        raise ValueError(f"Override registry at {resolved} must be a JSON object")

    sources_raw = payload.get("sources")
    if isinstance(sources_raw, Mapping):
        for src_name, src_cfg in sources_raw.items():
            if not isinstance(src_cfg, Mapping):
                raise ValueError(f"Invalid source entry {src_name!r} in {resolved}")
            _merge_source(sources, str(src_name).strip(), src_cfg)

    apps_raw = payload.get("apps", payload.get("patch_list"))
    if isinstance(apps_raw, Mapping):
        for app_name, app_cfg in apps_raw.items():
            if not isinstance(app_cfg, Mapping):
                raise ValueError(f"Invalid app entry {app_name!r} in {resolved}")
            _merge_app(apps, str(app_name).strip(), app_cfg)
    elif isinstance(apps_raw, list):
        for item in apps_raw:
            if not isinstance(item, Mapping):
                raise ValueError(f"Invalid app list item in {resolved}")
            app_name = str(item.get("app_name") or item.get("name") or "").strip()
            if not app_name:
                raise ValueError(f"App list item missing 'app_name' in {resolved}")
            _merge_app(apps, app_name, item)
    elif apps_raw is not None:
        raise ValueError(f"'apps' field in {resolved} must be a dict or list")
    return AppRegistry(sources=sources, apps=apps)
