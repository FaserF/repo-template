"""Declarative panel registration config helper for FaserF HA integrations."""

from __future__ import annotations

from dataclasses import dataclass
from pathlib import Path
from typing import TYPE_CHECKING

from .panel_loader import async_setup_ha_panel_frontend

if TYPE_CHECKING:
    from homeassistant.core import CALLBACK_TYPE, HomeAssistant


@dataclass(frozen=True, slots=True)
class PanelConfig:
    """Declarative metadata for an embedded HA-UI custom panel."""

    domain: str
    url_path: str
    title: str
    icon: str
    element: str
    entry: str
    static_path: Path
    default_show_in_sidebar: bool = False
    require_admin: bool = False
    docs_url: str | None = None


async def async_setup_panel_from_config(
    hass: HomeAssistant,
    config: PanelConfig,
    *,
    show_in_sidebar: bool | None = None,
) -> CALLBACK_TYPE:
    """Register an embedded panel using a declarative PanelConfig."""
    sidebar = (
        config.default_show_in_sidebar if show_in_sidebar is None else show_in_sidebar
    )
    return await async_setup_ha_panel_frontend(
        hass,
        domain=config.domain,
        url_path=config.url_path,
        title=config.title,
        icon=config.icon,
        element=config.element,
        entry=config.entry,
        static_path=config.static_path,
        show_in_sidebar=sidebar,
        require_admin=config.require_admin,
        docs_url=config.docs_url,
    )
