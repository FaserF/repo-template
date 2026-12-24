"""Unit tests for scripts/mcphub_plugins.py."""

from __future__ import annotations

import json
import tarfile
from pathlib import Path

from scripts import mcphub_plugins as mp


def _make_plugin(
    root: Path,
    name: str = "demo-mcp",
    version: str = "1.0.0",
    body: str = "console.log('ok');\n",
) -> Path:
    pdir = root / name
    pdir.mkdir(parents=True, exist_ok=True)
    manifest = {
        "name": name,
        "version": version,
        "description": "Demo MCPHub plugin",
        "transport": "stdio",
        "runtime": "node",
        "entry": "index.js",
        "tags": ["demo", "mcp"],
        "env": {"required": [], "optional": ["DEMO_API_KEY"]},
        "infisical_keys": ["DEMO_API_KEY"],
    }
    (pdir / "mcphub-plugin.json").write_text(
        json.dumps(manifest, indent=2), encoding="utf-8"
    )
    (pdir / "index.js").write_text(body, encoding="utf-8")
    return pdir


def test_validate_and_reject_secret_or_private_domain(tmp_path: Path) -> None:
    _make_plugin(tmp_path, "clean-mcp")
    count, errors = mp.validate_all(tmp_path)
    assert count == 1
    assert errors == []

    _make_plugin(
        tmp_path, "leaky-mcp", body="const u = 'https://secret.fabiseitz.de';\n"
    )
    _count, errors = mp.validate_all(tmp_path)
    assert any("private-domain" in e for e in errors)


def test_align_versions_and_build_catalog(tmp_path: Path) -> None:
    _make_plugin(tmp_path, "alpha", "0.1.0")
    (tmp_path / "store-connectors.json").write_text(
        json.dumps(
            [{"name": "github", "package": "@modelcontextprotocol/server-github"}]
        ),
        encoding="utf-8",
    )
    updated = mp.align_versions(tmp_path, "v2.3.4")
    assert updated == 1
    assert mp.load_manifest(tmp_path / "alpha")["version"] == "2.3.4"

    cat = mp.build_catalog(tmp_path, out_path=tmp_path / "catalog.json")
    assert cat["custom_count"] == 1
    assert cat["store_count"] == 1
    assert cat["plugins"][0]["version"] == "2.3.4"


def test_pack_plugins_creates_tarballs_bundle_and_checksums(tmp_path: Path) -> None:
    src = tmp_path / "src"
    out = tmp_path / "dist"
    _make_plugin(src, "alpha", "1.2.0")
    _make_plugin(src, "beta", "1.2.0")

    summary = mp.pack_plugins(src, out, version="1.2.0")
    assert summary["plugin_count"] == 2
    assert (out / "alpha-1.2.0.tar.gz").is_file()
    assert (out / "beta-1.2.0.tar.gz").is_file()
    assert (out / "catalog.json").is_file()
    assert (out / "SHA256SUMS").is_file()
    bundle = Path(summary["bundle"])
    assert bundle.is_file()
    with tarfile.open(bundle, "r:gz") as tf:
        names = set(tf.getnames())
    assert "alpha/mcphub-plugin.json" in names
    assert "beta/index.js" in names
    assert "catalog.json" in names
