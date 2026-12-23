"""Unit tests for templates/ha-integration/config_flow_* and ha_config_flow_sync.py."""

from __future__ import annotations

import asyncio
import importlib.util
import json
import sys
import tempfile
import types
import unittest
from pathlib import Path
from typing import Any

from scripts.ha_config_flow_sync import sync_ha_config_flow_base
from scripts.template_sync_lib import ChangeEntry, SyncChangeSet

REPO_ROOT = Path(__file__).resolve().parent.parent
TPL_DIR = REPO_ROOT / "templates" / "ha-integration"
PKG_DIR = REPO_ROOT / "packages" / "faserf-ha-templates" / "src" / "faserf_ha_templates"
CFG_BASE_PATH = TPL_DIR / "config_flow_base.py"


def _load_config_flow_base() -> types.ModuleType:
    """Load config_flow_base.py with lightweight HA stubs if HA is not installed."""
    if "homeassistant" not in sys.modules:
        ha_mod = types.ModuleType("homeassistant")
        ce_mod = types.ModuleType("homeassistant.config_entries")

        class _ConfigFlow:
            def __init_subclass__(cls, **kwargs: Any) -> None:
                pass

            def async_create_entry(self, **kwargs: Any) -> dict[str, Any]:
                return {"type": "create_entry", **kwargs}

            def async_show_form(self, **kwargs: Any) -> dict[str, Any]:
                return {"type": "form", **kwargs}

            def async_show_progress(self, **kwargs: Any) -> dict[str, Any]:
                return {"type": "progress", **kwargs}

            def async_show_progress_done(self, **kwargs: Any) -> dict[str, Any]:
                return {"type": "progress_done", **kwargs}

            def async_show_menu(self, **kwargs: Any) -> dict[str, Any]:
                return {"type": "menu", **kwargs}

            def async_abort(self, **kwargs: Any) -> dict[str, Any]:
                return {"type": "abort", **kwargs}

            def async_update_reload_and_abort(
                self, entry: Any, **kwargs: Any
            ) -> dict[str, Any]:
                return {"type": "abort", "reason": "reconfigure_successful", **kwargs}

        class _OptionsFlow:
            config_entry: Any = None

            def async_create_entry(self, **kwargs: Any) -> dict[str, Any]:
                return {"type": "create_entry", **kwargs}

            def async_show_menu(self, **kwargs: Any) -> dict[str, Any]:
                return {"type": "menu", **kwargs}

        ce_mod.ConfigFlow = _ConfigFlow  # type: ignore[attr-defined]
        ce_mod.OptionsFlow = _OptionsFlow  # type: ignore[attr-defined]
        ce_mod.OptionsFlowWithReload = _OptionsFlow  # type: ignore[attr-defined]
        ce_mod.ConfigFlowResult = dict  # type: ignore[attr-defined]
        ce_mod.SOURCE_IMPORT = "import"  # type: ignore[attr-defined]

        helpers_mod = types.ModuleType("homeassistant.helpers")
        sel_mod = types.ModuleType("homeassistant.helpers.selector")

        class _Selector:
            def __init__(self, config: Any = None) -> None:
                self.config = config

            def __call__(self, value: Any) -> Any:
                return value

        sel_mod.BooleanSelector = _Selector  # type: ignore[attr-defined]
        sel_mod.NumberSelector = _Selector  # type: ignore[attr-defined]
        sel_mod.NumberSelectorConfig = lambda **kw: kw  # type: ignore[attr-defined]
        sel_mod.NumberSelectorMode = types.SimpleNamespace(BOX="box")  # type: ignore[attr-defined]
        sel_mod.TextSelector = _Selector  # type: ignore[attr-defined]
        sel_mod.TextSelectorConfig = lambda **kw: kw  # type: ignore[attr-defined]
        sel_mod.TextSelectorType = types.SimpleNamespace(  # type: ignore[attr-defined]
            TEXT="text", PASSWORD="password", URL="url"
        )
        sel_mod.SelectSelector = _Selector  # type: ignore[attr-defined]
        sel_mod.SelectSelectorConfig = lambda **kw: kw  # type: ignore[attr-defined]
        sel_mod.SelectSelectorMode = types.SimpleNamespace(  # type: ignore[attr-defined]
            DROPDOWN="dropdown", LIST="list"
        )
        helpers_mod.selector = sel_mod  # type: ignore[attr-defined]

        sys.modules["homeassistant"] = ha_mod
        sys.modules["homeassistant.config_entries"] = ce_mod
        sys.modules["homeassistant.helpers"] = helpers_mod
        sys.modules["homeassistant.helpers.selector"] = sel_mod

    spec = importlib.util.spec_from_file_location("config_flow_base", CFG_BASE_PATH)
    assert spec is not None and spec.loader is not None
    mod = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(mod)
    return mod


