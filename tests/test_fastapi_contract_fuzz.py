"""Unit tests for scripts/test_fastapi_contract_fuzz.py."""

from __future__ import annotations

import importlib.util
from pathlib import Path

from fastapi import APIRouter, Depends, FastAPI, Header, HTTPException
from pydantic import BaseModel

_SCRIPT_PATH = (
    Path(__file__).resolve().parent.parent / "scripts" / "test_fastapi_contract_fuzz.py"
)
_SPEC = importlib.util.spec_from_file_location(
    "faserf_fastapi_contract_fuzz", _SCRIPT_PATH
)
assert _SPEC is not None and _SPEC.loader is not None
fuzz = importlib.util.module_from_spec(_SPEC)
_SPEC.loader.exec_module(fuzz)


class ItemIn(BaseModel):
    name: str
    count: int = 1
    email: str = "a@example.com"


def _require_auth(authorization: str | None = Header(default=None)) -> str:
    if authorization != "Bearer secret":
        raise HTTPException(status_code=401, detail="Unauthorized")
    return "ok"


def _make_sample_app(
    *, leak_open_api: bool = False, crash_type_error: bool = False
) -> FastAPI:
    app = FastAPI()
    router = APIRouter(prefix="/api/v1")

    @router.get("/health")
    def health() -> dict[str, str]:
        return {"status": "ok"}

    @router.get("/items/{item_id}")
    def get_item(item_id: int, _auth: str = Depends(_require_auth)) -> dict[str, int]:
        return {"id": item_id}

    @router.post("/items")
    def create_item(
        body: ItemIn, _auth: str = Depends(_require_auth)
    ) -> dict[str, object]:
        if crash_type_error:
            return {"bad": 1 + "oops"}  # type: ignore[operator]
        return {"name": body.name, "count": body.count}

    if leak_open_api:

        @router.get("/leaked")
        def leaked() -> dict[str, str]:
            return {"secret": "exposed"}

    app.include_router(router)
    return app


def test_enumerates_routes_and_passes_clean_app() -> None:
    app = _make_sample_app()
    routes = fuzz.enumerate_api_routes(app)
    assert ("GET", "/api/v1/health") in routes
    assert ("GET", "/api/v1/items/{item_id}") in routes
    assert ("POST", "/api/v1/items") in routes

    res = fuzz.run_contract_fuzz(
        app,
        public_allowlist=("/api/v1/health",),
        auth_headers={"Authorization": "Bearer secret"},
    )
    assert res["checked_auth"] == 2
    assert res["checked_fuzz"] == 3
    assert res["auth_failures"] == []
    assert res["fuzz_failures"] == []


def test_detects_unauthenticated_api_route() -> None:
    app = _make_sample_app(leak_open_api=True)
    res = fuzz.run_contract_fuzz(
        app,
        public_allowlist=("/api/v1/health",),
        check_fuzz=False,
    )
    assert any("/api/v1/leaked" in msg for msg in res["auth_failures"])


def test_detects_unhandled_type_error_on_fuzz() -> None:
    app = _make_sample_app(crash_type_error=True)
    res = fuzz.run_contract_fuzz(
        app,
        public_allowlist=("/api/v1/health",),
        auth_headers={"Authorization": "Bearer secret"},
    )
    assert res["auth_failures"] == []
    assert any("POST /api/v1/items" in msg for msg in res["fuzz_failures"])


def test_mock_schema_builder_handles_refs_enums_and_arrays() -> None:
    openapi = {
        "components": {
            "schemas": {
                "Child": {
                    "type": "object",
                    "properties": {
                        "email": {"type": "string", "format": "email"},
                        "mode": {"type": "string", "enum": ["fast", "deep"]},
                    },
                }
            }
        }
    }
    schema = {
        "type": "object",
        "properties": {
            "items": {"type": "array", "items": {"$ref": "#/components/schemas/Child"}},
            "count": {"type": "integer", "minimum": 3},
        },
    }
    mock = fuzz.build_mock_from_schema(schema, openapi)
    assert mock == {
        "items": [{"email": "fuzz@example.com", "mode": "fast"}],
        "count": 3,
    }


def test_cli_loads_app_from_module_attr(tmp_path: Path) -> None:
    mod = tmp_path / "mini_api.py"
    mod.write_text(
        "from fastapi import FastAPI, Header, HTTPException, Depends\n"
        "app = FastAPI()\n"
        "def auth(authorization: str | None = Header(default=None)):\n"
        "    if authorization != 'Bearer tok':\n"
        "        raise HTTPException(status_code=401)\n"
        "@app.get('/api/health')\n"
        "def health():\n"
        "    return {'ok': True}\n"
        "@app.get('/api/secret')\n"
        "def secret(_=Depends(auth)):\n"
        "    return {'ok': True}\n",
        encoding="utf-8",
    )
    rc = fuzz.main(
        [
            "--app",
            "mini_api:app",
            "--repo-root",
            str(tmp_path),
            "--auth-token",
            "tok",
        ]
    )
    assert rc == 0
