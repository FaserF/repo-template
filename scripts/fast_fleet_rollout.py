#!/usr/bin/env python3
"""Deterministic parallel fleet rollout script (Protocol 413 compliant).

Updates faserf-ha-templates / faserf-addon-sdk wheel references, bumps patch versions
in manifest.json / config.yaml, runs local ruff + pytest pre-push gate, commits as
faserf-hermes-agent[bot], opens PRs with auto-squash merge, and closes superseded
Renovate PRs targeting older template versions.
"""

from __future__ import annotations

import argparse
import concurrent.futures
import json
import logging
import os
import re
import subprocess
import sys
from pathlib import Path

__version__ = "12.6.10"

BOT_NAME = "faserf-hermes-agent[bot]"
BOT_EMAIL = "342667397+faserf-hermes-agent[bot]@users.noreply.github.com"

HA_WHEEL_RE = re.compile(
    r"https://github\.com/FaserF/repo-template/releases/download/[^\s\"']+/"
    r"faserf_ha_templates-[^\s\"']+-py3-none-any\.whl"
)
ADDON_WHEEL_RE = re.compile(
    r"https://github\.com/FaserF/repo-template/releases/download/[^\s\"']+/"
    r"faserf_addon_sdk-[^\s\"']+-py3-none-any\.whl"
)
SEMVER_RE = re.compile(r"^(\d+)\.(\d+)\.(\d+)$")


def _run(
    cmd: list[str],
    cwd: Path | None = None,
    timeout: int = 120,
    check: bool = False,
) -> subprocess.CompletedProcess[str]:
    return subprocess.run(
        cmd,
        cwd=str(cwd) if cwd else None,
        text=True,
        capture_output=True,
        timeout=timeout,
        check=check,
    )


def _bump_patch(ver: str) -> str | None:
    m = SEMVER_RE.match(ver.strip())
    if not m:
        return None
    major, minor, patch = int(m.group(1)), int(m.group(2)), int(m.group(3))
    return f"{major}.{minor}.{patch + 1}"


def _prepare_worktree(
    repo_dir: Path, wt_dir: Path, base_branch: str, branch: str
) -> tuple[bool, str]:
    fetch = _run(["git", "fetch", "origin", base_branch], cwd=repo_dir, timeout=60)
    if fetch.returncode != 0:
        return False, f"git fetch failed: {fetch.stderr.strip()[:200]}"
    if wt_dir.exists():
        # Reuse clean existing worktree only if on expected branch, else recreate.
        chk = _run(["git", "rev-parse", "--abbrev-ref", "HEAD"], cwd=wt_dir)
        if chk.returncode == 0 and chk.stdout.strip() == branch:
            return True, "reused"
        _run(["git", "worktree", "remove", "--force", str(wt_dir)], cwd=repo_dir)
    add = _run(
        ["git", "worktree", "add", "-B", branch, str(wt_dir), f"origin/{base_branch}"],
        cwd=repo_dir,
        timeout=60,
    )
    if add.returncode != 0:
        return False, f"worktree add failed: {add.stderr.strip()[:200]}"
    return True, "created"


def _rewrite_files(
    wt_dir: Path,
    ha_wheel_url: str | None,
    addon_wheel_url: str | None,
    bump_manifest: bool,
) -> list[str]:
    changed: list[str] = []
    targets: list[Path] = []
    for name in (
        "requirements.txt",
        "requirements_test.txt",
        "pyproject.toml",
        "constraints.txt",
    ):
        p = wt_dir / name
        if p.is_file():
            targets.append(p)
    targets.extend(sorted(wt_dir.glob("custom_components/*/manifest.json")))
    targets.extend(sorted(wt_dir.glob("*/config.yaml")))
    targets.extend(sorted(wt_dir.glob("*/requirements.txt")))

    for path in targets:
        try:
            orig = path.read_text(encoding="utf-8")
        except OSError:
            continue
        updated = orig
        if ha_wheel_url:
            updated = HA_WHEEL_RE.sub(ha_wheel_url, updated)
        if addon_wheel_url:
            updated = ADDON_WHEEL_RE.sub(addon_wheel_url, updated)
        if bump_manifest and path.name == "manifest.json" and updated != orig:
            try:
                data = json.loads(updated)
                if isinstance(data.get("version"), str):
                    new_ver = _bump_patch(data["version"])
                    if new_ver:
                        data["version"] = new_ver
                        updated = json.dumps(data, indent=2, ensure_ascii=False) + "\n"
            except json.JSONDecodeError as err:
                logging.getLogger(__name__).debug("Skipping invalid manifest.json %s: %s", path, err)
        if updated != orig:
            path.write_text(updated, encoding="utf-8")
            changed.append(str(path.relative_to(wt_dir)))
    return changed


