"""Pure-Python OLE2/CFB Windows Installer (.msi) metadata reader (no msilib)."""

from __future__ import annotations

import logging
import struct
from pathlib import Path
from typing import TYPE_CHECKING

from faserf_packaging.models import MsiMetadata

try:
    import olefile  # type: ignore[import-untyped]
except ImportError:
    olefile = None

if TYPE_CHECKING:
    from olefile import OleFileIO

logger = logging.getLogger(__name__)

# Windows Installer base-64 alphabet used to encode CFB stream names.
_MSI_ALPHABET = "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz._"
_MSI_TABLE_PREFIX = 0x4840
_MSI_PAIR_BASE = 0x3800
_MSI_SINGLE_BASE = 0x4800

_KNOWN_CODEPAGES: dict[int, str] = {
    0: "cp1252",
    1250: "cp1250",
    1251: "cp1251",
    1252: "cp1252",
    1253: "cp1253",
    1254: "cp1254",
    1255: "cp1255",
    1256: "cp1256",
    28591: "latin-1",
    65001: "utf-8",
}


def encode_msi_stream_name(name: str, is_table: bool = True) -> str:
    """Encode a plain MSI table name into the CFB Unicode stream name format."""
    chars: list[int] = [_MSI_TABLE_PREFIX] if is_table else []
    idx = 0
    while idx < len(name):
        c1 = _MSI_ALPHABET.find(name[idx])
        if c1 < 0:
            chars.append(ord(name[idx]))
            idx += 1
            continue
        if idx + 1 < len(name):
            c2 = _MSI_ALPHABET.find(name[idx + 1])
            if c2 >= 0:
                chars.append(_MSI_PAIR_BASE + c1 + (c2 << 6))
                idx += 2
                continue
        chars.append(_MSI_SINGLE_BASE + c1)
        idx += 1
    return "".join(chr(code) for code in chars)


def decode_string_pool(pool_bytes: bytes, data_bytes: bytes) -> tuple[dict[int, str], int]:
    """Decode MSI ``_StringPool`` and ``_StringData`` streams into ``{string_id: text}``.

    Returns ``(strings_map, index_width_bytes)`` where ``index_width_bytes`` is
    ``2`` for standard MSI databases or ``3`` when the long-string-ref flag is set.
    """
    if len(pool_bytes) < 4:
        return {}, 2

    codepage, flags = struct.unpack_from("<HH", pool_bytes, 0)
    index_width = 3 if (flags & 0x8000) else 2
    encoding = _KNOWN_CODEPAGES.get(codepage, f"cp{codepage}")

    strings: dict[int, str] = {}
    pool_offset = 4
    data_offset = 0
    string_id = 1

    while pool_offset + 4 <= len(pool_bytes):
        length, refcount = struct.unpack_from("<HH", pool_bytes, pool_offset)
        pool_offset += 4

        if length == 0 and refcount == 0:
            string_id += 1
            continue

        if length == 0 and refcount > 0:
            # Extended-length string entry: next uint32 holds true byte length.
            if pool_offset + 4 > len(pool_bytes):
                break
            length = struct.unpack_from("<I", pool_bytes, pool_offset)[0]
            pool_offset += 4
            current_id = string_id
            string_id += 2
        else:
            current_id = string_id
            string_id += 1

        if data_offset + length > len(data_bytes):
            break

        raw = data_bytes[data_offset : data_offset + length]
        data_offset += length
        try:
            strings[current_id] = raw.decode(encoding, errors="replace")
        except LookupError:
            strings[current_id] = raw.decode("cp1252", errors="replace")

    return strings, index_width


