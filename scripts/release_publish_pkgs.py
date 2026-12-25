#!/usr/bin/env python3
"""Python wheel & npm workspace build/align/publish helpers for reusable-release.yml."""

from __future__ import annotations

import argparse
import json
import os
import pathlib
import re
import subprocess
import sys
import tempfile

__version__ = "9.2.1"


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
    if root_toml.is_file() and "[build-system]" in root_toml.read_text(
        encoding="utf-8"
    ):
        roots.append(pathlib.Path("."))
    if tag_ver and re.match(r"^\d+\.\d+\.\d+", tag_ver):
        ver_file = pathlib.Path("VERSION")
        if (
            ver_file.is_file()
            and ver_file.read_text(encoding="utf-8").strip() != tag_ver
        ):
            ver_file.write_text(f"{tag_ver}\n", encoding="utf-8")
            print(f"Aligned VERSION -> {tag_ver}")
    for p in sorted(pathlib.Path(".").glob("packages/*/pyproject.toml")):
        txt = p.read_text(encoding="utf-8")
        if "[build-system]" in txt:
            if tag_ver and re.match(r"^\d+\.\d+\.\d+", tag_ver):
                updated = re.sub(
                    r'(?m)^version\s*=\s*"[^"]+"',
                    f'version = "{tag_ver}"',
                    txt,
                    count=1,
                )
                if updated != txt:
                    p.write_text(updated, encoding="utf-8")
                    print(f"Aligned {p} version -> {tag_ver}")
            roots.append(p.parent)

    files: list[str] = []
    if roots:
        subprocess.run(
            [
                sys.executable,
                "-m",
                "pip",
                "install",
                "--quiet",
                "--upgrade",
                "build",
                "ruff",
                "pytest",
                "pytest-asyncio",
                "pyyaml",
                "aiohttp",
                "httpx",
                "voluptuous",
            ],
            check=True,
        )
        if pathlib.Path("packages").is_dir():
            subprocess.run(
                [sys.executable, "-m", "ruff", "check", "packages/"], check=True
            )
        pkg_tests = [
            t
            for t in (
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
            subprocess.run(
                [sys.executable, "-m", "build", str(r), "--outdir", str(out)],
                check=True,
            )
        files = sorted(str(f) for f in out.glob("*") if f.is_file())
        wheels = [f for f in files if f.endswith(".whl")]
        if wheels:
            with tempfile.TemporaryDirectory() as td:
                venv_py = pathlib.Path(td) / "bin" / "python"
                subprocess.run([sys.executable, "-m", "venv", td], check=True)
                subprocess.run(
                    [
                        str(venv_py),
                        "-m",
                        "pip",
                        "install",
                        "--quiet",
                        "aiohttp",
                        "httpx",
                        "voluptuous",
                    ],
                    check=True,
                )
                subprocess.run(
                    [
                        str(venv_py),
                        "-m",
                        "pip",
                        "install",
                        "--quiet",
                        "--no-deps",
                        *wheels,
                    ],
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
                print(
                    f"Smoke-tested {len(wheels)} wheel(s) and imports in isolated venv."
                )

    _write_gh_output("files", "\n".join(files), multiline=True)
    print(f"Built {len(files)} Python distribution artifact(s).")
    return 0


def cmd_npm_detect() -> int:
    roots: list[str] = []
    for cand in (
        pathlib.Path("package.json"),
        pathlib.Path("frontend-template/package.json"),
    ):
        if cand.is_file():
            data = json.loads(cand.read_text(encoding="utf-8"))
            if data.get("workspaces") or (
                isinstance(data.get("publishConfig"), dict) and not data.get("private")
            ):
                roots.append(str(cand.parent))
    _write_gh_output("has_npm", "true" if roots else "false")
    _write_gh_output("roots", " ".join(roots))
    return 0


def _semver_tup(raw: object) -> tuple[int, int, int] | None:
    m = re.match(r"^[\^~]?(\d+)\.(\d+)\.(\d+)", str(raw or "").strip())
    return (int(m.group(1)), int(m.group(2)), int(m.group(3))) if m else None


def cmd_npm_align() -> int:
    tag_ver = os.environ.get("RELEASE_TAG", "").lstrip("v").strip()
    tag_sv = _semver_tup(tag_ver)
    if not (tag_ver and tag_sv and re.match(r"^\d+\.\d+\.\d+$", tag_ver)):
        return 0
    for root in os.environ.get("NPM_ROOTS", "").split():
        rp = pathlib.Path(root) / "package.json"
        if not rp.is_file():
            continue
        data = json.loads(rp.read_text(encoding="utf-8"))
        root_sv = _semver_tup(data.get("version"))
        if data.get("version") != tag_ver and not (root_sv and root_sv > tag_sv):
            data["version"] = tag_ver
            rp.write_text(json.dumps(data, indent=2) + "\n", encoding="utf-8")
            print(f"Aligned {rp} -> {tag_ver}")
        for ws in data.get("workspaces", []):
            for d in sorted(pathlib.Path(root).glob(ws)):
                wp = d / "package.json"
                if not wp.is_file():
                    continue
                w = json.loads(wp.read_text(encoding="utf-8"))
                changed = False
                w_sv = _semver_tup(w.get("version"))
                if w.get("version") != tag_ver and not (w_sv and w_sv > tag_sv):
                    w["version"] = tag_ver
                    changed = True
                for dep_key in ("dependencies", "peerDependencies"):
                    deps = w.get(dep_key)
                    if isinstance(deps, dict):
                        for k, v in list(deps.items()):
                            if (
                                k.startswith("@faserf/")
                                and isinstance(v, str)
                                and re.match(r"^[\^~]?\d+\.\d+\.\d+$", v)
                            ):
                                v_sv = _semver_tup(v)
                                prefix = v[0] if v[0] in "^~" else ""
                                if v != f"{prefix}{tag_ver}" and not (
                                    v_sv and v_sv > tag_sv
                                ):
                                    deps[k] = f"{prefix}{tag_ver}"
                                    changed = True
                if changed:
                    wp.write_text(json.dumps(w, indent=2) + "\n", encoding="utf-8")
                    print(f"Aligned {wp} -> {tag_ver}")
    return 0


def cmd_npm_publish() -> int:
    for root in os.environ.get("NPM_ROOTS", "").split():
        root_path = pathlib.Path(root)
        root_pkg = json.loads((root_path / "package.json").read_text(encoding="utf-8"))
        targets: list[tuple[pathlib.Path, dict[str, object]]] = []
        if not root_pkg.get("private") and isinstance(
            root_pkg.get("publishConfig"), dict
        ):
            targets.append((root_path, root_pkg))
        for ws in root_pkg.get("workspaces", []):
            for d in sorted(root_path.glob(ws)):
                pj = d / "package.json"
                if pj.is_file():
                    w = json.loads(pj.read_text(encoding="utf-8"))
                    if not w.get("private") and isinstance(
                        w.get("publishConfig"), dict
                    ):
                        targets.append((d, w))
        for t, pkg in targets:
            spec = f"{pkg['name']}@{pkg['version']}"
            check = subprocess.run(
                ["npm", "view", spec, "version"],
                capture_output=True,
                text=True,
                check=False,
            )
            if check.returncode == 0 and check.stdout.strip() == pkg["version"]:
                print(f"Skipping {spec} (already published).")
                continue
            print(f"Publishing {spec} from {t}...")
            pub = subprocess.run(
                ["npm", "publish", "--access", "public"],
                cwd=t,
                capture_output=True,
                text=True,
                check=False,
            )
            if pub.stdout:
                print(pub.stdout)
            if pub.stderr:
                print(pub.stderr)
            if pub.returncode != 0:
                combined = f"{pub.stdout}\n{pub.stderr}"
                if (
                    "E409" in combined
                    or "cannot overwrite existing version" in combined
                ):
                    print(f"Skipping {spec} (409 already published on registry).")
                    continue
                raise subprocess.CalledProcessError(pub.returncode, pub.args)
    return 0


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


_RELEASE_STAMP_PATTERNS: tuple[str, ...] = (
    "custom_components/*/manifest.json",
    "pyproject.toml",
    "package.json",
    "frontend-template/**/package.json",
    "packages/*/package.json",
    "packages/*/pyproject.toml",
    "config.yaml",
    "VERSION",
    "Cargo.toml",
    "CHANGELOG.md",
    "scripts/*.py",
    ".github/template-sync.json",
    ".github/ISSUE_TEMPLATE/*.yml",
    ".github/ISSUE_TEMPLATE/*.yaml",
)


def cmd_git_bump_tag() -> int:
    target_ver = os.environ["TARGET_VER"]
    target_tag = os.environ["TARGET_TAG"]
    ref_name = os.environ["REF_NAME"]
    sys.path.insert(0, "/tmp/fleet-scripts")
    import version_manager  # type: ignore[import-not-found]

    version_manager.write_version(target_ver)
    upd = pathlib.Path("/tmp/fleet-scripts/update_templates.py")
    if upd.is_file():
        subprocess.run([sys.executable, str(upd), target_ver], check=False)
    _git_identity()
    _stage_existing_paths(_RELEASE_STAMP_PATTERNS)
    if (
        subprocess.run(["git", "diff", "--staged", "--quiet"], check=False).returncode
        != 0
    ):
        subprocess.run(
            ["git", "commit", "-m", f"chore(release): {target_tag} [skip ci]"],
            check=True,
        )
    subprocess.run(["git", "tag", "-f", target_tag], check=True)
    subprocess.run(["git", "push", "origin", f"HEAD:{ref_name}"], check=True)
    subprocess.run(["git", "push", "origin", target_tag, "--force"], check=True)
    _write_gh_output("created_tag", target_tag)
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
    # Idempotency guard: if a tag-push re-run triggers after workflow_dispatch already
    # bumped origin/<ref_name> to a -dev version, skip cleanly instead of failing non-fast-forward.
    subprocess.run(
        ["git", "fetch", "origin", ref_name, "--quiet"],
        check=False,
    )
    remote_head = subprocess.run(
        ["git", "rev-parse", f"origin/{ref_name}"],
        capture_output=True,
        text=True,
        check=False,
    )
    local_head = subprocess.run(
        ["git", "rev-parse", "HEAD"],
        capture_output=True,
        text=True,
        check=False,
    )
    if (
        remote_head.returncode == 0
        and local_head.returncode == 0
        and remote_head.stdout.strip() != local_head.stdout.strip()
        and subprocess.run(
            ["git", "merge-base", "--is-ancestor", "HEAD", f"origin/{ref_name}"],
            check=False,
        ).returncode
        == 0
    ):
        print(
            f"post_dev_bump skipped: origin/{ref_name} already moved ahead of {local_head.stdout.strip()[:7]}."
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
    _git_identity()
    _stage_existing_paths(
        tuple(p for p in _RELEASE_STAMP_PATTERNS if p != "CHANGELOG.md")
    )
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
            "py-packages",
            "nuget-packages",
            "nuget-publish",
            "npm-detect",
            "npm-align",
            "npm-pack",
            "npm-publish",
            "mcphub-plugins",
            "combine-files",
            "git-bump-tag",
            "floating-tag",
            "post-dev-bump",
        ),
    )
    args = parser.parse_args(argv)
    from release_publish_nuget import (
        cmd_combine_files,
        cmd_npm_pack,
        cmd_nuget_packages,
        cmd_nuget_publish,
    )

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
