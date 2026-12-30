#!/usr/bin/env python3
"""Live Home Assistant health audit for FaserF integrations.

Checks:
1. Wheel consistency across /config/custom_components/*/manifest.json (faserf-ha-templates).
2. Active repairs in /config/.storage/repairs.issue_registry.
3. WARNING/ERROR counts grouped by logger from `ha core logs`.
4. Non-stateless unavailable/unknown entities from HA Core REST API (/api/states).
"""

from __future__ import annotations

import argparse
import collections
import json
import os
import pathlib
import re
import subprocess
import urllib.request
from typing import Any

__version__ = "12.6.10"

STATELESS_DOMAINS = frozenset(
    {
        "button",
        "notify",
        "scene",
        "event",
        "conversation",
        "tts",
        "stt",
        "ai_task",
        "input_button",
    }
)

LOG_RE = re.compile(r"\b(WARNING|ERROR)\b.*?\(([^)]+)\)\s*\[([^\]]+)\]\s*(.*)")


def scan_manifests(config_dir: pathlib.Path) -> dict[str, str]:
    """Return mapping of domain -> faserf-ha-templates requirement (or empty string)."""
    result: dict[str, str] = {}
    cc = config_dir / "custom_components"
    if not cc.is_dir():
        return result
    for mf in sorted(cc.glob("*/manifest.json")):
        try:
            data = json.loads(mf.read_text(encoding="utf-8-sig"))
        except (OSError, json.JSONDecodeError):
            continue
        reqs = data.get("requirements") or []
        wheel = next(
            (str(r) for r in reqs if str(r).startswith("faserf-ha-templates")), ""
        )
        result[mf.parent.name] = wheel
    return result


def scan_repairs(config_dir: pathlib.Path) -> list[dict[str, Any]]:
    """Return active (non-dismissed, non-ignored) repair issues."""
    reg = config_dir / ".storage" / "repairs.issue_registry"
    if not reg.is_file():
        return []
    try:
        data = json.loads(reg.read_text(encoding="utf-8"))
    except (OSError, json.JSONDecodeError):
        return []
    return [
        i
        for i in data.get("data", {}).get("issues", [])
        if not i.get("dismissed_version") and not i.get("ignored")
    ]


def scan_logs(lines: int = 1500) -> list[tuple[str, int, str]]:
    """Return top (level | logger, count, sample) entries from `ha core logs`."""
    res = subprocess.run(
        ["ha", "core", "logs", "--lines", str(lines)],
        capture_output=True,
        text=True,
        errors="replace",
        check=False,
    )
    counts: collections.Counter[str] = collections.Counter()
    samples: dict[str, str] = {}
    for line in ((res.stdout or "") + "\n" + (res.stderr or "")).splitlines():
        m = LOG_RE.search(line)
        if not m:
            continue
        lvl, _thr, logger, msg = m.groups()
        key = f"{lvl} | {logger}"
        counts[key] += 1
        samples.setdefault(key, msg[:160])
    return [(k, c, samples[k]) for k, c in counts.most_common(40)]


def _read_supervisor_token() -> str:
    if tok := os.environ.get("SUPERVISOR_TOKEN", "").strip():
        return tok
    for p in (
        "/run/s6/container_environment/SUPERVISOR_TOKEN",
        "/etc/profile.d/homeassistant.sh",
    ):
        if os.path.exists(p):
            try:
                return pathlib.Path(p).read_text(encoding="utf-8").strip()
            except OSError:
                continue
    return ""


def scan_states(api_url: str = "http://supervisor/core/api/states") -> dict[str, Any]:
    """Fetch live states and group non-stateless unavailable/unknown entities by domain."""
    token = _read_supervisor_token()
    if not token:
        return {"error": "SUPERVISOR_TOKEN unavailable"}
    req = urllib.request.Request(api_url, headers={"Authorization": f"Bearer {token}"})
    with urllib.request.urlopen(req, timeout=15) as resp:
        states = json.loads(resp.read())
    bad = [
        s
        for s in states
        if s.get("state") in ("unavailable", "unknown")
        and s.get("entity_id", "").split(".", 1)[0] not in STATELESS_DOMAINS
    ]
    by_domain: dict[str, list[str]] = collections.defaultdict(list)
    for s in bad:
        dom = s["entity_id"].split(".", 1)[0]
        by_domain[dom].append(f"{s['entity_id']}={s['state']}")
    return {
        "total": len(states),
        "bad_non_stateless": len(bad),
        "by_domain": {
            k: sorted(v)
            for k, v in sorted(by_domain.items(), key=lambda kv: -len(kv[1]))
        },
    }


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument(
        "--config-dir", type=pathlib.Path, default=pathlib.Path("/config")
    )
    parser.add_argument("--log-lines", type=int, default=1500)
    parser.add_argument("--json", action="store_true", dest="as_json")
    args = parser.parse_args(argv)

    manifests = scan_manifests(args.config_dir)
    with_wheel = sum(1 for v in manifests.values() if v)
    repairs = scan_repairs(args.config_dir)
    logs = scan_logs(args.log_lines)
    states = scan_states()

    report = {
        "custom_components": len(manifests),
        "with_faserf_wheel": with_wheel,
        "active_repairs": len(repairs),
        "repairs": [
            {
                "domain": r.get("domain"),
                "issue_id": r.get("issue_id"),
                "severity": r.get("severity"),
            }
            for r in repairs
        ],
        "log_issues": [{"logger": k, "count": c, "sample": s} for k, c, s in logs],
        "states": states,
    }

    if args.as_json:
        print(json.dumps(report, indent=2))
        return 0

    print(
        f"=== Custom Components: {len(manifests)} ({with_wheel} using faserf-ha-templates wheel) ==="
    )
    print(f"=== Active Repairs: {len(repairs)} ===")
    for r in repairs:
        print(f"  - {r['domain']} | {r['issue_id']} | severity={r['severity']}")
    print(
        f"=== Log WARNING/ERROR ({len(logs)} loggers in last {args.log_lines} lines) ==="
    )
    for entry in logs:
        print(f"  [{entry['count']:4d}] {entry['logger']}: {entry['sample']}")
    if "error" in states:
        print(f"=== States: {states['error']} ===")
    else:
        print(
            f"=== States: {states['total']} total | {states['bad_non_stateless']} non-stateless unavailable/unknown ==="
        )
        for dom, items in list(states["by_domain"].items())[:25]:
            print(f"  [{len(items):4d}] {dom}: {', '.join(items[:3])}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
