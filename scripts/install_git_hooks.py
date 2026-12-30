#!/usr/bin/env python3
"""Install managed git pre-commit, commit-msg, and pre-push hooks for @FaserF repositories."""

from __future__ import annotations

import argparse
import json
import os
import stat
import sys
from pathlib import Path

__version__ = "12.6.10"

MARKER = "# managed-by: faserf-repo-template"

_RESOLVE_SNIPPET = r"""REPO_ROOT="$(git rev-parse --show-toplevel)"
find_script() {
  local name="$1"
  for base in \
    "${FASERF_TEMPLATE_ROOT:-}/scripts" \
    "$REPO_ROOT/../repo-template/scripts" \
    "${HOME}/GitHub/repo-template/scripts" \
    "${HOME}/.gemini/config/plugins/faserf-agy-suite/scripts/gates" \
    "$REPO_ROOT/scripts"
  do
    if [ -n "$base" ] && [ -f "$base/$name" ]; then
      printf '%s\n' "$base/$name"
      return 0
    fi
  done
  return 1
}
"""

PRE_COMMIT_HOOK = f"""#!/usr/bin/env bash
{MARKER}
set -euo pipefail
{_RESOLVE_SNIPPET}
if PF="$(find_script preflight_gate.py)"; then
  python3 "$PF" --repo-root "$REPO_ROOT" --tier pre-commit --staged --write-stamp
else
  echo "[faserf-hook] preflight_gate.py not found; skipping pre-commit gate." >&2
fi
"""

COMMIT_MSG_HOOK = f"""#!/usr/bin/env bash
{MARKER}
set -euo pipefail
MSG_FILE="${{1:-}}"
[ -n "$MSG_FILE" ] && [ -f "$MSG_FILE" ] || exit 0
[ "${{FASERF_SKIP_PREFLIGHT:-0}}" = "1" ] && exit 0
GIT_DIR="$(git rev-parse --git-dir)"
STAMP_FILE="$GIT_DIR/faserf-preflight-tree"
[ -f "$STAMP_FILE" ] || exit 0
STAMP_SHA="$(tr -d '[:space:]' < "$STAMP_FILE")"
rm -f "$STAMP_FILE"
TREE_SHA="$(git write-tree 2>/dev/null | cut -c1-12 || true)"
[ -n "$STAMP_SHA" ] && [ "$STAMP_SHA" = "$TREE_SHA" ] || exit 0
git interpret-trailers --in-place --if-exists addIfDifferent \\
  --trailer "Preflight-Gate: pass ($STAMP_SHA)" "$MSG_FILE"
"""

PRE_PUSH_HOOK = f"""#!/usr/bin/env bash
{MARKER}
set -euo pipefail
{_RESOLVE_SNIPPET}
STDIN_DATA="$(cat || true)"
if PF="$(find_script preflight_gate.py)"; then
  printf '%s' "$STDIN_DATA" | python3 "$PF" --repo-root "$REPO_ROOT" --tier pre-push --stdin
fi
if CG="$(find_script prepush_compile_gate.py)"; then
  printf '%s' "$STDIN_DATA" | python3 "$CG" --repo-root "$REPO_ROOT" --stdin
else
  echo "[faserf-hook] prepush_compile_gate.py not found; skipping pre-push compile gate." >&2
fi
"""

HOOKS = {
    "pre-commit": PRE_COMMIT_HOOK,
    "commit-msg": COMMIT_MSG_HOOK,
    "pre-push": PRE_PUSH_HOOK,
}


def _git_hooks_dir(repo_root: Path) -> Path:
    git_dir = repo_root / ".git"
    if git_dir.is_file():
        text = git_dir.read_text(encoding="utf-8", errors="replace").strip()
        if text.startswith("gitdir:"):
            target = (repo_root / text.split(":", 1)[1].strip()).resolve()
            common = target / "commondir"
            if common.is_file():
                target = (target / common.read_text(encoding="utf-8").strip()).resolve()
            return target / "hooks"
    return git_dir / "hooks"


def hooks_status(repo_root: Path) -> dict[str, object]:
    resolved = repo_root.resolve()
    hooks_dir = _git_hooks_dir(resolved)
    status: dict[str, str] = {}
    for name in HOOKS:
        hp = hooks_dir / name
        if not hp.is_file():
            status[name] = "missing"
            continue
        text = hp.read_text(encoding="utf-8", errors="replace")
        if MARKER in text:
            status[name] = "managed" if os.access(hp, os.X_OK) else "managed-not-exec"
        else:
            status[name] = "unmanaged"
    return {"repo": str(resolved), "hooks_dir": str(hooks_dir), "hooks": status}


