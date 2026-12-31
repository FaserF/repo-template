"""Tests for scripts/check_file_line_limit.py and ai_critic_gate integration."""

from __future__ import annotations

from pathlib import Path

from scripts import ai_critic_gate as critic
from scripts import check_file_line_limit as limit_check

REPO_ROOT = Path(__file__).resolve().parent.parent


def _write_lines(path: Path, count: int, line: str = "x = 1") -> None:
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_text("\n".join([line] * count) + "\n", encoding="utf-8")


def test_500_passes_and_501_fails_across_all_categories(tmp_path: Path) -> None:
    ok_files = [
        "src/app.py",
        "src/view.ts",
        "pkg/server.go",
        "Plugin.cs",
        "docs/guide.md",
        "SKILL.md",
        "AGENTS.md",
        ".github/workflows/ci.yml",
        "tests/test_sample.py",
    ]
    bad_files = [
        "src/big.py",
        "src/big.ts",
        "pkg/big.go",
        "Big.cs",
        "docs/big.md",
        "skills/demo/SKILL.md",
        "CLAUDE.md",
        ".github/workflows/big.yml",
        "tests/test_big.py",
    ]
    for rel in ok_files:
        _write_lines(tmp_path / rel, 500)
    for rel in bad_files:
        _write_lines(tmp_path / rel, 501)

    violations, cfg_errors = limit_check.check_paths(tmp_path, ok_files + bad_files)
    assert cfg_errors == []
    assert {v.path for v in violations} == set(bad_files)


def test_auto_exclusions_and_binary_files(tmp_path: Path) -> None:
    excluded = [
        "CHANGELOG.md",
        "package-lock.json",
        "composer-lock.json",
        "custom.lock.json",
        "uv.lock",
        "poetry.lock",
        "services.yaml",
        "custom_components/demo/services.yaml",
        "coverage.xml",
        "translations/en.json",
        "custom_components/demo/translations/en.json",
        "app/locales/de.json",
        "strings.json",
        "app/src/main/res/values/strings.xml",
        "desktop/app/src/main/resources/i18n/values/strings.xml",
        "tests/fixtures/demo-data.json",
        "project_manifest.json",
        "LICENSE",
        "NOTICE.txt",
        "admin/www/vendor/ui-core.js",
        "media-hub/app/static/assets/index.js",
        "publish/Plugin.xml",
        "web/app.min.js",
        "types/index.d.ts",
        "assets/logo.svg",
    ]
    for rel in excluded:
        _write_lines(tmp_path / rel, 650)
    bin_file = tmp_path / "data/blob.dat"
    bin_file.parent.mkdir(parents=True, exist_ok=True)
    bin_file.write_bytes(b"hdr\x00" + b"a\n" * 600)

    violations, cfg_errors = limit_check.check_paths(
        tmp_path, excluded + ["data/blob.dat"]
    )
    assert cfg_errors == []
    assert violations == []


def test_hermes_repo_yml_valid_and_invalid_exemptions(tmp_path: Path) -> None:
    _write_lines(tmp_path / "vendor_src/legacy.pl", 700, "# line")
    _write_lines(tmp_path / "src/too_big.py", 510)
    cfg = tmp_path / ".github" / "hermes-repo.yml"
    cfg.parent.mkdir(parents=True, exist_ok=True)
    cfg.write_text(
        """line_limit:
  exclude:
    - path: vendor_src/legacy.pl
      reason: "Upstream vendored script maintained externally"
""",
        encoding="utf-8",
    )
    violations, cfg_errors = limit_check.check_paths(
        tmp_path, ["vendor_src/legacy.pl", "src/too_big.py"]
    )
    assert cfg_errors == []
    assert [v.path for v in violations] == ["src/too_big.py"]

    # Reject wildcard, short reason, and max_lines > 500
    cfg.write_text(
        """line_limit:
  max_lines: 600
  exclude:
    - path: vendor_src/*
      reason: "Wildcard should fail"
    - path: src/too_big.py
      reason: "short"
""",
        encoding="utf-8",
    )
    _, cfg_errors = limit_check.check_paths(
        tmp_path, ["vendor_src/legacy.pl", "src/too_big.py"]
    )
    assert len(cfg_errors) == 3


def test_ai_critic_gate_uses_500_line_limit_for_docs_and_workflows(
    tmp_path: Path,
) -> None:
    _write_lines(tmp_path / "docs/huge.md", 505, "prose")
    _write_lines(tmp_path / ".github/workflows/huge.yml", 505, "# yml")
    ok, report = critic.run_programmatic_checks(
        tmp_path, ["docs/huge.md", ".github/workflows/huge.yml"]
    )
    assert ok is False
    assert "docs/huge.md: 505 lines exceeds 500-line limit" in report
    assert ".github/workflows/huge.yml: 505 lines exceeds 500-line limit" in report


def test_repo_template_self_complies_with_500_line_limit() -> None:
    violations, cfg_errors = limit_check.check_paths(REPO_ROOT)
    assert cfg_errors == []
    assert violations == [], "repo-template exceeds 500-line limit:\n" + "\n".join(
        f"  {v.lines:5d} {v.path}" for v in violations
    )
