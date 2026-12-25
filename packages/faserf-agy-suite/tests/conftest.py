"""Isolate all faserf-agy-suite unit tests from live user config/state/logs."""

from __future__ import annotations

from pathlib import Path

import pytest


@pytest.fixture(autouse=True)
def _isolate_suite_data_dir(tmp_path: Path, monkeypatch: pytest.MonkeyPatch) -> None:
    monkeypatch.setenv("AGY_SUITE_DATA_DIR", str(tmp_path / "suite_data"))
