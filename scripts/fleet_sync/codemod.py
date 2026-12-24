"""v6 codemod for downstream repositories.

Applies idempotent migrations during template sync:
  - ``data-theme`` attribute -> ``data-faserf-theme`` in HTML/TS/JS/CSS/Astro
  - Legacy theme ids ``glass`` -> ``dark`` and ``minimal`` -> ``light`` in theme refs
  - Replaces copied ``frontend/shared/...`` kit imports with ``@faserf/ha-ui`` package
    imports when ``frontend.package_mode: true`` (or ``frontend.mode: package``) is set
  - Rewrites ``frontend/package.json``: drops deps provided by ``@faserf/toolchain``,
    adds ``"@faserf/toolchain": "^6.0.0"``, and bumps all ``@faserf/*`` deps to ``^6.0.0``
  - Replaces ``frontend/vite.panel.config.ts`` with the 3-line ``@faserf/toolchain`` helper
  - Rewrites ``requirements_test.txt`` to the single ``faserf-ha-templates[test]`` wheel
    URL while preserving non-toolchain repo extras
"""

from __future__ import annotations

import json
import re
from pathlib import Path
from typing import Any

from .constants import (
    TEMPLATE_MAJOR,
    TOOLCHAIN_PROVIDED_NPM_DEPS,
    TOOLCHAIN_PROVIDED_PY_TEST_DEPS,
    resolve_template_release,
)
from .models import ChangeEntry, SyncChangeSet

IGNORED_DIRS = frozenset(
    {
        ".git",
        "node_modules",
        "dist",
        "build",
        ".venv",
        ".venv314",
        "__pycache__",
        ".astro",
        "shared",
        ".shared",
    }
)
CODE_SUFFIXES = frozenset(
    {".ts", ".tsx", ".js", ".jsx", ".mjs", ".css", ".astro", ".html"}
)
DEP_SECTIONS = (
    "dependencies",
    "devDependencies",
    "peerDependencies",
    "optionalDependencies",
)

_DATA_THEME_RE = re.compile(r"\bdata-theme\b")
_THEME_GLASS_ATTR_RE = re.compile(r'(data-faserf-theme\s*=\s*["\'])glass(["\'])')
_THEME_MINIMAL_ATTR_RE = re.compile(r'(data-faserf-theme\s*=\s*["\'])minimal(["\'])')
_THEME_ID_MAP_RE = re.compile(
    r"""(["'])(glass|minimal)\1(?=\s*[,\]\)\}]|\s*;\s*|\s*$)"""
)
_FASERF_OLD_RANGE_RE = re.compile(rf"^\^[1-{TEMPLATE_MAJOR - 1}](?:\.\d+){{0,2}}$")
_SHARED_KIT_IMPORT_RE = re.compile(
    r"""(from\s+["'])(?:\.\.?/)+(?:frontend/)?shared/(?:ha-ui/)?(?:ha-panel-shell|index|tokens\.css)(?:\.ts|\.js)?(["'])"""
)
_REQ_NAME_RE = re.compile(r"^\s*([A-Za-z0-9][A-Za-z0-9._-]*)")
_TARGET_FASERF_RANGE = f"^{TEMPLATE_MAJOR}.0.0"


def _iter_source_files(root: Path) -> list[Path]:
    found: list[Path] = []
    for path in root.rglob("*"):
        if not path.is_file() or path.suffix not in CODE_SUFFIXES:
            continue
        if any(part in IGNORED_DIRS for part in path.relative_to(root).parts):
            continue
        found.append(path)
    return found


