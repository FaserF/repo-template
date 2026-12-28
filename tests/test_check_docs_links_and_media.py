"""Unit tests for scripts/check_docs_links_and_media.py."""

from __future__ import annotations

import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
SCRIPTS = ROOT / "scripts"
if str(SCRIPTS) not in sys.path:
    sys.path.insert(0, str(SCRIPTS))

from check_docs_links_and_media import check_links_and_media  # noqa: E402

_VALID_PNG = b"\x89PNG\r\n\x1a\n" + b"\x00" * 32


def _ids(violations) -> set[str]:
    return {v.rule_id for v in violations}


def _seed_base(tmp_path: Path) -> None:
    (tmp_path / "docs").mkdir(exist_ok=True)
    (tmp_path / "README.md").write_text(
        "# Demo\n\nThis repository provides a working example project.\n\nSee [Guide](docs/guide.md#usage).\n",
        encoding="utf-8",
    )
    (tmp_path / "docs" / "guide.md").write_text(
        "# Guide\n\nDetailed documentation content goes right here for readers.\n\n## Usage\n\nRun the demo script from the repo root.\n",
        encoding="utf-8",
    )


def test_clean_repo_passes(tmp_path: Path) -> None:
    _seed_base(tmp_path)
    (tmp_path / "docs" / "diagram.png").write_bytes(_VALID_PNG)
    (tmp_path / "docs" / "guide.md").write_text(
        "# Guide\n\nDetailed documentation content goes right here.\n\n"
        "## Usage\n\n![Architecture diagram](diagram.png)\n\n"
        "```mermaid\nflowchart LR\n  A --> B\n```\n",
        encoding="utf-8",
    )
    assert check_links_and_media(tmp_path, canonical_slug="FaserF/demo") == []


def test_broken_link_case_and_cross_anchor(tmp_path: Path) -> None:
    _seed_base(tmp_path)
    (tmp_path / "README.md").write_text(
        "# Demo\n\nLinks for testing: [missing](docs/nope) and [wrongcase](docs/Guide.md) "
        "and [badanchor](docs/guide.md#does-not-exist) and [space](docs/my doc.md).\n",
        encoding="utf-8",
    )
    vs = check_links_and_media(tmp_path, canonical_slug="FaserF/demo")
    assert {"LINK001", "LINK002"} <= _ids(vs)
    msgs = "\n".join(v.message for v in vs)
    assert "case mismatch" in msgs
    assert "Unescaped space" in msgs
    assert "Cross-file" in msgs or "cross-file" in msgs


def test_self_github_and_pages_urls(tmp_path: Path) -> None:
    _seed_base(tmp_path)
    (tmp_path / "README.md").write_text(
        "# Demo\n\nCheck [gh](https://github.com/FaserF/demo/blob/main/docs/missing.md) "
        "and [pg](https://faserf.github.io/demo/missing-route/) "
        "and [ok](https://faserf.github.io/demo/guide/).\n",
        encoding="utf-8",
    )
    vs = check_links_and_media(tmp_path, canonical_slug="FaserF/demo")
    assert "LINK003" in _ids(vs)
    assert "LINK004" in _ids(vs)
    assert not any("guide/" in v.message for v in vs)


def test_media_magic_unsupported_alt_and_html_embeds(tmp_path: Path) -> None:
    _seed_base(tmp_path)
    (tmp_path / "docs" / "fake.png").write_bytes(b"<!DOCTYPE html><html>404</html>")
    (tmp_path / "docs" / "zero.jpg").write_bytes(b"")
    (tmp_path / "docs" / "old.bmp").write_bytes(b"BM\x00\x00")
    (tmp_path / "docs" / "guide.md").write_text(
        "# Guide\n\nDetailed documentation content with media checks.\n\n"
        "![](fake.png)\n"
        "![zero](zero.jpg)\n"
        "![bitmap](old.bmp)\n"
        '<img src="missing.png">\n'
        '<video src="missing.mp4"></video>\n',
        encoding="utf-8",
    )
    ids = _ids(check_links_and_media(tmp_path, canonical_slug="FaserF/demo"))
    assert {"MEDIA001", "MEDIA002", "MEDIA003", "MEDIA004"} <= ids


