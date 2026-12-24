# FaserF AGY Offload

Unified offloading and multi-agent routing plugin for Antigravity (`agy`).

Consolidates **OmniRoute** (`auto/fast`, `auto/coding`, `auto/smart`), **Paseo**, **OpenCode**, **AGX / Gemini Web**, **Fleet / A2A**, and **Hermes ACP** behind one zero-dependency Python stdlib CLI (`scripts/offload_cli.py`).

## Environment Variables (Public-Repo Safe)

| Variable | Purpose |
|---|---|
| `OMNIROUTE_URL` | OpenAI-compatible OmniRoute base URL (e.g. `http://localhost:20128/v1`) |
| `OMNIROUTE_API_KEY` | Optional Bearer key for OmniRoute |
| `PASEO_URL` | Paseo daemon base URL (e.g. `http://localhost:6767`) |
| `PASEO_TOKEN` | Optional Bearer token for Paseo |
| `OPENCODE_URL` | Optional OpenCode server base URL (defaults to `PASEO_URL`) |
| `FLEET_NODES_JSON` | Optional JSON array of `{"name","url","role"}` nodes for status/A2A |

## Quick Usage

```bash
python3 scripts/offload_cli.py omniroute triage --text "ERROR: timeout connecting to DB"
python3 scripts/offload_cli.py omniroute summarize --model auto/fast --file build.log
python3 scripts/offload_cli.py paseo list
python3 scripts/offload_cli.py paseo spawn --repo owner/repo --prompt "Fix failing unit test"
python3 scripts/offload_cli.py opencode run --prompt "Audit auth middleware for edge cases"
python3 scripts/offload_cli.py fleet status
```

## Hooks & Validation

`hooks.json` uses the flat Antigravity CLI `1.6.4+` / Desktop `PreInvocation` schema (no top-level `"hooks"` wrapper), invoking `python3 ./scripts/hook_pre_invocation.py` with a 3 s timeout to suggest OmniRoute, AGX, or Paseo/OpenCode offloading without blocking prompts. Schema and rule frontmatter compliance are tested by `tests/test_rules_frontmatter_and_hooks.py`.

Restart Antigravity Desktop once after updating `hooks.json` or plugin manifests so new chats load the updated hook automatically.
