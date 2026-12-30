#!/usr/bin/env python3
"""Pure-Python Android Vector Drawable & basic SVG rasterizer using Pillow."""

from __future__ import annotations

import math
import re
import xml.etree.ElementTree as ET
from pathlib import Path
from typing import TYPE_CHECKING

if TYPE_CHECKING:
    from PIL import Image as PILImage

__version__ = "12.6.10"

ANDROID_NS = "{http://schemas.android.com/apk/res/android}"
_TOKEN_RE = re.compile(
    r"[MmLlHhVvCcSsQqTtAaZz]|[-+]?(?:\d*\.\d+|\d+\.?)(?:[eE][-+]?\d+)?"
)


def parse_hex_color(value: str) -> tuple[int, int, int, int] | None:
    """Parse #RGB, #ARGB, #RRGGBB, or #AARRGGBB into an RGBA tuple."""
    raw = value.strip()
    if not raw.startswith("#"):
        return None
    hx = raw[1:]
    if len(hx) == 3:
        r, g, b = (int(c * 2, 16) for c in hx)
        return (r, g, b, 255)
    if len(hx) == 4:
        a, r, g, b = (int(c * 2, 16) for c in hx)
        return (r, g, b, a)
    if len(hx) == 6:
        return (int(hx[0:2], 16), int(hx[2:4], 16), int(hx[4:6], 16), 255)
    if len(hx) == 8:
        a = int(hx[0:2], 16)
        return (int(hx[2:4], 16), int(hx[4:6], 16), int(hx[6:8], 16), a)
    return None


def load_android_colors(values_dirs: list[Path]) -> dict[str, str]:
    """Load <color name="..."> entries from Android values/*.xml files."""
    colors: dict[str, str] = {}
    for vdir in values_dirs:
        if not vdir.is_dir():
            continue
        for xml_file in sorted(vdir.glob("*.xml")):
            try:
                root = ET.parse(xml_file).getroot()
            except ET.ParseError:
                continue
            for elem in root.findall(".//color"):
                name = elem.attrib.get("name")
                text = (elem.text or "").strip()
                if name and text:
                    colors[name] = text
    return colors


def resolve_color(
    raw: str | None,
    color_map: dict[str, str],
    alpha_scale: float = 1.0,
) -> tuple[int, int, int, int] | None:
    """Resolve a hex color or @color/name reference (recursively) into RGBA."""
    if not raw or raw.lower() in ("none", "transparent", "@null"):
        return None
    seen: set[str] = set()
    cur = raw.strip()
    while cur.startswith("@color/"):
        key = cur[len("@color/") :]
        if key in seen or key not in color_map:
            return None
        seen.add(key)
        cur = color_map[key].strip()
    rgba = parse_hex_color(cur)
    if rgba is None:
        return None
    scaled_a = max(0, min(255, round(rgba[3] * alpha_scale)))
    return (rgba[0], rgba[1], rgba[2], scaled_a)


def _sample_cubic(
    p0: tuple[float, float],
    p1: tuple[float, float],
    p2: tuple[float, float],
    p3: tuple[float, float],
    steps: int = 24,
) -> list[tuple[float, float]]:
    pts: list[tuple[float, float]] = []
    for i in range(1, steps + 1):
        t = i / steps
        mt = 1.0 - t
        x = (
            mt**3 * p0[0]
            + 3 * mt**2 * t * p1[0]
            + 3 * mt * t**2 * p2[0]
            + t**3 * p3[0]
        )
        y = (
            mt**3 * p0[1]
            + 3 * mt**2 * t * p1[1]
            + 3 * mt * t**2 * p2[1]
            + t**3 * p3[1]
        )
        pts.append((x, y))
    return pts


def _sample_quad(
    p0: tuple[float, float],
    p1: tuple[float, float],
    p2: tuple[float, float],
    steps: int = 16,
) -> list[tuple[float, float]]:
    pts: list[tuple[float, float]] = []
    for i in range(1, steps + 1):
        t = i / steps
        mt = 1.0 - t
        x = mt**2 * p0[0] + 2 * mt * t * p1[0] + t**2 * p2[0]
        y = mt**2 * p0[1] + 2 * mt * t * p1[1] + t**2 * p2[1]
        pts.append((x, y))
    return pts


