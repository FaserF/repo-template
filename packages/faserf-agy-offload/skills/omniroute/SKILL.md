---
name: omniroute
description: Offload weak-AI tasks (log triage, summarization, classification, PR/commit drafting, bulk extraction) to OmniRoute auto/fast or auto/coding via scripts/offload_cli.py.
---

# OmniRoute Weak-AI Offloading

Requires `OMNIROUTE_URL` (OpenAI-compatible `/v1` base URL) and optional `OMNIROUTE_API_KEY`.

```bash
python3 scripts/offload_cli.py omniroute ask --model auto/fast --prompt "Draft a conventional commit for these changes: ..."
python3 scripts/offload_cli.py omniroute triage --text "ERROR: connection refused"
python3 scripts/offload_cli.py omniroute summarize --file path/to/output.log --max-chars 6000
```

- Default to `auto/fast` for triage, summarization, formatting, and short drafts.
- Use `auto/coding` for code explanations or small patch drafts.
- Use `auto/smart` only when a single-shot reasoning check is cheaper than local turns.
