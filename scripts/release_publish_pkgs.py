#!/usr/bin/env python3
"""Python wheel & npm workspace build/align/publish helpers for reusable-release.yml."""

from __future__ import annotations

import argparse
import os
import pathlib
import re
import subprocess
import sys
import tempfile

try:
    from scripts.release_publish_git import (
        RELEASE_STAMP_PATTERNS as _RELEASE_STAMP_PATTERNS,
    )
    from scripts.release_publish_git import (
        _git_identity,
        _stage_existing_paths,
    )
    from scripts.release_publish_git import (
        cmd_floating_tag as _cmd_floating_tag,
    )
    from scripts.release_publish_git import (
        cmd_git_bump_tag as _cmd_git_bump_tag,
    )
    from scripts.release_publish_git import (
        cmd_post_dev_bump as _cmd_post_dev_bump,
    )
    from scripts.release_publish_npm import (
        _semver_tup,
        cmd_npm_align,
        cmd_npm_publish,
    )
    from scripts.release_publish_npm import (
        cmd_npm_detect as _cmd_npm_detect,
    )
    from scripts.release_publish_nuget import (
        cmd_combine_files,
        cmd_npm_pack,
        cmd_nuget_packages,
        cmd_nuget_publish,
    )
except ImportError:
    from release_publish_git import (  # type: ignore[import-not-found,no-redef]
        RELEASE_STAMP_PATTERNS as _RELEASE_STAMP_PATTERNS,
    )
    from release_publish_git import (  # type: ignore[import-not-found,no-redef]
        _git_identity,
        _stage_existing_paths,
    )
    from release_publish_git import (  # type: ignore[import-not-found,no-redef]
        cmd_floating_tag as _cmd_floating_tag,
    )
    from release_publish_git import (  # type: ignore[import-not-found,no-redef]
        cmd_git_bump_tag as _cmd_git_bump_tag,
    )
    from release_publish_git import (  # type: ignore[import-not-found,no-redef]
        cmd_post_dev_bump as _cmd_post_dev_bump,
    )
    from release_publish_npm import (  # type: ignore[import-not-found,no-redef]
        _semver_tup,
        cmd_npm_align,
        cmd_npm_publish,
    )
    from release_publish_npm import (  # type: ignore[import-not-found,no-redef]
        cmd_npm_detect as _cmd_npm_detect,
    )
    from release_publish_nuget import (  # type: ignore[import-not-found,no-redef]
        cmd_combine_files,
        cmd_npm_pack,
        cmd_nuget_packages,
        cmd_nuget_publish,
    )

__version__ = "12.6.10"

__all__ = [
    "_RELEASE_STAMP_PATTERNS",
    "_git_identity",
    "_semver_tup",
    "_stage_existing_paths",
    "_write_gh_output",
    "cmd_combine_files",
    "cmd_floating_tag",
    "cmd_git_bump_tag",
    "cmd_mcphub_plugins",
    "cmd_npm_align",
    "cmd_npm_detect",
    "cmd_npm_pack",
    "cmd_npm_publish",
    "cmd_nuget_packages",
    "cmd_nuget_publish",
    "cmd_post_dev_bump",
    "cmd_py_packages",
    "main",
]


def _write_gh_output(key: str, value: str, multiline: bool = False) -> None:
    gh_out = os.environ.get("GITHUB_OUTPUT")
    if not gh_out:
        return
    with open(gh_out, "a", encoding="utf-8") as fh:
        if multiline:
            fh.write(f"{key}<<EOF_PKG\n{value}\nEOF_PKG\n")
        else:
            fh.write(f"{key}={value}\n")


