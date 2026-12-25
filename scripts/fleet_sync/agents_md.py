"""Archetype-aware lean AGENTS.md generator & legacy agent file consolidator."""

from __future__ import annotations

import logging
from pathlib import Path
from typing import Any

from .models import ChangeEntry, SyncChangeSet

log = logging.getLogger("fleet_template_sync")

LEGACY_DUPLICATE_FILES: tuple[str, ...] = (
    "GEMINI.md",
    "GEMINI.MD",
    "CLAUDE.md",
    "CLAUDE.MD",
    ".cursorrules",
)


def _repo_section(repo_full_name: str, repo_type: str) -> tuple[str, list[str]]:
    name = repo_full_name.split("/", 1)[-1]
    low = name.lower()

    if low == "wiki-docs":
        return (
            "Private Docs & Wiki.js v3 SSoT",
            [
                "Bidirectional sync with Wiki.js v3 (PostgreSQL 18) via `scripts/wikijs_bidirectional_sync.py`.",
                "Layout: `docs/` (migrated docs), `personal/` (infra, Hermes, Paseo), `architecture/`, `catalog/`, `assets/diagrams/`.",
                "Keep secrets in Infisical; never duplicate generic coding rules already loaded by `faserf-agy-suite`.",
            ],
        )
    if low == "smarthome-launcher":
        return (
            "Android TV & Phone Launcher (Successor to archived `FaserF/Jarvis`)",
            [
                "Modules: `feature/hermes-jarvis`, `feature/media-hub-ecosystem`, `feature/ha-mqtt-bridge`, `feature/launcher-ux`, `core/faserf-common`.",
                "Consume centralized Android AARs from `FaserF/repo-template`; store private/infra docs in `FaserF/wiki-docs`.",
                "Offload Gradle builds to `dell` via `/fswarm` or `/delegate`; test APKs via MCPHub ADB on the virtual Android testbed.",
                "Verify privacy with `python3 scripts/check-privacy.py` before pushing.",
            ],
        )
    if low == "hermes-plugins":
        return (
            "Hermes Plugins Collection",
            [
                "Maintains `omnidesk`, `openwiki-hub`, `jarvis-fleet`, and `windows-automation` plugins.",
                "Delegate multi-file tests to `dell` via `/fswarm` and runtime checks to `oracle` via `/ssh-remote`.",
            ],
        )
    if repo_type == "ha-integration":
        return (
            "Home Assistant Integration (2026.12+)",
            [
                "`manifest.json`: include valid `categories` (1-3 slugs) and `connectivity` slugs (omit both for entity/system types).",
                "`hacs.json`: require `\"homeassistant\": \"2026.12.0\"` when using 2026.12+ APIs.",
                "Use `UpdateFailedUnreachable` only for network/timeout errors; keep `UpdateFailed` for unexpected/parse/rate-limit errors and `ConfigEntryAuthFailed` for auth.",
                "Define `ISSUE_KEYS_TO_REDACT` in `diagnostics.py` for sensitive repair issue placeholders. Wrap GitHub-only README sections in `<!-- ha-marketplace:exclude-start -->` / `<!-- ha-marketplace:exclude-end -->`.",
                "Use `/fswarm` or `/delegate` to run live `/config` and Supervisor checks on the `ha` node; verify with `ruff check` and `pytest`.",
            ],
        )
    if repo_type == "ha-addon":
        return (
            "Home Assistant Add-on / App",
            [
                "Prefer `X-Forwarded-Prefix` with `X-Ingress-Path` fallback (`X-Ingress-Path` removed in 2027.12).",
                "Validate `config.yaml`, EN/DE `translations/`, `Dockerfile` / `Dockerfile-standalone`, `bash -n` on entrypoints, and `ruff`/`pytest` on Python backends.",
                "Trigger releases via `gh workflow run orchestrator-release.yaml -f App=<slug> -f version=patch`.",
                "Offload heavy Docker builds to `dell` via `/fswarm`; inspect live HA add-on state via `ha` node.",
            ],
        )
    if repo_type == "ha-config":
        return (
            "Home Assistant Configuration",
            [
                "Validate YAML/Jinja changes via `ha-config-test.yml` and live checks on the `ha` node via MCPHub / `/ssh-remote`.",
                "Never commit raw secrets, tokens, or personal credentials (use `secrets.yaml` / Infisical).",
            ],
        )
    if repo_type == "jellyfin-plugin":
        return (
            "Jellyfin Plugin (.NET)",
            [
                "Build locally with `./build-local.ps1` (synced from `FaserF/repo-template`); preserve Jellyfin ABI compatibility.",
                "Run `dotnet test` (when present) and keep `nuget.config` / `global.json` aligned with template SSoT.",
            ],
        )
    if repo_type == "flutter":
        return (
            "Flutter App",
            [
                "Use `@faserf/tokens` Dart design tokens synced from `FaserF/repo-template`.",
                "Verify with `flutter analyze` and `flutter test` before pushing.",
            ],
        )
    if repo_type == "go":
        return (
            "Go Service",
            [
                "Target Go 1.25-1.27. Verify with `golangci-lint run` and `go test -race ./...`.",
                "Offload large container/race builds to `dell` via `/fswarm`.",
            ],
        )
    if repo_type == "web":
        return (
            "Web / Frontend Repository",
            [
                "Use `@faserf/tokens@11` and `@faserf/ui-core` from `FaserF/repo-template`.",
                "Verify with `npm run build`, `eslint`, `npm test`, and Playwright visual checks for UI changes.",
            ],
        )
    return (
        "Python / Repository Verification",
        [
            "Target Python 3.14/3.15, Node.js 24/26, `@v11` reusable workflows, and `faserf-ha-templates` / `faserf-addon-sdk` / `faserf-ai-core` / `faserf-update-core` / `faserf-ctl` when applicable.",
            "Verify with `ruff check`, `mypy`/`pyright`, and `pytest` before pushing.",
        ],
    )