def test_mermaid_and_unclosed_fence(tmp_path: Path) -> None:
    _seed_base(tmp_path)
    (tmp_path / "docs" / "guide.md").write_text(
        "# Guide\n\nDetailed documentation content with broken diagrams.\n\n"
        "```mermaid\nnot_a_diagram foo\n```\n\n"
        "```bash\necho unclosed\n",
        encoding="utf-8",
    )
    vs = check_links_and_media(tmp_path, canonical_slug="FaserF/demo")
    assert "MEDIA005" in _ids(vs)
    assert len([v for v in vs if v.rule_id == "MEDIA005"]) >= 2


def test_content_empty_placeholder_frontmatter_and_orphan(tmp_path: Path) -> None:
    _seed_base(tmp_path)
    (tmp_path / "docs" / "stub.md").write_text("# Stub\n", encoding="utf-8")
    (tmp_path / "docs" / "badfm.md").write_text(
        "---\ntitle: [unclosed\n---\n\nEnough body content to pass empty check easily.\n",
        encoding="utf-8",
    )
    (tmp_path / "docs" / "draft.md").write_text(
        "# Draft\n\nLorem ipsum dolor sit amet {{REPO_NAME}} TBD Coming soon.\n",
        encoding="utf-8",
    )
    ids = _ids(check_links_and_media(tmp_path, canonical_slug="FaserF/demo"))
    assert {"CONTENT001", "CONTENT002", "CONTENT003", "CONTENT004"} <= ids


def test_pages_yml_targets_and_badge_links(tmp_path: Path) -> None:
    _seed_base(tmp_path)
    (tmp_path / "README.md").write_text(
        "# Demo\n\n[![ok](https://img.shields.io/badge/ci-ok-green?style=flat-square)](docs/guide.md)\n"
        "[![bad](https://img.shields.io/badge/docs-broken-red?style=flat-square)](docs/missing.md)\n",
        encoding="utf-8",
    )
    (tmp_path / ".pages.yml").write_text(
        "hero:\n"
        "  image: docs/missing-logo.png\n"
        "  actions:\n"
        "    - text: Broken\n"
        "      link: /nope/\n",
        encoding="utf-8",
    )
    vs = check_links_and_media(tmp_path, canonical_slug="FaserF/demo")
    assert "LINK001" in _ids(vs)
    assert "LINK005" in _ids(vs)


def test_security_special_relative_link_allowed(tmp_path: Path) -> None:
    _seed_base(tmp_path)
    (tmp_path / "SECURITY.md").write_text(
        "# Security Policy\n\nReport vulnerabilities via [private advisory](../../security/advisories/new).\n",
        encoding="utf-8",
    )
    assert check_links_and_media(tmp_path, canonical_slug="FaserF/demo") == []


def test_website_yml_my_route_allowed(tmp_path: Path) -> None:
    _seed_base(tmp_path)
    (tmp_path / ".website.yml").write_text("site:\n  title: Demo\n", encoding="utf-8")
    (tmp_path / "README.md").write_text(
        "# Demo\n\nInstall via [My Link](https://faserf.github.io/demo/my/?redirect=store) and [Guide](docs/guide.md).\n",
        encoding="utf-8",
    )
    assert check_links_and_media(tmp_path, canonical_slug="FaserF/demo") == []


def test_website_yml_store_slug_route_allowed(tmp_path: Path) -> None:
    _seed_base(tmp_path)
    (tmp_path / ".website.yml").write_text("store:\n  enabled: true\n", encoding="utf-8")
    addon_dir = tmp_path / "my-addon-dir"
    addon_dir.mkdir()
    (addon_dir / "config.yaml").write_text("name: My Addon\nslug: my_addon\n", encoding="utf-8")
    (tmp_path / "README.md").write_text(
        "# Demo\n\nSee [Store](https://faserf.github.io/demo/store/my_addon/) and [Guide](docs/guide.md).\n",
        encoding="utf-8",
    )
    assert check_links_and_media(tmp_path, canonical_slug="FaserF/demo") == []


def test_docs_index_starlight_security_route_allowed(tmp_path: Path) -> None:
    _seed_base(tmp_path)
    (tmp_path / "SECURITY.md").write_text("# Security\n\nSecurity policy details for this project.\n", encoding="utf-8")
    (tmp_path / "docs" / "index.md").write_text(
        "# Docs\n\nRead our [Security Policy](security/) and [Guide](guide.md).\n",
        encoding="utf-8",
    )
    assert check_links_and_media(tmp_path, canonical_slug="FaserF/demo") == []
