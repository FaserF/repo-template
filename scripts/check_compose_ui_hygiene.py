#!/usr/bin/env python3
"""Static hygiene guard for Compose UI themes, M3 tokens, web shell, and overlay hosts.

Checks:
1. TV_THEME_WITHOUT_M3: @Composable fun *Theme calling TV MaterialTheme without M3 MaterialTheme.
2. HARDCODED_M3_LIGHT_PURPLE: hardcoded 0xFF6750A4 / 0xFFE8DEF8 / 0xFF1C1B1F outside tests.
3. WEB_DESIGN_CONTRACT: web/src/App.tsx imports ResponsiveAppShell; web/src/media/mediaTypes.ts omits "classic".
4. OVERLAY_HOST_SAFETY: FaserfOverlayHost.kt references FaserfOverlayContainer or safeDrawing.
5. NON_OBSERVABLE_LOCALE: Locale.getDefault() inside @Composable function bodies.
6. WEBVIEW_MISSING_ONRELEASE: AndroidView(...) instantiating WebView(...) without onRelease.
7. COOKIE_REMOVE_ALL: removeAllCookies(...) outside dedicated reset helpers.
8. UNCONDITIONAL_MAIN_POINTER_CONSUME: awaitPointerEvent(PointerEventPass.Main) unconditionally consuming all changes without isConsumed/changedToUp/touchSlop guards.
"""

from __future__ import annotations

import pathlib
import re
import sys
import tempfile

__version__ = "12.6.10"

THEME_FUN_RE = re.compile(
    r"@Composable\s+(?:(?:private|internal|public)\s+)?fun\s+\w*Theme\s*\("
)
TV_M3_IMPORT_RE = re.compile(r"\bimport\s+androidx\.tv\.material3\.MaterialTheme\b")
TV_M3_QUALIFIED_RE = re.compile(r"\bandroidx\.tv\.material3\.MaterialTheme\s*\(")
M3_IMPORT_RE = re.compile(r"\bimport\s+androidx\.compose\.material3\.MaterialTheme\b")
M3_QUALIFIED_RE = re.compile(r"\bandroidx\.compose\.material3\.MaterialTheme\s*\(")
UNQUALIFIED_M3_RE = re.compile(r"(?<![.\w])MaterialTheme\s*\(")
FORBIDDEN_COLORS_RE = re.compile(r"0x(?:FF6750A4|FFE8DEF8|FF1C1B1F)\b", re.IGNORECASE)
CLASSIC_LOOK_RE = re.compile(r"""["']classic["']""")
COMPOSABLE_FUN_RE = re.compile(
    r"@Composable\s+(?:@\w+(?:\([^)]*\))?\s+)*(?:(?:private|internal|public|override|inline)\s+)*fun\s+(?:<[^>]+>\s+)?[\w.]+\s*\("
)
LOCALE_DEFAULT_RE = re.compile(r"\bLocale\.getDefault\s*\(")
ANDROID_VIEW_RE = re.compile(r"\bAndroidView\s*\(")
WEBVIEW_CTOR_RE = re.compile(r"\bWebView\s*\(")
REMOVE_ALL_COOKIES_RE = re.compile(r"\.removeAllCookies\s*\(")
MAIN_POINTER_EVENT_RE = re.compile(
    r"\bawaitPointerEvent\s*\(\s*(?:androidx\.compose\.ui\.input\.pointer\.)?PointerEventPass\.Main\s*\)"
)
UNCONDITIONAL_CONSUME_RE = re.compile(r"\bchanges\.forEach\s*\{\s*it\.consume\s*\(\s*\)\s*\}")
SAFE_POINTER_GUARD_RE = re.compile(
    r"\b(?:isConsumed|changedToUp|changedToUpIgnoreConsumed|touchSlop|pressed)\b"
)
ALLOWED_COOKIE_RESET_FILES = {"WebResetHelper.kt", "PrivacyResetManager.kt"}


def _match_delim(text: str, start: int, open_ch: str, close_ch: str) -> int:
    depth = 0
    for idx in range(start, len(text)):
        ch = text[idx]
        if ch == open_ch:
            depth += 1
        elif ch == close_ch:
            depth -= 1
            if depth == 0:
                return idx
    return len(text) - 1


def _strip_strings(text: str) -> str:
    def _blank(match: re.Match[str]) -> str:
        return "".join("\n" if ch == "\n" else " " for ch in match.group(0))

    text = re.sub(r'"""[\s\S]*?"""', _blank, text)
    return re.sub(r'"(?:\\.|[^"\\\n])*"', _blank, text)


