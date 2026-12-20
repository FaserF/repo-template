"""Unit tests for centralized faserf_ha_templates.opening_hours."""

from __future__ import annotations

import sys
from datetime import datetime
from pathlib import Path

PKG_SRC = (
    Path(__file__).resolve().parent.parent / "packages" / "faserf-ha-templates" / "src"
)
if str(PKG_SRC) not in sys.path:
    sys.path.insert(0, str(PKG_SRC))

from faserf_ha_templates.opening_hours import (  # noqa: E402
    OpeningHoursConfig,
    compute_live_business_hours_status,
    compute_live_opening_status,
)

_REWE_HOURS = [
    {"days": "Mo - Sa", "hours": "07:00 - 20:00"},
    {"days": "24.12.", "hours": "07:00 - 14:00"},
    {"days": "25.12.", "hours": "geschlossen"},
    {"days": "26.12.", "hours": "geschlossen"},
]

_STALE_OPEN = {
    "openState": "OPEN",
    "statusText": "Geöffnet",
    "infoText": "bis 20:00 Uhr",
}


def test_sunday_closed_overrides_stale_open() -> None:
    """Sunday must evaluate to closed even when cached fallback says OPEN."""
    assert compute_live_opening_status(
        _REWE_HOURS,
        datetime(2026, 12, 20, 18, 39),
        fallback_status=_STALE_OPEN,
    ) == {
        "open_state": "CLOSED",
        "status_text": "Geschlossen",
        "info_text": "bis Mo. 07:00 Uhr",
    }


def test_weekday_boundaries_and_holidays() -> None:
    """Verify before open, open, closing edge, and holiday overrides."""
    assert compute_live_opening_status(_REWE_HOURS, datetime(2026, 12, 21, 6, 59)) == {
        "open_state": "CLOSED",
        "status_text": "Geschlossen",
        "info_text": "bis 07:00 Uhr",
    }
    assert compute_live_opening_status(_REWE_HOURS, datetime(2026, 12, 21, 7, 0)) == {
        "open_state": "OPEN",
        "status_text": "Geöffnet",
        "info_text": "bis 20:00 Uhr",
    }
    assert compute_live_opening_status(_REWE_HOURS, datetime(2026, 12, 24, 14, 5)) == {
        "open_state": "CLOSED",
        "status_text": "Geschlossen",
        "info_text": "bis Mo. 07:00 Uhr",
    }
    assert compute_live_opening_status(
        [{"days": "Mo - Sa", "hours": "07:00 - 00:00"}],
        datetime(2026, 12, 21, 23, 30),
    ) == {
        "open_state": "OPEN",
        "status_text": "Geöffnet",
        "info_text": "bis 24:00 Uhr",
    }


def test_custom_config_and_fallback_toggle() -> None:
    """OpeningHoursConfig allows custom labels, formats, and fallback control."""
    en_cfg = OpeningHoursConfig(
        open_label="Open",
        closed_label="Closed",
        until_format="until {time}",
        until_day_format="until {day} {time}",
        weekday_abbr=("Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun"),
        fallback_when_unparseable=False,
    )
    assert compute_live_opening_status(
        _REWE_HOURS, datetime(2026, 12, 20, 18, 39), config=en_cfg
    ) == {
        "open_state": "CLOSED",
        "status_text": "Closed",
        "info_text": "until Mon 07:00",
    }
    assert compute_live_opening_status(
        [],
        datetime(2026, 12, 20, 18, 39),
        fallback_status=_STALE_OPEN,
        config=en_cfg,
    ) == {
        "open_state": None,
        "status_text": None,
        "info_text": None,
    }


def test_business_hours_dict_format() -> None:
    """Support EDEKA-style weekday dict + specialBusinessHours list."""
    business_hours = {
        "monday": {"open": True, "from": "07:00", "to": "20:00"},
        "tuesday": {"open": True, "from": "07:00", "to": "20:00"},
        "wednesday": {"open": True, "from": "07:00", "to": "20:00"},
        "thursday": {"open": True, "from": "07:00", "to": "20:00"},
        "friday": {"open": True, "from": "07:00", "to": "20:00"},
        "saturday": {"open": True, "from": "07:00", "to": "20:00"},
        "sunday": {"open": False},
    }
    special = [{"date": "2026-12-24", "open": True, "from": "07:00", "to": "14:00"}]
    assert compute_live_business_hours_status(
        business_hours, datetime(2026, 12, 20, 12, 0), special_hours=special
    ) == {
        "open_state": "CLOSED",
        "status_text": "Geschlossen",
        "info_text": "bis Mo. 07:00 Uhr",
    }
    assert compute_live_business_hours_status(
        business_hours, datetime(2026, 12, 24, 10, 0), special_hours=special
    ) == {
        "open_state": "OPEN",
        "status_text": "Geöffnet",
        "info_text": "bis 14:00 Uhr",
    }
