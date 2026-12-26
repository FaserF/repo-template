"""MCP tool schema definitions for faserf-agy-suite-mcp (keeps mcp_server.py concise)."""

from __future__ import annotations

from typing import Any

APP_URI = "ui://faserf-agy-suite/settings.html"


def get_tool_defs() -> list[dict[str, Any]]:
    """Return MCP tool definitions with SEP-1865 UI metadata and app-only visibility."""
    pane_meta = {
        "ui": {"resourceUri": APP_URI},
        "openai/toolInvocation/invoking": "Loading FaserF AGY Suite…",
        "openai/toolInvocation/invoked": "FaserF AGY Suite",
        "com.google.antigravity/ui": {
            "entrypoints": [
                {"type": "aux_pane", "title": "FaserF AGY Suite", "hideFloatingComposer": True},
                {"type": "global", "title": "FaserF AGY Suite"},
            ]
        },
    }
    open_annotations = {
        "title": "FaserF AGY Suite",
        "readOnlyHint": True,
        "idempotentHint": True,
        "openWorldHint": False,
    }
    app_only = {"ui": {"visibility": ["app"]}}
    return [
        {"name": "open_suite_settings", "title": "FaserF AGY Suite", "description": "Open the interactive FaserF AGY Suite settings, auth, optimizer, skills, SSH & theme panel.", "inputSchema": {"type": "object", "properties": {}}, "annotations": open_annotations, "_meta": pane_meta},
        {"name": "suite_get_config", "description": "Return current suite config, skill toggle states, SSH hosts, fleet nodes, and redacted auth status.", "inputSchema": {"type": "object", "properties": {}}},
        {"name": "suite_update_config", "description": "Update a dotted config key and apply side effects.", "inputSchema": {"type": "object", "properties": {"key": {"type": "string"}, "value": {}}, "required": ["key", "value"]}, "_meta": app_only},
        {"name": "suite_toggle_skill", "description": "Enable or disable a single skill inside the suite.", "inputSchema": {"type": "object", "properties": {"name": {"type": "string"}, "enabled": {"type": "boolean"}}, "required": ["name", "enabled"]}, "_meta": app_only},
        {"name": "suite_reset_skills", "description": "Reset all skills to recommended defaults.", "inputSchema": {"type": "object", "properties": {}}, "_meta": app_only},
        {"name": "suite_set_relay_mode", "description": "Set emergency quota fallback mode: off, omniroute, paseo, or agx.", "inputSchema": {"type": "object", "properties": {"mode": {"type": "string", "enum": ["off", "omniroute", "paseo", "agx"]}}, "required": ["mode"]}},
        {"name": "suite_set_service_cred", "description": "Save a service URL and/or token into private auth.local.json.", "inputSchema": {"type": "object", "properties": {"service": {"type": "string", "enum": ["mcphub", "omniroute", "paseo", "opencode", "agx", "vector"]}, "url": {"type": "string"}, "token": {"type": "string"}}, "required": ["service"]}, "_meta": app_only},
        {"name": "suite_start_oidc_login", "description": "Start non-blocking HA OIDC SSO PKCE flow and return auth_url.", "inputSchema": {"type": "object", "properties": {"issuer_url": {"type": "string"}, "client_id": {"type": "string"}}}, "_meta": app_only},
        {"name": "suite_complete_oidc_login", "description": "Complete pending HA OIDC SSO login from callback URL or code.", "inputSchema": {"type": "object", "properties": {"callback_input": {"type": "string"}}, "required": ["callback_input"]}, "_meta": app_only},
        {"name": "suite_oidc_logout", "description": "Sign out of HA OIDC SSO and clear local OIDC tokens.", "inputSchema": {"type": "object", "properties": {}}, "_meta": app_only},
        {"name": "suite_doctor", "description": "Run live health checks across MCPHub, OmniRoute, Paseo, OIDC, Fleet, and SSH.", "inputSchema": {"type": "object", "properties": {}}},
        {"name": "suite_upsert_ssh_host", "description": "Add or update an SSH host entry in config.json.", "inputSchema": {"type": "object", "properties": {"alias": {"type": "string"}, "ssh_host": {"type": "string"}, "fallback_hosts": {"type": "array", "items": {"type": "string"}}, "role": {"type": "string"}, "mcphub_tool": {"type": "string"}, "require_approval": {"type": "boolean"}}, "required": ["alias"]}, "_meta": app_only},
        {"name": "suite_delete_ssh_host", "description": "Remove an SSH host entry from config.json.", "inputSchema": {"type": "object", "properties": {"alias": {"type": "string"}}, "required": ["alias"]}, "_meta": app_only},
        {"name": "suite_upsert_fleet_node", "description": "Add or update a Fleet/A2A node in config.json services.fleet_nodes.", "inputSchema": {"type": "object", "properties": {"name": {"type": "string"}, "url": {"type": "string"}, "role": {"type": "string"}, "capabilities": {"type": "array", "items": {"type": "string"}}, "domains": {"type": "array", "items": {"type": "string"}}, "keywords": {"type": "array", "items": {"type": "string"}}, "wake_tool": {"type": "string"}, "require_approval": {"type": "boolean"}}, "required": ["name", "url"]}, "_meta": app_only},
        {"name": "suite_delete_fleet_node", "description": "Remove a Fleet/A2A node from config.json services.fleet_nodes.", "inputSchema": {"type": "object", "properties": {"name": {"type": "string"}}, "required": ["name"]}, "_meta": app_only},
        {"name": "suite_mcphub_call", "description": "Proxy a tool call through the configured MCPHub ($smart) gateway.", "inputSchema": {"type": "object", "properties": {"tool_name": {"type": "string"}, "arguments": {"type": "object"}}, "required": ["tool_name"]}},
        {"name": "suite_omniroute_optimize", "description": "Run the lossless OmniRoute prompt optimizer cascade.", "inputSchema": {"type": "object", "properties": {"prompt": {"type": "string"}}, "required": ["prompt"]}},
        {"name": "suite_paseo_list", "description": "List active Paseo agents.", "inputSchema": {"type": "object", "properties": {}}},
        {"name": "suite_ssh_hosts", "description": "List discovered SSH hosts from config.json and ~/.ssh/config.", "inputSchema": {"type": "object", "properties": {}}},
        {"name": "suite_ssh_exec", "description": "Execute a direct SSH command on a configured host (respects approval gates).", "inputSchema": {"type": "object", "properties": {"host": {"type": "string"}, "command": {"type": "string"}, "timeout_s": {"type": "integer"}, "approved": {"type": "boolean"}}, "required": ["host", "command"]}},
        {"name": "suite_fleet_status", "description": "Probe live health, hardware headroom, and quota status of fleet nodes.", "inputSchema": {"type": "object", "properties": {}}},
        {"name": "suite_fswarm_plan", "description": "Plan a hybrid /fswarm run (native AGY swarm, subagent_hybrid, or zero_host_dag across OmniRoute, Paseo, Hermes, AGX, A2A).", "inputSchema": {"type": "object", "properties": {"goal": {"type": "string"}, "mode": {"type": "string", "enum": ["", "hybrid", "subagent_hybrid", "zero_host_dag"]}, "repo": {"type": "string"}, "subtasks": {"type": "array", "items": {"type": "object"}}}, "required": ["goal"]}},
        {"name": "suite_fswarm_dispatch", "description": "Dispatch external /fswarm subtasks in parallel with guards and fallback cascade.", "inputSchema": {"type": "object", "properties": {"goal": {"type": "string"}, "dry_run": {"type": "boolean"}, "approved": {"type": "boolean"}, "mode": {"type": "string", "enum": ["", "hybrid", "subagent_hybrid", "zero_host_dag"]}, "repo": {"type": "string"}, "subtasks": {"type": "array", "items": {"type": "object"}}, "strict_zero_host": {"type": "boolean"}, "timeout_s": {"type": "integer", "minimum": 15, "maximum": 300}}, "required": ["goal"]}},
        {"name": "suite_swarm_review_plan", "description": "Plan a 7+3 pillar Official-Swarm-Mode /swarm-review (incl. deep-sharded polyglot monorepos & android-live-ops).", "inputSchema": {"type": "object", "properties": {"repo_path": {"type": "string"}, "pillars": {"type": "string"}, "mode": {"type": "string", "enum": ["autopilot", "deep-sharded", "audit-only", "confirm-plan"]}, "fswarm_mode": {"type": "string", "enum": ["", "hybrid", "subagent_hybrid", "zero_host_dag"]}}}},
        {"name": "suite_swarm_review_run", "description": "Run /swarm-review static pre-scan and external read-only pillar audits via /fswarm.", "inputSchema": {"type": "object", "properties": {"repo_path": {"type": "string"}, "pillars": {"type": "string"}, "mode": {"type": "string", "enum": ["autopilot", "deep-sharded", "audit-only", "confirm-plan"]}, "dry_run": {"type": "boolean"}, "fswarm_mode": {"type": "string", "enum": ["", "hybrid", "subagent_hybrid", "zero_host_dag"]}, "strict_zero_host": {"type": "boolean"}, "timeout_s": {"type": "integer", "minimum": 15, "maximum": 300}}}},
        {"name": "suite_swarm_pane_write", "description": "Write an Official Swarm UI Overview plan.json file for a conversation.", "inputSchema": {"type": "object", "properties": {"conv_id": {"type": "string"}, "repo_path": {"type": "string"}, "plan": {"type": "object"}, "goal_title": {"type": "string"}, "goal_line": {"type": "string"}}, "required": ["conv_id"]}},
        {"name": "suite_scaffold_repo", "description": "Plan or scaffold a new repository from the configured opt-out repo-template.", "inputSchema": {"type": "object", "properties": {"name": {"type": "string"}, "repo_type": {"type": "string"}, "owner": {"type": "string"}, "visibility": {"type": "string", "enum": ["", "private", "public", "internal"]}, "target_dir": {"type": "string"}, "dry_run": {"type": "boolean"}}, "required": ["name"]}},
        {"name": "suite_fswarm_status", "description": "Return /fswarm mode, config, and latest execution summary.", "inputSchema": {"type": "object", "properties": {}}},
        {"name": "suite_fswarm_selftest", "title": "FaserF /fswarm Selftest", "description": "Run non-destructive live selftest across /fswarm backends, guards, and routing decisions.", "inputSchema": {"type": "object", "properties": {}}, "annotations": {"title": "FaserF /fswarm Selftest", "readOnlyHint": True, "openWorldHint": True}},
        {"name": "suite_refresh_theme_scene", "description": "Refresh the animated FaserF mascot wallpaper scene.", "inputSchema": {"type": "object", "properties": {}}, "_meta": app_only},
        {"name": "suite_logs_get", "description": "Return redacted structured logs (backend + frontend ring buffer).", "inputSchema": {"type": "object", "properties": {"limit": {"type": "integer"}, "origin": {"type": "string", "enum": ["", "backend", "frontend"]}, "level": {"type": "string"}}}},
        {"name": "suite_logs_ingest", "description": "Ingest batched frontend warning/error events into backend unified logging.", "inputSchema": {"type": "object", "properties": {"events": {"type": "array", "items": {"type": "object"}}}, "required": ["events"]}, "_meta": app_only},
        {"name": "suite_logs_clear", "description": "Clear unified ring buffer and persisted logs.jsonl.", "inputSchema": {"type": "object", "properties": {}}, "_meta": app_only},
        {"name": "suite_issues_status", "description": "Return opt-in GitHub issue reporter status, drafts, outbox, and redacted auth info.", "inputSchema": {"type": "object", "properties": {}}},
        {"name": "suite_issues_preview", "description": "Generate a redacted GitHub issue preview draft without network submission.", "inputSchema": {"type": "object", "properties": {"error_type": {"type": "string"}, "message": {"type": "string"}, "stack_trace": {"type": "string"}}}},
        {"name": "suite_issues_submit", "description": "Submit a stored redacted draft issue to GitHub after leak-guard check.", "inputSchema": {"type": "object", "properties": {"fingerprint": {"type": "string"}}, "required": ["fingerprint"]}, "_meta": app_only},
        {"name": "suite_issues_flush", "description": "Retry queued failed GitHub issue submissions from persistent outbox.", "inputSchema": {"type": "object", "properties": {}}, "_meta": app_only},
        {"name": "suite_github_auth_status", "description": "Return redacted GitHub authentication status (gh CLI / env / Device Flow / PAT).", "inputSchema": {"type": "object", "properties": {}}},
        {"name": "suite_github_pat_save", "description": "Validate and save a GitHub token in private auth.local.json.", "inputSchema": {"type": "object", "properties": {"token": {"type": "string"}}, "required": ["token"]}, "_meta": app_only},
        {"name": "suite_github_auth_clear", "description": "Clear stored GitHub token from auth.local.json.", "inputSchema": {"type": "object", "properties": {}}, "_meta": app_only},
        {"name": "suite_github_device_start", "description": "Start GitHub OAuth Device Flow for issue reporting.", "inputSchema": {"type": "object", "properties": {"client_id": {"type": "string"}}, "required": ["client_id"]}, "_meta": app_only},
        {"name": "suite_github_device_poll", "description": "Poll GitHub OAuth Device Flow once for completion.", "inputSchema": {"type": "object", "properties": {"client_id": {"type": "string"}, "device_code": {"type": "string"}}, "required": ["client_id", "device_code"]}, "_meta": app_only},
        {"name": "suite_stats_get", "description": "Query filtered statistics, savings (fswarm vs swarm, optimizer, tokrim, context-tui), swarm errors, efficiency score & tuning tips.", "inputSchema": {"type": "object", "properties": {"range": {"type": "string", "enum": ["1h", "24h", "7d", "30d", "all"]}, "view": {"type": "string", "enum": ["all", "savings", "errors", "efficiency", "backends", "compare"]}, "backend": {"type": "string"}, "category": {"type": "string"}, "status": {"type": "string"}, "problem_type": {"type": "string"}, "repo": {"type": "string"}, "mode": {"type": "string"}, "include_external": {"type": "boolean"}}}},
        {"name": "suite_stats_sync", "description": "Push unsynced redacted telemetry events to configured PostgreSQL vector DB.", "inputSchema": {"type": "object", "properties": {}}},
        {"name": "suite_stats_apply_tuning", "description": "Apply a validated safe tuning suggestion to config.json.", "inputSchema": {"type": "object", "properties": {"suggestion_id": {"type": "string"}, "range": {"type": "string", "enum": ["1h", "24h", "7d", "30d", "all"]}}, "required": ["suggestion_id"]}, "_meta": app_only},
        {"name": "suite_stats_reset", "description": "Reset local telemetry SQLite ledger.", "inputSchema": {"type": "object", "properties": {}}, "_meta": app_only},
    ]
