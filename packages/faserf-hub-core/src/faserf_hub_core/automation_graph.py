"""Safe XML parsing and visual node-graph helpers for cross-platform automation."""

from __future__ import annotations

import xml.etree.ElementTree as ET
from typing import Any

try:
    from defusedxml import ElementTree as _DEFUSED_ET
except ImportError:
    _DEFUSED_ET = None


def safe_xml_fromstring(xml_text: str) -> ET.Element:
    """Parse XML safely via defusedxml when installed, rejecting DTD/ENTITY declarations."""
    if _DEFUSED_ET is not None:
        return _DEFUSED_ET.fromstring(xml_text)
    upper = xml_text.upper()
    if "<!DOCTYPE" in upper or "<!ENTITY" in upper:
        raise ET.ParseError("XML DTD/ENTITY declarations are prohibited")
    return ET.fromstring(xml_text)


def validate_flow_graph(flow: dict[str, Any], *, max_nodes: int = 100) -> list[str]:
    """Validate visual node-graph structure and return human-readable error strings."""
    errors: list[str] = []
    nodes = flow.get("nodes")
    edges = flow.get("edges", [])
    if not isinstance(nodes, list):
        return ["nodes must be a list"]
    if len(nodes) > max_nodes:
        errors.append(f"flow exceeds maximum of {max_nodes} nodes")
    node_ids: set[str] = set()
    for node in nodes:
        if not isinstance(node, dict):
            errors.append("each node must be a mapping")
            continue
        nid = str(node.get("id") or "").strip()
        if not nid:
            errors.append("node missing non-empty id")
        elif nid in node_ids:
            errors.append(f"duplicate node id: {nid}")
        else:
            node_ids.add(nid)
    if not isinstance(edges, list):
        errors.append("edges must be a list")
    else:
        for edge in edges:
            if not isinstance(edge, dict):
                errors.append("each edge must be a mapping")
                continue
            src = str(edge.get("from") or "").strip()
            dst = str(edge.get("to") or "").strip()
            if src not in node_ids or dst not in node_ids:
                errors.append(f"edge references unknown node: {src} -> {dst}")
    return errors


def find_entry_nodes(flow: dict[str, Any]) -> list[str]:
    """Return node IDs with zero incoming edges (or first node if cyclic)."""
    nodes = [str(n.get("id")) for n in (flow.get("nodes") or []) if isinstance(n, dict) and n.get("id")]
    incoming = {
        str(e.get("to"))
        for e in (flow.get("edges") or [])
        if isinstance(e, dict) and e.get("to")
    }
    entries = [nid for nid in nodes if nid not in incoming]
    return entries or nodes[:1]
