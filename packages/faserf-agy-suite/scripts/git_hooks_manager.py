"""Managed git pre-commit / commit-msg / pre-push hook installer wrapper for faserf-agy-suite."""

from __future__ import annotations

import json
import os
import stat
import subprocess
from pathlib import Path
from typing import Any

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

_PRE_COMMIT = f"""#!/usr/bin/env bash
{MARKER}
set -euo pipefail
{_RESOLVE_SNIPPET}
if PF="$(find_script preflight_gate.py)"; then
  python3 "$PF" --repo-root "$REPO_ROOT" --tier pre-commit --staged --write-stamp
else
  echo "[faserf-hook] preflight_gate.py not found; skipping pre-commit gate." >&2
fi
"""

_COMMIT_MSG = f"""#!/usr/bin/env bash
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

_PRE_PUSH = f"""#!/usr/bin/env bash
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

_HOOKS = {"pre-commit": _PRE_COMMIT, "commit-msg": _COMMIT_MSG, "pre-push": _PRE_PUSH}


def _git_hooks_dir(repo_root: Path) -> Path:
    git_entry = repo_root / ".git"
    if git_entry.is_file():
        text = git_entry.read_text(encoding="utf-8", errors="replace").strip()
        if text.startswith("gitdir:"):
            target = (repo_root / text.split(":", 1)[1].strip()).resolve()
            common = target / "commondir"
            if common.is_file():
                target = (target / common.read_text(encoding="utf-8").strip()).resolve()
            return target / "hooks"
    return git_entry / "hooks"


def _find_template_installer(repo_root: Path) -> Path | None:
    plugin_root = Path(__file__).resolve().parent
    tpl_env = os.environ.get("FASERF_TEMPLATE_ROOT")
    candidates = [
        *((Path(tpl_env) / "scripts" / "install_git_hooks.py",) if tpl_env else ()),
        repo_root.parent / "repo-template" / "scripts" / "install_git_hooks.py",
        Path.home() / "GitHub" / "repo-template" / "scripts" / "install_git_hooks.py",
        plugin_root / "gates" / "install_git_hooks.py",
        repo_root / "scripts" / "install_git_hooks.py",
    ]
    for cand in candidates:
        if cand.is_file():
            return cand
    return None


def hooks_status(repo_root: Path) -> dict[str, Any]:
    """Return managed/unmanaged/missing status for pre-commit, commit-msg, and pre-push hooks."""
    resolved = repo_root.resolve()
    installer = _find_template_installer(resolved)
    if installer:
        res = subprocess.run(
            ["python3", str(installer), "--repo-root", str(resolved), "--status"],
            capture_output=True,
            text=True,
            encoding="utf-8",
            errors="replace",
            timeout=5,
            check=False,
        )
        if res.returncode == 0 and res.stdout.strip():
            return json.loads(res.stdout)
    hooks_dir = _git_hooks_dir(resolved)
    status: dict[str, str] = {}
    for name in _HOOKS:
        hp = hooks_dir / name
        if not hp.is_file():
            status[name] = "missing"
        elif MARKER in hp.read_text(encoding="utf-8", errors="replace"):
            status[name] = "managed" if os.access(hp, os.X_OK) else "managed-not-exec"
        else:
            status[name] = "unmanaged"
    return {"repo": str(resolved), "hooks_dir": str(hooks_dir), "hooks": status}


def install_repo_hooks(repo_root: Path, *, force: bool = False) -> dict[str, Any]:
    """Install managed pre-commit, commit-msg, and pre-push hooks into a git repository."""
    resolved = repo_root.resolve()
    installer = _find_template_installer(resolved)
    if installer:
        cmd = ["python3", str(installer), "--repo-root", str(resolved)]
        if force:
            cmd.append("--force")
        res = subprocess.run(
            cmd,
            capture_output=True,
            text=True,
            encoding="utf-8",
            errors="replace",
            timeout=5,
            check=False,
        )
        if res.returncode == 0 and res.stdout.strip():
            return json.loads(res.stdout)
    hooks_dir = _git_hooks_dir(resolved)
    if not hooks_dir.parent.exists():
        return {"ok": False, "error": f"Not a git repository: {resolved}"}
    hooks_dir.mkdir(parents=True, exist_ok=True)
    results: dict[str, str] = {}
    for name, body in _HOOKS.items():
        hp = hooks_dir / name
        if (
            hp.is_file()
            and MARKER not in hp.read_text(encoding="utf-8", errors="replace")
            and not force
        ):
            results[name] = "skipped-unmanaged"
            continue
        hp.write_text(body, encoding="utf-8")
        hp.chmod(hp.stat().st_mode | stat.S_IXUSR | stat.S_IXGRP | stat.S_IXOTH)
        results[name] = "installed"
    return {"ok": True, "hooks_dir": str(hooks_dir), "results": results}
