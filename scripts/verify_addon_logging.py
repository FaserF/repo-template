#!/usr/bin/env python3
# SPDX-License-Identifier: MIT
"""Verify unified logging compliance across all active Home Assistant add-ons."""
from __future__ import annotations

import pathlib
import re
import subprocess
import sys

import yaml

__version__ = "12.6.10"

VALID_LEVEL_TOKENS = {"trace", "debug", "info", "notice", "warning", "error", "fatal"}
RAW_ECHO_RE = re.compile(r"^\s*echo(?:\s+-[enE]+)?\s+(.*)$")
DATA_OUTPUT_HINT_RE = re.compile(r"(?:>>?|\||&\s*$|# raw-echo-ok|\$\()")


def _is_raw_logging_echo(line: str, in_heredoc: bool, in_func_return: bool) -> bool:
    if in_heredoc or in_func_return:
        return False
    stripped = line.strip()
    if not stripped or stripped.startswith("#"):
        return False
    # Skip config-writing blocks: { echo "text"; } > file or { echo "text"; } >> file
    if stripped.startswith("{ echo") and stripped.endswith("; }"):
        return False
    match = RAW_ECHO_RE.match(line)
    if not match:
        return False
    rest = match.group(1)
    if DATA_OUTPUT_HINT_RE.search(rest):
        return False
    if "printf" in stripped:
        return False
    # Ignore very short bare echoes (blank line separators / single tokens piped via subshells)
    if rest.strip() in {'""', "''", ""}:
        return False
    return True



def _redirected_block_lines(lines: list[str]) -> set[int]:
    """Return 1-based line numbers inside `{ ... } > file` or `{ ... } >> file` blocks."""
    skip: set[int] = set()
    stack: list[int] = []
    for idx, raw in enumerate(lines, start=1):
        st = raw.strip()
        if st == "{":
            stack.append(idx)
        elif st.startswith("}") and stack:
            start = stack.pop()
            if re.search(r"\}\s*>>?", st):
                skip.update(range(start, idx + 1))
    return skip

def _check_shell_script(path: pathlib.Path, check_raw_echo: bool) -> list[str]:
    issues: list[str] = []
    res = subprocess.run(["bash", "-n", str(path)], capture_output=True, text=True)
    if res.returncode != 0:
        err = (res.stderr or res.stdout).strip().splitlines()[0]
        issues.append(f"{path}: [SYNTAX] {err}")
        return issues
    if not check_raw_echo:
        return issues

    text = path.read_text(encoding="utf-8", errors="replace")
    heredoc_end: str | None = None
    in_stdout_helper = False
    brace_depth = 0
    all_lines = text.splitlines()
    redir_skip = _redirected_block_lines(all_lines)
    for idx, line in enumerate(all_lines, start=1):
        if idx in redir_skip:
            continue
        if heredoc_end is not None:
            if line.strip() == heredoc_end:
                heredoc_end = None
            continue
        hd = re.search(r"<<-?\s*['\"]?([A-Za-z_][A-Za-z0-9_]*)['\"]?", line)
        if hd and not line.strip().startswith("#"):
            heredoc_end = hd.group(1)
        # Skip simple stdout-returning helper functions (map/get/format/normalize)
        if re.match(r"^\s*(?:function\s+)?[a-zA-Z0-9_:.-]*?(?:map|get|norm|format|resolve|rank|select|to_)[a-zA-Z0-9_:.-]*\s*\(\)\s*\{", line):
            in_stdout_helper = True
            brace_depth = line.count("{") - line.count("}")
            continue
        if in_stdout_helper:
            brace_depth += line.count("{") - line.count("}")
            if brace_depth <= 0:
                in_stdout_helper = False
            continue
        if _is_raw_logging_echo(line, False, False):
            issues.append(f"{path}:{idx}: [RAW_ECHO] {line.strip()[:100]}")
    return issues


def audit_addon(addon_dir: pathlib.Path) -> list[str]:
    issues: list[str] = []
    cfg_path = addon_dir / "config.yaml"
    try:
        cfg = yaml.safe_load(cfg_path.read_text(encoding="utf-8")) or {}
    except Exception as exc:
        return [f"{cfg_path}: [YAML] {exc}"]

    options = cfg.get("options") if isinstance(cfg.get("options"), dict) else {}
    schema = cfg.get("schema") if isinstance(cfg.get("schema"), dict) else {}
    if "log_level" not in options:
        issues.append(f"{cfg_path}: [MISSING_LOG_LEVEL_OPTION] options.log_level missing")
    else:
        default_lvl = str(options.get("log_level", "")).strip().lower()
        if default_lvl not in VALID_LEVEL_TOKENS:
            issues.append(f"{cfg_path}: [INVALID_LOG_LEVEL_DEFAULT] got '{default_lvl}'")
    sch_val = str(schema.get("log_level", "")).strip()
    if not sch_val.startswith("list("):
        issues.append(f"{cfg_path}: [MISSING_LOG_LEVEL_SCHEMA] schema.log_level must be list(...)")

    tr_en = addon_dir / "translations" / "en.yaml"
    if tr_en.is_file():
        tr_text = tr_en.read_text(encoding="utf-8", errors="replace")
        if "log_level:" not in tr_text:
            issues.append(f"{tr_en}: [MISSING_LOG_LEVEL_TRANSLATION]")

    runtime_scripts: list[pathlib.Path] = []
    for pat in ("rootfs/run.sh", "rootfs/etc/cont-init.d/*", "rootfs/etc/services.d/*/run", "rootfs/etc/s6-overlay/s6-rc.d/*/run"):
        for p in sorted(addon_dir.glob(pat)):
            if p.is_file():
                runtime_scripts.append(p)
    for s in sorted(addon_dir.rglob("*.sh")):
        if s.is_file() and s not in runtime_scripts:
            issues.extend(_check_shell_script(s, check_raw_echo=False))
    for s in runtime_scripts:
        head = s.read_text(encoding="utf-8", errors="replace").splitlines()[:1]
        shebang = head[0] if head else ""
        if "python" in shebang or "node" in shebang or "execline" in shebang:
            continue
        issues.extend(_check_shell_script(s, check_raw_echo=True))
    return issues


def main(argv: list[str]) -> int:
    root = pathlib.Path(argv[1] if len(argv) > 1 else ".").resolve()
    addons = sorted(p.parent for p in root.glob("*/config.yaml") if not p.parent.name.startswith("."))
    if not addons:
        print(f"No add-ons found under {root}", file=sys.stderr)
        return 2
    total_issues = 0
    passed = 0
    for addon in addons:
        errs = audit_addon(addon)
        if errs:
            total_issues += len(errs)
            print(f"[FAIL] {addon.name} ({len(errs)} issues)")
            for e in errs:
                print(f"  - {e}")
        else:
            passed += 1
    print(f"Addon logging audit: {passed}/{len(addons)} passed, {total_issues} issues")
    return 0 if total_issues == 0 else 1


if __name__ == "__main__":
    raise SystemExit(main(sys.argv))
