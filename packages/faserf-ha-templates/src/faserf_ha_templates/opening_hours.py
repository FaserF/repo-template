"""Centralized, configurable live opening-hours evaluation for HA integrations."""

from __future__ import annotations

import re
from collections.abc import Mapping, Sequence
from dataclasses import dataclass
from datetime import date, datetime, time, timedelta
from typing import Any

_WEEKDAY_MAP: dict[str, int] = {
    "mo": 0,
    "mon": 0,
    "montag": 0,
    "monday": 0,
    "di": 1,
    "tue": 1,
    "dienstag": 1,
    "tuesday": 1,
    "mi": 2,
    "wed": 2,
    "mittwoch": 2,
    "wednesday": 2,
    "do": 3,
    "thu": 3,
    "donnerstag": 3,
    "thursday": 3,
    "fr": 4,
    "fri": 4,
    "freitag": 4,
    "friday": 4,
    "sa": 5,
    "sat": 5,
    "samstag": 5,
    "saturday": 5,
    "so": 6,
    "sun": 6,
    "sonntag": 6,
    "sunday": 6,
}

_WEEKDAY_NAMES_EN: tuple[str, ...] = (
    "monday",
    "tuesday",
    "wednesday",
    "thursday",
    "friday",
    "saturday",
    "sunday",
)

_DATE_DMY_RE = re.compile(r"^\s*(\d{1,2})\.(\d{1,2})\.(?:(\d{2,4}))?\s*$")
_DATE_ISO_RE = re.compile(r"^\s*(\d{4})-(\d{1,2})-(\d{1,2})\s*$")
_HOURS_RE = re.compile(
    r"^\s*(\d{1,2}):(\d{2})\s*[-–—]\s*(\d{1,2}):(\d{2})(?:\s*Uhr)?\s*$",
    re.IGNORECASE,
)

TimeRange = tuple[time, time, bool]


@dataclass(frozen=True, slots=True)
class OpeningHoursConfig:
    """Configuration controlling formatting, parsing, and fallback behavior."""

    open_label: str = "Geöffnet"
    closed_label: str = "Geschlossen"
    until_format: str = "bis {time} Uhr"
    until_day_format: str = "bis {day} {time} Uhr"
    weekday_abbr: tuple[str, ...] = ("Mo.", "Di.", "Mi.", "Do.", "Fr.", "Sa.", "So.")
    closed_keywords: tuple[str, ...] = ("geschlossen", "closed", "ruhetag")
    midnight_label: str = "24:00"
    lookahead_days: int = 14
    fallback_when_unparseable: bool = True


DEFAULT_OPENING_HOURS_CONFIG = OpeningHoursConfig()


def _parse_time_str(raw: str) -> tuple[int, int] | None:
    """Parse an HH:MM string into (hour, minute)."""
    match = re.match(r"^\s*(\d{1,2}):(\d{2})(?:\s*Uhr)?\s*$", raw, re.IGNORECASE)
    if not match:
        return None
    hour, minute = int(match.group(1)), int(match.group(2))
    if not (0 <= minute <= 59 and (0 <= hour <= 23 or (hour == 24 and minute == 0))):
        return None
    return hour, minute


def _build_time_range(start_raw: str, end_raw: str) -> TimeRange | None:
    """Build (start, end, closes_next_day) from start and end HH:MM strings."""
    start_hm = _parse_time_str(start_raw)
    end_hm = _parse_time_str(end_raw)
    if start_hm is None or end_hm is None:
        return None
    sh, sm = start_hm
    eh, em = end_hm
    if sh == 24:
        return None
    closes_next_day = False
    if eh == 24 and em == 0:
        eh = 0
        closes_next_day = True
    start = time(sh, sm)
    end = time(eh, em)
    if not closes_next_day and end <= start:
        closes_next_day = True
    return start, end, closes_next_day


def _is_closed_text(text: str, config: OpeningHoursConfig) -> bool:
    """Return True if the text matches any configured closed keyword."""
    low = text.strip().lower()
    return any(kw.lower() in low for kw in config.closed_keywords)


def _parse_time_range(
    hours_raw: str, config: OpeningHoursConfig = DEFAULT_OPENING_HOURS_CONFIG
) -> TimeRange | None:
    """Parse an hours string like '07:00 - 20:00' or 'geschlossen'."""
    text = hours_raw.strip()
    if not text or _is_closed_text(text, config):
        return None
    match = _HOURS_RE.match(text)
    if not match:
        return None
    sh, sm, eh, em = match.groups()
    return _build_time_range(f"{sh}:{sm}", f"{eh}:{em}")


