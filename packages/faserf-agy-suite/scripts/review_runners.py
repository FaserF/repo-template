"""Unified 3-lens review runners: Plan, Blind Diff, and Acceptance over Fleet + CLI + Swarm handoff."""

from __future__ import annotations

import hashlib
import re
import shutil
import subprocess
import tempfile
import uuid
from pathlib import Path
from typing import Any

import fswarm_backends as fb
from config_store import load_config
from review_state import (
    create_review_run,
    git_head_sha,
    is_review_cancelled,
    record_swarm_handoff,
    save_review_run,
)
from workspace_state import resolve_repo_root

MAX_PLAN_BYTES = 512 * 1024
_VERDICT_RE = re.compile(r"^\s*[`*_]{0,3}Status[`*_]{0,2}\s*:\s*[`*_]{0,3}(PASS|ISSUES|BLOCKED)[`*_]{0,3}\b", re.IGNORECASE)

_PLAN_PROMPT = (
    "You are an independent Phase 0 plan reviewer. Critique the proposed plan strictly for YAGNI violations, "
    "missing edge cases, unsafe sequencing, broken contracts, and untestable acceptance criteria. "
    "End with a final line: `Status: PASS` or `Status: ISSUES`."
)
_BLIND_PROMPT = (
    "You are an independent blind code reviewer under strict informational isolation. "
    "Review ONLY the unified git diff provided below (zero intent docs). Catch logic bugs, edge cases, "
    "security flaws, race conditions, test cheating/weak assertions, and banned suppressions/TODOs. "
    "Report concrete findings with file:line references. End with a final line: `Status: PASS` or `Status: ISSUES`."
)
_ACCEPTANCE_PROMPT = (
    "You are an independent Phase 4 acceptance auditor. Verify the diff, ADR/BDR compliance, and check outputs "
    "against the approved plan and acceptance criteria. Report missing criteria or broken seams with evidence. "
    "End with a final line: `Status: PASS`, `Status: ISSUES`, or `Status: BLOCKED`."
)


def parse_verdict(text: str) -> str:
    """Extract final Status: PASS | ISSUES | BLOCKED verdict from reviewer output."""
    for line in reversed(str(text or "").splitlines()):
        m = _VERDICT_RE.match(line.strip())
        if m:
            return m.group(1).upper()
    return ""


def _git(args: list[str], cwd: Path, timeout_s: int = 15) -> subprocess.CompletedProcess[str]:
    return subprocess.run(
        ["git", *args],
        cwd=str(cwd),
        capture_output=True,
        text=True,
        encoding="utf-8",
        errors="replace",
        timeout=timeout_s,
        check=False,
    )


def working_tree_signature(cwd: Path) -> str:
    """Hash current working tree status + diff to enforce reviewer immutability."""
    if not (cwd / ".git").exists():
        return ""
    st = _git(["status", "--porcelain"], cwd).stdout
    df = _git(["diff", "HEAD"], cwd).stdout
    return hashlib.sha256((st + "\n---\n" + df).encode("utf-8", errors="replace")).hexdigest()[:24]


def collect_full_diff(cwd: str | Path, *, base: str = "", max_bytes: int = 4_194_304) -> dict[str, Any]:
    """Collect committed (optional base..HEAD), staged, unstaged, and untracked non-ignored changes."""
    root = resolve_repo_root(cwd)
    if not (root / ".git").exists():
        return {"ok": False, "error": f"Not a git repository: {root}", "diff": "", "head_sha": ""}

    parts: list[str] = []
    if base.strip():
        committed = _git(["diff", f"{base.strip()}...HEAD"], root)
        if committed.returncode == 0 and committed.stdout.strip():
            parts.append(committed.stdout)
    wt = _git(["diff", "HEAD"], root)
    if wt.returncode == 0 and wt.stdout.strip():
        parts.append(wt.stdout)

    untracked_res = _git(["ls-files", "--others", "--exclude-standard"], root)
    untracked_files = [u.strip() for u in untracked_res.stdout.splitlines() if u.strip()]
    included_untracked: list[str] = []
    for rel in untracked_files[:40]:
        fp = root / rel
        if not fp.is_file() or fp.is_symlink():
            continue
        try:
            raw = fp.read_bytes()
        except OSError:
            continue
        if b"\x00" in raw[:4096] or len(raw) > 256_000:
            parts.append(f"diff --git a/{rel} b/{rel}\nnew file (binary or >256KB omitted)\n")
            continue
        lines = raw.decode("utf-8", errors="replace").splitlines()
        body = "\n".join(f"+{ln}" for ln in lines)
        parts.append(f"diff --git a/{rel} b/{rel}\n--- /dev/null\n+++ b/{rel}\n@@ -0,0 +1,{len(lines)} @@\n{body}\n")
        included_untracked.append(rel)

    full = "\n".join(parts)
    truncated = len(full.encode("utf-8")) > max_bytes
    if truncated:
        full = full[:max_bytes] + "\n... [diff truncated at max_bytes]"
    return {
        "ok": True,
        "root": str(root),
        "head_sha": git_head_sha(root),
        "diff": full,
        "truncated": truncated,
        "untracked_included": included_untracked,
    }


