#!/usr/bin/env python3
"""Single-source-of-truth version stamper for FaserF/repo-template.

Reads ``VERSION`` at the repository root and ensures lockstep versions across:
  - ``pyproject.toml`` and all 5 Python SDK ``packages/*/pyproject.toml``
    (including internal ``faserf-update-core>=X.Y.Z`` pins)
  - ``packages/FaserF.Jellyfin.Common/FaserF.Jellyfin.Common.csproj``
  - ``frontend-template/package.json``, all ``frontend-template/*/package.json``
    (9 workspace packages + ``showcase``), ``scaffold/{,addon-ui/,jellyfin-ui/}package.json.template``
  - ``pages-template/package.json`` & ``website-template/package.json``
  - ``frontend-template/shared-tokens/faserf-tokens.json`` & ``faserf-meta.json``
  - internal ``@faserf/*`` dependency / peerDependency ranges (``^<major.minor.patch>``)
  - ``scripts/*.py`` top-level ``__version__``
  - ``scripts/fleet_sync/constants.py`` ``TEMPLATE_VERSION``, ``TEMPLATE_MAJOR``, ``TEMPLATE_RELEASE_FALLBACK``
  - Template version headers/titles in ``docs/*.md`` (without breaking frontmatter)

Usage:
  python scripts/version_stamp.py           # write mode
  python scripts/version_stamp.py --check   # CI check mode (exit 1 on drift)
"""

from __future__ import annotations

import argparse
import json
import re
import sys
from pathlib import Path

__version__ = "12.6.10"

REPO_ROOT = Path(__file__).resolve().parent.parent
DEP_SECTIONS = (
    "dependencies",
    "devDependencies",
    "peerDependencies",
    "optionalDependencies",
)


def read_target_version(root: Path = REPO_ROOT) -> str:
    """Read and validate the SemVer version from ``VERSION``."""
    ver = (root / "VERSION").read_text(encoding="utf-8").strip()
    if not re.fullmatch(r"\d+\.\d+\.\d+(?:[-+][0-9A-Za-z.-]+)?", ver):
        raise ValueError(f"Invalid SemVer in VERSION file: {ver!r}")
    return ver


def major_tag(version: str) -> str:
    """Return floating major tag (e.g. ``5.0.0`` -> ``v5``)."""
    return f"v{version.split('.', 1)[0]}"


PYTHON_SDK_DIRS = (
    "faserf-addon-sdk",
    "faserf-ai-core",
    "faserf-ctl",
    "faserf-ha-templates",
    "faserf-update-core",
)


def _package_json_targets(root: Path) -> list[Path]:
    candidates: list[Path] = [
        root / "frontend-template" / "package.json",
        root / "frontend-template" / "scaffold" / "package.json.template",
        root / "frontend-template" / "scaffold" / "addon-ui" / "package.json.template",
        root / "frontend-template" / "scaffold" / "jellyfin-ui" / "package.json.template",
        root / "pages-template" / "package.json",
        root / "website-template" / "package.json",
    ]
    fe_dir = root / "frontend-template"
    if fe_dir.is_dir():
        for child in sorted(fe_dir.iterdir()):
            pkg = child / "package.json"
            if child.is_dir() and pkg.is_file():
                candidates.append(pkg)
    return [p for p in candidates if p.is_file()]


def _semver_tuple(raw: str) -> tuple[int, int, int] | None:
    m = re.match(r"^[\^~]?(\d+)\.(\d+)\.(\d+)", str(raw).strip())
    return (int(m.group(1)), int(m.group(2)), int(m.group(3))) if m else None


