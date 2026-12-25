"""Conformance test running faserf_update_core version comparator on version_compare.json."""

from __future__ import annotations

import json
import sys
from pathlib import Path

REPO_ROOT = Path(__file__).resolve().parents[1]
UPDATE_CORE_SRC = REPO_ROOT / "packages" / "faserf-update-core" / "src"
if str(UPDATE_CORE_SRC) not in sys.path:
    sys.path.insert(0, str(UPDATE_CORE_SRC))

from faserf_update_core.version import (  # noqa: E402
    compare_versions,
    is_mutable_tag,
    normalize_version,
)

FIXTURE = (
    REPO_ROOT / "shared" / "ecosystem" / "update-conformance" / "version_compare.json"
)


def test_version_compare_conformance() -> None:
    data = json.loads(FIXTURE.read_text(encoding="utf-8-sig"))

    for tag in data["mutable_tags"]:
        assert is_mutable_tag(tag) is True, f"Expected mutable tag: {tag}"

    for i, c in enumerate(data["normalize_cases"]):
        got = normalize_version(c["input"])
        assert got == c["expected"], (
            f"normalize[{i}] ({c['input']!r}): got {got!r}, want {c['expected']!r}"
        )

    for c in data["compare_cases"]:
        got = compare_versions(
            c["a"],
            c["b"],
            a_published=c.get("a_published"),
            b_published=c.get("b_published"),
        )
        assert got == c["expected"], (
            f"cmp({c['a']!r}, {c['b']!r}): got {got!r}, want {c['expected']!r}"
        )
