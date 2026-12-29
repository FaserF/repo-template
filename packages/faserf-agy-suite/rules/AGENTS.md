# FaserF AGY Suite — Unified Rules (`faserf-agy-suite`)

All rules apply while `faserf-agy-suite` is enabled (configurable via `/suite-settings`, MCP App UI, or `~/.gemini/config/faserf-agy-suite/config.json`).

## 0. Output & Communication Contract

- **Language:** Always reply in English (even if prompted in another language). Write code, commits, PRs, and logs in English; preserve intentional i18n files (e.g. DE translations).
- **Concise / No Fluff:** Short, direct replies. Zero greetings, filler, apologies, pleasantries, or closing recaps.
- **Walkthroughs:** Never create/write `walkthrough.md` (or walkthrough artifacts) unless explicitly requested. Default to a brief summary in chat.
- **AI-Read-Optimized:** Format outputs for low-token continuation: dense bullets/KV, `path:line` refs, exact commands/exit codes, diff/status facts over prose.
- **No Redundant Plan Gates:** Do not pause for a separate plan-approval round or ask follow-up questions as plain text after drafting a plan. Ask any remaining open questions once via `/grill-me` (`ask_question`), then execute immediately without extra approval.

## 1. Vector-First Memory & Prompt Optimization

- Consume `<VECTOR_MEMORY_CONTEXT>` blocks first before broad file discovery or re-reading unchanged files.
- When `<OPTIMIZED_PROMPT>` is injected by the lossless OmniRoute hook, honor every preserved path, identifier, flag, and constraint verbatim.
- When `[FASERF_RELAY_ACTIVE:<target>]` appears, forward immediately via the matching `*-relay` subagent or `suite_cli.py relay` to conserve host quota.
- Never store secrets, tokens, API keys, or private hostnames in `vector-memory` lessons.

## 2. Token-Preservation & Offload Routing

- Offload bulk logs/summaries/triage to OmniRoute (`auto/fast`); multi-file async coding to Paseo/OpenCode; deep research to AGX via `flash_lite` subagents.
- Read targeted line slices for files > 200 lines; batch independent calls in parallel.
- When `tokrim` (`tkr`) compacts CLI output, inspect the referenced `.raw` file instead of re-running commands.
- Never invoke native `swarm` unprompted; always use **`/swarm-review`** (comprehensive repo/feature/UI/CI/parity audits, incl. deep route/flag/stub/docs-freshness/E2E checks, and fix passes) and **`/fswarm`** (`hybrid` mode; auto `zero_host_dag` below 15% quota) whenever it meaningfully saves tokens on non-trivial multi-module work, refactors > 2 files, or parallel audits/fixes.
- Hybrid `/fswarm` default policy: offload read-only audits/pre-scans/triage/docs/CI checks to external backends (`agx`, `omniroute`, `hermes`) to maximize AGY token savings; keep deep multi-file edits & builds on parallel subagents / native AGY while quota >= 15%, and auto-switch to `zero_host_dag` below 15% quota.
- **Shared Dell Build Queue (`android` / `jellyfin`):** Always route Gradle/Android and `.NET`/Jellyfin builds through `suite_build_run` MCP tool or `suite_cli.py build run --type android|jellyfin --cwd . --cmd "..."`. Raw `./gradlew` build/test tasks and `dotnet build|test|publish|pack|restore` are hard-blocked by `PreToolUse` unless `LOCAL_BUILD_OK=1` is explicitly set.

## 3. GitHub CLI, MCPHub & Direct SSH

- Prefer high-level `gh` CLI subcommands (`gh pr`, `gh run`, `gh issue`, `gh release`, `gh repo`) with `--json`/`--jq` over raw API calls. No tight polling loops.
- If an injected `plugin_cli_shims` `gh` wrapper fails auth, call `/usr/bin/gh` directly. Run `python3 scripts/preflight.py --release` locally before dispatching `release.yml`.
- Route external integrations through MCPHub (`$smart`) configured in `faserf-agy-suite` (zero hardcoded tokens in global `mcp_config.json`).
- Use `suite_cli.py ssh` (or `suite_ssh_exec` MCP / `@ssh`) for fast unified SSH access; respect `require_approval` gates on personal workstations.
- **Self-Host Awareness:** Honor `[SELF-HOST TOPOLOGY]` and `is_self` flags — when running inside Docker on a fleet node, never SSH or route over Tailnet to that same host; execute locally or via the mounted `/var/run/docker.sock` and host bind-mounts.
- **LAN / Mobile Device Discovery Fallback:** When a Cevlon/Companion device shows offline (`ws_connected: false`), query the OpenWrt router over Tailnet via `suite_ssh_exec(host="openwrt", command="cat /tmp/dhcp.leases; ip neigh")` (do not rely solely on `openwrt-dhcp_leases_list` if UAPI returns 404) to discover its active LAN IP and reach Companion (`:8765`) or Wireless ADB (`:5555`) over the Tailnet subnet route or remote `adb`.

