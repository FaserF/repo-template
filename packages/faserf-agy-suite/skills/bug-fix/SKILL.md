---
name: bug-fix
description: Disciplined regression and bug-fix playbook: failing repro test first, root-cause trace, attack-the-premise escalation after 2 failed attempts, minimal fix, and runtime proof.
---

# `/bug-fix` — Root-Cause Bug & Regression Playbook

## Mandatory Sequence

1. **Reproduce First (Red):** Write a minimal failing test or deterministic repro command demonstrating the exact failure before editing source files.
2. **Trace to Root Cause:** Follow data/control flow to the origin (`fix-root-causes`). Never patch symptoms with defensive `try/except: pass` wrappers.
3. **Attack-the-Premise Gate:** After **2 failed attempts** on the same gate/symptom, STOP patching. Explicitly list your assumptions and test the shared premise directly (or delegate to a fresh-context high-reasoning subagent without coordinator bias).
4. **Minimal Fix:** Apply the smallest clean fix (`subtract-before-you-add`).
5. **Prove It Works:** Re-run the repro test plus the full relevant lint/typecheck/test suite and quote exact exit codes and outputs.
6. **Encode the Lesson:** Turn repeated failure classes into a regression test, lint rule, or hook.
