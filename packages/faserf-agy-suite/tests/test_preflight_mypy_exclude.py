"""Tests for preflight_builders mypy exclude filtering."""

from __future__ import annotations

import importlib.util
from pathlib import Path
from unittest.mock import patch

REPO_ROOT = Path(__file__).resolve().parents[3]


def _load_builders():
    path = REPO_ROOT / "scripts" / "preflight_builders.py"
    spec = importlib.util.spec_from_file_location("preflight_builders_test", path)
    assert spec and spec.loader
    mod = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(mod)
    return mod


def test_filter_mypy_excluded_list_and_string(tmp_path: Path) -> None:
    builders = _load_builders()
    (tmp_path / "pyproject.toml").write_text(
        "[tool.mypy]\n"
        "exclude = ['^antigravity-headless/', '^\\.shared/', 'ha_addon_base', '[invalid']\n",
        encoding="utf-8",
    )
    files = [
        "antigravity-headless/ha_addon_base/heartbeat_mutex.py",
        ".shared/ha_addon_base/heartbeat_mutex.py",
        "custom/app.py",
    ]
    assert builders._filter_mypy_excluded(tmp_path, files) == ["custom/app.py"]

    (tmp_path / "pyproject.toml").write_text(
        "[tool.mypy]\nexclude = '^\\.shared/'\n",
        encoding="utf-8",
    )
    assert builders._filter_mypy_excluded(tmp_path, files) == [
        "antigravity-headless/ha_addon_base/heartbeat_mutex.py",
        "custom/app.py",
    ]


def test_build_checks_omits_mypy_when_all_files_excluded(tmp_path: Path) -> None:
    builders = _load_builders()
    (tmp_path / "pyproject.toml").write_text(
        "[tool.mypy]\nexclude = ['^antigravity-headless/', '^\\.shared/']\n",
        encoding="utf-8",
    )
    changed = [
        "antigravity-headless/ha_addon_base/heartbeat_mutex.py",
        ".shared/ha_addon_base/heartbeat_mutex.py",
    ]
    with patch.object(builders.shutil, "which", return_value="/usr/bin/mypy"):
        tasks = builders.build_checks(
            tmp_path,
            changed,
            run_all=False,
            fix=False,
            cfg={},
            tier="pre-push",
        )
    assert [name for name, _ in tasks if name == "mypy"] == []
    tasks_mixed = None
    with patch.object(builders.shutil, "which", return_value="/usr/bin/mypy"):
        tasks_mixed = builders.build_checks(
            tmp_path,
            [*changed, "pkg/ok.py"],
            run_all=False,
            fix=False,
            cfg={},
            tier="pre-push",
        )
    mypy_cmds = [cmd for name, cmd in tasks_mixed if name == "mypy"]
    assert mypy_cmds == [["mypy", "--ignore-missing-imports", "pkg/ok.py"]]
