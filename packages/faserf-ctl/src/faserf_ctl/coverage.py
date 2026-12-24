"""Manifest vs. YAML flow coverage analyzer for faserf-ctl."""

from __future__ import annotations

import json
from dataclasses import dataclass, field
from pathlib import Path
from typing import Any

import yaml

from faserf_ctl.runner import discover_flow_files


@dataclass(slots=True)
class CategoryCoverage:
    """Coverage metrics for one manifest category (routes, settings, or actions)."""

    declared: list[str] = field(default_factory=list)
    covered: list[str] = field(default_factory=list)

    @property
    def uncovered(self) -> list[str]:
        covered_set = set(self.covered)
        return [item for item in self.declared if item not in covered_set]

    @property
    def percent(self) -> float:
        if not self.declared:
            return 100.0
        return round((len(self.covered) / len(self.declared)) * 100.0, 2)

    def to_dict(self) -> dict[str, Any]:
        return {
            "total": len(self.declared),
            "covered": len(self.covered),
            "percent": self.percent,
            "uncovered": self.uncovered,
        }


@dataclass(slots=True)
class CoverageReport:
    """Full manifest coverage breakdown."""

    app_name: str
    platform: str
    routes: CategoryCoverage
    settings: CategoryCoverage
    actions: CategoryCoverage
    flows_scanned: int

    @property
    def overall_percent(self) -> float:
        total = (
            len(self.routes.declared)
            + len(self.settings.declared)
            + len(self.actions.declared)
        )
        if total == 0:
            return 100.0
        hit = (
            len(self.routes.covered)
            + len(self.settings.covered)
            + len(self.actions.covered)
        )
        return round((hit / total) * 100.0, 2)

    def to_dict(self) -> dict[str, Any]:
        return {
            "appName": self.app_name,
            "platform": self.platform,
            "flowsScanned": self.flows_scanned,
            "overallPercent": self.overall_percent,
            "routes": self.routes.to_dict(),
            "settings": self.settings.to_dict(),
            "actions": self.actions.to_dict(),
        }


def evaluate_coverage(manifest_path: Path, flow_inputs: list[Path]) -> CoverageReport:
    """Compare declared manifest entries against YAML E2E flows."""
    manifest = json.loads(manifest_path.read_text(encoding="utf-8"))
    declared_routes = [str(r["id"]) for r in manifest.get("routes", []) if "id" in r]
    declared_settings = [
        str(s["key"]) for s in manifest.get("settings", []) if "key" in s
    ]
    declared_actions = [str(a["id"]) for a in manifest.get("actions", []) if "id" in a]

    seen_routes: set[str] = set()
    seen_settings: set[str] = set()
    seen_actions: set[str] = set()
    flow_files = discover_flow_files(flow_inputs)

    for flow_path in flow_files:
        doc = yaml.safe_load(flow_path.read_text(encoding="utf-8"))
        if not isinstance(doc, dict):
            continue
        for step in doc.get("steps") or []:
            if not isinstance(step, dict):
                continue
            if "navigate" in step:
                nav = step["navigate"]
                route = nav if isinstance(nav, str) else nav.get("route")
                if route:
                    seen_routes.add(str(route).lower())
            if (
                "set" in step
                and isinstance(step["set"], dict)
                and step["set"].get("key")
            ):
                seen_settings.add(str(step["set"]["key"]))
            if "reset" in step:
                rst = step["reset"]
                if isinstance(rst, dict) and rst.get("key"):
                    seen_settings.add(str(rst["key"]))
                elif isinstance(rst, str) and rst:
                    seen_settings.add(rst)
            if "action" in step:
                act = step["action"]
                act_id = act if isinstance(act, str) else act.get("id")
                if act_id:
                    seen_actions.add(str(act_id))

    return CoverageReport(
        app_name=str(manifest.get("appName", "")),
        platform=str(manifest.get("platform", "")),
        routes=CategoryCoverage(
            declared=declared_routes,
            covered=[r for r in declared_routes if r.lower() in seen_routes],
        ),
        settings=CategoryCoverage(
            declared=declared_settings,
            covered=[s for s in declared_settings if s in seen_settings],
        ),
        actions=CategoryCoverage(
            declared=declared_actions,
            covered=[a for a in declared_actions if a in seen_actions],
        ),
        flows_scanned=len(flow_files),
    )


def render_markdown_report(report: CoverageReport) -> str:
    """Format a CoverageReport as concise Markdown for CI step summaries."""
    lines = [
        f"# Control Coverage Report — {report.app_name or 'App'} ({report.platform or 'common'})",
        "",
        f"- **Flows scanned:** {report.flows_scanned}",
        f"- **Overall coverage:** **{report.overall_percent:.2f}%**",
        "",
        "| Category | Covered | Total | Coverage |",
        "| :--- | ---: | ---: | ---: |",
        f"| Routes | {len(report.routes.covered)} | {len(report.routes.declared)} | {report.routes.percent:.2f}% |",
        f"| Settings | {len(report.settings.covered)} | {len(report.settings.declared)} | {report.settings.percent:.2f}% |",
        f"| Actions | {len(report.actions.covered)} | {len(report.actions.declared)} | {report.actions.percent:.2f}% |",
    ]
    for label, cat in (
        ("Uncovered Routes", report.routes),
        ("Uncovered Settings", report.settings),
        ("Uncovered Actions", report.actions),
    ):
        if cat.uncovered:
            lines.extend(["", f"## {label}", ""])
            lines.extend(f"- `{item}`" for item in cat.uncovered)
    return "\n".join(lines) + "\n"