def _codemod_package_json(
    pkg_path: Path, clone_path: Path, changes: SyncChangeSet
) -> None:
    try:
        data = json.loads(pkg_path.read_text(encoding="utf-8"))
    except (OSError, json.JSONDecodeError):
        return
    if not isinstance(data, dict):
        return

    rel = pkg_path.relative_to(clone_path).as_posix()
    is_frontend_pkg = rel == "frontend/package.json"
    notes: list[str] = []

    if is_frontend_pkg:
        dropped: list[str] = []
        for section in ("dependencies", "devDependencies"):
            deps = data.get(section)
            if not isinstance(deps, dict):
                continue
            for dep_name in list(deps):
                if dep_name in TOOLCHAIN_PROVIDED_NPM_DEPS:
                    del deps[dep_name]
                    dropped.append(dep_name)
        if dropped:
            notes.append("dropped toolchain deps: " + ", ".join(sorted(dropped)))

        dev_deps = data.get("devDependencies")
        if not isinstance(dev_deps, dict):
            dev_deps = {}
            data["devDependencies"] = dev_deps
        current_tc = dev_deps.get("@faserf/toolchain")
        if not isinstance(current_tc, str) or _FASERF_OLD_RANGE_RE.match(
            current_tc.strip()
        ):
            dev_deps["@faserf/toolchain"] = _TARGET_FASERF_RANGE
            notes.append(f"set @faserf/toolchain: {_TARGET_FASERF_RANGE}")

    bumped: list[str] = []
    for section in DEP_SECTIONS:
        deps = data.get(section)
        if not isinstance(deps, dict):
            continue
        for dep_name, spec in list(deps.items()):
            if not dep_name.startswith("@faserf/") or not isinstance(spec, str):
                continue
            if _FASERF_OLD_RANGE_RE.match(spec.strip()):
                deps[dep_name] = _TARGET_FASERF_RANGE
                bumped.append(f"{dep_name}: {spec} -> {_TARGET_FASERF_RANGE}")

    if bumped:
        notes.append("bumped " + ", ".join(bumped))

    if not notes:
        return
    pkg_path.write_text(json.dumps(data, indent=2) + "\n", encoding="utf-8")
    changes.configs.append(
        ChangeEntry(
            name=rel,
            action="updated",
            note="v6 codemod: " + "; ".join(notes),
        )
    )


def _rewrite_source_text(text: str, package_mode: bool) -> tuple[str, list[str]]:
    notes: list[str] = []
    new_text = text

    if _DATA_THEME_RE.search(new_text):
        new_text = _DATA_THEME_RE.sub("data-faserf-theme", new_text)
        notes.append("data-theme -> data-faserf-theme")

    after_glass = _THEME_GLASS_ATTR_RE.sub(r"\1dark\2", new_text)
    after_minimal = _THEME_MINIMAL_ATTR_RE.sub(r"\1light\2", after_glass)
    if after_minimal != new_text:
        new_text = after_minimal
        notes.append("theme ids glass->dark / minimal->light")

    if "faserf-theme" in new_text or "data-faserf-theme" in new_text:
        replaced_ids = _THEME_ID_MAP_RE.sub(
            lambda m: (
                f"{m.group(1)}{'dark' if m.group(2) == 'glass' else 'light'}{m.group(1)}"
            ),
            new_text,
        )
        if replaced_ids != new_text:
            new_text = replaced_ids
            if "theme ids glass->dark / minimal->light" not in notes:
                notes.append("theme ids glass->dark / minimal->light")

    if package_mode:
        replaced_imports = _SHARED_KIT_IMPORT_RE.sub(r"\1@faserf/ha-ui\2", new_text)
        if replaced_imports != new_text:
            new_text = replaced_imports
            notes.append("frontend/shared import -> @faserf/ha-ui")

    return new_text, notes


def _resolve_ha_domain(clone_path: Path, repo_cfg: dict[str, Any]) -> str:
    ha_cfg = repo_cfg.get("ha_integration")
    if isinstance(ha_cfg, dict) and ha_cfg.get("domain"):
        return str(ha_cfg["domain"]).strip()
    cc_dir = clone_path / "custom_components"
    if cc_dir.is_dir():
        for comp in sorted(cc_dir.iterdir()):
            if comp.is_dir() and (comp / "manifest.json").is_file():
                return comp.name
    name = clone_path.name.removeprefix("ha-")
    return name.replace("-", "_")


def sync_vite_panel_config(
    clone_path: Path,
    repo_cfg: dict[str, Any],
    changes: SyncChangeSet,
) -> bool:
    """Replace ``frontend/vite.panel.config.ts`` with the 3-line ``@faserf/toolchain`` config."""
    fe_dir = clone_path / "frontend"
    cfg_path = fe_dir / "vite.panel.config.ts"
    raw_fe = repo_cfg.get("frontend")
    fe: dict[str, Any] = raw_fe if isinstance(raw_fe, dict) else {}
    ha_panel_enabled = bool(
        fe.get("enabled") is True
        and fe.get("mode", "ha-panel") == "ha-panel"
        and (fe_dir / "package.json").is_file()
    )
    if not (cfg_path.is_file() or ha_panel_enabled):
        return False

    domain = _resolve_ha_domain(clone_path, repo_cfg)
    desired = (
        'import { defineHaPanelConfig } from "@faserf/toolchain/vite/ha-panel";\n\n'
        f'export default defineHaPanelConfig({{ domain: "{domain}" }});\n'
    )
    had_file = cfg_path.is_file()
    old_txt = cfg_path.read_text(encoding="utf-8", errors="ignore") if had_file else ""
    if old_txt == desired:
        return False
    cfg_path.parent.mkdir(parents=True, exist_ok=True)
    cfg_path.write_text(desired, encoding="utf-8", newline="\n")
    changes.configs.append(
        ChangeEntry(
            name="frontend/vite.panel.config.ts",
            action="updated" if had_file else "added",
            note=f"Centralized Vite HA panel config via @faserf/toolchain (domain={domain})",
        )
    )
    return True


