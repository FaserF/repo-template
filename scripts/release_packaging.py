#!/usr/bin/env python3
"""Release packaging helpers extracted from reusable-release.yml."""

from __future__ import annotations

import argparse
import datetime
import glob
import hashlib
import json
import os
import re
import shutil
import subprocess
import urllib.request
import zipfile
from pathlib import Path

__version__ = "12.5.3"


def _write_gh_output(key: str, value: str, multiline: bool = False) -> None:
    gh_out = os.environ.get("GITHUB_OUTPUT")
    if not gh_out:
        return
    with open(gh_out, "a", encoding="utf-8") as fh:
        if multiline:
            fh.write(f"{key}<<EOF_REL\n{value}\nEOF_REL\n")
        else:
            fh.write(f"{key}={value}\n")


def cmd_deprecation_notice() -> int:
    repo = os.environ.get("REPO", "")
    token = os.environ.get("GH_TOKEN", "")
    if not repo:
        return 0
    headers = {"Accept": "application/vnd.github+json"}
    if token:
        headers["Authorization"] = f"Bearer {token}"
    req = urllib.request.Request(
        f"https://api.github.com/repos/{repo}", headers=headers
    )
    try:
        with urllib.request.urlopen(req, timeout=15) as resp:
            data = json.loads(resp.read().decode("utf-8"))
    except Exception as exc:  # noqa: BLE001
        print(f"Could not query repo topics: {exc}")
        return 0

    topics = [str(t).lower() for t in (data.get("topics") or [])]
    if "deprecated" not in topics:
        return 0

    owner = repo.split("/")[0] if "/" in repo else "FaserF"
    moved = next(
        (t[len("moved-to-") :] for t in topics if t.startswith("moved-to-")), ""
    )
    target = f"{owner}/{moved}" if moved and "/" not in moved else moved
    target_link = (
        f"[`{target}`](https://github.com/{target})"
        if target
        else "the unified successor repository"
    )
    banner = (
        "> [!CAUTION]\n"
        "> **This repository is deprecated and no longer receives feature updates.**\n"
        f"> Please migrate to {target_link} (existing installations migrate automatically).\n\n"
    )
    body_file = Path("/tmp/gh_release_body.md")
    if body_file.is_file():
        body_txt = body_file.read_text(encoding="utf-8")
        if "This repository is deprecated" not in body_txt:
            body_file.write_text(banner + body_txt, encoding="utf-8")
    cl_file = Path("CHANGELOG.md")
    if cl_file.is_file():
        cl_txt = cl_file.read_text(encoding="utf-8")
        if "This repository is deprecated" not in cl_txt[:600]:
            lines = cl_txt.splitlines(keepends=True)
            idx = next(
                (i + 1 for i, line in enumerate(lines) if line.startswith("## ")), 0
            )
            lines.insert(idx, "\n" + banner)
            cl_file.write_text("".join(lines), encoding="utf-8")
    print(f"Injected dynamic deprecation notice (target={target or 'none'})")
    return 0