def _sample_arc(
    p0: tuple[float, float],
    rx: float,
    ry: float,
    phi_deg: float,
    large_arc: int,
    sweep: int,
    p1: tuple[float, float],
    steps: int = 24,
) -> list[tuple[float, float]]:
    """SVG elliptical arc endpoint-to-center parameterization (W3C SVG F.6)."""
    x1, y1 = p0
    x2, y2 = p1
    if rx == 0.0 or ry == 0.0 or (x1 == x2 and y1 == y2):
        return [p1]
    rx, ry = abs(rx), abs(ry)
    phi = math.radians(phi_deg)
    cos_p, sin_p = math.cos(phi), math.sin(phi)
    dx2, dy2 = (x1 - x2) / 2.0, (y1 - y2) / 2.0
    x1p = cos_p * dx2 + sin_p * dy2
    y1p = -sin_p * dx2 + cos_p * dy2
    lam = (x1p**2) / (rx**2) + (y1p**2) / (ry**2)
    if lam > 1.0:
        s = math.sqrt(lam)
        rx *= s
        ry *= s
    num = max(0.0, rx**2 * ry**2 - rx**2 * y1p**2 - ry**2 * x1p**2)
    den = rx**2 * y1p**2 + ry**2 * x1p**2
    coef = math.sqrt(num / den) if den > 1e-12 else 0.0
    if large_arc == sweep:
        coef = -coef
    cxp = coef * (rx * y1p / ry)
    cyp = coef * (-ry * x1p / rx)
    cx = cos_p * cxp - sin_p * cyp + (x1 + x2) / 2.0
    cy = sin_p * cxp + cos_p * cyp + (y1 + y2) / 2.0

    def _angle(ux: float, uy: float, vx: float, vy: float) -> float:
        dot = ux * vx + uy * vy
        mag = math.hypot(ux, uy) * math.hypot(vx, vy)
        ang = math.acos(max(-1.0, min(1.0, dot / mag))) if mag > 1e-12 else 0.0
        return -ang if (ux * vy - uy * vx) < 0 else ang

    t1 = _angle(1.0, 0.0, (x1p - cxp) / rx, (y1p - cyp) / ry)
    dt = _angle(
        (x1p - cxp) / rx,
        (y1p - cyp) / ry,
        (-x1p - cxp) / rx,
        (-y1p - cyp) / ry,
    )
    if sweep == 0 and dt > 0:
        dt -= 2.0 * math.pi
    elif sweep == 1 and dt < 0:
        dt += 2.0 * math.pi

    pts: list[tuple[float, float]] = []
    for i in range(1, steps + 1):
        theta = t1 + dt * (i / steps)
        ct, st = math.cos(theta), math.sin(theta)
        x = cos_p * rx * ct - sin_p * ry * st + cx
        y = sin_p * rx * ct + cos_p * ry * st + cy
        pts.append((x, y))
    return pts


