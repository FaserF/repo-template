"""Unit tests for the centralized faserf-ha-templates package."""

from __future__ import annotations

import configparser
import importlib
import sys
import tomllib
from pathlib import Path
from types import SimpleNamespace

REPO_ROOT = Path(__file__).resolve().parent.parent
PKG_SRC = REPO_ROOT / "packages" / "faserf-ha-templates" / "src"
if str(PKG_SRC) not in sys.path:
    sys.path.insert(0, str(PKG_SRC))


def test_all_modules_import_standalone() -> None:
    # Pre-existing coordinator_base/diagnostics_base require homeassistant at import time
    ha_required = {"coordinator_base", "diagnostics_base"}
    pkg = importlib.import_module("faserf_ha_templates")
    for mod_name in pkg.__all__:
        if mod_name in ha_required:
            continue
        mod = importlib.import_module(f"faserf_ha_templates.{mod_name}")
        assert mod is not None


def test_entity_base_device_info_docs_fallback() -> None:
    from faserf_ha_templates.entity_base import build_device_info

    info = build_device_info(
        domain="demo",
        identifier="123",
        name="Demo Device",
        docs_url="https://faserf.github.io/ha-demo/",
    )
    assert info["identifiers"] == {("demo", "123")}
    assert info["configuration_url"] == "https://faserf.github.io/ha-demo/"

    info_override = build_device_info(
        domain="demo",
        identifier="123",
        name="Demo Device",
        configuration_url="http://192.168.1.10",
        docs_url="https://faserf.github.io/ha-demo/",
    )
    assert info_override["configuration_url"] == "http://192.168.1.10"


def test_static_files_path_traversal_guard(tmp_path: Path) -> None:
    from faserf_ha_templates.static_files import (
        file_sha256_prefix,
        resolve_safe_static_file,
    )

    asset = tmp_path / "panel.js"
    asset.write_text("console.log('ok');", encoding="utf-8")

    assert resolve_safe_static_file(tmp_path, "panel.js") == asset.resolve()
    assert resolve_safe_static_file(tmp_path, "../secret.txt") is None
    digest = file_sha256_prefix(asset, length=12)
    assert digest is not None and len(digest) == 12


def test_dashboard_bundle_helpers(tmp_path: Path) -> None:
    from faserf_ha_templates.dashboard_bundle import (
        list_dashboard_js_assets,
        load_dashboard_bundle_manifest,
    )

    (tmp_path / "bundle.json").write_text('{"name": "demo"}', encoding="utf-8")
    (tmp_path / "a.js").write_text("", encoding="utf-8")
    (tmp_path / "b.txt").write_text("", encoding="utf-8")

    assert load_dashboard_bundle_manifest(tmp_path) == {"name": "demo"}
    assert [p.name for p in list_dashboard_js_assets(tmp_path)] == ["a.js"]


def test_ws_api_and_panel_config_helpers(tmp_path: Path) -> None:
    from faserf_ha_templates.panel_base import PanelConfig
    from faserf_ha_templates.ws_api_base import get_entry_coordinator, ws_error, ws_ok

    assert ws_ok({"x": 1}) == {"ok": True, "data": {"x": 1}}
    assert ws_error("bad", "oops") == {
        "ok": False,
        "error": {"code": "bad", "message": "oops"},
    }

    hass = SimpleNamespace(data={"demo": {"e1": {"coordinator": "coord1"}}})
    assert get_entry_coordinator(hass, "demo", "e1") == "coord1"
    assert get_entry_coordinator(hass, "missing") is None

    cfg = PanelConfig(
        domain="demo",
        url_path="demo",
        title="Demo",
        icon="mdi:puzzle",
        element="demo-panel",
        entry="demo-panel.js",
        static_path=tmp_path,
        docs_url="https://faserf.github.io/ha-demo/",
    )
    assert cfg.default_show_in_sidebar is False
    assert cfg.docs_url == "https://faserf.github.io/ha-demo/"


def test_repairs_base_thread_safe_dispatch() -> None:
    from faserf_ha_templates.repairs_base import _dispatch_on_loop

    calls: list[str] = []
    fake_loop = SimpleNamespace(
        _thread_id=-1,
        call_soon_threadsafe=lambda fn: calls.append("threadsafe") or fn(),
    )
    fake_hass = SimpleNamespace(loop=fake_loop)
    _dispatch_on_loop(fake_hass, lambda: calls.append("executed"))
    assert calls == ["threadsafe", "executed"]


def test_options_flow_runtime_tuning_schema() -> None:
    from faserf_ha_templates.config_flow_base import BaseOptionsFlow

    flow = BaseOptionsFlow()
    flow.config_entry = SimpleNamespace(data={}, options={"request_timeout": 22})
    schema = flow.build_runtime_tuning_schema(default_scan_interval=120)
    keys = {str(k) for k in schema}
    assert {
        "scan_interval",
        "request_timeout",
        "startup_timeout",
        "max_backoff",
    } <= keys