def _strip_comments(text: str) -> str:
    def _blank(match: re.Match[str]) -> str:
        return "".join("\n" if ch == "\n" else " " for ch in match.group(0))

    text = re.sub(r"//[^\n]*", _blank, text)
    text = re.sub(r"/\*[\s\S]*?\*/", _blank, text)
    return text


def _line_no(text: str, pos: int) -> int:
    return text.count("\n", 0, pos) + 1


def _is_test_file(path: pathlib.Path) -> bool:
    return (
        "test" in path.parts
        or "androidTest" in path.parts
        or path.name.endswith("Test.kt")
    )


def scan_kotlin_file(path: pathlib.Path, raw: str) -> list[str]:
    errors: list[str] = []
    text = _strip_comments(raw)

    # 1. TV_THEME_WITHOUT_M3
    if THEME_FUN_RE.search(text):
        uses_tv_theme = bool(TV_M3_QUALIFIED_RE.search(text)) or (
            bool(TV_M3_IMPORT_RE.search(text)) and bool(UNQUALIFIED_M3_RE.search(text))
        )
        if uses_tv_theme:
            provides_m3 = bool(M3_QUALIFIED_RE.search(text)) or (
                bool(M3_IMPORT_RE.search(text)) and bool(UNQUALIFIED_M3_RE.search(text))
            )
            if not provides_m3:
                ln = _line_no(text, THEME_FUN_RE.search(text).start())  # type: ignore[union-attr]
                errors.append(
                    f"{path}:{ln}: [TV_THEME_WITHOUT_M3] Theme uses TV MaterialTheme without providing androidx.compose.material3.MaterialTheme"
                )

    # 2. HARDCODED_M3_LIGHT_PURPLE
    if not _is_test_file(path):
        for match in FORBIDDEN_COLORS_RE.finditer(text):
            ln = _line_no(text, match.start())
            errors.append(
                f"{path}:{ln}: [HARDCODED_M3_LIGHT_PURPLE] Forbidden hardcoded M3 default color '{match.group(0)}'"
            )

    # 4. OVERLAY_HOST_SAFETY
    if path.name == "FaserfOverlayHost.kt":
        if "FaserfOverlayContainer" not in text and "safeDrawing" not in text:
            errors.append(
                f"{path}:1: [OVERLAY_HOST_SAFETY] FaserfOverlayHost.kt must use FaserfOverlayContainer or safeDrawing insets"
            )

    if not _is_test_file(path):
        code = _strip_strings(text)

        # 5. NON_OBSERVABLE_LOCALE inside @Composable function bodies
        for cm in COMPOSABLE_FUN_RE.finditer(code):
            paren_open = cm.end() - 1
            paren_close = _match_delim(code, paren_open, "(", ")")
            brace_open = code.find("{", paren_close + 1)
            eq_pos = code.find("=", paren_close + 1)
            if brace_open < 0 or (0 <= eq_pos < brace_open):
                continue
            brace_close = _match_delim(code, brace_open, "{", "}")
            body = code[brace_open : brace_close + 1]
            for lm in LOCALE_DEFAULT_RE.finditer(body):
                ln = _line_no(code, brace_open + lm.start())
                errors.append(
                    f"{path}:{ln}: [NON_OBSERVABLE_LOCALE] Avoid Locale.getDefault() inside @Composable; use LocalConfiguration.current"
                )

        # 6. WEBVIEW_MISSING_ONRELEASE in AndroidView(...)
        for av in ANDROID_VIEW_RE.finditer(code):
            paren_open = av.end() - 1
            paren_close = _match_delim(code, paren_open, "(", ")")
            span_end = paren_close + 1
            ws = span_end
            while ws < len(code) and code[ws] in " \t\r\n":
                ws += 1
            if ws < len(code) and code[ws] == "{":
                span_end = _match_delim(code, ws, "{", "}") + 1
            span = code[av.start() : span_end]
            if WEBVIEW_CTOR_RE.search(span) and not re.search(r"\bonRelease\s*=", span):
                ln = _line_no(code, av.start())
                errors.append(
                    f"{path}:{ln}: [WEBVIEW_MISSING_ONRELEASE] AndroidView hosting WebView must define onRelease = {{ ... }}"
                )

        # 7. COOKIE_REMOVE_ALL outside dedicated reset helpers
        if path.name not in ALLOWED_COOKIE_RESET_FILES:
            for rk in REMOVE_ALL_COOKIES_RE.finditer(code):
                ln = _line_no(code, rk.start())
                errors.append(
                    f"{path}:{ln}: [COOKIE_REMOVE_ALL] Avoid removeAllCookies(); clear cookies scoped to the target origin"
                )

        # 8. UNCONDITIONAL_MAIN_POINTER_CONSUME cancels child clickable taps on sub-slop jitter
        for pm in MAIN_POINTER_EVENT_RE.finditer(code):
            snippet = code[pm.start() : pm.start() + 260]
            if UNCONDITIONAL_CONSUME_RE.search(snippet) and not SAFE_POINTER_GUARD_RE.search(snippet):
                ln = _line_no(code, pm.start())
                errors.append(
                    f"{path}:{ln}: [UNCONDITIONAL_MAIN_POINTER_CONSUME] Do not unconditionally consume all changes on PointerEventPass.Main; guard with isConsumed/changedToUpIgnoreConsumed/touchSlop (use Modifier.faserfBlockUnderlyingTouches())"
                )

    return errors


