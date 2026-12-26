#!/usr/bin/env python3
"""Roll out repo-tailored ``preflight:`` configs across all active @FaserF repos.

Reads ``fleet.yml`` (plus optional ``gh repo list``), detects each repo's
archetype and frontend/i18n/mypy capabilities inside an isolated temp clone,
writes a clean ``preflight:`` section into ``.github/repo-config.yml`` (or
``.github/hermes-repo.yml`` if that is what the repo uses), and commits/pushes
or opens PRs in waves of 6-8 repos.
"""

from __future__ import annotations

import argparse
import concurrent.futures
import json
import shutil
import subprocess
import tempfile
from pathlib import Path
from typing import Any

import yaml

__version__ = "11.3.0"

BOT_NAME = "faserf-hermes-agent[bot]"
BOT_EMAIL = "342667397+faserf-hermes-agent[bot]@users.noreply.github.com"
BRANCH_NAME = "chore/preflight-config-v9.3"

SKIP_HA_LIVE_PATHS = [
    "*.md",
    "docs/**",
    "tests/**",
    "translations/**",
    "strings.json",
    "*.lock",
    "package-lock.json",
    "CHANGELOG.md",
    "AGENTS.md",
]


def _run(
    cmd: list[str], cwd: Path | None = None, timeout: int = 120
) -> tuple[int, str, str]:
    res = subprocess.run(
        cmd,
        cwd=cwd,
        capture_output=True,
        text=True,
        encoding="utf-8",
        errors="replace",
        timeout=timeout,
        check=False,
    )
    return res.returncode, res.stdout.strip(), res.stderr.strip()


def build_preflight_block(repo_dir: Path, declared_type: str = "") -> dict[str, Any]:
    """Detect repo archetype and return a tailored ``preflight:`` config dict."""
    has_py = (
        any(repo_dir.glob("*.py"))
        or any(repo_dir.glob("custom_components/**/*.py"))
        or any(repo_dir.glob("src/**/*.py"))
    )
    has_go = (repo_dir / "go.mod").is_file()
    has_android = (
        (repo_dir / "build.gradle.kts").is_file()
        or (repo_dir / "android").is_dir()
        or (repo_dir / "app" / "build.gradle.kts").is_file()
    )
    has_fe = any(
        (repo_dir / d / "package.json").is_file()
        for d in ("web", "frontend", "admin", "panel")
    )
    has_i18n = any(repo_dir.glob("custom_components/*/translations")) or any(
        repo_dir.glob("**/strings.json")
    )
    has_yml = any(repo_dir.glob(".github/workflows/*.yml")) or any(
        repo_dir.glob(".github/workflows/*.yaml")
    )
    has_mypy = (repo_dir / "mypy.ini").is_file() or (
        (repo_dir / "pyproject.toml").is_file()
        and "[tool.mypy"
        in (repo_dir / "pyproject.toml").read_text(encoding="utf-8", errors="ignore")
    )

    if declared_type in {
        "ha-integration",
        "ha-addon",
        "python",
        "go",
        "android",
        "fullstack",
        "generic",
    }:
        profile = declared_type
    elif (repo_dir / "custom_components").is_dir():
        profile = "ha-integration"
    elif (repo_dir / "repository.json").is_file() or (
        repo_dir / "repository.yaml"
    ).is_file():
        profile = "ha-addon"
    elif has_android and has_fe:
        profile = "fullstack"
    elif has_android:
        profile = "android"
    elif has_go:
        profile = "go"
    elif has_py and has_fe:
        profile = "fullstack"
    elif has_py:
        profile = "python"
    else:
        profile = "generic"

    return {
        "enabled": True,
        "profile": profile,
        "autofix": True,
        "checks": {
            "ruff": bool(has_py),
            "mypy": bool(has_mypy) if has_py else False,
            "markdownlint": True,
            "line_limit": True,
            "private_data": True,
            "i18n": bool(has_i18n),
            "ux_compliance": bool(has_fe),
            "yamllint": bool(has_yml),
        },
        "skip_ha_live_paths": list(SKIP_HA_LIVE_PATHS),
    }


def _upsert_preflight_in_yaml(cfg_path: Path, block: dict[str, Any]) -> bool:
    """Insert or update ``preflight:`` in YAML file; return True if modified."""
    raw_text = cfg_path.read_text(encoding="utf-8") if cfg_path.is_file() else ""
    data = yaml.safe_load(raw_text) if raw_text.strip() else {}
    if not isinstance(data, dict):
        data = {}
    if data.get("preflight") == block:
        return False
    data["preflight"] = block
    header = "# FaserF Fleet Repository Configuration\n# Schema version: 1.3\n\n"
    dumped = yaml.safe_dump(data, sort_keys=False, allow_unicode=True)
    cfg_path.write_text(header + dumped, encoding="utf-8")
    return True


