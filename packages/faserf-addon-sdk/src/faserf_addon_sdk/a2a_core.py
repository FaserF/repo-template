"""Standard Google Agent2Agent (A2A) protocol AgentCard and JSON-RPC 2.0 core."""

from __future__ import annotations

import inspect
import logging
import uuid
from collections import OrderedDict
from collections.abc import Awaitable, Callable, Mapping
from typing import Any

from faserf_update_core.mcp_core import redact_secrets

_LOGGER = logging.getLogger(__name__)

A2A_PROTOCOL_VERSION = "0.2"
JSONRPC_VERSION = "2.0"

SUPPORTED_A2A_METHODS: tuple[str, ...] = (
    "agent/authenticatedExtendedCard",
    "agents/status",
    "agents/discover",
    "a2a_list",
    "sessions/list",
    "message/send",
    "tasks/send",
    "tasks/get",
    "tasks/cancel",
    "a2a_orchestrate",
)

A2AHandler = Callable[[dict[str, Any], dict[str, Any]], Any | Awaitable[Any]]


def build_agent_card(
    *,
    name: str,
    description: str,
    url: str,
    version: str,
    node_id: str,
    capabilities: list[str],
    skills: list[dict[str, Any]],
    metadata: dict[str, Any] | None = None,
    default_input_modes: list[str] | None = None,
    default_output_modes: list[str] | None = None,
) -> dict[str, Any]:
    """Build a valid A2A AgentCard JSON dictionary."""
    merged_meta: dict[str, Any] = {"node_id": node_id}
    if metadata:
        merged_meta.update(metadata)
    return {
        "name": name,
        "description": description,
        "url": url,
        "version": version,
        "protocolVersion": A2A_PROTOCOL_VERSION,
        "capabilities": list(capabilities),
        "defaultInputModes": list(
            default_input_modes
            if default_input_modes is not None
            else ["text/plain", "application/json"]
        ),
        "defaultOutputModes": list(
            default_output_modes
            if default_output_modes is not None
            else ["text/plain", "application/json"]
        ),
        "skills": [dict(skill) for skill in skills],
        "metadata": merged_meta,
    }


def _jsonrpc_result(req_id: Any, result: Any) -> dict[str, Any]:
    return {"jsonrpc": JSONRPC_VERSION, "id": req_id, "result": result}


def _jsonrpc_error(
    req_id: Any, code: int, message: str, data: Any = None
) -> dict[str, Any]:
    err: dict[str, Any] = {"code": code, "message": redact_secrets(message)}
    if data is not None:
        err["data"] = data
    return {"jsonrpc": JSONRPC_VERSION, "id": req_id, "error": err}


def _extract_task_id(params: dict[str, Any]) -> str:
    raw = params.get("id") or params.get("taskId") or params.get("task_id") or ""
    return str(raw).strip()


