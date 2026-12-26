"""Deep parity, stub, docs-freshness, and E2E readiness checks for /swarm-review."""

from __future__ import annotations

import json
import os
import re
from pathlib import Path

from swarm_review_ha_checks import run_ha_integration_checks
from swarm_review_profiles import IGNORE_DIRS, is_test_file

_MAX_DETECTOR_HITS, _MAX_FILE_BYTES = 8, 250_000
_UI_EXTS = frozenset({".ts", ".tsx", ".js", ".jsx", ".mjs", ".vue", ".svelte", ".html"})
_SCRIPT_EXTS = frozenset({".py", ".sh", ".bash", ".js", ".mjs", ".ts", ".tsx", ".jsx", ".ps1"})

_GATEWAY_PREFIXES_RE = re.compile(r"MEDIA_HUB_PREFIXES\s*(?::[^=]+)?=\s*(?:frozenset|set)?\s*\(?[\(\[\{]([\s\S]*?)[\)\]\}]\)?")
_FEATURE_KEYS_RE = re.compile(r"FEATURE_FLAG_KEYS\s*(?::[^=]+)?=\s*(?:frozenset|set)?\s*\(?[\(\[\{]([\s\S]*?)[\)\]\}]\)?")
_QUOTED_STR_RE = re.compile(r"""["']([^"']+)["']""")
_API_V1_PY_RE = re.compile(r"""["'](/api/v1/([a-zA-Z0-9_-]+)(?:/[^"'\s?#]*)?)["']""")
_API_V1_WEB_RE = re.compile(r"""["'`](/api/v1/[^"'`\s?#]+)""")
_ROUTER_PREFIX_RE = re.compile(r"""APIRouter\([^)]*prefix\s*=\s*["'](/api/v1/[^"']+)["']""")
_ROUTE_DEC_RE = re.compile(r"""@\w+\.(?:get|post|put|patch|delete|api_route|websocket)\(\s*["'](/[^"']*)["']""")
_FLAG_RE = re.compile(r"\b([A-Z][A-Z0-9_]*_ENABLED)\b")
_TEMPLATE_EXPR_RE = re.compile(r"\$\{[^}]+\}")
_PARAM_SEG_RE = re.compile(r"^(?:\{[^}]+\}|<[^>]+>|:[a-zA-Z_][a-zA-Z0-9_]*|\*)$")
_GAME_ENGINE_NAME_RE = re.compile(r"(?:game|engine|sim(?:ulation)?|bot|arena|match|round|physics|rng|random|dice|card|arcade)", re.I)
_MATH_SIN_RE = re.compile(r"\bMath\.sin\s*\(")
_STUB_LABEL_RE = re.compile(r"\b(?:Log Round|Step Bot Turn)\b")
_NOT_IMPL_RE = re.compile(r"\bNotImplementedError\b")
_ABC_FILE_RE = re.compile(r"\(\s*(?:ABC|Protocol|ABCMeta)\b|metaclass\s*=\s*ABCMeta\b")
_PLUGIN_CLAIM_RE = re.compile(r"\b(\d+)\s+(?:(?:modular|built-in|official)\s+)?plugins\b", re.I)
_CLAIM_EXCLUDE_BEFORE_RE = re.compile(
    r"\b(?:first|top|last|next|only|at\s+least|up\s+to|max(?:imum)?|min(?:imum)?|select|install|enable|disable|remove|add|"
    r"per|every|any|some|other|additional|extra|new|legacy|deprecated|external|custom|third-party|these|those|following|e\.g\.)\s+$",
    re.I,
)
_CLAIM_EXCLUDE_AFTER_RE = re.compile(r"^\s+(?:failed|disabled|skipped|loaded|running|installed|selected|enabled|found|missing|below|above|per|needed|required)\b", re.I)
_HARDCODED_ROOT_RE = re.compile(r"/ro" + r"ot/")
_SPEC_FILE_RE = re.compile(r"\.spec\.(?:ts|tsx|js|jsx|mjs)$", re.I)
_DOCS_FRESHNESS_FILES: tuple[str, ...] = ("README.md", ".website.yml", "docs/plugins.md", "docs/reference/plugins-catalog.md", "demo-site/demo-data.json")


def _safe_read(path: Path) -> str:
    try:
        return path.read_text(encoding="utf-8", errors="replace") if path.is_file() and path.stat().st_size <= _MAX_FILE_BYTES else ""
    except OSError:
        return ""