def cmd_hacs_zip() -> int:
    files_out = ""
    hacs_path = Path("hacs.json")
    if hacs_path.is_file():
        hacs_cfg = json.loads(hacs_path.read_text(encoding="utf-8"))
        if hacs_cfg.get("zip_release"):
            manifests = glob.glob("custom_components/*/manifest.json")
            if manifests:
                manifest_path = Path(manifests[0])
                manifest_data = json.loads(manifest_path.read_text(encoding="utf-8"))
                domain = manifest_data["domain"]
                expected_ver = os.environ.get("TARGET_VER", "").lstrip("vV")
                actual_ver = str(manifest_data.get("version", "")).lstrip("vV")
                if expected_ver and actual_ver != expected_ver:
                    print(
                        f"::warning::Manifest version mismatch in {manifests[0]}: expected {expected_ver!r}, found {actual_ver!r}; syncing manifest in zip."
                    )
                    manifest_data["version"] = actual_ver = expected_ver
                    manifest_path.write_text(
                        json.dumps(manifest_data, indent=2) + "\n", encoding="utf-8"
                    )
                if "-dev" in actual_ver.lower() and os.environ.get(
                    "IS_PRERELEASE", ""
                ).lower() not in ("true", "1"):
                    raise ValueError(f"Stable HACS zip has dev version {actual_ver!r}")
                zip_name = hacs_cfg.get("filename") or f"{domain}.zip"
                comp_dir = manifest_path.parent
                with zipfile.ZipFile(zip_name, "w", zipfile.ZIP_DEFLATED) as zf:
                    for p in sorted(comp_dir.rglob("*")):
                        if (
                            p.is_file()
                            and "__pycache__" not in p.parts
                            and p.suffix != ".pyc"
                        ):
                            zf.write(p, p.relative_to(comp_dir))
                files_out = zip_name
                print(
                    f"Packaged HACS release archive: {zip_name} (version {actual_ver})"
                )
    _write_gh_output("files", files_out)
    return 0


def _format_jellyfin_changelog(raw_md: str, fallback: str) -> str:
    bullets: list[str] = []
    for line in raw_md.splitlines():
        s = line.strip()
        if not s or s.startswith(("#", ">", "![", "**Affected")):
            continue
        if s.startswith(("- ", "* ")):
            item = s[2:].strip()
            item = re.sub(r"\s*\(\[[0-9a-f]{7,}\]\([^)]+\)\)", "", item)
            item = re.sub(r"\[([^\]]+)\]\([^)]+\)", r"\1", item)
            item = re.sub(r"\*\*([^:*]+):\*\*\s*", r"\1: ", item)
            low = item.lower()
            if any(
                k in low
                for k in (
                    "dependency dashboard",
                    "update dependency",
                    "update actions/",
                    "deps:",
                    "ci:",
                    "chore(release)",
                )
            ):
                continue
            bullets.append(f"- {item}")
    return "\n".join(bullets[:12]) if bullets else fallback


