"""Strict invariants across ALL GitHub Actions workflows (including reusable-*)."""

from __future__ import annotations

import pathlib
import re

import yaml

REPO_ROOT = pathlib.Path(__file__).resolve().parent.parent
WORKFLOWS_DIR = REPO_ROOT / ".github" / "workflows"

STALE_REF_RE = re.compile(r"\bv(?:7|8|9|10)\b")
ESCAPED_QUOTE_DEFAULT_RE = re.compile(r'default:\s*\\"')
USES_RE = re.compile(r"^\s*-?\s*uses:\s*([^\s#]+)")
SHA_PIN_RE = re.compile(r"@[0-9a-f]{40}$")
PRIVATE_LEAK_RE = re.compile(
    r"(/opt/docker/data/github-runners|fabiseitz\.de|100\.64\.\d+\.\d+)"
)


def _all_workflows() -> list[pathlib.Path]:
    return sorted(WORKFLOWS_DIR.glob("*.y*ml"))


def test_all_workflows_parse_as_valid_yaml() -> None:
    for path in _all_workflows():
        data = yaml.safe_load(path.read_text(encoding="utf-8"))
        assert isinstance(data, dict), f"{path.name} did not parse as a YAML mapping"
        assert isinstance(data.get("jobs"), dict) and data["jobs"], (
            f"{path.name} has no jobs"
        )


def test_no_escaped_quotes_in_input_defaults() -> None:
    bad: list[str] = []
    for path in _all_workflows():
        for ln, line in enumerate(
            path.read_text(encoding="utf-8").splitlines(), start=1
        ):
            if ESCAPED_QUOTE_DEFAULT_RE.search(line):
                bad.append(f"{path.name}:{ln}: {line.strip()}")
    assert not bad, f"Literal backslash-escaped quotes in defaults: {bad}"


def test_all_reusable_workflows_declare_permissions() -> None:
    missing: list[str] = []
    for path in _all_workflows():
        if not path.name.startswith("reusable-"):
            continue
        data = yaml.safe_load(path.read_text(encoding="utf-8")) or {}
        if "permissions" not in data:
            missing.append(path.name)
    assert not missing, f"Reusable workflows missing top-level permissions: {missing}"


def test_no_stale_template_ref_defaults() -> None:
    stale: list[str] = []
    for path in _all_workflows():
        data = yaml.safe_load(path.read_text(encoding="utf-8")) or {}
        on_block = data.get("on") or data.get(True) or {}
        if not isinstance(on_block, dict):
            continue
        wc = on_block.get("workflow_call") or {}
        if not isinstance(wc, dict):
            continue
        inputs = wc.get("inputs") or {}
        tpl = inputs.get("template_ref")
        if isinstance(tpl, dict):
            default = str(tpl.get("default") or "")
            if STALE_REF_RE.fullmatch(default):
                stale.append(f"{path.name}: template_ref default={default!r}")
    assert not stale, f"Stale template_ref defaults found (expected v11): {stale}"


def test_all_third_party_actions_are_sha_pinned() -> None:
    unpinned: list[str] = []
    for path in _all_workflows():
        for ln, line in enumerate(
            path.read_text(encoding="utf-8").splitlines(), start=1
        ):
            m = USES_RE.match(line)
            if not m:
                continue
            ref = m.group(1).strip("'\"")
            if ref.startswith("./") or ref.startswith("docker://"):
                continue
            if not SHA_PIN_RE.search(ref):
                unpinned.append(f"{path.name}:{ln}: {ref}")
    assert not unpinned, f"Unpinned external GitHub Actions found: {unpinned}"


def test_workflows_have_no_private_host_paths_or_domains() -> None:
    leaks: list[str] = []
    for path in _all_workflows():
        for ln, line in enumerate(
            path.read_text(encoding="utf-8").splitlines(), start=1
        ):
            if PRIVATE_LEAK_RE.search(line):
                leaks.append(f"{path.name}:{ln}: {line.strip()}")
    assert not leaks, f"Private host paths/domains leaked in workflows: {leaks}"


def test_release_plan_does_not_skip_full_gate_for_pr_push_runs(monkeypatch) -> None:
    import io
    import json
    import urllib.request

    from scripts import release_packaging

    class _FakeResp:
        def __init__(self, payload: dict) -> None:
            self._buf = io.BytesIO(json.dumps(payload).encode("utf-8"))

        def read(self) -> bytes:
            return self._buf.read()

        def __enter__(self):
            return self

        def __exit__(self, *args) -> None:
            return None

    def _fake_urlopen(req, timeout=15):
        return _FakeResp(
            {
                "workflow_runs": [
                    {
                        "name": "CI",
                        "path": ".github/workflows/ci.yml",
                        "event": "pull_request",
                        "conclusion": "success",
                        "run_number": 42,
                    }
                ]
            }
        )

    monkeypatch.setattr(urllib.request, "urlopen", _fake_urlopen)
    assert (
        release_packaging._has_green_ci_for_sha(
            "FaserF/demo",
            "abcdef1234567890",
            "tok",
            "stable",
            required_tier="full",
            require_live_e2e=True,
        )
        is False
    )
    assert (
        release_packaging._has_green_ci_for_sha(
            "FaserF/demo",
            "abcdef1234567890",
            "tok",
            "beta",
            required_tier="short",
            require_live_e2e=False,
        )
        is True
    )
