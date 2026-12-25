---
name: openwiki
description: Search, read, link, and maintain living repository code wikis and architecture knowledge bases via OpenWiki. Use when the user asks to inspect architecture wikis, update openwiki documentation, or query codebase structure.
---

# OpenWiki Living Architecture & Knowledge System

OpenWiki turns codebases and multi-repository workspaces into linked Markdown wikis (`openwiki/`) with versioned source evidence, grounded Claims (`openwiki/.claims/`), and interactive dependency graph visualization.

---

## 1. Just-in-Time Architectural Retrieval (Zero-Token Bloat)

Do **NOT** preload or scan entire wikis at session start. Use OpenWiki retrieval strictly just-in-time when concrete questions arise:

- **`openwiki_search {query, root?}`**: Compact, ranked search results across the repository or active workspace. Identifies supplying wiki, page, and section anchors.
- **`openwiki_read {wiki, page, section?}`**: Retrieves the full, verbatim markdown section selected from search. Read only the necessary sections and stop once grounded.
- **`openwiki_list_workspaces`** & **`openwiki_list_wikis`**: Discover available workspaces and member repositories when multiple projects are linked.

---

## 2. Living Wiki Generation & Resumable Updates

OpenWiki tracks claims back to source evidence and Git commits so updates focus strictly on what changed:

1. **Initialization (`openwiki --init`):**
   - Researches repository source, configurations, and tests.
   - Respects user-authored brief at `openwiki/INSTRUCTIONS.md`.
   - Generates structured, linked pages in `openwiki/` with verifiable claims in `openwiki/.claims/`.
2. **Resumable Maintenance (`openwiki --update`):**
   - Compares Git diff since last successful run against evidence of existing claims.
   - Updates only modified pages; clean files skip model calls entirely.
   - Durable queue (`internal state queue`) survives interruptions and resumes cleanly.
3. **Agent MCP Lifecycle:**
   - Host coding agents (OpenCode, Antigravity, Paseo) execute:
     `openwiki_begin` → `openwiki_submit_plan` → `openwiki_next_page` → `openwiki_submit_page` → `openwiki_finish`.

---

## 3. Multi-Repository Workspaces (`openwiki link`)

Link distributed services (e.g. `<hub-repo>` + `<ha-repo>` + `<sso-repo>` + `<bot-repo>`) into a unified knowledge workspace:

```bash
# From workspace directory:
openwiki link
```

- **Set active search workspace:**

  ```bash
  openwiki workspace use <workspace-name>
  openwiki workspace current
  openwiki workspace clear
  ```

- **Workspace Search Scope:** When a repository belongs to a workspace, `openwiki_search` queries across all member wikis simultaneously, allowing agents to understand cross-service API boundaries and dependencies.

---

## 4. Graph Visualization & Documentation Export

Turn any repository wiki into an interactive visual graph:

```bash
# Start local visualizer (loopback 127.0.0.1:4321, no browser auto-launch):
openwiki visualize openwiki --port 4321 --no-open

# Export static standalone viewer for GitHub Pages / web dashboards:
openwiki visualize openwiki --export docs/openwiki-visualizer
```

The static export contains `index.html`, `client.js`, `styles.css`, and `graph.json`, ready to be served or embedded in web dashboards.

---

## 5. Execution Environment & Routing

- **Paseo / OpenCode Agents:** OpenWiki CLI is installed globally in `<coding-agent-container>` container. OpenCode mounts OpenWiki as a local stdio MCP server (`openwiki mcp`). Agents invoke search, read, and lifecycle tools natively.
- **Hermes Delegation:** Main Hermes delegates repository architectural queries to `code-architect`. `code-architect` consults OpenWiki (`openwiki_search`, `openwiki_read`) before delegating coding tasks to Paseo.
- **Autonomous Review Gate:** When Paseo agents finish implementing architectural changes or API routes, they run `openwiki --update` in `/workspace/<repo>` before opening PRs.