def codemod_requirements_test(
    clone_path: Path,
    repo_type: str,
    changes: SyncChangeSet,
    template_dir: Path | None = None,
) -> bool:
    """Rewrite ``requirements_test.txt`` to the single ``faserf-ha-templates[test]`` wheel + repo extras."""
    req_path = clone_path / "requirements_test.txt"
    if not req_path.is_file():
        return False

    original = req_path.read_text(encoding="utf-8", errors="ignore")
    kept_lines: list[str] = []
    had_toolchain_dep = False
    for raw_line in original.splitlines():
        stripped = raw_line.strip()
        if not stripped:
            continue
        if stripped.startswith("#"):
            kept_lines.append(raw_line)
            continue
        m = _REQ_NAME_RE.match(stripped)
        if not m:
            kept_lines.append(raw_line)
            continue
        norm = m.group(1).lower().replace("_", "-")
        if norm == "faserf-ha-templates" or norm in TOOLCHAIN_PROVIDED_PY_TEST_DEPS:
            had_toolchain_dep = True
            continue
        kept_lines.append(stripped)

    if repo_type != "ha-integration" and not had_toolchain_dep:
        return False

    release = resolve_template_release(template_dir)
    wheel_line = (
        f"faserf-ha-templates[test] @ "
        f"https://github.com/FaserF/repo-template/releases/download/v{release}/"
        f"faserf_ha_templates-{release}-py3-none-any.whl"
    )
    comments = [line for line in kept_lines if line.strip().startswith("#")]
    extras = [line for line in kept_lines if not line.strip().startswith("#")]
    new_lines = [*comments, wheel_line, *extras]
    new_txt = "\n".join(new_lines) + "\n"
    if new_txt == original:
        return False

    req_path.write_text(new_txt, encoding="utf-8", newline="\n")
    changes.configs.append(
        ChangeEntry(
            name="requirements_test.txt",
            action="updated",
            note=f"v6 codemod: centralized test toolchain via faserf-ha-templates[test] v{release}",
        )
    )
    return True


def update_agent_file_line_limit(clone_path: Path, changes: SyncChangeSet) -> int:
    """Non-destructively update 600-line rules to 500-line universal rules in AGENTS.md/CLAUDE.md."""
    updated = 0
    replacements = (
        (
            r"$\le 600$ lines (ideal target: $< 300$ lines)",
            r"$\le 500$ lines (ideal target: $< 250$ lines)",
        ),
        ("<= 600 lines", "<= 500 lines"),
        ("≤ 600 lines", "≤ 500 lines"),
        ("600-line limit", "500-line limit"),
    )
    for name in ("AGENTS.md", "CLAUDE.md", "GEMINI.md"):
        doc = clone_path / name
        if not doc.is_file():
            continue
        original = doc.read_text(encoding="utf-8", errors="ignore")
        patched = original
        for old, new in replacements:
            patched = patched.replace(old, new)
        if patched != original:
            doc.write_text(patched, encoding="utf-8", newline="\n")
            updated += 1
            changes.configs.append(
                ChangeEntry(
                    name=name,
                    action="updated",
                    note="v7 codemod: updated line-limit guideline from 600 to 500 lines",
                )
            )
    return updated