def _stamp_package_json(path: Path, version: str, check: bool) -> list[str]:
    """Check or update ``version`` and internal ``@faserf/*`` ranges in a package.json."""
    raw = path.read_text(encoding="utf-8")
    data = json.loads(raw)
    if not isinstance(data, dict):
        return []
    drift: list[str] = []
    rel = path.relative_to(path.anchor) if path.is_absolute() else path
    rel_name = str(rel)
    target_tup = _semver_tuple(version)
    cur_ver = str(data.get("version") or "")
    cur_tup = _semver_tuple(cur_ver)
    is_ahead = bool(cur_tup and target_tup and cur_tup > target_tup)
    if cur_ver != version and not is_ahead:
        drift.append(f"{rel_name}: version {data.get('version')!r} != {version!r}")
        data["version"] = version

    target_range = f"^{version}"
    for section in DEP_SECTIONS:
        deps = data.get(section)
        if not isinstance(deps, dict):
            continue
        for dep_name, dep_spec in list(deps.items()):
            if not dep_name.startswith("@faserf/") or not isinstance(dep_spec, str):
                continue
            if dep_spec.startswith(("file:", "workspace:", "link:", "git+")):
                continue
            dep_tup = _semver_tuple(dep_spec)
            dep_ahead = bool(dep_tup and target_tup and dep_tup > target_tup)
            if dep_spec != target_range and not dep_ahead:
                drift.append(
                    f"{rel_name}: {section}.{dep_name} {dep_spec!r} != {target_range!r}"
                )
                deps[dep_name] = target_range

    if drift and not check:
        path.write_text(json.dumps(data, indent=2) + "\n", encoding="utf-8")
    return drift


def _stamp_regex(
    path: Path,
    pattern: str,
    replacement: str,
    label: str,
    check: bool,
    *,
    count: int = 1,
) -> list[str]:
    if not path.is_file():
        return []
    text = path.read_text(encoding="utf-8")
    new_text, hits = re.subn(pattern, replacement, text, count=count, flags=re.MULTILINE)
    if hits == 0 or new_text == text:
        return []
    if not check:
        path.write_text(new_text, encoding="utf-8")
    return [f"{path.name}: {label} drift"]


def _stamp_token_json(root: Path, version: str, check: bool) -> list[str]:
    """Update version fields in shared-tokens JSON metadata files."""
    drift: list[str] = []
    tokens_json = root / "frontend-template" / "shared-tokens" / "faserf-tokens.json"
    if tokens_json.is_file():
        data = json.loads(tokens_json.read_text(encoding="utf-8"))
        meta = data.get("meta")
        if isinstance(meta, dict) and meta.get("version") != version:
            drift.append(
                f"frontend-template/shared-tokens/faserf-tokens.json: meta.version {meta.get('version')!r} != {version!r}"
            )
            if not check:
                major_minor = ".".join(version.split(".")[:2])
                meta["version"] = version
                desc = meta.get("description")
                if isinstance(desc, str):
                    meta["description"] = re.sub(r"\bv\d+\.\d+\b", f"v{major_minor}", desc)
                tokens_json.write_text(
                    json.dumps(data, ensure_ascii=False, separators=(",", ":")) + "\n", encoding="utf-8"
                )

    meta_json = root / "frontend-template" / "shared-tokens" / "faserf-meta.json"
    if meta_json.is_file():
        data = json.loads(meta_json.read_text(encoding="utf-8"))
        if isinstance(data, dict) and data.get("version") != version:
            drift.append(
                f"frontend-template/shared-tokens/faserf-meta.json: version {data.get('version')!r} != {version!r}"
            )
            if not check:
                data["version"] = version
                meta_json.write_text(json.dumps(data, indent=2) + "\n", encoding="utf-8")
    return drift


def _stamp_doc_headers(root: Path, version: str, check: bool) -> list[str]:
    """Update version headers/titles in docs markdown files without breaking frontmatter."""
    docs_dir = root / "docs"
    if not docs_dir.is_dir():
        return []
    drift: list[str] = []
    header_re = re.compile(
        r"^(# .*(?:repo-template|Design System|Frontend UI|@faserf/\w+).*?[—-]\s*v)(\d+\.\d+\.\d+)\b",
        re.MULTILINE | re.IGNORECASE,
    )
    fm_title_re = re.compile(
        r"^(title:.*?\(v)(\d+\.\d+\.\d+)(\).*)$",
        re.MULTILINE,
    )
    for md in sorted(docs_dir.glob("*.md")):
        text = md.read_text(encoding="utf-8")
        new_text = header_re.sub(rf"\g<1>{version}", text)
        if new_text.startswith("---\n"):
            end_idx = new_text.find("\n---\n", 4)
            if end_idx != -1:
                fm = new_text[: end_idx + 5]
                body = new_text[end_idx + 5 :]
                new_fm = fm_title_re.sub(rf"\g<1>{version}\g<3>", fm)
                new_text = new_fm + body
        if new_text != text:
            drift.append(f"docs/{md.name}: heading/title version != v{version}")
            if not check:
                md.write_text(new_text, encoding="utf-8")
    return drift


