"""Conformance test running the unified bash installer version comparator on version_compare.json."""

from __future__ import annotations

import json
import os
import shutil
import subprocess
from pathlib import Path

import pytest

REPO_ROOT = Path(__file__).resolve().parents[1]
SCRIPT = REPO_ROOT / "shared" / "update" / "bash" / "faserf_integration_install.sh"
FIXTURE = (
    REPO_ROOT / "shared" / "ecosystem" / "update-conformance" / "version_compare.json"
)


def _find_bash() -> str | None:
    candidates = [
        Path(r"C:\Program Files\Git\bin\bash.exe"),
        Path(r"C:\Program Files\Git\usr\bin\bash.exe"),
    ]
    which_bash = shutil.which("bash")
    if which_bash:
        candidates.append(Path(which_bash))
    for cand in candidates:
        if not cand.is_file():
            continue
        try:
            probe = subprocess.run(
                [str(cand), "-c", "command -v awk >/dev/null 2>&1"],
                capture_output=True,
                timeout=5,
                check=False,
            )
            if probe.returncode == 0:
                return str(cand)
        except OSError:
            continue
    return None


def _to_bash_path(path: Path) -> str:
    s = str(path.resolve())
    if os.name == "nt" and len(s) >= 2 and s[1] == ":":
        return f"/{s[0].lower()}{s[2:].replace(chr(92), '/')}"
    return s


def test_bash_version_compare_conformance() -> None:
    bash = _find_bash()
    if not bash:
        pytest.skip("bash not available")

    data = json.loads(FIXTURE.read_text(encoding="utf-8-sig"))
    sp = _to_bash_path(SCRIPT)
    lines = [f'source "{sp}"']

    expected_norms: list[tuple[str, str]] = []
    for i, c in enumerate(data["normalize_cases"]):
        lines.append(
            f'printf "N{i}=%s\\n" "$(faserf_normalize_ver {json.dumps(c["input"])})"'
        )
        expected_norms.append((f"N{i}", c["expected"]))

    expected_cmps: list[tuple[str, str]] = []
    for i, c in enumerate(data["compare_cases"]):
        if c.get("a_published") or c.get("b_published"):
            continue
        lines.append(
            f'printf "C{i}=%s\\n" "$(faserf_cmp_ver {json.dumps(c["a"])} {json.dumps(c["b"])})"'
        )
        exp = "" if c["expected"] is None else str(c["expected"])
        expected_cmps.append((f"C{i}", exp, c["a"], c["b"]))  # type: ignore[arg-type]

    proc = subprocess.run(
        [bash, "-c", "\n".join(lines)],
        capture_output=True,
        text=True,
        encoding="utf-8",
        timeout=30,
        check=False,
    )
    if proc.returncode != 0:
        pytest.fail(f"bash exited {proc.returncode}: {proc.stderr}")

    got = {}
    for line in proc.stdout.splitlines():
        if "=" in line:
            k, v = line.split("=", 1)
            got[k] = v

    for key, exp in expected_norms:
        assert got.get(key) == exp, (
            f"normalize {key}: got {got.get(key)!r}, want {exp!r}"
        )
    for key, exp, a, b in expected_cmps:  # type: ignore[misc]
        assert got.get(key) == exp, (
            f"cmp({a!r}, {b!r}): got {got.get(key)!r}, want {exp!r}"
        )
