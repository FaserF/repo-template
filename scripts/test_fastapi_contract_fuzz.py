#!/usr/bin/env python3
"""Universal FastAPI RBAC & Contract Fuzz Verifier.

Generalized from CUSM backend_test_suite_service.py + test_rbac_compliance.py:
  1. Loads `--app module:attr` (a FastAPI application instance).
  2. Enumerates all registered FastAPI APIRoutes (including nested routers).
  3. Verifies non-public `/api/*` routes reject unauthenticated calls (401/403).
  4. Sends OpenAPI/Pydantic-generated mock payloads via TestClient asserting
     zero HTTP 500s and zero unhandled TypeError / AttributeError / NameError.
"""

from __future__ import annotations

import argparse
import importlib
import json
import re
import sys
from pathlib import Path
from typing import Any

__version__ = "12.6.10"

DEFAULT_PUBLIC_ALLOWLIST = (
    "/api/health",
    "/api/v1/health",
    "/api/ready",
    "/api/v1/ready",
    "/api/live",
    "/api/auth/login",
    "/api/v1/auth/login",
    "/health",
    "/ready",
    "/openapi.json",
    "/docs",
    "/redoc",
)

FATAL_EXC_TYPES = (TypeError, AttributeError, NameError)
FATAL_EXC_NAMES = tuple(cls.__name__ for cls in FATAL_EXC_TYPES)
PATH_PARAM_RE = re.compile(r"\{([^}:]+)(?::[^}]+)?\}")


def load_fastapi_app(spec: str, repo_root: Path | None = None) -> Any:
    """Import and return a FastAPI app from a 'module:attr' specification."""
    if ":" not in spec:
        raise ValueError(f"Expected 'module:attr' for --app, got {spec!r}")
    mod_name, attr_path = spec.split(":", 1)
    if repo_root is not None:
        root_str = str(repo_root.resolve())
        if root_str not in sys.path:
            sys.path.insert(0, root_str)
    module = importlib.import_module(mod_name)
    obj: Any = module
    for part in attr_path.split("."):
        obj = getattr(obj, part)
    return obj


def _is_public_path(path: str, allowlist: tuple[str, ...]) -> bool:
    norm = path.rstrip("/") or "/"
    for entry in allowlist:
        allowed = entry.rstrip("/") or "/"
        if norm == allowed or norm.startswith(allowed + "/"):
            return True
    return False


def _fill_path_params(path: str) -> str:
    def _repl(match: re.Match[str]) -> str:
        name = match.group(1).lower()
        if "uuid" in name:
            return "00000000-0000-0000-0000-000000000001"
        if "email" in name or "upn" in name:
            return "fuzz@example.com"
        if "id" in name or "num" in name or "count" in name or "index" in name:
            return "1"
        return "mock_value"

    return PATH_PARAM_RE.sub(_repl, path)


def enumerate_api_routes(
    app: Any,
    *,
    exclude_substrings: tuple[str, ...] = (),
) -> list[tuple[str, str]]:
    """Recursively enumerate (METHOD, path) tuples for all APIRoutes."""
    from fastapi.routing import APIRoute

    seen: set[tuple[str, str]] = set()
    routes_out: list[tuple[str, str]] = []

    def _walk(routes: list[Any], prefix: str = "") -> None:
        for route in routes:
            if isinstance(route, APIRoute):
                full_path = prefix + route.path
                if any(s in full_path for s in exclude_substrings):
                    continue
                for method in sorted(route.methods or ()):
                    if method in {"HEAD", "OPTIONS"}:
                        continue
                    key = (method.upper(), full_path)
                    if key not in seen:
                        seen.add(key)
                        routes_out.append(key)
            elif type(route).__name__ == "_IncludedRouter":
                inc_ctx = getattr(route, "include_context", None)
                inc_prefix = str(getattr(inc_ctx, "prefix", "") or "")
                orig = getattr(route, "original_router", None)
                orig_routes = getattr(orig, "routes", None)
                if isinstance(orig_routes, list):
                    _walk(orig_routes, prefix + inc_prefix)
            elif hasattr(route, "routes") and isinstance(route.routes, list):
                _walk(route.routes, prefix + str(getattr(route, "path", "") or ""))

    _walk(list(getattr(app, "routes", [])))
    return routes_out


def _resolve_ref(ref: str, openapi: dict[str, Any]) -> dict[str, Any]:
    if not ref.startswith("#/"):
        return {}
    node: Any = openapi
    for part in ref[2:].split("/"):
        if not isinstance(node, dict):
            return {}
        node = node.get(part)
    return node if isinstance(node, dict) else {}