def run_checks_spec(cwd: Path, checks: list[dict[str, Any]]) -> list[dict[str, Any]]:
    """Execute explicit argv-only check commands (never shell=True) for acceptance review."""
    results: list[dict[str, Any]] = []
    for item in checks[:12]:
        if not isinstance(item, dict):
            continue
        name = str(item.get("name") or "check").strip()
        cmd = item.get("command")
        if not isinstance(cmd, list) or not cmd or not all(isinstance(c, str) and c for c in cmd):
            results.append({"name": name, "ok": False, "error": "Invalid argv command list"})
            continue
        timeout_s = max(5, min(1800, int((item.get("timeoutMs") or 120_000) / 1000)))
        try:
            proc = subprocess.run(
                cmd,
                cwd=str(cwd),
                capture_output=True,
                text=True,
                encoding="utf-8",
                errors="replace",
                timeout=timeout_s,
                check=False,
            )
            results.append({
                "name": name,
                "command": cmd,
                "returncode": proc.returncode,
                "ok": proc.returncode == 0,
                "output": (proc.stdout + "\n" + proc.stderr).strip()[-3000:],
            })
        except (OSError, subprocess.SubprocessError) as exc:
            results.append({"name": name, "command": cmd, "ok": False, "error": str(exc)})
    return results


def _invoke_step(
    step: dict[str, Any],
    prompt: str,
    *,
    cwd: Path,
    timeout_s: int,
    cfg: dict[str, Any],
    lens: str,
) -> tuple[bool, str]:
    backend = str(step.get("backend") or "").strip().lower()
    model = str(step.get("model") or "").strip()
    if backend == "omniroute":
        out = fb.exec_omniroute(
            {"id": f"lens-{lens}", "title": f"{lens} review", "prompt": prompt, "model_hint": model or "auto/coding", "read_only": True},
            timeout_s=min(timeout_s, 45),
            cfg=cfg,
            repo=str(cwd),
            max_output_chars=12000,
        )
        return True, out
    if backend == "agx":
        out = fb.exec_agx({"id": f"lens-{lens}", "title": f"{lens} review", "prompt": prompt, "domain": "security"}, timeout_s=timeout_s, cfg=cfg, repo=str(cwd), max_output_chars=12000)
        return True, out
    if backend == "hermes":
        out = fb.exec_hermes({"id": f"lens-{lens}", "title": f"{lens} review", "prompt": prompt, "domain": "security"}, timeout_s=timeout_s, cfg=cfg, repo=str(cwd), max_output_chars=12000)
        return True, out
    if backend in ("agy", "claude", "codex"):
        binary = shutil.which(backend)
        if not binary:
            raise RuntimeError(f"CLI binary '{backend}' not found on PATH")
        cli_timeout = min(timeout_s, 45)
        run_input: str | None = prompt
        if backend == "claude":
            cmd = [binary, "-p", "--tools", "", *(("--model", model) if model else ())]
            run_cwd = str(cwd)
        elif backend == "codex":
            cmd = [binary, "exec", "-", *(("--model", model) if model else ())]
            run_cwd = tempfile.mkdtemp(prefix="faserf-codex-rev-")
        else:
            cmd = [binary, "-p", prompt[:32000], *(("--model", model) if model else ())]
            run_cwd = str(cwd)
            run_input = ""
        try:
            proc = subprocess.run(cmd, input=run_input, cwd=run_cwd, capture_output=True, text=True, encoding="utf-8", errors="replace", timeout=cli_timeout, check=False)
            if proc.returncode != 0:
                raise RuntimeError(f"{backend} exited {proc.returncode}: {proc.stderr.strip()[:400]}")
            return True, proc.stdout.strip()
        finally:
            if backend == "codex" and run_cwd != str(cwd):
                shutil.rmtree(run_cwd, ignore_errors=True)
    raise RuntimeError(f"Unsupported review backend: {backend}")


