---
name: gitnexus-code-intelligence
description: Graph-based codebase intelligence, symbol impact analysis, call-graph tracing, and safe multi-file refactoring via GitNexus MCP. Use before modifying shared functions, classes, or APIs.
---

# GitNexus Code Intelligence & Impact Analysis

## 1. Core Principles

- Never guess callers or dependencies with blind text search alone when modifying core symbols.
- Use GitNexus MCP tools (`query`, `context`, `impact`, `trace`, `detect_changes`, `shape_check`, `rename`) for zero-hallucination code navigation.

## 2. Standard Workflow Before Editing

1. **Locate & Understand Context:** Run `context` or `query` on the target symbol/module to inspect its definition and immediate relationships.
2. **Blast-Radius & Impact Check:** Before changing a function signature, class interface, or route, run `impact` or `api_impact` to identify every downstream caller and test.
3. **Execution Tracing:** For complex bugs, use `trace` or `pdg_query` (Program Dependence Graph) to trace data flow from entrypoint to sink.
4. **Pre-Commit Verification:** Run `detect_changes` to verify the exact structural diff before committing.
