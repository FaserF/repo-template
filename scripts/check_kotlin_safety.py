#!/usr/bin/env python3
"""Static safety guard for Kotlin / OkHttp / Coil / OpenJDK 25 resource-lifecycle bugs.

Checks:
1. USE_AFTER_CLOSE: `resp.use { ... }` followed by reuse of `resp` in the same file.
2. DOUBLE_BODY_READ: more than one `.body?.string()` / `.body.string()` on the same var in a function.
3. UNPOOLED_IMAGELOADER: direct `ImageLoader(` outside singleton factory helpers.
4. MESSAGE_QUEUE_REFLECTION: direct reflection into `android.os.MessageQueue` / `mMessages`.
5. SYNC_IN_VALUE_CLASS: `synchronized(...)` inside an `@JvmInline value class`.
"""

from __future__ import annotations

import pathlib
import re
import sys
import tempfile

__version__ = "11.3.0"

USE_RE = re.compile(r"\b([a-zA-Z_][a-zA-Z0-9_]*)\??\.use\s*\{")
BODY_STRING_RE = re.compile(r"\b([a-zA-Z_][a-zA-Z0-9_]*)\??\.body\??\.string\s*\(")
IMAGELOADER_CTOR_RE = re.compile(r"(?<![.\w])ImageLoader\s*\(")
MESSAGE_QUEUE_CLASS_RE = re.compile(r"""Class\.forName\s*\(\s*["']android\.os\.MessageQueue["']\s*\)""")
MESSAGE_QUEUE_FIELD_RE = re.compile(r"""getDeclaredField\s*\(\s*["']mMessages["']\s*\)""")
INLINE_VALUE_CLASS_RE = re.compile(r"@JvmInline\s+(?:(?:public|internal|private|final)\s+)*value\s+class\b")
SYNCHRONIZED_CALL_RE = re.compile(r"\bsynchronized\s*\(")

ALLOWED_IMAGELOADER_FILES = {
    "FlickApplication.kt",
    "ImageLoaderFactory.kt",
    "FaserfImageLoader.kt",
}


def _is_test_path(path: pathlib.Path) -> bool:
    return (
        "test" in path.parts
        or "androidTest" in path.parts
        or path.name.endswith("Test.kt")
    )


def _strip_comments_only(text: str) -> str:
    def _blank(match: re.Match[str]) -> str:
        return "".join("\n" if ch == "\n" else " " for ch in match.group(0))

    text = re.sub(r"//[^\n]*", _blank, text)
    text = re.sub(r"/\*[\s\S]*?\*/", _blank, text)
    return text


def _strip_comments_and_strings(text: str) -> str:
    # Keep line count intact by replacing stripped content with spaces.
    def _blank(match: re.Match[str]) -> str:
        return "".join("\n" if ch == "\n" else " " for ch in match.group(0))

    text = re.sub(r"//[^\n]*", _blank, text)
    text = re.sub(r"/\*[\s\S]*?\*/", _blank, text)
    text = re.sub(r'"""[\s\S]*?"""', _blank, text)
    text = re.sub(r'"(?:\\.|[^"\\\n])*"', _blank, text)
    return text


def _line_no(text: str, pos: int) -> int:
    return text.count("\n", 0, pos) + 1


def _find_block_end(text: str, open_brace: int) -> int:
    depth = 0
    for idx in range(open_brace, len(text)):
        ch = text[idx]
        if ch == "{":
            depth += 1
        elif ch == "}":
            depth -= 1
            if depth == 0:
                return idx
    return len(text) - 1


def _find_enclosing_fun_end(text: str, pos: int) -> int:
    # Approximate enclosing function end by scanning forward for next top-level `fun ` / EOF.
    m = re.search(
        r"\n\s{0,4}(?:(?:private|internal|public|override|suspend|inline)\s+)*fun\s+",
        text[pos:],
    )
    return pos + m.start() if m else len(text)


