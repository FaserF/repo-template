"""Provider-agnostic semantic HTML -> Glass-Card AST converter for HA Modern UI views.

Converts proxied HTML pages into structured, script-free JSON sections (headings,
key-value pairs, tables, alerts, links) so any integration can offer a unified
Modern view alongside an Official iframe with zero provider-specific hardcoding.
"""

from __future__ import annotations

import re
from typing import TYPE_CHECKING, Any
from urllib.parse import urljoin

if TYPE_CHECKING:
    from bs4 import Tag

_WS_RE = re.compile(r"\s+")
_DROP_TAGS = (
    "script",
    "style",
    "noscript",
    "iframe",
    "svg",
    "canvas",
    "header",
    "footer",
    "nav",
)
_ALERT_CLASS_RE = re.compile(
    r"(alert|notice|warn|error|danger|info|success|banner|toast)", re.I
)


def _clean_text(node: Tag | str | None, limit: int = 240) -> str:
    if node is None:
        raw = ""
    elif isinstance(node, str):
        raw = node
    else:
        raw = node.get_text(" ", strip=True)
    text = _WS_RE.sub(" ", raw).strip()
    if len(text) > limit:
        return text[: limit - 1].rstrip() + "…"
    return text


def _normalize_href(href: str, base_path: str = "/") -> str:
    raw = (href or "").strip()
    if not raw or raw.startswith(("#", "javascript:", "data:", "vbscript:")):
        return ""
    if raw.startswith(("http://", "https://", "mailto:", "tel:")):
        return raw
    return urljoin(base_path if base_path.startswith("/") else f"/{base_path}", raw)


def _extract_table(table: Tag) -> dict[str, Any] | None:
    headers = [_clean_text(th, 80) for th in table.select("thead th")]
    rows: list[list[str]] = []
    for tr in table.select("tbody tr") or table.select("tr"):
        cells = [
            _clean_text(c, 160) for c in tr.find_all(["td", "th"], recursive=False)
        ]
        if not cells or all(not c for c in cells):
            continue
        if not headers and tr.find_all("th", recursive=False):
            headers = cells
            continue
        rows.append(cells)
        if len(rows) >= 40:
            break
    if not rows:
        return None
    return {"headers": headers[:10], "rows": [r[:10] for r in rows]}


def _extract_kv_pairs(container: Tag) -> list[dict[str, str]]:
    pairs: list[dict[str, str]] = []
    for dl in container.find_all("dl", limit=8):
        for dt in dl.find_all("dt", recursive=False):
            dd = dt.find_next_sibling("dd")
            if not dd:
                continue
            k, v = _clean_text(dt, 80), _clean_text(dd, 180)
            if k and v:
                pairs.append({"label": k, "value": v})
    for row in container.select("div.row, li")[:40]:
        children = list(
            row.find_all(["span", "div", "strong", "label"], recursive=False)
        )
        if len(children) == 2:
            k, v = _clean_text(children[0], 80), _clean_text(children[1], 180)
            if k and v and k != v and len(k) <= 48:
                pairs.append({"label": k, "value": v})
    seen: set[tuple[str, str]] = set()
    deduped: list[dict[str, str]] = []
    for p in pairs:
        key = (p["label"], p["value"])
        if key not in seen:
            seen.add(key)
            deduped.append(p)
        if len(deduped) >= 24:
            break
    return deduped


