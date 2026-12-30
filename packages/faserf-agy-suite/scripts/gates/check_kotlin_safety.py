#!/usr/bin/env python3
"""Static safety guard for Kotlin / OkHttp / Coil / OpenJDK 25 resource-lifecycle bugs.

Checks:
1. USE_AFTER_CLOSE: `resp.use { ... }` followed by reuse of `resp` in the same file.
2. DOUBLE_BODY_READ: more than one `.body?.string()` / `.body.string()` on the same var in a function.
3. UNPOOLED_IMAGELOADER: direct `ImageLoader(` outside singleton factory helpers.
4. MESSAGE_QUEUE_REFLECTION: direct reflection into `android.os.MessageQueue` / `mMessages`.
5. SYNC_IN_VALUE_CLASS: `synchronized(...)` inside an `@JvmInline value class`.
6. UNBOUNDED_LOCK_ACQUIRE: zero-arg `.acquire()` on WakeLock/MulticastLock variables.
7. FIELD_INIT_FORWARD_REF: class field initializer calling a helper that reads a later-declared field.
8. SHIZUKU_PUBLIC_GETMETHOD: `.getMethod("newProcess", ...)` instead of `getDeclaredMethod(...)`.
"""

from __future__ import annotations

import pathlib
import re
import sys
import tempfile

try:
    from kotlin_safety_rules import (
        check_android_manifest_safety,
        scan_extra_kotlin_rules,
    )
except ImportError:
    from scripts.kotlin_safety_rules import (  # type: ignore[import-not-found,no-redef]
        check_android_manifest_safety,
        scan_extra_kotlin_rules,
    )

__version__ = "12.6.10"

USE_RE = re.compile(r"\b([a-zA-Z_][a-zA-Z0-9_]*)\??\.use\s*\{")
BODY_STRING_RE = re.compile(r"\b([a-zA-Z_][a-zA-Z0-9_]*)\??\.body\??\.string\s*\(")
IMAGELOADER_CTOR_RE = re.compile(r"(?<![.\w])ImageLoader\s*\(")
MESSAGE_QUEUE_CLASS_RE = re.compile(r"""Class\.forName\s*\(\s*["']android\.os\.MessageQueue["']\s*\)""")
MESSAGE_QUEUE_FIELD_RE = re.compile(r"""getDeclaredField\s*\(\s*["']mMessages["']\s*\)""")
INLINE_VALUE_CLASS_RE = re.compile(r"@JvmInline\s+(?:(?:public|internal|private|final)\s+)*value\s+class\b")
SYNCHRONIZED_CALL_RE = re.compile(r"\bsynchronized\s*\(")
UNBOUNDED_LOCK_RE = re.compile(
    r"\b([a-zA-Z_][a-zA-Z0-9_]*(?:wake|multicast)lock)\??\.acquire\s*\(\s*\)",
    re.IGNORECASE,
)
SHIZUKU_GETMETHOD_RE = re.compile(r"""\.getMethod\s*\(\s*["']newProcess["']""")
CLASS_DECL_RE = re.compile(
    r"\b(?:(?:private|internal|public|open|abstract|sealed|data|final)\s+)*class\s+\w+[^{;]*\{"
)
CLASS_PROP_RE = re.compile(
    r"^(?:(?:private|internal|public|protected|override|open|final|lateinit)\s+)*(?:val|var)\s+([a-zA-Z_][a-zA-Z0-9_]*)\b([^=\n]*)=\s*([^\n]+)"
)
CLASS_FUN_RE = re.compile(
    r"^(?:(?:private|internal|public|protected|override|open|final|inline|suspend)\s+)*fun\s+([a-zA-Z_][a-zA-Z0-9_]*)\s*\(([^)]*)\)"
)
CALL_NAME_RE = re.compile(r"(?<![.\w])([a-zA-Z_][a-zA-Z0-9_]*)\s*\(")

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


