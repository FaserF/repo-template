#!/usr/bin/env python3
"""Infra, JSON/YAML validation, and template-drift helper for reusable-ci-core.yml."""

from __future__ import annotations

import glob
import json
import os
import shutil
import subprocess
import sys
from pathlib import Path

__version__ = "12.6.10"


def cmd_detect_matrix() -> int:
    try:
        import yaml  # type: ignore[import-untyped] # noqa: F401
    except ImportError:
        rc = subprocess.run(
            [sys.executable, "-m", "pip", "install", "--quiet", "pyyaml"], check=False
        ).returncode
        if rc != 0:
            subprocess.run(
                [
                    sys.executable,
                    "-m",
                    "pip",
                    "install",
                    "--quiet",
                    "--break-system-packages",
                    "pyyaml",
                ],
                check=False,
            )
    tpl_ref = os.environ.get("TPL_REF", "v11")
    detect = Path("scripts/ci_matrix_detect.py")
    caps = Path("scripts/ci_matrix_capabilities.py")
    paths_mod = Path("scripts/ci_matrix_paths.py")
    if not (detect.is_file() and caps.is_file() and paths_mod.is_file()):
        import urllib.request

        for name in (
            "repo_config.py",
            "ci_matrix_capabilities.py",
            "ci_matrix_paths.py",
            "ci_matrix_detect.py",
        ):
            urllib.request.urlretrieve(
                f"https://raw.githubusercontent.com/FaserF/repo-template/{tpl_ref}/scripts/{name}",
                f"/tmp/{name}",
            )
        detect = Path("/tmp/ci_matrix_detect.py")
    cmd = [
        sys.executable,
        str(detect),
        "--repo-root",
        ".",
        "--project-type",
        os.environ.get("PROJECT_TYPE", "generic"),
        "--tier",
        os.environ.get("REQ_TIER", "auto"),
        "--event",
        os.environ.get("EVENT_NAME", ""),
        "--ref",
        os.environ.get("REF_NAME", ""),
        "--labels",
        os.environ.get("PR_LABELS", ""),
        "--diff-base",
        os.environ.get("BASE_SHA", ""),
        "--github-output",
        os.environ.get("GITHUB_OUTPUT", ""),
        "--pretty",
    ]
    if os.environ.get("IS_DRAFT") == "true":
        cmd.append("--draft")
    if os.environ.get("IS_PRIVATE") == "true":
        cmd.append("--private")
    if os.environ.get("IS_PRERELEASE") == "true":
        cmd.append("--prerelease")
    bump = os.environ.get("BUMP_LEVEL", "").strip()
    if bump:
        cmd.extend(["--bump-level", bump])
    return subprocess.run(cmd, check=False).returncode


def cmd_validate_config() -> int:
    try:
        import yaml  # type: ignore[import-untyped]
    except ImportError:
        yaml = None

    for f in glob.glob("**/*.json", recursive=True):
        if any(x in f for x in (".venv", "node_modules", "dist/")):
            continue
        raw = Path(f).read_bytes()
        enc = "utf-16" if raw.startswith((b"\xff\xfe", b"\xfe\xff")) else "utf-8-sig"
        json.loads(raw.decode(enc))

    if yaml is not None:
        yaml.add_multi_constructor(
            "tag:yaml.org,2002:python/name:",
            lambda _l, _s, _n: None,
            Loader=yaml.SafeLoader,
        )
        yaml.add_multi_constructor("!", lambda _l, _s, _n: None, Loader=yaml.SafeLoader)
        for f in glob.glob("**/*.yaml", recursive=True) + glob.glob(
            "**/*.yml", recursive=True
        ):
            if any(x in f for x in (".venv", "node_modules", "dist/")):
                continue
            yaml.safe_load(Path(f).read_text(encoding="utf-8-sig"))

    try:
        from scripts.repo_config import resolve_repo_config_path
    except ImportError:
        from repo_config import resolve_repo_config_path  # type: ignore[import-not-found,no-redef]

    cfg = resolve_repo_config_path(Path("."))
    if Path("scripts/render_readme.py").is_file() and cfg is not None:
        subprocess.run(
            [sys.executable, "scripts/render_readme.py", "--root", ".", "--check"],
            check=True,
        )
    if Path("scripts/check_readme_parity.py").is_file():
        subprocess.run(
            [sys.executable, "scripts/check_readme_parity.py", "--root", "."],
            check=True,
        )
    if Path(".scripts/sync_shared_base.py").is_file():
        subprocess.run(
            [sys.executable, ".scripts/sync_shared_base.py", "--check"], check=True
        )
    return 0


