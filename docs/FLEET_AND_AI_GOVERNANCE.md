# Fleet Registry & AI Governance

`FaserF/repo-template` centralizes repository governance, autonomous maintenance, PR review, and runner-quota management across the `@FaserF` fleet using declarative metadata (`.github/repo-config.yml`), lean `AGENTS.md` SSoT rendering, a dedicated GitHub App bot (`faserf-hermes-agent[bot]`), and `@v11` reusable workflows.

## Centralized Fleet Registry (`fleet.yml`)

`fleet.yml` is the single inventory read by `scripts/fleet_template_sync.py` and `.github/workflows/fleet-sync.yml` (runs every Monday at `04:00 UTC`, or via `repository_dispatch` / `workflow_dispatch`).

### Schema Keys

- **Top-level**: `version`, `owner`, `exclude`, `ignored` (`name`, `reason`), `repos`
- **Per-repository fields**: `name`, `type`, `eco`, `language`, plus optional `fork`, `readme_managed`, `replaces`, `visibility`

### Managed Archetype Snapshot

| Dimension | Distribution (56 managed, 25 ignored, 2 excluded) |
|---|---|
| **Archetypes (`type`)** | `ha-integration` (39), `python` (4), `jellyfin-plugin` (4), `generic` (3), `ha-addon` (1), `ha-config` (1), `go` (1), `web` (1), `flutter` (1), `android-app` (1) |
| **Ecosystems (`eco`)** | `ha` (41), `app` (9), `jellyfin` (4), `infra` (2) |
| **Languages** | `Python` (45), `C#` (4), `JavaScript` (3), `Go` (1), `Dart` (1), `Kotlin` (1) |

`fleet-sync.yml` authenticates via a short-lived GitHub App token (`BOT_APP_ID` / `BOT_PRIVATE_KEY`), executes `fleet_template_sync.py --all --auto-register --apply`, and opens PRs for newly registered repositories. Template drift checks and Renovate coordination are detailed in [Template Drift](TEMPLATE_DRIFT.md) and [Renovate Sync](RENOVATE_SYNC.md).

## Lean `AGENTS.md` SSoT & `v11` Rollout Tag Guard

- **Lean `AGENTS.md` SSoT (`scripts/fleet_sync/agents_md.py`)**: Synced repositories receive a compact, archetype-aware `AGENTS.md` referencing `faserf-agy-suite` for generic rules (Git safety, UTF-8, `<= 500` lines, exception hygiene, bot identity) instead of duplicating boilerplate across dozens of repos.
- **Repository Configuration (`.github/repo-config.yml`)**: Canonical schema v1.3 config controlling `type`, `frontend`, `pages`, `sponsors`, `ui`, `readme`, `preflight`, `ai_solver`, `code_review`, `releases`, `permissions`, and `line_limit.exclude` (supersedes legacy `.github/hermes-repo.yml`, which remains readable as a fallback during migration).
- **`v11` Rollout Tag Guard (`scripts/fleet_sync/sync_apply.py`, `constants.py`)**: `TEMPLATE_VERSION = "v11"`, `TEMPLATE_MAJOR = 11`, and `TEMPLATE_RELEASE_FALLBACK = "11.0.0"` ensure fleet sync codemods (`apply_v11_migration_codemod`) pin caller workflows to `@v11` and never regress versions below the active template major.

## Interactive Bot (`@faserf-hermes-agent`)

`.github/workflows/reusable-hermes-bot.yml` processes interactive commands in issue and PR comments with strict anti-loop filters:

- Ignores bot actors (`Bot`, `*[bot]`, `app/*`), automated PRs (`renovate/*`, `dependabot/*`), and Dependency Dashboard issues.
- Strips Markdown blockquotes (`>`) before parsing so quoted prior bot responses never re-trigger commands.

### Supported Commands

| Command | Slash / Checkbox Alias | Action |
|---|---|---|
| `@faserf-hermes-agent review` | `recheck`, `deep`, `/review`, `[x] Request re-review` | Triggers PR review workflow |
| `@faserf-hermes-agent resolve` | `autofix`, `fix-ci`, `rebase`, `merge`, `/resolve`, `[x] Auto-fix` | Dispatches autonomous AI Solver |
| `@faserf-hermes-agent triage` | `re-triage`, `checklist`, `/triage` | Re-runs issue diagnostic checklist |
| `@faserf-hermes-agent doc` | `docs`, `document`, `/docs`, `[x] Update docs` | Requests documentation update |
| `@faserf-hermes-agent e2e` | `/e2e` | Triggers E2E verification |
| `@faserf-hermes-agent pause` | `[x] Pause automated reviews` | Pauses automated review comments |
| `@faserf-hermes-agent escalate` | `/escalate` | Escalates thread for manual attention |
| `@faserf-hermes-agent help` | `/help` | Posts command reference |

### Dynamic RBAC

Caller authorization is resolved per repository:

1. Repository owner is always authorized.
2. Explicit `admins:` list in `.github/repo-config.yml` grants command rights.
3. If `allow_collaborators` is not set to `false`, `OWNER`/`MEMBER`/`COLLABORATOR` associations (or `admin`/`write` collaborator permission via GitHub API) are permitted.

## Autonomous AI Solver & Verification Loop

```mermaid
flowchart LR
  T["Trigger: ai:ready label,\n@hermes resolve, or CI failure"] --> S["reusable-ai-solver.yml\n(scripts/ai_solver.py)"]
  S --> R["reusable-pr-reviewer.yml\n(scripts/pr_reviewer.py)"]
  R --> V["reusable-ai-verify.yml\n(pre-release critic gate)"]
  V -->|passed| REL["reusable-release.yml"]
  V -->|failed| S
```