def _run_chain(
    *,
    lens: str,
    cwd: Path,
    prompt: str,
    execution_context: str = "standalone",
    start_index: int = 0,
    cfg: dict[str, Any] | None = None,
    step_executor: Any = None,
    dry_run: bool = False,
) -> dict[str, Any]:
    active_cfg = cfg or load_config()
    rl = active_cfg.get("modules", {}).get("review_lens", {})
    chain = [s for s in (rl.get("fallback_chain") or []) if isinstance(s, dict) and s.get("backend")]
    if not chain:
        chain = [{"backend": "omniroute", "model": "auto/coding", "effort": "medium"}]
    timeout_s = max(15, int(rl.get("timeout_s") or 120))
    run_id = f"{lens}-{uuid.uuid4().hex[:8]}"
    if dry_run:
        return {"ok": True, "dry_run": True, "run_id": run_id, "lens": lens, "chain": chain, "prompt_chars": len(prompt)}

    rec = create_review_run(run_id=run_id, lens=lens, cwd=cwd, chain=chain)
    executor = step_executor or _invoke_step
    for idx in range(max(0, start_index), len(chain)):
        if is_review_cancelled(run_id):
            rec["status"] = "cancelled"
            rec["verdict"] = "BLOCKED"
            save_review_run(rec)
            return {"ok": False, "run_id": run_id, "lens": lens, "verdict": "BLOCKED", "cancelled": True, "attempts": rec["attempts"]}
        step = chain[idx]
        backend = str(step.get("backend") or "").lower()
        model = str(step.get("model") or "")
        if execution_context == "swarm" and backend == "agy":
            handoff = record_swarm_handoff(cwd, lens=lens, model=model or "gemini-4-neon-high", step_index=idx)
            rec["status"] = "swarm_handoff"
            rec["attempts"].append({"index": idx, "backend": "agy", "model": handoff["model"], "handoff": True})
            save_review_run(rec)
            return {
                "ok": True,
                "run_id": run_id,
                "lens": lens,
                "swarm_handoff": True,
                "handoff": handoff,
                "next_start_index": idx + 1,
                "attempts": rec["attempts"],
            }
        try:
            ok, out = executor(step, prompt, cwd=cwd, timeout_s=timeout_s, cfg=active_cfg, lens=lens)
            verdict = parse_verdict(out) if ok else ""
            rec["attempts"].append({"index": idx, "backend": backend, "model": model, "ok": bool(ok and verdict), "verdict": verdict})
            if ok and verdict:
                rec["status"] = "completed"
                rec["verdict"] = verdict
                rec["output_preview"] = out[-4000:]
                save_review_run(rec)
                return {
                    "ok": True,
                    "run_id": run_id,
                    "lens": lens,
                    "backend_used": backend,
                    "model_used": model,
                    "verdict": verdict,
                    "output": out,
                    "attempts": rec["attempts"],
                }
        except Exception as exc:
            rec["attempts"].append({"index": idx, "backend": backend, "model": model, "ok": False, "error": str(exc)[:300]})
        save_review_run(rec)

    rec["status"] = "failed"
    rec["verdict"] = "BLOCKED"
    save_review_run(rec)
    return {"ok": False, "run_id": run_id, "lens": lens, "verdict": "BLOCKED", "error": "All fallback chain steps failed or returned no Status verdict.", "attempts": rec["attempts"]}


def run_plan_review(
    cwd: str | Path,
    plan_text: str,
    *,
    cfg: dict[str, Any] | None = None,
    step_executor: Any = None,
    dry_run: bool = False,
) -> dict[str, Any]:
    """Phase 0 1-pass pre-proposal plan review over bounded 512 KiB plan text."""
    root = resolve_repo_root(cwd)
    encoded = plan_text.encode("utf-8")
    if len(encoded) > MAX_PLAN_BYTES:
        return {"ok": False, "lens": "plan", "verdict": "BLOCKED", "error": f"Plan exceeds {MAX_PLAN_BYTES} byte limit."}
    prompt = f"{_PLAN_PROMPT}\n\n--- PLAN ---\n{plan_text}"
    return _run_chain(lens="plan", cwd=root, prompt=prompt, cfg=cfg, step_executor=step_executor, dry_run=dry_run)


