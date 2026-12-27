"""Tests for Cevlon TV uLaunch overlay."""

import json
import os
import subprocess

from pathlib import Path

REPO_TEMPLATE = str(Path(__file__).resolve().parents[2])
SWITCH_ULAUNCH = os.path.join(REPO_TEMPLATE, "switch-ulaunch")
UPSTREAM_JSON = os.path.join(SWITCH_ULAUNCH, "upstream.json")
THEME_DIR = os.path.join(SWITCH_ULAUNCH, "theme", "cevlon-tv")
OVERLAY_DIR = os.path.join(SWITCH_ULAUNCH, "overlay")
SCRIPTS_DIR = os.path.join(SWITCH_ULAUNCH, "scripts")


def test_upstream_json():
    """Verify upstream.json has required fields."""
    with open(UPSTREAM_JSON) as f:
        data = json.load(f)
    assert "branch" in data, "upstream.json missing 'branch'"
    assert "commit_sha" in data, "upstream.json missing 'commit_sha'"
    assert "license" in data, "upstream.json missing 'license'"
    assert data["branch"] == "unew", f"Expected branch 'unew', got '{data['branch']}'"
    assert data["license"] == "GPL-2.0", f"Expected license 'GPL-2.0', got '{data['license']}'"


def test_theme_manifest_valid():
    """Verify theme Manifest.json is valid JSON."""
    manifest_path = os.path.join(THEME_DIR, "Manifest.json")
    with open(manifest_path) as f:
        data = json.load(f)
    assert "name" in data, "Manifest.json missing 'name'"
    assert "format_version" in data, "Manifest.json missing 'format_version'"


def test_ui_json_valid():
    """Verify theme UI.json is valid JSON."""
    ui_path = os.path.join(THEME_DIR, "ui", "UI.json")
    with open(ui_path) as f:
        data = json.load(f)
    assert "layout" in data, "UI.json missing 'layout'"
    assert "palette" in data, "UI.json missing 'palette'"


def test_script_bash_n():
    """Verify all scripts pass bash -n syntax check."""
    scripts = [
        os.path.join(SCRIPTS_DIR, "apply_overlay.sh"),
        os.path.join(SWITCH_ULAUNCH, "overlay", "standalone", "scripts", "build_nsp.sh"),
    ]
    for script in scripts:
        result = subprocess.run(["bash", "-n", script], capture_output=True, text=True)
        assert result.returncode == 0, f"bash -n failed for {script}: {result.stderr}"


def test_build_nsp_dry_run():
    """Verify build_nsp.sh --dry-run exits 0."""
    script = os.path.join(SWITCH_ULAUNCH, "overlay", "standalone", "scripts", "build_nsp.sh")
    result = subprocess.run(["bash", script, "--dry-run"], capture_output=True, text=True)
    assert result.returncode == 0, f"build_nsp.sh --dry-run failed: {result.stderr}"


def test_attribution_notices():
    """Verify XorTroll/uLaunch GPL-2.0 credit in THIRD_PARTY_NOTICES.md or upstream.json."""
    candidates = []
    if os.environ.get("TARGET_REPO"):
        candidates.append(Path(os.environ["TARGET_REPO"]) / "THIRD_PARTY_NOTICES.md")
    candidates.append(Path(REPO_TEMPLATE).parent / "target" / "THIRD_PARTY_NOTICES.md")
    notices_path = next((p for p in candidates if p.is_file()), None)
    if notices_path is not None:
        content = notices_path.read_text(encoding="utf-8")
        assert "XorTroll/uLaunch (GPL-2.0)" in content, (
            "Missing XorTroll/uLaunch (GPL-2.0) credit in THIRD_PARTY_NOTICES.md"
        )
    else:
        data = json.loads(Path(UPSTREAM_JSON).read_text(encoding="utf-8"))
        assert data.get("attribution") == "XorTroll/uLaunch"
        assert data.get("license") == "GPL-2.0"
