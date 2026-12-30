"""OmniRoute HTTP client, health probing, retry/fallback, and soft-fail helpers."""

from __future__ import annotations

import json
import os
import random
import re
import time
import urllib.error
import urllib.request
from collections.abc import Callable
from typing import Any

__version__ = "12.6.10"

DEFAULT_OMNIROUTE_MODELS = "auto/coding,auto/smart,auto"
OMNIROUTE_USER_AGENT = (
    "faserf-fleet-ci/7.0.0 (+https://github.com/FaserF/repo-template)"
)


class OmniRouteUnavailableError(RuntimeError):
    """Provider/infra failure (auth, edge block, rate limit, 5xx, timeout): soft-fail, not a logic bug."""

    def __init__(
        self,
        kind: str,
        detail: str,
        *,
        status: int = 0,
        models: list[str] | None = None,
    ) -> None:
        self.kind, self.detail, self.status, self.models = (
            kind,
            detail,
            status,
            list(models or []),
        )
        tried = f" (models tried: {', '.join(self.models)})" if self.models else ""
        super().__init__(f"{kind}: {detail}{tried}")


def omniroute_models(primary: str = "") -> list[str]:
    """Ordered, de-duplicated model fallback list: primary, then env OMNIROUTE_MODELS."""
    extra = (os.environ.get("OMNIROUTE_MODELS") or DEFAULT_OMNIROUTE_MODELS).split(",")
    return list(dict.fromkeys(m.strip() for m in [primary, *extra] if m and m.strip()))


def omniroute_headers(api_key: str) -> dict[str, str]:
    """Explicit headers: Cloudflare BIC (error 1010) blocks default Python-urllib UA."""
    headers = {
        "Authorization": f"Bearer {api_key}",
        "Content-Type": "application/json",
        "Accept": "application/json",
        "User-Agent": os.environ.get("OMNIROUTE_USER_AGENT") or OMNIROUTE_USER_AGENT,
    }
    for env_key, hdr_key in (
        ("GITHUB_REPOSITORY", "X-FaserF-Repo"),
        ("GITHUB_WORKFLOW", "X-FaserF-Workflow"),
        ("GITHUB_RUN_ID", "X-FaserF-Run-Id"),
    ):
        val = os.environ.get(env_key, "").strip()
        if val:
            headers[hdr_key] = val[:120]
    return headers


def describe_http_error(exc: urllib.error.HTTPError) -> str:
    """Summarise an HTTPError, flagging Cloudflare edge blocks explicitly."""
    try:
        body = exc.read().decode("utf-8", errors="replace") if exc.fp else ""
    except (OSError, ValueError):
        body = ""
    hint = ""
    low = body.lower()
    if "error code: 1010" in low or ("1010" in low and "cloudflare" in low):
        hint = " [Cloudflare edge block, error 1010: browser-integrity check rejected the client User-Agent]"
    elif "cloudflare" in low or "<html" in low:
        hint = " [Cloudflare/edge HTML response, request did not reach OmniRoute]"
    snippet = re.sub(r"\s+", " ", re.sub(r"<[^>]+>", " ", body)).strip()[:200]
    return f"HTTP {exc.code} {exc.reason}{hint}" + (f": {snippet}" if snippet else "")


def probe_omniroute(base_url: str, api_key: str, timeout: int = 5) -> None:
    """Fast /models health probe to fail quickly on Cloudflare/auth/5xx outages."""
    if not base_url or not api_key:
        raise OmniRouteUnavailableError(
            "missing-credentials", "OMNIROUTE_BASE_URL or OMNIROUTE_API_KEY is empty"
        )
    req = urllib.request.Request(
        f"{base_url.rstrip('/')}/models",
        headers=omniroute_headers(api_key),
        method="GET",
    )
    try:
        with urllib.request.urlopen(req, timeout=timeout):
            return
    except urllib.error.HTTPError as exc:
        if exc.code in (401, 403, 502, 503, 504):
            raise OmniRouteUnavailableError(
                "auth-or-edge-block" if exc.code in (401, 403) else "upstream-5xx",
                describe_http_error(exc),
                status=exc.code,
            ) from exc
        return
    except (urllib.error.URLError, TimeoutError, OSError) as exc:
        print(f"::warning::OmniRoute /models probe skipped on error: {exc}")


