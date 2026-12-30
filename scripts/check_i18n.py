#!/usr/bin/env python3
"""Universal i18n & translation parity guard for all @FaserF repositories.

Auto-detects Android/Desktop XML, Home Assistant integrations, Home Assistant
add-ons, Web/Python/TS JSON/YAML locales, and Flutter/Dart localizations.
"""

from __future__ import annotations

import argparse
import json
import os
import re
import sys
import tempfile
from pathlib import Path
from typing import Any

SCRIPT_DIR = Path(__file__).resolve().parent
if str(SCRIPT_DIR) not in sys.path:
    sys.path.insert(0, str(SCRIPT_DIR))

from i18n_code_scan import (  # noqa: E402
    discover_flutter_suites,
    scan_compose_hardcoded,
    scan_dart_l10n_keys,
    scan_desktop_tr_keys,
)
from i18n_formats import Issue, LocaleSuite, discover_suites  # noqa: E402

__version__ = "12.6.10"

DEFAULT_CONFIG: dict[str, Any] = {
    "required_languages": ["en", "de"],
    "informal_de": "auto",  # "auto" (error on ha_addon, warn elsewhere) | "error" | "warn" | "off"
    "hardcoded_ui_scan": False,
    "scan_paths": [],
    "ignore_paths": [],
    "ignore_keys": [],
    "informal_de_allowlist": [],
    "hardcoded_allowlist": [],
    "allow_extra_locales_partial": True,
}

# Match positional/non-positional printf placeholders (no space flag to avoid matching "50% of"), {var}, and {{var}}
PLACEHOLDER_RE = re.compile(
    r"\{\{[a-zA-Z0-9_.-]+\}\}|\{[a-zA-Z0-9_.-]+\}|%(?:\d+\$)?[-+#0]*(?:\d+)?(?:\.\d+)?[sdfxXoebBcCgGaAhH]\b"
)
FORMAL_DE_RE = re.compile(r"\b(Sie|Ihr|Ihre|Ihrem|Ihren|Ihrer|Ihres|Ihnen)\b")
# Common German nouns/phrases or URLs where capitalized words may appear legitimately.
DE_IGNORE_SEGMENT_RE = re.compile(r"https?://\S+|\{[a-zA-Z0-9_.-]+\}")


def _extract_placeholders(text: str) -> set[str]:
    cleaned = text.replace("%%", "")
    # Normalize unnumbered %s with %1$s only when single; keep exact tokens otherwise
    return set(PLACEHOLDER_RE.findall(cleaned))


def _load_config(repo_root: Path, config_path: Path | None) -> dict[str, Any]:
    cfg = dict(DEFAULT_CONFIG)
    path = config_path if config_path else repo_root / ".i18n-check.json"
    if path.is_file():
        loaded = json.loads(path.read_text(encoding="utf-8"))
        if isinstance(loaded, dict):
            cfg.update(loaded)
    return cfg


def _rel(path: Path | None, repo_root: Path) -> str:
    if path is None:
        return "."
    try:
        return path.relative_to(repo_root).as_posix()
    except ValueError:
        return str(path)


def _check_informal_de(text: str, key: str, allowlist: set[str]) -> str | None:
    if key in allowlist:
        return None
    scrubbed = DE_IGNORE_SEGMENT_RE.sub("", text)
    m = FORMAL_DE_RE.search(scrubbed)
    if m:
        return f"Key '{key}': formal German '{m.group(1)}' found — use informal 'Du'"
    return None