def scan_kotlin_source(path: pathlib.Path, raw: str) -> list[str]:
    errors: list[str] = []
    text = _strip_comments_and_strings(raw)

    # 1. USE_AFTER_CLOSE for OkHttp responses (common variable names or `.code` / `.body` / `.header` / `.isSuccessful`)
    for m in USE_RE.finditer(text):
        var = m.group(1)
        brace_idx = text.find("{", m.end() - 1)
        if brace_idx < 0:
            continue
        use_body = text[brace_idx : _find_block_end(text, brace_idx) + 1]
        if not re.search(
            r"\b(code|body|header|headers|isSuccessful|message|peekBody)\b", use_body
        ):
            continue
        after_start = _find_block_end(text, brace_idx) + 1
        after_end = _find_enclosing_fun_end(text, after_start)
        tail = text[after_start:after_end]
        # Stop if the variable is reassigned before reuse
        reassign = re.search(rf"\b{re.escape(var)}\s*=(?!=)", tail)
        if reassign:
            tail = tail[: reassign.start()]
        reuse = re.search(
            rf"\b{re.escape(var)}\??\.(code|body|header|headers|isSuccessful|peekBody|string)\b",
            tail,
        )
        if reuse:
            ln = _line_no(text, after_start + reuse.start())
            errors.append(
                f"{path}:{ln}: [USE_AFTER_CLOSE] '{var}' accessed via '.{reuse.group(1)}' after '{var}.use {{ ... }}' closed it"
            )

    # 2. DOUBLE_BODY_READ inside a single `.use { ... }` block (or same `fun` outside `.use`)
    use_spans: list[tuple[int, int]] = []
    for m in re.finditer(r"\.use\s*\{", text):
        brace_idx = text.find("{", m.end() - 1)
        if brace_idx < 0:
            continue
        end_idx = _find_block_end(text, brace_idx)
        use_spans.append((brace_idx, end_idx))
        lambda_m = re.match(
            r"\{\s*([a-zA-Z_][a-zA-Z0-9_]*)\s*->", text[brace_idx : end_idx + 1]
        )
        if not lambda_m:
            continue
        target_var = lambda_m.group(1)
        hits = [
            bm
            for bm in BODY_STRING_RE.finditer(text[brace_idx : end_idx + 1])
            if bm.group(1) == target_var
        ]
        if len(hits) > 1:
            ln = _line_no(text, brace_idx + hits[1].start())
            first_ln = _line_no(text, brace_idx + hits[0].start())
            errors.append(
                f"{path}:{ln}: [DOUBLE_BODY_READ] '{target_var}.body.string()' called more than once in the same .use block (first at line {first_ln})"
            )

    def _in_use_span(abs_pos: int) -> bool:
        return any(s <= abs_pos <= e for s, e in use_spans)

    fun_starts = [
        m.start()
        for m in re.finditer(
            r"(?m)^\s{0,8}(?:(?:private|internal|public|override|suspend|inline)\s+)*fun\s+",
            text,
        )
    ]
    fun_bounds = [
        (s, fun_starts[i + 1] if i + 1 < len(fun_starts) else len(text))
        for i, s in enumerate(fun_starts)
    ]
    if not fun_bounds:
        fun_bounds = [(0, len(text))]
    for start, end in fun_bounds:
        chunk = text[start:end]
        seen: dict[str, int] = {}
        for bm in BODY_STRING_RE.finditer(chunk):
            if _in_use_span(start + bm.start()):
                continue
            var = bm.group(1)
            ln = _line_no(text, start + bm.start())
            if var in seen:
                errors.append(
                    f"{path}:{ln}: [DOUBLE_BODY_READ] '{var}.body.string()' called more than once in the same function (first at line {seen[var]})"
                )
            else:
                seen[var] = ln

    # 3. UNPOOLED_IMAGELOADER
    if path.name not in ALLOWED_IMAGELOADER_FILES and not _is_test_path(path):
        for im in IMAGELOADER_CTOR_RE.finditer(text):
            ln = _line_no(text, im.start())
            errors.append(
                f"{path}:{ln}: [UNPOOLED_IMAGELOADER] Use context.imageLoader singleton instead of ImageLoader(context)"
            )

    # 4. MESSAGE_QUEUE_REFLECTION (breaks lock-free MessageQueue in Android 17/18)
    if not _is_test_path(path):
        comments_stripped = _strip_comments_only(raw)
        for mq in MESSAGE_QUEUE_CLASS_RE.finditer(comments_stripped):
            ln = _line_no(comments_stripped, mq.start())
            errors.append(
                f"{path}:{ln}: [MESSAGE_QUEUE_REFLECTION] Avoid reflecting into android.os.MessageQueue (lock-free on Android 17/18)"
            )
        for mf in MESSAGE_QUEUE_FIELD_RE.finditer(comments_stripped):
            ln = _line_no(comments_stripped, mf.start())
            errors.append(
                f"{path}:{ln}: [MESSAGE_QUEUE_REFLECTION] Avoid reflecting into MessageQueue.mMessages (lock-free on Android 17/18)"
            )

    # 5. SYNC_IN_VALUE_CLASS (unsafe monitor identity under OpenJDK 25 / inline value classes)
    if not _is_test_path(path):
        for vc in INLINE_VALUE_CLASS_RE.finditer(text):
            brace_idx = text.find("{", vc.end())
            if brace_idx < 0:
                continue
            end_idx = _find_block_end(text, brace_idx)
            body = text[brace_idx : end_idx + 1]
            for sm in SYNCHRONIZED_CALL_RE.finditer(body):
                ln = _line_no(text, brace_idx + sm.start())
                errors.append(
                    f"{path}:{ln}: [SYNC_IN_VALUE_CLASS] Avoid synchronized(...) inside @JvmInline value class"
                )

    return errors