def _iter_dir(base: Path) -> list[Path]:
    if not base.is_dir():
        return []
    out: list[Path] = []
    for cur, dirs, files in os.walk(base):
        dirs[:] = sorted(d for d in dirs if d not in IGNORE_DIRS)
        cur_p = Path(cur)
        out.extend(cur_p / fname for fname in sorted(files))
    return out


def _add(bucket: list[str], rel: str, line_no: int, note: str, added: list[int]) -> None:
    if added[0] >= _MAX_DETECTOR_HITS:
        return
    entry = f"{rel}:{line_no}: {note[:120]}" if line_no > 0 else f"{rel}: {note[:120]}"
    if entry not in bucket:
        bucket.append(entry)
        added[0] += 1


def _norm_segments(raw_path: str) -> tuple[str, ...]:
    cleaned = _TEMPLATE_EXPR_RE.sub("*", raw_path.split("?", 1)[0].split("#", 1)[0])
    cleaned = cleaned.removeprefix("/api/v1/").removeprefix("/api/v1")
    return tuple("*" if _PARAM_SEG_RE.match(s) else s for s in cleaned.strip("/").split("/") if s)


def _route_matches(client: tuple[str, ...], server_routes: set[tuple[str, ...]]) -> bool:
    if any(len(client) == len(s) and all(c == sv or c == "*" or sv == "*" for c, sv in zip(client, s, strict=True)) for s in server_routes):
        return True
    if client and client[-1] == "*":
        lit = client[:-1]
        return not lit or any(len(s) >= len(lit) and all(c == sv or c == "*" or sv == "*" for c, sv in zip(lit, s, strict=False)) for s in server_routes)
    return False


def _check_route_gateway_parity(root: Path, bucket: list[str]) -> None:
    server_dir, gateway_file = root / "server", root / "server" / "gateway.py"
    if not (server_dir.is_dir() and gateway_file.is_file()):
        return
    m_pref = _GATEWAY_PREFIXES_RE.search(_safe_read(gateway_file))
    gw_prefixes = {q.strip().removeprefix("/api/v1/").strip("/").split("/", 1)[0] for q in (_QUOTED_STR_RE.findall(m_pref.group(1)) if m_pref else [])}
    gw_prefixes.discard("")

    defined_routes: set[tuple[str, ...]] = set()
    missing_prefixes: dict[str, str] = {}
    for fpath in _iter_dir(server_dir):
        if fpath.suffix.lower() != ".py":
            continue
        rel, parts = fpath.relative_to(root).as_posix(), fpath.relative_to(server_dir).parts
        if "tests" in parts or "hermes_hub" in parts or is_test_file(rel, fpath.name):
            continue
        text = _safe_read(fpath)
        if not text:
            continue
        is_gw = fpath == gateway_file
        for m in _API_V1_PY_RE.finditer(text):
            if segs := _norm_segments(m.group(1)):
                defined_routes.add(segs)
            if not is_gw and gw_prefixes and m.group(2) not in gw_prefixes:
                missing_prefixes.setdefault(m.group(2), rel)
        for pm in _ROUTER_PREFIX_RE.finditer(text):
            base = pm.group(1).rstrip("/")
            if (bsegs := _norm_segments(base)) and not is_gw and gw_prefixes and bsegs[0] not in gw_prefixes:
                missing_prefixes.setdefault(bsegs[0], rel)
            defined_routes.update(s for dm in _ROUTE_DEC_RE.finditer(text) if (s := _norm_segments(base + dm.group(1))))

    added = [0]
    for prefix, rel in sorted(missing_prefixes.items()):
        _add(bucket, rel, 0, f"gateway parity: /api/v1/{prefix} missing from MEDIA_HUB_PREFIXES", added)

    web_src = root / "web" / "src"
    if not (web_src.is_dir() and defined_routes):
        return
    added_web, seen = [0], set()
    for fpath in _iter_dir(web_src):
        if fpath.suffix.lower() not in _UI_EXTS:
            continue
        rel = fpath.relative_to(root).as_posix()
        if is_test_file(rel, fpath.name):
            continue
        for idx, line in enumerate(_safe_read(fpath).splitlines(), 1):
            for m in _API_V1_WEB_RE.finditer(line):
                segs = _norm_segments(m.group(1))
                if segs and segs not in seen and not _route_matches(segs, defined_routes):
                    seen.add(segs)
                    _add(bucket, rel, idx, f"web/server route mismatch: {m.group(1)}", added_web)