def render_agents_md(repo_full_name: str, repo_type: str, repo_cfg: dict[str, Any] | None = None) -> str:
    """Render a lean, privacy-safe, repo-tailored AGENTS.md referencing faserf-agy-suite."""
    _ = repo_cfg
    title, bullets = _repo_section(repo_full_name, repo_type)
    is_private_docs = repo_full_name.lower().endswith("/wiki-docs")
    privacy_line = (
        "- Private repo: keep internal topology here and secrets strictly in Infisical."
        if is_private_docs
        else "- Public repo: never commit private domains, Tailscale IPs, user-home paths, or secrets."
    )
    bullet_text = "\n".join(f"- {b}" for b in bullets)
    return (
        f"# AGENTS.md — `{repo_full_name}`\n\n"
        "> Generic engineering, Git safety, exception hygiene, UTF-8, `<= 500` line limits, Late-2026 toolchain standards,\n"
        "> and bot identity (`faserf-hermes-agent[bot]`) live centrally in **[`faserf-agy-suite`](https://faserf.github.io/repo-template/docs/agy-suite/)**\n"
        "> (installed from `FaserF/repo-template/packages/faserf-agy-suite`). Do not duplicate them here.\n\n"
        "## 0. Output & Communication Contract\n\n"
        "- Always reply in **English** (even if prompted in another language). Keep code/commits/PRs/logs English; preserve intentional i18n files.\n"
        "- Keep responses **short, dense, and fluff-free** (no greetings, pleasantries, or recaps).\n"
        "- **No `walkthrough.md` / walkthrough artifacts** unless explicitly requested; keep completion summaries brief in chat.\n"
        "- **AI-read-optimized output:** Prefer compact bullets/KV, `path:line` refs, and exact commands/exit codes to save continuation tokens.\n"
        "- **No redundant plan gates:** Ask remaining open questions once via `/grill-me` (`ask_question`), then execute immediately without a separate plan-approval pause.\n\n"
        "## 1. Use `faserf-agy-suite` Features\n\n"
        "- **Parallel / Hybrid Work & Audits (Token-Saving):** Always use `/swarm-review` (7+2 pillar audit, fix, CI/coverage & final-reviewer swarm) and `/fswarm` (native AGY `swarm` + OmniRoute, Paseo, Hermes & A2A; auto Zero-Host-Token DAG below 15% quota) whenever it meaningfully saves tokens or parallelizes non-trivial multi-module work.\n"
        "- **Offloading & Delegation:** `/fleet` & `/delegate` (node routing), `/omniroute` (`auto/fast` log/doc triage), `/paseo` (async repo edits), `/ssh-remote` (unified SSH).\n"
        "- **Knowledge & Preflight:** `/vector-memory` (recall prior solutions), `/prompt-playbooks` (interactive `/grill-me` flows), `/repo-template-preflight` (pre-push checks).\n"
        "- **Context Providers:** `@suite`, `@fswarm`, `@fleet`, `@memory`, `@ssh`, `@omniroute` · **Settings UI:** `/suite-settings` · **Quota Fallback:** `/relay`.\n"
        "- **MCPHub & `gh` CLI:** Route external MCP tools via MCPHub (`$smart`); use high-level `gh` subcommands (`gh pr`, `gh run`, `gh issue`).\n"
        "- **Template SSoT (`v11`):** Reusable workflows `reusable-*.yml@v11`, design tokens `@faserf/tokens@11`, and `faserf-agy-suite` plugin.\n"
        f"{privacy_line}\n\n"
        f"## 2. {title}\n\n"
        f"{bullet_text}\n\n"
        "## 3. Fix & Push Plugin Bugs Upstream\n\n"
        "- If you discover a bug, missing helper, or stale rule in `faserf-agy-suite` or `FaserF/repo-template`, **fix it upstream** in\n"
        "  `FaserF/repo-template/packages/faserf-agy-suite`, verify with `pytest packages/faserf-agy-suite/tests` and\n"
        "  `node packages/faserf-agy-suite/scripts/build-suite-ui.mjs --check`, and push to `main` (owner) or open a focused PR.\n"
        "- Automated agent identity: [Hermes Agent GitHub App](https://github.com/apps/faserf-hermes-agent).\n"
    )


