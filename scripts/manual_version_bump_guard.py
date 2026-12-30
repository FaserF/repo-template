#!/usr/bin/env python3
"""Detect manual version bumps, downgrade them back, and emit release-trigger metadata."""

from __future__ import annotations

import argparse
import json
import re
import subprocess
from pathlib import Path
from typing import Any

__version__ = "12.6.10"

_SKIP_MARKERS = (
    "🚀 release(",
    "📝 release(",
    "chore(release):",
    "chore(version):",
    "chore(dev):",
    "revert(version):",
    "[skip-version-guard]",
    "[release-bot]",
)
_SEMVER_RE = re.compile(r"^v?(\d+)\.(\d+)\.(\d+)(?:[-+].*)?$")
_YAML_VER_RE = re.compile(r'^(version:\s*)(["\']?)([^"\'\s#]+)(\2)', re.MULTILINE)
_JSON_VER_RE = re.compile(r'("version"\s*:\s*")([^"]+)(")')
_TOML_SEC_RE = re.compile(r"(?ms)(\[(?:project|workspace\.package|package)\].*?^version\s*=\s*\")([^\"]+)(\")")
_CSPROJ_VER_RE = re.compile(r"(<Version>)([^<]+)(</Version>)")


def is_automated_release_commit(commit_msg: str) -> bool:
    """Return True when the commit came from automated release/guard tooling."""
    low = (commit_msg or "").lower()
    return any(m.lower() in low for m in _SKIP_MARKERS)


def parse_semver(ver: str) -> tuple[int, int, int] | None:
    """Parse major.minor.patch from a version string."""
    m = _SEMVER_RE.match(ver.strip())
    if not m:
        return None
    return int(m.group(1)), int(m.group(2)), int(m.group(3))


def infer_bump_level(old_ver: str, new_ver: str) -> str:
    """Infer semantic bump level (major/minor/patch) between two versions."""
    o = parse_semver(old_ver)
    n = parse_semver(new_ver)
    if not o or not n:
        return "patch"
    if n[0] > o[0]:
        return "major"
    if n[1] > o[1]:
        return "minor"
    return "patch"


def is_strict_upgrade(old_ver: str, new_ver: str) -> bool:
    """Return True only if new_ver is strictly greater than old_ver."""
    o = parse_semver(old_ver)
    n = parse_semver(new_ver)
    if o and n:
        return n > o
    return new_ver.strip() != old_ver.strip() and bool(new_ver.strip())


def _is_version_file(rel_path: str) -> bool:
    p = rel_path.replace("\\", "/")
    if p.startswith((".dev/", ".unsupported/", "node_modules/", ".git/")):
        return False
    name = Path(p).name
    if name == "VERSION" and "/" not in p:
        return True
    if name == "manifest.json" and p.startswith("custom_components/"):
        return True
    if name == "config.yaml" and p.count("/") in (0, 1):
        return True
    if name in ("pyproject.toml", "package.json", "pubspec.yaml", "Cargo.toml", "app-identity.json") and "/" not in p:
        return True
    if name == "pyproject.toml" and p.startswith("packages/") and p.count("/") == 2:
        return True
    if p.endswith(".csproj"):
        return True
    return False


def extract_version(rel_path: str, content: str) -> str | None:
    """Extract version string from a supported manifest/version file."""
    name = Path(rel_path).name
    if name == "VERSION":
        val = content.strip().splitlines()[0].strip() if content.strip() else ""
        return val or None
    if name in ("config.yaml", "pubspec.yaml"):
        m = _YAML_VER_RE.search(content)
        return m.group(3) if m else None
    if name in ("manifest.json", "package.json", "app-identity.json"):
        m = _JSON_VER_RE.search(content)
        return m.group(2) if m else None
    if name in ("pyproject.toml", "Cargo.toml"):
        m = _TOML_SEC_RE.search(content)
        return m.group(2) if m else None
    if rel_path.endswith(".csproj"):
        m = _CSPROJ_VER_RE.search(content)
        return m.group(2).strip() if m else None
    return None


def replace_version(rel_path: str, content: str, old_ver: str, target_ver: str) -> str:
    """Replace the version field in content with target_ver, preserving formatting."""
    name = Path(rel_path).name
    if name == "VERSION":
        return f"{target_ver}\n"
    if name in ("config.yaml", "pubspec.yaml"):
        return _YAML_VER_RE.sub(
            lambda m: f"{m.group(1)}{m.group(2)}{target_ver}{m.group(4)}",
            content,
            count=1,
        )
    if name in ("manifest.json", "package.json", "app-identity.json"):
        return _JSON_VER_RE.sub(
            lambda m: f"{m.group(1)}{target_ver}{m.group(3)}", content, count=1
        )
    if name in ("pyproject.toml", "Cargo.toml"):
        return _TOML_SEC_RE.sub(
            lambda m: f"{m.group(1)}{target_ver}{m.group(3)}", content, count=1
        )
    if rel_path.endswith(".csproj"):
        return _CSPROJ_VER_RE.sub(
            lambda m: f"{m.group(1)}{target_ver}{m.group(3)}", content, count=1
        )
    return content