def _check_feature_flag_parity(root: Path, bucket: list[str]) -> None:
    cfg_file, entry_file = root / "server" / "config.py", root / "server" / "entrypoint.py"
    if not (cfg_file.is_file() or entry_file.is_file()):
        return
    sources = sorted(root.glob("docker-compose*.yml")) + sorted(root.glob("docker-compose*.yaml"))
    if (root / "server").is_dir():
        sources.extend(sorted((root / "server").glob("*/core*.py")))

    found_flags: dict[str, tuple[str, int]] = {}
    for fpath in sources:
        rel = fpath.relative_to(root).as_posix()
        for idx, line in enumerate(_safe_read(fpath).splitlines(), 1):
            if not line.lstrip().startswith("#"):
                for m in _FLAG_RE.finditer(line):
                    found_flags.setdefault(m.group(1), (rel, idx))
    if not found_flags:
        return

    cfg_keys: set[str] | None = None
    if cfg_file.is_file():
        cfg_text = _safe_read(cfg_file)
        m_keys = _FEATURE_KEYS_RE.search(cfg_text)
        cfg_keys = set(_FLAG_RE.findall(m_keys.group(1) if m_keys else cfg_text))
    entry_flags = set(_FLAG_RE.findall(_safe_read(entry_file))) if entry_file.is_file() else None
    added = [0]
    for flag, (rel, idx) in sorted(found_flags.items()):
        missing = [name for name, pool in (("server/config.py", cfg_keys), ("server/entrypoint.py", entry_flags)) if pool is not None and flag not in pool]
        if missing:
            _add(bucket, rel, idx, f"feature flag {flag} missing from {', '.join(missing)}", added)


def _check_ui_stubs_and_fake_engines(root: Path, bucket: list[str]) -> None:
    added_sin, added_lbl, added_ni = [0], [0], [0]
    for fpath in _iter_dir(root):
        rel, ext = fpath.relative_to(root).as_posix(), fpath.suffix.lower()
        if is_test_file(rel, fpath.name) or fpath.name.startswith("swarm_review") or (ext not in _UI_EXTS and ext != ".py"):
            continue
        text = _safe_read(fpath)
        if not text:
            continue
        lines = text.splitlines()
        is_game = ext in _UI_EXTS and bool(_GAME_ENGINE_NAME_RE.search(rel))
        is_abc = ext == ".py" and bool(_ABC_FILE_RE.search(text))
        for idx, line in enumerate(lines, 1):
            if is_game and _MATH_SIN_RE.search(line):
                _add(bucket, rel, idx, "fake-engine smell: Math.sin pseudo-random loop in game/engine file", added_sin)
            if ext in _UI_EXTS and _STUB_LABEL_RE.search(line):
                _add(bucket, rel, idx, f"UI stub label detected: {line.strip()[:60]}", added_lbl)
            if ext == ".py" and _NOT_IMPL_RE.search(line) and not is_abc:
                if "@abstractmethod" not in "\n".join(lines[max(0, idx - 5) : idx]) and not any(h.startswith(f"{rel}:{idx}:") for h in bucket):
                    _add(bucket, rel, idx, "NotImplementedError stub outside tests/ABC", added_ni)


def _read_plugin_count(repo_json: Path) -> int | None:
    try:
        data = json.loads(_safe_read(repo_json) or "null")
    except json.JSONDecodeError:
        return None
    if isinstance(data, list):
        return len(data)
    if isinstance(data, dict) and isinstance(data.get("plugins"), list):
        return len(data["plugins"])
    return None


