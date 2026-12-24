"""Tests for rule YAML frontmatter validation/auto-fix and plugin hooks.json schema."""

from __future__ import annotations

import json
import sys
from pathlib import Path

REPO_ROOT = Path(__file__).resolve().parents[1]
SCRIPTS_DIR = REPO_ROOT / "scripts"
if str(SCRIPTS_DIR) not in sys.path:
    sys.path.insert(0, str(SCRIPTS_DIR))

import validate_rules_frontmatter as vrf  # noqa: E402


def test_detects_and_fixes_block_seq_frontmatter(tmp_path: Path) -> None:
    """Block YAML sequence on scalar key triggers error and --fix flattens it."""
    rule = tmp_path / "agx-offload.md"
    rule.write_text(
        "---\nglobs:\n  - '*.py'\n  - '*.md'\ntrigger: always_on\n---\n# Rule body\n",
        encoding="utf-8",
    )
    res_check = vrf.check_file(rule, fix=False)
    assert res_check["ok"] is False
    assert any("cannot unmarshal !!seq into string" in e for e in res_check["errors"])

    res_fix = vrf.check_file(rule, fix=True)
    assert res_fix["ok"] is True
    assert res_fix["fixed"] is True
    fixed_text = rule.read_text(encoding="utf-8")
    assert 'globs: "*.py, *.md"' in fixed_text
    assert vrf.check_file(rule, fix=False)["ok"] is True


def test_detects_and_fixes_inline_seq_frontmatter(tmp_path: Path) -> None:
    """Inline YAML sequence on scalar key triggers error and --fix flattens it."""
    rule = tmp_path / "paths.md"
    rule.write_text(
        '---\npaths: ["src/**/*.py", "tests/**/*.py"]\n---\n# Body\n',
        encoding="utf-8",
    )
    assert vrf.check_file(rule, fix=False)["ok"] is False
    assert vrf.check_file(rule, fix=True)["fixed"] is True
    assert 'paths: "src/**/*.py, tests/**/*.py"' in rule.read_text(encoding="utf-8")


def test_valid_rule_frontmatter_passes_cleanly(tmp_path: Path) -> None:
    """Scalar trigger/description frontmatter passes without modification."""
    rule = tmp_path / "ok.md"
    rule.write_text("---\ntrigger: always_on\ndescription: Clean rule\n---\n# Body\n", encoding="utf-8")
    res = vrf.check_file(rule, fix=False)
    assert res["ok"] is True
    assert res["errors"] == []


def test_all_repo_template_rules_and_hooks_valid() -> None:
    """All .agents/rules and packages/*/rules frontmatter and packages/*/hooks.json must be valid."""
    assert vrf.main([str(REPO_ROOT / ".agents" / "rules"), str(REPO_ROOT / "packages")]) == 0

    for hooks_file in sorted((REPO_ROOT / "packages").glob("*/hooks.json")):
        data = json.loads(hooks_file.read_text(encoding="utf-8"))
        assert isinstance(data, dict), f"{hooks_file} must be a JSON object"
        assert "hooks" not in data, f"{hooks_file} must not wrap hook entries under top-level 'hooks' key"
        for hook_name, cfg in data.items():
            assert isinstance(cfg, dict), f"{hooks_file}:{hook_name} must be an object"
            pre_inv = cfg.get("PreInvocation")
            if isinstance(pre_inv, list):
                for idx, entry in enumerate(pre_inv):
                    assert isinstance(entry, dict) and entry.get("command"), (
                        f"{hooks_file}:{hook_name}.PreInvocation[{idx}] must specify 'command'"
                    )
