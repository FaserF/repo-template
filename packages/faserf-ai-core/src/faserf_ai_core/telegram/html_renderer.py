"""Telegram HTML renderer with Du-Form normalization and expandable blockquotes."""

from __future__ import annotations

import html
import re
from collections.abc import Sequence

_PROTECTED_RE = re.compile(
    r"(```[\s\S]*?```|`[^`\n]+`|https?://\S+)",
    re.MULTILINE,
)

_DU_REPLACEMENTS: tuple[tuple[re.Pattern[str], str], ...] = (
    (re.compile(r"\bBitte beachten Sie\b"), "Bitte beachte"),
    (re.compile(r"\bbitte beachten Sie\b"), "bitte beachte"),
    (re.compile(r"\bBitte prüfen Sie\b"), "Bitte prüfe"),
    (re.compile(r"\bbitte prüfen Sie\b"), "bitte prüfe"),
    (re.compile(r"\bKönnen Sie\b"), "Kannst du"),
    (re.compile(r"\bkönnen Sie\b"), "kannst du"),
    (re.compile(r"\bMöchten Sie\b"), "Möchtest du"),
    (re.compile(r"\bmöchten Sie\b"), "möchtest du"),
    (re.compile(r"\bWollen Sie\b"), "Willst du"),
    (re.compile(r"\bwollen Sie\b"), "willst du"),
    (re.compile(r"\bHaben Sie\b"), "Hast du"),
    (re.compile(r"\bhaben Sie\b"), "hast du"),
    (re.compile(r"\bSind Sie\b"), "Bist du"),
    (re.compile(r"\bsind Sie\b"), "bist du"),
    (re.compile(r"\bWenden Sie sich\b"), "Wende dich"),
    (re.compile(r"\bwenden Sie sich\b"), "wende dich"),
    (re.compile(r"\bGeben Sie\b"), "Gib"),
    (re.compile(r"\bgeben Sie\b"), "gib"),
    (re.compile(r"\bStarten Sie\b"), "Starte"),
    (re.compile(r"\bstarten Sie\b"), "starte"),
    (re.compile(r"\bÖffnen Sie\b"), "Öffne"),
    (re.compile(r"\böffnen Sie\b"), "öffne"),
    (re.compile(r"\bKlicken Sie\b"), "Klicke"),
    (re.compile(r"\bklicken Sie\b"), "klicke"),
    (re.compile(r"\bNutzen Sie\b"), "Nutze"),
    (re.compile(r"\bnutzen Sie\b"), "nutze"),
    (
        re.compile(
            r"\b(Für|für|Gegen|gegen|Ohne|ohne|Um|um|Durch|durch|An|an|Auf|auf|Über|über|Unter|unter)\s+Sie\b"
        ),
        r"\1 dich",
    ),
    (re.compile(r"\bIhnen\b"), "dir"),
    (re.compile(r"\bIhrer\b"), "deiner"),
    (re.compile(r"\bIhren\b"), "deinen"),
    (re.compile(r"\bIhrem\b"), "deinem"),
    (re.compile(r"\bIhres\b"), "deines"),
    (re.compile(r"\bIhre\b"), "deine"),
    (re.compile(r"\bIhr\b"), "dein"),
    (re.compile(r"\bSie\b"), "du"),
)

_EXPANDABLE_BLOCK_RE = re.compile(
    r"<blockquote\s+expandable>([\s\S]*?)</blockquote>", re.IGNORECASE
)
_FENCED_CODE_RE = re.compile(r"```([a-zA-Z0-9_+-]*)\n?([\s\S]*?)```")
_INLINE_CODE_RE = re.compile(r"`([^`\n]+)`")
_LINK_RE = re.compile(r"\[([^\]]+)\]\((https?://[^)\s]+)\)")
_BOLD_RE = re.compile(r"\*\*(.+?)\*\*|__(.+?)__")
_ITALIC_RE = re.compile(r"(?<!\*)\*([^*\n]+?)\*(?!\*)")
_HEADING_RE = re.compile(r"^#{1,6}\s+(.+)$", re.MULTILINE)


