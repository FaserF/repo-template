---
name: repo-template-preflight
description: >-
  Run centralized FaserF/repo-template validation gates, privacy checks, workflow
  concurrency/timeout audits, and interactive prompt playbooks from either a
  local repo-template checkout or the global synced cache. Use before opening PRs,
  pushing to main, or auditing CI workflows.
---

# `repo-template` Preflight & Validation Skill

Run standardized quality and safety checks from `FaserF/repo-template` without duplicating scripts in downstream repositories.

## 1. Locate `repo-template` Scripts

Resolve the root directory in this order:

1. Current repo if it contains `scripts/validate_prompts.py` and `scripts/check_private_data.py`.
2. Sibling checkout `../repo-template`.
3. Global synced cache `~/.gemini/config/cache/repo-template`.

```bash
TPL_DIR=""
for cand in "." "../repo-template" "${HOME}/.gemini/config/cache/repo-template"; do
  if [ -f "${cand}/scripts/check_private_data.py" ]; then
    TPL_DIR="${cand}"
    break
  fi
done
echo "Using repo-template root: ${TPL_DIR:-missing}"
```

## 2. Standard Preflight Gates

Run the checks relevant to the files you touched:

```bash
# Privacy & credential diff guard
python3 "${TPL_DIR}/scripts/check_private_data.py" --self-test

# Playbook catalog & banned-term validation (when modifying prompts/ or docs/)
python3 "${TPL_DIR}/scripts/validate_prompts.py"

# Interactive /grill-me playbook launcher
python3 "${TPL_DIR}/scripts/run_prompt.py" --list

# Python linting & tests (when modifying Python scripts/modules)
ruff check scripts/ tests/ && pytest -q
```

## 3. Workflow Audit Checklist

When creating or editing `.github/workflows/*.yml`:

- Top-level `concurrency` is defined.
- Verification, lint, scan, guard, and non-tag build workflows set `cancel-in-progress: true` (or `${{ !startsWith(github.ref, 'refs/tags/v') }}`).
- Release, package publish, Pages deploy, and fleet-sync mutation workflows keep `cancel-in-progress: false`.
- Every direct job sets a finite `timeout-minutes` (`5–30`).
- Raw `curl` fetches pass `--connect-timeout 10 --max-time 60 --retry 3 --retry-delay 2`.
- Keep all workflow files `<= 500` lines.
