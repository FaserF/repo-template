"""Dynamic PR title/body builders for fleet template sync PRs."""

from __future__ import annotations

from .constants import TEMPLATE_REPO, TEMPLATE_VERSION
from .models import SyncChangeSet


def _render_collapsible_section(
    heading: str,
    summary_label: str,
    body_lines: list[str],
    *,
    collapse_threshold: int = 12,
    item_count: int = 0,
) -> list[str]:
    if item_count > collapse_threshold:
        return [
            f"### {heading}",
            "",
            f"<details><summary>{summary_label}</summary>",
            "",
            *body_lines,
            "",
            "</details>",
            "",
        ]
    return [f"### {heading}", "", *body_lines, ""]


def build_dynamic_pr_summary(changes: SyncChangeSet) -> tuple[str, str]:
    """Generate a tailored, deterministic PR title and body (anti-spam, in-place updates)."""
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
        f"<!-- faserf-template-sync:{TEMPLATE_VERSION} -->",
        "## 🤖 Dynamic Fleet Template Sync",
        "",
        f"Synchronized `{changes.repo_full_name}` (`{changes.repo_type}`) with [`{TEMPLATE_REPO}`](https://github.com/{TEMPLATE_REPO}) (`@{TEMPLATE_VERSION}`).",
        "",
        "| Category | Changes |",
        "| --- | ---: |",
        f"| Workflows | {len(dedup_workflows)} |",
        f"| Scripts | {len(dedup_scripts)} |",
        f"| Configs / Templates | {len(dedup_configs)} |",
        "",
    ]

    if dedup_workflows:
        wf_lines = [
            "| Workflow | Action | Previous | Target | Notes |",
            "|---|---|---|---|---|",
            *[
                f"| `{item.name}` | {item.action} | `{item.old_ver}` | `{item.new_ver}` | {item.note or '—'} |"
                for item in dedup_workflows
            ],
        ]
        lines.extend(
            _render_collapsible_section(
                "🔄 Workflows",
                f"Show {len(dedup_workflows)} workflow change(s)",
                wf_lines,
                item_count=len(dedup_workflows),
            )
        )

    if dedup_scripts:
        sc_lines = [
            "| Script | Action | Previous | New Version | Notes |",
            "|---|---|---|---|---|",
            *[
                f"| `{item.name}` | {item.action} | `{item.old_ver}` | `{item.new_ver}` | {item.note or '—'} |"
                for item in dedup_scripts
            ],
        ]
        lines.extend(
            _render_collapsible_section(
                "🧩 Template Scripts",
                f"Show {len(dedup_scripts)} script change(s)",
                sc_lines,
                item_count=len(dedup_scripts),
            )
        )

    if dedup_configs:
        cfg_lines = []
        for item in dedup_configs:
            ver_info = (
                f" (`{item.old_ver}` → `{item.new_ver}`)"
                if item.old_ver != "—" or item.new_ver != "—"
                else ""
            )
            note_info = f" — {item.note}" if item.note else ""
            cfg_lines.append(
                f"- **{item.action.capitalize()}** `{item.name}`{ver_info}{note_info}"
            )
        lines.extend(
            _render_collapsible_section(
                "⚙️ Configuration & Community Templates",
                f"Show {len(dedup_configs)} config/template change(s)",
                cfg_lines,
                item_count=len(dedup_configs),
            )
        )

    lines.extend(
        [
            "### 🎛️ Controls",
            "",
            "<!-- rebase-check -->- [ ] If you want to rebase/retry this PR, check this box",
            "<!-- auto-merge-check -->- [ ] Enable auto-merge (squash) when required checks pass",
            "<!-- close-ignore-check -->- [ ] Close and skip this sync until the next template version",
            "",
            "---",
            "",
            f"> *Managed in-place by [faserf-hermes-agent[bot]](https://github.com/apps/faserf-hermes-agent) via `fleet_template_sync.py` ([Release `{TEMPLATE_VERSION}`](https://github.com/{TEMPLATE_REPO}/releases/tag/{TEMPLATE_VERSION})). "
            "No duplicate PRs or spam comments. Commands: `@faserf-hermes-agent review` · `@faserf-hermes-agent resolve`.*",
        ]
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
