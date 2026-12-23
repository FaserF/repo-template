"""Data-driven conformance tests for faserf_update_core against shared JSON fixtures."""

from __future__ import annotations

import json
import sys
import zipfile
from pathlib import Path

import pytest

PKG_SRC = Path(__file__).resolve().parents[1] / "src"
if str(PKG_SRC) not in sys.path:
    sys.path.insert(0, str(PKG_SRC))

from faserf_update_core import (  # noqa: E402
    HttpResponse,
    ReleaseInfo,
    RepoCacheEntry,
    UpdateCacheStore,
    UpdateChecker,
    atomic_swap_dir,
    compare_versions,
    extract_zip_safe,
    is_mutable_tag,
    normalize_version,
    parse_releases_atom,
    releases_from_changelog,
    rollback_dir_swap,
    select_asset,
    select_candidate,
)

CONF_DIR = (
    Path(__file__).resolve().parents[3] / "shared" / "ecosystem" / "update-conformance"
)


def _load_json(name: str) -> dict:
    return json.loads((CONF_DIR / name).read_text(encoding="utf-8-sig"))


def test_version_conformance() -> None:
    data = _load_json("version_compare.json")
    for tag in data["mutable_tags"]:
        assert is_mutable_tag(tag) is True, f"Expected mutable tag: {tag}"
    for case in data["normalize_cases"]:
        assert normalize_version(case["input"]) == case["expected"], case
    for case in data["compare_cases"]:
        got = compare_versions(
            case["a"],
            case["b"],
            a_published=case.get("a_published"),
            b_published=case.get("b_published"),
        )
        assert got == case["expected"], (
            f"Case {case}: expected {case['expected']}, got {got}"
        )


def test_channel_conformance() -> None:
    data = _load_json("channel_select.json")
    releases = [ReleaseInfo.from_dict(r) for r in data["releases"]]
    for case in data["cases"]:
        target, _between, skipped = select_candidate(
            releases,
            channel=case["channel"],
            installed_version=case["installed"],
            require_asset=case["require_asset"],
            skip_version=case["skip_version"],
        )
        got_tag = target.tag_name if target else None
        assert got_tag == case["expected_tag"], f"{case['name']}: got {got_tag}"
        if "expected_skipped" in case:
            assert skipped == case["expected_skipped"], case["name"]


def test_asset_conformance() -> None:
    data = _load_json("asset_select.json")
    rel = ReleaseInfo.from_dict({"tag_name": "v1.2.0", "assets": data["assets"]})
    sums = data["sha256sums_sample"]
    for case in data["cases"]:
        sel = select_asset(
            rel,
            exact_name=case.get("exact_name"),
            patterns=case.get("patterns"),
            abi=case.get("abi"),
            flavor=case.get("flavor"),
            os_name=case.get("os"),
            arch=case.get("arch"),
            sha256sums_text=sums,
        )
        got_name = sel.asset.name if sel.asset else None
        assert got_name == case["expected_asset"], f"{case['name']}: got {got_name}"
        assert sel.sha256 == case["expected_sha256"], (
            f"{case['name']}: got {sel.sha256}"
        )


def test_changelog_aggregate_conformance() -> None:
    data = _load_json("changelog_aggregate.json")
    releases = [ReleaseInfo.from_dict(r) for r in data["releases"]]
    for case in data["cases"]:
        target, between, _skipped = select_candidate(
            releases,
            channel=case["channel"],
            installed_version=case["installed"],
        )
        assert (target.tag_name if target else None) == case["expected_target"], case[
            "name"
        ]
        assert [r.tag_name for r in between] == case["expected_between"], case["name"]


class _FakeTransport:
    def __init__(self, responses: dict[str, HttpResponse]) -> None:
        self._responses = responses
        self.calls: list[str] = []

    async def get(
        self, url: str, headers: dict[str, str], timeout_seconds: float
    ) -> HttpResponse:
        self.calls.append(url)
        for prefix, resp in self._responses.items():
            if prefix in url:
                return resp
        return HttpResponse(status=404, headers={}, text="")


