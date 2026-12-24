---
name: git-pr-workflow
description: Git feature branch, conventional commit, and PR workflow.
disable-slash-command: true
---

# Git PR Workflow & Commit Guidelines

This skill guides coding agents through compliant Git workflows, branch naming, conventional commits, and pull requests.

## 1. Branch Strategy

- Never commit directly to `main` or `master`.
- Name branches following the pattern:
  - Fixes: `fix/<issue-number>-<short-description>` or `issue-<issue-number>`
  - Features: `feat/<short-description>`
  - Chores / Maintenance: `chore/<short-description>`

## 2. Conventional Commits

All commit messages must follow the [Conventional Commits](https://www.conventionalcommits.org/) specification:

- Format: `<type>(<scope>): <subject>`
- Allowed types:
  - `fix`: Bug fix (e.g., `fix(ubus): handle hostapd client disconnects (#169)`)
  - `feat`: New feature or sensor/platform addition
  - `refactor`: Code change that neither fixes a bug nor adds a feature
  - `test`: Adding or refactoring unit tests
  - `docs`: Documentation updates
  - `chore`: Dependency bumps, linting, build scripts
- Rules:
  - Imperative mood, lowercase start (`fix: handle timeout`, not `fix: Handled timeout`).
  - No trailing period in subject line.
  - Link GitHub issue in subject or footer (`(#169)` or `Closes #169`).

## 3. Pre-PR Checklist

Before creating a Pull Request:

1. Run local linters: `ruff check .` / `ruff format --check .` (Python) or `npm run lint` / `eslint` (TypeScript).
2. Run test suites: `pytest` or `npm test`.
3. Check git diff for stray files or accidental secret/token leaks (`git diff`).
4. Rebase cleanly on upstream if target branch has moved.

## 4. PR Creation via GitHub MCP / CLI

- Use `gh pr create` or the GitHub MCP tool `create_pull_request`.
- Title must match the main commit title.
- Summary body must include:
  - **Summary**: Concise bullet points explaining the change.
  - **Issue Reference**: `Fixes #<number>` or `Closes #<number>`.
  - **Verification**: Tests executed and confirmation that test suite passed.

## 5. Security & Permission Guardrails

- GitHub App Token lacks branch-protection permissions (`403 Resource not accessible by integration` on `gh api .../branch-protection`). Avoid modifying branch protection using integration tokens.
