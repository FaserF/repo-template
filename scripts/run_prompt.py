#!/usr/bin/env python3
"""Interactive & CLI launcher for centralized FaserF v11 prompt playbooks.

Supports:
  - Listing all consolidated playbooks (`--list`)
  - Interactive `/grill-me` terminal pre-intake (target repo from `fleet.yml` / local path,
    owner vs. contributor delivery mode, and concrete goal)
  - Direct interactive execution via Antigravity CLI (`agy --add-dir <repo> -i "<prompt>"`)
  - Printing or exporting a self-contained `/grill-me` prompt (`--print-only` / `--out`)
"""

from __future__ import annotations

import argparse
import shutil
import subprocess
import sys
from dataclasses import dataclass
from pathlib import Path

import yaml

try:
    from scripts.validate_prompts import parse_frontmatter
except ImportError:
    from validate_prompts import parse_frontmatter  # type: ignore[import-not-found,no-redef]

REPO_ROOT = Path(__file__).resolve().parent.parent
__version__ = "12.6.10"


@dataclass(frozen=True)
class Playbook:
    """Loaded prompt playbook metadata and body."""

    playbook_id: str
    title: str
    category: str
    summary: str
    path: Path
    content: str


def load_playbooks(prompts_dir: Path = REPO_ROOT / "prompts") -> list[Playbook]:
    """Discover and parse all playbooks under prompts/<category>/<slug>.md."""
    items: list[Playbook] = []
    for md_path in sorted(prompts_dir.rglob("*.md")):
        if md_path.name == "README.md":
            continue
        raw = md_path.read_text(encoding="utf-8")
        meta, _ = parse_frontmatter(raw)
        if not meta:
            continue
        items.append(
            Playbook(
                playbook_id=str(meta["id"]),
                title=str(meta["title"]),
                category=str(meta["category"]),
                summary=str(meta["summary"]),
                path=md_path,
                content=raw,
            )
        )
    return items


def load_fleet_repos(
    fleet_file: Path = REPO_ROOT / "fleet.yml",
) -> list[dict[str, str]]:
    """Load active managed repositories from fleet.yml."""
    if not fleet_file.is_file():
        return []
    data = yaml.safe_load(fleet_file.read_text(encoding="utf-8")) or {}
    repos = [
        {
            "name": str(entry.get("name", "")),
            "type": str(entry.get("type", "generic")),
            "eco": str(entry.get("eco", "")),
        }
        for entry in data.get("repos", [])
        if isinstance(entry, dict) and entry.get("name")
    ]
    repos.insert(0, {"name": "repo-template", "type": "template-ssot", "eco": "infra"})
    return repos


def resolve_playbook(query: str, playbooks: list[Playbook]) -> Playbook:
    """Match a playbook by 1-based index, exact id, or unique slug suffix."""
    clean = query.strip()
    if clean.isdigit():
        idx = int(clean) - 1
        if 0 <= idx < len(playbooks):
            return playbooks[idx]
    for pb in playbooks:
        if pb.playbook_id == clean:
            return pb
    suffix_matches = [
        pb
        for pb in playbooks
        if pb.playbook_id.endswith(f"/{clean}") or clean in pb.playbook_id
    ]
    if len(suffix_matches) == 1:
        return suffix_matches[0]
    available = ", ".join(pb.playbook_id for pb in playbooks)
    raise ValueError(f"Unknown or ambiguous playbook '{query}'. Available: {available}")


def resolve_repo_target(
    repo_input: str, workspace_parent: Path = REPO_ROOT.parent
) -> tuple[str, Path | None]:
    """Resolve a repository name or filesystem path to (repo_label, local_path_or_None)."""
    raw = repo_input.strip()
    if not raw:
        return ("(ask in Round-1 /grill-me)", None)
    candidate_path = Path(raw).expanduser()
    if candidate_path.is_dir():
        resolved = candidate_path.resolve()
        return (resolved.name, resolved)
    short_name = raw.removeprefix("FaserF/")
    sibling = (workspace_parent / short_name).resolve()
    if sibling.is_dir():
        return (f"FaserF/{short_name}", sibling)
    return (f"FaserF/{short_name}" if "/" not in raw else raw, None)


def build_session_prompt(
    playbook: Playbook,
    *,
    repo_label: str,
    local_repo_path: Path | None,
    actor: str,
    goal: str,
) -> str:
    """Render the interactive /grill-me session prompt wrapping the selected playbook."""
    delivery_rule = (
        "Repository Owner (`FaserF`): implement missing shared capabilities in `FaserF/repo-template` "
        "directly on `main`, and deliver target repo changes cleanly to `main` (unless a PR is requested)."
        if actor == "owner"
        else "Contributor / Non-Owner: implement missing shared capabilities via a focused upstream PR on "
        "`FaserF/repo-template`, and deliver target repo changes via a single-responsibility PR."
    )
    loc_line = (
        f"`{local_repo_path}`"
        if local_repo_path
        else "*(not pre-mounted locally — confirm path/clone in Round 1)*"
    )
    goal_line = (
        goal.strip()
        if goal.strip()
        else "*(not yet specified — ask in Round-1 `/grill-me`)*"
    )
    _, body = parse_frontmatter(playbook.content)

    return (
        f"/grill-me /plan\n\n"
        f"# Active FaserF v11 Playbook Session: `{playbook.playbook_id}`\n\n"
        f"- **Selected Playbook:** {playbook.title} (`{playbook.playbook_id}`)\n"
        f"- **Target Repository:** {repo_label}\n"
        f"- **Local Checkout:** {loc_line}\n"
        f"- **Actor & Upstream Delivery Mode:** {delivery_rule}\n"
        f"- **Initial User Objective:** {goal_line}\n\n"
        f"## Immediate Agent Instructions\n\n"
        f"1. **Run `/grill-me` First:** Before modifying any code, inspect the target repository silently and "
        f"interview the user (via `ask_question` with `(Recommended)` defaults) to confirm any unset Round-1 "
        f"fields above plus the Round-2 architecture choices below.\n"
        f"2. **Template-First (`FaserF/repo-template` SSoT):** Centralize reusable CI workflows, SDKs, tokens, "
        f"UI kits, and helpers in `FaserF/repo-template` (owner -> `main`; anyone else -> PR).\n"
        f"3. **Tooling:** Use local `gh` CLI (`--json`/`--jq`) for GitHub tasks and MCPHub MCP (`$MCPHUB_URL`) "
        f"for external integrations.\n\n---\n\n{body.lstrip()}"
    )