def process_repo(repo: str, *, mode: str, dry_run: bool) -> dict[str, Any]:
    """Clone one repo shallowly, apply tailored preflight config, commit/PR."""
    tmp = Path(tempfile.mkdtemp(prefix="pf-rollout-"))
    try:
        rc, _, err = _run(
            ["gh", "repo", "clone", repo, str(tmp / "repo"), "--", "--depth", "1"]
        )
        if rc != 0:
            return {"repo": repo, "status": "clone_failed", "detail": err[:160]}
        rdir = tmp / "repo"
        gh_dir = rdir / ".github"
        gh_dir.mkdir(parents=True, exist_ok=True)
        try:
            from scripts.repo_config import resolve_repo_config_path
        except ImportError:
            from repo_config import resolve_repo_config_path  # type: ignore[import-not-found,no-redef]

        cfg_path = resolve_repo_config_path(rdir) or (gh_dir / "repo-config.yml")

        declared_type = ""
        if cfg_path.is_file():
            try:
                existing = yaml.safe_load(cfg_path.read_text(encoding="utf-8")) or {}
                if isinstance(existing, dict):
                    declared_type = str(existing.get("type") or "")
            except yaml.YAMLError:
                declared_type = ""

        block = build_preflight_block(rdir, declared_type=declared_type)
        changed = _upsert_preflight_in_yaml(cfg_path, block)
        if not changed:
            return {"repo": repo, "status": "up_to_date", "profile": block["profile"]}
        if dry_run:
            return {
                "repo": repo,
                "status": "dry_run_update",
                "profile": block["profile"],
                "file": str(cfg_path.relative_to(rdir)),
            }

        _run(["git", "config", "user.name", BOT_NAME], cwd=rdir)
        _run(["git", "config", "user.email", BOT_EMAIL], cwd=rdir)
        rel_cfg = str(cfg_path.relative_to(rdir))
        if mode == "pr":
            _run(["git", "checkout", "-B", BRANCH_NAME], cwd=rdir)
        _run(["git", "add", rel_cfg], cwd=rdir)
        crc, _, cerr = _run(
            [
                "git",
                "commit",
                "-m",
                f"chore(ci): add tailored preflight config ({block['profile']})",
            ],
            cwd=rdir,
        )
        if crc != 0:
            return {"repo": repo, "status": "commit_failed", "detail": cerr[:160]}

        if mode == "direct":
            prc, _, perr = _run(["git", "push", "origin", "HEAD"], cwd=rdir)
            if prc != 0:
                return {"repo": repo, "status": "push_failed", "detail": perr[:160]}
            return {
                "repo": repo,
                "status": "pushed",
                "profile": block["profile"],
                "file": rel_cfg,
            }

        prc, _, perr = _run(
            ["git", "push", "-u", "origin", BRANCH_NAME, "--force-with-lease"], cwd=rdir
        )
        if prc != 0:
            return {"repo": repo, "status": "push_failed", "detail": perr[:160]}
        pr_rc, pr_out, pr_err = _run(
            [
                "gh",
                "pr",
                "create",
                "--repo",
                repo,
                "--head",
                BRANCH_NAME,
                "--title",
                f"chore(ci): add tailored preflight config ({block['profile']})",
                "--body",
                f"Adds Schema 1.3 `preflight:` configuration tailored to archetype `{block['profile']}` from `FaserF/repo-template`.\n\n- Enables fast local pre-push gate (`scripts/preflight_gate.py`)\n- Configures smart `skip_ha_live_paths` for docs/tests/translations/lockfiles",
            ],
            cwd=rdir,
        )
        if pr_rc != 0:
            if "already exists" in pr_err:
                return {
                    "repo": repo,
                    "status": "pr_updated",
                    "profile": block["profile"],
                }
            return {"repo": repo, "status": "pr_failed", "detail": pr_err[:160]}
        return {
            "repo": repo,
            "status": "pr_created",
            "profile": block["profile"],
            "url": pr_out,
        }
    finally:
        shutil.rmtree(tmp, ignore_errors=True)


def load_fleet_repos(fleet_yml: Path) -> list[str]:
    """Load non-excluded active repos from fleet.yml."""
    raw = yaml.safe_load(fleet_yml.read_text(encoding="utf-8")) or {}
    owner = str(raw.get("owner") or "FaserF")
    excluded = {str(x).lower() for x in (raw.get("exclude") or [])}
    excluded.update(
        (x.get("name", "") if isinstance(x, dict) else str(x)).lower()
        for x in (raw.get("ignored") or [])
    )
    repos: list[str] = []
    for entry in raw.get("repos") or []:
        name = entry.get("name") if isinstance(entry, dict) else str(entry)
        if not name:
            continue
        full = name if "/" in name else f"{owner}/{name}"
        if (
            name.lower() in excluded
            or full.lower() in excluded
            or full.lower() == "faserf/repo-template"
        ):
            continue
        repos.append(full)
    return repos


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(
        description="Roll out preflight configs across @FaserF repos."
    )
    parser.add_argument("--fleet", default="fleet.yml")
    parser.add_argument(
        "--repos", nargs="*", help="Explicit repo list (overrides fleet.yml)."
    )
    parser.add_argument("--mode", choices=["direct", "pr"], default="direct")
    parser.add_argument("--wave-size", type=int, default=6)
    parser.add_argument("--dry-run", action="store_true")
    parser.add_argument("--output-json", default="")
    args = parser.parse_args(argv)

    targets = list(args.repos) if args.repos else load_fleet_repos(Path(args.fleet))
    wave_size = max(1, min(args.wave_size, 10))
    results: list[dict[str, Any]] = []
    for i in range(0, len(targets), wave_size):
        wave = targets[i : i + wave_size]
        with concurrent.futures.ThreadPoolExecutor(max_workers=len(wave)) as pool:
            futs = [
                pool.submit(process_repo, r, mode=args.mode, dry_run=args.dry_run)
                for r in wave
            ]
            results.extend(f.result() for f in futs)

    text = json.dumps({"count": len(results), "results": results}, indent=2)
    if args.output_json:
        Path(args.output_json).write_text(text + "\n", encoding="utf-8")
    print(text)
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