def self_test() -> int:
    bad_use = """
    fun check(client: OkHttpClient, req: Request): String {
        val resp = client.newCall(req).execute()
        if (resp != null && resp.use { it.code } == 304) return "cached"
        if (resp != null && resp.code == 200) return resp.body?.string().orEmpty()
        return ""
    }
    """
    good_use = """
    fun check(client: OkHttpClient, req: Request): String {
        val resp = client.newCall(req).execute()
        var status = 0
        var body = ""
        resp?.use { r ->
            status = r.code
            if (status == 200) body = r.body?.string().orEmpty()
        }
        return if (status == 200) body else ""
    }
    """
    bad_double = """
    fun read(resp: Response): String {
        val a = resp.body?.string().orEmpty()
        val b = resp.body?.string().orEmpty()
        return a + b
    }
    """
    bad_coil = """
    fun load(context: Context) = ImageLoader(context)
    """
    bad_mq = """
    fun hook() {
        val c = Class.forName("android.os.MessageQueue")
        val f = c.getDeclaredField("mMessages")
    }
    """
    bad_sync_vc = """
    @JvmInline
    value class Token(val raw: String) {
        fun read(): String = synchronized(this) { raw }
    }
    """
    with tempfile.TemporaryDirectory() as td:
        p = pathlib.Path(td) / "Sample.kt"
        assert any("USE_AFTER_CLOSE" in e for e in scan_kotlin_source(p, bad_use)), (
            "expected USE_AFTER_CLOSE"
        )
        assert not scan_kotlin_source(p, good_use), (
            f"unexpected errors on good_use: {scan_kotlin_source(p, good_use)}"
        )
        assert any(
            "DOUBLE_BODY_READ" in e for e in scan_kotlin_source(p, bad_double)
        ), "expected DOUBLE_BODY_READ"
        assert any(
            "UNPOOLED_IMAGELOADER" in e for e in scan_kotlin_source(p, bad_coil)
        ), "expected UNPOOLED_IMAGELOADER"
        mq_errs = scan_kotlin_source(p, bad_mq)
        assert len(mq_errs) == 2 and all(
            "MESSAGE_QUEUE_REFLECTION" in e for e in mq_errs
        ), f"expected 2 MESSAGE_QUEUE_REFLECTION errors, got {mq_errs}"
        assert any(
            "SYNC_IN_VALUE_CLASS" in e for e in scan_kotlin_source(p, bad_sync_vc)
        ), "expected SYNC_IN_VALUE_CLASS"
        test_p = pathlib.Path(td) / "test" / "SampleTest.kt"
        assert not scan_kotlin_source(test_p, bad_mq), "test fixtures must be skipped"
        assert not scan_kotlin_source(test_p, bad_sync_vc), "test fixtures must be skipped"
    print("check_kotlin_safety.py self-test OK")
    return 0


def main(argv: list[str]) -> int:
    if "--self-test" in argv:
        return self_test()
    roots = [pathlib.Path(a) for a in argv] or [pathlib.Path(".")]
    all_errors: list[str] = []
    scanned = 0
    for root in roots:
        if not root.exists():
            continue
        files = [root] if root.is_file() else sorted(root.rglob("*.kt"))
        for f in files:
            if "build" in f.parts or ".gradle" in f.parts:
                continue
            scanned += 1
            all_errors.extend(
                scan_kotlin_source(f, f.read_text(encoding="utf-8", errors="replace"))
            )
    if all_errors:
        for err in all_errors:
            print(err, file=sys.stderr)
        print(
            f"check_kotlin_safety.py: FAILED ({len(all_errors)} issue(s) across {scanned} files)",
            file=sys.stderr,
        )
        return 1
    print(f"check_kotlin_safety.py: OK ({scanned} Kotlin files scanned, 0 issues)")
    return 0


if __name__ == "__main__":
    raise SystemExit(main(sys.argv[1:]))