def test_clean_attributes_and_hygiene_schema() -> None:
    from faserf_ha_templates.config_flow_base import BaseOptionsFlow
    from faserf_ha_templates.entity_base import clean_attributes

    raw = {
        "ok": "value",
        "zero": 0,
        "flag": False,
        "empty": None,
        "unk": "unknown",
        "none_str": "None",
        "na": "N/A",
        "unavail": "unavailable",
    }
    assert clean_attributes(raw) == {"ok": "value", "zero": 0, "flag": False}
    assert clean_attributes(raw, keep_empty=True) == raw

    flow = BaseOptionsFlow()
    flow.config_entry = SimpleNamespace(data={}, options={})
    schema = flow.build_entity_hygiene_schema(include_pruning=True)
    keys = {str(k) for k in schema}
    assert {
        "keep_empty_attributes",
        "prune_stale_entities",
        "stale_entity_ttl_hours",
    } <= keys


def _dep_names(deps: list[str]) -> set[str]:
    names: set[str] = set()
    for dep in deps:
        for sep in ("==", ">=", "<=", "~=", "!=", ";", " "):
            dep = dep.split(sep, 1)[0]
        names.add(dep.strip().lower())
    return names


def test_ha_templates_pyproject_test_and_lint_extras() -> None:
    pyproject = REPO_ROOT / "packages" / "faserf-ha-templates" / "pyproject.toml"
    data = tomllib.loads(pyproject.read_text(encoding="utf-8"))
    project = data["project"]
    assert project["name"] == "faserf-ha-templates"
    expected_version = (REPO_ROOT / "VERSION").read_text(encoding="utf-8").strip()
    assert project["version"] == expected_version

    extras = project["optional-dependencies"]
    assert "test" in extras
    assert "lint" in extras

    test_names = _dep_names(extras["test"])
    assert {
        "bandit",
        "mypy",
        "pytest-homeassistant-custom-component",
        "pyyaml",
        "ruff",
        "types-pyyaml",
        "types-requests",
    } <= test_names

    lint_names = _dep_names(extras["lint"])
    assert {"bandit", "mypy", "ruff", "types-pyyaml", "types-requests"} <= lint_names
    assert "pytest-homeassistant-custom-component" not in lint_names


def test_addon_sdk_pyproject_test_extra() -> None:
    pyproject = REPO_ROOT / "packages" / "faserf-addon-sdk" / "pyproject.toml"
    data = tomllib.loads(pyproject.read_text(encoding="utf-8"))
    project = data["project"]
    assert project["name"] == "faserf-addon-sdk"
    expected_version = (REPO_ROOT / "VERSION").read_text(encoding="utf-8").strip()
    assert project["version"] == expected_version

    extras = project["optional-dependencies"]
    assert "test" in extras
    test_names = _dep_names(extras["test"])
    assert {
        "bandit",
        "mypy",
        "pytest",
        "pytest-asyncio",
        "pytest-cov",
        "pytest-timeout",
        "pyyaml",
        "ruff",
        "types-pyyaml",
        "types-requests",
    } <= test_names
    assert "pytest-homeassistant-custom-component" not in test_names


def test_python_config_templates_parse_and_merge(tmp_path: Path) -> None:
    cfg_dir = REPO_ROOT / "templates" / "python-config"

    ruff_data = tomllib.loads((cfg_dir / "ruff.toml").read_text(encoding="utf-8"))
    assert ruff_data["target-version"] in {"py313", "py314"}
    assert ruff_data["line-length"] == 88
    assert {"E", "F", "W", "I", "UP", "B", "C4"} <= set(ruff_data["lint"]["select"])
    assert ruff_data["format"]["quote-style"] == "double"

    pytest_data = tomllib.loads((cfg_dir / "pytest.toml").read_text(encoding="utf-8"))
    ini_opts = pytest_data["tool"]["pytest"]["ini_options"]
    assert ini_opts["testpaths"] == ["tests"]
    assert ini_opts["asyncio_mode"] == "auto"
    assert any(m.startswith("slow:") for m in ini_opts["markers"])

    mypy_path = cfg_dir / "mypy.ini"
    parser = configparser.ConfigParser(interpolation=None)
    parser.optionxform = str  # type: ignore[assignment]
    assert parser.read(mypy_path, encoding="utf-8") == [str(mypy_path)]
    assert parser.has_section("mypy")
    assert parser.getboolean("mypy", "ignore_missing_imports") is True
    assert parser.getboolean("mypy", "disallow_untyped_defs") is True
    assert parser.has_section("mypy-homeassistant.*")

    # Verify mypy.local.ini merge semantics used by reusable-ci.yml
    local_ini = tmp_path / "mypy.local.ini"
    local_ini.write_text(
        "[mypy]\npython_version = 3.13\n\n[mypy-custom_mod.*]\nignore_errors = True\n",
        encoding="utf-8",
    )
    merged = configparser.ConfigParser(interpolation=None)
    merged.optionxform = str  # type: ignore[assignment]
    merged.read([mypy_path, local_ini], encoding="utf-8")
    assert merged.get("mypy", "python_version") == "3.13"
    assert merged.getboolean("mypy", "strict_equality") is True
    assert merged.getboolean("mypy-custom_mod.*", "ignore_errors") is True