def _interactive_pick(
    playbooks: list[Playbook], fleet_repos: list[dict[str, str]]
) -> tuple[Playbook, str, str, str]:
    print("\n=== FaserF v11 Prompt Playbook Runner (/grill-me) ===")
    for idx, pb in enumerate(playbooks, start=1):
        print(f"  [{idx:2d}] {pb.playbook_id:<44} {pb.title}")
    pb_choice = input("\nSelect playbook [1]: ").strip() or "1"
    playbook = resolve_playbook(pb_choice, playbooks)

    sample_names = ", ".join(r["name"] for r in fleet_repos[:8])
    print(
        f"\nManaged repos ({len(fleet_repos)} in fleet.yml, e.g. {sample_names}, ...)"
    )
    repo_choice = input(
        "Target repo name or path (leave blank to pick inside chat /grill-me): "
    ).strip()
    actor_raw = input(
        "Actor mode — [1] Owner FaserF -> main (Recommended), [2] Contributor -> PR [1]: "
    ).strip()
    actor = "contributor" if actor_raw == "2" else "owner"
    goal = input(
        "Optional short goal/context (Enter to clarify in chat /grill-me): "
    ).strip()
    return playbook, repo_choice, actor, goal


def main(argv: list[str] | None = None) -> int:
    """CLI entrypoint for browsing, rendering, or launching FaserF playbooks."""
    parser = argparse.ArgumentParser(
        description="Run centralized FaserF v11 prompt playbooks."
    )
    parser.add_argument(
        "--list", action="store_true", help="List available playbooks and exit"
    )
    parser.add_argument("--playbook", "-p", help="Playbook ID, slug, or 1-based number")
    parser.add_argument(
        "--repo",
        "-r",
        default="",
        help="Target FaserF repo name or local directory path",
    )
    parser.add_argument(
        "--actor",
        choices=("owner", "contributor"),
        default="owner",
        help="Delivery rule for FaserF/repo-template upstreaming (default: owner)",
    )
    parser.add_argument(
        "--goal", "-g", default="", help="Optional initial goal description"
    )
    parser.add_argument(
        "--launch",
        action="store_true",
        help="Launch interactive agy CLI session directly",
    )
    parser.add_argument(
        "--print-only",
        action="store_true",
        help="Print assembled prompt to stdout without launching",
    )
    parser.add_argument("--out", type=Path, help="Write assembled prompt to file")
    args = parser.parse_args(argv)

    playbooks = load_playbooks()
    if args.list:
        for idx, pb in enumerate(playbooks, start=1):
            print(f"{idx:2d}. {pb.playbook_id} — {pb.title}\n    {pb.summary}")
        return 0

    fleet_repos = load_fleet_repos()
    if args.playbook:
        playbook = resolve_playbook(args.playbook, playbooks)
        repo_input, actor, goal = args.repo, args.actor, args.goal
    elif sys.stdin.isatty() and not args.print_only:
        playbook, repo_input, actor, goal = _interactive_pick(playbooks, fleet_repos)
    else:
        parser.error(
            "--playbook is required in non-interactive or --print-only mode (try --list)"
        )

    repo_label, local_path = resolve_repo_target(repo_input)
    rendered = build_session_prompt(
        playbook,
        repo_label=repo_label,
        local_repo_path=local_path,
        actor=actor,
        goal=goal,
    )

    if args.out:
        args.out.write_text(rendered, encoding="utf-8")
        print(f"Wrote rendered prompt to {args.out}")

    agy_bin = shutil.which("agy")
    should_launch = args.launch
    if (
        not args.print_only
        and not args.launch
        and not args.out
        and agy_bin
        and sys.stdin.isatty()
    ):
        ans = input("\nLaunch interactive `agy` session now? [Y/n]: ").strip().lower()
        should_launch = ans in ("", "y", "yes")

    if should_launch:
        if not agy_bin:
            print(
                "Error: `agy` CLI not found on PATH; re-run with --print-only.",
                file=sys.stderr,
            )
            return 1
        cmd = [agy_bin, "--add-dir", str(REPO_ROOT)]
        if local_path and local_path != REPO_ROOT:
            cmd.extend(["--add-dir", str(local_path)])
        cmd.extend(["--prompt-interactive", rendered])
        cwd = local_path if local_path else REPO_ROOT
        return subprocess.call(cmd, cwd=cwd)

    if not args.out or args.print_only:
        print(rendered)
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
