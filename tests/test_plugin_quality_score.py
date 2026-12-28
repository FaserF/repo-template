# SPDX-License-Identifier: GPL-3.0-only
"""Tests for plugin_quality_score.py and validate_plugins.py v2.1 extensions."""

from __future__ import annotations

import json
import sys
from pathlib import Path

SCRIPTS_DIR = Path(__file__).resolve().parents[1] / "scripts"
if str(SCRIPTS_DIR) not in sys.path:
    sys.path.insert(0, str(SCRIPTS_DIR))

from plugin_quality_score import (  # noqa: E402
    compute_plugin_quality,
    detect_dependency_cycles,
    score_to_scale,
)
from validate_plugins import validate_plugins_dir  # noqa: E402


def _create_plugin_fixture(base: Path, slug: str, *, quality_scale: str = "platinum", extra_yaml: str = "") -> Path:
    pdir = base / slug
    (pdir / "translations").mkdir(parents=True)
    (pdir / "config.yaml").write_text(
        f"""slug: {slug}
name: Sample Plugin
version: "1.0.0"
schema_version: "2.1"
kind: interface
integration_type: service
iot_class: cloud_polling
quality_scale: {quality_scale}
builtin: true
default_enabled: false
core_protected: false
removable: true
availability: opt_in
preset_defaults:
  minimal_standalone: false
  default: false
  faserf_default: false
engine: "js:{slug}"
platforms:
  - web
facets:
  - connector_interface
permissions:
  - network
allowed_domains:
  - api.example.org
entities:
  - "sensor.sample_status: Sample status"
actions:
  sample.ping: Ping sample
events:
  - cevlon.sample_pinged
options:
  enabled: false
schema:
  enabled: bool
secrets: []
{extra_yaml}""",
        encoding="utf-8",
    )
    (pdir / "plugin.js").write_text("function onConnectorCards() { return []; }\n", encoding="utf-8")
    (pdir / "README.md").write_text("# Sample\n\nShort line.\nAnother line.\nFourth line.\n", encoding="utf-8")
    (pdir / "DOCS.md").write_text(
        "# Sample\n\n## Setup\n\nInstall it.\nStep two.\nStep three.\n\n## Configuration\n\nSet options.\nLine 8.\nLine 9.\nLine 10.\nLine 11.\n",
        encoding="utf-8",
    )
    (pdir / "icon.svg").write_text('<svg xmlns="http://www.w3.org/2000/svg"></svg>', encoding="utf-8")
    trans = "configuration:\n  enabled:\n    name: Enabled\n"
    (pdir / "translations" / "en.yaml").write_text(trans, encoding="utf-8")
    (pdir / "translations" / "de.yaml").write_text(trans, encoding="utf-8")
    return pdir


def _write_repo_json(plugins_dir: Path, slug: str, *, quality_scale: str = "platinum") -> Path:
    repo_file = plugins_dir / "repository.json"
    repo_file.write_text(
        json.dumps(
            {
                "name": "Test",
                "url": "https://example.org",
                "maintainer": "Test",
                "schema_version": "2.1",
                "channels": ["stable"],
                "plugins": [
                    {
                        "slug": slug,
                        "path": slug,
                        "kind": "interface",
                        "integration_type": "service",
                        "iot_class": "cloud_polling",
                        "quality_scale": quality_scale,
                        "platforms": ["web"],
                        "facets": ["connector_interface"],
                        "default_enabled": False,
                        "availability": "opt_in",
                        "preset_defaults": {
                            "minimal_standalone": False,
                            "default": False,
                            "faserf_default": False,
                        },
                    }
                ],
            }
        ),
        encoding="utf-8",
    )
    return repo_file


def test_score_to_scale_thresholds() -> None:
    assert score_to_scale(0) == "bronze"
    assert score_to_scale(39) == "bronze"
    assert score_to_scale(40) == "silver"
    assert score_to_scale(69) == "silver"
    assert score_to_scale(70) == "gold"
    assert score_to_scale(89) == "gold"
    assert score_to_scale(90) == "platinum"
    assert score_to_scale(100) == "platinum"


def test_internal_plugin_exempt(tmp_path: Path) -> None:
    pdir = _create_plugin_fixture(tmp_path, "core-one", quality_scale="internal")
    res = compute_plugin_quality(pdir, {"quality_scale": "internal", "integration_type": "core_system"})
    assert res["scale"] == "internal"
    assert res["score"] == 100
    assert res["warnings"] == []


def test_enforce_quality_scale_and_write_scores(tmp_path: Path) -> None:
    _create_plugin_fixture(tmp_path, "sample-plugin", quality_scale="platinum")
    repo_file = _write_repo_json(tmp_path, "sample-plugin", quality_scale="platinum")

    # Warn-only mode succeeds
    assert validate_plugins_dir(tmp_path, validate_examples=False, enforce_quality_scale=False, write_scores=True) == []
    saved = json.loads(repo_file.read_text(encoding="utf-8"))
    assert "quality_score" in saved["plugins"][0]
    assert "computed_quality_scale" in saved["plugins"][0]

    # Enforced mode fails because minimal fixture docs/i18n don't hit platinum (90+)
    errs = validate_plugins_dir(tmp_path, validate_examples=False, enforce_quality_scale=True)
    assert any("quality_scale 'platinum' exceeds computed" in e for e in errs)


def test_system_component_cycle_detection() -> None:
    errors: list[str] = []
    detect_dependency_cycles({"alpha": ["beta"], "beta": ["alpha"]}, errors)
    assert any("cycle" in e for e in errors)

    ok_errors: list[str] = []
    detect_dependency_cycles({"alpha": ["beta"], "beta": []}, ok_errors)
    assert ok_errors == []