def soft_fail(title: str, detail: str) -> None:
    """Emit ::warning:: plus a job-summary block for neutral (exit 0) provider failures."""
    clean = detail.replace("\r", " ").replace("\n", " ")[:900]
    print(f"::warning title={title}::{clean}")
    summary_path = os.environ.get("GITHUB_STEP_SUMMARY")
    if summary_path:
        with open(summary_path, "a", encoding="utf-8") as fh:
            fh.write(
                f"### ⚠️ {title}\n\n{detail}\n\n_Provider/infra failure: job marked neutral (exit 0)._\n\n"
            )


def call_omniroute(
    base_url: str,
    api_key: str,
    model: str,
    messages: list[dict[str, Any]],
    tools: list[dict[str, Any]] | None = None,
    *,
    temperature: float = 0.1,
    max_tokens: int | None = None,
    response_format: dict[str, str] | None = None,
) -> dict[str, Any]:
    """Call OmniRoute chat completions with 429/5xx retry and OMNIROUTE_MODELS fallback.

    Raises OmniRouteUnavailableError for provider/infra failures (auth, edge block,
    unknown model, rate limit, 5xx, timeouts) after exhausting the fallback list.
    """
    if not base_url or not api_key:
        raise OmniRouteUnavailableError(
            "missing-credentials", "OMNIROUTE_BASE_URL or OMNIROUTE_API_KEY is empty"
        )
    url = f"{base_url.rstrip('/')}/chat/completions"
    candidates = omniroute_models(model)
    last_detail, last_kind, last_status = "no response", "unavailable", 0
    tried: list[str] = []
    for candidate_model in candidates:
        tried.append(candidate_model)
        for attempt in range(3):
            payload: dict[str, Any] = {
                "model": candidate_model,
                "messages": messages,
                "temperature": temperature,
            }
            if tools:
                payload["tools"] = tools
                payload["tool_choice"] = "auto"
            if max_tokens is not None:
                payload["max_tokens"] = max_tokens
            if response_format is not None:
                payload["response_format"] = response_format

            req = urllib.request.Request(
                url,
                data=json.dumps(payload).encode("utf-8"),
                headers=omniroute_headers(api_key),
                method="POST",
            )
            try:
                with urllib.request.urlopen(req, timeout=120) as resp:
                    raw = resp.read().decode("utf-8", errors="replace")
                    if not raw.strip():
                        last_kind, last_detail, last_status = (
                            "empty-response",
                            f"HTTP {resp.status} empty response body",
                            resp.status,
                        )
                        if attempt < 2:
                            time.sleep(2**attempt)
                        continue
                    try:
                        parsed = json.loads(raw)
                    except json.JSONDecodeError:
                        snippet = re.sub(
                            r"\s+", " ", re.sub(r"<[^>]+>", " ", raw)
                        ).strip()[:200]
                        last_kind, last_detail, last_status = (
                            "invalid-json",
                            f"HTTP {resp.status} non-JSON response: {snippet}",
                            resp.status,
                        )
                        if attempt < 2:
                            time.sleep(2**attempt)
                        continue
                    if not isinstance(parsed, dict):
                        last_kind, last_detail, last_status = (
                            "invalid-json",
                            f"HTTP {resp.status} unexpected JSON type: {type(parsed).__name__}",
                            resp.status,
                        )
                        break
                    return parsed
            except urllib.error.HTTPError as exc:
                last_detail, last_status = describe_http_error(exc), exc.code
                if exc.code in (401, 403):
                    last_kind = "auth-or-edge-block"
                    break
                if exc.code in (400, 404, 422):
                    last_kind = "model-unavailable"
                    break
                if exc.code < 500 and exc.code != 429:
                    raise
                last_kind = "rate-limited" if exc.code == 429 else "upstream-5xx"
                if attempt < 2:
                    retry_after = 0
                    if exc.code in (429, 502, 503, 504) and exc.headers:
                        try:
                            retry_after = int(
                                float(exc.headers.get("Retry-After", "0") or 0)
                            )
                        except ValueError:
                            retry_after = 0
                    base_delay = (
                        15 * (attempt + 1)
                        if exc.code == 429
                        else (
                            5 * (attempt + 1)
                            if exc.code in (502, 503, 504)
                            else 2**attempt
                        )
                    )
                    jitter = (
                        random.uniform(2.0, 8.0)
                        if exc.code in (429, 502, 503, 504)
                        else 0.0
                    )
                    time.sleep(min(max(retry_after, base_delay) + jitter, 60))
            except (urllib.error.URLError, TimeoutError, OSError) as exc:
                last_kind, last_detail, last_status = (
                    "network-timeout",
                    f"{type(exc).__name__}: {exc}",
                    0,
                )
                if attempt < 2:
                    time.sleep(2**attempt)
    raise OmniRouteUnavailableError(
        last_kind, last_detail, status=last_status, models=tried
    )


