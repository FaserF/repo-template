"""Unit tests for the universal scripts/check_i18n.py validator."""

from __future__ import annotations

import json
import sys
from pathlib import Path

SCRIPTS = Path(__file__).resolve().parent.parent / "scripts"
if str(SCRIPTS) not in sys.path:
    sys.path.insert(0, str(SCRIPTS))

import check_i18n  # noqa: E402


def _write(path: Path, content: str) -> None:
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_text(content, encoding="utf-8")


def test_no_i18n_suites_passes(tmp_path: Path) -> None:
    _write(tmp_path / "README.md", "# Empty repo\n")
    suites, issues = check_i18n.check_repo(tmp_path)
    assert suites == []
    assert issues == []


def test_android_xml_parity_escaping_and_translatable_false(tmp_path: Path) -> None:
    _write(
        tmp_path / "app/src/main/res/values/strings.xml",
        """<resources>
            <string name="app_name" translatable="false">Demo</string>
            <string name="hello">Hello %1$s</string>
            <string name="bad_apos">Don't fail silently</string>
            <string name="bad_multi">%s and %s</string>
            <string name="dup">One</string>
            <string name="dup">Two</string>
            <string name="missing_de">Missing</string>
        </resources>""",
    )
    _write(
        tmp_path / "app/src/main/res/values-de/strings.xml",
        """<resources>
            <string name="hello">Hallo %1$d</string>
            <string name="bad_apos">Kein Problem</string>
            <string name="bad_multi">%1$s und %2$s</string>
            <string name="dup">Eins</string>
        </resources>""",
    )
    suites, issues = check_i18n.check_repo(tmp_path)
    assert len(suites) == 1
    msgs = [i.message for i in issues if i.severity == "error"]
    assert any("unescaped apostrophe" in m for m in msgs)
    assert any("non-positional" in m for m in msgs)
    assert any("Duplicate XML" in m for m in msgs)
    assert any("Missing 'de' keys" in m and "missing_de" in m for m in msgs)
    assert any("Placeholder mismatch" in m and "hello" in m for m in msgs)
    assert not any("app_name" in m for m in msgs)


def test_desktop_xml_and_tr_key_scan(tmp_path: Path) -> None:
    _write(
        tmp_path / "desktop/app/src/main/resources/i18n/values/strings.xml",
        '<resources><string name="title">Smart Home</string></resources>',
    )
    _write(
        tmp_path / "desktop/app/src/main/resources/i18n/values-de/strings.xml",
        '<resources><string name="title">Smart Home</string></resources>',
    )
    _write(
        tmp_path / "desktop/app/src/main/kotlin/App.kt",
        'fun ui() { val a = tr("title"); val b = tr("unknown_key") }\n',
    )
    suites, issues = check_i18n.check_repo(tmp_path)
    assert len(suites) == 1
    assert any('Unknown Desktop i18n key "unknown_key"' in i.message for i in issues)


def test_ha_integration_parity_and_extra_locale(tmp_path: Path) -> None:
    base = tmp_path / "custom_components/demo"
    _write(
        base / "strings.json", json.dumps({"title": "Demo {name}", "extra": "Only EN"})
    )
    _write(
        base / "translations/en.json",
        json.dumps({"title": "Demo {name}", "extra": "Only EN"}),
    )
    _write(
        base / "translations/de.json",
        json.dumps({"title": "Demo {name}", "extra": "Nur EN"}),
    )
    # Partial community locale should NOT fail parity; placeholder mismatch is warning
    _write(base / "translations/fr.json", json.dumps({"title": "Demo {wrong}"}))
    suites, issues = check_i18n.check_repo(tmp_path)
    assert len(suites) == 1
    assert [i for i in issues if i.severity == "error"] == []
    warns = [i for i in issues if i.severity == "warning"]
    assert len(warns) == 1
    assert "Placeholder mismatch" in warns[0].message and "fr" in warns[0].message


def test_ha_addon_schema_and_informal_de_error(tmp_path: Path) -> None:
    addon = tmp_path / "my_addon"
    _write(addon / "config.yaml", "name: My Addon\nschema:\n  port: int\n  host: str\n")
    _write(
        addon / "translations/en.yaml",
        "configuration:\n  port:\n    name: Port\n    description: Your port\n"
        "  host:\n    name: Host\n    description: Hostname\n",
    )
    _write(
        addon / "translations/de.yaml",
        "configuration:\n  port:\n    name: Port\n    description: Bitte geben Sie Ihren Port ein\n",
    )
    suites, issues = check_i18n.check_repo(tmp_path)
    assert len(suites) == 1
    errs = [i.message for i in issues if i.severity == "error"]
    assert any("host" in m for m in errs)
    assert any("formal German" in m for m in errs)