def _check_docs_and_plugin_freshness(root: Path, bucket: list[str]) -> None:
    added = [0]
    if (root / "docs" / "plugins.md").is_file() and (root / "docs" / "plugins" / "index.md").is_file():
        _add(bucket, "docs/plugins.md", 0, "Astro slug collision: both docs/plugins.md and docs/plugins/index.md exist", added)

    expected = _read_plugin_count(root / "plugins" / "repository.json")
    if expected is not None:
        for rel in _DOCS_FRESHNESS_FILES:
            for idx, line in enumerate(_safe_read(root / rel).splitlines(), 1):
                for m in _PLUGIN_CLAIM_RE.finditer(line):
                    claimed = int(m.group(1))
                    if claimed == expected or claimed < 2:
                        continue
                    before, after = line[max(0, m.start() - 24) : m.start()], line[m.end() : m.end() + 24]
                    if not (_CLAIM_EXCLUDE_BEFORE_RE.search(before) or _CLAIM_EXCLUDE_AFTER_RE.search(after)):
                        _add(bucket, rel, idx, f"stale plugin count: claims {claimed} plugins, repository.json has {expected}", added)

    added_root = [0]
    for subdir in ("scripts", "tests"):
        for fpath in _iter_dir(root / subdir):
            if fpath.suffix.lower() not in _SCRIPT_EXTS or fpath.name.startswith("swarm_review"):
                continue
            rel = fpath.relative_to(root).as_posix()
            for idx, line in enumerate(_safe_read(fpath).splitlines(), 1):
                if _HARDCODED_ROOT_RE.search(line):
                    _add(bucket, rel, idx, "hardcoded /ro" + "ot/ path in script/test", added_root)


def _check_playwright_e2e_readiness(root: Path, bucket: list[str]) -> None:
    if not ((root / "web").is_dir() or (root / "demo-site").is_dir()):
        return
    for fpath in _iter_dir(root):
        rel = fpath.relative_to(root).as_posix()
        if _SPEC_FILE_RE.search(fpath.name) or (("e2e/" in rel or "playwright/" in rel) and is_test_file(rel, fpath.name)):
            return
    _add(bucket, "web/", 0, "Playwright E2E gap: web/ or demo-site/ exists with zero *.spec.* / E2E test files", [0])


_COMPOSE_LOCALE_RE = re.compile(r"\bLocale\.getDefault\s*\(")
_UNBOUNDED_LOCK_RE = re.compile(r"(?:MulticastLock|WakeLock)\b[^\n]*|\.acquire\s*\(\s*\)")
_PROXY_HDR_RE = re.compile(r"""["'](?:X-Ingress-Path|X-Forwarded-For|X-Forwarded-Host|X-Forwarded-Prefix)["']""", re.I)
_VM_CTX_RE = re.compile(r"\bvm\.createContext\s*\(")
_ASYNC_DEF_RE = re.compile(r"^\s*async\s+def\s+\w+")
_SYNC_OPEN_RE = re.compile(r"\bwith\s+open\s*\(|\b\.read_text\s*\(|\b\.write_text\s*\(")


def _check_extended_security_and_runtime_smells(root: Path, signals: dict[str, list[str]]) -> None:
    bugs = signals.setdefault("bugs-logic-flow", [])
    sec = signals.setdefault("security-guard", [])
    eff = signals.setdefault("efficiency-power", [])
    added_loc, added_lock, added_hdr, added_vm, added_async = [0], [0], [0], [0], [0]
    for fpath in _iter_dir(root):
        rel, ext = fpath.relative_to(root).as_posix(), fpath.suffix.lower()
        if is_test_file(rel, fpath.name) or fpath.name.startswith("swarm_review"):
            continue
        if ext not in (".kt", ".py", ".js", ".mjs", ".ts"):
            continue
        text = _safe_read(fpath)
        if not text:
            continue
        lines = text.splitlines()
        is_compose = ext == ".kt" and "@Composable" in text
        in_async = False
        async_indent = -1
        for idx, line in enumerate(lines, 1):
            if is_compose and _COMPOSE_LOCALE_RE.search(line):
                _add(bugs, rel, idx, "NonObservableLocale risk: Locale.getDefault() in @Composable file", added_loc)
            if ext == ".kt" and _UNBOUNDED_LOCK_RE.search(line) and ".acquire()" in line:
                _add(eff, rel, idx, "unbounded lock.acquire() without timeout (verify auto-stop/finally)", added_lock)
            if ext == ".py":
                stripped = line.lstrip()
                indent = len(line) - len(stripped)
                if _ASYNC_DEF_RE.match(line):
                    in_async, async_indent = True, indent
                elif in_async and stripped and not stripped.startswith("#") and indent <= async_indent:
                    in_async = False
                if in_async and _SYNC_OPEN_RE.search(line) and "to_thread" not in line:
                    _add(bugs, rel, idx, "blocking sync file I/O inside async def (use asyncio.to_thread)", added_async)
                if _PROXY_HDR_RE.search(line) and ("127.0.0.1" in text or "localhost" in text):
                    _add(sec, rel, idx, "proxy header trust check (strip untrusted inbound headers on gateway)", added_hdr)
            if ext in (".js", ".mjs", ".ts") and _VM_CTX_RE.search(line):
                _add(sec, rel, idx, "node:vm createContext detected (verify zero host-object constructor escape)", added_vm)