def build_mock_from_schema(
    schema: dict[str, Any] | None,
    openapi: dict[str, Any],
    *,
    depth: int = 0,
    field_name: str = "",
) -> Any:
    """Build a valid minimal mock JSON value from an OpenAPI schema dict."""
    if not schema or depth > 5:
        return {}
    if "$ref" in schema:
        return build_mock_from_schema(
            _resolve_ref(str(schema["$ref"]), openapi),
            openapi,
            depth=depth + 1,
            field_name=field_name,
        )
    if "example" in schema:
        return schema["example"]
    if "default" in schema and schema["default"] is not None:
        return schema["default"]
    if "enum" in schema and isinstance(schema["enum"], list) and schema["enum"]:
        return schema["enum"][0]
    for combo in ("anyOf", "oneOf"):
        opts = schema.get(combo)
        if isinstance(opts, list) and opts:
            non_null = [
                o for o in opts if isinstance(o, dict) and o.get("type") != "null"
            ]
            target = non_null[0] if non_null else opts[0]
            return build_mock_from_schema(
                target, openapi, depth=depth + 1, field_name=field_name
            )
    if "allOf" in schema and isinstance(schema["allOf"], list):
        merged: dict[str, Any] = {}
        for part in schema["allOf"]:
            val = build_mock_from_schema(
                part, openapi, depth=depth + 1, field_name=field_name
            )
            if isinstance(val, dict):
                merged.update(val)
        return merged

    stype = schema.get("type")
    if stype == "string":
        fmt = str(schema.get("format") or "").lower()
        name = field_name.lower()
        if fmt == "email" or "email" in name:
            return "fuzz@example.com"
        if fmt == "uuid" or "uuid" in name:
            return "00000000-0000-0000-0000-000000000001"
        if fmt == "date-time":
            return "2026-06-01T12:00:00Z"
        if fmt == "date":
            return "2026-06-01"
        if fmt in {"uri", "url"}:
            return "https://example.com"
        min_len = int(schema.get("minLength") or 1)
        base = f"mock_{field_name}" if field_name else "mock_str"
        return base if len(base) >= min_len else base + ("x" * (min_len - len(base)))
    if stype == "integer":
        return int(schema.get("minimum", 1))
    if stype == "number":
        return float(schema.get("minimum", 1.0))
    if stype == "boolean":
        return True
    if stype == "array":
        items = schema.get("items")
        if isinstance(items, dict):
            return [
                build_mock_from_schema(
                    items, openapi, depth=depth + 1, field_name=field_name
                )
            ]
        return []
    if stype == "object" or "properties" in schema:
        props = schema.get("properties")
        if not isinstance(props, dict):
            return {}
        return {
            key: build_mock_from_schema(
                prop_schema, openapi, depth=depth + 1, field_name=key
            )
            for key, prop_schema in props.items()
            if isinstance(prop_schema, dict)
        }
    return None


def _build_request_payload(
    openapi: dict[str, Any], method: str, path: str
) -> dict[str, Any] | list[Any] | None:
    op = ((openapi.get("paths") or {}).get(path) or {}).get(method.lower())
    if not isinstance(op, dict):
        return {} if method in {"POST", "PUT", "PATCH"} else None
    req_body = op.get("requestBody")
    if not isinstance(req_body, dict):
        return {} if method in {"POST", "PUT", "PATCH"} else None
    json_content = (req_body.get("content") or {}).get("application/json")
    if not isinstance(json_content, dict):
        return {} if method in {"POST", "PUT", "PATCH"} else None
    schema = json_content.get("schema")
    if not isinstance(schema, dict):
        return {}
    val = build_mock_from_schema(schema, openapi)
    return val if isinstance(val, (dict, list)) else {}


def _detect_fatal_error(
    exc: Exception | None, status_code: int, body: str
) -> str | None:
    if isinstance(exc, FATAL_EXC_TYPES):
        return f"Unhandled {type(exc).__name__}: {exc}"
    if status_code >= 500:
        for name in FATAL_EXC_NAMES:
            if name in body:
                return f"HTTP {status_code} referencing {name}"
        return f"HTTP {status_code}"
    return None


