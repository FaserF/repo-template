---
trigger: always_on
---

# FaserF `repo-template` Engineering Standards (`v10`, Late 2026)

Authoritative baseline rules synced dynamically from `FaserF/repo-template`.

## 1. Tooling & Integration Routing

- **Local `gh` CLI First:** Prefer `gh pr`, `gh issue`, `gh run`, `gh workflow`, `gh release`, and `gh repo` with `--json` / `--jq` over ad-hoc HTTP calls (`gh api` only when no subcommand exists).
- **MCPHub MCP for External Services:** Route external integrations (Home Assistant, ADB, Playwright, docs, web search, external APIs) through MCPHub (`$MCPHUB_URL` with `Authorization: Bearer $MCPHUB_TOKEN`). Do not spawn duplicate local MCP servers.
- **Template-First Centralization:** Keep shared CI workflows (`reusable-*.yml`), design tokens (`@faserf/tokens@10`), UI kits (`@faserf/*`), SDKs (`faserf-*`), resilient HTTP clients (`shared/api_client/`), and lint scripts strictly in `FaserF/repo-template`.
  - When acting as repository owner (`FaserF`), push shared additions directly to `FaserF/repo-template` `main`.
  - Otherwise, open a focused Pull Request against `FaserF/repo-template`.

## 2. Playbooks & `/grill-me` Intake

- Before executing multi-file scaffolding, modernization, UI/UX polish, backend refactoring, CI/CD migration, or HA 2026.12+ work, check the `prompt-playbooks` skill (`prompts/<category>/<slug>.md`).
- Run an interactive `/grill-me` round using `ask_question` with `(Recommended)` defaults before editing code when design decisions are open.

## 3. Code Quality, Safety & Privacy Guardrails

- **File size limit:** Keep code, tests, docs, rules, skills, and workflows `<= 500` lines (ideal `< 250` lines). Split cohesive helpers instead of growing monoliths.
- **Exception hygiene:** Never use `raise e` (use `raise ... from e` or bare `raise`). Never use silent `except: pass`; log at `debug` or `warning`.
- **Git safety:** Commit as `faserf-hermes-agent[bot]` using conventional commits (`feat(...)`, `fix(...)`, `chore(...)`, `refactor(...)`, `test(...)`, `docs(...)`). Never run `git add -A`, `git stash`, `git reset --hard`, or `git push --force`.
- **Privacy & UTF-8:** Never commit personal domains, Tailscale/RFC1918 IPs, local user-home paths, or secrets into public repos. Read/write text explicitly as UTF-8.
- **Modern toolchains (Late 2026):** Standard targets are Python 3.14/3.15, Node.js 24/26, Go 1.25–1.27, GitHub Actions `actions/checkout@v7`, `setup-python@v7`, `setup-node@v7`, `github-script@v9`, `setup-java@v6`, `setup-gradle@v6`, and HA 2026.12+.

## 4. CI Workflow Invariants

- Cancel superseded runs immediately on verification, lint, scan, guard, and non-tag build workflows (`cancel-in-progress: true` or `${{ !startsWith(github.ref, 'refs/tags/v') }}`).
- Protect irreversible publish, release, Pages deploy, and fleet-sync mutation workflows with explicit `concurrency` and `cancel-in-progress: false`.
- Every job must define a finite `timeout-minutes` (`5–30m`), and network fetches should bound connect/total time with retries.