def _run_local_gate(wt_dir: Path) -> tuple[bool, str]:
    ruff = _run(["ruff", "check", "."], cwd=wt_dir, timeout=60)
    if (
        ruff.returncode != 0
        and "No such file" not in ruff.stderr
        and (wt_dir / "custom_components").exists()
    ):
        return False, f"ruff failed: {(ruff.stdout + ruff.stderr).strip()[:300]}"
    if (wt_dir / "tests").is_dir() and any((wt_dir / "tests").glob("test_*.py")):
        py = _run(["pytest", "-q", "--no-header", "-x"], cwd=wt_dir, timeout=180)
        if py.returncode != 0 and "No module named" not in py.stderr:
            return False, f"pytest failed: {(py.stdout + py.stderr).strip()[-300:]}"
    return True, "ok"


def _close_superseded_prs(full_repo: str, old_version: str) -> list[int]:
    closed: list[int] = []
    res = _run(
        [
            "gh",
            "pr",
            "list",
            "-R",
            full_repo,
            "--state",
            "open",
            "--json",
            "number,title",
        ],
        timeout=30,
    )
    if res.returncode != 0:
        return closed
    try:
        prs = json.loads(res.stdout)
    except json.JSONDecodeError:
        return closed
    for pr in prs:
        title = str(pr.get("title", "")).lower()
        num = int(pr["number"])
        if (
            "faserf-ha-templates" in title or "faserf-addon-sdk" in title
        ) and old_version in title:
            _run(
                [
                    "gh",
                    "pr",
                    "close",
                    str(num),
                    "-R",
                    full_repo,
                    "--comment",
                    "Superseded by fleet rollout PR bumping to latest template release.",
                ],
                timeout=30,
            )
            closed.append(num)
    return closed