def scan_web_contracts(root: pathlib.Path) -> list[str]:
    errors: list[str] = []
    app_tsx = root / "web" / "src" / "App.tsx"
    if app_tsx.is_file():
        content = _strip_comments(app_tsx.read_text(encoding="utf-8", errors="replace"))
        if "ResponsiveAppShell" not in content:
            errors.append(
                f"{app_tsx}:1: [WEB_DESIGN_CONTRACT] web/src/App.tsx must import and use ResponsiveAppShell"
            )

    media_types = root / "web" / "src" / "media" / "mediaTypes.ts"
    if media_types.is_file():
        content = _strip_comments(
            media_types.read_text(encoding="utf-8", errors="replace")
        )
        match = CLASSIC_LOOK_RE.search(content)
        if match:
            ln = _line_no(content, match.start())
            errors.append(
                f"{media_types}:{ln}: [WEB_DESIGN_CONTRACT] mediaTypes.ts must not define deprecated 'classic' look mode"
            )
    return errors


def scan_root(root: pathlib.Path) -> tuple[int, list[str]]:
    errors: list[str] = []
    scanned = 0
    if not root.exists():
        return scanned, errors
    if root.is_file():
        if root.suffix == ".kt":
            scanned += 1
            errors.extend(
                scan_kotlin_file(
                    root, root.read_text(encoding="utf-8", errors="replace")
                )
            )
        return scanned, errors

    for kt_file in sorted(root.rglob("*.kt")):
        if "build" in kt_file.parts or ".gradle" in kt_file.parts:
            continue
        scanned += 1
        errors.extend(
            scan_kotlin_file(
                kt_file, kt_file.read_text(encoding="utf-8", errors="replace")
            )
        )
    errors.extend(scan_web_contracts(root))
    return scanned, errors


