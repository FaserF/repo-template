"""Tests for scripts/project_identity.py, sync_project_identity.py, and version_bumpers integration."""

from __future__ import annotations

import json
import os
from pathlib import Path

from PIL import Image, ImageDraw

from scripts import version_bumpers as vb
from scripts.project_identity import (
    derive_version_code,
    extract_transparent_master,
    resolve_identity,
)
from scripts.sync_project_identity import main as sync_main
from scripts.sync_project_identity import sync_website_public_icons


def _make_sample_logo_with_dark_core(path: Path) -> None:
    """Draw a rounded cobalt box on pure white with an interior white highlight core."""
    img = Image.new("RGB", (512, 512), (255, 255, 255))
    draw = ImageDraw.Draw(img)
    draw.rounded_rectangle([80, 80, 432, 432], radius=64, fill=(29, 78, 216))
    draw.rounded_rectangle([136, 136, 376, 376], radius=40, fill=(15, 23, 42))
    # Pure white interior tile that MUST stay opaque (not flood-filled away).
    draw.rounded_rectangle([200, 200, 312, 312], radius=24, fill=(255, 255, 255))
    img.save(path, format="PNG")


def test_resolve_identity_auto_and_overrides(tmp_path: Path) -> None:
    (tmp_path / "app-identity.json").write_text(
        json.dumps(
            {
                "displayName": "Cevlon",
                "shortName": "Cevlon",
                "slug": "cevlon",
                "repoSlug": "FaserF/cevlon",
                "version": "0.8.9-dev0",
                "packageId": "de.fabiseitz.launcher",
                "logo": {"source": "assets/logo.png", "backgroundColor": "#0B1220"},
            }
        ),
        encoding="utf-8",
    )
    ident = resolve_identity(tmp_path)
    assert ident["repoUrl"] == "https://github.com/FaserF/cevlon"
    assert ident["releasesUrl"] == "https://github.com/FaserF/cevlon/releases"
    assert ident["changelogUrl"] == "https://github.com/FaserF/cevlon/blob/main/CHANGELOG.md"
    assert ident["pagesUrl"] == "https://faserf.github.io/cevlon/"
    assert ident["pagesBasePath"] == "/cevlon"
    assert ident["pagesHost"] == "faserf.github.io/cevlon"
    assert ident["imageRepo"] == "ghcr.io/faserf/cevlon-hub"
    assert ident["imagePackageName"] == "cevlon-hub"
    assert ident["versionCode"] == 8009
    assert derive_version_code("1.2.3") == 102003

    # Manual pagesUrl override
    (tmp_path / "app-identity.json").write_text(
        json.dumps(
            {
                "displayName": "Cevlon",
                "repoSlug": "FaserF/cevlon",
                "pagesUrl": "https://docs.cevlon.example",
                "pagesBasePath": "/docs",
            }
        ),
        encoding="utf-8",
    )
    manual = resolve_identity(tmp_path)
    assert manual["pagesUrl"] == "https://docs.cevlon.example/"
    assert manual["pagesBasePath"] == "/docs"

    # Custom domain forces base path "/"
    (tmp_path / "app-identity.json").write_text(
        json.dumps(
            {
                "displayName": "Cevlon",
                "repoSlug": "FaserF/cevlon",
                "customDomain": "https://cevlon.example/",
            }
        ),
        encoding="utf-8",
    )
    custom = resolve_identity(tmp_path)
    assert custom["pagesUrl"] == "https://cevlon.example/"
    assert custom["pagesBasePath"] == "/"


def test_extract_transparent_master_preserves_interior_white(tmp_path: Path) -> None:
    src = tmp_path / "raw.png"
    dest = tmp_path / "assets" / "logo.png"
    _make_sample_logo_with_dark_core(src)

    metrics = extract_transparent_master(src, dest, size=512, margin_ratio=0.08)
    assert metrics["size"] == [512, 512]
    assert metrics["mode"] == "RGBA"
    assert metrics["corner_alphas"] == [0, 0, 0, 0]
    assert metrics["transparent_ratio"] > 0.15

    with Image.open(dest) as out:
        px = out.load()
        assert px is not None
        # Exterior corner transparent
        assert px[0, 0][3] == 0
        # Interior white square preserved opaque
        assert px[256, 256][3] == 255