def decode_property_table(
    prop_bytes: bytes,
    strings: dict[int, str],
    index_width: int = 2,
) -> dict[str, str]:
    """Decode column-major MSI ``Property`` stream using the decoded string pool."""
    if not prop_bytes or index_width not in (2, 3):
        return {}
    stride = 2 * index_width
    if len(prop_bytes) < stride or len(prop_bytes) % stride != 0:
        row_count = len(prop_bytes) // stride
    else:
        row_count = len(prop_bytes) // stride

    if row_count == 0:
        return {}

    def _read_id(offset: int) -> int:
        if index_width == 2:
            return struct.unpack_from("<H", prop_bytes, offset)[0]
        b0, b1, b2 = struct.unpack_from("<BBB", prop_bytes, offset)
        return b0 | (b1 << 8) | (b2 << 16)

    key_col_size = row_count * index_width
    properties: dict[str, str] = {}
    for row in range(row_count):
        key_id = _read_id(row * index_width)
        val_id = _read_id(key_col_size + row * index_width)
        key = strings.get(key_id)
        if not key:
            continue
        properties[key] = strings.get(val_id, "")
    return properties


class MsiAnalyzer:
    """Pure-Python MSI analyzer backed by olefile CFB stream decoding."""

    def can_analyze(self, file_path: Path) -> bool:
        path = Path(file_path)
        if not path.is_file():
            return False
        if path.suffix.lower() == ".msi":
            return True
        if olefile is None:
            return False
        try:
            return olefile.isOleFile(str(path))
        except Exception:
            return False

    def analyze(self, file_path: Path) -> MsiMetadata:
        path = Path(file_path)
        meta = MsiMetadata(file_path=str(path), source="none", confidence=0.0)
        if olefile is None:
            logger.warning("olefile is not installed; skipping MSI CFB parsing for %s", path)
            return meta

        try:
            with olefile.OleFileIO(str(path)) as ole:
                props = self._read_properties_from_cfb(ole)
                if props:
                    meta.properties = props
                    meta.product_code = props.get("ProductCode")
                    meta.upgrade_code = props.get("UpgradeCode")
                    meta.product_name = props.get("ProductName")
                    meta.product_version = props.get("ProductVersion")
                    meta.manufacturer = props.get("Manufacturer")
                    meta.product_language = props.get("ProductLanguage")
                    meta.source = "cfb"
                    meta.confidence = 1.0 if meta.product_code else 0.9
                    return meta

                self._apply_ole_summary_fallback(ole, meta)
        except Exception as exc:
            logger.warning("Failed to parse MSI %s: %s", path, exc)
            meta.source = "none"
            meta.confidence = 0.0

        return meta

    @staticmethod
    def _find_stream(ole: OleFileIO, logical_name: str) -> bytes | None:
        candidates = (
            encode_msi_stream_name(logical_name, is_table=True),
            logical_name,
        )
        stream_lookup = {entry[-1]: entry for entry in ole.listdir(streams=True, storages=False)}
        for name in candidates:
            if name in stream_lookup:
                with ole.openstream(stream_lookup[name]) as stream:
                    return stream.read()
        return None

    def _read_properties_from_cfb(self, ole: OleFileIO) -> dict[str, str]:
        pool_bytes = self._find_stream(ole, "_StringPool")
        data_bytes = self._find_stream(ole, "_StringData")
        prop_bytes = self._find_stream(ole, "Property")
        if pool_bytes is None or data_bytes is None or prop_bytes is None:
            return {}
        strings, index_width = decode_string_pool(pool_bytes, data_bytes)
        return decode_property_table(prop_bytes, strings, index_width=index_width)

    @staticmethod
    def _apply_ole_summary_fallback(ole: OleFileIO, meta: MsiMetadata) -> None:
        summary = ole.get_metadata()
        if not summary:
            return
        title = summary.title or summary.subject
        author = summary.author
        comments = summary.comments
        if isinstance(title, bytes):
            title = title.decode("utf-8", errors="replace")
        if isinstance(author, bytes):
            author = author.decode("utf-8", errors="replace")
        if isinstance(comments, bytes):
            comments = comments.decode("utf-8", errors="replace")
        meta.product_name = title or None
        meta.manufacturer = author or None
        if comments:
            meta.properties["Comments"] = comments
        if meta.product_name or meta.manufacturer or comments:
            meta.source = "ole_summary"
            meta.confidence = 0.65
