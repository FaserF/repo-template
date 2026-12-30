"""Git release bump, floating major tag, and post-release dev bump helpers."""

from __future__ import annotations

import os
import pathlib
import re
import shutil
import subprocess
import sys
from collections.abc import Callable

__version__ = "12.7.1"

RELEASE_STAMP_PATTERNS: tuple[str, ...] = (
    "custom_components/*/manifest.json",
    "pyproject.toml",
    "package.json",
    "frontend-template/**/package.json",
    "frontend-template/scaffold/*.template",
    "frontend-template/scaffold/*/package.json.template",
    "frontend-template/shared-tokens/*",
    "frontend-template/ha-ui/tokens.css.ts",
    "frontend-template/ui-core/src/tokens.generated.ts",
    "pages-template/package.json",
    "website-template/package.json",
    "android-packages/design-tokens/src/main/kotlin/de/faserf/tokens/*.kt",
    "packages/*/package.json",
    "packages/*/pyproject.toml",
    "packages/FaserF.Jellyfin.Common/FaserF.Jellyfin.Common.csproj",
    "packages/faserf-agy-suite/scripts/gates/*.py",
    "config.yaml",
    "app-identity.json",
    "VERSION",
    "Cargo.toml",
    "CHANGELOG.md",
    "docs/*.md",
    "scripts/*.py",
    "scripts/fleet_sync/constants.py",
    ".github/template-sync.json",
    ".github/ISSUE_TEMPLATE/*.yml",
    ".github/ISSUE_TEMPLATE/*.yaml",
)


def _git_identity() -> None:
    subprocess.run(
        ["git", "config", "user.name", "faserf-hermes-agent[bot]"], check=True
    )
    subprocess.run(
        [
            "git",
            "config",
            "user.email",
            "342667397+faserf-hermes-agent[bot]@users.noreply.github.com",
        ],
        check=True,
    )


def _stage_existing_paths(patterns: tuple[str, ...]) -> list[str]:
    """Expand globs and stage only existing regular files so unmatched globs never abort `git add`."""
    matched: set[str] = set()
    root = pathlib.Path(".")
    for pattern in patterns:
        for path in root.glob(pattern):
            if path.is_file():
                matched.add(path.as_posix())
    files = sorted(matched)
    if files:
        subprocess.run(["git", "add", "--", *files], check=True)
    return files


def _sync_identity_and_stage() -> None:
    if not pathlib.Path("app-identity.json").is_file():
        return
    sync_script = pathlib.Path("/tmp/fleet-scripts/sync_project_identity.py")
    if not sync_script.is_file():
        return
    flags = ["--root", ".", "--json"]
    try:
        import PIL  # noqa: F401
    except ImportError:
        flags.append("--metadata-only")
    proc = subprocess.run(
        [sys.executable, str(sync_script), *flags],
        capture_output=True,
        text=True,
        check=False,
    )
    if proc.returncode != 0:
        return
    import json

    try:
        payload = json.loads(proc.stdout.strip() or "{}")
    except json.JSONDecodeError:
        return
    changed = [str(p) for p in payload.get("changed") or [] if pathlib.Path(str(p)).is_file()]
    if changed:
        subprocess.run(["git", "add", "--", *changed], check=True)


def _push_head_with_rebase_retry(
    ref_name: str, target_tag: str, max_attempts: int = 4
) -> None:
    for attempt in range(1, max_attempts + 1):
        res = subprocess.run(
            ["git", "push", "origin", f"HEAD:{ref_name}"],
            check=False,
            capture_output=True,
            text=True,
        )
        if res.returncode == 0:
            return
        err = (res.stderr or "") + (res.stdout or "")
        is_race = any(
            m in err for m in ("non-fast-forward", "fetch first", "stale info")
        )
        if not is_race or attempt == max_attempts:
            print(err, file=sys.stderr, end="")
            raise subprocess.CalledProcessError(
                res.returncode, res.args, output=res.stdout, stderr=res.stderr
            )
        print(
            f"Push race on {ref_name} (attempt {attempt}/{max_attempts}); rebasing..."
        )
        subprocess.run(["git", "fetch", "origin", ref_name], check=True)
        reb = subprocess.run(
            ["git", "rebase", "-X", "theirs", f"origin/{ref_name}"],
            check=False,
        )
        if reb.returncode != 0:
            subprocess.run(["git", "rebase", "--abort"], check=False)
            raise subprocess.CalledProcessError(reb.returncode, reb.args)
        subprocess.run(["git", "tag", "-f", target_tag], check=True)


