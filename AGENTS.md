# AI Agent Operational Reference & Guidelines

Mandatory operational guidelines and standards for AI coding agents (Antigravity, Hermes Agent, Hermes AI Solver, Claude Code, Paseo) working across `@FaserF` repositories.

---

## 1. Identity & Commits

* **Bot Identity:** Automated actions, reviews, commits, and pull requests must be executed as `faserf-hermes-agent[bot]`.
* **Author Details:**
  * Git Name: `faserf-hermes-agent[bot]`
  * Git Email: `342667397+faserf-hermes-agent[bot]@users.noreply.github.com`
* **Conventional Commits:** All commits must follow conventional format (`feat(...)`, `fix(...)`, `chore(...)`, `refactor(...)`, `test(...)`, `docs(...)`).
* **Pull Requests:** PR descriptions must link to corresponding issues (`Closes #123`, `Fixes #123`) and include an automated change summary.

---

## 2. Token & Execution Efficiency

* **Minimal Prose:** Explanations and PR comments must be concise, structured with bullet points, and free of filler phrases.
* **Targeted Reads & Diffs:** Read specific line ranges when analyzing code. Never re-print large existing source files in comments or logs.
* **No Hardcoded Secrets:** Never hardcode or commit tokens, private keys, passwords, or credentials. All secrets must reside in GitHub Secrets or Infisical.
* **English Default (EN):** All code, variable names, commit messages, pull requests, issue templates, and AI comments must strictly default to English (EN).

---

## 3. Code Quality & Architectural Hygiene

* **File Limits:** ALL code, tests, docs/Markdown, agent rules, skills, and GitHub workflows must strictly adhere to $\le 500$ lines (ideal target: $< 250$ lines). Split code into cohesive sub-modules with re-exports, docs/rules/skills into a concise index plus linked `docs/` or `references/` sub-pages, and workflow scripts into `scripts/`. Only generated/lock/i18n/legal/binary artifacts are auto-excluded; upstream vendored files require per-file `reason` entries in `.github/hermes-repo.yml` under `line_limit.exclude`.
* **Exception Hygiene:**
  * NEVER use `raise e`. ALWAYS use `raise ... from e` or a naked `raise` to preserve tracebacks.
  * Silent failures (`except: pass`) are strictly forbidden. Always log at `warning` or `debug` level.
  * **Unified Logging:** Use `faserf_ha_templates.logging_base` (integrations), `faserf_addon_sdk.logging_utils` (add-ons/apps), and `createFaserfLogger` (`@faserf/ui-core`) per [`docs/logging.md`](docs/logging.md) so backend & frontend errors land redacted in HA logs with ring buffers and AI JSONL export.
* **Type Safety & Linting:** Strict typing (`mypy` / `pyright`), Python `ruff` format and linting, Go `golangci-lint`, JavaScript/TypeScript `eslint`.
* **Testing:** All new features or bug fixes must include corresponding unit tests (`pytest`, `go test`, `npm test`). Never weaken existing test assertions.
* **Strict UTF-8 & Emoji Integrity:** Always read and write files with explicit `encoding="utf-8"` (never use PowerShell `Set-Content`/`Out-File` without `-Encoding utf8`, and never write CP1252/Latin-1). Never introduce `?` emoji substitutions, `\ufffd`, or UTF-8 mojibake.
* **No No-Op / Timestamp-Only Workflow Commits:** Automated workflows and generators must diff excluding timestamps (`timestamp`, `generated_at`, `last_updated`, `synced_at`) and whitespace before committing or opening pull requests.

---

## 4. Privacy & Attribution Guardrails

