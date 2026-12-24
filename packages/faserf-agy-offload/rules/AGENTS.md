# AGY Unified Offload & Token-Efficiency Policy

Maximize token efficiency without losing quality by routing each task to the cheapest capable runtime:

| Task Type | Target | Tier / Model | Rationale |
|---|---|---|---|
| Log triage, bulk summarize, classify, PR/changelog draft, formatting | `omniroute` (`scripts/offload_cli.py omniroute`) | `auto/fast` | Near-zero cost; keeps bulk text out of main context |
| Deep web/doc research, architecture design, second-opinion reviews | `agx` (via `flash_lite`/`flash` subagent) | `helium` / `neon` / `carbon` | Separate Gemini Web quota; never poll in main context |
| Multi-file coding, background builds/tests, PR creation (5-30m+) | `paseo` / `opencode` (`scripts/offload_cli.py paseo\|opencode`) | `auto/coding` / worker | Isolated async session; zero main-context bloat |
| Node discovery, health checks, A2A dispatch, Hermes ACP handoff | `fleet` (`scripts/offload_cli.py fleet`) | `flash_lite` | Picks lightest healthy node |
| Small edits, tight edit-test loops, shell/lint commands, <150w Q&A | **Local `agy`** | Current | Handoff overhead exceeds savings |

## Safety & Efficiency Rules

- Pass only minimal relevant snippets or error tails; never dump full repositories.
- Never poll `agx_task_status` or long-running jobs in the main conversation context.
- If `agx_task_status` returns `needs_approval` or `needs_input`, pause, summarize the question/risk, and wait for explicit user confirmation before calling `agx_task_reply(user_confirmed=True)`.
- Read all endpoints/tokens strictly from environment variables; never hardcode URLs or secrets.
