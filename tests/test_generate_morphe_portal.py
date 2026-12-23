"""Unit tests for scripts/generate_morphe_portal.py."""

from __future__ import annotations

import json
import tempfile
import unittest
from pathlib import Path

from scripts.generate_morphe_portal import generate_portal_data


class GenerateMorphePortalTests(unittest.TestCase):
    def test_generates_static_portal_artifacts(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            src = Path(tmp) / "src"
            out = Path(tmp) / "out"
            src.mkdir()

            (src / "patch-config.json").write_text(
                json.dumps(
                    {
                        "patch_list": [
                            {"app_name": "youtube", "source": "morphe"},
                            {"app_name": "reddit", "source": "morphe"},
                        ]
                    }
                ),
                encoding="utf-8",
            )
            (src / "arch-config.json").write_text(
                json.dumps(
                    [
                        {
                            "app_name": "youtube",
                            "source": "morphe",
                            "arches": ["arm64-v8a"],
                        },
                    ]
                ),
                encoding="utf-8",
            )
            (src / "manifest.json").write_text(
                json.dumps(
                    {
                        "entries": {
                            "youtube|morphe|arm64-v8a": {
                                "app_name": "youtube",
                                "source": "morphe",
                                "arch": "arm64-v8a",
                                "built_version": "20.14.43",
                                "apk": "youtube-arm64-v8a-morphe-v20.14.43.apk",
                            },
                            "bad|morphe|arm64-v8a": {
                                "app_name": "bad",
                                "source": "morphe",
                                "arch": "arm64-v8a",
                                "built_version": "1.0.0",
                                "apk": "../evil.apk",
                            },
                        }
                    }
                ),
                encoding="utf-8",
            )

            status = generate_portal_data(
                src, out, repo_slug="owner/demo", live_url="https://example.org"
            )
            self.assertEqual(status["apps"], 2)
            self.assertEqual(status["apks"], 1)
            self.assertEqual(status["sources"], 1)

            files_json = json.loads(
                (out / "data" / "files.json").read_text(encoding="utf-8")
            )
            self.assertEqual(len(files_json["files"]), 1)
            self.assertEqual(
                files_json["files"][0]["download_url"],
                "/api/download/youtube-arm64-v8a-morphe-v20.14.43.apk",
            )

            fdroid = json.loads(
                (out / "repo" / "index-v2.json").read_text(encoding="utf-8")
            )
            self.assertIn("app.morphe.android.youtube", fdroid["packages"])
            self.assertEqual(
                fdroid["packages"]["app.morphe.android.youtube"]["versions"][
                    "20.14.43"
                ]["file"]["name"],
                "https://example.org/api/download/youtube-arm64-v8a-morphe-v20.14.43.apk",
            )

            catalog = json.loads(
                (out / "data" / "catalog.json").read_text(encoding="utf-8")
            )
            self.assertEqual(catalog["schema_version"], 1)
            self.assertEqual(len(catalog["apps"]), 1)
            self.assertEqual(
                catalog["apps"][0]["package_name"], "app.morphe.android.youtube"
            )

            obtainium = json.loads((out / "obtainium.json").read_text(encoding="utf-8"))
            self.assertEqual(len(obtainium["apps"]), 1)

            report = (out / "reports" / "latest.html").read_text(encoding="utf-8")
            self.assertIn("youtube", report)
            self.assertIn("20.14.43", report)

    def test_handles_empty_source_dir(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            src = Path(tmp) / "empty"
            out = Path(tmp) / "out"
            src.mkdir()
            status = generate_portal_data(src, out)
            self.assertEqual(status["apps"], 0)
            self.assertEqual(status["apks"], 0)
            self.assertTrue((out / "data" / "status.json").is_file())
            self.assertTrue((out / "data" / "catalog.json").is_file())
            self.assertTrue((out / "repo" / "index-v2.json").is_file())

    def test_reconciles_release_assets_missing_from_manifest(self) -> None:
        from unittest.mock import patch

        with tempfile.TemporaryDirectory() as tmp:
            src = Path(tmp) / "src"
            out = Path(tmp) / "out"
            src.mkdir()
            (src / "patch-config.json").write_text(
                json.dumps(
                    {
                        "patch_list": [
                            {"app_name": "youtube", "source": "morphe"},
                            {"app_name": "youtube-music", "source": "morphe"},
                            {"app_name": "reddit", "source": "morphe"},
                        ]
                    }
                ),
                encoding="utf-8",
            )
            fake_manifest = {
                "entries": {
                    "youtube-music|morphe|arm64-v8a": {
                        "app_name": "youtube-music",
                        "source": "morphe",
                        "arch": "arm64-v8a",
                        "built_version": "9.35.54",
                        "apk": "youtube-music-arm64-v8a-morphe-v9.35.54.apk",
                        "version_code": 93554240,
                    }
                }
            }
            fake_assets = {
                "youtube-music-arm64-v8a-morphe-v9.35.54.apk": {
                    "size": 100,
                    "updated_at": "2026-12-20T00:00:00Z",
                    "digest": "sha256:abc",
                },
                "youtube-arm64-v8a-morphe-v21.35.448.apk": {
                    "size": 200,
                    "updated_at": "2026-12-21T00:00:00Z",
                    "digest": "sha256:def",
                },
                "reddit-arm64-v8a-morphe-v2026.40.0.apk": {
                    "size": 300,
                    "updated_at": "2026-12-22T00:00:00Z",
                    "digest": "sha256:ghi",
                },
            }
            with patch(
                "scripts.generate_morphe_portal._fetch_release_manifest",
                return_value=(fake_manifest, fake_assets),
            ):
                status = generate_portal_data(
                    src,
                    out,
                    repo_slug="owner/demo",
                    live_url="https://example.org",
                    github_token="tok",
                )
            self.assertEqual(status["apks"], 3)
            catalog = json.loads(
                (out / "data" / "catalog.json").read_text(encoding="utf-8")
            )
            by_app = {a["app_name"]: a for a in catalog["apps"]}
            self.assertEqual(
                by_app["youtube"]["package_name"], "app.morphe.android.youtube"
            )
            self.assertEqual(by_app["youtube"]["version_name"], "21.35.448")
            self.assertEqual(by_app["reddit"]["package_name"], "com.reddit.frontpage")
            self.assertEqual(by_app["reddit"]["sha256"], "ghi")
            self.assertEqual(by_app["youtube-music"]["version_code"], 93554240)
            fdroid = json.loads(
                (out / "repo" / "index-v2.json").read_text(encoding="utf-8")
            )
            self.assertIn("app.morphe.android.youtube", fdroid["packages"])
            self.assertIn("com.reddit.frontpage", fdroid["packages"])
            self.assertEqual(
                fdroid["packages"]["app.morphe.android.apps.youtube.music"]["versions"][
                    "9.35.54"
                ]["manifest"]["versionCode"],
                93554240,
            )


if __name__ == "__main__":
    unittest.main()
