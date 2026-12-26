#!/usr/bin/env python3
"""Install managed git pre-commit and pre-push hooks for @FaserF repositories."""

from __future__ import annotations

import argparse
import json
import os
import stat
from pathlib import Path

__version__ = "11.5.0"

MARKER = "# managed-by: faserf-repo-template"

_RESOLVE_SNIPPET = r"""REPO_ROOT="$(git rev-parse --show-toplevel)"
find_script() {
  local name="$1"
  for base in \
    "$REPO_ROOT/scripts" \
    "$REPO_ROOT/../repo-template/scripts" \
    "${FASERF_TEMPLATE_ROOT:-}/scripts" \
    "${HOME}/GitHub/repo-template/scripts" \
    "${HOME}/.gemini/config/plugins/faserf-agy-suite/scripts/gates"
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
  python3 "$PF" --repo-root "$REPO_ROOT" --staged
else
  echo "[faserf-hook] preflight_gate.py not found; skipping pre-commit gate." >&2
fi
"""

PRE_PUSH_HOOK = f"""#!/usr/bin/env bash
{MARKER}
set -euo pipefail
{_RESOLVE_SNIPPET}
if PF="$(find_script preflight_gate.py)"; then
  python3 "$PF" --repo-root "$REPO_ROOT"
fi
if CG="$(find_script prepush_compile_gate.py)"; then
  python3 "$CG" --repo-root "$REPO_ROOT"
else
  echo "[faserf-hook] prepush_compile_gate.py not found; skipping pre-push compile gate." >&2
fi
"""

HOOKS = {
    "pre-commit": PRE_COMMIT_HOOK,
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
    hooks_dir = _git_hooks_dir(repo_root.resolve())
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
    return {"repo": str(repo_root.resolve()), "hooks_dir": str(hooks_dir), "hooks": status}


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


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description="Install managed FaserF git hooks.")
    parser.add_argument("--repo-root", default=".")
    parser.add_argument("--force", action="store_true")
    parser.add_argument("--status", action="store_true")
    parser.add_argument("--uninstall", action="store_true")
    args = parser.parse_args(argv)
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
