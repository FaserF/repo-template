"""Fast pure-stdlib quality guards shared by PreToolUse, PostToolUse & Stop hooks."""

from __future__ import annotations

import ast
import os
import re
import shutil
import subprocess
import sys
from pathlib import Path

MAX_LINES = 500
_LINE_SUFFIXES = frozenset({
    ".py", ".kt", ".kts", ".java", ".ts", ".tsx", ".js", ".jsx", ".mjs", ".cjs",
    ".go", ".rs", ".cs", ".dart", ".sh", ".ps1", ".css", ".yml", ".yaml", ".md",
})
_AUTO_EXCL_NAMES = frozenset({
    "changelog.md", "package-lock.json", "yarn.lock", "pnpm-lock.yaml",
    "uv.lock", "cargo.lock", "pubspec.lock", "go.sum", "strings.json",
    "strings.xml", "demo-data.json", "project_manifest.json", "repository.json",
})
_AUTO_EXCL_PREFIXES = ("license", "notice", "third_party", "copying")
_AUTO_EXCL_FRAGS = (
    "/translations/", "/locales/", "/i18n/", "/resources/i18n/",
    "/vendor/", "/node_modules/", "/dist/", "/build/", "/static/assets/", "/static/panel/", "/static/dashboard/", "/.venv/", "/.git/",
    "/.faserf-swarm/", "/coverage/", "/target/",
)
_AUTO_EXCL_SUFFIXES = (".min.js", ".min.css", ".bundle.js", ".bundle.css", ".map", ".d.ts", ".lock", ".svg")
_TEST_FILE_RE = re.compile(r"(?:^|/)(?:tests?|__tests__|androidTest)/|(?:^|/)test_[^/]+\.py$|_test\.py$|Test\.kt$|\.test\.[jt]sx?$")
_TAILSCALE_IP_RE = re.compile(r"\b100\.(?:6[4-9]|[7-9]\d|1[01]\d|12[0-7])\.\d{1,3}\.\d{1,3}\b")
_RFC1918_RE = re.compile(
    r"\b(?:10\.\d{1,3}\.\d{1,3}\.\d{1,3}|192\.168\.\d{1,3}\.\d{1,3}|172\.(?:1[6-9]|2\d|3[01])\.\d{1,3}\.\d{1,3})\b"
)
_PRIV_DOMAIN_RE = re.compile(r"\b[a-z0-9.-]*" + r"fabiseitz" + r"\." + r"de\b", re.IGNORECASE)
_USES_RE = re.compile(r"^\s*-?\s*uses:\s*([^\s#]+)")
_SHA_PIN_RE = re.compile(r"@[0-9a-f]{40}$")
_REUSABLE_RE = re.compile(r"^FaserF/repo-template/\.github/workflows/reusable-[\w.-]+\.yml@v\d+$")
_PRIVATE_REPO_HINT_RE = re.compile(r"(?:wiki-docs|homelab|infra-private|jarvis-private)", re.IGNORECASE)


def _norm_rel(path: Path, repo_root: Path | None) -> str:
    if repo_root is None:
        return path.as_posix()
    try:
        return path.resolve().relative_to(repo_root.resolve()).as_posix()
    except ValueError:
        return path.as_posix()


def _load_repo_line_excludes(repo_root: Path | None) -> set[str]:
    if repo_root is None:
        return set()
    cfg = repo_root / ".github" / "repo-config.yml"
    if not cfg.is_file():
        return set()
    excludes: set[str] = set()
    try:
        for raw in cfg.read_text(encoding="utf-8", errors="replace").splitlines():
            st = raw.strip()
            if st.startswith(("- path:", "path:")):
                excludes.add(st.split(":", 1)[1].strip().strip("\"'"))
    except OSError:
        return excludes
    return excludes


def is_excluded_from_line_limit(rel_path: str, repo_root: Path | None = None) -> bool:
    norm = rel_path.replace("\\", "/").lstrip("./")
    low = norm.lower()
    padded = f"/{low}"
    name = low.rsplit("/", 1)[-1]
    if name in _AUTO_EXCL_NAMES or name.startswith(_AUTO_EXCL_PREFIXES):
        return True
    if any(frag in padded for frag in _AUTO_EXCL_FRAGS):
        return True
    if low.endswith(_AUTO_EXCL_SUFFIXES):
        return True
    return norm in _load_repo_line_excludes(repo_root)


