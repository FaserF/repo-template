"""Regression tests for centralized self_update_base polling & logging_base helpers."""

from __future__ import annotations

import asyncio
import sys
from pathlib import Path
from types import SimpleNamespace

sys.path.insert(0, str(Path(__file__).resolve().parents[1] / "src"))

from faserf_ha_templates import logging_base, self_update_base


def test_format_exception_detail_ha() -> None:
    assert logging_base.format_exception_detail(TimeoutError()) == "TimeoutError"
    assert logging_base.format_exception_detail(RuntimeError("boom")) == "RuntimeError: boom"


def test_self_update_entity_disables_default_polling_and_caps_timeout(tmp_path: Path, monkeypatch) -> None:
    hass = SimpleNamespace(
        config=SimpleNamespace(path=lambda *parts: str(tmp_path.joinpath(*parts))),
        is_running=False,
    )
    entry = SimpleNamespace(domain="demo", options={"update_channel": "stable"})
    manifest = {"domain": "demo", "name": "Demo", "version": "1.0.0"}
    entity = self_update_base.FaserFIntegrationSelfUpdateEntity(
        hass, entry, owner_repo="owner/demo", component_dir=tmp_path, manifest=manifest
    )
    assert entity.should_poll is False

    async def _slow_fetch(*_args, **_kwargs):
        await asyncio.sleep(10)

    monkeypatch.setattr(self_update_base, "async_get_clientsession", lambda _h: object())
    monkeypatch.setattr(self_update_base, "async_load_marketplace_storage", lambda _h: asyncio.sleep(0))
    monkeypatch.setattr(self_update_base, "_should_suppress_self_update", lambda *_a: False)
    monkeypatch.setattr(self_update_base, "async_fetch_github_release", _slow_fetch)

    orig_wait_for = asyncio.wait_for

    async def _fast_wait_for(aw, timeout):
        assert timeout == 8.0
        return await orig_wait_for(aw, timeout=0.05)

    monkeypatch.setattr(asyncio, "wait_for", _fast_wait_for)
    asyncio.run(entity.async_update())
