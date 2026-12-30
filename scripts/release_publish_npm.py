"""npm workspace detection, version alignment, and publish helpers."""

from __future__ import annotations

import json
import os
import pathlib
import re
import subprocess
from collections.abc import Callable

__version__ = "12.6.10"


def _semver_tup(raw: object) -> tuple[int, int, int] | None:
    m = re.match(r"^[\^~]?(\d+)\.(\d+)\.(\d+)", str(raw or "").strip())
    return (int(m.group(1)), int(m.group(2)), int(m.group(3))) if m else None


def cmd_npm_detect(write_gh_output: Callable[..., None]) -> int:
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
    write_gh_output("has_npm", "true" if roots else "false")
    write_gh_output("roots", " ".join(roots))
    return 0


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