def _parse_weekday_tokens(days_raw: str) -> set[int]:
    """Parse weekday specs such as 'Mo - Sa', 'Mon-Fri', 'So', or 'Mo, Mi, Fr'."""
    weekdays: set[int] = set()
    normalized = days_raw.lower().replace(".", "").replace("–", "-").replace("—", "-")
    for part in normalized.split(","):
        token = part.strip()
        if not token:
            continue
        if "-" in token:
            bounds = [b.strip() for b in token.split("-", 1)]
            if (
                len(bounds) == 2
                and bounds[0] in _WEEKDAY_MAP
                and bounds[1] in _WEEKDAY_MAP
            ):
                start_d = _WEEKDAY_MAP[bounds[0]]
                end_d = _WEEKDAY_MAP[bounds[1]]
                if start_d <= end_d:
                    weekdays.update(range(start_d, end_d + 1))
                else:
                    weekdays.update(range(start_d, 7))
                    weekdays.update(range(end_d + 1))
        elif token in _WEEKDAY_MAP:
            weekdays.add(_WEEKDAY_MAP[token])
    return weekdays


def _parse_date_spec(days_raw: str) -> tuple[int, int, int | None] | None:
    """Parse '24.12.', '24.12.2026', or '2026-12-24' into (month, day, year|None)."""
    iso_match = _DATE_ISO_RE.match(days_raw)
    if iso_match:
        year, month, day = (int(g) for g in iso_match.groups())
        if 1 <= month <= 12 and 1 <= day <= 31:
            return month, day, year
        return None
    dmy_match = _DATE_DMY_RE.match(days_raw)
    if not dmy_match:
        return None
    day = int(dmy_match.group(1))
    month = int(dmy_match.group(2))
    year_str = dmy_match.group(3)
    year_opt: int | None = None
    if year_str is not None:
        year_opt = int(year_str)
        if year_opt < 100:
            year_opt += 2000
    if not (1 <= month <= 12 and 1 <= day <= 31):
        return None
    return month, day, year_opt


def _parse_schedule(
    opening_info: Sequence[Mapping[str, Any]],
    *,
    days_key: str,
    hours_key: str,
    config: OpeningHoursConfig,
) -> tuple[
    dict[int, TimeRange | None],
    dict[tuple[int, int, int | None], TimeRange | None],
    bool,
]:
    """Build weekday and special-date schedules from list-based opening info."""
    weekday_schedule: dict[int, TimeRange | None] = {}
    date_overrides: dict[tuple[int, int, int | None], TimeRange | None] = {}
    parsed_any = False

    for entry in opening_info:
        if not isinstance(entry, Mapping):
            continue
        days_raw = str(entry.get(days_key) or "").strip()
        hours_raw = str(entry.get(hours_key) or "").strip()
        if not days_raw or not hours_raw:
            continue

        is_closed = _is_closed_text(hours_raw, config)
        time_range = None if is_closed else _parse_time_range(hours_raw, config)
        if not is_closed and time_range is None:
            continue

        date_spec = _parse_date_spec(days_raw)
        if date_spec is not None:
            date_overrides[date_spec] = time_range
            parsed_any = True
            continue

        weekdays = _parse_weekday_tokens(days_raw)
        if weekdays:
            for wd in weekdays:
                weekday_schedule[wd] = time_range
            parsed_any = True

    return weekday_schedule, date_overrides, parsed_any


def _parse_business_hours_dict(
    business_hours: Mapping[str, Any],
    special_hours: Sequence[Mapping[str, Any]] | None = None,
) -> tuple[
    dict[int, TimeRange | None],
    dict[tuple[int, int, int | None], TimeRange | None],
    bool,
]:
    """Build schedules from dict-based business hours (e.g. EDEKA API shape)."""
    weekday_schedule: dict[int, TimeRange | None] = {}
    date_overrides: dict[tuple[int, int, int | None], TimeRange | None] = {}
    parsed_any = False

    for idx, day_name in enumerate(_WEEKDAY_NAMES_EN):
        day_data = business_hours.get(day_name)
        if not isinstance(day_data, Mapping):
            continue
        if not day_data.get("open"):
            weekday_schedule[idx] = None
            parsed_any = True
            continue
        start_raw = str(day_data.get("from") or "")
        end_raw = str(day_data.get("to") or "")
        time_range = _build_time_range(start_raw, end_raw)
        if time_range is not None:
            weekday_schedule[idx] = time_range
            parsed_any = True

    for special in special_hours or ():
        if not isinstance(special, Mapping):
            continue
        date_raw = str(special.get("date") or "").strip()
        date_spec = _parse_date_spec(date_raw)
        if date_spec is None:
            continue
        if not special.get("open"):
            date_overrides[date_spec] = None
            parsed_any = True
            continue
        time_range = _build_time_range(
            str(special.get("from") or ""),
            str(special.get("to") or ""),
        )
        if time_range is not None:
            date_overrides[date_spec] = time_range
            parsed_any = True

    return weekday_schedule, date_overrides, parsed_any


def _hours_for_date(
    target_date: date,
    weekday_schedule: dict[int, TimeRange | None],
    date_overrides: dict[tuple[int, int, int | None], TimeRange | None],
) -> TimeRange | None:
    """Resolve opening hours for a calendar date with date overrides winning."""
    exact_key = (target_date.month, target_date.day, target_date.year)
    if exact_key in date_overrides:
        return date_overrides[exact_key]
    recurring_key = (target_date.month, target_date.day, None)
    if recurring_key in date_overrides:
        return date_overrides[recurring_key]
    return weekday_schedule.get(target_date.weekday())