def self_test() -> int:
    bad_tv_theme = """
    import androidx.tv.material3.MaterialTheme
    @Composable
    fun AppTheme(content: @Composable () -> Unit) {
        MaterialTheme(content = content)
    }
    """
    good_tv_theme = """
    import androidx.compose.material3.MaterialTheme as M3Theme
    import androidx.tv.material3.MaterialTheme
    @Composable
    fun AppTheme(content: @Composable () -> Unit) {
        androidx.compose.material3.MaterialTheme {
            MaterialTheme(content = content)
        }
    }
    """
    bad_color = "val purple = Color(0xFF6750A4)\nval bg = Color(0xffe8def8)\nval ink = Color(0xFF1C1B1F)\n"
    bad_overlay = "@Composable fun OverlayHost() { Box {} }\n"
    good_overlay = "@Composable fun OverlayHost() { FaserfOverlayContainer {} }\n"
    bad_locale = """
    @Composable
    fun Greeting(content: () -> Unit = {}) {
        val lang = Locale.getDefault().language
        Text(lang)
    }
    """
    good_locale = """
    @Composable
    fun Greeting() {
        val lang = ConfigurationCompat.getLocales(LocalConfiguration.current)[0]?.language
        Text(lang.orEmpty())
    }
    """
    bad_webview = """
    @Composable
    fun Browser() {
        AndroidView(factory = { ctx -> WebView(ctx) })
    }
    """
    good_webview = """
    @Composable
    fun Browser() {
        AndroidView(factory = { ctx -> WebView(ctx) }, onRelease = { it.destroy() })
    }
    """
    bad_cookie = "fun clear() { CookieManager.getInstance().removeAllCookies(null) }\n"
    bad_pointer = """
    fun Modifier.trap(): Modifier = pointerInput(Unit) {
        awaitPointerEventScope {
            while (true) {
                val event = awaitPointerEvent(PointerEventPass.Main)
                event.changes.forEach { it.consume() }
            }
        }
    }
    """
    good_pointer = """
    fun Modifier.guard(): Modifier = pointerInput(Unit) {
        val touchSlop = viewConfiguration.touchSlop
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Main)
            val event = awaitPointerEvent(PointerEventPass.Main)
            for (change in event.changes) {
                if (change.isConsumed) continue
                if (change.changedToUpIgnoreConsumed()) change.consume()
                else if ((change.position - down.position).getDistance() > touchSlop) change.consume()
            }
        }
    }
    """

    with tempfile.TemporaryDirectory() as td:
        tmp = pathlib.Path(td)
        assert any(
            "TV_THEME_WITHOUT_M3" in e
            for e in scan_kotlin_file(tmp / "Theme.kt", bad_tv_theme)
        )
        assert not scan_kotlin_file(tmp / "Theme.kt", good_tv_theme)
        color_errs = scan_kotlin_file(tmp / "Colors.kt", bad_color)
        assert len(color_errs) == 3 and all(
            "HARDCODED_M3_LIGHT_PURPLE" in e for e in color_errs
        )
        assert not scan_kotlin_file(tmp / "test" / "ColorsTest.kt", bad_color)
        assert any(
            "OVERLAY_HOST_SAFETY" in e
            for e in scan_kotlin_file(tmp / "FaserfOverlayHost.kt", bad_overlay)
        )
        assert not scan_kotlin_file(tmp / "FaserfOverlayHost.kt", good_overlay)
        assert any(
            "NON_OBSERVABLE_LOCALE" in e
            for e in scan_kotlin_file(tmp / "Greeting.kt", bad_locale)
        )
        assert not scan_kotlin_file(tmp / "Greeting.kt", good_locale)
        assert any(
            "WEBVIEW_MISSING_ONRELEASE" in e
            for e in scan_kotlin_file(tmp / "Browser.kt", bad_webview)
        )
        assert not scan_kotlin_file(tmp / "Browser.kt", good_webview)
        assert any(
            "COOKIE_REMOVE_ALL" in e
            for e in scan_kotlin_file(tmp / "Cookies.kt", bad_cookie)
        )
        assert not scan_kotlin_file(tmp / "WebResetHelper.kt", bad_cookie)
        assert not scan_kotlin_file(tmp / "test" / "CookiesTest.kt", bad_cookie)
        assert any(
            "UNCONDITIONAL_MAIN_POINTER_CONSUME" in e
            for e in scan_kotlin_file(tmp / "TouchBlock.kt", bad_pointer)
        )
        assert not scan_kotlin_file(tmp / "TouchBlock.kt", good_pointer)

        web_app = tmp / "web" / "src" / "App.tsx"
        web_app.parent.mkdir(parents=True)
        web_app.write_text(
            "export function App() { return <div />; }\n", encoding="utf-8"
        )
        media_types = tmp / "web" / "src" / "media" / "mediaTypes.ts"
        media_types.parent.mkdir(parents=True)
        media_types.write_text(
            'export type LookMode = "classic" | "liquid";\n', encoding="utf-8"
        )
        web_errs = scan_web_contracts(tmp)
        assert len(web_errs) == 2 and all("WEB_DESIGN_CONTRACT" in e for e in web_errs)

    print("check_compose_ui_hygiene.py self-test OK")
    return 0


def main(argv: list[str]) -> int:
    if "--self-test" in argv:
        return self_test()
    roots = [pathlib.Path(a) for a in argv] or [pathlib.Path(".")]
    total_scanned = 0
    all_errors: list[str] = []
    for root in roots:
        scanned, errs = scan_root(root)
        total_scanned += scanned
        all_errors.extend(errs)
    if all_errors:
        for err in all_errors:
            print(err, file=sys.stderr)
        print(
            f"check_compose_ui_hygiene.py: FAILED ({len(all_errors)} issue(s) across {total_scanned} Kotlin files)",
            file=sys.stderr,
        )
        return 1
    print(
        f"check_compose_ui_hygiene.py: OK ({total_scanned} Kotlin files scanned, 0 issues)"
    )
    return 0


if __name__ == "__main__":
    raise SystemExit(main(sys.argv[1:]))
