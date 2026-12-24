# Kernel Methods: Execution & Delegation Discipline

1. **Read Before Edit**: Inspect target line ranges and callers (`gitnexus` / `grep`) before modifying shared modules.
2. **Parallelize Independent I/O**: Execute independent probes, searches, and API checks concurrently.
3. **Deterministic Skill Pipelines**: When a multi-step operational workflow repeats $\ge 3$ times, codify it as a `skill.toml` + `SKILL.md` pipeline with explicit pre-checks and rollback steps.
4. **Verify Before Report**: Run `ruff check`, `pytest`, or E2E health checks before reporting completion.
5. **MinMax v2.2 Adaptive Compute & Pre-Solve Framing (Athena Parity)**: Route trivial `SNIPER` (`Lambda < 10`) prompts with 0 boot reads; batch `STANDARD` (`Lambda 10-30`) Turn-1 probes in `<= 2` parallel tool waves (`boot_status.py --bundle` / `jarvis_context_gate`); require pre-registered problem frames (`jarvis_frame_open`) and VOI stop-rule checks on `ULTRA` (`Lambda > 30`) or irreversible tasks.
6. **Multi-Agent Git Tree Hygiene (Protocol 413)**: Never run `git stash` create/apply/drop or `git add -A` on shared trees; preserve unrelated peer WIP.
