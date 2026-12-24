"""Tests for scaffold_lib, GitHub Pages generator inclusion, and scaffold workflow guards."""

from __future__ import annotations

import json
import tempfile
import unittest
from pathlib import Path

import yaml

from scripts.scaffold_lib import scaffold_hassio_addon, scaffold_repository

REPO_ROOT = Path(__file__).resolve().parent.parent


class ScaffoldTests(unittest.TestCase):
    """Verify Docker, HA Integration, and hassio-addons scaffolding plus workflow guards."""

    def test_scaffold_docker_repository(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            written = scaffold_repository(
                root,
                {
                    "owner": "FaserF",
                    "repo": "demo-docker",
                    "type": "docker",
                    "title": "Demo Docker",
                    "tagline": "Demo container app",
                    "port": 9000,
                },
            )
            self.assertIn("Dockerfile", written)
            self.assertIn("compose.yaml", written)
            self.assertIn(".github/repo-config.yml", written)
            self.assertIn(
                "HEALTHCHECK", (root / "Dockerfile").read_text(encoding="utf-8")
            )
            ci_yml = (root / ".github" / "workflows" / "ci.yml").read_text(
                encoding="utf-8"
            )
            from scripts.fleet_sync import TEMPLATE_VERSION

            self.assertIn(f"@{TEMPLATE_VERSION}", ci_yml)

    def test_scaffold_ha_integration_repository(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            written = scaffold_repository(
                root,
                {
                    "owner": "Eidolf",
                    "repo": "ha-sensor-hub",
                    "type": "ha-integration",
                    "domain": "sensor_hub",
                    "frontend_enabled": True,
                },
            )
            self.assertIn("custom_components/sensor_hub/manifest.json", written)
            self.assertIn("frontend/panel/src/views/custom-view.ts", written)
            self.assertIn("custom_components/sensor_hub/frontend/panel.py", written)
            manifest = json.loads(
                (root / "custom_components" / "sensor_hub" / "manifest.json").read_text(
                    encoding="utf-8"
                )
            )
            self.assertEqual(manifest["dependencies"], ["http", "panel_custom"])

    def test_scaffold_hassio_addon(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            written = scaffold_hassio_addon(
                root,
                {
                    "slug": "my-app",
                    "name": "My App",
                    "description": "Test app",
                    "runtime": "node",
                    "port": 8099,
                },
            )
            self.assertIn("my-app/config.yaml", written)
            self.assertIn("my-app/Dockerfile", written)
            cfg = yaml.safe_load(
                (root / "my-app" / "config.yaml").read_text(encoding="utf-8")
            )
            self.assertEqual(cfg["slug"], "my-app")
            self.assertEqual(cfg["ingress_port"], 8099)

    def test_workflow_actor_restrictions(self) -> None:
        repo_wf = (REPO_ROOT / ".github" / "workflows" / "scaffold-repo.yml").read_text(
            encoding="utf-8"
        )
        addon_wf = (
            REPO_ROOT / ".github" / "workflows" / "scaffold-addon.yml"
        ).read_text(encoding="utf-8")
        self.assertIn("github.actor == 'FaserF' || github.actor == 'Eidolf'", repo_wf)
        self.assertIn("github.actor == 'FaserF'", addon_wf)

    def test_pages_caller_workflow_uses_reusable_pages(self) -> None:
        from scripts.template_sync_lib import get_caller_workflow_deploy_docs

        wf = get_caller_workflow_deploy_docs()
        self.assertIn("reusable-pages.yml", wf)
        self.assertIn(".pages.yml", wf)


if __name__ == "__main__":
    unittest.main()
