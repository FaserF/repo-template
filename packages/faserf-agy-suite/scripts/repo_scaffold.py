"""Opt-out repo-template scaffolding helper for creating new repositories consistently."""

from __future__ import annotations

import json
import shutil
import subprocess
from pathlib import Path
from typing import Any

from config_store import gemini_dir, load_config

DEFAULT_TEMPLATE_REPO = "FaserF/repo-template"
SUPPORTED_ARCHETYPES: tuple[str, ...] = (
    "python",
    "ha-integration",
    "ha-addon",
    "web",
    "go",
    "flutter",
    "android-app",
    "kotlin-desktop",
    "polyglot-monorepo",
    "jellyfin-plugin",
    "generic",
)


def get_scaffold_config(cfg: dict[str, Any] | None = None) -> dict[str, Any]:
    """Return normalized modules.repo_scaffold config."""
    raw = (cfg or load_config()).get("modules", {}).get("repo_scaffold", {})
    return {
        "enabled": bool(raw.get("enabled", True)),
        "template_repo": str(raw.get("template_repo") or DEFAULT_TEMPLATE_REPO).strip(),
        "default_owner": str(raw.get("default_owner") or "").strip(),
        "default_visibility": str(raw.get("default_visibility") or "private").strip().lower(),
    }


def find_local_template_repo(start: Path | None = None) -> Path | None:
    """Locate a local repo-template checkout containing scripts/scaffold_lib.py."""
    base = (start or Path.cwd()).resolve()
    candidates = [
        base,
        base.parent / "repo-template",
        gemini_dir() / "config" / "cache" / "repo-template",
    ]
    for cand in candidates:
        if (cand / "scripts" / "scaffold_lib.py").is_file() and (cand / "prompts" / "README.md").is_file():
            return cand
    return None


def plan_scaffold(
    name: str,
    *,
    repo_type: str = "python",
    owner: str = "",
    visibility: str = "",
    target_dir: str = "",
    cfg: dict[str, Any] | None = None,
) -> dict[str, Any]:
    """Build a deterministic template-first scaffolding plan for a new repository."""
    sc = get_scaffold_config(cfg)
    clean_name = name.strip()
    if not clean_name:
        raise ValueError("Repository name must not be empty.")
    eff_owner = owner.strip() or sc["default_owner"]
    eff_vis = (visibility.strip() or sc["default_visibility"]).lower()
    if eff_vis not in ("private", "public", "internal"):
        eff_vis = "private"
    eff_type = repo_type.strip().lower() or "python"
    full_name = f"{eff_owner}/{clean_name}" if eff_owner else clean_name
    local_tpl = find_local_template_repo()
    vis_flag = f"--{eff_vis}"
    gh_cmd = ["gh", "repo", "create", full_name, vis_flag, "--template", sc["template_repo"]]
    payload_json = json.dumps({"owner": eff_owner or "OWNER", "repo": clean_name, "type": eff_type})
    wf_cmd = [
        "gh", "workflow", "run", "scaffold-repo.yml", "-R", sc["template_repo"],
        "-f", f"payload_json={payload_json}",
    ]
    local_cmd: list[str] = []
    if local_tpl is not None:
        out_dir = target_dir.strip() or str(Path.cwd() / clean_name)
        local_cmd = ["python3", str(local_tpl / "scripts" / "scaffold_lib.py"), "--target", out_dir, "--type", eff_type, "--repo", clean_name]
    return {
        "ok": True,
        "enabled": sc["enabled"],
        "name": clean_name,
        "full_name": full_name,
        "repo_type": eff_type,
        "visibility": eff_vis,
        "template_repo": sc["template_repo"],
        "local_template": str(local_tpl) if local_tpl else "",
        "recommended_method": "local_scaffold_lib" if local_cmd else "gh_template",
        "commands": {
            "gh_template": gh_cmd,
            "workflow_dispatch": wf_cmd,
            "local_scaffold_lib": local_cmd,
        },
        "note": (
            "Opt-out repo-template scaffolding is ENABLED."
            if sc["enabled"]
            else "Opt-out repo-template scaffolding is DISABLED (enable via modules.repo_scaffold.enabled=true)."
        ),
    }


def create_scaffold(
    name: str,
    *,
    repo_type: str = "python",
    owner: str = "",
    visibility: str = "",
    target_dir: str = "",
    dry_run: bool = False,
    cfg: dict[str, Any] | None = None,
) -> dict[str, Any]:
    """Create a new repository from repo-template via local scaffold_lib.py or gh CLI."""
    plan = plan_scaffold(name, repo_type=repo_type, owner=owner, visibility=visibility, target_dir=target_dir, cfg=cfg)
    if dry_run or not plan["enabled"]:
        return {**plan, "dry_run": dry_run, "executed": False}
    local_cmd = plan["commands"]["local_scaffold_lib"]
    if local_cmd and target_dir.strip():
        proc = subprocess.run(local_cmd, capture_output=True, text=True, encoding="utf-8", errors="replace", timeout=60, check=False)
        return {
            **plan,
            "executed": True,
            "method": "local_scaffold_lib",
            "ok": proc.returncode == 0,
            "exit_code": proc.returncode,
            "output": ((proc.stdout or "") + (proc.stderr or "")).strip()[:2000],
        }
    if not shutil.which("gh"):
        return {**plan, "executed": False, "ok": False, "error": "gh CLI not found in PATH; run commands manually."}
    gh_cmd = plan["commands"]["gh_template"]
    proc = subprocess.run(gh_cmd, capture_output=True, text=True, encoding="utf-8", errors="replace", timeout=60, check=False)
    return {
        **plan,
        "executed": True,
        "method": "gh_template",
        "ok": proc.returncode == 0,
        "exit_code": proc.returncode,
        "output": ((proc.stdout or "") + (proc.stderr or "")).strip()[:2000],
    }