def enforce_du_form(text: str) -> str:
    """Rewrite formal German pronouns/imperatives to informal Du-Form outside code/URLs."""
    if not text:
        return text
    parts = _PROTECTED_RE.split(text)
    for idx in range(0, len(parts), 2):
        chunk = parts[idx]
        for pattern, replacement in _DU_REPLACEMENTS:
            chunk = pattern.sub(replacement, chunk)
        parts[idx] = chunk
    return "".join(parts)


def _convert_markdown_segment(segment: str) -> str:
    placeholders: dict[str, str] = {}

    def _stash(value: str) -> str:
        token = f"\x00PH{len(placeholders)}\x00"
        placeholders[token] = value
        return token

    def _replace_fenced(match: re.Match[str]) -> str:
        lang = match.group(1).strip()
        code = html.escape(match.group(2).rstrip("\n"))
        if lang:
            return _stash(
                f'<pre><code class="language-{html.escape(lang)}">{code}</code></pre>'
            )
        return _stash(f"<pre><code>{code}</code></pre>")

    def _replace_inline_code(match: re.Match[str]) -> str:
        return _stash(f"<code>{html.escape(match.group(1))}</code>")

    def _replace_link(match: re.Match[str]) -> str:
        label = html.escape(match.group(1))
        url = html.escape(match.group(2), quote=True)
        return _stash(f'<a href="{url}">{label}</a>')

    working = _FENCED_CODE_RE.sub(_replace_fenced, segment)
    working = _INLINE_CODE_RE.sub(_replace_inline_code, working)
    working = _LINK_RE.sub(_replace_link, working)
    working = html.escape(working)
    working = _HEADING_RE.sub(r"<b>\1</b>", working)
    working = _BOLD_RE.sub(lambda m: f"<b>{m.group(1) or m.group(2)}</b>", working)
    working = _ITALIC_RE.sub(r"<i>\1</i>", working)

    for token, value in placeholders.items():
        working = working.replace(token, value)
    return working


def markdown_to_telegram_html(text: str) -> str:
    """Convert Markdown to safe Telegram HTML preserving ``<blockquote expandable>``."""
    if not text:
        return ""
    blocks: dict[str, str] = {}

    def _stash_expandable(match: re.Match[str]) -> str:
        inner = _convert_markdown_segment(match.group(1).strip())
        token = f"\x00EX{len(blocks)}\x00"
        blocks[token] = f"<blockquote expandable>{inner}</blockquote>"
        return token

    prepared = _EXPANDABLE_BLOCK_RE.sub(_stash_expandable, text)
    rendered = _convert_markdown_segment(prepared)
    for token, value in blocks.items():
        rendered = rendered.replace(token, value)
    return rendered


def render_expandable_block(summary: str, details: str) -> str:
    """Render a Telegram expandable blockquote with summary header and escaped details."""
    clean_summary = html.escape(summary.strip())
    clean_details = html.escape(details.strip())
    if not clean_details:
        return f"<b>{clean_summary}</b>"
    return (
        f"<blockquote expandable><b>{clean_summary}</b>\n{clean_details}</blockquote>"
    )


def render_live_card(
    *,
    badge: str,
    title: str,
    lead: str,
    metrics: Sequence[tuple[str, str]] = (),
    expandable_details: str | None = None,
    occurrence_count: int = 1,
    footer_html: str | None = None,
) -> str:
    """Render a structured Telegram Bot API 9.x live alert/status card."""
    count_suffix = f" <code>×{occurrence_count}</code>" if occurrence_count > 1 else ""
    lines = [
        f"<b>{html.escape(badge.strip())} · {html.escape(title.strip())}</b>{count_suffix}",
        markdown_to_telegram_html(enforce_du_form(lead.strip())),
    ]
    if metrics:
        metric_lines = [
            f"• <b>{html.escape(str(label))}:</b> <code>{html.escape(str(value))}</code>"
            for label, value in metrics
        ]
        lines.append("\n".join(metric_lines))
    if expandable_details and expandable_details.strip():
        lines.append(
            render_expandable_block("Details anzeigen", expandable_details.strip())
        )
    if footer_html and footer_html.strip():
        lines.append(footer_html.strip())
    return "\n\n".join(lines)


__all__ = [
    "enforce_du_form",
    "markdown_to_telegram_html",
    "render_expandable_block",
    "render_live_card",
]
