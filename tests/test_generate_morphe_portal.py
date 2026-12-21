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
            self.assertIn("automorph.youtube", fdroid["packages"])
            self.assertEqual(
                fdroid["packages"]["automorph.youtube"]["versions"]["20.14.43"]["file"][
                    "name"
                ],
                "https://example.org/api/download/youtube-arm64-v8a-morphe-v20.14.43.apk",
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
            self.assertTrue((out / "repo" / "index-v2.json").is_file())


if __name__ == "__main__":
    unittest.main()