### `reusable-ai-solver.yml`

- **Triggers**: `ai:ready` labels, interactive `resolve` commands, failed `workflow_run` events on PRs/default branch, or manual `workflow_dispatch` (`target_number`).
- **Execution**: Resolves target PR/issue context and failed run ID, configures OmniRoute (`OMNIROUTE_BASE_URL`, `model`: default `auto/coding`), and runs up to `max_iterations` (default `35`) with a `timeout_minutes` guard (default `45`).
- **Concurrency & safety**: Serialized per repo + PR/issue/branch (`cancel-in-progress: false`); skips `renovate/*`, `dependabot/*`, and `ai/*` recursion loops.

### `reusable-pr-reviewer.yml`

- **Triggers**: `pull_request` / `pull_request_target` (skips drafts unless `review_requested`, skips `[skip hermes]`, `[skip review]`, `[skip ci]`, and bot dependency PRs).
- **Safe auto-fix**: When `auto_commit_safe_fixes: true` on a writable same-repo branch, `scripts/pr_reviewer.py` may commit minimal verified fixes using the bot identity.
- **Resilience**: Runs Python `3.15` (falling back to `3.14`), fetches helper scripts from `template_ref` when absent locally, and updates the status comment (`<!-- hermes-ai-reviewer-status -->`) on failure/cancellation.

### `reusable-ai-verify.yml`

- Pre-release AI verification gate invoked by `reusable-release.yml` (default model `auto/smart`, timeout `15 min`).
- Outputs `verify_status` (`passed` or `failed`) and `verify_summary` to block broken releases before publishing tags or artifacts.

## Ephemeral Runner Quota Controller

`.github/workflows/runner-quota-controller.yml` runs daily at `04:00 UTC` (on a public repo so it consumes zero billed minutes), on `repository_dispatch: [billing_limit_hit]`, or manually via `workflow_dispatch`.

`scripts/runner_quota_controller.py` manages the single canonical Actions variable `USE_GITHUB_RUNNERS` with hysteresis to avoid flapping:

| Rule / Threshold | Constant | Effect |
|---|---|---|
| Low percentage buffer | `LOW_PCT_THRESHOLD = 10.0%` | Flips `USE_GITHUB_RUNNERS` to `"false"` |
| Low absolute buffer | `LOW_MINUTES_THRESHOLD = 200.0` min | Flips `USE_GITHUB_RUNNERS` to `"false"` |
| Recovery threshold | `RESET_PCT_THRESHOLD = 25.0%` | Restores `USE_GITHUB_RUNNERS` to `"true"` |
| Billing failure regex | `BILLING_ERROR_RE` / `billing_limit_hit` | Immediately forces `"false"` |
| Stale queue check | `STALE_QUEUE_HOURS = 2` | Flags stalled self-hosted queues |

## Antigravity Suite, Hooks & Rule Frontmatter Hygiene

Centralized SSoT assets keep Antigravity CLI, Desktop, and `antigravity-headless` Docker nodes consistent:

- **Unified Plugin (`packages/faserf-agy-suite/`)**: Replaces legacy standalone plugins (`faserf-agy-memory`, `agy-fleet`, `faserf-agy-offload`, `faserf-agy-theme`) with one MCP App UI, `/fswarm`, `/swarm-review`, Vector Memory, OmniRoute Prompt Optimizer & Emergency Relay, Paseo/OpenCode, Direct SSH, and opt-out themes.
- **Opt-In Model Bridge (`shared/model_bridge/`)**: `models.json.example` defines OmniRoute custom models (`auto/smart`, `auto/coding`, `auto/fast`, optional `local/qwen4`). `patch_free_antigravity.mjs` idempotently patches `free-antigravity-cli/dist/proxy.js` so `/v1internal:fetchAvailableModels` returns `quotaInfo: { remainingFraction: 1.0, resetTime: ... }`.
- **Rule YAML Frontmatter Validator (`scripts/validate_rules_frontmatter.py`)**: Scans `.agents/rules/`, `.gemini/config/rules/`, and `packages/*/rules/` for invalid YAML sequence values on scalar keys (`trigger`, `description`, `globs`, `paths`, `name`, `alwaysApply`). Pass `--fix` to flatten them safely.
- **Plugin Hook Schema (`tests/test_rules_frontmatter_and_hooks.py`)**: Enforces flat `PreInvocation` entries (no top-level `"hooks"` wrapper) across `packages/*/hooks.json`, matching Antigravity CLI `1.6.4+` and Desktop (canonical file: `packages/faserf-agy-suite/hooks.json`).

## Related Documentation

- [CI Workflows](CI_WORKFLOWS.md) — reusable workflow catalog and runner expressions
- [Template Drift](TEMPLATE_DRIFT.md) — drift detection and remediation across synced repos
- [Renovate Sync](RENOVATE_SYNC.md) — Single-PR Train dependency management
- [Presets](PRESETS.md) — repository archetypes mapped in `fleet.yml`
- [Prompt Playbooks](PROMPT_PLAYBOOKS.md) — consolidated `/grill-me` engineering playbooks and CLI/skill launcher
- [Agent Workflow Best Practices](recommendations/AGENT_WORKFLOW_BEST_PRACTICES.md) — Template-First centralization and local `gh` CLI / MCPHub MCP routing