class A2ADispatcher:
    """Async JSON-RPC 2.0 dispatcher for Google Agent2Agent (A2A) methods."""

    def __init__(
        self,
        *,
        handlers: Mapping[str, A2AHandler] | None = None,
        agent_card: dict[str, Any] | None = None,
        max_tasks: int = 200,
    ) -> None:
        self._handlers: dict[str, A2AHandler] = dict(handlers or {})
        self._agent_card: dict[str, Any] | None = (
            dict(agent_card) if agent_card is not None else None
        )
        self._max_tasks = max(1, max_tasks)
        self._tasks: OrderedDict[str, dict[str, Any]] = OrderedDict()

    def register_handler(self, method: str, handler: A2AHandler) -> None:
        """Register or override an async/sync handler for an A2A method."""
        self._handlers[method] = handler

    def store_task(
        self, task: dict[str, Any], task_id: str | None = None
    ) -> dict[str, Any]:
        """Store a task record in the bounded LRU-like FIFO task store."""
        tid = str(task_id or task.get("id") or uuid.uuid4().hex).strip()
        record = dict(task)
        record.setdefault("id", tid)
        if tid in self._tasks:
            self._tasks.move_to_end(tid)
        self._tasks[tid] = record
        while len(self._tasks) > self._max_tasks:
            self._tasks.popitem(last=False)
        return dict(record)

    def get_task(self, task_id: str) -> dict[str, Any] | None:
        """Return a shallow copy of a stored task if present."""
        task = self._tasks.get(task_id)
        return dict(task) if task is not None else None

    def cancel_task(self, task_id: str) -> dict[str, Any] | None:
        """Mark a stored task as canceled and return the updated record."""
        task = self._tasks.get(task_id)
        if task is None:
            return None
        status = task.get("status")
        if isinstance(status, dict):
            updated_status = dict(status)
            updated_status["state"] = "canceled"
        else:
            updated_status = {"state": "canceled"}
        task["status"] = updated_status
        return dict(task)

    def _task_count(self) -> int:
        return len(self._tasks)

    async def dispatch(
        self,
        body: dict[str, Any],
        *,
        context: dict[str, Any] | None = None,
    ) -> dict[str, Any]:
        """Validate and dispatch a single A2A JSON-RPC 2.0 request payload."""
        if not isinstance(body, dict):
            return _jsonrpc_error(None, -32600, "Invalid Request: expected JSON object")

        req_id = body.get("id")
        if body.get("jsonrpc") != JSONRPC_VERSION:
            return _jsonrpc_error(
                req_id, -32600, "Invalid Request: jsonrpc must be '2.0'"
            )

        method = body.get("method")
        if not isinstance(method, str) or not method.strip():
            return _jsonrpc_error(
                req_id, -32600, "Invalid Request: missing or invalid method"
            )
        method = method.strip()

        raw_params = body.get("params")
        if raw_params is None:
            params: dict[str, Any] = {}
        elif isinstance(raw_params, dict):
            params = raw_params
        else:
            return _jsonrpc_error(req_id, -32602, "Invalid params: expected object")

        if method not in SUPPORTED_A2A_METHODS and method not in self._handlers:
            return _jsonrpc_error(req_id, -32601, f"Method not found: {method}")

        ctx = dict(context or {})
        try:
            result = await self._execute_method(method, params, ctx)
        except ValueError as exc:
            return _jsonrpc_error(req_id, -32602, f"Invalid params: {exc}")
        except LookupError as exc:
            return _jsonrpc_error(req_id, -32602, str(exc))
        except Exception as exc:
            _LOGGER.warning("A2A handler error for %s: %s", method, exc)
            return _jsonrpc_error(req_id, -32603, f"Internal error: {exc}")
        return _jsonrpc_result(req_id, result)

    async def _execute_method(
        self,
        method: str,
        params: dict[str, Any],
        ctx: dict[str, Any],
    ) -> Any:
        handler = self._handlers.get(method)
        if handler is not None:
            out = handler(params, ctx)
            result = await out if inspect.isawaitable(out) else out
            if method in ("message/send", "tasks/send") and isinstance(result, dict):
                tid = str(result.get("id") or _extract_task_id(params) or "").strip()
                if tid:
                    self.store_task(result, task_id=tid)
            elif method == "tasks/cancel":
                tid = _extract_task_id(params)
                if tid and isinstance(result, dict):
                    self.store_task(result, task_id=tid)
            return result

        if method == "agent/authenticatedExtendedCard":
            if self._agent_card is None:
                raise LookupError("Agent card is not configured")
            return dict(self._agent_card)

        if method in ("message/send", "tasks/send"):
            tid = _extract_task_id(params) or uuid.uuid4().hex
            task = {
                "id": tid,
                "status": {"state": "submitted"},
                "message": params.get("message"),
                "metadata": params.get("metadata") or {},
            }
            return self.store_task(task, task_id=tid)

        if method == "tasks/get":
            tid = _extract_task_id(params)
            if not tid:
                raise ValueError("missing task id")
            task = self.get_task(tid)
            if task is None:
                raise LookupError(f"Task not found: {tid}")
            return task

        if method == "tasks/cancel":
            tid = _extract_task_id(params)
            if not tid:
                raise ValueError("missing task id")
            task = self.cancel_task(tid)
            if task is None:
                raise LookupError(f"Task not found: {tid}")
            return task

        raise LookupError(f"No handler registered for method: {method}")


__all__ = [
    "A2A_PROTOCOL_VERSION",
    "JSONRPC_VERSION",
    "SUPPORTED_A2A_METHODS",
    "A2ADispatcher",
    "A2AHandler",
    "build_agent_card",
]