def validate_suite(
    suite: LocaleSuite,
    repo_root: Path,
    cfg: dict[str, Any],
    strict: bool = False,
) -> list[Issue]:
    issues = list(suite.parse_issues)
    req_langs = [lang.lower() for lang in cfg.get("required_languages", ["en", "de"])]
    ignore_keys = set(cfg.get("ignore_keys", []))
    allow_partial = bool(cfg.get("allow_extra_locales_partial", True))
    de_allowlist = set(cfg.get("informal_de_allowlist", []))
    informal_mode = str(cfg.get("informal_de", "auto")).lower()
    if informal_mode == "auto":
        informal_mode = suite.default_informal_de
    if strict and informal_mode == "warn":
        informal_mode = "error"

    # For HA integrations: verify strings.json <-> en.json parity too
    if suite.kind == "ha_integration" and suite.source_keys:
        if "en" in suite.locales:
            s_keys = set(suite.source_keys) - ignore_keys
            en_keys = set(suite.locales["en"]) - ignore_keys
            missing = sorted(s_keys - en_keys)
            extra = sorted(en_keys - s_keys)
            en_file = _rel(suite.file_map.get("en"), repo_root)
            if missing:
                issues.append(
                    Issue(
                        "error",
                        suite.name,
                        en_file,
                        f"Missing keys from strings.json ({len(missing)}): {missing[:10]}",
                    )
                )
            if extra:
                issues.append(
                    Issue(
                        "error",
                        suite.name,
                        en_file,
                        f"Extra keys not in strings.json ({len(extra)}): {extra[:10]}",
                    )
                )
        else:
            # Treat strings.json as base reference if en.json is absent
            base_keys = suite.source_keys
            suite.locales.setdefault("en", base_keys)
            issues.append(
                Issue(
                    "error",
                    suite.name,
                    _rel(suite.file_map.get("strings"), repo_root),
                    "Missing translations/en.json",
                )
            )

    if "en" not in suite.locales:
        if any(lang in suite.locales for lang in req_langs):
            issues.append(
                Issue(
                    "error",
                    suite.name,
                    _rel(suite.root, repo_root),
                    "Missing default 'en' locale",
                )
            )
        return issues

    en_map = suite.locales["en"]
    translatable_en = {
        k: v
        for k, v in en_map.items()
        if k not in suite.non_translatable and k not in ignore_keys
    }

    # Check required languages exist
    for lang in req_langs:
        if lang not in suite.locales:
            issues.append(
                Issue(
                    "error",
                    suite.name,
                    _rel(suite.root, repo_root),
                    f"Missing required locale '{lang}'",
                )
            )

    # Empty check on EN
    en_file = _rel(suite.file_map.get("en"), repo_root)
    for k, v in en_map.items():
        if k in ignore_keys:
            continue
        if not str(v).strip():
            issues.append(
                Issue("error", suite.name, en_file, f"Empty EN value for key '{k}'")
            )

    # Check every locale present
    for lang, loc_map in sorted(suite.locales.items()):
        if lang == "en":
            continue
        is_required = lang in req_langs
        loc_file = _rel(suite.file_map.get(lang), repo_root)

        if is_required or not allow_partial:
            missing = sorted(set(translatable_en) - set(loc_map) - ignore_keys)
            extra = sorted(set(loc_map) - set(en_map) - ignore_keys)
            if missing:
                issues.append(
                    Issue(
                        "error",
                        suite.name,
                        loc_file,
                        f"Missing '{lang}' keys ({len(missing)}): {missing[:10]}",
                    )
                )
            if extra:
                issues.append(
                    Issue(
                        "error",
                        suite.name,
                        loc_file,
                        f"Extra '{lang}' keys not in EN ({len(extra)}): {extra[:10]}",
                    )
                )

        for k, v in loc_map.items():
            if k in ignore_keys:
                continue
            if not str(v).strip():
                issues.append(
                    Issue(
                        "error",
                        suite.name,
                        loc_file,
                        f"Empty '{lang}' value for key '{k}'",
                    )
                )
                continue
            if k in translatable_en:
                en_ph = _extract_placeholders(en_map[k])
                loc_ph = _extract_placeholders(v)
                if en_ph != loc_ph:
                    sev = "error" if (is_required or not allow_partial) else "warning"
                    issues.append(
                        Issue(
                            sev,
                            suite.name,
                            loc_file,
                            f"Placeholder mismatch for '{k}': EN={sorted(en_ph)} vs {lang}={sorted(loc_ph)}",
                        )
                    )
            if lang == "de" and informal_mode in ("warn", "error"):
                msg = _check_informal_de(v, k, de_allowlist)
                if msg:
                    issues.append(Issue(informal_mode, suite.name, loc_file, msg))

    return issues


def _suite_matches_paths(
    suite: LocaleSuite, repo_root: Path, norm_paths: list[str]
) -> bool:
    """Return True when a locale suite intersects any changed repo-relative path."""
    root_resolved = repo_root.resolve()
    try:
        suite_rel = suite.root.resolve().relative_to(root_resolved).as_posix()
    except ValueError:
        suite_rel = ""
    if suite_rel and suite_rel != ".":
        if any(
            p == suite_rel
            or p.startswith(suite_rel + "/")
            or suite_rel.startswith(p + "/")
            for p in norm_paths
        ):
            return True
    for fpath in suite.file_map.values():
        try:
            frel = fpath.resolve().relative_to(root_resolved).as_posix()
        except ValueError:
            continue
        if frel in norm_paths:
            return True
        fdir = Path(frel).parent.as_posix()
        if fdir and fdir != "." and any(p.startswith(fdir + "/") for p in norm_paths):
            return True
    return False


