#!/usr/bin/env python3
"""Fast-fail deterministic release preflight checks (< 10s, zero heavy installs).

Verifies:
1. Universal <= 500-line file limit across tracked files (respecting .github/hermes-repo.yml).
2. Home Assistant integration domain alignment between custom_components/*/manifest.json
   and .github/repo-config.yml (ha_integration.domain).
3. .github/workflows/release.yml declares `issues: write` when calling reusable-release.yml.
"""

from __future__ import annotations

import argparse
import json
import re
import subprocess
import sys
from pathlib import Path

_HERE = Path(__file__).resolve().parent
if str(_HERE) not in sys.path:
    sys.path.insert(0, str(_HERE))

try:
    from scripts.check_file_line_limit import check_paths as check_line_limits
except ImportError:
    from check_file_line_limit import check_paths as check_line_limits  # type: ignore[import-not-found,no-redef]

__version__ = "12.6.10"

MAX_FILE_LINES = 500


def _list_tracked_files(repo_root: Path) -> list[str]:
    res = subprocess.run(
        ["git", "ls-files"],
        cwd=str(repo_root),
        capture_output=True,
        text=True,
        encoding="utf-8",
        errors="replace",
        timeout=20,
        check=False,
    )
    if res.returncode != 0:
        return []
    return [line.strip() for line in res.stdout.splitlines() if line.strip()]


def _extract_repo_config_domain(text: str) -> str:
    in_ha_block = False
    ha_indent = -1
    for raw_line in text.splitlines():
        stripped = raw_line.strip()
        if not stripped or stripped.startswith("#"):
            continue
        indent = len(raw_line) - len(raw_line.lstrip(" "))
        if re.match(r"^ha_integration\s*:", stripped):
            in_ha_block = True
            ha_indent = indent
            continue
        if in_ha_block:
            if indent <= ha_indent:
                in_ha_block = False
                continue
            m = re.match(r"^domain\s*:\s*['\"]?([A-Za-z0-9_.-]+)['\"]?", stripped)
            if m:
                return m.group(1).strip()
    return ""


def _check_ha_domain_alignment(repo_root: Path) -> list[str]:
    cc_dir = repo_root / "custom_components"
    rc_path = repo_root / ".github" / "repo-config.yml"
    if not cc_dir.is_dir() or not rc_path.is_file():
        return []
    manifests = sorted(cc_dir.glob("*/manifest.json"))
    if not manifests:
        return []
    issues: list[str] = []
    manifest_domains: set[str] = set()
    for mf in manifests:
        try:
            data = json.loads(mf.read_text(encoding="utf-8"))
        except (OSError, ValueError) as exc:
            issues.append(f"{mf.relative_to(repo_root)}: invalid JSON ({exc})")
            continue
        dom = str(data.get("domain") or "").strip()
        folder = mf.parent.name
        if not dom:
            issues.append(f"{mf.relative_to(repo_root)}: missing 'domain'")
            continue
        manifest_domains.add(dom)
        if dom != folder:
            issues.append(
                f"{mf.relative_to(repo_root)}: domain '{dom}' != folder '{folder}'"
            )
    cfg_domain = _extract_repo_config_domain(rc_path.read_text(encoding="utf-8"))
    if manifest_domains and cfg_domain and cfg_domain not in manifest_domains:
        expected = ", ".join(sorted(manifest_domains))
        issues.append(
            f".github/repo-config.yml: ha_integration.domain '{cfg_domain}' "
            f"does not match custom_components manifest domain(s) ({expected})"
        )
    return issues


def _check_release_permissions(repo_root: Path) -> list[str]:
    rel_wf = repo_root / ".github" / "workflows" / "release.yml"
    if not rel_wf.is_file():
        return []
    text = rel_wf.read_text(encoding="utf-8", errors="replace")
    if "reusable-release.yml" not in text:
        return []
    if not re.search(r"^\s*issues\s*:\s*write\b", text, re.MULTILINE):
        return [
            ".github/workflows/release.yml: calls reusable-release.yml but lacks 'issues: write' permission"
        ]
    return []


_DISALLOWED_ACTION_DEFAULT_CTX_RE = re.compile(
    r"\$\{\{[^}]*\b(?:env|secrets|needs|steps|job|strategy|matrix)\.",
)


