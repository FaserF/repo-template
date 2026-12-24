"""Unit tests for faserf-agy-suite config store, opt-out theme, skills, and sync."""

from __future__ import annotations

import json
import sys
from pathlib import Path

SUITE_ROOT = Path(__file__).resolve().parent.parent
sys.path.insert(0, str(SUITE_ROOT / "scripts"))

import config_store  # noqa: E402
import sync_platforms  # noqa: E402


def test_config_roundtrip_and_env_override(tmp_path: Path, monkeypatch) -> None:
    monkeypatch.setenv("AGY_SUITE_DATA_DIR", str(tmp_path))
    monkeypatch.delenv("AGY_FASERF_THEME", raising=False)
    cfg = config_store.load_config()
    assert cfg["modules"]["theme"]["enabled"] is True
    assert cfg["modules"]["relay"]["mode"] == "off"

    config_store.set_dotted_value(cfg, "modules.prompt_optimizer.enabled", True)
    config_store.save_config(cfg)
    reloaded = config_store.load_config()
    assert reloaded["modules"]["prompt_optimizer"]["enabled"] is True

    monkeypatch.setenv("AGY_FASERF_THEME", "false")
    overridden = config_store.load_config(include_env=True)
    assert overridden["modules"]["theme"]["enabled"] is False


def test_theme_opt_out_moves_files(tmp_path: Path) -> None:
    themes = tmp_path / "themes"
    themes.mkdir()
    (themes / "faserf-dark.json").write_text("{}", encoding="utf-8")

    off = config_store.apply_theme_state(False, root=tmp_path)
    assert off["active_count"] == 0
    assert (tmp_path / "themes.disabled" / "faserf-dark.json").is_file()

    on = config_store.apply_theme_state(True, root=tmp_path)
    assert on["active_count"] == 1
    assert (themes / "faserf-dark.json").is_file()


def test_skill_toggle_moves_directories(tmp_path: Path) -> None:
    sk = tmp_path / "skills" / "demo-skill"
    sk.mkdir(parents=True)
    (sk / "SKILL.md").write_text("---\nname: demo-skill\n---\n", encoding="utf-8")

    res_off = config_store.apply_skill_state("demo-skill", False, root=tmp_path)
    assert res_off["active_on_disk"] is False
    assert (tmp_path / "skills.disabled" / "demo-skill" / "SKILL.md").is_file()

    res_on = config_store.apply_skill_state("demo-skill", True, root=tmp_path)
    assert res_on["active_on_disk"] is True


def test_sync_platforms_excludes_self_routing(tmp_path: Path) -> None:
    target = tmp_path / "paseo_export"
    manifest = sync_platforms.sync_platform("paseo", target, root=SUITE_ROOT)
    assert "paseo" in manifest["skipped_self_or_ui"]
    assert not (target / "skills" / "paseo").exists()
    assert (target / "AGENTS.md").is_file()
    rules = (target / "AGENTS.md").read_text(encoding="utf-8")
    assert "never delegate work back to `paseo`" in rules
    saved = json.loads((target / ".faserf-agy-suite-sync.json").read_text(encoding="utf-8"))
    assert saved["platform"] == "paseo"
