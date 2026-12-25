---
id: quality/clean-pr-and-contribution
title: Clean PR, Atomic Commits & Upstream Rebase Discipline
category: quality
summary: Prepare single-responsibility branches, atomic conventional commits, and clean upstream rebases or owner main deliveries under Protocol 413 safety.
recommended_for: [all]
replaces:
  - tasks/prepare-clean-pull-request.md
  - rules/clean-code-and-pr-discipline.md
  - guides-for-humans/github-guidelines.md
---

# Playbook: Clean PR, Atomic Commits & Upstream Rebase Discipline

## 1. Mandatory Interactive `/grill-me` Intake

> [!IMPORTANT]
> **Always interview first — inspect `git status`, `git log`, remotes, and open PRs silently before asking.**
> Use `ask_question` (or numbered multiple-choice options with `(Recommended)` defaults).

- **Round 1 — Target, Actor & Delivery Target:**
  1. **Target Repository & Base Branch:** Confirm repository (`FaserF/<repo>` or upstream fork) and target branch (`origin/main`, `origin/master`, or `upstream/main`).
  2. **Actor & Delivery Strategy:**
     - `(Recommended for FaserF-owned repos when owner)` Direct clean delivery to `main` (plus direct upstream commit to `FaserF/repo-template` `main` for shared capabilities)
     - `(Recommended for external repos / non-owner contributors)` Single-responsibility feature branch + upstream Pull Request
  3. **Change Scope:** Isolate 1 logical change, split a mixed working tree into atomic commits/PRs, or rebase an existing PR cleanly onto upstream?
- **Round 2 — Split & Attribution Decisions:**
  1. If unrelated edits exist in the working tree, confirm how to separate them without losing work (backup branch / separate PRs).
  2. Confirm issue links (`Closes #...` / `Fixes #...`) and reviewer notes for non-obvious ordering or API decisions.

## 2. Template-First Centralization & Tooling Mandate

- **Centralize via `FaserF/repo-template` First:** Before finalizing commits in a `@FaserF` repository, check whether any modified CI workflow, script, UI primitive, or SDK fix actually belongs in **`FaserF/repo-template`**. If so, land it in **`FaserF/repo-template` first** (**direct to `main` if repository owner `FaserF`; via PR for everyone else**) instead of creating template drift downstream.
- **Tooling Routing:** Always use **local `gh` CLI** (`gh pr list`, `gh pr view`, `gh pr create`, `gh pr checks`, `gh run view` with `--json`/`--jq`) for PR/CI management, and **MCPHub MCP** (`$MCPHUB_URL`) for external verification tools.

## 3. Execution Blueprint & Dec 2026 (`v11`) Standards

1. **Single-Responsibility & Zero Drive-By Noise:**
   - **1 PR / Commit Unit = 1 Purpose:** Separate preparatory refactors from behavioral feature changes.
   - Never mix drive-by formatting of untouched files, encoding mutations, or unrelated dependency bumps.
2. **Protocol 413 Git Safety:**
   - **Strictly forbidden:** `git add -A`, `git stash`, `git reset --hard`, and `git push --force` on shared default branches.
   - Stage **only** explicitly modified files (`git add <file1> <file2>`); create explicit backup refs (`git branch backup/...`) before rebasing complex branches.
3. **Commit & Attribution Hygiene:**
   - Commit as `faserf-hermes-agent[bot] <342667397+faserf-hermes-agent[bot]@users.noreply.github.com>` (unless the user explicitly requests another author) using Conventional Commits (`feat(...)`, `fix(...)`, `refactor(...)`, `test(...)`, `docs(...)`, `chore(...)`).
   - Document *why* non-obvious logic or call-order changes were made.

## 4. Verification Checklist

- [ ] `git diff --check` and line-by-line `git diff` review confirm zero stray debug code, timestamps-only noise, or unrelated hunks.
- [ ] All touched files adhere to `<= 500` lines, strict UTF-8, and public-repo privacy guardrails.
- [ ] Local linters and relevant unit tests pass before pushing or opening the PR via `gh pr create`.