def cmd_jellyfin_zip() -> int:
    raw_ver = os.environ["TARGET_VER"].lstrip("vV")
    tag = os.environ["TARGET_TAG"]
    repo = os.environ["GITHUB_REPOSITORY"]
    base_ver = raw_ver.split("-")[0].split("+")[0]
    parts = [re.sub(r"[^0-9]", "", p) or "0" for p in base_ver.split(".")]
    while len(parts) < 4:
        parts.append("0")
    ver4 = ".".join(parts[:4])

    changelog = f"Release {raw_ver}"
    body_file = Path("/tmp/gh_release_body.md")
    if body_file.is_file():
        changelog = _format_jellyfin_changelog(
            body_file.read_text(encoding="utf-8"), changelog
        )
    now_iso = datetime.datetime.now(datetime.UTC).strftime("%Y-%m-%dT%H:%M:%SZ")

    meta_path = Path("meta.json")
    meta = json.loads(meta_path.read_text(encoding="utf-8"))
    meta["version"] = ver4
    meta["changelog"] = changelog
    meta["timestamp"] = now_iso

    cfg_override = os.environ.get("NUGET_CONFIG_OVERRIDE", "").strip()
    restore_cmd = [
        "dotnet",
        "restore",
        *(["--configfile", cfg_override] if cfg_override else []),
    ]
    subprocess.run(restore_cmd, check=True)
    subprocess.run(
        [
            "dotnet",
            "build",
            "-c",
            "Release",
            "--no-restore",
            f"-p:Version={ver4}",
            f"-p:AssemblyVersion={ver4}",
            f"-p:FileVersion={ver4}",
        ],
        check=True,
    )

    manifest_path = Path("manifest.json")
    manifest = json.loads(manifest_path.read_text(encoding="utf-8"))
    zip_name = "plugin.zip"
    guid = str(meta.get("guid", "")).lower()
    for entry in manifest:
        if str(entry.get("guid", "")).lower() == guid and entry.get("versions"):
            src_url = entry["versions"][0].get("sourceUrl", "")
            if src_url.endswith(".zip"):
                zip_name = Path(src_url).name
                break

    dist = Path("dist_jf")
    if dist.exists():
        shutil.rmtree(dist)
    dist.mkdir(parents=True)
    plugin_proj = sorted(
        p
        for p in Path(".").glob("Jellyfin.Plugin.*")
        if p.is_dir() and not p.name.endswith(".Tests")
    )[0]
    out_dir = sorted((plugin_proj / "bin" / "Release").glob("net*"))[0]
    bundled_dlls: set[str] = set()
    for ext in ("*.dll", "*.pdb"):
        for f in out_dir.glob(ext):
            if ext == "*.dll" and f.name.startswith(
                (
                    "Jellyfin.Controller",
                    "Jellyfin.Model",
                    "Jellyfin.Data",
                    "Jellyfin.Extensions",
                    "Jellyfin.Database",
                    "MediaBrowser.",
                )
            ):
                continue
            shutil.copy2(f, dist / f.name)
            if ext == "*.dll":
                bundled_dlls.add(f.name)
    for png in plugin_proj.glob("*.png"):
        shutil.copy2(png, dist / png.name)

    existing_assemblies = meta.get("assemblies")
    if isinstance(existing_assemblies, list):
        merged_assemblies = sorted(
            {str(a) for a in existing_assemblies if a} | bundled_dlls
        )
        meta["assemblies"] = merged_assemblies
    elif bundled_dlls:
        meta["assemblies"] = sorted(bundled_dlls)

    meta_path.write_text(
        json.dumps(meta, indent=2, ensure_ascii=False) + "\n", encoding="utf-8"
    )
    shutil.copy2(meta_path, dist / "meta.json")

    with zipfile.ZipFile(zip_name, "w", zipfile.ZIP_DEFLATED) as zf:
        for f in sorted(dist.rglob("*")):
            if f.is_file():
                zf.write(f, f.relative_to(dist))

    raw_bytes = Path(zip_name).read_bytes()
    md5 = hashlib.md5(raw_bytes, usedforsecurity=False).hexdigest()
    sha256 = hashlib.sha256(raw_bytes).hexdigest()
    Path("checksums.txt").write_text(
        f"{md5}  {zip_name}\n{sha256}  {zip_name}\n", encoding="utf-8"
    )
    source_url = f"https://github.com/{repo}/releases/download/{tag}/{zip_name}"
    for entry in manifest:
        if str(entry.get("guid", "")).lower() == guid:
            existing = [
                v for v in entry.get("versions", []) if v.get("version") != ver4
            ]
            for abi in ("12.0.0.0", "10.10.0.0"):
                existing.insert(
                    0,
                    {
                        "version": ver4,
                        "changelog": changelog,
                        "targetAbi": abi,
                        "sourceUrl": source_url,
                        "checksum": md5,
                        "timestamp": now_iso,
                    },
                )
            entry["versions"] = existing
    manifest_path.write_text(
        json.dumps(manifest, indent=2, ensure_ascii=False) + "\n", encoding="utf-8"
    )
    _write_gh_output("files", f"{zip_name}\nchecksums.txt", multiline=True)
    print(f"Packaged Jellyfin plugin {zip_name} v{ver4} (MD5={md5})")
    return 0