def html_to_portal_ast(
    html: str,
    *,
    base_path: str = "/",
    max_sections: int = 12,
) -> dict[str, Any]:
    """Convert raw HTML into a sanitized, script-free Modern UI card AST."""
    if not html or not html.strip():
        return {
            "title": "",
            "alerts": [],
            "sections": [],
            "links": [],
            "has_forms": False,
        }

    from bs4 import BeautifulSoup, Tag

    soup = BeautifulSoup(html, "html.parser")
    page_title = _clean_text(soup.title, 120) if soup.title else ""

    for tag in soup.find_all(_DROP_TAGS):
        tag.decompose()
    for hidden in soup.select("input[type=hidden], input[type=password]"):
        hidden.decompose()

    root: Tag = (
        soup.find("main")
        or soup.find("article")
        or soup.find(attrs={"role": "main"})
        or soup.body
        or soup
    )
    has_forms = bool(root.find("form"))

    alerts: list[str] = []
    for el in root.find_all(class_=_ALERT_CLASS_RE, limit=8):
        txt = _clean_text(el, 220)
        if txt and len(txt) >= 8 and txt not in alerts:
            alerts.append(txt)

    sections: list[dict[str, Any]] = []
    headings = root.find_all(["h1", "h2", "h3"], limit=max_sections)
    if headings:
        for h in headings:
            title = _clean_text(h, 100)
            if not title:
                continue
            parent = (
                h.parent if isinstance(h.parent, Tag) and h.parent is not root else h
            )
            items: list[str] = []
            tables: list[dict[str, Any]] = []
            links: list[dict[str, str]] = []
            kv = _extract_kv_pairs(parent) if parent is not h else []

            sib = h.find_next_sibling()
            steps = 0
            while sib is not None and steps < 8:
                if isinstance(sib, Tag):
                    if sib.name in ("h1", "h2", "h3"):
                        break
                    if sib.name == "table":
                        t = _extract_table(sib)
                        if t:
                            tables.append(t)
                    elif sib.name in ("p", "li"):
                        txt = _clean_text(sib, 220)
                        if txt and txt not in items:
                            items.append(txt)
                    elif sib.name in ("ul", "ol"):
                        for li in sib.find_all("li", limit=12):
                            txt = _clean_text(li, 180)
                            if txt and txt not in items:
                                items.append(txt)
                    elif sib.name == "div":
                        for tbl in sib.find_all("table", limit=2):
                            t = _extract_table(tbl)
                            if t:
                                tables.append(t)
                        if not tables:
                            txt = _clean_text(sib, 200)
                            if txt and len(txt) >= 8 and txt not in items:
                                items.append(txt)
                    for a in sib.find_all("a", href=True, limit=6):
                        href = _normalize_href(str(a["href"]), base_path)
                        lbl = _clean_text(a, 60)
                        if href and lbl:
                            links.append({"label": lbl, "href": href})
                sib = sib.find_next_sibling()
                steps += 1

            if kv or tables or items or links:
                sections.append(
                    {
                        "title": title,
                        "kv": kv[:16],
                        "items": items[:10],
                        "tables": tables[:2],
                        "links": links[:8],
                    }
                )
            if len(sections) >= max_sections:
                break

    if not sections:
        kv = _extract_kv_pairs(root)
        tables = [
            t for tbl in root.find_all("table", limit=3) if (t := _extract_table(tbl))
        ]
        items = [_clean_text(p, 220) for p in root.find_all("p", limit=8)]
        items = [i for i in items if i and len(i) >= 8]
        if kv or tables or items:
            sections.append(
                {
                    "title": page_title or "Overview",
                    "kv": kv[:20],
                    "items": items[:10],
                    "tables": tables[:3],
                    "links": [],
                }
            )

    global_links: list[dict[str, str]] = []
    seen_hrefs: set[str] = set()
    for a in root.find_all("a", href=True, limit=24):
        href = _normalize_href(str(a["href"]), base_path)
        lbl = _clean_text(a, 60)
        if (
            href
            and lbl
            and href not in seen_hrefs
            and not href.startswith(("mailto:", "tel:"))
        ):
            seen_hrefs.add(href)
            global_links.append({"label": lbl, "href": href})
        if len(global_links) >= 12:
            break

    return {
        "title": page_title,
        "alerts": alerts[:5],
        "sections": sections,
        "links": global_links,
        "has_forms": has_forms,
    }