def check_kdoc_nested_comments(path: Path, raw: str, rel: str | None = None) -> list[str]:
    """Detect nested ``/*`` inside Kotlin block/KDoc comments and unclosed comments."""
    label = rel or path.name
    errors: list[str] = []
    n = len(raw)
    i = 0
    line = 1
    depth = 0
    start_line = 0
    in_line = in_str = in_triple = in_char = False
    while i < n:
        ch = raw[i]
        nxt = raw[i + 1] if i + 1 < n else ""
        if ch == "\n":
            line += 1
            in_line = False
            i += 1
            continue
        if in_line:
            i += 1
            continue
        if depth > 0:
            if ch == "/" and nxt == "*":
                depth += 1
                errors.append(f"{label}:{line}: [KDOC_NESTED_BLOCK_COMMENT] Nested '/*' inside comment (opened line {start_line})")
                i += 2
                continue
            if ch == "*" and nxt == "/":
                depth -= 1
                i += 2
                continue
            i += 1
            continue
        if in_triple:
            if raw[i : i + 3] == '"""':
                in_triple = False
                i += 3
                continue
            i += 1
            continue
        if in_str:
            if ch == "\\" and i + 1 < n:
                line += 1 if nxt == "\n" else 0
                i += 2
                continue
            if ch == '"':
                in_str = False
            i += 1
            continue
        if in_char:
            if ch == "\\" and i + 1 < n:
                line += 1 if nxt == "\n" else 0
                i += 2
                continue
            if ch == "'":
                in_char = False
            i += 1
            continue
        if ch == "/" and nxt == "/":
            in_line = True
            i += 2
        elif ch == "/" and nxt == "*":
            depth = 1
            start_line = line
            i += 2
        elif raw[i : i + 3] == '"""':
            in_triple = True
            i += 3
        elif ch == '"':
            in_str = True
            i += 1
        elif ch == "'":
            in_char = True
            i += 1
        else:
            i += 1
    if depth > 0:
        errors.append(f"{label}:{start_line}: [KDOC_UNCLOSED_BLOCK_COMMENT] Unclosed block/KDoc comment")
    return errors


def check_python_ast_hygiene(path: Path, raw: str, rel: str | None = None) -> list[str]:
    """AST check for ``raise e`` without ``from`` and silent ``except: pass``."""
    label = rel or path.name
    if _TEST_FILE_RE.search(label.replace("\\", "/")):
        return []
    try:
        tree = ast.parse(raw, filename=label)
    except SyntaxError as exc:
        return [f"{label}:{exc.lineno or 1}: [PY_SYNTAX_ERROR] {exc.msg}"]
    issues: list[str] = []
    for node in ast.walk(tree):
        if not isinstance(node, ast.ExceptHandler):
            continue
        if len(node.body) == 1 and isinstance(node.body[0], ast.Pass):
            issues.append(f"{label}:{node.lineno}: [PY_SILENT_EXCEPT] Silent 'except: pass' swallows errors")
        if node.name:
            stack: list[ast.AST] = list(node.body)
            while stack:
                cur = stack.pop()
                if isinstance(cur, (ast.FunctionDef, ast.AsyncFunctionDef, ast.ClassDef)):
                    continue
                if isinstance(cur, ast.ExceptHandler) and cur.name == node.name:
                    continue
                if isinstance(cur, ast.Raise) and cur.cause is None and isinstance(cur.exc, ast.Name) and cur.exc.id == node.name:
                    issues.append(f"{label}:{cur.lineno}: [PY_BARE_RERAISE] Use 'raise' or 'raise ... from {node.name}'")
                stack.extend(ast.iter_child_nodes(cur))
    return issues


def _is_private_repo(repo_root: Path | None) -> bool:
    if repo_root is None:
        return False
    if _PRIVATE_REPO_HINT_RE.search(repo_root.name):
        return True
    git_cfg = repo_root / ".git" / "config"
    if git_cfg.is_file():
        try:
            txt = git_cfg.read_text(encoding="utf-8", errors="replace")
            if _PRIVATE_REPO_HINT_RE.search(txt):
                return True
        except OSError:
            return False
    return False


