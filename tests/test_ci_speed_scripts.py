"""Unit tests for CI speed scripts (preflight_gate, batch_merge_and_release, rollout, retry)."""

from __future__ import annotations

import sys
import urllib.error
from pathlib import Path
from unittest.mock import patch

import pytest

SCRIPTS_DIR = Path(__file__).resolve().parent.parent / "scripts"
if str(SCRIPTS_DIR) not in sys.path:
    sys.path.insert(0, str(SCRIPTS_DIR))

import batch_merge_and_release as bmr  # noqa: E402
import ha_dev_live_verify as hdlv  # noqa: E402
import preflight_gate as pg  # noqa: E402
import rollout_preflight_config as rpc  # noqa: E402


def test_should_skip_ha_live_docs_only() -> None:
    assert pg.should_skip_ha_live(["README.md", "docs/guide.md", "tests/test_a.py"])
    assert (
        pg.should_skip_ha_live(["custom_components/foo/translations/de.json"]) is False
    )
    assert pg.should_skip_ha_live(
        ["translations/en.json", "strings.json", "CHANGELOG.md"]
    )
    assert pg.should_skip_ha_live(["custom_components/foo/__init__.py"]) is False
    assert pg.should_skip_ha_live([]) is False


def test_load_preflight_config(tmp_path: Path) -> None:
    gh = tmp_path / ".github"
    gh.mkdir()
    (gh / "repo-config.yml").write_text(
        "preflight:\n  enabled: true\n  profile: ha-integration\n",
        encoding="utf-8",
    )
    cfg = pg.load_preflight_config(tmp_path)
    assert cfg["enabled"] is True
    assert cfg["profile"] == "ha-integration"


def test_parse_semver_and_next_tag() -> None:
    assert bmr._parse_semver("v1.2.3") == (1, 2, 3)
    assert bmr._parse_semver("2.0.0-beta.1") == (2, 0, 0)
    assert bmr._parse_semver("invalid") is None
    with patch.object(bmr, "_gh", return_value=(0, '{"tagName": "v1.4.2"}', "")):
        assert bmr.next_tag("FaserF/example", "patch") == "v1.4.3"
        assert bmr.next_tag("FaserF/example", "minor") == "v1.5.0"


def test_build_preflight_block_detection(tmp_path: Path) -> None:
    (tmp_path / "custom_components" / "demo" / "translations").mkdir(parents=True)
    (tmp_path / "custom_components" / "demo" / "__init__.py").write_text(
        "", encoding="utf-8"
    )
    (tmp_path / "web").mkdir()
    (tmp_path / "web" / "package.json").write_text("{}", encoding="utf-8")
    block = rpc.build_preflight_block(tmp_path)
    assert block["profile"] == "ha-integration"
    assert block["checks"]["ruff"] is True
    assert block["checks"]["i18n"] is True
    assert block["checks"]["ux_compliance"] is True
    assert block["checks"]["line_limit"] is True


def test_http_json_retry_succeeds_after_transient_error() -> None:
    calls = {"n": 0}

    def fake_http(*_args, **_kwargs):
        calls["n"] += 1
        if calls["n"] == 1:
            raise urllib.error.URLError("transient timeout")
        return 200, {"ok": True}, {}

    with (
        patch.object(hdlv, "_http_json", side_effect=fake_http),
        patch.object(hdlv.time, "sleep"),
    ):
        status, body, _ = hdlv._http_json_retry(
            "https://example.invalid/api", backoff_s=0
        )
    assert status == 200
    assert body == {"ok": True}
    assert calls["n"] == 2


def test_http_json_retry_raises_after_max_attempts() -> None:
    with (
        patch.object(hdlv, "_http_json", side_effect=TimeoutError("boom")),
        patch.object(hdlv.time, "sleep"),
        pytest.raises(TimeoutError),
    ):
        hdlv._http_json_retry(
            "https://example.invalid/api", max_attempts=2, backoff_s=0
        )