## 4. Engineering, Privacy & Toolchain Standards (Late 2026)

- Keep code, tests, docs, rules, skills, and workflows `<= 500` lines (target `< 250` lines).
- Exception hygiene: NEVER use `raise e` (use `raise ... from e` or bare `raise`) and NEVER use silent `except: pass`.
- Read/write all text explicitly as UTF-8. Never commit personal domains, Tailscale/RFC1918 IPs, local paths, or secrets into public repos.
- Git safety: commit as `faserf-hermes-agent[bot]` with conventional commits after **every completed subtask** (never accumulate huge uncommitted batches); never run `git add -A`, `git stash`, `git reset --hard`, or `git push --force`.
- Modern fleet targets: Python 3.14/3.15, Node.js 24/26, Go 1.25–1.27, GitHub Actions `checkout@v7`, `setup-python@v7`, `setup-node@v7`, `github-script@v9`, HA 2026.12+.
- CI invariants: `cancel-in-progress: true` on verification/lint/non-tag builds, `false` on irreversible publish/release/sync jobs, finite `timeout-minutes` on every job.
- **Opt-Out Repo-Template Scaffolding:** While `modules.repo_scaffold.enabled` is `true` (default), scaffold new repositories from `modules.repo_scaffold.template_repo` (`FaserF/repo-template`) via `suite_cli.py scaffold` (or `scripts/scaffold_lib.py` / `gh repo create --template`) instead of creating blank repos. Disable via Settings UI or `suite_cli.py config set modules.repo_scaffold.enabled false`.

## 5. Contract-Driven Workflow, Guardrails & 3-Lens Audit (v1.8)

- **Ephemeral Workspace State (`.faserf-swarm/`):** Self-ignored local folder for active slice plans (`active/manifest.json`, `active/plan.md`, `active/briefs/`), stack freshness (`project.json`), and local backlog (`backlog.json`). Never commit `.faserf-swarm/` files; workspace/project state is refused if git tracks files inside it.
- **Lifecycle Hooks (v1.8):** `PreToolUse` blocks destructive git/root commands, Protocol 413 (`git add -A`/`.`, mutating `git stash`), and failing staged pre-commit checks (`<= 500L`, KDoc nested `/*`, Python AST hygiene, privacy, workflow SHA pins, ruff, `check-ci-invariants.py`), and nudges `git pull --rebase`; `PostToolUse` emits non-blocking `overwriteResult` warnings after `edit_file`/`write_file` violations; `Stop` blocks finishing (max 2x/turn) on unindexed `docs/{adr,bdr}/`, banned diff shortcuts, and working-tree quality violations; `PostInvocation` watches active transcript size (`550 KB` default) for `/compact` checkpoints. Manage repo git hooks (`pre-commit` + targeted compile `pre-push`) via `suite_cli.py hooks install|status`.
- **3-Lens Audit & Specialist Agents:** Use `verifier`, `blind-edge-hunter` (diff-only isolation), `acceptance-auditor` (plan + checks + immutability check), and `doc-auditor` (1 file per ADR/BDR + `INDEX.md`), backed by `suite_lens_review` / `suite_cli.py lens-review` (`omniroute` / `agx` / `hermes` / `agy` / `claude` / `codex` + hybrid `/swarm` handoff).
- **On-Demand Playbooks:** `/autopilot` (multi-hour zero-question loop, `/quota-burn` Ultra last-% alias, autonomous headless idle-compact via `autopilot_compact.py`), `/audit-docs`, `/project-setup`, `/simplify`, `/consolidate-memory`, and opt-in `/benchmark`, `/mcp-builder`, `/pict-test-designer`.
- **Superpowers Coexistence:** `obra/superpowers` owns brainstorming, planning, TDD, systematic debugging, verification, code review & git worktrees. Where `superpowers` workflows conflict with `faserf-agy-suite` rules, `AGENTS.md` wins (English conciseness, No Redundant Plan Gates after `/grill-me`, `/fswarm` & `/swarm-review` OmniRoute/AGX/fleet routing, and `PreToolUse`/`Stop` hooks).
