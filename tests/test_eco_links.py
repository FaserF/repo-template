"""Tests for FaserF HA ecosystem link centralization, README block & ECO001."""

from __future__ import annotations

import json
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
SCRIPTS_DIR = ROOT / "scripts"
PKG_SRC = ROOT / "packages" / "faserf-ha-templates" / "src"
for _p in (str(SCRIPTS_DIR), str(PKG_SRC)):
    if _p not in sys.path:
        sys.path.insert(0, _p)

from check_ecosystem_links import check_ecosystem_links  # noqa: E402
from faserf_ha_templates.config_flow_privacy import (  # noqa: E402
    build_ecosystem_companion_hint,
    build_sentinel_status_hint,
)
from faserf_ha_templates.ha_sentinel_discovery import (  # noqa: E402
    HA_STORE_URL,
    SENTINEL_DOCS_URL,
    SENTINEL_REPO_URL,
)
from readme_ecosystem import (  # noqa: E402
    HA_STORE_BASE_URL,
    build_ecosystem_section,
    load_ha_ecosystem_links,
)


def test_ecosystem_catalog_schema() -> None:
    catalog_path = ROOT / "shared" / "ecosystem" / "ha-ecosystem-links.json"
    data = json.loads(catalog_path.read_text(encoding="utf-8"))
    assert data["hub"]["store_url"] == "https://faserf.github.io/hassio-addons/store/"
    assert data["renamed"]["ha-tado_aa"] == "ha-tado-aa"
    assert data["renamed"]["hass-valetudo"] == "ha-valetudo"
    assert "ha-tado-aa" in data["integrations"]
    assert "ha-valetudo" in data["integrations"]
    assert "ha-mail-hub" in data["integrations"]
    assert "whatsapp" in data["addons"]
    assert data["addons"]["AegisBot"]["store_url"].endswith("/store/aegisbot/")
    assert data["addons"]["EntraMirror"]["store_url"].endswith("/store/entramirror/")
    loaded = load_ha_ecosystem_links(ROOT)
    assert loaded["version"] == 1


def test_build_ecosystem_section_paired_and_standalone() -> None:
    paired = build_ecosystem_section(
        "FaserF/ha-whatsapp", "ha-whatsapp", "ha-integration", repo_root=ROOT
    )
    assert "## 🌐 FaserF Ecosystem" in paired
    assert "https://faserf.github.io/hassio-addons/store/whatsapp/" in paired
    assert "605cee21_whatsapp" in paired
    assert "https://faserf.github.io/ha-sentinel/" in paired

    standalone = build_ecosystem_section(
        "FaserF/ha-chefkoch", "ha-chefkoch", "ha-integration", repo_root=ROOT
    )
    assert "## 🌐 FaserF Ecosystem" in standalone
    assert HA_STORE_BASE_URL in standalone

    assert (
        build_ecosystem_section(
            "FaserF/ha-wurstserver",
            "ha-wurstserver",
            "ha-integration",
            is_private=True,
            repo_root=ROOT,
        )
        == ""
    )


def test_config_flow_hints_use_docs_and_store_urls() -> None:
    assert SENTINEL_DOCS_URL == "https://faserf.github.io/ha-sentinel/"
    assert HA_STORE_URL == "https://faserf.github.io/hassio-addons/store/"
    assert SENTINEL_REPO_URL == "https://github.com/FaserF/ha-sentinel"
    assert "https://faserf.github.io/ha-sentinel/" in build_sentinel_status_hint(lang="en")
    assert "https://faserf.github.io/ha-sentinel/" in build_sentinel_status_hint(lang="de")
    hint = build_ecosystem_companion_hint(
        [("WhatsApp App", "https://faserf.github.io/hassio-addons/store/whatsapp/")],
        lang="en",
    )
    assert "https://faserf.github.io/hassio-addons/store/whatsapp/" in hint
    assert HA_STORE_URL in hint


def test_eco001_flags_and_exemptions(tmp_path: Path) -> None:
    doc = tmp_path / "README.md"
    doc.write_text(
        "\n".join(
            [
                "# Demo",
                "See [bad repo](https://github.com/FaserF/ha-whatsapp) for setup.",
                "See [bad addon](https://github.com/FaserF/hassio-addons/tree/master/whatsapp) for setup.",
                "See [old hub](https://fabiseitz.de/ha) for all apps.",
                "Issues: [bugs](https://github.com/FaserF/ha-whatsapp/issues)",
                "Releases: [dl](https://github.com/FaserF/ha-whatsapp/releases)",
                "Actions: [ci](https://github.com/FaserF/ha-whatsapp/actions)",
                "Keep: [src](https://github.com/FaserF/ha-whatsapp) <!-- eco:keep -->",
                "Add `https://github.com/FaserF/hassio-addons` under App Store → Repositories.",
                "git clone https://github.com/FaserF/ha-whatsapp.git",
            ]
        )
        + "\n",
        encoding="utf-8",
    )
    violations = check_ecosystem_links(tmp_path, files=["README.md"])
    assert len(violations) == 3
    msgs = "\n".join(v.message for v in violations)
    assert "https://faserf.github.io/ha-whatsapp/" in msgs
    assert "https://faserf.github.io/hassio-addons/store/whatsapp/" in msgs
    assert "https://faserf.github.io/hassio-addons/store/" in msgs


def test_eco001_scans_custom_component_flows(tmp_path: Path) -> None:
    comp = tmp_path / "custom_components" / "demo_hub"
    comp.mkdir(parents=True)
    flow = comp / "demo_flow.py"
    flow.write_text(
        "\n".join(
            [
                'DOCS = "https://github.com/FaserF/ha-finance-hub"',
                'GUIDE = "https://github.com/FaserF/hassio-addons/blob/master/traderepublic/DOCS.md"',
                'ADDON_URL = "https://my.home-assistant.io/redirect/supervisor_addon/?addon=605cee21_traderepublic&repository_url=https://github.com/FaserF/hassio-addons"',
                'ADDON_REPO_URL = "https://github.com/FaserF/hassio-addons/tree/master/traderepublic"',
                'ADDON_REPOSITORY = "https://github.com/FaserF/hassio-addons"',
                'HEADERS = {"User-Agent": "Demo/1.0 (+https://github.com/FaserF/ha-finance-hub)"}',
            ]
        )
        + "\n",
        encoding="utf-8",
    )
    violations = check_ecosystem_links(tmp_path)
    assert len(violations) == 2
    msgs = "\n".join(v.message for v in violations)
    assert "https://faserf.github.io/ha-finance-hub/" in msgs
    assert "https://faserf.github.io/hassio-addons/store/traderepublic/" in msgs