def install_hooks(repo_root: Path, *, force: bool = False) -> dict[str, object]:
    resolved = repo_root.resolve()
    hooks_dir = _git_hooks_dir(resolved)
    if not hooks_dir.parent.exists():
        return {"ok": False, "error": f"Not a git repository: {resolved}"}
    hooks_dir.mkdir(parents=True, exist_ok=True)
    results: dict[str, str] = {}
    for name, body in HOOKS.items():
        hp = hooks_dir / name
        if hp.is_file():
            existing = hp.read_text(encoding="utf-8", errors="replace")
            if MARKER not in existing and not force:
                results[name] = "skipped-unmanaged"
                continue
        hp.write_text(body, encoding="utf-8")
        hp.chmod(hp.stat().st_mode | stat.S_IXUSR | stat.S_IXGRP | stat.S_IXOTH)
        results[name] = "installed"
    return {"ok": True, "hooks_dir": str(hooks_dir), "results": results}


def uninstall_hooks(repo_root: Path) -> dict[str, object]:
    hooks_dir = _git_hooks_dir(repo_root.resolve())
    results: dict[str, str] = {}
    for name in HOOKS:
        hp = hooks_dir / name
        if not hp.is_file():
            results[name] = "missing"
            continue
        if MARKER in hp.read_text(encoding="utf-8", errors="replace"):
            hp.unlink()
            results[name] = "removed"
        else:
            results[name] = "skipped-unmanaged"
    return {"ok": True, "hooks_dir": str(hooks_dir), "results": results}


def _discover_active_local_repos(workspace_root: Path, fleet_yml: Path) -> list[Path]:
    """Return active local git repos matching fleet.yml (+ repo-template + aliases)."""
    allowed: set[str] = {"repo-template"}
    aliases: dict[str, str] = {}
    if fleet_yml.is_file():
        try:
            import yaml  # type: ignore[import-untyped]

            raw = yaml.safe_load(fleet_yml.read_text(encoding="utf-8")) or {}
            if isinstance(raw, dict):
                ignored = {
                    (x.get("name", "") if isinstance(x, dict) else str(x)).lower()
                    for x in (raw.get("ignored") or [])
                }
                for entry in raw.get("repos") or []:
                    if isinstance(entry, dict):
                        name = str(entry.get("name") or "")
                        if name and name.lower() not in ignored:
                            allowed.add(name.lower())
                            for leg in entry.get("legacy_names") or []:
                                allowed.add(str(leg).lower())
                                aliases[str(leg).lower()] = name
        except (OSError, ValueError) as exc:
            print(
                f"[faserf-hook] Warning: failed to parse {fleet_yml}: {exc}",
                file=sys.stderr,
            )
    repos: list[Path] = []
    if not workspace_root.is_dir():
        return repos
    for child in sorted(workspace_root.iterdir()):
        if not child.is_dir() or not (child / ".git").exists():
            continue
        if child.name.lower() in allowed or len(allowed) == 1:
            repos.append(child)
    return repos


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description="Install managed FaserF git hooks.")
    parser.add_argument("--repo-root", default=".")
    parser.add_argument("--force", action="store_true")
    parser.add_argument("--status", action="store_true")
    parser.add_argument("--uninstall", action="store_true")
    parser.add_argument(
        "--all-local",
        action="store_true",
        help="Target all active fleet repos under workspace root.",
    )
    parser.add_argument(
        "--workspace-root",
        default=None,
        help="Parent directory containing cloned repos.",
    )
    parser.add_argument("--fleet", default=None, help="Path to fleet.yml manifest.")
    args = parser.parse_args(argv)

    if args.all_local:
        tpl_root = Path(__file__).resolve().parent.parent
        ws_root = (
            Path(args.workspace_root).resolve()
            if args.workspace_root
            else tpl_root.parent
        )
        fleet_path = (
            Path(args.fleet).resolve() if args.fleet else (tpl_root / "fleet.yml")
        )
        repos = _discover_active_local_repos(ws_root, fleet_path)
        summary: list[dict[str, object]] = []
        for repo in repos:
            if args.status:
                summary.append(hooks_status(repo))
            elif args.uninstall:
                summary.append({"repo": repo.name, **uninstall_hooks(repo)})
            else:
                summary.append(
                    {"repo": repo.name, **install_hooks(repo, force=args.force)}
                )
        if args.status:
            managed = sum(
                1
                for item in summary
                if all(v == "managed" for v in (item.get("hooks") or {}).values())  # type: ignore[union-attr]
            )
            print(
                f"Hooks status: {managed}/{len(summary)} fully managed across {ws_root}"
            )
            for item in summary:
                hooks_map = item.get("hooks") or {}
                if not all(v == "managed" for v in hooks_map.values()):  # type: ignore[union-attr]
                    print(f"  {Path(str(item['repo'])).name}: {hooks_map}")
            return 0 if managed == len(summary) else 1
        ok_count = sum(1 for item in summary if item.get("ok"))
        print(
            f"Hooks {'uninstalled' if args.uninstall else 'installed'}: {ok_count}/{len(summary)} repos in {ws_root}"
        )
        return 0 if ok_count == len(summary) else 1

    root = Path(args.repo_root)
    if args.status:
        print(json.dumps(hooks_status(root), indent=2))
        return 0
    if args.uninstall:
        print(json.dumps(uninstall_hooks(root), indent=2))
        return 0
    res = install_hooks(root, force=args.force)
    print(json.dumps(res, indent=2))
    return 0 if res.get("ok") else 1


if __name__ == "__main__":
    raise SystemExit(main())