def _rename_uppercase_agents_md(clone_path: Path, changes: SyncChangeSet) -> None:
    """Case-exact rename AGENTS.MD -> AGENTS.md without overwriting an existing AGENTS.md."""
    exact = [p for p in clone_path.iterdir() if p.is_file() and p.name.lower() == "agents.md"]
    has_canonical = any(p.name == "AGENTS.md" for p in exact)
    for p in exact:
        if p.name != "AGENTS.md":
            if has_canonical:
                p.unlink()
                changes.configs.append(
                    ChangeEntry(name=p.name, action="removed", note="Removed duplicate case variant alongside AGENTS.md")
                )
            else:
                tmp = clone_path / ".AGENTS.case-tmp.md"
                p.rename(tmp)
                tmp.rename(clone_path / "AGENTS.md")
                has_canonical = True
                changes.configs.append(
                    ChangeEntry(name=f"{p.name} -> AGENTS.md", action="updated", note="Normalized filename case")
                )


def sync_agents_md(
    clone_path: Path,
    repo_full_name: str,
    repo_type: str,
    repo_cfg: dict[str, Any] | None,
    changes: SyncChangeSet,
) -> None:
    """Write unified lean AGENTS.md and remove legacy duplicate agent instruction files."""
    if repo_full_name.lower() == "faserf/repo-template":
        return
    _rename_uppercase_agents_md(clone_path, changes)
    target = clone_path / "AGENTS.md"
    new_txt = render_agents_md(repo_full_name, repo_type, repo_cfg)
    had = target.is_file()
    old_txt = target.read_text(encoding="utf-8", errors="ignore") if had else ""
    if old_txt != new_txt:
        target.write_text(new_txt, encoding="utf-8", newline="\n")
        changes.configs.append(
            ChangeEntry(
                name="AGENTS.md",
                action="updated" if had else "added",
                note="Unified lean AGENTS.md referencing faserf-agy-suite",
            )
        )

    for legacy in LEGACY_DUPLICATE_FILES:
        lp = clone_path / legacy
        # On case-insensitive FS avoid deleting AGENTS.md; check exact name.
        if lp.is_file() and lp.name == legacy:
            lp.unlink()
            changes.configs.append(
                ChangeEntry(name=legacy, action="removed", note="Consolidated into AGENTS.md")
            )

    dup_vec = clone_path / ".agents" / "skills" / "vector-memory"
    if dup_vec.is_dir():
        import shutil

        shutil.rmtree(dup_vec)
        changes.configs.append(
            ChangeEntry(
                name=".agents/skills/vector-memory",
                action="removed",
                note="Centralized in faserf-agy-suite plugin",
            )
        )