def test_json_locales_parity_and_empty_value(tmp_path: Path) -> None:
    _write(
        tmp_path / "web/locales/en.json",
        json.dumps({"nav": {"home": "Home", "about": "About"}}),
    )
    _write(
        tmp_path / "web/locales/de.json",
        json.dumps({"nav": {"home": "Startseite", "about": "   "}}),
    )
    suites, issues = check_i18n.check_repo(tmp_path)
    assert len(suites) == 1
    assert any("Empty 'de' value" in i.message for i in issues)


def test_flutter_dart_map_and_code_usage(tmp_path: Path) -> None:
    _write(
        tmp_path / "app/lib/core/i18n/app_localizations.dart",
        """class AppLocalizations {
          static const localizedValues = <String, Map<String, String>>{
            'en': {'app_name': 'Demo', 'greet': 'Hi {0}'},
            'de': {'app_name': 'Demo', 'greet': 'Hallo {0}'},
          };
        }""",
    )
    _write(
        tmp_path / "app/lib/main.dart",
        "void f(l10n) { l10n.get('app_name'); l10n.getWith('missing_in_map', ['x']); }",
    )
    suites, issues = check_i18n.check_repo(tmp_path)
    assert len(suites) == 1
    assert any("missing_in_map" in i.message for i in issues)


def test_compose_hardcoded_scan_and_ignore_comment(tmp_path: Path) -> None:
    _write(
        tmp_path / ".i18n-check.json",
        json.dumps(
            {
                "hardcoded_ui_scan": True,
                "scan_paths": ["src/main"],
                "informal_de": "error",
            }
        ),
    )
    _write(
        tmp_path / "src/main/Ui.kt",
        """fun Demo() {
            Text("Hardcoded Label")
            Text("Allowed") // i18n-ignore
            Text(stringResource(R.string.ok))
            Text("Jellyfin")
        }""",
    )
    _, issues = check_i18n.check_repo(tmp_path)
    errs = [i.message for i in issues if i.severity == "error"]
    assert len(errs) == 1
    assert "Hardcoded Label" in errs[0]


def test_percent_prose_and_dart_interpolation_ignored(tmp_path: Path) -> None:
    _write(
        tmp_path / "web/locales/en.json",
        json.dumps({"stat": "50% of users agree, 100% online"}),
    )
    _write(
        tmp_path / "web/locales/de.json",
        json.dumps({"stat": "50% der Nutzer stimmen zu, 100% dabei"}),
    )
    _write(
        tmp_path / "app/lib/core/i18n/app_localizations.dart",
        """class AppLocalizations {
          static const localizedValues = <String, Map<String, String>>{
            'en': {'game_chess': 'Chess'},
            'de': {'game_chess': 'Schach'},
          };
        }""",
    )
    _write(
        tmp_path / "app/lib/main.dart",
        "void f(l10n, String id) { l10n.get('game_$id'); l10n.get('game_${id}'); }",
    )
    _, issues = check_i18n.check_repo(tmp_path)
    assert [i for i in issues if i.severity == "error"] == []


def test_desktop_split_strings_xml_merged(tmp_path: Path) -> None:
    _write(
        tmp_path / "desktop/app/src/main/resources/i18n/values/strings.xml",
        '<resources><string name="base_ok">OK</string></resources>',
    )
    _write(
        tmp_path / "desktop/app/src/main/resources/i18n/values-de/strings.xml",
        '<resources><string name="base_ok">OK</string></resources>',
    )
    _write(
        tmp_path / "desktop/app/src/main/resources/i18n/values/strings_ext.xml",
        '<resources><string name="ext_hello">Hello</string></resources>',
    )
    _write(
        tmp_path / "desktop/app/src/main/resources/i18n/values-de/strings_ext.xml",
        '<resources><string name="ext_hello">Hallo</string></resources>',
    )
    _write(
        tmp_path / "desktop/app/src/main/kotlin/App.kt",
        'fun ui() { val a = tr("base_ok"); val b = tr("ext_hello") }',
    )
    _, issues = check_i18n.check_repo(tmp_path)
    assert [i for i in issues if i.severity == "error"] == []


def test_only_paths_skips_full_repo_compose_hardcoded_scan(tmp_path: Path) -> None:
    _write(
        tmp_path / ".i18n-check.json",
        json.dumps(
            {
                "hardcoded_ui_scan": True,
                "scan_paths": ["src/main"],
                "informal_de": "error",
            }
        ),
    )
    _write(
        tmp_path / "web/locales/en.json",
        json.dumps({"hello": "Hello"}),
    )
    _write(
        tmp_path / "web/locales/de.json",
        json.dumps({"hello": "Hallo"}),
    )
    _write(
        tmp_path / "src/main/Ui.kt",
        'fun Demo() { Text("Hardcoded Label") }',
    )
    _, scoped_issues = check_i18n.check_repo(tmp_path, only_paths=["web/locales/de.json"])
    assert [i for i in scoped_issues if i.severity == "error"] == []
    _, forced_issues = check_i18n.check_repo(
        tmp_path, only_paths=["web/locales/de.json"], scan_code_override=True
    )
    assert any("Hardcoded Label" in i.message for i in forced_issues)