@pytest.mark.asyncio
async def test_http_scenarios_conformance(tmp_path: Path) -> None:
    data = _load_json("http_scenarios.json")
    now = float(data["now_ts"])
    atom_xml = (CONF_DIR / "atom_sample.xml").read_text(encoding="utf-8")
    changelog_md = (CONF_DIR / "changelog_sample.md").read_text(encoding="utf-8")

    for scen in data["scenarios"]:
        cache = UpdateCacheStore(tmp_path / f"{scen['name']}.json")
        init = scen.get("initial_cache")
        if init:
            cache.set(
                "o/r",
                RepoCacheEntry(
                    etag=init["etag"],
                    fetched_at=float(init["fetched_at"]),
                    next_allowed_at=float(init["next_allowed_at"]),
                    backoff_step=int(init["backoff_step"]),
                    source=init["source"],
                    releases=[ReleaseInfo(tag_name=t, name=t) for t in init["tags"]],
                ),
            )

        resps: dict[str, HttpResponse] = {}
        api_r = scen.get("api_response")
        if api_r:
            body = ""
            if "body_releases" in api_r:
                body = json.dumps(
                    [
                        {
                            "tag_name": t,
                            "name": t,
                            "prerelease": False,
                            "draft": False,
                            "assets": [],
                        }
                        for t in api_r["body_releases"]
                    ]
                )
            resps["api.github.com"] = HttpResponse(
                status=int(api_r["status"]),
                headers={k.lower(): v for k, v in (api_r.get("headers") or {}).items()},
                text=body,
            )
        atom_r = scen.get("atom_response")
        if atom_r:
            resps["releases.atom"] = HttpResponse(
                status=int(atom_r["status"]),
                headers={},
                text=atom_xml if atom_r.get("fixture") else "",
            )
        raw_r = scen.get("changelog_response")
        if raw_r:
            resps["CHANGELOG.md"] = HttpResponse(
                status=int(raw_r["status"]),
                headers={},
                text=changelog_md if raw_r.get("fixture") else "",
            )

        transport = _FakeTransport(resps)
        checker = UpdateChecker(
            transport,
            cache,
            ttl_seconds=float(data["ttl_seconds"]),
            manual_cooldown_seconds=float(data["manual_min_interval_seconds"]),
            jitter_ratio=0.0,
            clock=lambda: now,
        )
        result = await checker.check(
            "o/r", installed_version="1.0.0", force=bool(scen["force"])
        )
        saved = cache.get("o/r")

        assert result.source == scen["expected_source"], scen["name"]
        assert result.stale is scen["expected_stale"], scen["name"]
        if "expected_etag" in scen:
            assert saved.etag == scen["expected_etag"], scen["name"]
        if "expected_next_allowed_at" in scen:
            assert saved.next_allowed_at == float(scen["expected_next_allowed_at"]), (
                scen["name"]
            )
        if "expected_backoff_step" in scen:
            assert saved.backoff_step == int(scen["expected_backoff_step"]), scen[
                "name"
            ]
        assert [r.tag_name for r in saved.releases] == scen["expected_tags"], scen[
            "name"
        ]


def test_atom_and_changelog_parsers() -> None:
    atom = parse_releases_atom(
        (CONF_DIR / "atom_sample.xml").read_text(encoding="utf-8")
    )
    assert [r.tag_name for r in atom] == ["v1.2.0", "v1.1.0"]
    raw = releases_from_changelog(
        (CONF_DIR / "changelog_sample.md").read_text(encoding="utf-8"),
        owner_repo="o/r",
    )
    assert [r.tag_name for r in raw] == ["v1.2.0", "v1.1.0"]
    assert "#101" in raw[0].body


def test_atomic_swap_rollback_and_zip_slip(tmp_path: Path) -> None:
    target = tmp_path / "comp"
    staged = tmp_path / "staged"
    rollback = tmp_path / "rollback"
    target.mkdir()
    (target / "v.txt").write_text("old", encoding="utf-8")
    staged.mkdir()
    (staged / "v.txt").write_text("new", encoding="utf-8")

    atomic_swap_dir(target, staged, rollback)
    assert (target / "v.txt").read_text(encoding="utf-8") == "new"
    assert (rollback / "v.txt").read_text(encoding="utf-8") == "old"

    assert rollback_dir_swap(target, rollback) is True
    assert (target / "v.txt").read_text(encoding="utf-8") == "old"

    evil_zip = tmp_path / "evil.zip"
    with zipfile.ZipFile(evil_zip, "w") as zf:
        zf.writestr("../escape.txt", "boom")
    with pytest.raises(ValueError, match="Unsafe zip entry"):
        extract_zip_safe(evil_zip, tmp_path / "out")
