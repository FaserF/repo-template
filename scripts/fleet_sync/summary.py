"""Dynamic PR title/body builders for fleet template sync PRs."""

from __future__ import annotations

from .constants import TEMPLATE_REPO, TEMPLATE_VERSION
from .models import SyncChangeSet


def build_dynamic_pr_summary(changes: SyncChangeSet) -> tuple[str, str]:
    """Generate a tailored PR title and body describing exact file and version diffs."""
    # Deduplicate entries by path/name so repeated sync passes never list the same file twice.
    dedup_workflows = list({item.name: item for item in changes.workflows}.values())
    dedup_scripts = list({item.name: item for item in changes.scripts}.values())
    dedup_configs = list({item.name: item for item in changes.configs}.values())

    parts: list[str] = []
    if dedup_workflows:
        parts.append(f"{len(dedup_workflows)} workflow(s)")
    if dedup_scripts:
        parts.append(f"{len(dedup_scripts)} script(s)")
    if dedup_configs:
        parts.append(f"{len(dedup_configs)} config/template(s)")
    scope = ", ".join(parts) if parts else "baseline alignment"
    title = f"chore(ci): sync repo-template ({scope})"

    lines: list[str] = [
        "## 🤖 Dynamic Fleet Template Sync",
        "",
        f"Synchronized `{changes.repo_full_name}` (`{changes.repo_type}`) with [`{TEMPLATE_REPO}`](https://github.com/{TEMPLATE_REPO}) (`@{TEMPLATE_VERSION}`).",
        "",
    ]

    if dedup_workflows:
        lines.extend(
            [
                "### 🔄 Workflows",
                "",
                "| Workflow | Action | Previous | Target | Notes |",
                "|---|---|---|---|---|",
            ]
        )
        for item in dedup_workflows:
            lines.append(
                f"| `{item.name}` | {item.action} | `{item.old_ver}` | `{item.new_ver}` | {item.note or '—'} |"
            )
        lines.append("")

    if dedup_scripts:
        lines.extend(
            [
                "### 🧩 Template Scripts",
                "",
                "| Script | Action | Previous | New Version | Notes |",
                "|---|---|---|---|---|",
            ]
        )
        for item in dedup_scripts:
            lines.append(
                f"| `{item.name}` | {item.action} | `{item.old_ver}` | `{item.new_ver}` | {item.note or '—'} |"
            )
        lines.append("")

    if dedup_configs:
        lines.extend(["### ⚙️ Configuration & Community Templates", ""])
        for item in dedup_configs:
            ver_info = (
                f" (`{item.old_ver}` → `{item.new_ver}`)"
                if item.old_ver != "—" or item.new_ver != "—"
                else ""
            )
            note_info = f" — {item.note}" if item.note else ""
            lines.append(
                f"- **{item.action.capitalize()}** `{item.name}`{ver_info}{note_info}"
            )
        lines.append("")

    lines.append(
        "> *Generated autonomously by [faserf-hermes-agent[bot]](https://github.com/apps/faserf-hermes-agent) via `fleet_template_sync.py`.*"
    )
    return title, "\n".join(lines) + "\n"


def build_markdown_diff_pr_body(
    *,
    heading: str,
    summary_line: str,
    table_headers: list[str],
    rows: list[list[str]],
    footer_source: str = "repo-template",
) -> str:
    """Build a standardized Renovate-style Markdown table PR body authored by faserf-hermes-agent[bot]."""
    lines: list[str] = [f"## {heading}", "", summary_line, ""]
    if rows:
        lines.append("| " + " | ".join(table_headers) + " |")
        lines.append("|" + "|".join("---" for _ in table_headers) + "|")
        for row in rows:
            lines.append("| " + " | ".join(str(cell) for cell in row) + " |")
        lines.append("")
    lines.append(
        f"> *Generated autonomously by [faserf-hermes-agent[bot]](https://github.com/apps/faserf-hermes-agent) via `{footer_source}`.*"
    )
    return "\n".join(lines) + "\n"