def stamp_all(root: Path = REPO_ROOT, check: bool = False) -> list[str]:
    """Run all version checks/stamps and return a list of drift descriptions."""
    version = read_target_version(root)
    major = version.split(".", 1)[0]
    mtag = major_tag(version)
    fallback_release = f"{major}.0.0"
    drift: list[str] = []

    for pkg in _package_json_targets(root):
        rel_items = _stamp_package_json(pkg, version, check=check)
        for item in rel_items:
            try:
                rel_p = pkg.relative_to(root).as_posix()
                drift.append(item.split(": ", 1)[-1].replace("", "", 0))
                drift[-1] = f"{rel_p}: {drift[-1]}"
            except ValueError:
                drift.append(item)

    drift.extend(_stamp_token_json(root, version, check=check))
    drift.extend(
        _stamp_regex(
            root / "pyproject.toml",
            r'^(version\s*=\s*")[^"]+(")',
            rf"\g<1>{version}\g<2>",
            f"version != {version}",
            check=check,
        )
    )
    for sdk_name in PYTHON_SDK_DIRS:
        sdk_toml = root / "packages" / sdk_name / "pyproject.toml"
        for item in _stamp_regex(
            sdk_toml,
            r'^(version\s*=\s*")[^"]+(")',
            rf"\g<1>{version}\g<2>",
            f"version != {version}",
            check=check,
        ):
            drift.append(f"packages/{sdk_name}/{item}")
        for item in _stamp_regex(
            sdk_toml,
            r'(faserf-update-core>=)\d+\.\d+\.\d+(?:[-+][0-9A-Za-z.-]+)?',
            rf"\g<1>{version}",
            f"faserf-update-core pin != >={version}",
            check=check,
            count=0,
        ):
            drift.append(f"packages/{sdk_name}/{item}")

    csproj = root / "packages" / "FaserF.Jellyfin.Common" / "FaserF.Jellyfin.Common.csproj"
    for item in _stamp_regex(
        csproj,
        r"(<Version>)[^<]+(</Version>)",
        rf"\g<1>{version}\g<2>",
        f"<Version> != {version}",
        check=check,
    ):
        drift.append(f"packages/FaserF.Jellyfin.Common/{item}")

    scripts_dir = root / "scripts"
    if scripts_dir.is_dir():
        for py_file in sorted(scripts_dir.glob("*.py")):
            drift.extend(
                _stamp_regex(
                    py_file,
                    r'^(__version__\s*=\s*")[^"]+(")',
                    rf"\g<1>{version}\g<2>",
                    f"__version__ != {version}",
                    check=check,
                )
            )
    constants_py = root / "scripts" / "fleet_sync" / "constants.py"
    drift.extend(
        _stamp_regex(
            constants_py,
            r'^(TEMPLATE_VERSION\s*=\s*")[^"]+(")',
            rf"\g<1>{mtag}\g<2>",
            f"TEMPLATE_VERSION != {mtag}",
            check=check,
        )
    )
    drift.extend(
        _stamp_regex(
            constants_py,
            r"^(TEMPLATE_MAJOR\s*=\s*)\d+",
            rf"\g<1>{major}",
            f"TEMPLATE_MAJOR != {major}",
            check=check,
        )
    )
    drift.extend(
        _stamp_regex(
            constants_py,
            r'^(TEMPLATE_RELEASE_FALLBACK\s*=\s*")[^"]+(")',
            rf"\g<1>{fallback_release}\g<2>",
            f"TEMPLATE_RELEASE_FALLBACK != {fallback_release}",
            check=check,
        )
    )
    drift.extend(_stamp_doc_headers(root, version, check=check))
    drift.extend(_stamp_workflow_template_refs(root, mtag, check=check))
    return drift


