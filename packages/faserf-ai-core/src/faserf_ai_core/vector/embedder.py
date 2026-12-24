"""Tiered 384-dim embedder: HTTP ONNX -> local Int8 ONNX -> lexical feature hash."""

from __future__ import annotations

import hashlib
import logging
import math
import os
import re
from collections.abc import Sequence
from dataclasses import dataclass
from pathlib import Path
from typing import Any, Literal

logger = logging.getLogger(__name__)

EmbedBackend = Literal["onnx_http", "onnx_local", "lexical_hash"]
_TOKEN_RE = re.compile(r"[a-z0-9äöüß]{2,}", re.IGNORECASE)


@dataclass(frozen=True, slots=True)
class EmbeddingResult:
    """Normalized embedding vector with backend provenance."""

    vector: list[float]
    backend: EmbedBackend
    dims: int = 384


def tokenize_lexical(text: str) -> list[str]:
    """Tokenize DE/EN text for BM25 and feature-hashing pipelines."""
    lowered = text.lower().strip()
    if not lowered:
        return []
    return _TOKEN_RE.findall(lowered)


def _hash_bucket(token: str, dims: int) -> tuple[int, float]:
    digest = hashlib.blake2b(token.encode("utf-8"), digest_size=8).digest()
    raw = int.from_bytes(digest, "little")
    bucket = raw % dims
    sign = 1.0 if ((raw >> 63) & 1) == 0 else -1.0
    return bucket, sign


def _l2_normalize(values: list[float]) -> list[float]:
    norm = math.sqrt(sum(v * v for v in values))
    if norm <= 1e-12:
        return values
    return [v / norm for v in values]


def lexical_hash_embedding(text: str, dims: int = 384) -> list[float]:
    """Deterministic L2-normalized char/word n-gram feature hashing (zero ML deps)."""
    if dims <= 0:
        raise ValueError("dims must be positive")
    vec = [0.0] * dims
    tokens = tokenize_lexical(text)
    if not tokens:
        return vec

    for tok in tokens:
        idx, sign = _hash_bucket(f"w:{tok}", dims)
        vec[idx] += sign * 1.5

    for left, right in zip(tokens, tokens[1:], strict=False):
        idx, sign = _hash_bucket(f"bg:{left}_{right}", dims)
        vec[idx] += sign * 1.2

    compact = " ".join(tokens)
    for n in (3, 4):
        if len(compact) < n:
            continue
        for pos in range(len(compact) - n + 1):
            gram = compact[pos : pos + n]
            if gram.strip():
                idx, sign = _hash_bucket(f"c{n}:{gram}", dims)
                vec[idx] += sign * 0.35

    return _l2_normalize(vec)