AGENT_TOOLING_MARKER = "<!-- faserf-agents-tooling-v10 -->"
AGENT_TOOLING_SECTION = f"""
---

{AGENT_TOOLING_MARKER}

## Tooling, MCPHub & Template-First Centralization (`v10`)

* **Local `gh` CLI First:** Always use local `gh` CLI subcommands (`gh pr`, `gh issue`, `gh run`, `gh workflow`, `gh release`, `gh repo`) with `--json` / `--jq` for GitHub operations (`gh api` only when no subcommand exists).
* **MCPHub-First Strategy (Infisical + SSH Fallback):** Prefer MCPHub (`$MCPHUB_URL`, `Authorization: Bearer $MCPHUB_TOKEN`, optional `MCPHUB_USE_INFISICAL=true`) for external services and remote host execution via `scripts/mcphub_remote.py` (smart compaction with `.raw` recovery) whenever it saves tokens or centralizes auth. Keep native SSH (`ssh <alias>`) as fallback if MCPHub is unreachable. Never spawn duplicate local MCP servers or hardcode credentials.
* **Template-First (`FaserF/repo-template` SSoT):** Centralize reusable CI workflows (`reusable-*.yml@v10`), design tokens (`@faserf/tokens@10`), UI kits (`@faserf/*`), SDKs (`faserf-*`), and resilient HTTP clients in [`FaserF/repo-template`](https://github.com/FaserF/repo-template). If a shared capability is missing there, implement it in `FaserF/repo-template` first — **push directly to `main` when acting as repository owner (`FaserF`), or open a focused Pull Request for everyone else** — and run guided `/grill-me` playbooks via `prompts/` (`python3 scripts/run_prompt.py`).
"""

VECTOR_MEMORY_MARKER = "<!-- faserf-vector-memory-v10 -->"
VECTOR_MEMORY_SECTION = f"""
---

{VECTOR_MEMORY_MARKER}

## Vector-First Knowledge Lookup (`faserf-agy-memory`)

* **Use Injected Context First:** When `<VECTOR_MEMORY_CONTEXT>` is injected at Turn 0, reuse its prior solutions, file paths, and lessons learned before broad file scanning.
* **Query Before Blind Exploration:** When starting an unfamiliar or multi-file topic without a high-confidence match, run `agy-vector-query "<topic>"` (see `.agents/skills/vector-memory/SKILL.md`) before reading more than 3 files.
* **Opt-In Learning Only:** Continuous chat upload to pgvector stays strictly opt-in (`AGY_VECTOR_SYNC_ENABLED=true`). Never commit private endpoints or credentials.
"""


def ensure_agent_tooling_and_template_rules(
    clone_path: Path, changes: SyncChangeSet
) -> int:
    """Idempotently ensure AGENTS.md enforces local gh CLI, MCPHub MCP, template-first & vector-first rules."""
    doc = clone_path / "AGENTS.md"
    if not doc.is_file():
        return 0
    original = doc.read_text(encoding="utf-8", errors="ignore")
    patched = original
    notes: list[str] = []
    old_mcp_line = "* **MCPHub MCP for External Integrations:** Route external tool and service calls (Home Assistant, ADB, Playwright, docs, search, external APIs) exclusively through MCPHub (`$MCPHUB_URL` with `Authorization: Bearer $MCPHUB_TOKEN`). Do not spawn duplicate local MCP servers or hardcode credentials."
    new_mcp_line = "* **MCPHub-First Strategy (Infisical + SSH Fallback):** Prefer MCPHub (`$MCPHUB_URL`, `Authorization: Bearer $MCPHUB_TOKEN`, optional `MCPHUB_USE_INFISICAL=true`) for external services and remote host execution via `scripts/mcphub_remote.py` (smart compaction with `.raw` recovery) whenever it saves tokens or centralizes auth. Keep native SSH (`ssh <alias>`) as fallback if MCPHub is unreachable. Never spawn duplicate local MCP servers or hardcode credentials."
    if AGENT_TOOLING_MARKER not in patched:
        if len(patched.splitlines()) + len(AGENT_TOOLING_SECTION.splitlines()) <= 500:
            patched = patched.rstrip() + "\n" + AGENT_TOOLING_SECTION.lstrip("\n")
            notes.append(
                "added local gh CLI, MCPHub-first SSH, and repo-template centralization rules"
            )
    elif old_mcp_line in patched:
        patched = patched.replace(old_mcp_line, new_mcp_line)
        notes.append(
            "upgraded MCPHub rule to MCPHub-first SSH + Infisical + native SSH fallback"
        )
    if VECTOR_MEMORY_MARKER not in patched:
        if len(patched.splitlines()) + len(VECTOR_MEMORY_SECTION.splitlines()) <= 500:
            patched = patched.rstrip() + "\n" + VECTOR_MEMORY_SECTION.lstrip("\n")
            notes.append("added vector-first lookup rule")
    if patched == original:
        return 0
    doc.write_text(patched, encoding="utf-8", newline="\n")
    changes.configs.append(
        ChangeEntry(
            name="AGENTS.md",
            action="updated",
            note="v10 codemod: " + "; ".join(notes),
        )
    )
    return 1