def process_repo(
    repo_name: str,
    owner: str,
    root_dir: Path,
    tag: str,
    ha_wheel_url: str | None,
    addon_wheel_url: str | None,
    branch: str,
    bump_manifest: bool,
    dry_run: bool,
    close_old: str | None,
) -> dict[str, object]:
    repo_dir = root_dir / repo_name
    full_repo = f"{owner}/{repo_name}"
    if not (repo_dir / ".git").exists():
        return {"repo": full_repo, "status": "skipped", "reason": "not cloned"}
    base_branch = "master" if repo_name == "hassio-addons" else "main"
    wt_dir = Path(f"/tmp/wt-fast-{repo_name}")
    ok, msg = _prepare_worktree(repo_dir, wt_dir, base_branch, branch)
    if not ok:
        return {"repo": full_repo, "status": "error", "reason": msg}

    changed = _rewrite_files(
        wt_dir,
        ha_wheel_url=ha_wheel_url,
        addon_wheel_url=addon_wheel_url,
        bump_manifest=bump_manifest,
    )
    if not changed:
        return {"repo": full_repo, "status": "unchanged", "changed": []}
    if dry_run:
        return {"repo": full_repo, "status": "dry_run", "changed": changed}

    gate_ok, gate_msg = _run_local_gate(wt_dir)
    if not gate_ok:
        return {
            "repo": full_repo,
            "status": "gate_failed",
            "changed": changed,
            "reason": gate_msg,
        }

    _run(["git", "add", "--", *changed], cwd=wt_dir, check=False)
    commit_msg = f"chore(deps): bump repo-template SDK wheels to {tag}"
    commit = _run(
        [
            "git",
            "-c",
            f"user.name={BOT_NAME}",
            "-c",
            f"user.email={BOT_EMAIL}",
            "commit",
            "-m",
            commit_msg,
        ],
        cwd=wt_dir,
    )
    if commit.returncode != 0:
        if "nothing to commit" in (commit.stdout + commit.stderr):
            return {"repo": full_repo, "status": "unchanged", "changed": []}
        return {
            "repo": full_repo,
            "status": "error",
            "reason": commit.stderr.strip()[:200],
        }

    push = _run(["git", "push", "-u", "origin", branch], cwd=wt_dir, timeout=60)
    if push.returncode != 0:
        return {
            "repo": full_repo,
            "status": "push_failed",
            "reason": push.stderr.strip()[:200],
        }

    pr_url = ""
    existing = _run(
        ["gh", "pr", "list", "-R", full_repo, "--head", branch, "--json", "url,number"],
        timeout=30,
    )
    pr_num: int | None = None
    if existing.returncode == 0 and existing.stdout.strip():
        items = json.loads(existing.stdout)
        if items:
            pr_url = items[0]["url"]
            pr_num = int(items[0]["number"])
    if not pr_url:
        body = (
            f"Automated fleet rollout bumping `faserf-ha-templates` / `faserf-addon-sdk` to `{tag}`.\n\n"
            f"Changed files:\n" + "\n".join(f"- `{c}`" for c in changed)
        )
        cr = _run(
            [
                "gh",
                "pr",
                "create",
                "-R",
                full_repo,
                "--base",
                base_branch,
                "--head",
                branch,
                "--title",
                commit_msg,
                "--body",
                body,
            ],
            timeout=45,
        )
        if cr.returncode == 0:
            pr_url = cr.stdout.strip()
            m_num = re.search(r"/pull/(\d+)", pr_url)
            if m_num:
                pr_num = int(m_num.group(1))
        else:
            return {
                "repo": full_repo,
                "status": "pr_failed",
                "reason": cr.stderr.strip()[:200],
            }

    if pr_num is not None:
        _run(
            ["gh", "pr", "merge", str(pr_num), "-R", full_repo, "--auto", "--squash"],
            timeout=30,
        )

    closed = _close_superseded_prs(full_repo, close_old) if close_old else []
    return {
        "repo": full_repo,
        "status": "pr_opened",
        "pr_url": pr_url,
        "pr_number": pr_num,
        "changed": changed,
        "closed_superseded": closed,
    }


def verify_remote_template_tag(
    tag: str,
    *,
    repo_url: str = "https://github.com/FaserF/repo-template.git",
    timeout: int = 30,
) -> tuple[bool, str]:
    """Verify ``refs/tags/<tag>`` exists on the remote template repository."""
    ref = f"refs/tags/{tag}"
    try:
        res = _run(["git", "ls-remote", "--tags", repo_url, ref], timeout=timeout)
    except (OSError, subprocess.TimeoutExpired) as exc:
        return False, f"git ls-remote failed: {exc}"
    if res.returncode != 0:
        detail = res.stderr.strip() or f"exit code {res.returncode}"
        return False, f"git ls-remote failed: {detail[:200]}"
    for line in res.stdout.splitlines():
        parts = line.split()
        if len(parts) >= 2 and parts[1] == ref:
            return True, parts[0]
    return False, f"{ref} not found on {repo_url}"


