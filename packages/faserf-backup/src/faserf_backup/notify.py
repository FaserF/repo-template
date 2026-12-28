"""Optional webhook / ntfy alerting for backup failures."""

from __future__ import annotations

import json
import urllib.error
import urllib.request

from faserf_backup.config import NotifyConfig


def send_alert(cfg: NotifyConfig, title: str, message: str, *, level: str = "error") -> bool:
    """Send an alert to configured ntfy or JSON webhook endpoint."""
    if not cfg.enabled:
        return False
    sent = False
    if cfg.ntfy_url:
        headers = {"Title": title, "Priority": "high" if level == "error" else "default"}
        if cfg.ntfy_token:
            headers["Authorization"] = f"Bearer {cfg.ntfy_token}"
        req = urllib.request.Request(cfg.ntfy_url, data=message.encode("utf-8"), method="POST", headers=headers)
        try:
            with urllib.request.urlopen(req, timeout=15):
                sent = True
        except urllib.error.URLError:
            sent = False
    if cfg.webhook_url:
        payload = json.dumps({"title": title, "message": message, "level": level}).encode("utf-8")
        req = urllib.request.Request(
            cfg.webhook_url,
            data=payload,
            method="POST",
            headers={"Content-Type": "application/json"},
        )
        try:
            with urllib.request.urlopen(req, timeout=15):
                sent = True
        except urllib.error.URLError:
            sent = sent or False
    return sent