def check_repo(
    repo_root: Path,
    config_path: Path | None = None,
    strict: bool = False,
    scan_code_override: bool = False,
    only_paths: list[str] | None = None,
) -> tuple[list[LocaleSuite], list[Issue]]:
    cfg = _load_config(repo_root, config_path)
    suites = discover_suites(repo_root, cfg)
    suites.extend(discover_flutter_suites(repo_root, list(cfg.get("ignore_paths", []))))
    if only_paths:
        norm_paths = [p.replace("\\", "/").strip("/") for p in only_paths if p.strip()]
        if norm_paths:
            suites = [s for s in suites if _suite_matches_paths(s, repo_root, norm_paths)]
            if not suites:
                return [], []
    issues: list[Issue] = []
    for suite in suites:
        issues.extend(validate_suite(suite, repo_root, cfg, strict=strict))
    if not only_paths:
        issues.extend(scan_desktop_tr_keys(repo_root, suites))
        issues.extend(scan_dart_l10n_keys(repo_root, suites))
    if scan_code_override or (not only_paths and cfg.get("hardcoded_ui_scan", False)):
        issues.extend(scan_compose_hardcoded(repo_root, cfg))
    return suites, issues


def _print_issues(issues: list[Issue], as_json: bool, suite_count: int) -> None:
    if as_json:
        payload = {
            "suites": suite_count,
            "errors": sum(1 for i in issues if i.severity == "error"),
            "warnings": sum(1 for i in issues if i.severity == "warning"),
            "issues": [i.__dict__ for i in issues],
        }
        print(json.dumps(payload, indent=2, ensure_ascii=False))
        return
    if suite_count == 0 and not issues:
        print("No i18n suites detected.")
        return
    gha = os.environ.get("GITHUB_ACTIONS") == "true"
    for issue in issues:
        if gha:
            print(
                f"::{issue.severity} file={issue.file},title=i18n ({issue.suite})::{issue.message}"
            )
        else:
            tag = "ERROR" if issue.severity == "error" else "WARN"
            print(f"[{tag}] ({issue.suite}) {issue.file}: {issue.message}")
    err_cnt = sum(1 for i in issues if i.severity == "error")
    warn_cnt = sum(1 for i in issues if i.severity == "warning")
    print(
        f"i18n check: {suite_count} suite(s), {err_cnt} error(s), {warn_cnt} warning(s)."
    )


def _self_test() -> int:
    with tempfile.TemporaryDirectory() as td:
        root = Path(td)
        en = root / "app/src/main/res/values/strings.xml"
        de = root / "app/src/main/res/values-de/strings.xml"
        en.parent.mkdir(parents=True)
        de.parent.mkdir(parents=True)
        en.write_text(
            '<resources><string name="app_name" translatable="false">Demo</string>'
            '<string name="hi">Hello %1$s</string></resources>',
            encoding="utf-8",
        )
        de.write_text(
            '<resources><string name="hi">Hallo %1$s</string></resources>',
            encoding="utf-8",
        )
        suites, issues = check_repo(root)
        errs = [i for i in issues if i.severity == "error"]
        assert len(suites) == 1 and not errs, f"Self-test failed: {issues}"
    print("check_i18n self-test PASSED")
    return 0


def main() -> int:
    parser = argparse.ArgumentParser(
        description="Universal i18n & translation parity checker"
    )
    parser.add_argument("--repo-root", default=".", help="Path to repository root")
    parser.add_argument(
        "--config", default=None, help="Optional path to .i18n-check.json"
    )
    parser.add_argument(
        "--strict", action="store_true", help="Promote warnings to errors"
    )
    parser.add_argument(
        "--scan-code",
        action="store_true",
        help="Enable Compose hardcoded UI string scan",
    )
    parser.add_argument(
        "--paths",
        nargs="*",
        default=None,
        help="Optional repo-relative changed paths to scope suites",
    )
    parser.add_argument("--json", action="store_true", help="Emit JSON output")
    parser.add_argument(
        "--self-test", action="store_true", help="Run built-in smoke test"
    )
    args = parser.parse_args()

    if args.self_test:
        return _self_test()

    root = Path(args.repo_root).resolve()
    cfg_path = Path(args.config).resolve() if args.config else None
    suites, issues = check_repo(
        root,
        cfg_path,
        strict=args.strict,
        scan_code_override=args.scan_code,
        only_paths=args.paths,
    )
    _print_issues(issues, args.json, len(suites))
    return 1 if any(i.severity == "error" for i in issues) else 0


if __name__ == "__main__":
    raise SystemExit(main())
