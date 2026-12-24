---
name: playwright-e2e-verification
description: Antigravity-grade interactive browser testing, visual screenshot inspection, DOM/accessibility snapshot verification, and console/network debugging using Playwright MCP.
---

# Playwright Browser E2E & Visual Verification Skill

Use this skill whenever creating, modifying, or debugging web interfaces, dashboards, or HTTP endpoints to achieve full **Antigravity-grade browser verification**.

## 1. Available Browser Infrastructure

* **Playwright MCP Server:** `http://playwright-mcp:8931/mcp` (accessible directly via `playwright` MCP or through `mcphub` via `mcphub_discover_tools` / `mcphub_call_tool` with `server="playwright"`).
* **Capabilities:** Headless Chromium 1129 with `--image-responses allow` (returns real PNG/JPEG buffers directly into multimodal vision context `gemini-flash-latest` / `coding-cascade`).
* **Reachable Targets:**
  * Local container dev servers (e.g., `http://localhost:5173`, `http://paseo:6767`, `http://jarvis-hub:8090`)
  * Internal Docker network services (`jarvis-net`, `paseo-net`)
  * Public production endpoints (`https://app.example.com`, `https://code.example.com`, `https://komodo.example.com`)

## 2. Mandatory 5-Step Browser Verification Workflow

Whenever you touch frontend code (`web/`, HTML, CSS, TypeScript, API routes backing a UI):

1. **Navigate & Render (`browser_navigate` / `browser_wait_for`):**
   * Open the target URL and wait for network idle or key UI selectors to render.
2. **Structural DOM & Accessibility Check (`browser_snapshot`):**
   * Capture the accessibility tree first (fast, low-token) to verify interactive elements, buttons, inputs, and text states exist.
3. **Interactive User Flow (`browser_click`, `browser_type`, `browser_fill_form`, `browser_press_key`):**
   * Exercise the actual feature you built (click buttons, open modals, submit forms, toggle tabs).
4. **Zero-Error Runtime Gate (`browser_console_messages` & `browser_network_requests`):**
   * Inspect browser console logs for uncaught exceptions, React hydration errors, or failed `4xx`/`5xx` API calls. Fix any errors immediately.
5. **Visual Screenshot Inspection (`browser_take_screenshot` & `browser_resize`):**
   * Test both Desktop (`1280x800`) and Mobile/Mini-App (`390x844`) viewports using `browser_resize`.
   * Capture screenshots (`browser_take_screenshot`) and visually verify alignment, contrast, overflow, and responsive layout using multimodal vision.
