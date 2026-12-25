---
name: python-quality
description: Python typing, formatting, and architecture standards.
disable-slash-command: true
---

# Python Quality & Modern Standards

Mandatory coding standards for Python codebases across backend services and Home Assistant components.

## 1. Modern Python & Typing Standards

- Target Python >= 3.12 (recommended: Python 3.14/3.15).
- Use built-in generics (`list[str]`, `dict[str, Any]`, `tuple[int, ...]`) rather than `typing.List`, `typing.Dict`.
- Use `|` union syntax (`str | None`) instead of `Optional[str]`.
- Strive for complete type annotations on all public functions, classes, and methods.

## 2. Error Handling & Exception Hygiene

- **Traceback Preservation:** NEVER use `raise e`. ALWAYS use `raise ... from e` or a naked `raise` to prevent stack trace loss.
- **No Silent Failures:** `except: pass` or `except Exception: pass` is strictly forbidden. Always log with context:

  ```python
  except Exception as exc:
      logger.warning("Failed processing entity %s: %s", entity_id, exc)
  ```

## 3. Async/Await Hygiene

- Never block the event loop with synchronous network I/O or blocking file operations.
- Use `httpx.AsyncClient` or `aiohttp.ClientSession` for HTTP calls.
- Use `asyncio.to_thread()` when wrapping unyielding third-party synchronous libraries.

## 4. File Size & Modularity

- Maximum file size: Strict limit of <= 600 lines (target: < 250 lines).
- When a module grows beyond 300 lines, extract cohesive submodules into subpackages.

## 5. Formatting & Linting Execution

Always run and ensure zero errors:

```bash
ruff check . --fix
ruff format .
```

## 6. Architecture & CodeRabbit Review Rules

- Always verify linter binaries before running: test for `.venv/bin/ruff` or use system `ruff` / `python3 -m ruff`. Never assume `.venv/bin/ruff` exists.
- In try-except blocks, always preserve exception chains (`raise ... from exc`).
- Avoid empty exception handlers (`except Exception: pass`). Always log context or handle gracefully.
- PR reviews by CodeRabbit must be audited: clean up unnecessary imports, avoid shadowing builtins, and maintain async hygiene. (`.venv/bin/ruff` or system `ruff`) before executing lint checks in virtual environments.
- Keep tool interfaces clean; avoid redundant introspection calls (`tool_describe`) on already registered schemas.
- Ensure API token scopes match target operations (avoid integration calls to branch-protection without admin permissions).
