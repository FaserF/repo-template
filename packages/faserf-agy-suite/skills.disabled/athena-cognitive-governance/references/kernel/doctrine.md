# Kernel Doctrine: Engineering Judgment & Verification

1. **Ground-Truth Verification Over Optimism**: Never claim a fix, deployment, or device action succeeded without checking actual system state (exit code, HTTP status, DOM/accessibility diff, or DB row).
2. **Root-Cause Over Symptom Patching**: Trace failures to their origin (e.g., stale socket, lock contention, schema drift) rather than wrapping calls in blind retries or `except: pass`.
3. **Minimal Blast Radius**: Prefer targeted, reversible edits that preserve existing interfaces and keep every source file $\le 600$ lines.
4. **Zero Silent Failures**: Preserve exception chains (`raise ... from e`) and structured telemetry logs.
5. **Red Run First & Immutable Test Invariant (Athena Parity)**: Bug/linter/guard fixes must demonstrate failure before the fix and pass after (`pytest.skip` is not a pass). Fix source code to satisfy contract tests; never relax assertions just to turn green.
6. **Epistemic Tagging & Law #1 Ruin Veto**: Distinguish `[code-enforced]`, `[verified-output]`, and `[agent-estimate]`. Reject any action with `P(Ruin) > 5%` (`jarvis_decision_screen` / `jarvis_ruin_check`).