class TieredOnnxEmbedder:
    """Three-tier embedder guaranteeing deterministic 384d vectors offline or online."""

    def __init__(
        self,
        http_url: str | None = None,
        model: str = "local-onnx-int8",
        timeout_s: float = 3.0,
        *,
        local_model_path: str | None = None,
        dims: int = 384,
    ) -> None:
        env_url = os.getenv("ONNX_EMBED_URL", "").strip()
        resolved_url = (http_url if http_url is not None else env_url).strip()
        self.http_url = resolved_url.rstrip("/") or None
        self.model = model
        self.timeout_s = timeout_s
        self.local_model_path = (
            local_model_path
            if local_model_path is not None
            else os.getenv("ONNX_LOCAL_MODEL_PATH", "").strip() or None
        )
        self.dims = dims
        self._onnx_session: Any | None = None
        self._onnx_load_attempted = False

    def _fit_dims(self, raw: Sequence[float]) -> list[float]:
        values = [float(x) for x in raw]
        if len(values) > self.dims:
            values = values[: self.dims]
        elif len(values) < self.dims:
            values.extend([0.0] * (self.dims - len(values)))
        return _l2_normalize(values)

    async def _embed_http(self, texts: Sequence[str]) -> list[list[float]] | None:
        if not self.http_url or not texts:
            return None
        try:
            import aiohttp  # type: ignore[import-not-found]
        except ImportError:
            logger.debug("aiohttp unavailable; skipping onnx_http embedding tier")
            return None

        endpoint = (
            self.http_url
            if self.http_url.endswith("/v1/embeddings")
            else f"{self.http_url}/v1/embeddings"
        )
        payload = {"model": self.model, "input": list(texts)}
        timeout = aiohttp.ClientTimeout(total=self.timeout_s)
        try:
            async with aiohttp.ClientSession(timeout=timeout) as session:
                async with session.post(endpoint, json=payload) as resp:
                    if resp.status != 200:
                        logger.debug(
                            "onnx_http tier returned HTTP %s from %s",
                            resp.status,
                            endpoint,
                        )
                        return None
                    data = await resp.json()
        except Exception as exc:
            logger.debug("onnx_http tier failed (%s); falling back", exc)
            return None

        items = data.get("data") if isinstance(data, dict) else None
        if not isinstance(items, list) or len(items) != len(texts):
            return None
        vectors: list[list[float]] = []
        for item in sorted(items, key=lambda x: int(x.get("index", 0))):
            emb = item.get("embedding") if isinstance(item, dict) else None
            if not isinstance(emb, list) or not emb:
                return None
            vectors.append(self._fit_dims(emb))
        return vectors

    def _ensure_local_onnx(self) -> Any | None:
        if self._onnx_load_attempted:
            return self._onnx_session
        self._onnx_load_attempted = True
        if not self.local_model_path or not Path(self.local_model_path).is_file():
            return None
        try:
            import onnxruntime as ort  # type: ignore[import-not-found]

            self._onnx_session = ort.InferenceSession(
                self.local_model_path, providers=["CPUExecutionProvider"]
            )
        except Exception as exc:
            logger.debug("onnx_local tier unavailable (%s); falling back", exc)
            self._onnx_session = None
        return self._onnx_session

    def _embed_local_onnx(self, texts: Sequence[str]) -> list[list[float]] | None:
        session = self._ensure_local_onnx()
        if session is None or not texts:
            return None
        try:
            import numpy as np  # type: ignore[import-not-found]

            inputs = session.get_inputs()
            if not inputs:
                return None
            feed_name = inputs[0].name
            arr = np.asarray(list(texts), dtype=object)
            outputs = session.run(None, {feed_name: arr})
            if not outputs:
                return None
            matrix = outputs[0]
            if len(matrix) != len(texts):
                return None
            return [self._fit_dims(row) for row in matrix]
        except Exception as exc:
            logger.debug("onnx_local inference failed (%s); falling back", exc)
            return None

    async def embed_text(self, text: str) -> EmbeddingResult:
        """Embed a single text using the highest available tier."""
        results = await self.embed_batch([text])
        return results[0]

    async def embed_batch(self, texts: Sequence[str]) -> list[EmbeddingResult]:
        """Embed a batch of texts using the highest available tier."""
        if not texts:
            return []
        http_vecs = await self._embed_http(texts)
        if http_vecs is not None:
            return [
                EmbeddingResult(vector=v, backend="onnx_http", dims=self.dims)
                for v in http_vecs
            ]

        local_vecs = self._embed_local_onnx(texts)
        if local_vecs is not None:
            return [
                EmbeddingResult(vector=v, backend="onnx_local", dims=self.dims)
                for v in local_vecs
            ]

        return [
            EmbeddingResult(
                vector=lexical_hash_embedding(t, self.dims),
                backend="lexical_hash",
                dims=self.dims,
            )
            for t in texts
        ]

    @staticmethod
    def cosine_similarity(a: Sequence[float], b: Sequence[float]) -> float:
        """Compute cosine similarity in ``[-1.0, 1.0]`` (0.0 for empty/zero vectors)."""
        if not a or not b or len(a) != len(b):
            return 0.0
        dot = sum(x * y for x, y in zip(a, b, strict=True))
        na = math.sqrt(sum(x * x for x in a))
        nb = math.sqrt(sum(y * y for y in b))
        if na <= 1e-12 or nb <= 1e-12:
            return 0.0
        return max(-1.0, min(1.0, dot / (na * nb)))


__all__ = [
    "EmbedBackend",
    "EmbeddingResult",
    "TieredOnnxEmbedder",
    "lexical_hash_embedding",
    "tokenize_lexical",
]
