"""Unit tests for the modular Python UpdateEngine and HA loop guards."""

from __future__ import annotations

import pytest
from faserf_update_core import (
    CATEGORY_APPS,
    CATEGORY_HOME_ASSISTANT,
    ManagedUpdateItem,
    UpdateActionResult,
    UpdateCategoryMeta,
    UpdateEngine,
    UpdateProviderCapabilities,
)


class _DummyProvider:
    def __init__(self, pid: str, origin: str, items: list[ManagedUpdateItem], fail: bool = False) -> None:
        self.provider_id = pid
        self.display_name = pid
        self.origin = origin
        self.categories = [UpdateCategoryMeta(id=CATEGORY_APPS, label="Apps")]
        self._items = items
        self._fail = fail

    def capabilities(self) -> UpdateProviderCapabilities:
        return UpdateProviderCapabilities(can_install=True, can_skip=True)

    async def check_updates(self, context: dict) -> list[ManagedUpdateItem]:
        if self._fail:
            raise RuntimeError("boom")
        return list(self._items)

    async def install_update(
        self, item: ManagedUpdateItem, *, backup: bool | None = None, version: str | None = None
    ) -> UpdateActionResult:
        return UpdateActionResult(ok=True, message=f"installed {item.id} backup={backup} version={version}")

    async def skip_update(self, item: ManagedUpdateItem) -> UpdateActionResult:
        return UpdateActionResult(ok=True, message=f"skipped {item.id}")

    async def clear_skip(self, item: ManagedUpdateItem) -> UpdateActionResult:
        return UpdateActionResult(ok=True, message=f"cleared {item.id}")

    async def cancel_update(self, item: ManagedUpdateItem) -> UpdateActionResult:
        return UpdateActionResult(ok=True, message=f"cancelled {item.id}")

    async def refresh_item(self, item: ManagedUpdateItem) -> ManagedUpdateItem | None:
        return item

    async def fetch_release_notes(self, item: ManagedUpdateItem) -> str | None:
        return "notes"


@pytest.mark.asyncio
async def test_update_engine_isolation_dispatch_and_loop_guard() -> None:
    engine = UpdateEngine()
    engine.register_provider(
        _DummyProvider(
            "update-source-apps",
            "server",
            [ManagedUpdateItem("app1", "hub", "Hub", "App 1", category=CATEGORY_APPS, has_update=True)],
        )
    )
    engine.register_provider(
        _DummyProvider(
            "update-source-homeassistant",
            "homeassistant",
            [
                ManagedUpdateItem(
                    "update.ha_core",
                    "ha",
                    "Home Assistant",
                    "HA Core",
                    category=CATEGORY_HOME_ASSISTANT,
                    origin="homeassistant",
                    has_update=True,
                )
            ],
        )
    )
    engine.register_provider(_DummyProvider("broken", "server", [], fail=True))

    all_items = await engine.check_all({"device_id": "hub"})
    assert len(all_items) == 2
    assert "broken" in engine.provider_errors()

    # Loop guard: HA items must be excluded from exportable_items()
    exported = engine.exportable_items()
    assert [i.id for i in exported] == ["app1"]

    res = await engine.install("update.ha_core", backup=True, version="2026.12.0")
    assert res.ok is True
    assert "backup=True" in res.message
    assert "version=2026.12.0" in res.message
    assert (await engine.skip("update.ha_core")).ok is True
    assert (await engine.clear_skip("update.ha_core")).ok is True
    assert await engine.fetch_release_notes("update.ha_core") == "notes"

    engine.set_provider_enabled("update-source-apps", False)
    assert all(i.id != "app1" for i in engine.all_items())