def _check_field_init_forward_refs(path: pathlib.Path, text: str) -> list[str]:
    errors: list[str] = []
    for cm in CLASS_DECL_RE.finditer(text):
        open_idx = cm.end() - 1
        close_idx = _find_block_end(text, open_idx)
        props: list[tuple[str, int, str]] = []
        funs: dict[str, tuple[str, str]] = {}
        depth = 1
        pos = open_idx + 1
        while pos < close_idx:
            nl = text.find("\n", pos, close_idx)
            line_end = nl if nl >= 0 else close_idx
            raw_line = text[pos:line_end]
            if depth == 1:
                line = raw_line.strip()
                if line and not line.startswith(("const ", "@", "companion ", "object ")):
                    fm = CLASS_FUN_RE.match(line)
                    if fm:
                        # Handle full member function body (block or expression body)
                        sig_end = text.find("\n", pos, close_idx)
                        brace = text.find("{", pos, close_idx)
                        eq = text.find("=", pos, sig_end if sig_end >= 0 else close_idx)
                        if brace >= 0 and (eq < 0 or brace < eq):
                            fend = _find_block_end(text, brace)
                            funs[fm.group(1)] = (fm.group(2), text[brace + 1 : fend])
                            pos = fend + 1
                            continue
                        if eq >= 0:
                            # Expression body may contain a trailing block (e.g. `= runCatching { ... }`)
                            if brace >= 0 and brace < (text.find("\n", eq, close_idx) if text.find("\n", eq, close_idx) >= 0 else close_idx):
                                fend = _find_block_end(text, brace)
                                funs[fm.group(1)] = (fm.group(2), text[eq + 1 : fend + 1])
                                pos = fend + 1
                                continue
                            funs[fm.group(1)] = (fm.group(2), text[eq + 1 : line_end])
                            pos = line_end + 1 if nl >= 0 else close_idx
                            continue
                    else:
                        pm = CLASS_PROP_RE.match(line)
                        if pm and "by lazy" not in line and "const " not in line:
                            rhs = pm.group(3)
                            # Skip deferred callbacks/lambdas (`= Runnable { ... }`, `= { ... }`, `= CastSenderClient(... onX = { ... })`)
                            if not re.match(r"^(?:Runnable\s*\{|\{)", rhs.strip()):
                                # If multi-line initializer contains a lambda block, don't treat inner calls as synchronous
                                if raw_line.count("{") > raw_line.count("}"):
                                    b_open = text.find("{", pos, close_idx)
                                    rhs = text[pos + raw_line.find("=") + 1 : b_open] if b_open >= 0 else rhs
                                props.append((pm.group(1), _line_no(text, pos), rhs))
            # Update brace depth accurately across the skipped line
            depth += raw_line.count("{") - raw_line.count("}")
            if depth <= 0:
                break
            pos = line_end + 1 if nl >= 0 else close_idx
        prop_lines = {name: ln for name, ln, _ in props}
        for prop_name, prop_ln, rhs in props:
            # Strip trailing callback arg expressions when calling a constructor with lambdas
            sync_rhs = re.sub(r"\{[^{}]*\}", " ", rhs)
            for call_m in CALL_NAME_RE.finditer(sync_rhs):
                helper = call_m.group(1)
                if helper not in funs:
                    continue
                params_str, body = funs[helper]
                for other, other_ln in prop_lines.items():
                    if other_ln <= prop_ln or other == prop_name:
                        continue
                    if re.search(rf"\b{re.escape(other)}\s*:", params_str):
                        continue
                    if re.search(rf"\b(?:val|var)\s+{re.escape(other)}\b", body):
                        continue
                    if re.search(rf"(?<![.\w]){re.escape(other)}\b", body) or re.search(
                        rf"\bthis\.{re.escape(other)}\b", body
                    ):
                        errors.append(
                            f"{path}:{prop_ln}: [FIELD_INIT_FORWARD_REF] '{prop_name}' initializer calls '{helper}()' which accesses '{other}' declared later at line {other_ln}"
                        )
                        break
    return errors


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

    # 6. UNBOUNDED_LOCK_ACQUIRE (WakeLock/MulticastLock must use acquire(timeoutMs))
    if not _is_test_path(path):
        for lm in UNBOUNDED_LOCK_RE.finditer(text):
            ln = _line_no(text, lm.start())
            errors.append(
                f"{path}:{ln}: [UNBOUNDED_LOCK_ACQUIRE] '{lm.group(1)}.acquire()' lacks a timeout; pass explicit timeoutMs"
            )

    # 7. FIELD_INIT_FORWARD_REF (Kotlin JVM init-order NPE when initializer calls helper)
    if not _is_test_path(path):
        errors.extend(_check_field_init_forward_refs(path, text))

    # 8. SHIZUKU_PUBLIC_GETMETHOD (Shizuku.newProcess is non-public)
    if not _is_test_path(path):
        comments_stripped = _strip_comments_only(raw)
        for sm in SHIZUKU_GETMETHOD_RE.finditer(comments_stripped):
            ln = _line_no(comments_stripped, sm.start())
            errors.append(
                f"{path}:{ln}: [SHIZUKU_PUBLIC_GETMETHOD] Use getDeclaredMethod(\"newProcess\", ...) instead of getMethod(\"newProcess\", ...)"
            )

    errors.extend(scan_extra_kotlin_rules(path, raw))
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
    bad_lock = """
    fun hold(wifiWakeLock: PowerManager.WakeLock, mdnsMulticastLock: WifiManager.MulticastLock) {
        wifiWakeLock.acquire()
        mdnsMulticastLock.acquire()
    }
    """
    good_lock = """
    fun hold(wifiWakeLock: PowerManager.WakeLock) {
        wifiWakeLock.acquire(15_000L)
    }
    """
    bad_fwd_ref = """
    class Server {
        var activePin: String = rotatePin()
        private val failedPinAttempts = AtomicInteger(0)
        private fun rotatePin(): String {
            failedPinAttempts.set(0)
            return "123456"
        }
    }
    """
    good_fwd_ref = """
    class Server {
        private val failedPinAttempts = AtomicInteger(0)
        var activePin: String = rotatePin()
        val deferred = Runnable { resetLater() }
        private fun rotatePin(): String {
            failedPinAttempts.set(0)
            return DEFAULT_PIN
        }
        fun importItem(name: String) = runCatching {
            val clean = sanitize(name)
            clean
        }
        private fun sanitize(name: String): String = name.takeIf { it in ALLOWED } ?: ""
        private fun resetLater() {
            lateFlag = true
        }
        private var lateFlag = false
        companion object {
            val DEFAULT_PIN = "123456"
            val ALLOWED = setOf("a")
        }
    }
    """
    bad_shizuku = """
    fun exec() = Shizuku::class.java.getMethod("newProcess", Array<String>::class.java)
    """
    good_shizuku = """
    fun exec() = Shizuku::class.java.getDeclaredMethod("newProcess", Array<String>::class.java)
    """
    with tempfile.TemporaryDirectory() as td:
        p = pathlib.Path(td) / "Sample.kt"
        assert any("USE_AFTER_CLOSE" in e for e in scan_kotlin_source(p, bad_use))
        assert not scan_kotlin_source(p, good_use), scan_kotlin_source(p, good_use)
        assert any("DOUBLE_BODY_READ" in e for e in scan_kotlin_source(p, bad_double))
        assert any("UNPOOLED_IMAGELOADER" in e for e in scan_kotlin_source(p, bad_coil))
        mq_errs = scan_kotlin_source(p, bad_mq)
        assert len(mq_errs) == 2 and all("MESSAGE_QUEUE_REFLECTION" in e for e in mq_errs), mq_errs
        assert any("SYNC_IN_VALUE_CLASS" in e for e in scan_kotlin_source(p, bad_sync_vc))
        lock_errs = scan_kotlin_source(p, bad_lock)
        assert len(lock_errs) == 2 and all("UNBOUNDED_LOCK_ACQUIRE" in e for e in lock_errs), lock_errs
        assert not scan_kotlin_source(p, good_lock)
        assert any("FIELD_INIT_FORWARD_REF" in e for e in scan_kotlin_source(p, bad_fwd_ref))
        assert not scan_kotlin_source(p, good_fwd_ref), scan_kotlin_source(p, good_fwd_ref)
        assert any("SHIZUKU_PUBLIC_GETMETHOD" in e for e in scan_kotlin_source(p, bad_shizuku))
        assert not scan_kotlin_source(p, good_shizuku)
        assert any("KDOC_NESTED_BLOCK_COMMENT" in e for e in scan_kotlin_source(p, "/** See https://x/* */\nfun f() {}\n"))
        assert not scan_kotlin_source(p, "/** Clean doc */\nfun f() {}\n")
        assert any("UNGUARDED_API_31_CALL" in e for e in scan_kotlin_source(p, "fun h(w: WallpaperColors) = w.colorHints\n"))
        assert not scan_kotlin_source(p, "fun h(w: WallpaperColors) = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) w.colorHints else 0\n")
        test_p = pathlib.Path(td) / "test" / "SampleTest.kt"
        for sample in (bad_mq, bad_sync_vc, bad_lock, bad_fwd_ref, bad_shizuku):
            assert not scan_kotlin_source(test_p, sample), "test fixtures must be skipped"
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
        for f in ([root] if root.is_file() else sorted(root.rglob("*.kt"))):
            if "build" in f.parts or ".gradle" in f.parts:
                continue
            scanned += 1
            all_errors.extend(scan_kotlin_source(f, f.read_text(encoding="utf-8", errors="replace")))
        mfs = sorted(root.rglob("AndroidManifest.xml")) if root.is_dir() else ([root] if root.name == "AndroidManifest.xml" else [])
        for mf in mfs:
            if "build" not in mf.parts and ".gradle" not in mf.parts:
                all_errors.extend(check_android_manifest_safety(mf))
    if all_errors:
        for err in all_errors:
            print(err, file=sys.stderr)
        print(f"check_kotlin_safety.py: FAILED ({len(all_errors)} issue(s) across {scanned} files)", file=sys.stderr)
        return 1
    print(f"check_kotlin_safety.py: OK ({scanned} Kotlin files scanned, 0 issues)")
    return 0


if __name__ == "__main__":
    raise SystemExit(main(sys.argv[1:]))