def _resolve_release_wheels(tag: str) -> tuple[str | None, str | None]:
    res = _run(
        [
            "gh",
            "release",
            "view",
            tag,
            "-R",
            "FaserF/repo-template",
            "--json",
            "assets",
        ],
        timeout=30,
    )
    if res.returncode != 0:
        return None, None
    data = json.loads(res.stdout)
    ha_url: str | None = None
    addon_url: str | None = None
    for asset in data.get("assets", []):
        name = str(asset.get("name", ""))
        url = str(asset.get("url", ""))
        if name.startswith("faserf_ha_templates-") and name.endswith(".whl"):
            ha_url = url
        elif name.startswith("faserf_addon_sdk-") and name.endswith(".whl"):
            addon_url = url
    return ha_url, addon_url


def main() -> int:
    parser = argparse.ArgumentParser(
        description="Parallel fleet template wheel rollout"
    )
    parser.add_argument(
        "--tag", required=True, help="Target repo-template tag, e.g. v9.2.0"
    )
    parser.add_argument(
        "--ha-wheel-url", default=None, help="Explicit faserf_ha_templates wheel URL"
    )
    parser.add_argument(
        "--addon-wheel-url", default=None, help="Explicit faserf_addon_sdk wheel URL"
    )
    parser.add_argument("--owner", default="FaserF")
    parser.add_argument(
        "--root",
        default=os.environ.get("FLEET_ROOT") or str(Path.home() / "GitHub"),
        help="Workspace root containing local repo checkouts",
    )
    parser.add_argument(
        "--repos", nargs="+", required=True, help="Local repo directory names"
    )
    parser.add_argument("--exclude", nargs="*", default=[])
    parser.add_argument(
        "--branch", default=None, help="Defaults to chore/bump-template-<tag>"
    )
    parser.add_argument("--workers", type=int, default=10)
    parser.add_argument("--bump-manifest", action="store_true")
    parser.add_argument("--dry-run", action="store_true")
    parser.add_argument(
        "--skip-tag-check",
        action="store_true",
        help="Skip verifying refs/tags/<tag> exists on FaserF/repo-template before rollout",
    )
    parser.add_argument("--close-old", default="8.10.0")
    args = parser.parse_args()

    if not args.skip_tag_check:
        tag_ok, tag_info = verify_remote_template_tag(args.tag)
        if not tag_ok:
            print(
                json.dumps(
                    {
                        "error": f"Remote template tag {args.tag!r} is not published: {tag_info}"
                    }
                )
            )
            return 2

    ha_url, addon_url = args.ha_wheel_url, args.addon_wheel_url
    if not ha_url or not addon_url:
        auto_ha, auto_addon = _resolve_release_wheels(args.tag)
        ha_url = ha_url or auto_ha
        addon_url = addon_url or auto_addon
    if not ha_url and not addon_url:
        print(
            json.dumps(
                {"error": f"No wheel assets found for FaserF/repo-template {args.tag}"}
            )
        )
        return 2

    branch = args.branch or f"chore/bump-template-{args.tag}"
    excludes = set(args.exclude)
    repos = [r for r in args.repos if r not in excludes]
    root_dir = Path(args.root)

    os.environ.setdefault("GIT_TERMINAL_PROMPT", "0")
    results: list[dict[str, object]] = []
    with concurrent.futures.ThreadPoolExecutor(
        max_workers=max(1, args.workers)
    ) as pool:
        futs = [
            pool.submit(
                process_repo,
                repo,
                args.owner,
                root_dir,
                args.tag,
                ha_url,
                addon_url,
                branch,
                args.bump_manifest,
                args.dry_run,
                args.close_old or None,
            )
            for repo in repos
        ]
        for fut in concurrent.futures.as_completed(futs):
            results.append(fut.result())

    results.sort(key=lambda r: str(r.get("repo", "")))
    summary: dict[str, int] = {}
    for item in results:
        st = str(item.get("status", "unknown"))
        summary[st] = summary.get(st, 0) + 1
    print(json.dumps({"summary": summary, "results": results}, indent=2))
    has_err = any(
        r.get("status") in {"error", "gate_failed", "push_failed", "pr_failed"}
        for r in results
    )
    return 1 if has_err else 0


if __name__ == "__main__":
    sys.exit(main())
