"""Unit tests for scripts/check_python_hygiene.py."""

from __future__ import annotations

import sys
from pathlib import Path

SCRIPTS_DIR = Path(__file__).resolve().parent.parent / "scripts"
if str(SCRIPTS_DIR) not in sys.path:
    sys.path.insert(0, str(SCRIPTS_DIR))

import check_python_hygiene as cph  # noqa: E402


def test_clean_python_file_passes(tmp_path: Path) -> None:
    target = tmp_path / "app" / "service.py"
    target.parent.mkdir(parents=True)
    target.write_text(
        "def run(x: int) -> int:\n"
        "    try:\n"
        "        return 10 // x\n"
        "    except ZeroDivisionError as exc:\n"
        "        raise ValueError('bad') from exc\n",
        encoding="utf-8",
    )
    assert cph.check_file(target, repo_root=tmp_path) == []


def test_flags_silent_except_pass(tmp_path: Path) -> None:
    target = tmp_path / "app" / "bad.py"
    target.parent.mkdir(parents=True)
    target.write_text(
        "try:\n    x = 1\nexcept Exception:\n    pass\n",
        encoding="utf-8",
    )
    violations = cph.check_file(target, repo_root=tmp_path)
    assert len(violations) == 1
    assert violations[0].rule == "no-silent-except-pass"
    assert violations[0].line == 3


def test_flags_bare_reraise_var(tmp_path: Path) -> None:
    target = tmp_path / "app" / "reraise.py"
    target.parent.mkdir(parents=True)
    target.write_text(
        "try:\n"
        "    raise RuntimeError('boom')\n"
        "except RuntimeError as e:\n"
        "    raise e\n",
        encoding="utf-8",
    )
    violations = cph.check_file(target, repo_root=tmp_path)
    assert len(violations) == 1
    assert violations[0].rule == "no-bare-reraise"
    assert violations[0].line == 4


def test_allows_bare_raise_and_raise_from(tmp_path: Path) -> None:
    target = tmp_path / "app" / "ok_reraise.py"
    target.parent.mkdir(parents=True)
    target.write_text(
        "def a() -> None:\n"
        "    try:\n"
        "        raise RuntimeError('boom')\n"
        "    except RuntimeError:\n"
        "        raise\n\n"
        "def b() -> None:\n"
        "    try:\n"
        "        raise RuntimeError('boom')\n"
        "    except RuntimeError as exc:\n"
        "        raise ValueError('wrap') from exc\n",
        encoding="utf-8",
    )
    assert cph.check_file(target, repo_root=tmp_path) == []


def test_not_implemented_rules_in_prod_and_exemptions(tmp_path: Path) -> None:
    prod = tmp_path / "app" / "impl.py"
    prod.parent.mkdir(parents=True)
    prod.write_text(
        "from abc import ABC, abstractmethod\n"
        "from typing import Protocol\n\n"
        "class Base(ABC):\n"
        "    @abstractmethod\n"
        "    def ok_abs(self) -> None:\n"
        "        raise NotImplementedError\n\n"
        "class Proto(Protocol):\n"
        "    def ok_proto(self) -> None:\n"
        "        raise NotImplementedError()\n\n"
        "def ok_noqa() -> None:\n"
        "    raise NotImplementedError('planned')  # noqa: stub\n\n"
        "def bad_prod() -> None:\n"
        "    raise NotImplementedError('missing')\n",
        encoding="utf-8",
    )
    violations = cph.check_file(prod, repo_root=tmp_path)
    assert len(violations) == 1
    assert violations[0].rule == "no-not-implemented"
    assert violations[0].line == 17

    test_file = tmp_path / "tests" / "test_demo.py"
    test_file.parent.mkdir(parents=True)
    test_file.write_text(
        "def test_stub() -> None:\n    raise NotImplementedError\n",
        encoding="utf-8",
    )
    assert cph.check_file(test_file, repo_root=tmp_path) == []
    assert (
        len(cph.check_file(test_file, repo_root=tmp_path, check_tests_for_stubs=True))
        == 1
    )


def test_cli_exit_codes(tmp_path: Path) -> None:
    good = tmp_path / "good.py"
    good.write_text("VALUE = 42\n", encoding="utf-8")
    assert cph.main(["--repo-root", str(tmp_path)]) == 0

    bad = tmp_path / "bad.py"
    bad.write_text("raise NotImplementedError\n", encoding="utf-8")
    assert cph.main(["--repo-root", str(tmp_path)]) == 1
