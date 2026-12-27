"""Unit tests for generalized scripts/optimize_mcphub_smart.py."""

from __future__ import annotations

import json
from pathlib import Path

from scripts.optimize_mcphub_smart import load_catalog, parse_args, sql_str, vec_literal


def test_load_catalog_merges_canonical_launcher_metadata(tmp_path: Path) -> None:
    cat = tmp_path / "catalog.json"
    cat.write_text(
        json.dumps(
            {
                "SERVER_META": {"github": ["GitHub tools", ["git"]]},
                "TOOL_ENRICHMENTS": {"github:github-list_prs": ["List PRs", "github pull requests"]},
                "GROUP_DEFS": {"core": ["Core tools", ["github", "smarthome-launcher"]]},
            }
        ),
        encoding="utf-8",
    )
    meta, enrich, groups = load_catalog(cat)
    assert "github" in meta
    assert "smarthome-launcher" in meta
    assert "smarthome-launcher:smarthome-launcher-launcher_adb_command" in enrich
    assert "core" in groups


def test_sql_helpers_and_cli_args() -> None:
    assert sql_str("O'Brien") == "'O''Brien'"
    assert vec_literal([0.5, -1.0]) == "'[0.5000000,-1.0000000]'::vector"
    args = parse_args(["--mcphub-dir", "/tmp/x", "--pg-db", "mydb"])
    assert args.mcphub_dir == "/tmp/x"
    assert args.pg_db == "mydb"