_COMPOSE_RAW_COLOR_RE = re.compile(r"\bColor\s*\(\s*0x[0-9a-fA-F]{6,8}\s*\)")
_IS_TV_RE = re.compile(r"\bisTv\b")
_TV_FOCUS_RE = re.compile(r"\b(?:faserfFocus|FocusRequester)\b")
_ICON_BTN_RE = re.compile(r"\bIconButton\s*\(")
_NULL_DESC_RE = re.compile(r"\bcontentDescription\s*=\s*null\b")
_SEMANTICS_RE = re.compile(r"\bsemantics\b")
_THEME_PATH_TOKENS = ("token", "theme", "color", "palette")


def _extract_balanced(text: str, start: int, open_ch: str, close_ch: str, max_len: int = 2000) -> tuple[str, int]:
    """Extract balanced delimited span starting at `open_ch`, returning (content, end_index)."""
    if start >= len(text) or text[start] != open_ch:
        return "", start
    depth = 0
    limit = min(len(text), start + max_len)
    for pos in range(start, limit):
        ch = text[pos]
        if ch == open_ch:
            depth += 1
        elif ch == close_ch:
            depth -= 1
            if depth == 0:
                return text[start + 1 : pos], pos + 1
    return text[start + 1 : limit], limit


def _check_compose_ui_a11y(root: Path, signals: dict[str, list[str]]) -> None:
    ui = signals.setdefault("ui-ux-motion", [])
    added_col, added_tv, added_ib = [0], [0], [0]
    for fpath in _iter_dir(root):
        if fpath.suffix.lower() != ".kt":
            continue
        rel = fpath.relative_to(root).as_posix()
        if is_test_file(rel, fpath.name):
            continue
        text = _safe_read(fpath)
        if not text or "@Composable" not in text:
            continue
        low_rel = rel.lower()
        if not any(tok in low_rel for tok in _THEME_PATH_TOKENS):
            raw_colors = _COMPOSE_RAW_COLOR_RE.findall(text)
            if len(raw_colors) >= 6:
                _add(ui, rel, 0, f"{len(raw_colors)} raw Color(0x...) literals in Compose UI (use design tokens)", added_col)
        if _IS_TV_RE.search(text) and not _TV_FOCUS_RE.search(text):
            _add(ui, rel, 0, "TV isTv Compose file missing faserfFocus/FocusRequester D-pad focus handling", added_tv)
        for m in _ICON_BTN_RE.finditer(text):
            args_text, after_args = _extract_balanced(text, m.end() - 1, "(", ")")
            body_start = after_args
            while body_start < len(text) and text[body_start].isspace():
                body_start += 1
            body_text, _ = _extract_balanced(text, body_start, "{", "}") if body_start < len(text) and text[body_start] == "{" else ("", after_args)
            if _NULL_DESC_RE.search(body_text) and not _SEMANTICS_RE.search(args_text) and not _SEMANTICS_RE.search(body_text):
                line_no = text.count("\n", 0, m.start()) + 1
                _add(ui, rel, line_no, "IconButton has contentDescription = null without semantics modifier", added_ib)


def run_deep_checks(repo_path: Path, signals: dict[str, list[str]]) -> None:
    """Populate deep parity, stub, docs freshness, security/runtime smells, Compose a11y & E2E readiness signals."""
    root = Path(repo_path).resolve()
    parity = signals.setdefault("feature-parity", [])
    docs = signals.setdefault("docs-readme", [])
    ci = signals.setdefault("ci-tests-coverage", [])

    _check_route_gateway_parity(root, parity)
    _check_feature_flag_parity(root, parity)
    _check_ui_stubs_and_fake_engines(root, parity)
    _check_docs_and_plugin_freshness(root, docs)
    _check_playwright_e2e_readiness(root, ci)
    _check_extended_security_and_runtime_smells(root, signals)
    run_ha_integration_checks(root, signals)
    _check_compose_ui_a11y(root, signals)
