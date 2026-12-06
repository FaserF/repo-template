"""Tests for scripts/check_encoding.py."""

from __future__ import annotations

from pathlib import Path

from scripts.check_encoding import main, scan_directory, scan_text


def test_allows_valid_utf8_and_emojis() -> None:
    content = (
        "# OpenWrt\n"
        "## 🧭 Quick Links\n"
        "| [✨ Features](#-features) | [⚙️ Configuration](#️-configuration) |\n"
        "| **Ease** | ✅ Easy | ⚠️ Complex | ❌ Limited |\n"
        "Is this enough?\n"
    )
    assert scan_text("README.md", content) == []


def test_allows_mkdocs_admonitions_and_js_nullish() -> None:
    assert scan_text("docs/guide.md", '??? info "How to replicate?"\n') == []
    assert scan_text("web/src/app.ts", "const val = x ?? y;\n") == []


def test_detects_corrupted_question_mark_emojis() -> None:
    bad_lines = [
        "## ?? Quick Links",
        "## ? Features",
        "| [? Features](#-features) |",
        "| [??? Options](#?-options-flow) |",
        "| **Ease** | ? | ? |",
        "<summary><strong>?? Reboot</strong></summary>",
    ]
    for line in bad_lines:
        hits = scan_text("README.md", line)
        assert len(hits) == 1, f"Expected violation for: {line}"
        assert hits[0].category == "corrupted-question-mark-emoji"


def test_detects_mojibake_and_replacement_char() -> None:
    assert (
        scan_text(".github/changelog-config.json", '"title": "ðŸš€ Features"')[
            0
        ].category
        == "mojibake-or-replacement-char"
    )
    assert (
        scan_text("README.md", "broken \ufffd text")[0].category
        == "mojibake-or-replacement-char"
    )


def test_detects_invalid_utf8_and_utf16_bom(tmp_path: Path) -> None:
    (tmp_path / "utf16.json").write_bytes(b"\xff\xfe{\x00}\x00")
    (tmp_path / "latin1.md").write_bytes(b"# Caf\xe9\n")
    (tmp_path / "ok.md").write_text("# Valid 🚀\n", encoding="utf-8")

    violations = scan_directory(tmp_path)
    by_path = {v.path: v.category for v in violations}
    assert by_path == {
        "latin1.md": "invalid-utf8",
        "utf16.json": "utf16-or-utf32-bom",
    }
    assert main(["--self-test", "--root", str(tmp_path)]) == 1