def parse_svg_path(path_data: str) -> list[tuple[list[tuple[float, float]], bool]]:
    """Convert an SVG/Android pathData string into a list of (points, closed) subpaths."""
    tokens = _TOKEN_RE.findall(path_data)
    subpaths: list[tuple[list[tuple[float, float]], bool]] = []
    pts: list[tuple[float, float]] = []
    cx = cy = sx = sy = 0.0
    last_ctrl: tuple[float, float] | None = None
    last_cmd = ""
    i = 0
    cmd = ""

    def _num() -> float:
        nonlocal i
        val = float(tokens[i])
        i += 1
        return val

    while i < len(tokens):
        if tokens[i].isalpha():
            cmd = tokens[i]
            i += 1
        elif not cmd:
            break
        rel = cmd.islower()
        op = cmd.upper()
        if op == "M":
            if pts:
                subpaths.append((pts, False))
                pts = []
            x, y = _num(), _num()
            cx, cy = (cx + x, cy + y) if rel else (x, y)
            sx, sy = cx, cy
            pts.append((cx, cy))
            cmd = "l" if rel else "L"
            last_ctrl = None
        elif op == "L":
            x, y = _num(), _num()
            cx, cy = (cx + x, cy + y) if rel else (x, y)
            pts.append((cx, cy))
            last_ctrl = None
        elif op == "H":
            x = _num()
            cx = cx + x if rel else x
            pts.append((cx, cy))
            last_ctrl = None
        elif op == "V":
            y = _num()
            cy = cy + y if rel else y
            pts.append((cx, cy))
            last_ctrl = None
        elif op == "C":
            x1, y1, x2, y2, x, y = (_num() for _ in range(6))
            p1 = (cx + x1, cy + y1) if rel else (x1, y1)
            p2 = (cx + x2, cy + y2) if rel else (x2, y2)
            p3 = (cx + x, cy + y) if rel else (x, y)
            pts.extend(_sample_cubic((cx, cy), p1, p2, p3))
            cx, cy = p3
            last_ctrl = p2
        elif op == "S":
            x2, y2, x, y = (_num() for _ in range(4))
            p1 = (
                (2 * cx - last_ctrl[0], 2 * cy - last_ctrl[1])
                if last_ctrl and last_cmd in ("C", "S")
                else (cx, cy)
            )
            p2 = (cx + x2, cy + y2) if rel else (x2, y2)
            p3 = (cx + x, cy + y) if rel else (x, y)
            pts.extend(_sample_cubic((cx, cy), p1, p2, p3))
            cx, cy = p3
            last_ctrl = p2
        elif op == "Q":
            x1, y1, x, y = (_num() for _ in range(4))
            p1 = (cx + x1, cy + y1) if rel else (x1, y1)
            p2 = (cx + x, cy + y) if rel else (x, y)
            pts.extend(_sample_quad((cx, cy), p1, p2))
            cx, cy = p2
            last_ctrl = p1
        elif op == "T":
            x, y = _num(), _num()
            p1 = (
                (2 * cx - last_ctrl[0], 2 * cy - last_ctrl[1])
                if last_ctrl and last_cmd in ("Q", "T")
                else (cx, cy)
            )
            p2 = (cx + x, cy + y) if rel else (x, y)
            pts.extend(_sample_quad((cx, cy), p1, p2))
            cx, cy = p2
            last_ctrl = p1
        elif op == "A":
            rx, ry, rot = _num(), _num(), _num()
            la, sw = int(_num()), int(_num())
            x, y = _num(), _num()
            p1 = (cx + x, cy + y) if rel else (x, y)
            pts.extend(_sample_arc((cx, cy), rx, ry, rot, la, sw, p1))
            cx, cy = p1
            last_ctrl = None
        elif op == "Z":
            if pts:
                subpaths.append((pts, True))
                pts = []
            cx, cy = sx, sy
            last_ctrl = None
        last_cmd = op
    if pts:
        subpaths.append((pts, False))
    return subpaths


def _parse_float(raw: str | None, default: float) -> float:
    if not raw:
        return default
    cleaned = re.sub(r"[a-zA-Z%]+$", "", raw.strip())
    return float(cleaned) if cleaned else default