def run_blind_review(
    cwd: str | Path = ".",
    *,
    base: str = "",
    execution_context: str = "standalone",
    start_index: int = 0,
    cfg: dict[str, Any] | None = None,
    step_executor: Any = None,
    dry_run: bool = False,
) -> dict[str, Any]:
    """Phase 4 diff-only blind review (zero plan/intent bias)."""
    active_cfg = cfg or load_config()
    max_b = int(active_cfg.get("modules", {}).get("review_lens", {}).get("max_diff_bytes") or 4_194_304)
    diff_info = collect_full_diff(cwd, base=base, max_bytes=max_b)
    if not diff_info.get("ok"):
        return {**diff_info, "lens": "blind", "verdict": "BLOCKED"}
    if not diff_info["diff"].strip():
        return {"ok": True, "lens": "blind", "verdict": "PASS", "output": "No diff changes detected.\nStatus: PASS", "head_sha": diff_info["head_sha"]}
    note = "Note: diff was truncated at max_bytes; mention unreviewed portions.\n" if diff_info["truncated"] else ""
    prompt = f"{_BLIND_PROMPT}\n\n{note}--- UNIFIED DIFF ---\n{diff_info['diff']}"
    res = _run_chain(
        lens="blind",
        cwd=Path(diff_info["root"]),
        prompt=prompt,
        execution_context=execution_context,
        start_index=start_index,
        cfg=active_cfg,
        step_executor=step_executor,
        dry_run=dry_run,
    )
    res["head_sha"] = diff_info["head_sha"]
    res["untracked_included"] = diff_info["untracked_included"]
    return res


def run_acceptance_review(
    cwd: str | Path = ".",
    *,
    plan_text: str = "",
    base: str = "",
    checks: list[dict[str, Any]] | None = None,
    execution_context: str = "standalone",
    start_index: int = 0,
    cfg: dict[str, Any] | None = None,
    step_executor: Any = None,
    dry_run: bool = False,
) -> dict[str, Any]:
    """Phase 4 independent acceptance review with optional argv checks & immutability guard."""
    active_cfg = cfg or load_config()
    root = resolve_repo_root(cwd)
    before_sig = working_tree_signature(root)
    max_b = int(active_cfg.get("modules", {}).get("review_lens", {}).get("max_diff_bytes") or 4_194_304)
    diff_info = collect_full_diff(root, base=base, max_bytes=max_b)
    if not diff_info.get("ok"):
        return {**diff_info, "lens": "acceptance", "verdict": "BLOCKED"}

    if not plan_text.strip():
        active_plan = root / ".faserf-swarm" / "active" / "plan.md"
        if active_plan.is_file() and not active_plan.is_symlink():
            plan_text = active_plan.read_text(encoding="utf-8", errors="replace")[:100_000]

    check_results = run_checks_spec(root, checks) if checks and not dry_run else []
    adr_index = (root / "docs" / "adr" / "INDEX.md").read_text(encoding="utf-8", errors="replace")[:16_000] if (root / "docs" / "adr" / "INDEX.md").is_file() else ""
    bdr_index = (root / "docs" / "bdr" / "INDEX.md").read_text(encoding="utf-8", errors="replace")[:16_000] if (root / "docs" / "bdr" / "INDEX.md").is_file() else ""
    checks_block = "\n".join(f"- {c['name']}: ok={c.get('ok')} rc={c.get('returncode', '?')}\n  {c.get('output', c.get('error', ''))[:600]}" for c in check_results)
    prompt = (
        f"{_ACCEPTANCE_PROMPT}\n\n"
        f"--- PLAN ---\n{plan_text or '(no plan supplied)'}\n\n"
        f"--- ADR/BDR INDEXES ---\n{adr_index}\n{bdr_index}\n\n"
        f"--- CHECK OUTPUTS ---\n{checks_block or '(no checks run)'}\n\n"
        f"--- UNIFIED DIFF ---\n{diff_info['diff'] or '(empty diff)'}"
    )
    res = _run_chain(
        lens="acceptance",
        cwd=root,
        prompt=prompt,
        execution_context=execution_context,
        start_index=start_index,
        cfg=active_cfg,
        step_executor=step_executor,
        dry_run=dry_run,
    )
    after_sig = working_tree_signature(root)
    res["check_results"] = check_results
    res["head_sha"] = diff_info["head_sha"]
    if before_sig and after_sig and before_sig != after_sig:
        res["ok"] = False
        res["verdict"] = "BLOCKED"
        res["working_tree_mutated"] = True
        res["error"] = "Acceptance reviewer mutated the working tree (immutability invariant violated)."
    return res