def check_private_data_leak(path: Path, raw: str, repo_root: Path | None = None, rel: str | None = None) -> list[str]:
    """Flag private domains, Tailscale IPs, and non-exempt RFC1918 literals in public repos."""
    label = rel or path.name
    if _is_private_repo(repo_root) or label.endswith((".gitleaksignore", "check_private_data.py", "check-privacy.py", "quality_guards.py")):
        return []
    issues: list[str] = []
    for ln, line in enumerate(raw.splitlines(), start=1):
        if "noqa: privacy" in line or "noqa:privacy" in line:
            continue
        if _PRIV_DOMAIN_RE.search(line):
            issues.append(f"{label}:{ln}: [PRIVACY_DOMAIN] Private domain literal detected in public repo")
        if _TAILSCALE_IP_RE.search(line):
            issues.append(f"{label}:{ln}: [PRIVACY_TAILSCALE_IP] Tailscale 100.64/10 IP literal detected")
        elif _RFC1918_RE.search(line) and "example" not in line.lower():
            issues.append(f"{label}:{ln}: [PRIVACY_RFC1918] RFC1918 IP literal detected (use RFC 5737 TEST-NET or mock)")
        if len(issues) >= 5:
            break
    return issues


def check_single_file(path: Path, repo_root: Path | None = None) -> list[str]:
    """Run fast single-file hygiene checks (line limit, KDoc, Python AST, privacy)."""
    if not path.is_file() or path.stat().st_size > 2_000_000:
        return []
    rel = _norm_rel(path, repo_root)
    if path.suffix.lower() not in _LINE_SUFFIXES:
        return []
    try:
        raw = path.read_text(encoding="utf-8", errors="replace")
    except OSError:
        return []
    issues: list[str] = []
    if not is_excluded_from_line_limit(rel, repo_root):
        count = raw.count("\n") + (1 if raw and not raw.endswith("\n") else 0)
        if count > MAX_LINES:
            issues.append(f"{rel}:{count}: [FILE_LINE_LIMIT] {count} lines exceeds limit ({MAX_LINES})")
    if path.suffix.lower() in (".kt", ".kts"):
        issues.extend(check_kdoc_nested_comments(path, raw, rel))
    if path.suffix.lower() == ".py":
        issues.extend(check_python_ast_hygiene(path, raw, rel))
    if not rel.endswith((".md", ".txt")):
        issues.extend(check_private_data_leak(path, raw, repo_root, rel))
    return issues


def _git_files(repo_root: Path, args: list[str]) -> list[str]:
    try:
        res = subprocess.run(["git", *args], cwd=str(repo_root), capture_output=True, text=True, encoding="utf-8", errors="replace", timeout=4, check=False)
        return [ln.strip() for ln in res.stdout.splitlines() if ln.strip()] if res.returncode == 0 else []
    except (OSError, subprocess.SubprocessError):
        return []


def _check_workflow_pins(path: Path, rel: str) -> list[str]:
    issues: list[str] = []
    for ln, line in enumerate(path.read_text(encoding="utf-8", errors="replace").splitlines(), start=1):
        st = line.strip()
        if not st or st.startswith("#"):
            continue
        m = _USES_RE.match(line)
        if m:
            ref = m.group(1)
            if not ref.startswith("./") and not _REUSABLE_RE.match(ref) and not _SHA_PIN_RE.search(ref):
                issues.append(f"{rel}:{ln}: [WORKFLOW_UNPINNED_ACTION] '{ref}' should use a 40-hex commit SHA")
    return issues


def _is_repo_i18n_enabled(cfg_text: str) -> bool:
    section = ""
    features_indent: int | None = None
    for raw in cfg_text.splitlines():
        st = raw.split("#", 1)[0].strip()
        if not st:
            continue
        indent = len(raw) - len(raw.lstrip())
        if indent == 0:
            if re.match(r"^i18n\s*:\s*true\b", st, re.I):
                return True
            section = st[:-1].strip().lower() if st.endswith(":") else ""
            features_indent = None
            continue
        if section == "features":
            if features_indent is None:
                features_indent = indent
            if indent == features_indent and re.match(r"^i18n\s*:\s*true\b", st, re.I):
                return True
    return False


