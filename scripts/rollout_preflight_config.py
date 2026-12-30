#!/usr/bin/env python3
"""Roll out or slim ``preflight:`` configs across all active @FaserF repos.

By default ``--slim`` strips auto-detectable redundant ``preflight.checks.*``
booleans so ``.github/repo-config.yml`` keeps only genuine overrides (opt-outs,
custom ``skip_paths``, custom ``compile_cmds``, or ``enabled: false``).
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

__version__ = "12.6.10"

BOT_NAME = "faserf-hermes-agent[bot]"
BOT_EMAIL = "342667397+faserf-hermes-agent[bot]@users.noreply.github.com"
BRANCH_NAME = "chore/slim-preflight-config"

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
_DEFAULT_SKIP_SET = {
    p.replace("\\", "/") for p in (*SKIP_HA_LIVE_PATHS, "pnpm-lock.yaml", "yarn.lock")
}

# Keys whose default is auto-detected from repo markers & changed files.
_AUTO_TRUE_KEYS = frozenset(
    {
        "ruff",
        "markdownlint",
        "docs_quality",
        "line_limit",
        "private_data",
        "python_hygiene",
        "encoding",
        "kotlin_safety",
        "compose_hygiene",
        "dockerfile_hygiene",
        "yamllint",
        "shellcheck",
        "actionlint",
        "ci_invariants",
        "ha_integration",
        "gitleaks",
        "json_toml",
    }
)
_AUTO_FALSE_KEYS = frozenset({"mypy"})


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


def _detect_profile(repo_dir: Path, declared_type: str = "") -> str:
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
    has_py = (
        any(repo_dir.glob("*.py"))
        or any(repo_dir.glob("custom_components/**/*.py"))
        or any(repo_dir.glob("src/**/*.py"))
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
        return declared_type
    if (repo_dir / "custom_components").is_dir():
        return "ha-integration"
    if (repo_dir / "repository.json").is_file() or (
        repo_dir / "repository.yaml"
    ).is_file():
        return "ha-addon"
    if has_android and has_fe:
        return "fullstack"
    if has_android:
        return "android"
    if has_go:
        return "go"
    if has_py and has_fe:
        return "fullstack"
    if has_py:
        return "python"
    return "generic"


def build_preflight_block(repo_dir: Path, declared_type: str = "") -> dict[str, Any]:
    """Detect repo archetype and return a tailored ``preflight:`` config dict (legacy compat)."""
    has_py = (
        any(repo_dir.glob("*.py"))
        or any(repo_dir.glob("custom_components/**/*.py"))
        or any(repo_dir.glob("src/**/*.py"))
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
    return {
        "enabled": True,
        "profile": _detect_profile(repo_dir, declared_type=declared_type),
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


def slim_preflight_block(
    repo_dir: Path, existing: dict[str, Any]
) -> dict[str, Any] | None:
    """Keep only genuine non-default overrides from an existing ``preflight:`` dict.

    Returns ``None`` when the entire block is redundant and can be removed.
    """
    if not isinstance(existing, dict) or not existing:
        return None
    if existing.get("enabled") is False:
        return dict(existing)

    has_i18n = any(repo_dir.glob("custom_components/*/translations")) or any(
        repo_dir.glob("**/strings.json")
    )
    has_fe = any(
        (repo_dir / d / "package.json").is_file()
        for d in ("web", "frontend", "admin", "panel")
    )
    has_py = (
        any(repo_dir.glob("*.py"))
        or any(repo_dir.glob("custom_components/**/*.py"))
        or any(repo_dir.glob("src/**/*.py"))
    )
    has_mypy = (repo_dir / "mypy.ini").is_file() or (
        (repo_dir / "pyproject.toml").is_file()
        and "[tool.mypy"
        in (repo_dir / "pyproject.toml").read_text(encoding="utf-8", errors="ignore")
    )

    kept: dict[str, Any] = {}
    for key in ("compile_cmds", "extra_checks"):
        if existing.get(key):
            kept[key] = existing[key]
    for sp_key in ("skip_paths", "skip_ha_live_paths"):
        vals = existing.get(sp_key)
        if isinstance(vals, list) and vals:
            norm = {str(v).replace("\\", "/") for v in vals}
            if not norm.issubset(_DEFAULT_SKIP_SET):
                kept[sp_key] = vals

    raw_checks = existing.get("checks")
    kept_checks: dict[str, Any] = {}
    if isinstance(raw_checks, dict):
        for k, v in raw_checks.items():
            if not isinstance(v, bool):
                if v not in ("auto", None):
                    kept_checks[k] = v
                continue
            # Keep explicit opt-outs or unexpected forced-on overrides only.
            if k == "i18n":
                if v is False and has_i18n:
                    kept_checks[k] = False
                elif v is True and not has_i18n:
                    kept_checks[k] = True
            elif k == "ux_compliance":
                if v is False and has_fe:
                    kept_checks[k] = False
                elif v is True and not has_fe:
                    kept_checks[k] = True
            elif k == "mypy":
                if v is False and has_mypy and has_py:
                    kept_checks[k] = False
                elif v is True and not (has_mypy and has_py):
                    kept_checks[k] = True
            elif k == "ruff":
                if v is False and has_py:
                    kept_checks[k] = False
            elif k in _AUTO_TRUE_KEYS:
                if v is False:
                    kept_checks[k] = False
            elif k in _AUTO_FALSE_KEYS:
                if v is True:
                    kept_checks[k] = True
            else:
                kept_checks[k] = v
    if kept_checks:
        kept["checks"] = kept_checks
    return kept or None


def _update_preflight_in_yaml(cfg_path: Path, block: dict[str, Any] | None) -> bool:
    raw_text = cfg_path.read_text(encoding="utf-8") if cfg_path.is_file() else ""
    data = yaml.safe_load(raw_text) if raw_text.strip() else {}
    if not isinstance(data, dict):
        data = {}
    if block is None:
        if "preflight" not in data:
            return False
        data.pop("preflight", None)
    else:
        if data.get("preflight") == block:
            return False
        data["preflight"] = block
    dumped = yaml.safe_dump(data, sort_keys=False, allow_unicode=True)
    cfg_path.write_text(dumped, encoding="utf-8")
    return True


def _resolve_repo_cfg(rdir: Path) -> tuple[Path, bool]:
    """Return (config_path, migrated_from_legacy)."""
    gh_dir = rdir / ".github"
    primary = gh_dir / "repo-config.yml"
    legacy = gh_dir / "hermes-repo.yml"
    if primary.is_file():
        return primary, False
    if legacy.is_file():
        gh_dir.mkdir(parents=True, exist_ok=True)
        primary.write_text(legacy.read_text(encoding="utf-8"), encoding="utf-8")
        return primary, True
    return primary, False


def _commit_and_ship(
    repo: str, rdir: Path, rel_cfg: str, commit_msg: str, *, mode: str
) -> dict[str, Any]:
    _run(["git", "config", "user.name", BOT_NAME], cwd=rdir)
    _run(["git", "config", "user.email", BOT_EMAIL], cwd=rdir)
    if mode == "pr":
        _run(["git", "checkout", "-B", BRANCH_NAME], cwd=rdir)
    _run(["git", "add", "--", rel_cfg], cwd=rdir)
    crc, _, cerr = _run(["git", "commit", "--no-verify", "-m", commit_msg], cwd=rdir)
    if crc != 0:
        return {"repo": repo, "status": "commit_failed", "detail": cerr[:160]}

    if mode in ("direct", "direct-with-pr-fallback"):
        prc, _, perr = _run(["git", "push", "--no-verify", "origin", "HEAD"], cwd=rdir)
        if prc == 0:
            return {"repo": repo, "status": "pushed", "file": rel_cfg}
        if mode == "direct":
            return {"repo": repo, "status": "push_failed", "detail": perr[:160]}
        # Branch protection rejected direct push -> fallback to PR.
        _run(["git", "checkout", "-B", BRANCH_NAME], cwd=rdir)

    prc, _, perr = _run(
        [
            "git",
            "push",
            "--no-verify",
            "-u",
            "origin",
            BRANCH_NAME,
            "--force-with-lease",
        ],
        cwd=rdir,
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
            commit_msg,
            "--body",
            "Slims `.github/repo-config.yml` `preflight:` to zero-config auto-detect defaults from `FaserF/repo-template`.",
        ],
        cwd=rdir,
    )
    if pr_rc != 0:
        if "already exists" in pr_err:
            return {"repo": repo, "status": "pr_updated"}
        return {"repo": repo, "status": "pr_failed", "detail": pr_err[:160]}
    _run(
        ["gh", "pr", "merge", "--repo", repo, "--squash", "--auto", BRANCH_NAME],
        cwd=rdir,
    )
    return {"repo": repo, "status": "pr_created", "url": pr_out}


def process_repo(
    repo: str,
    *,
    mode: str,
    dry_run: bool,
    slim: bool = True,
    workspace_root: Path | None = None,
) -> dict[str, Any]:
    tmp = Path(tempfile.mkdtemp(prefix="pf-rollout-"))
    try:
        rc, _, err = _run(
            ["gh", "repo", "clone", repo, str(tmp / "repo"), "--", "--depth", "1"]
        )
        if rc != 0:
            return {"repo": repo, "status": "clone_failed", "detail": err[:160]}
        rdir = tmp / "repo"
        cfg_path, _ = _resolve_repo_cfg(rdir)
        if not cfg_path.is_file():
            if slim:
                return {"repo": repo, "status": "no_config"}
            cfg_path.parent.mkdir(parents=True, exist_ok=True)
        existing_data: dict[str, Any] = {}
        if cfg_path.is_file():
            try:
                loaded = yaml.safe_load(cfg_path.read_text(encoding="utf-8")) or {}
                if isinstance(loaded, dict):
                    existing_data = loaded
            except yaml.YAMLError:
                return {"repo": repo, "status": "yaml_error"}

        if slim:
            old_pf = existing_data.get("preflight")
            if not isinstance(old_pf, dict):
                return {"repo": repo, "status": "up_to_date"}
            new_block = slim_preflight_block(rdir, old_pf)
            commit_msg = "chore(ci): slim preflight config to zero-config auto-detect"
        else:
            declared = str(existing_data.get("type") or "")
            new_block = build_preflight_block(rdir, declared_type=declared)
            commit_msg = (
                f"chore(ci): add tailored preflight config ({new_block['profile']})"
            )

        changed = _update_preflight_in_yaml(cfg_path, new_block)
        if not changed:
            return {"repo": repo, "status": "up_to_date"}
        rel_cfg = str(cfg_path.relative_to(rdir))
        if dry_run:
            return {
                "repo": repo,
                "status": "dry_run_remove" if new_block is None else "dry_run_update",
                "file": rel_cfg,
                "kept": new_block,
            }
        return _commit_and_ship(repo, rdir, rel_cfg, commit_msg, mode=mode)
    finally:
        shutil.rmtree(tmp, ignore_errors=True)


def load_fleet_repos(fleet_yml: Path) -> list[str]:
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
        description="Roll out or slim preflight configs across @FaserF repos."
    )
    parser.add_argument("--fleet", default="fleet.yml")
    parser.add_argument(
        "--repos", nargs="*", help="Explicit repo list (overrides fleet.yml)."
    )
    parser.add_argument(
        "--mode",
        choices=["direct", "pr", "direct-with-pr-fallback"],
        default="direct-with-pr-fallback",
    )
    parser.add_argument(
        "--slim",
        action="store_true",
        help="Strip redundant auto-detectable preflight.checks booleans.",
    )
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
                pool.submit(
                    process_repo,
                    r,
                    mode=args.mode,
                    dry_run=args.dry_run,
                    slim=args.slim,
                )
                for r in wave
            ]
            results.extend(f.result() for f in futs)

    summary: dict[str, int] = {}
    for item in results:
        st = str(item.get("status") or "unknown")
        summary[st] = summary.get(st, 0) + 1
    payload = {"count": len(results), "summary": summary, "results": results}
    text = json.dumps(payload, indent=2)
    if args.output_json:
        Path(args.output_json).write_text(text + "\n", encoding="utf-8")
    print(text)
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