def fetch_failed_run_logs(
    repo: str,
    failed_run_id: str,
    token: str,
    *,
    run_cmd_fn: Callable[..., tuple[int, str, str]],
    gh_api_fn: Callable[..., Any],
    gh_api_text_fn: Callable[[str, str], str],
) -> str:
    """Fetch failed workflow run logs, falling back to Jobs API when --log-failed is empty."""
    if not failed_run_id:
        return ""
    cmd = ["gh", "run", "view", failed_run_id, "--log-failed"]
    if repo:
        cmd[4:4] = ["--repo", repo]
    code, out, _ = run_cmd_fn(cmd, timeout=60)
    if code == 0 and out.strip():
        return out[-5000:]
    if not repo or not token:
        return ""
    try:
        jobs_data = (
            gh_api_fn(f"repos/{repo}/actions/runs/{failed_run_id}/jobs", token) or {}
        )
        failed_jobs = [
            j for j in (jobs_data.get("jobs") or []) if j.get("conclusion") == "failure"
        ]
        snippets: list[str] = []
        for job in failed_jobs[:3]:
            job_name = job.get("name") or f"job-{job.get('id')}"
            failed_steps = [
                s.get("name")
                for s in (job.get("steps") or [])
                if s.get("conclusion") == "failure"
            ]
            header = f"Job: {job_name} (failed steps: {', '.join(failed_steps) or 'unknown'})"
            log_tail = ""
            if job.get("id"):
                try:
                    raw_log = gh_api_text_fn(
                        f"repos/{repo}/actions/jobs/{job['id']}/logs", token
                    )
                    lines = raw_log.splitlines()
                    important = [
                        ln
                        for ln in lines
                        if any(
                            k in ln.lower()
                            for k in (
                                "##[error]",
                                "##[warning]",
                                "error ",
                                "warning:",
                                "failed",
                                "exit code",
                            )
                        )
                    ]
                    chosen = important[-25:] if important else lines[-40:]
                    log_tail = "\n".join(chosen)[-2000:]
                except (urllib.error.URLError, OSError):
                    log_tail = "(unable to fetch job log)"
            snippets.append(f"{header}\n{log_tail}".strip())
        return "\n\n".join(snippets)[-5000:]
    except (urllib.error.URLError, json.JSONDecodeError, OSError):
        return ""


def fetch_unresolved_threads(
    repo: str,
    pr_num: int,
    token: str,
    *,
    gh_api_fn: Callable[..., Any],
) -> list[str]:
    """Fetch unresolved PR review threads via GitHub GraphQL API."""
    if not token or not repo or pr_num <= 0 or "/" not in repo:
        return []
    owner, name = repo.split("/", 1)
    query = """
    query($owner: String!, $name: String!, $pr: Int!) {
      repository(owner: $owner, name: $name) {
        pullRequest(number: $pr) {
          reviewThreads(first: 30) {
            nodes {
              isResolved
              path
              line
              comments(first: 1) {
                nodes { author { login } body }
              }
            }
          }
        }
      }
    }
    """
    try:
        res = gh_api_fn(
            "graphql",
            token,
            method="POST",
            body={
                "query": query,
                "variables": {"owner": owner, "name": name, "pr": pr_num},
            },
        )
        nodes = (res or {}).get("data", {}).get("repository", {}).get(
            "pullRequest", {}
        ).get("reviewThreads", {}).get("nodes") or []
        out = []
        for n in nodes:
            if n.get("isResolved"):
                continue
            c0 = (n.get("comments", {}).get("nodes") or [{}])[0]
            author = (c0.get("author") or {}).get("login") or "reviewer"
            body = str(c0.get("body") or "").strip()[:300]
            out.append(f"- [{author}] {n.get('path')}:{n.get('line')} {body}")
        return out[:15]
    except (urllib.error.URLError, json.JSONDecodeError, OSError):
        return []