def _git_output(repo_root: Path, *args: str) -> str | None:
    res = subprocess.run(
        ["git", "-C", str(repo_root), *args],
        capture_output=True,
        text=True,
        encoding="utf-8",
        errors="replace",
        check=False,
    )
    if res.returncode != 0:
        return None
    return res.stdout


def detect_and_revert(
    repo_root: Path,
    before_sha: str,
    head_sha: str,
    commit_msg: str,
    apply: bool = True,
) -> dict[str, Any]:
    """Detect manual version bumps across before..head and optionally downgrade files."""
    if is_automated_release_commit(commit_msg):
        return {"triggered": False, "reason": "automated_commit", "reverted_files": []}

    base = before_sha
    if (
        not base
        or base == "0" * 40
        or _git_output(repo_root, "cat-file", "-e", f"{base}^{{commit}}") is None
    ):
        base = f"{head_sha}^"
    diff_out = _git_output(repo_root, "diff", "--name-only", base, head_sha)
    if not diff_out:
        return {"triggered": False, "reason": "no_diff", "reverted_files": []}

    root_version_file = repo_root / "VERSION"
    root_ver = (
        extract_version("VERSION", root_version_file.read_text(encoding="utf-8"))
        if root_version_file.is_file()
        else None
    )
    old_root_content = _git_output(repo_root, "show", f"{base}:VERSION")
    old_root_ver = extract_version("VERSION", old_root_content) if old_root_content else None

    bumps: list[dict[str, str]] = []
    for raw_path in sorted({ln.strip() for ln in diff_out.splitlines() if ln.strip()}):
        rel = raw_path.replace("\\", "/")
        if not _is_version_file(rel):
            continue
        old_content = _git_output(repo_root, "show", f"{base}:{rel}")
        cur_file = repo_root / rel
        if old_content is None or not cur_file.is_file():
            continue
        new_content = cur_file.read_text(encoding="utf-8")
        old_ver = extract_version(rel, old_content)
        new_ver = extract_version(rel, new_content)
        if not old_ver or not new_ver or not is_strict_upgrade(old_ver, new_ver):
            continue
        if (
            rel != "VERSION"
            and root_ver
            and old_root_ver == root_ver
            and new_ver.strip() == root_ver.strip()
        ):
            continue
        if apply:
            cur_file.write_text(
                replace_version(rel, new_content, new_ver, old_ver), encoding="utf-8"
            )
        bumps.append(
            {
                "file": rel,
                "old_version": old_ver,
                "target_version": new_ver,
                "bump_level": infer_bump_level(old_ver, new_ver),
            }
        )

    if not bumps:
        return {"triggered": False, "reason": "no_manual_bump", "reverted_files": []}

    addon_bumps = [
        {**b, "app": b["file"].split("/")[0]}
        for b in bumps
        if b["file"].endswith("/config.yaml") and b["file"].count("/") == 1
    ]
    if addon_bumps:
        return {
            "triggered": True,
            "mode": "addons",
            "addons": addon_bumps,
            "reverted_files": [b["file"] for b in bumps],
        }

    primary = bumps[0]
    return {
        "triggered": True,
        "mode": "repo",
        "old_version": primary["old_version"],
        "target_version": primary["target_version"],
        "bump_level": primary["bump_level"],
        "reverted_files": [b["file"] for b in bumps],
    }


def _write_github_output(path: Path, result: dict[str, Any]) -> None:
    lines = [
        f"triggered={'true' if result.get('triggered') else 'false'}",
        f"mode={result.get('mode', '')}",
        f"old_version={result.get('old_version', '')}",
        f"target_version={result.get('target_version', '')}",
        f"bump_level={result.get('bump_level', 'patch')}",
        f"reverted_files={json.dumps(result.get('reverted_files', []))}",
        f"addons={json.dumps(result.get('addons', []))}",
    ]
    with path.open("a", encoding="utf-8") as fh:
        fh.write("\n".join(lines) + "\n")


def main() -> int:
    parser = argparse.ArgumentParser(description="Manual version bump guard")
    parser.add_argument("--repo-root", type=Path, default=Path("."))
    parser.add_argument("--before", default="")
    parser.add_argument("--head", default="HEAD")
    parser.add_argument("--commit-msg", default="")
    parser.add_argument("--apply", action="store_true")
    parser.add_argument("--github-output", type=Path, default=None)
    parser.add_argument("--json-out", type=Path, default=None)
    args = parser.parse_args()

    result = detect_and_revert(
        repo_root=args.repo_root.resolve(),
        before_sha=args.before,
        head_sha=args.head,
        commit_msg=args.commit_msg,
        apply=args.apply,
    )
    if args.github_output:
        _write_github_output(args.github_output, result)
    if args.json_out:
        args.json_out.write_text(json.dumps(result, indent=2), encoding="utf-8")
    print(json.dumps(result))
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