def _check_staged_i18n(repo_root: Path, staged: list[str]) -> list[str]:
    cfg = repo_root / ".github" / "repo-config.yml"
    gate = Path(__file__).resolve().parent / "gates" / "check_i18n.py"
    kt_staged = [rel for rel in staged if rel.endswith(".kt") and (repo_root / rel).is_file()]
    if not kt_staged or not cfg.is_file():
        return []
    try:
        if not _is_repo_i18n_enabled(cfg.read_text(encoding="utf-8", errors="replace")):
            return []
        if not gate.is_file():
            return [f"[I18N_CHECK_ERROR] Missing gate script: {gate.name}"]
        r = subprocess.run(
            [sys.executable, str(gate), "--repo-root", str(repo_root), "--scan-code", "--paths", *kt_staged],
            cwd=str(repo_root), capture_output=True, text=True, encoding="utf-8", errors="replace", timeout=10, check=False,
        )
        if r.returncode != 0:
            err_lines = [ln.strip() for ln in (r.stdout + "\n" + r.stderr).splitlines() if "[ERROR]" in ln]
            return err_lines[:5] or ["[I18N_CHECK] check_i18n.py failed on staged Kotlin files"]
    except (OSError, subprocess.SubprocessError) as exc:
        return [f"[I18N_CHECK_ERROR] {exc}"]
    return []


def check_staged_commit_gate(repo_root: Path) -> list[str]:
    """Run fast blocking static checks on staged files before ``git commit``."""
    if os.environ.get("FASERF_SKIP_PRECOMMIT_GATE") == "1":
        return []
    staged = _git_files(repo_root, ["diff", "--cached", "--name-only", "--diff-filter=ACMR"])
    if not staged:
        return []
    issues: list[str] = []
    py_staged: list[str] = []
    for rel in staged:
        fp = repo_root / rel
        if not fp.is_file():
            continue
        issues.extend(check_single_file(fp, repo_root))
        if rel.endswith(".py"):
            py_staged.append(rel)
        if rel.startswith(".github/workflows/") and rel.endswith((".yml", ".yaml")):
            issues.extend(_check_workflow_pins(fp, rel))
        if len(issues) >= 12:
            return issues[:12]
    issues.extend(_check_staged_i18n(repo_root, staged))
    if len(issues) >= 12:
        return issues[:12]
    if py_staged and shutil.which("ruff"):
        try:
            r = subprocess.run(
                ["ruff", "check", "--select", "E,F,W,I,UP", "--ignore", "E501,C901", *py_staged],
                cwd=str(repo_root), capture_output=True, text=True, encoding="utf-8", errors="replace", timeout=4, check=False,
            )
            if r.returncode != 0:
                lines = [ln.strip() for ln in (r.stdout or r.stderr).splitlines() if ln.strip()][:5]
                issues.append(f"[RUFF_CHECK] {'; '.join(lines)}")
        except (OSError, subprocess.SubprocessError):
            return issues[:12]
    inv = repo_root / "scripts" / "check-ci-invariants.py"
    if inv.is_file():
        try:
            r = subprocess.run(
                ["python3", str(inv)], cwd=str(repo_root), capture_output=True, text=True, encoding="utf-8", errors="replace", timeout=4, check=False,
            )
            if r.returncode != 0:
                lines = [ln.strip() for ln in (r.stderr or r.stdout).splitlines() if ln.strip()][:4]
                issues.extend(lines or ["[CI_INVARIANTS] check-ci-invariants.py failed"])
        except (OSError, subprocess.SubprocessError):
            return issues[:12]
    return issues[:12]


def check_working_tree_stop_gate(repo_root: Path) -> list[str]:
    """Run fast quality checks on modified tracked files during Stop hook."""
    modified = _git_files(repo_root, ["diff", "--name-only", "--diff-filter=ACMR", "HEAD"])
    issues: list[str] = []
    for rel in modified[:40]:
        fp = repo_root / rel
        if fp.is_file():
            issues.extend(check_single_file(fp, repo_root))
        if len(issues) >= 10:
            break
    return issues[:10]