def cmd_sha256sums() -> int:
    raw = os.environ.get("FILES", "")
    seen: set[str] = set()
    resolved: list[str] = []
    for line in raw.splitlines():
        for token in line.strip().split():
            if not token:
                continue
            matches = (
                sorted(glob.glob(token))
                if any(ch in token for ch in "*?[")
                else [token]
            )
            for m in matches:
                if m not in seen and Path(m).is_file():
                    seen.add(m)
                    resolved.append(m)

    out_files = list(resolved)
    sums_path = Path("SHA256SUMS.txt")
    sums_path.unlink(missing_ok=True)
    if resolved:
        lines: list[str] = []
        for f in resolved:
            h = hashlib.sha256()
            with open(f, "rb") as fh:
                for chunk in iter(lambda: fh.read(65536), b""):
                    h.update(chunk)
            lines.append(f"{h.hexdigest()}  {Path(f).name}")
        sums_path.write_text("\n".join(lines) + "\n", encoding="utf-8")
        if "SHA256SUMS.txt" not in seen:
            out_files.append("SHA256SUMS.txt")

    if out_files:
        _write_gh_output("files", "\n".join(out_files), multiline=True)
    else:
        _write_gh_output("files", "")
    print(f"SHA256SUMS generated for {len(resolved)} file(s).")
    return 0


def _has_green_ci_for_sha(
    repo: str, sha: str, token: str, required_channel: str,
    required_tier: str = "full", require_live_e2e: bool = True,
) -> bool:
    """Return True if a passing ci.yml run already verified this exact commit SHA."""
    if not repo or not sha or not token:
        return False
    if required_channel == "stable" and (required_tier == "full" or require_live_e2e):
        allowed = {"release", "schedule", "workflow_dispatch"}
    elif required_channel == "stable":
        allowed = {"push", "pull_request", "release", "schedule", "workflow_dispatch"}
    else:
        allowed = {"push", "pull_request", "schedule", "workflow_dispatch"}
    res: dict[str, object] | None = None
    for mod_name in ("scripts.ci_github_ops", "ci_github_ops"):
        try:
            mod = __import__(mod_name, fromlist=["check_ci_green_on_sha"])
            res = mod.check_ci_green_on_sha(
                repo, sha, workflow="ci.yml", token=token, allowed_events=allowed
            )
            break
        except ImportError:
            continue
    if res is None:
        res = _check_ci_green_fallback(repo, sha, token, allowed)
    if res and res.get("green"):
        print(
            f"::notice::Skipping duplicate pre-release-ci — ci.yml run #{res.get('run_number')} "
            f"({res.get('event')}, id={res.get('run_id')}) already passed on exact SHA {sha[:7]}."
        )
        return True
    return False


def _check_ci_green_fallback(
    repo: str, sha: str, token: str, allowed_events: set[str] | None = None
) -> dict[str, object]:
    url = f"https://api.github.com/repos/{repo}/actions/workflows/ci.yml/runs?head_sha={sha}&status=completed&per_page=20"
    headers = {"Authorization": f"Bearer {token}", "Accept": "application/vnd.github+json", "User-Agent": "faserf-release-packaging"}
    try:
        with urllib.request.urlopen(urllib.request.Request(url, headers=headers), timeout=15) as resp:
            runs = json.loads(resp.read().decode("utf-8")).get("workflow_runs") or []
    except (OSError, ValueError, json.JSONDecodeError) as exc:
        print(f"::warning::Standalone ci.yml SHA lookup failed for {repo}@{sha[:7]}: {exc}")
        return {"green": False}
    allowed = allowed_events or {"push", "workflow_dispatch", "pull_request"}
    for run in runs:
        if run.get("conclusion") == "success" and run.get("event") in allowed:
            return {"green": True, "run_number": run.get("run_number"), "event": run.get("event"), "run_id": run.get("id")}
    return {"green": False}


def _is_patch_release(bump_level: str, tag: str) -> bool:
    bump = (bump_level or "").strip().lower()
    if bump in {"patch", "hotfix"}:
        return True
    if bump in {"major", "minor"}:
        return False
    m = re.match(r"^v?(\d+)\.(\d+)\.(\d+)$", (tag or "").strip())
    return int(m.group(3)) > 0 if m else False


def _emit_plan(channel: str, run_ci: str, tier: str, live: str, ai: str) -> int:
    for k, v in (
        ("effective_channel", channel),
        ("run_ci_gate", run_ci),
        ("ci_tier", tier),
        ("run_live_e2e", live),
        ("run_ai_verify", ai),
    ):
        _write_gh_output(k, v)
    return 0


