#!/usr/bin/env python3
"""NuGet package build/test/pack/publish & release asset aggregation helpers."""

from __future__ import annotations

import argparse
import json
import os
import pathlib
import re
import subprocess

__version__ = "12.6.10"


def _write_gh_output(key: str, value: str, multiline: bool = False) -> None:
    gh_out = os.environ.get("GITHUB_OUTPUT")
    if not gh_out:
        return
    with open(gh_out, "a", encoding="utf-8") as fh:
        if multiline:
            fh.write(f"{key}<<EOF_PKG\n{value}\nEOF_PKG\n")
        else:
            fh.write(f"{key}={value}\n")


def cmd_nuget_packages() -> int:
    """Build, test, and pack all IsPackable .csproj packages under packages/."""
    tag_ver = os.environ.get("RELEASE_TAG", "").lstrip("vV").strip()
    base_ver = tag_ver.split("-")[0].split("+")[0] if tag_ver else ""
    csproj_files = sorted(pathlib.Path(".").glob("packages/*/*.csproj"))
    packable = [
        p
        for p in csproj_files
        if "<IsPackable>true</IsPackable>" in p.read_text(encoding="utf-8")
        and not p.name.endswith(".Tests.csproj")
    ]

    files: list[str] = []
    if packable:
        out = pathlib.Path("dist_nuget")
        out.mkdir(exist_ok=True)
        for test_proj in sorted(pathlib.Path(".").glob("packages/*.Tests/*.csproj")):
            subprocess.run(
                ["dotnet", "test", str(test_proj), "-c", "Release"], check=True
            )
        for proj in packable:
            cmd = ["dotnet", "pack", str(proj), "-c", "Release", "-o", str(out)]
            if base_ver and re.match(r"^\d+\.\d+\.\d+$", base_ver):
                cmd.append(f"-p:PackageVersion={tag_ver}")
            subprocess.run(cmd, check=True)
        files = sorted(str(f) for f in out.glob("*.nupkg") if f.is_file())

    _write_gh_output("files", "\n".join(files), multiline=True)
    print(f"Built {len(files)} NuGet package artifact(s).")
    return 0


def cmd_nuget_publish() -> int:
    """Push packed .nupkg artifacts in dist_nuget/ to GitHub Packages."""
    token = os.environ.get("GITHUB_TOKEN", "").strip()
    owner = os.environ.get("GITHUB_REPOSITORY_OWNER", "FaserF").strip() or "FaserF"
    if not token:
        print("GITHUB_TOKEN not set; skipping NuGet publish.")
        return 0
    nupkgs = sorted(pathlib.Path("dist_nuget").glob("*.nupkg"))
    if not nupkgs:
        print("No .nupkg files found in dist_nuget/.")
        return 0
    source = f"https://nuget.pkg.github.com/{owner}/index.json"
    for pkg in nupkgs:
        print(f"Publishing {pkg.name} to {source}...")
        subprocess.run(
            [
                "dotnet",
                "nuget",
                "push",
                str(pkg),
                "--source",
                source,
                "--api-key",
                token,
                "--skip-duplicate",
            ],
            check=True,
        )
    return 0


def cmd_npm_pack() -> int:
    """Create .tgz release tarballs for all publishable npm workspaces/packages."""
    out = pathlib.Path("dist_npm")
    out.mkdir(exist_ok=True)
    for root in os.environ.get("NPM_ROOTS", "").split():
        root_path = pathlib.Path(root)
        root_pkg = json.loads((root_path / "package.json").read_text(encoding="utf-8"))
        targets: list[pathlib.Path] = []
        if not root_pkg.get("private") and isinstance(
            root_pkg.get("publishConfig"), dict
        ):
            targets.append(root_path)
        for ws in root_pkg.get("workspaces", []):
            for d in sorted(root_path.glob(ws)):
                pj = d / "package.json"
                if pj.is_file():
                    w = json.loads(pj.read_text(encoding="utf-8"))
                    if not w.get("private") and isinstance(
                        w.get("publishConfig"), dict
                    ):
                        targets.append(d)
        for t in targets:
            subprocess.run(
                ["npm", "pack", "--pack-destination", str(out.resolve())],
                cwd=t,
                check=True,
            )
    files = sorted(str(f) for f in out.glob("*.tgz") if f.is_file())
    _write_gh_output("files", "\n".join(files), multiline=True)
    print(f"Packed {len(files)} npm tarball artifact(s).")
    return 0


def cmd_combine_files() -> int:
    """Combine newline-separated artifact env vars into a deduplicated output."""
    seen: set[str] = set()
    combined: list[str] = []
    for var in (
        "FILES_EXTRA",
        "FILES_JELLYFIN",
        "FILES_HACS",
        "FILES_PY",
        "FILES_NUGET",
        "FILES_NPM",
        "FILES_THEME",
        "FILES_MCPHUB",
    ):
        for line in os.environ.get(var, "").splitlines():
            for token in line.strip().split():
                if token and token not in seen:
                    seen.add(token)
                    combined.append(token)
    _write_gh_output("files", "\n".join(combined), multiline=True)
    print(f"Combined {len(combined)} release artifact path(s).")
    return 0


def remote_branch_moved_ahead(ref_name: str) -> str | None:
    """Return short local HEAD SHA if origin/<ref_name> already contains HEAD as a strict ancestor."""
    subprocess.run(["git", "fetch", "origin", ref_name, "--quiet"], check=False)
    r_head = subprocess.run(
        ["git", "rev-parse", f"origin/{ref_name}"],
        capture_output=True,
        text=True,
        check=False,
    )
    l_head = subprocess.run(
        ["git", "rev-parse", "HEAD"], capture_output=True, text=True, check=False
    )
    if (
        r_head.returncode == l_head.returncode == 0
        and r_head.stdout.strip() != l_head.stdout.strip()
        and subprocess.run(
            ["git", "merge-base", "--is-ancestor", "HEAD", f"origin/{ref_name}"],
            check=False,
        ).returncode
        == 0
    ):
        return l_head.stdout.strip()[:7]
    return None


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument(
        "command",
        choices=("nuget-packages", "nuget-publish", "npm-pack", "combine-files"),
    )
    args = parser.parse_args(argv)
    dispatch = {
        "nuget-packages": cmd_nuget_packages,
        "nuget-publish": cmd_nuget_publish,
        "npm-pack": cmd_npm_pack,
        "combine-files": cmd_combine_files,
    }
    return dispatch[args.command]()


if __name__ == "__main__":
    raise SystemExit(main())