def cmd_shell_checks() -> int:
    tier = os.environ.get("TIER", "normal")
    if not shutil.which("shellcheck"):
        subprocess.run(["sudo", "apt-get", "update", "-y"], check=False)
        subprocess.run(
            ["sudo", "apt-get", "install", "-y", "shellcheck", "bats"], check=False
        )
    if shutil.which("shellcheck"):
        for root, dirs, files in os.walk("."):
            dirs[:] = [d for d in dirs if d not in (".git", "node_modules")]
            for name in sorted(files):
                if name.endswith(".sh"):
                    path = os.path.join(root, name)
                    res = subprocess.run(
                        ["shellcheck", "--severity=warning", "--shell=bash", path],
                        check=False,
                    )
                    if res.returncode != 0:
                        print(f"::warning::ShellCheck warning in {path}")
    if tier == "full":
        bats_dir = Path("tests/shell")
        if bats_dir.is_dir() and shutil.which("bats"):
            bats_files = sorted(str(p) for p in bats_dir.glob("*.bats"))
            if bats_files:
                subprocess.run(["bats", "--tap", *bats_files], check=True)
        inst = Path("tests/installer/run_tests.sh")
        if inst.is_file():
            inst.chmod(0o755)
            subprocess.run(["bash", str(inst)], check=True)
    return 0


def _load_ci_test_db() -> object:
    """Import scripts/ci_test_db.py locally or fetch from repo-template."""
    here = Path(__file__).resolve().parent
    local = Path("scripts/ci_test_db.py")
    if not local.is_file() and (here / "ci_test_db.py").is_file():
        local = here / "ci_test_db.py"
    if not local.is_file():
        import urllib.request

        tpl_ref = os.environ.get("TPL_REF", "v11")
        tmp_path = Path("/tmp/ci_test_db.py")
        urllib.request.urlretrieve(
            f"https://raw.githubusercontent.com/FaserF/repo-template/{tpl_ref}/scripts/ci_test_db.py",
            tmp_path,
        )
        local = tmp_path
    parent = str(local.resolve().parent)
    if parent not in sys.path:
        sys.path.insert(0, parent)
    import ci_test_db  # type: ignore[import-not-found]

    return ci_test_db


def detect_pgvector_required(repo_root: Path | None = None) -> bool:
    """Detect whether the repository requires a PostgreSQL + pgvector test database."""
    mod = _load_ci_test_db()
    return bool(mod.detect_pgvector_required(repo_root or Path(".")))  # type: ignore[attr-defined]


def main(argv: list[str] | None = None) -> int:
    cmd = (argv or sys.argv[1:] or ["validate-config"])[0]
    if cmd == "detect-matrix":
        return cmd_detect_matrix()
    if cmd == "detect-pgvector":
        required = detect_pgvector_required(Path("."))
        out_path = os.environ.get("GITHUB_OUTPUT", "")
        if out_path:
            with Path(out_path).open("a", encoding="utf-8") as fh:
                fh.write(f"pgvector={'true' if required else 'false'}\n")
        print("true" if required else "false")
        return 0
    if cmd == "validate-config":
        return cmd_validate_config()
    if cmd == "shell-checks":
        return cmd_shell_checks()
    if cmd == "contracts":
        script = Path("scripts/check_ecosystem_contracts.py")
        if script.is_file():
            return subprocess.run(
                [sys.executable, str(script), "--repo-root", "."], check=False
            ).returncode
        return 0
    print(f"Unknown command: {cmd}", file=sys.stderr)
    return 2


if __name__ == "__main__":
    raise SystemExit(main())