def _format_time(
    value: time, config: OpeningHoursConfig, *, is_midnight_end: bool = False
) -> str:
    """Format a time object as HH:MM (or configured midnight_label)."""
    if is_midnight_end and value == time(0, 0):
        return config.midnight_label
    return value.strftime("%H:%M")


def _fallback_result(
    fallback_status: Mapping[str, Any] | None,
    config: OpeningHoursConfig,
) -> dict[str, str | None]:
    """Return API-cached fallback status or unknown/None result."""
    if not config.fallback_when_unparseable or not fallback_status:
        return {
            "open_state": None,
            "status_text": None,
            "info_text": None,
        }
    return {
        "open_state": fallback_status.get("openState")
        or fallback_status.get("open_state"),
        "status_text": fallback_status.get("statusText")
        or fallback_status.get("status_text"),
        "info_text": fallback_status.get("infoText")
        or fallback_status.get("info_text"),
    }


def _evaluate_schedule(
    weekday_schedule: dict[int, TimeRange | None],
    date_overrides: dict[tuple[int, int, int | None], TimeRange | None],
    now: datetime,
    config: OpeningHoursConfig,
) -> dict[str, str | None]:
    """Evaluate open/closed status at `now` against parsed schedules."""
    today = now.date()
    current_time = now.time()

    prev_hours = _hours_for_date(
        today - timedelta(days=1), weekday_schedule, date_overrides
    )
    if prev_hours is not None and prev_hours[2] and current_time < prev_hours[1]:
        end_str = _format_time(prev_hours[1], config, is_midnight_end=True)
        return {
            "open_state": "OPEN",
            "status_text": config.open_label,
            "info_text": config.until_format.format(time=end_str),
        }

    today_hours = _hours_for_date(today, weekday_schedule, date_overrides)
    if today_hours is not None:
        start, end, closes_next_day = today_hours
        if closes_next_day:
            if current_time >= start:
                end_str = _format_time(end, config, is_midnight_end=True)
                return {
                    "open_state": "OPEN",
                    "status_text": config.open_label,
                    "info_text": config.until_format.format(time=end_str),
                }
        elif start <= current_time < end:
            end_str = _format_time(end, config)
            return {
                "open_state": "OPEN",
                "status_text": config.open_label,
                "info_text": config.until_format.format(time=end_str),
            }
        if current_time < start:
            return {
                "open_state": "CLOSED",
                "status_text": config.closed_label,
                "info_text": config.until_format.format(
                    time=_format_time(start, config)
                ),
            }

    for offset in range(1, max(1, config.lookahead_days) + 1):
        cand_date = today + timedelta(days=offset)
        cand_hours = _hours_for_date(cand_date, weekday_schedule, date_overrides)
        if cand_hours is not None:
            abbr = config.weekday_abbr[cand_date.weekday()]
            return {
                "open_state": "CLOSED",
                "status_text": config.closed_label,
                "info_text": config.until_day_format.format(
                    day=abbr, time=_format_time(cand_hours[0], config)
                ),
            }

    return {
        "open_state": "CLOSED",
        "status_text": config.closed_label,
        "info_text": None,
    }


def compute_live_opening_status(
    opening_info: Sequence[Mapping[str, Any]] | None,
    now: datetime,
    fallback_status: Mapping[str, Any] | None = None,
    *,
    config: OpeningHoursConfig = DEFAULT_OPENING_HOURS_CONFIG,
    days_key: str = "days",
    hours_key: str = "hours",
) -> dict[str, str | None]:
    """Compute live open/closed status from list-based openingInfo entries."""
    if not opening_info:
        return _fallback_result(fallback_status, config)

    weekday_schedule, date_overrides, parsed_any = _parse_schedule(
        opening_info, days_key=days_key, hours_key=hours_key, config=config
    )
    if not parsed_any:
        return _fallback_result(fallback_status, config)

    return _evaluate_schedule(weekday_schedule, date_overrides, now, config)


def compute_live_business_hours_status(
    business_hours: Mapping[str, Any] | None,
    now: datetime,
    special_hours: Sequence[Mapping[str, Any]] | None = None,
    fallback_status: Mapping[str, Any] | None = None,
    *,
    config: OpeningHoursConfig = DEFAULT_OPENING_HOURS_CONFIG,
) -> dict[str, str | None]:
    """Compute live open/closed status from dict-based businessHours entries."""
    if not business_hours:
        return _fallback_result(fallback_status, config)

    weekday_schedule, date_overrides, parsed_any = _parse_business_hours_dict(
        business_hours, special_hours
    )
    if not parsed_any:
        return _fallback_result(fallback_status, config)

    return _evaluate_schedule(weekday_schedule, date_overrides, now, config)