def _stamp_workflow_template_refs(
    root: Path, mtag: str, check: bool = False
) -> list[str]:
    """Stamp major-tag template_ref defaults, fallbacks, and raw URLs in workflows."""
    wf_dir = root / ".github" / "workflows"
    if not wf_dir.is_dir():
        return []
    drift: list[str] = []
    inline_patterns = (
        re.compile(r'(template_ref:\s*["\'])v\d+(["\'])'),
        re.compile(
            r'((?:inputs\.template_ref|process\.env\.TPL_REF)\s*\|\|\s*["\'])v\d+(["\'])'
        ),
        re.compile(r"(raw\.githubusercontent\.com/FaserF/repo-template/)v\d+(/)"),
        re.compile(
            r'(get\("template_ref",\s*")v\d+("\)\s+if\s+p\.is_file\(\)\s+else\s+")v\d+(")'
        ),
    )
    default_re = re.compile(r'^([ \t]+default:\s*["\'])v\d+(["\'].*)$')
    key_re = re.compile(r"^([ \t]*)template_ref:\s*$")
    for wf in sorted(wf_dir.glob("*.y*ml")):
        text = wf.read_text(encoding="utf-8")
        # O(N) line-by-line update for multi-line `template_ref:\n  ...\n  default: "vN"` blocks
        out_lines: list[str] = []
        in_tpl_indent: int | None = None
        for line in text.splitlines(keepends=True):
            if in_tpl_indent is not None:
                stripped = line.lstrip(" \t")
                cur_indent = len(line) - len(stripped)
                if stripped.strip() and cur_indent <= in_tpl_indent:
                    in_tpl_indent = None
                else:
                    m_def = default_re.match(line.rstrip("\r\n"))
                    if m_def:
                        eol = line[len(line.rstrip("\r\n")) :]
                        line = f"{m_def.group(1)}{mtag}{m_def.group(2)}{eol}"
                        in_tpl_indent = None
            else:
                m_key = key_re.match(line.rstrip("\r\n"))
                if m_key:
                    in_tpl_indent = len(m_key.group(1))
            out_lines.append(line)
        updated = "".join(out_lines)
        for pat in inline_patterns:
            if pat.groups == 3:
                updated = pat.sub(rf"\g<1>{mtag}\g<2>{mtag}\g<3>", updated)
            else:
                updated = pat.sub(rf"\g<1>{mtag}\g<2>", updated)
        if updated != text:
            rel = wf.relative_to(root).as_posix()
            drift.append(f"{rel}: template_ref != {mtag}")
            if not check:
                wf.write_text(updated, encoding="utf-8")
    return drift


def main() -> int:
    parser = argparse.ArgumentParser(
        description="Stamp or verify lockstep versions from VERSION."
    )
    parser.add_argument(
        "--check",
        action="store_true",
        help="Check mode: exit non-zero if any file drifts from VERSION.",
    )
    parser.add_argument(
        "--root",
        type=Path,
        default=REPO_ROOT,
        help="Repository root directory (default: auto-detected).",
    )
    args = parser.parse_args()

    version = read_target_version(args.root)
    drift = stamp_all(root=args.root, check=args.check)
    if args.check:
        if drift:
            print(
                f"Version drift detected (target VERSION={version}):",
                file=sys.stderr,
            )
            for item in drift:
                print(f"  - {item}", file=sys.stderr)
            return 1
        print(f"OK: all versioned targets match VERSION={version}.")
        return 0

    if drift:
        print(f"Stamped {len(drift)} field(s) to VERSION={version}:")
        for item in drift:
            print(f"  - {item}")
    else:
        print(f"Already up to date (VERSION={version}).")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