def ensure_agx_offload_rule(clone_path: Path, changes: SyncChangeSet) -> int:
    """Idempotently append the optional AGX Offload & Routing Policy section to AGENTS.md."""
    marker = "<!-- faserf-agx-offload-v1 -->"
    doc = clone_path / "AGENTS.md"
    if not doc.is_file():
        return 0
    original = doc.read_text(encoding="utf-8", errors="ignore")
    if marker in original:
        return 0
    section = '\n---\n\n<!-- faserf-agx-offload-v1 -->\n\n## AGX Offload & Routing Policy (Optional Gemini Web Pool)\n\nWhen an `agx` MCP server is available (separate Gemini Web Agent quota), offload only when reasoning or research effort clearly exceeds handoff overhead:\n\n* **Delegate to `agx` (via a lightweight `flash_lite`/`flash` subagent calling `agx_task_start` + `agx_task_status`):**\n  * Deep web/documentation research, API comparisons, and best-practice lookups.\n  * Architecture design, data models, refactoring strategies, trade-off analyses, and multi-step plans before editing.\n  * Second-opinion reviews for complex bugs, security concerns, or performance bottlenecks (compact text context only).\n* **Execute directly locally (never offload to `agx`):**\n  * File/code edits, multi-file refactors, shell commands, builds, tests, linters, and tight edit-test loops.\n  * Short or trivial questions (~150 words or fewer) and simple syntax/logic fixes.\n* **Efficiency & Approval Gate:**\n  * Pass only minimal relevant snippets or errors — never dump a full repository.\n  * Never poll `agx_task_status` in the main conversation context; consume condensed results instead of echoing them verbatim.\n  * If `agx_task_status` returns `needs_approval` or `needs_input`, pause, summarize the question/risk, and obtain explicit user approval before calling `agx_task_reply(user_confirmed=True)`.\n'
    doc.write_text(original.rstrip() + "\n" + section, encoding="utf-8", newline="\n")
    changes.configs.append(
        ChangeEntry(
            name="AGENTS.md",
            action="updated",
            note="v10 codemod: added AGX Offload & Routing Policy section",
        )
    )
    return 1


def apply_v6_codemod(
    clone_path: Path,
    repo_type: str,
    repo_cfg: dict[str, Any],
    changes: SyncChangeSet,
    template_dir: Path | None = None,
) -> int:
    """Run v6 codemods across a cloned repo. Returns count of modified files."""
    raw_fe = repo_cfg.get("frontend")
    fe: dict[str, Any] = raw_fe if isinstance(raw_fe, dict) else {}
    package_mode = bool(fe.get("package_mode") is True or fe.get("mode") == "package")

    modified = 0
    for pkg in sorted(clone_path.rglob("package.json")):
        if any(part in IGNORED_DIRS for part in pkg.relative_to(clone_path).parts):
            continue
        before = len(changes.configs)
        _codemod_package_json(pkg, clone_path, changes)
        if len(changes.configs) > before:
            modified += 1

    for src in _iter_source_files(clone_path):
        try:
            text = src.read_text(encoding="utf-8")
        except (OSError, UnicodeDecodeError):
            continue
        new_text, notes = _rewrite_source_text(text, package_mode=package_mode)
        if new_text == text:
            continue
        src.write_text(new_text, encoding="utf-8")
        modified += 1
        rel = src.relative_to(clone_path).as_posix()
        changes.configs.append(
            ChangeEntry(
                name=rel,
                action="updated",
                note="v6 codemod: " + ", ".join(notes),
            )
        )

    if sync_vite_panel_config(clone_path, repo_cfg, changes):
        modified += 1
    if codemod_requirements_test(
        clone_path, repo_type, changes, template_dir=template_dir
    ):
        modified += 1
    modified += update_agent_file_line_limit(clone_path, changes)
    modified += ensure_agx_offload_rule(clone_path, changes)
    modified += ensure_agent_tooling_and_template_rules(clone_path, changes)

    return modified


def apply_v5_frontend_codemod(
    clone_path: Path,
    repo_cfg: dict[str, Any],
    changes: SyncChangeSet,
) -> int:
    """Backward-compatible wrapper invoking the v6 frontend codemod."""
    return apply_v6_codemod(
        clone_path,
        repo_type=changes.repo_type,
        repo_cfg=repo_cfg,
        changes=changes,
    )