def test_sync_project_identity_and_drift_check(tmp_path: Path) -> None:
    (tmp_path / "assets").mkdir()
    _make_sample_logo_with_dark_core(tmp_path / "raw.png")
    extract_transparent_master(tmp_path / "raw.png", tmp_path / "assets" / "logo.png", size=512)

    (tmp_path / "web" / "public").mkdir(parents=True)
    (tmp_path / "web" / "public" / "manifest.webmanifest").write_text(
        json.dumps(
            {
                "name": "Old Name",
                "short_name": "Old",
                "protocol_handlers": [{"protocol": "web+old", "url": "./#link=%s"}],
                "shortcuts": [{"name": "Home", "url": "./"}],
            }
        ),
        encoding="utf-8",
    )
    (tmp_path / "web" / "index.html").write_text("<html><head><title>Old</title></head></html>\n", encoding="utf-8")
    (tmp_path / "web" / "package.json").write_text(
        json.dumps({"name": "old-web", "version": "0.1.0"}) + "\n", encoding="utf-8"
    )
    (tmp_path / "server").mkdir()
    (tmp_path / "server" / "pyproject.toml").write_text(
        '[project]\nname = "old-server"\nversion = "0.1.0"\n', encoding="utf-8"
    )
    (tmp_path / "app" / "src" / "main" / "res" / "values").mkdir(parents=True)
    (tmp_path / "app" / "src" / "main" / "res" / "values" / "strings.xml").write_text(
        '<resources>\n    <string name="app_name" translatable="false">Old</string>\n</resources>\n',
        encoding="utf-8",
    )
    (tmp_path / ".website.yml").write_text(
        "site:\n  title: Old\n  url: https://example.com/\n  base_path: /old\n  repo_url: https://github.com/FaserF/old\nhero:\n  title: Keep\n",
        encoding="utf-8",
    )
    (tmp_path / ".github" / "workflows").mkdir(parents=True)
    (tmp_path / ".github" / "repo-config.yml").write_text(
        "readme:\n  owner: FaserF\n  repo_name: old\n", encoding="utf-8"
    )
    (tmp_path / ".github" / "workflows" / "pages.yml").write_text(
        'jobs:\n  w:\n    with:\n      live_url: "https://old.example/" # @identity:pagesUrl\n',
        encoding="utf-8",
    )
    (tmp_path / "app-identity.json").write_text(
        json.dumps(
            {
                "displayName": "Cevlon",
                "shortName": "Cevlon",
                "description": "Unified Hub",
                "slug": "cevlon",
                "exeName": "Cevlon",
                "repoSlug": "FaserF/cevlon",
                "packageId": "de.fabiseitz.launcher",
                "version": "0.8.9-dev0",
                "versionCode": 8009,
                "logo": {
                    "source": "assets/logo.png",
                    "backgroundColor": "#0B1220",
                    "themeColor": "#0EA5E9",
                    "targets": {
                        "web": "web/public",
                        "desktop": "desktop/app/icons",
                        "android": "app/src/main/res",
                        "docs": "docs/assets/logo.png",
                    },
                },
                "sync": {
                    "webManifest": "web/public/manifest.webmanifest",
                    "webIndexHtml": "web/index.html",
                    "webPackageJson": "web/package.json",
                    "serverPyproject": "server/pyproject.toml",
                    "androidStringsFile": "app/src/main/res/values/strings.xml",
                    "websiteConfig": ".website.yml",
                    "repoConfig": ".github/repo-config.yml",
                    "kotlinDefaultsFile": "core/ProjectIdentityDefaults.kt",
                    "workflowFiles": [".github/workflows/pages.yml"],
                },
            }
        ),
        encoding="utf-8",
    )

    assert sync_main(["--root", str(tmp_path)]) == 0
    assert sync_main(["--root", str(tmp_path), "--check"]) == 0

    assert (tmp_path / "desktop" / "app" / "icons" / "Cevlon.ico").is_file()
    assert (tmp_path / "app" / "src" / "main" / "res" / "drawable-xhdpi" / "tv_banner.png").is_file()
    assert (tmp_path / "docs" / "assets" / "logo.png").is_file()
    assert (tmp_path / "core" / "ProjectIdentityDefaults.kt").is_file()
    ws = (tmp_path / ".website.yml").read_text(encoding="utf-8")
    assert "title: Cevlon" in ws
    assert "url: https://faserf.github.io/cevlon/" in ws
    assert "logo: docs/assets/logo.png" in ws
    assert "hero:\n  title: Keep" in ws
    wf = (tmp_path / ".github" / "workflows" / "pages.yml").read_text(encoding="utf-8")
    assert 'live_url: "https://faserf.github.io/cevlon/" # @identity:pagesUrl' in wf
    wm = json.loads((tmp_path / "web" / "public" / "manifest.webmanifest").read_text(encoding="utf-8"))
    assert wm["name"] == "Cevlon"
    assert wm["protocol_handlers"][0]["protocol"] == "web+cevlon"
    assert wm["shortcuts"] == [{"name": "Home", "url": "./"}]

    # Mutating a generated file triggers drift detection.
    (tmp_path / "web" / "index.html").write_text("<html><head><title>Drift</title></head></html>\n", encoding="utf-8")
    assert sync_main(["--root", str(tmp_path), "--check"]) == 1

    # Website public icon helper removes generic ring placeholder SVG.
    pub = tmp_path / "astro-public"
    pub.mkdir()
    (pub / "favicon.svg").write_text(
        '<svg><circle cx="32" cy="32" r="18" stroke-width="6"/></svg>\n', encoding="utf-8"
    )
    changed_pub = sync_website_public_icons(tmp_path, resolve_identity(tmp_path), pub)
    assert any("favicon.ico" in p for p in changed_pub)
    assert not (pub / "favicon.svg").exists()


def test_version_bumpers_reads_and_writes_app_identity(tmp_path: Path) -> None:
    id_file = tmp_path / "app-identity.json"
    id_file.write_text(
        json.dumps({"displayName": "Cevlon", "version": "0.8.9-dev0", "versionCode": 8009}) + "\n",
        encoding="utf-8",
    )
    prev = Path.cwd()
    try:
        os.chdir(tmp_path)
        assert vb.get_file_version() == "0.8.9-dev0"
        vb.write_version_files("0.9.0", {})
    finally:
        os.chdir(prev)
    data = json.loads(id_file.read_text(encoding="utf-8"))
    assert data["version"] == "0.9.0"
    assert data["versionCode"] == 9000