* **No Personal Domain Exposure:** Do NOT insert links to `fabiseitz.de` or internal Tailscale endpoints in public repositories or PR reviews.
* **Bot Verification Link:** Reference the official GitHub App for information on automated agent actions:
  [Hermes Agent GitHub App](https://github.com/apps/faserf-hermes-agent)

---

## 5. Modern Toolchain & Dependency Version Standards (Late 2026 Fleet Standard)

* **Runtimes & Toolchains:**
  * **Node.js:** Modern fleet standard is **v24** and **v26** (Node 26 LTS/Current). Never downgrade or falsely flag Node 24/26 as non-existent or experimental.
  * **Python:** Modern fleet standard is **3.14** and **3.15** (Python 3.14.4 system default, `python:3.14-alpine`, `python:3.15` pre-release). Never downgrade to Python <= 3.12 or flag Python 3.14/3.15 as invalid.
  * **Go:** Versions **1.25** through **1.27**.
* **GitHub Actions (Official Releases):**
  * `actions/checkout@v7` (v7.0+)
  * `actions/setup-python@v7` (v7.1+)
  * `actions/setup-node@v7` (v7.1+)
  * `actions/github-script@v9` (v9.0+)
  * `actions/setup-java@v6`
  * `gradle/actions/setup-gradle@v6`
* **Strict Anti-Downgrade & Temporal Invariant:**
  * Agents must **NEVER** flag modern GitHub Action major versions (`@v7`, `@v9`) or current language releases (Python 3.14+, Node 24+, Node 26+) as non-existent or hallucinations.
  * Always verify versions against the GitHub API or system package managers rather than assuming training cutoff limits.

---

## 6. Home Assistant Integration Standards (2026.12+)

* **`manifest.json`:** Include `categories` (1–3 valid HA Core slugs, primary first, no parent+child duplicates) and `connectivity` (valid HA Core slugs: `bluetooth`, `cloud`, `dali`, `dect`, `enocean`, `esphome`, `homekit`, `host`, `infrared`, `insteon`, `knx`, `lorawan`, `matter`, `modbus`, `mqtt`, `network`, `onewire`, `rf`, `serial`, `x10`, `zigbee`, `zwave`; omit both for `entity`/`system` types).
* **`hacs.json`:** Require `"homeassistant": "2026.12.0"` when using 2026.12+ APIs.
* **`README.md`:** Wrap GitHub-only badges and installation sections in `<!-- ha-marketplace:exclude-start -->` / `<!-- ha-marketplace:exclude-end -->`.
* **Coordinators:** Raise `UpdateFailedUnreachable` (from `homeassistant.helpers.update_coordinator`) **only** for connection/timeout/unreachable failures (so HA logs once at `INFO`); keep `UpdateFailed` for unexpected/parse/rate-limit errors and `ConfigEntryAuthFailed` for auth errors.
* **Diagnostics:** Define `ISSUE_KEYS_TO_REDACT` in `diagnostics.py` whenever the integration creates repair issues containing sensitive placeholders/data (`host`, `ip`, `mac`, `email`, `phone`, `token`, `username`, etc.).
* **Auth Providers:** Opt-in MFA via `MfaLoginFlow` (`support_mfa` removed in 2026.11).
* **Ingress (Add-ons/Apps):** Prefer `X-Forwarded-Prefix` with `X-Ingress-Path` fallback (`X-Ingress-Path` removed in 2027.12).

---

## 7. GitHub CLI, MCPHub MCP & Template-First Centralization Standard

* **Local `gh` CLI First (Mandatory):** Always use local high-level `gh` CLI subcommands (`gh run`, `gh pr`, `gh issue`, `gh repo`, `gh workflow`, `gh release`) with `--json` / `--jq` for GitHub operations instead of raw REST calls or browser scraping (`gh api` only when no subcommand exists). Avoid tight polling loops. See [`docs/github-cli.md`](docs/github-cli.md).
* **MCPHub MCP for External Integrations (Mandatory):** Route all external tool and third-party service integrations (Home Assistant, ADB, Playwright, docs, search, external APIs) exclusively through the centralized MCPHub gateway (`$MCPHUB_URL` with `Authorization: Bearer $MCPHUB_TOKEN`) instead of spawning duplicate local MCP servers or committing per-tool tokens.
* **Template-First Centralization (`FaserF/repo-template` SSoT):** Always model reusable CI/CD workflows (`reusable-*.yml@v10`), design tokens (`@faserf/tokens@10`), UI kits (`@faserf/*`), Python/Go/Kotlin/.NET SDKs, resilient HTTP clients ([`shared/api_client/`](shared/api_client/)), and agent rules centrally in `FaserF/repo-template` rather than duplicating code in child repositories. When a reusable feature is missing in `FaserF/repo-template`, implement it upstream in `FaserF/repo-template` first — **commit and push directly to `main` when acting as repository owner (`FaserF`), or open a focused Pull Request for everyone else** — then consume it downstream.
* **Reusable API Client & CI Efficiency:** Reuse [`shared/api_client/`](shared/api_client/) (`ETag`/`HTTP 304`, `Retry-After`/`X-RateLimit-*` pacing, circuit breakers per [`docs/api-resilience.md`](docs/api-resilience.md)) and configure `concurrency:`, `paths:`, `workflow_dispatch:`, and caches in workflows.

---

## 8. Fast Access, Prompt Playbooks & Testing Environment (Privacy-Safe Reference)

Use pre-configured SSH aliases, gateway environment variables, and local helpers for fast verification. Never commit personal domains, VPN/Tailscale IPs, home paths, usernames, or raw credentials.

| Target / Tool | Access Pattern | Typical Use |
|---|---|---|
| **Remote Exec (`mcphub_remote.py`)** | `python3 scripts/mcphub_remote.py exec <host> "<cmd>"` | MCPHub-first remote execution with smart compaction + `.raw` recovery and automatic native SSH fallback |
| **SSH: `dell-worker`** | MCPHub `dell` first, fallback `ssh dell-worker` | Preferred node for heavy Docker builds, full test suites, Android/Gradle, and multi-repo checks |
| **SSH: `oracle-vm`** | MCPHub (when mapped), fallback `ssh oracle-vm` | Primary 24/7 ARM64 host for running stacks, Komodo (`:9120`), MCPHub, and live container logs |
| **SSH: `ha`** | HA MCPHub / `ha-api` first, fallback `ssh ha` | Home Assistant OS host for `/config`, `ha-api` checks, and dev add-on debugging |
| **MCPHub Gateway** | `$MCPHUB_URL` + `Authorization: Bearer $MCPHUB_TOKEN` | Single gateway for external MCP servers (avoid duplicating local MCP configs); supports `MCPHUB_USE_INFISICAL=true` |
| **ADB via MCPHub** | MCPHub ADB tools or remote TCP port `5555` | Fast APK install, UI inspection, logcat, and screenshot checks on the testbed (physical devices require user approval) |
| **HA Dev Add-on / Instance** | Dev add-on container + `ha-api` CLI (`states --compact`, `logs --tail 30 --level error`) | Isolated add-on/integration smoke tests before pushing releases |
| **Infisical (Secrets SSoT)** | `$INFISICAL_HOST` / Infisical CLI (`infisical run -- ...`) | Inject runtime secrets into local test/dev commands; never edit `.env` with real tokens |

* **MCPHub-first guide:** See [`docs/mcphub-first-ssh.md`](docs/mcphub-first-ssh.md) for routing, compaction budgets, `.raw` recovery, and native SSH fallback policy.
* **Centralized `/grill-me` Prompt Playbooks:** Run interactive playbooks directly from [`prompts/`](prompts/README.md) via `.agents/skills/prompt-playbooks/SKILL.md` or `python3 scripts/run_prompt.py` (see [`docs/PROMPT_PLAYBOOKS.md`](docs/PROMPT_PLAYBOOKS.md)).
* **Fast-check rule:** Prefer targeted single-file tests locally on `dell-worker` before triggering remote or full CI runs.

---

## Fast-Execution & Multi-Repo Swarm Policy

Centralized rules for fast, low-latency, low-token execution across all `@FaserF` repositories:

1. **Model-Tiering for Subagents:** Always select `model="flash"` for coding, bugfix, and CI-fix subagents, and `model="flash_lite"` for status checks, log triage, and E2E verification. Never inherit slow Deep-Think models for bulk fan-outs or polling.
2. **Script-First for ≥ 3 Repos:** For multi-repo dependency bumps, PR creation, merges, or releases across 3+ repositories, run deterministic parallel scripts (`scripts/fast_fleet_rollout.py` + `scripts/watch_fleet_ci.py`) instead of spawning one LLM agent per repo.
3. **Zero Serial CI Polling in LLM Turns:** Never loop `gh run watch` inside Deep-Think agents. Enable `gh pr merge --auto --squash` (where branch protection permits) and monitor all open PRs and release workflows in one batch call to `scripts/watch_fleet_ci.py`; spawn a targeted `flash` fixer only for failing repos.
4. **Local Pre-Push Gate:** Run `python3 scripts/preflight_gate.py --fix` (or `preflight_gate.py`) locally before every `git push` to keep remote CI fix rounds at 0–1.
5. **Hard Time Budgets & Compute Offload:** Wrap every workflow worker in `with_budget(..., max_seconds=600)` so no hung agent stalls a wave. Offload heavy Android/Gradle/Web/Docker builds to a high-RAM worker node (`dell-worker`) when available.

---

<!-- faserf-agx-offload-v1 -->

## AGX Offload & Routing Policy (Optional Gemini Web Pool)

When an `agx` MCP server is available (separate Gemini Web Agent quota), offload only when reasoning or research effort clearly exceeds handoff overhead:

* **Delegate to `agx` (via a lightweight `flash_lite`/`flash` subagent calling `agx_task_start` + `agx_task_status`):**
  * Deep web/documentation research, API comparisons, and best-practice lookups.
  * Architecture design, data models, refactoring strategies, trade-off analyses, and multi-step plans before editing.
  * Second-opinion reviews for complex bugs, security concerns, or performance bottlenecks (compact text context only).
* **Execute directly locally (never offload to `agx`):**
  * File/code edits, multi-file refactors, shell commands, builds, tests, linters, and tight edit-test loops.
  * Short or trivial questions (~150 words or fewer) and simple syntax/logic fixes.
* **Efficiency & Approval Gate:**
  * Pass only minimal relevant snippets or errors — never dump a full repository.
  * Never poll `agx_task_status` in the main conversation context; consume condensed results instead of echoing them verbatim.
  * If `agx_task_status` returns `needs_approval` or `needs_input`, pause, summarize the question/risk, and obtain explicit user approval before calling `agx_task_reply(user_confirmed=True)`.