class ConfigFlowBaseTests(unittest.TestCase):
    """Tests for BaseConfigFlow, BaseOptionsFlow, progress, and AST API introspection."""

    def setUp(self) -> None:
        self.mod = _load_config_flow_base()

    def test_template_and_package_byte_parity(self) -> None:
        for fname in (
            "config_flow_base.py",
            "config_flow_helpers.py",
            "config_flow_introspection.py",
            "config_flow_privacy.py",
            "config_flow_progress.py",
            "config_flow_selectors.py",
            "ha_sentinel_discovery.py",
        ):
            self.assertEqual(
                (TPL_DIR / fname).read_bytes(),
                (PKG_DIR / fname).read_bytes(),
                f"{fname} drifted between templates/ and packages/",
            )

    def test_build_privacy_summary_cloud_introspection(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            pkg = Path(tmp) / "custom_components" / "sample_cloud"
            pkg.mkdir(parents=True)
            # Parent repo test file must NEVER be scanned
            tests_dir = Path(tmp) / "tests"
            tests_dir.mkdir()
            (tests_dir / "test_leak.py").write_text(
                'LEAK = "https://should-never-appear.org/api"\n', encoding="utf-8"
            )
            (pkg / "manifest.json").write_text(
                json.dumps(
                    {
                        "domain": "sample_cloud",
                        "name": "Sample Cloud",
                        "iot_class": "cloud_polling",
                    }
                ),
                encoding="utf-8",
            )
            (pkg / "const.py").write_text(
                '"""Docs at https://docs-only.org/ignore."""\n'
                'BASE_URL = "https://api.example.org/v1"\n'
                'XML_NS = "http://sagemcom.com/gateway-data"\n'
                'IPV6_TPL = f"http://[{host}]:8080/status"\n'
                "DEFAULT_SCAN_INTERVAL = 600\n",
                encoding="utf-8",
            )
            (pkg / "providers").mkdir()
            (pkg / "providers" / "extra.py").write_text(
                'GH_API = "https://api.github.com/repos/foo/bar"\n'
                'GH_REPO = "https://github.com/FaserF/ha-demo"\n'
                'FSTR = f"https://prospekt.aldi-sued.de{path}"\n',
                encoding="utf-8",
            )
            (pkg / "diagnostics.py").write_text(
                'ISSUE_KEYS_TO_REDACT = {"api_key", "token"}\n',
                encoding="utf-8",
            )
            summary = self.mod.build_privacy_summary(pkg, {"api_key": "secret-123"})
            self.assertEqual(summary["integration_name"], "Sample Cloud")
            self.assertIn("api.example.org", summary["external_apis"])
            self.assertIn("api.github.com", summary["external_apis"])
            self.assertIn("prospekt.aldi-sued.de", summary["external_apis"])
            self.assertNotIn("should-never-appear.org", summary["external_apis"])
            self.assertNotIn("docs-only.org", summary["external_apis"])
            self.assertNotIn("sagemcom.com", summary["external_apis"])
            self.assertNotIn("secret-123", summary["destination"])
            self.assertEqual(summary["frequency"], "Every 10 min (polling)")
            self.assertIn("redacted in diagnostics", summary["storage"])

    def test_domain_table_and_sdk_and_grouping(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            pkg = Path(tmp)
            (pkg / "manifest.json").write_text(
                json.dumps(
                    {
                        "domain": "hub",
                        "name": "Hub",
                        "iot_class": "cloud_polling",
                        "requirements": ["oci>=2.100.0"],
                    }
                ),
                encoding="utf-8",
            )
            (pkg / "api.py").write_text(
                'PLATFORMS = {"de": "mydealz.de", "uk": "hotukdeals.com"}\n'
                'def url(d): return f"https://www.{d}/deals"\n',
                encoding="utf-8",
            )
            info = self.mod.introspect_integration_package(pkg)
            hosts = info["external_hosts"]
            self.assertIn("mydealz.de", hosts)
            self.assertIn("hotukdeals.com", hosts)
            self.assertIn("*.oraclecloud.com", hosts)

            many = [f"s{i}.gog.com" for i in range(6)] + [
                f"e{i}.epicgames.com" for i in range(6)
            ]
            grouped = self.mod.format_external_apis(many, max_items=5)
            self.assertIn("gog.com` (6)", grouped)
            self.assertIn("epicgames.com` (6)", grouped)

    def test_build_privacy_summary_local_strips_credentials(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            pkg = Path(tmp)
            (pkg / "manifest.json").write_text(
                json.dumps(
                    {
                        "domain": "local_box",
                        "name": "Local Box",
                        "iot_class": "local_polling",
                    }
                ),
                encoding="utf-8",
            )
            summary = self.mod.build_privacy_summary(
                pkg,
                {"url": "http://admin:pw@192.168.1.50:8080/api"},
            )
            self.assertIn("192.168.1.50", summary["destination"])
            self.assertNotIn("admin", summary["destination"])
            self.assertNotIn("pw", summary["destination"])
            self.assertIn("no external cloud", summary["destination"])

    def test_privacy_auto_mode_local_opt_in_and_cloud_ack(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            local_pkg = Path(tmp) / "local_int"
            local_pkg.mkdir()
            (local_pkg / "manifest.json").write_text(
                json.dumps({"domain": "local_int", "iot_class": "local_polling"}),
                encoding="utf-8",
            )

            class LocalFlow(self.mod.BaseConfigFlow):
                def _package_dir(self) -> Path:
                    return local_pkg

            lf = LocalFlow()
            res_local = asyncio.run(
                lf.async_finish_with_privacy("Local", {"host": "10.0.0.5"})
            )
            self.assertEqual(res_local["type"], "form")
            self.assertEqual(res_local["step_id"], "privacy")
            self.assertIn("sentinel_status_hint", res_local["description_placeholders"])
            res_local_ok = asyncio.run(
                lf.async_step_privacy(
                    {"sentinel_issues_opt_in": True, "sentinel_analytics_opt_in": False}
                )
            )
            self.assertEqual(res_local_ok["type"], "create_entry")
            self.assertEqual(res_local_ok["data"], {"host": "10.0.0.5"})
            self.assertEqual(
                res_local_ok["options"],
                {"sentinel_issues_opt_in": True, "sentinel_analytics_opt_in": False},
            )

            cloud_pkg = Path(tmp) / "cloud_int"
            cloud_pkg.mkdir()
            (cloud_pkg / "manifest.json").write_text(
                json.dumps({"domain": "cloud_int", "iot_class": "cloud_polling"}),
                encoding="utf-8",
            )

            class CloudFlow(self.mod.BaseConfigFlow):
                def _package_dir(self) -> Path:
                    return cloud_pkg

            cf = CloudFlow()
            res_cloud = asyncio.run(
                cf.async_finish_with_privacy("Cloud", {"host": "api.test.org"})
            )
            self.assertEqual(res_cloud["type"], "form")
            self.assertEqual(res_cloud["step_id"], "privacy")

            # Start screen auto-injects start_banner & external_apis
            start_res = cf.async_show_form(step_id="user")
            self.assertIn("start_banner", start_res["description_placeholders"])
            self.assertIn("external_apis", start_res["description_placeholders"])
            self.assertIn(
                "Zero telemetry", start_res["description_placeholders"]["start_banner"]
            )

    def test_privacy_step_flow_mandatory_and_opt_out(self) -> None:
        class SampleFlow(self.mod.BaseConfigFlow):
            pass

        flow = SampleFlow()
        res1 = asyncio.run(flow.async_finish_with_privacy("Demo", {"host": "10.0.0.1"}))
        self.assertEqual(res1["type"], "form")
        self.assertEqual(res1["step_id"], "privacy")

        res_bad = asyncio.run(flow.async_step_privacy({"privacy_accepted": False}))
        self.assertEqual(res_bad["type"], "form")
        self.assertEqual(res_bad["errors"]["base"], "privacy_required")

        res_ok = asyncio.run(flow.async_step_privacy({"privacy_accepted": True}))
        self.assertEqual(res_ok["type"], "create_entry")
        self.assertEqual(res_ok["title"], "Demo")
        self.assertEqual(res_ok["data"], {"host": "10.0.0.1"})

        class OptOutFlow(self.mod.BaseConfigFlow):
            PRIVACY_STEP_ENABLED = False

        res_skip = asyncio.run(
            OptOutFlow().async_finish_with_privacy("Local", {"host": "10.0.0.2"})
        )
        self.assertEqual(res_skip["type"], "create_entry")
        self.assertEqual(res_skip["data"], {"host": "10.0.0.2"})

    def test_options_flow_sections_and_error_mapping(self) -> None:
        entry = types.SimpleNamespace(
            data={"scan_interval": 120, "host": "a"},
            options={"scan_interval": 600, "existing": True},
        )
        opt = self.mod.BaseOptionsFlow(entry)
        self.assertEqual(opt.get_option("scan_interval", 300), 600)
        self.assertEqual(opt.get_option("host"), "a")
        self.assertEqual(opt.get_option("missing", 42), 42)

        saved = opt.async_save_options(
            {"general": {"scan_interval": 90}, "flag": False},
            section_keys={"general"},
        )
        self.assertEqual(saved["type"], "create_entry")
        self.assertEqual(
            saved["data"], {"scan_interval": 90, "existing": True, "flag": False}
        )

        self.assertEqual(
            self.mod.map_connection_error(TimeoutError("t")), "cannot_connect"
        )
        self.assertEqual(
            self.mod.map_connection_error(RuntimeError("HTTP 401 Unauthorized")),
            "invalid_auth",
        )
        self.assertEqual(self.mod.map_connection_error(ValueError("oops")), "unknown")

    def test_sync_ha_config_flow_base_and_opt_out(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            repo = Path(tmp)
            comp = repo / "custom_components" / "demo"
            (comp / "translations").mkdir(parents=True)
            (comp / "manifest.json").write_text('{"domain": "demo"}', encoding="utf-8")
            (comp / "strings.json").write_text(
                '{"config": {"step": {"user": {"title": "Setup"}}}}',
                encoding="utf-8",
            )
            (comp / "translations" / "de.json").write_text(
                '{"config": {"step": {"user": {"title": "Einrichtung"}}}}',
                encoding="utf-8",
            )

            changes = SyncChangeSet(
                repo_full_name="FaserF/demo", repo_type="ha-integration"
            )
            sync_ha_config_flow_base(
                repo, "ha-integration", {}, changes, ChangeEntry, REPO_ROOT
            )
            self.assertTrue((comp / "config_flow_base.py").is_file())
            self.assertTrue((comp / "config_flow_helpers.py").is_file())
            self.assertTrue((comp / "config_flow_introspection.py").is_file())
            self.assertTrue((comp / "config_flow_privacy.py").is_file())
            self.assertTrue((comp / "config_flow_progress.py").is_file())
            self.assertTrue((comp / "config_flow_selectors.py").is_file())
            self.assertTrue((comp / "ha_sentinel_discovery.py").is_file())
            strings = json.loads((comp / "strings.json").read_text(encoding="utf-8"))
            self.assertIn("privacy", strings["config"]["step"])
            self.assertIn(
                "{external_apis}", strings["config"]["step"]["privacy"]["description"]
            )
            self.assertIn(
                "{sentinel_status_hint}",
                strings["config"]["step"]["privacy"]["description"],
            )
            self.assertIn(
                "sentinel_issues_opt_in", strings["config"]["step"]["privacy"]["data"]
            )
            self.assertIn(
                "{start_banner}", strings["config"]["step"]["user"]["description"]
            )
            self.assertIn("privacy_required", strings["config"]["error"])

            repo2 = Path(tmp) / "optout"
            comp2 = repo2 / "custom_components" / "demo2"
            comp2.mkdir(parents=True)
            (comp2 / "manifest.json").write_text(
                '{"domain": "demo2"}', encoding="utf-8"
            )
            (comp2 / "strings.json").write_text('{"config": {}}', encoding="utf-8")
            changes2 = SyncChangeSet(
                repo_full_name="FaserF/demo2", repo_type="ha-integration"
            )
            sync_ha_config_flow_base(
                repo2,
                "ha-integration",
                {"config_flow": {"privacy_step": False}},
                changes2,
                ChangeEntry,
                REPO_ROOT,
            )
            strings2 = json.loads((comp2 / "strings.json").read_text(encoding="utf-8"))
            self.assertNotIn("privacy", strings2["config"].get("step", {}))

    def test_no_literal_optional_component_imports_for_hassfest(self) -> None:
        for fname in (
            "config_flow_base.py",
            "config_flow_helpers.py",
            "config_flow_introspection.py",
        ):
            src = (TPL_DIR / fname).read_text(encoding="utf-8")
            self.assertNotIn("from homeassistant.components.hassio", src)
            self.assertNotIn(
                "from homeassistant.components.application_credentials", src
            )
            self.assertNotIn("from homeassistant.components.network", src)

    def test_progress_mixin_fast_slow_error_and_retry_menu(self) -> None:
        class ProgressFlow(self.mod.BaseConfigFlow):
            handler = "demo"

        async def _run() -> None:
            flow = ProgressFlow()
            loop = asyncio.get_running_loop()

            class _FakeHass:
                def async_create_task(
                    self, coro: Any, name: str = ""
                ) -> asyncio.Task[Any]:
                    return loop.create_task(coro, name=name)

            flow.hass = _FakeHass()

            # 1. Fast-path (<0.4s) completes immediately with zero progress flicker
            async def _fast_work() -> Any:
                await asyncio.sleep(0)
                return lambda: flow.async_create_entry(title="Fast", data={"ok": True})

            r_fast = await flow.async_run_progress(
                "connecting", _fast_work, shield=True
            )
            self.assertEqual(r_fast["type"], "create_entry")
            self.assertEqual(r_fast["title"], "Fast")

            # 2. Slow-path (fast_timeout=0.0) transitions through SHOW_PROGRESS -> DONE
            gate = asyncio.Event()

            async def _slow_work() -> Any:
                await gate.wait()
                return lambda: flow.async_create_entry(title="Slow", data={"ok": True})

            r1 = await flow.async_run_progress(
                "connecting", _slow_work, shield=True, fast_timeout=0.0
            )
            self.assertEqual(r1["type"], "progress")
            gate.set()
            await asyncio.sleep(0.05)
            r2 = await flow.async_run_progress(
                "connecting", _slow_work, shield=True, fast_timeout=0.0
            )
            self.assertEqual(r2["type"], "progress_done")
            r3 = await flow.async_step_progress_done()
            self.assertEqual(r3["type"], "create_entry")
            self.assertEqual(r3["title"], "Slow")

            # 3. Error recovery via on_error callback
            async def _boom() -> Any:
                raise RuntimeError("boom")

            r_err = await flow.async_run_progress(
                "failing",
                _boom,
                on_error=lambda exc: flow.async_show_retry_menu(
                    "deploy_failed", "retry", "back"
                ),
            )
            self.assertEqual(r_err["type"], "menu")
            self.assertEqual(r_err["menu_options"], ["retry", "back"])

            # 4. Unhandled slow error aborts cleanly
            await flow.async_run_progress("failing2", _boom, fast_timeout=0.0)
            await asyncio.sleep(0.05)
            r_abort = await flow.async_step_progress_done()
            self.assertEqual(r_abort["type"], "abort")
            self.assertEqual(r_abort["reason"], "unknown")

        asyncio.run(_run())