def _draw_paths(
    root: ET.Element,
    vp_w: float,
    vp_h: float,
    color_map: dict[str, str],
    target_size: int,
    supersample: int = 4,
) -> PILImage.Image:
    from PIL import Image, ImageDraw

    hi = target_size * supersample
    canvas = Image.new("RGBA", (hi, hi), (0, 0, 0, 0))
    draw = ImageDraw.Draw(canvas, "RGBA")
    sx = hi / vp_w
    sy = hi / vp_h

    for elem in root.iter():
        tag = elem.tag.split("}")[-1]
        if tag == "path":
            d = elem.attrib.get(f"{ANDROID_NS}pathData") or elem.attrib.get("d", "")
            if not d:
                continue
            fill_raw = elem.attrib.get(f"{ANDROID_NS}fillColor") or elem.attrib.get(
                "fill"
            )
            fill_a = _parse_float(
                elem.attrib.get(f"{ANDROID_NS}fillAlpha")
                or elem.attrib.get("fill-opacity"),
                1.0,
            )
            fill = resolve_color(fill_raw, color_map, fill_a)
            stroke_raw = elem.attrib.get(f"{ANDROID_NS}strokeColor") or elem.attrib.get(
                "stroke"
            )
            stroke_w = _parse_float(
                elem.attrib.get(f"{ANDROID_NS}strokeWidth")
                or elem.attrib.get("stroke-width"),
                0.0,
            )
            stroke = resolve_color(stroke_raw, color_map)
            for pts, closed in parse_svg_path(d):
                scaled = [(px * sx, py * sy) for px, py in pts]
                if fill is not None and len(scaled) >= 3:
                    draw.polygon(scaled, fill=fill)
                if stroke is not None and stroke_w > 0 and len(scaled) >= 2:
                    line_pts = scaled + [scaled[0]] if closed else scaled
                    draw.line(
                        line_pts,
                        fill=stroke,
                        width=max(1, round(stroke_w * min(sx, sy))),
                    )
        elif tag == "rect":
            x = _parse_float(elem.attrib.get("x"), 0.0) * sx
            y = _parse_float(elem.attrib.get("y"), 0.0) * sy
            w = _parse_float(elem.attrib.get("width"), 0.0) * sx
            h = _parse_float(elem.attrib.get("height"), 0.0) * sy
            rx = _parse_float(elem.attrib.get("rx"), 0.0) * sx
            fill = resolve_color(elem.attrib.get("fill"), color_map)
            if fill is not None and w > 0 and h > 0:
                draw.rounded_rectangle([x, y, x + w, y + h], radius=rx, fill=fill)
        elif tag == "circle":
            cx = _parse_float(elem.attrib.get("cx"), 0.0) * sx
            cy = _parse_float(elem.attrib.get("cy"), 0.0) * sy
            r = _parse_float(elem.attrib.get("r"), 0.0) * min(sx, sy)
            fill = resolve_color(elem.attrib.get("fill"), color_map)
            if fill is not None and r > 0:
                draw.ellipse([cx - r, cy - r, cx + r, cy + r], fill=fill)

    return canvas.resize((target_size, target_size), Image.Resampling.LANCZOS)


def rasterize_vector_file(
    source_path: Path,
    *,
    size: int = 512,
    colors_dirs: list[Path] | None = None,
    color_overrides: dict[str, str] | None = None,
) -> PILImage.Image:
    """Rasterize an Android Vector Drawable XML or basic SVG file into an RGBA Image."""
    root = ET.parse(source_path).getroot()
    tag = root.tag.split("}")[-1]
    discovered_dirs = list(colors_dirs or [])
    parent_values = source_path.parent.parent / "values"
    if parent_values.is_dir() and parent_values not in discovered_dirs:
        discovered_dirs.append(parent_values)

    color_map = load_android_colors(discovered_dirs)
    if color_overrides:
        color_map.update(color_overrides)

    if tag == "vector":
        vp_w = _parse_float(root.attrib.get(f"{ANDROID_NS}viewportWidth"), 24.0)
        vp_h = _parse_float(root.attrib.get(f"{ANDROID_NS}viewportHeight"), 24.0)
    elif tag == "svg":
        vb = root.attrib.get("viewBox", "").split()
        if len(vb) == 4:
            vp_w, vp_h = float(vb[2]), float(vb[3])
        else:
            vp_w = _parse_float(root.attrib.get("width"), 512.0)
            vp_h = _parse_float(root.attrib.get("height"), 512.0)
    else:
        raise ValueError(f"Unsupported XML root <{tag}> in {source_path}")

    return _draw_paths(root, vp_w, vp_h, color_map, target_size=size)
