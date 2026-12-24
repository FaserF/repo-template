# GitHub CLI (`gh`) & Workflow Efficiency Standard

All AI agents and automation scripts across `@FaserF` repositories must minimize
GitHub API quota burn and workflow runner waste.

## 1. Prefer `gh` CLI Over Raw `gh api`

- Use high-level subcommands by default: `gh run`, `gh pr`, `gh issue`, `gh repo`, `gh workflow`, `gh release`, `gh label`, `gh search`.
- Filter payloads server-side/client-side with `--json <fields>` and `--jq '<expr>'` to reduce output tokens and follow-up calls.
- **Forbid raw `gh api`** unless no high-level `gh` subcommand supports the endpoint (document the reason when passing `allow_raw_api=True` in `shared/api_client/github.py`).

## 2. Rate-Limit & Polling Discipline

- **Never run tight polling loops** against `gh run list` / `gh run view`.
- Use `gh run watch <id> --exit-status` (or a single delayed check / notification trigger) instead of repeated shell polls.
- Cache read-only JSON responses with `run_gh_json(..., cache=cache, ttl_s=120)`.
- On `HTTP 403` / `HTTP 429` rate limits, stop polling immediately, check reset headers/status once, and honor the backoff window.

## 3. GitHub Actions CI Efficiency

- Define `concurrency:` groups with `cancel-in-progress: ${{ github.ref != 'refs/heads/main' }}` so stale PR runs stop automatically.
- Add `paths:` / `paths-ignore:` filters and `workflow_dispatch:` to avoid unnecessary builds on docs-only commits.
- Cache dependencies via `actions/cache` / built-in `setup-python`, `setup-node`, `setup-gradle`, and Docker GHA cache (`type=gha,mode=max`).
- Prefer `ubuntu-latest`; use ephemeral self-hosted runners only as fallback when hosted minutes are constrained.

## 4. Git Safety (Protocol 413)

- Use isolated `git worktree add --detach` directories when another agent/process shares a checkout.
- Never run `git add -A`, `git stash`, `git reset --hard`, or `git push --force`. Stage only explicitly modified files.