def cmd_py_packages() -> int:
    tag_ver = os.environ.get("RELEASE_TAG", "").lstrip("v").strip()
    roots: list[pathlib.Path] = []
    root_toml = pathlib.Path("pyproject.toml")
    if root_toml.is_file() and "[build-system]" in root_toml.read_text(encoding="utf-8"):
        roots.append(pathlib.Path("."))
    if tag_ver and re.match(r"^\d+\.\d+\.\d+", tag_ver):
        ver_file = pathlib.Path("VERSION")
        if ver_file.is_file() and ver_file.read_text(encoding="utf-8").strip() != tag_ver:
            ver_file.write_text(f"{tag_ver}\n", encoding="utf-8")
            print(f"Aligned VERSION -> {tag_ver}")
    for p in sorted(pathlib.Path(".").glob("packages/*/pyproject.toml")):
        txt = p.read_text(encoding="utf-8")
        if "[build-system]" in txt:
            if tag_ver and re.match(r"^\d+\.\d+\.\d+", tag_ver):
                updated = re.sub(
                    r'(?m)^version\s*=\s*"[^"]+"', f'version = "{tag_ver}"', txt, count=1
                )
                if updated != txt:
                    p.write_text(updated, encoding="utf-8")
                    print(f"Aligned {p} version -> {tag_ver}")
            roots.append(p.parent)

    files: list[str] = []
    if roots:
        subprocess.run(
            [
                sys.executable, "-m", "pip", "install", "--quiet", "--upgrade",
                "build", "ruff", "pytest", "pytest-asyncio", "pyyaml", "aiohttp", "httpx", "voluptuous",
            ],
            check=True,
        )
        if pathlib.Path("packages").is_dir():
            subprocess.run([sys.executable, "-m", "ruff", "check", "packages/"], check=True)
        pkg_tests = [
            t for t in (
                "tests/test_ha_templates_pkg.py",
                "tests/test_addon_templates.py",
                "tests/test_config_flow_base.py",
                "tests/test_update_base.py",
                "packages/faserf-update-core/tests/test_conformance.py",
            )
            if pathlib.Path(t).is_file()
        ]
        if pkg_tests:
            subprocess.run([sys.executable, "-m", "pytest", *pkg_tests], check=True)
        out = pathlib.Path("dist_py")
        out.mkdir(exist_ok=True)
        for r in roots:
            subprocess.run([sys.executable, "-m", "build", str(r), "--outdir", str(out)], check=True)
        files = sorted(str(f) for f in out.glob("*") if f.is_file())
        wheels = [f for f in files if f.endswith(".whl")]
        if wheels:
            with tempfile.TemporaryDirectory() as td:
                venv_py = pathlib.Path(td) / "bin" / "python"
                subprocess.run([sys.executable, "-m", "venv", td], check=True)
                subprocess.run(
                    [str(venv_py), "-m", "pip", "install", "--quiet", "aiohttp", "httpx", "voluptuous"],
                    check=True,
                )
                subprocess.run(
                    [str(venv_py), "-m", "pip", "install", "--quiet", "--no-deps", *wheels],
                    check=True,
                )
                verify_code = (
                    "import importlib, importlib.metadata\n"
                    "for mod, dist, expected_extras in (\n"
                    "    ('faserf_addon_sdk', 'faserf-addon-sdk', {'test'}),\n"
                    "    ('faserf_ai_core', 'faserf-ai-core', set()),\n"
                    "    ('faserf_ha_templates', 'faserf-ha-templates', {'test', 'lint'}),\n"
                    "):\n"
                    "    try:\n"
                    "        m = importlib.import_module(mod)\n"
                    "    except ImportError:\n"
                    "        continue\n"
                    "    print('OK:', mod, getattr(m, '__file__', ''))\n"
                    "    extras = set(importlib.metadata.metadata(dist).get_all('Provides-Extra') or [])\n"
                    "    missing = expected_extras - extras\n"
                    "    assert not missing, f'{dist} missing wheel extras: {missing} (found: {extras})'\n"
                    "    print('OK:', dist, 'extras=', sorted(extras))\n"
                    "    if mod == 'faserf_ha_templates':\n"
                    "        skip = {'coordinator_base', 'diagnostics_base'}\n"
                    "        for sub in m.__all__:\n"
                    "            if sub in skip: continue\n"
                    "            importlib.import_module(f'{mod}.{sub}')\n"
                    "        print('OK: all standalone faserf_ha_templates submodules')\n"
                )
                subprocess.run([str(venv_py), "-c", verify_code], cwd=td, check=True)
                print(f"Smoke-tested {len(wheels)} wheel(s) and imports in isolated venv.")

    _write_gh_output("files", "\n".join(files), multiline=True)
    print(f"Built {len(files)} Python distribution artifact(s).")
    return 0


def cmd_npm_detect() -> int:
    return _cmd_npm_detect(_write_gh_output)


def cmd_git_bump_tag() -> int:
    return _cmd_git_bump_tag(_write_gh_output)


cmd_floating_tag = _cmd_floating_tag
cmd_post_dev_bump = _cmd_post_dev_bump


def cmd_mcphub_plugins() -> int:
    """Validate, align version, and pack MCPHub custom plugins if present."""
    try:
        from scripts.release_mcphub import run_mcphub_plugins
    except ImportError:
        from release_mcphub import run_mcphub_plugins  # type: ignore[import-not-found,no-redef]
    return run_mcphub_plugins(_write_gh_output)


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument(
        "command",
        choices=(
            "py-packages", "nuget-packages", "nuget-publish",
            "npm-detect", "npm-align", "npm-pack", "npm-publish",
            "mcphub-plugins", "combine-files", "git-bump-tag",
            "floating-tag", "post-dev-bump",
        ),
    )
    args = parser.parse_args(argv)
    dispatch = {
        "py-packages": cmd_py_packages,
        "nuget-packages": cmd_nuget_packages,
        "nuget-publish": cmd_nuget_publish,
        "npm-detect": cmd_npm_detect,
        "npm-align": cmd_npm_align,
        "npm-pack": cmd_npm_pack,
        "npm-publish": cmd_npm_publish,
        "mcphub-plugins": cmd_mcphub_plugins,
        "combine-files": cmd_combine_files,
        "git-bump-tag": cmd_git_bump_tag,
        "floating-tag": cmd_floating_tag,
        "post-dev-bump": cmd_post_dev_bump,
    }
    return dispatch[args.command]()


if __name__ == "__main__":
    raise SystemExit(main())