def _sync_repo_template_artifacts() -> None:
    """Keep lockstep version stamps, generated tokens, and gate mirrors aligned."""
    stamp_script = pathlib.Path("scripts/version_stamp.py")
    if stamp_script.is_file() and pathlib.Path("VERSION").is_file():
        subprocess.run([sys.executable, str(stamp_script)], check=True)
    tokens_script = pathlib.Path("scripts/generate_tokens.mjs")
    if tokens_script.is_file():
        node_bin = shutil.which("node")
        if node_bin:
            subprocess.run([node_bin, str(tokens_script)], check=True)
        else:
            print(
                "::warning::node not found; skipping scripts/generate_tokens.mjs",
                file=sys.stderr,
            )
    sync_gates_script = pathlib.Path("scripts/sync_gates.py")
    if sync_gates_script.is_file():
        subprocess.run([sys.executable, str(sync_gates_script)], check=True)


def cmd_git_bump_tag(write_gh_output: Callable[..., None]) -> int:
    target_ver = os.environ["TARGET_VER"]
    target_tag = os.environ["TARGET_TAG"]
    ref_name = os.environ["REF_NAME"]
    sys.path.insert(0, "/tmp/fleet-scripts")
    import version_manager  # type: ignore[import-not-found]

    version_manager.write_version(target_ver)
    upd = pathlib.Path("/tmp/fleet-scripts/update_templates.py")
    if upd.is_file():
        subprocess.run([sys.executable, str(upd), target_ver], check=False)
    _sync_repo_template_artifacts()
    _git_identity()
    _stage_existing_paths(RELEASE_STAMP_PATTERNS)
    _sync_identity_and_stage()
    if (
        subprocess.run(["git", "diff", "--staged", "--quiet"], check=False).returncode
        != 0
    ):
        subprocess.run(
            ["git", "commit", "-m", f"chore(release): {target_tag} [skip ci]"],
            check=True,
        )
    subprocess.run(["git", "tag", "-f", target_tag], check=True)
    _push_head_with_rebase_retry(ref_name, target_tag)
    subprocess.run(["git", "push", "origin", target_tag, "--force"], check=True)
    write_gh_output("created_tag", target_tag)
    return 0


def cmd_floating_tag() -> int:
    tag = os.environ.get("TAG", "")
    m = re.match(r"^v([0-9]+)\.", tag)
    if m:
        major = f"v{m.group(1)}"
        print(f"Updating floating major tag {major} -> {tag}")
        _git_identity()
        subprocess.run(
            [
                "git",
                "tag",
                "-fa",
                major,
                "-m",
                f"Release {tag} (floating major tag {major})",
            ],
            check=True,
        )
        subprocess.run(["git", "push", "origin", major, "--force"], check=True)
    return 0


def cmd_post_dev_bump() -> int:
    ref_name = os.environ["REF_NAME"]
    flag = os.environ.get("POST_DEV_FLAG", "auto")
    sys.path.insert(0, "/tmp/fleet-scripts")
    import version_manager  # type: ignore[import-not-found]

    if not version_manager.should_post_dev_bump(flag):
        print("post_dev_bump skipped by repository configuration.")
        return 0
    from release_publish_nuget import remote_branch_moved_ahead

    if ahead_sha := remote_branch_moved_ahead(ref_name):
        print(
            f"post_dev_bump skipped: origin/{ref_name} already moved ahead of {ahead_sha}."
        )
        return 0
    proc = subprocess.run(
        [
            sys.executable,
            "/tmp/fleet-scripts/version_manager.py",
            "bump",
            "--type",
            "dev",
            "--level",
            "patch",
        ],
        capture_output=True,
        text=True,
        check=True,
    )
    new_dev = proc.stdout.strip()
    upd = pathlib.Path("/tmp/fleet-scripts/update_templates.py")
    if upd.is_file():
        subprocess.run([sys.executable, str(upd), new_dev], check=False)
    _sync_repo_template_artifacts()
    _git_identity()
    _stage_existing_paths(
        tuple(p for p in RELEASE_STAMP_PATTERNS if p != "CHANGELOG.md")
    )
    _sync_identity_and_stage()
    if (
        subprocess.run(["git", "diff", "--staged", "--quiet"], check=False).returncode
        != 0
    ):
        subprocess.run(
            ["git", "commit", "-m", f"chore(dev): bump to {new_dev} [skip ci]"],
            check=True,
        )
        subprocess.run(["git", "push", "origin", f"HEAD:{ref_name}"], check=True)
    return 0