def run_contract_fuzz(
    app: Any,
    *,
    public_allowlist: tuple[str, ...] = DEFAULT_PUBLIC_ALLOWLIST,
    exclude_substrings: tuple[str, ...] = (),
    auth_headers: dict[str, str] | None = None,
    check_auth: bool = True,
    check_fuzz: bool = True,
) -> dict[str, Any]:
    """Run unauthenticated denial checks and OpenAPI payload fuzzing."""
    from fastapi.testclient import TestClient

    routes = enumerate_api_routes(app, exclude_substrings=exclude_substrings)
    openapi = app.openapi() if check_fuzz else {}
    auth_failures: list[str] = []
    fuzz_failures: list[str] = []
    checked_auth = 0
    checked_fuzz = 0

    with TestClient(app, raise_server_exceptions=False) as client:
        for method, route_path in routes:
            test_path = _fill_path_params(route_path)
            if (
                check_auth
                and route_path.startswith("/api/")
                and not _is_public_path(route_path, public_allowlist)
            ):
                checked_auth += 1
                resp = client.request(
                    method,
                    test_path,
                    json={} if method in {"POST", "PUT", "PATCH"} else None,
                )
                if resp.status_code not in {401, 403}:
                    auth_failures.append(
                        f"{method} {route_path} -> HTTP {resp.status_code} (expected 401/403)"
                    )

            if check_fuzz:
                checked_fuzz += 1
                payload = (
                    _build_request_payload(openapi, method, route_path)
                    if method in {"POST", "PUT", "PATCH"}
                    else None
                )
                captured_exc: Exception | None = None
                try:
                    resp = client.request(
                        method,
                        test_path,
                        headers=auth_headers or {},
                        json=payload,
                    )
                    status_code = resp.status_code
                    body_text = resp.text[:600]
                except Exception as exc:  # noqa: BLE001
                    captured_exc = exc
                    status_code = 500
                    body_text = str(exc)

                reason = _detect_fatal_error(captured_exc, status_code, body_text)
                if reason:
                    fuzz_failures.append(f"{method} {route_path} -> {reason}")

    return {
        "routes_total": len(routes),
        "checked_auth": checked_auth,
        "checked_fuzz": checked_fuzz,
        "auth_failures": auth_failures,
        "fuzz_failures": fuzz_failures,
    }


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(
        description="FastAPI auth-gate & OpenAPI contract fuzz verifier."
    )
    parser.add_argument("--app", required=True, help="FastAPI app spec (module:attr)")
    parser.add_argument("--repo-root", default=".", help="Path added to sys.path")
    parser.add_argument(
        "--public-allowlist",
        default=",".join(DEFAULT_PUBLIC_ALLOWLIST),
        help="Comma-separated public /api/* paths/prefixes",
    )
    parser.add_argument(
        "--exclude-paths",
        default="",
        help="Comma-separated route substrings to skip",
    )
    parser.add_argument("--auth-token", default="", help="Optional Bearer token")
    parser.add_argument(
        "--auth-headers-json", default="", help="Optional JSON object of auth headers"
    )
    parser.add_argument("--skip-auth-check", action="store_true")
    parser.add_argument("--skip-fuzz", action="store_true")
    parser.add_argument("--json", action="store_true", help="Print JSON summary")
    args = parser.parse_args(argv)

    allowlist = tuple(p.strip() for p in args.public_allowlist.split(",") if p.strip())
    excludes = tuple(p.strip() for p in args.exclude_paths.split(",") if p.strip())
    headers: dict[str, str] = {}
    if args.auth_headers_json:
        parsed = json.loads(args.auth_headers_json)
        if isinstance(parsed, dict):
            headers.update({str(k): str(v) for k, v in parsed.items()})
    if args.auth_token:
        headers.setdefault("Authorization", f"Bearer {args.auth_token}")

    app = load_fastapi_app(args.app, Path(args.repo_root))
    result = run_contract_fuzz(
        app,
        public_allowlist=allowlist,
        exclude_substrings=excludes,
        auth_headers=headers or None,
        check_auth=not args.skip_auth_check,
        check_fuzz=not args.skip_fuzz,
    )

    if args.json:
        print(json.dumps(result, indent=2))
    failures = result["auth_failures"] + result["fuzz_failures"]
    if failures:
        print(
            f"❌ FastAPI Contract Fuzz FAIL ({len(result['auth_failures'])} auth, "
            f"{len(result['fuzz_failures'])} fuzz issue(s)):"
        )
        for msg in failures:
            print(f"  - {msg}")
        return 1
    print(
        f"✅ FastAPI Contract Fuzz PASS "
        f"(routes={result['routes_total']}, auth={result['checked_auth']}, fuzz={result['checked_fuzz']})"
    )
    return 0


if __name__ == "__main__":
    sys.exit(main())