def cmd_resolve_plan() -> int:
    env = os.environ
    channel = env.get("IN_CHANNEL", "stable")
    tag = env.get("IN_TAG", "")
    mode = env.get("IN_VERIFY_MODE", "auto") or "auto"
    skip = env.get("IN_SKIP_GATES", "false").lower() == "true"
    ai_flag = "true" if env.get("IN_AI_VERIFY", "false").lower() == "true" else "false"
    draft = env.get("IN_DRAFT", "false").lower() == "true"
    is_private = env.get("IS_PRIVATE", "false").lower() == "true"
    bump_level = env.get("IN_BUMP_LEVEL", "").strip().lower()
    head_sha = env.get("HEAD_SHA", "").strip()
    repo = env.get("GITHUB_REPOSITORY", "").strip()
    token = env.get("GH_TOKEN", "").strip()

    if re.match(r"^v[0-9]+$", tag):
        print(f"::notice::Floating major tag '{tag}' — skipping release build & gates.")
        return _emit_plan("floating", "false", "short", "false", "false")
    is_pre = channel in {"alpha", "beta", "rc", "dev", "nightly"} or bool(
        re.search(r"-(alpha|beta|rc|dev|nightly)", tag)
        or re.search(r"[0-9](a|b|rc)[0-9]+$", tag)
    )
    if is_pre:
        channel = "beta"
    if skip or mode == "skip":
        print(
            "::warning::skip_gates enabled — bypassing pre-release CI/E2E/AI verification gates!"
        )
        return _emit_plan(channel, "false", "short", "false", "false")
    if mode == "full" or (
        mode == "auto"
        and channel == "stable"
        and not (is_private and _is_patch_release(bump_level, tag))
    ):
        ci_tier, live_e2e, ai_verify = "full", "true", "true"
    else:
        ci_tier = "short" if is_pre else "normal"
        live_e2e, ai_verify = "false", ai_flag
    if draft and mode == "auto":
        live_e2e = "false"
    skip_ci = env.get("IN_SKIP_CI_GATE", "false").lower() == "true"
    if skip_ci:
        print("::notice::skip_ci_gate=true — skipping duplicate pre-release-ci (caller verified this SHA).")
    run_ci = (
        "false"
        if skip_ci
        or (
            mode == "auto"
            and _has_green_ci_for_sha(
                repo, head_sha, token, channel,
                required_tier=ci_tier, require_live_e2e=(live_e2e == "true"),
            )
        )
        else "true"
    )
    return _emit_plan(channel, run_ci, ci_tier, live_e2e, ai_verify)


def cmd_sync_target() -> int:
    try:
        from scripts.repo_config import load_repo_config
    except ImportError:
        from repo_config import load_repo_config  # type: ignore[import-not-found,no-redef]

    owner = ""
    repo = ""
    data = load_repo_config(Path("."))
    releases = data.get("releases") if isinstance(data, dict) else None
    sync_cfg = releases.get("release_sync") if isinstance(releases, dict) else None
    if isinstance(sync_cfg, dict) and sync_cfg.get("enabled"):
        target = str(sync_cfg.get("counterpart_repo", "")).strip()
        if "/" in target:
            owner, repo = target.split("/", 1)
    _write_gh_output("owner", owner)
    _write_gh_output("repo", repo)
    return 0


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("command", choices=("deprecation-notice", "hacs-zip", "jellyfin-zip", "sha256sums", "sync-target", "resolve-plan"))
    args = parser.parse_args(argv)
    dispatch = {"deprecation-notice": cmd_deprecation_notice, "hacs-zip": cmd_hacs_zip, "jellyfin-zip": cmd_jellyfin_zip, "sha256sums": cmd_sha256sums, "sync-target": cmd_sync_target, "resolve-plan": cmd_resolve_plan}
    return dispatch[args.command]()


if __name__ == "__main__":
    raise SystemExit(main())