def _check_composite_actions(repo_root: Path) -> list[str]:
    actions_dir = repo_root / ".github" / "actions"
    if not actions_dir.is_dir():
        return []
    action_files = sorted(
        p for p in (*actions_dir.glob("*/action.yml"), *actions_dir.glob("*/action.yaml"))
        if p.is_file()
    )
    if not action_files:
        return []
    try:
        import yaml  # type: ignore[import-untyped]
    except ImportError:
        return []
    issues: list[str] = []
    for af in action_files:
        rel = af.relative_to(repo_root).as_posix()
        try:
            data = yaml.safe_load(af.read_text(encoding="utf-8"))
        except (OSError, yaml.YAMLError) as exc:
            issues.append(f"{rel}: invalid YAML ({exc})")
            continue
        if not isinstance(data, dict):
            issues.append(f"{rel}: action manifest must be a YAML mapping")
            continue
        inputs = data.get("inputs") or {}
        if isinstance(inputs, dict):
            for name, spec in inputs.items():
                if not isinstance(spec, dict):
                    continue
                default_val = spec.get("default")
                if isinstance(default_val, str) and _DISALLOWED_ACTION_DEFAULT_CTX_RE.search(default_val):
                    issues.append(
                        f"{rel}: inputs.{name}.default uses disallowed context expression ({default_val.strip()})"
                    )
        runs = data.get("runs") or {}
        if isinstance(runs, dict) and runs.get("using") == "composite":
            for idx, step in enumerate(runs.get("steps") or [], start=1):
                if not isinstance(step, dict):
                    continue
                step_name = step.get("name") or f"step #{idx}"
                if "run" in step and not step.get("shell"):
                    issues.append(
                        f"{rel}: composite step '{step_name}' uses 'run' without explicit 'shell'"
                    )
                uses = str(step.get("uses") or "")
                if uses.startswith("android-actions/setup-android@"):
                    with_cfg = step.get("with") or {}
                    if not isinstance(with_cfg, dict) or not str(with_cfg.get("packages") or "").strip():
                        issues.append(
                            f"{rel}: step '{step_name}' uses android-actions/setup-android without explicit 'with.packages'"
                        )
    return issues


_FORBIDDEN_ANDROID_JDK_IMPORT_RE = re.compile(
    r"^\s*import\s+(?:com\.sun\.|java\.net\.http\.|java\.awt\.|javax\.swing\.)[^\s]*",
    re.MULTILINE,
)


def _check_android_package_jdk_imports(repo_root: Path) -> list[str]:
    pkg_dir = repo_root / "android-packages"
    if not pkg_dir.is_dir():
        return []
    issues: list[str] = []
    for kt_file in sorted(pkg_dir.glob("*/src/main/**/*.kt")):
        rel = kt_file.relative_to(repo_root).as_posix()
        try:
            text = kt_file.read_text(encoding="utf-8")
        except OSError:
            continue
        for m in _FORBIDDEN_ANDROID_JDK_IMPORT_RE.finditer(text):
            issues.append(
                f"{rel}: desktop-only JDK import forbidden in Android-consumed package: {m.group(0).strip()}"
            )
    return issues



_REUSABLE_GROUP_RE = re.compile(r"^concurrency:\s*\n\s*group:\s*(.+)", re.MULTILINE)


def _check_reusable_concurrency_groups(repo_root: Path) -> list[str]:
    wf_dir = repo_root / ".github" / "workflows"
    if not wf_dir.is_dir():
        return []
    issues: list[str] = []
    for wf in sorted(wf_dir.glob("reusable-*.yml")):
        text = wf.read_text(encoding="utf-8", errors="replace")
        m = _REUSABLE_GROUP_RE.search(text)
        if m and m.group(1).strip().startswith("${{"):
            issues.append(
                f"{wf.relative_to(repo_root).as_posix()}: concurrency.group lacks workflow-unique prefix ({m.group(1).strip()})"
            )
    return issues


def run_fast_preflight(repo_root: Path, *, max_lines: int = MAX_FILE_LINES) -> tuple[bool, list[str]]:
    """Run all fast deterministic release invariants and return (ok, issues)."""
    issues: list[str] = []
    tracked = _list_tracked_files(repo_root)
    if tracked:
        violations, cfg_errors = check_line_limits(
            repo_root, tracked, max_lines=max_lines
        )
        issues.extend(cfg_errors)
        for v in violations:
            issues.append(f"{v.path}: {v.lines} lines exceeds {v.limit}-line limit")
    issues.extend(_check_ha_domain_alignment(repo_root))
    issues.extend(_check_release_permissions(repo_root))
    issues.extend(_check_composite_actions(repo_root))
    issues.extend(_check_android_package_jdk_imports(repo_root))
    issues.extend(_check_reusable_concurrency_groups(repo_root))
    return (len(issues) == 0), issues


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description="Fast deterministic release preflight.")
    parser.add_argument("--repo-root", default=".")
    parser.add_argument("--max-lines", type=int, default=MAX_FILE_LINES)
    args = parser.parse_args(argv)

    root = Path(args.repo_root).resolve()
    ok, issues = run_fast_preflight(root, max_lines=args.max_lines)
    if not ok:
        print("Release fast-preflight FAILED:")
        for item in issues:
            print(f"  - {item}")
        return 1
    print("Release fast-preflight PASS (line limits, HA domain, release permissions).")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
