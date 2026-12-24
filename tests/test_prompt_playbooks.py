"""Tests for centralized v10 prompt playbooks, run_prompt CLI, and AGENTS.md codemod."""

from __future__ import annotations

from pathlib import Path

import pytest
import yaml

from scripts import run_prompt, validate_prompts
from scripts.fleet_sync.codemod import (
    AGENT_TOOLING_MARKER,
    ensure_agent_tooling_and_template_rules,
)
from scripts.fleet_sync.models import SyncChangeSet

ROOT = Path(__file__).resolve().parent.parent


def test_real_prompts_tree_passes_validation() -> None:
    """Every shipped playbook and README under prompts/ must pass strict v10 validation."""
    errors = validate_prompts.validate_prompts_tree(ROOT / "prompts")
    assert errors == []
    playbooks = run_prompt.load_playbooks(ROOT / "prompts")
    assert len(playbooks) == 10


def test_validate_prompts_rejects_legacy_and_privacy_violations(tmp_path: Path) -> None:
    """Validator must catch missing /grill-me, NO INTERACTIVITY, and private IP/domain leaks."""
    prompts_dir = tmp_path / "prompts"
    (prompts_dir / "devops").mkdir(parents=True)
    (prompts_dir / "README.md").write_text(
        "# Index\nUse `/grill-me` via `scripts/run_prompt.py`.\n",
        encoding="utf-8",
    )
    bad = prompts_dir / "devops" / "bad.md"
    bad.write_text(
        "---\n"
        "id: devops/bad\n"
        "title: Bad\n"
        "category: devops\n"
        "summary: Legacy prompt\n"
        "recommended_for: [all]\n"
        "replaces: [old.md]\n"
        "---\n\n"
        "NO INTERACTIVITY. IMMEDIATE EXECUTION. Connect to 100.64.0.1.\n",
        encoding="utf-8",
    )
    errors = validate_prompts.validate_prompts_tree(prompts_dir)
    joined = "\n".join(errors)
    assert "NO INTERACTIVITY" in joined
    assert "IMMEDIATE EXECUTION" in joined
    assert "private/Tailscale IP leak" in joined
    assert "/grill-me intake section" in joined
    assert "Template-First centralization mandate" in joined


def test_run_prompt_list_and_render_modes(
    capsys: pytest.CaptureFixture[str],
    tmp_path: Path,
) -> None:
    """CLI --list and --print-only must render /grill-me and owner vs contributor delivery rules."""
    rc = run_prompt.main(["--list"])
    assert rc == 0
    list_out = capsys.readouterr().out
    assert "scaffolding/new-project" in list_out
    assert "homeassistant/new-ha-integration-or-addon" in list_out

    out_file = tmp_path / "rendered.md"
    rc_owner = run_prompt.main(
        [
            "--playbook",
            "devops/ci-workflows-and-local-preflight",
            "--repo",
            "ShieldDNS",
            "--actor",
            "owner",
            "--goal",
            "Verify Komodo healthcheck",
            "--print-only",
            "--out",
            str(out_file),
        ]
    )
    assert rc_owner == 0
    owner_text = out_file.read_text(encoding="utf-8")
    assert owner_text.startswith("/grill-me /plan")
    assert "ShieldDNS" in owner_text
    assert "directly on `main`" in owner_text
    assert "Verify Komodo healthcheck" in owner_text

    playbooks = run_prompt.load_playbooks(ROOT / "prompts")
    pb = run_prompt.resolve_playbook("clean-pr-and-contribution", playbooks)
    contrib_text = run_prompt.build_session_prompt(
        pb,
        repo_label="FaserF/AegisBot",
        local_repo_path=None,
        actor="contributor",
        goal="",
    )
    assert "focused upstream PR on `FaserF/repo-template`" in contrib_text


def test_ai_prompts_moved_to_ignored_in_fleet_yml() -> None:
    """Retired AI-prompts repository must live under ignored: and not active repos:."""
    fleet = yaml.safe_load((ROOT / "fleet.yml").read_text(encoding="utf-8"))
    active_names = {entry["name"] for entry in fleet["repos"]}
    ignored_names = {entry["name"] for entry in fleet["ignored"]}
    assert "AI-prompts" not in active_names
    assert "AI-prompts" in ignored_names


def test_ensure_agent_tooling_codemod_is_idempotent(tmp_path: Path) -> None:
    """AGENTS.md v10 tooling codemod must append once and stay idempotent on re-runs."""
    agents = tmp_path / "AGENTS.md"
    agents.write_text(
        "# AI Agent Reference\n\n## 1. Rules\n- Keep files small.\n", encoding="utf-8"
    )
    changes = SyncChangeSet(repo_full_name="FaserF/example", repo_type="python")

    first = ensure_agent_tooling_and_template_rules(tmp_path, changes)
    assert first == 1
    updated = agents.read_text(encoding="utf-8")
    assert AGENT_TOOLING_MARKER in updated
    assert "Local `gh` CLI First" in updated
    assert "MCPHub-First Strategy (Infisical + SSH Fallback)" in updated
    assert "FaserF/repo-template" in updated

    second = ensure_agent_tooling_and_template_rules(tmp_path, changes)
    assert second == 0
    assert agents.read_text(encoding="utf-8") == updated
