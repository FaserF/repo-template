// SPDX-License-Identifier: MIT
package de.faserf.cinemaproto.api

import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Single thumbnail entry indexed inside a Roku/Emby BIF archive.
 */
data class BifFrame(
    val index: Int,
    val timestampMs: Long,
    val offset: Int,
    val length: Int,
)

/**
 * Parsed Emby/Roku BIF (Base Index Frames) binary thumbnail archive.
 */
class BifArchive(
    val version: Int,
    val timestampMultiplierMs: Long,
    val frames: List<BifFrame>,
    private val rawBytes: ByteArray,
) {
    val frameCount: Int get() = frames.size

    /**
     * Binary-searches the nearest frame at or before [positionMs].
     */
    fun frameAtPositionMs(positionMs: Long): BifFrame? {
        if (frames.isEmpty()) return null
        val target = positionMs.coerceAtLeast(0L)
        var low = 0
        var high = frames.lastIndex
        var best = 0
        while (low <= high) {
            val mid = (low + high) ushr 1
            val ts = frames[mid].timestampMs
            if (ts <= target) {
                best = mid
                low = mid + 1
            } else {
                high = mid - 1
            }
        }
        return frames[best]
    }

    /**
     * Extracts a copy of the raw image payload (typically JPEG) for [frame].
     */
    fun readFrameBytes(frame: BifFrame): ByteArray {
        require(frame.offset >= 0 && frame.length >= 0 && frame.offset + frame.length <= rawBytes.size) {
            "BIF frame ${frame.index} out of bounds: offset=${frame.offset}, length=${frame.length}, size=${rawBytes.size}"
        }
        return rawBytes.copyOfRange(frame.offset, frame.offset + frame.length)
    }

    /**
     * Convenience helper returning the raw thumbnail bytes for [positionMs].
     */
    fun readFrameBytesAtPositionMs(positionMs: Long): ByteArray? =
        frameAtPositionMs(positionMs)?.let(::readFrameBytes)
}

/**
 * Pure-JVM parser and encoder for Emby/Roku BIF (`/Videos/{id}/index.bif?Width=320`) archives.
 */
object EmbyBifScrubParser {
    private const val HEADER_SIZE_BYTES = 64
    private const val INDEX_ENTRY_BYTES = 8
    private const val SENTINEL_TIMESTAMP = 0xFFFFFFFFL
    private const val DEFAULT_MULTIPLIER_MS = 1000L

    val BIF_MAGIC: ByteArray = byteArrayOf(
        0x89.toByte(),
        0x42, // 'B'
        0x49, // 'I'
        0x46, // 'F'
        0x0D,
        0x0A,
        0x1A,
        0x0A,
    )

    /**
     * Builds the Emby BIF endpoint URL (`/Videos/{id}/index.bif?Width=320`).
     */
    fun buildBifUrl(
        transport: MediaServerHttpTransport,
        itemId: String,
        width: Int = 320,
        mediaSourceId: String? = null,
    ): String = transport.buildUrl(
        "/Videos/$itemId/index.bif",
        mapOf(
            "Width" to width.coerceAtLeast(1).toString(),
            "MediaSourceId" to mediaSourceId,
            "api_key" to transport.config.token,
        ),
    )

    /**
     * Fetches and parses an Emby BIF archive from `/Videos/{itemId}/index.bif?Width={width}`.
     */
    suspend fun fetchBif(
        transport: MediaServerHttpTransport,
        itemId: String,
        width: Int = 320,
        mediaSourceId: String? = null,
    ): BifArchive {
        val bytes = transport.getBytes(
            "/Videos/$itemId/index.bif",
            mapOf(
                "Width" to width.coerceAtLeast(1).toString(),
                "MediaSourceId" to mediaSourceId,
            ),
        )
        return parse(bytes)
    }

    /**
     * Parses a binary Roku/Emby BIF payload into a [BifArchive].
     */
    fun parse(bytes: ByteArray): BifArchive {
        require(bytes.size >= HEADER_SIZE_BYTES + INDEX_ENTRY_BYTES) {
            "BIF payload too small (${bytes.size} bytes)"
        }
        for (i in BIF_MAGIC.indices) {
            require(bytes[i] == BIF_MAGIC[i]) {
                "Invalid BIF magic header at byte $i"
            }
        }
        val buf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        val version = buf.getInt(8)
        val rawImageCount = buf.getInt(12).toLong() and 0xFFFFFFFFL
        val rawMultiplier = buf.getInt(16).toLong() and 0xFFFFFFFFL
        val multiplierMs = if (rawMultiplier == 0L) DEFAULT_MULTIPLIER_MS else rawMultiplier

        require(rawImageCount <= Int.MAX_VALUE / INDEX_ENTRY_BYTES) {
            "Unreasonable BIF image count: $rawImageCount"
        }
        val imageCount = rawImageCount.toInt()
        val indexTableBytes = (imageCount.toLong() + 1L) * INDEX_ENTRY_BYTES
        require(HEADER_SIZE_BYTES + indexTableBytes <= bytes.size.toLong()) {
            "BIF index table exceeds file length ($imageCount images)"
        }

        val timestamps = LongArray(imageCount)
        val offsets = IntArray(imageCount + 1)
        var cursor = HEADER_SIZE_BYTES
        for (i in 0 until imageCount) {
            val ts = buf.getInt(cursor).toLong() and 0xFFFFFFFFL
            val off = buf.getInt(cursor + 4).toLong() and 0xFFFFFFFFL
            require(off <= bytes.size.toLong()) { "BIF frame $i offset $off exceeds file length ${bytes.size}" }
            timestamps[i] = ts
            offsets[i] = off.toInt()
            cursor += INDEX_ENTRY_BYTES
        }
        val sentinelTs = buf.getInt(cursor).toLong() and 0xFFFFFFFFL
        val endOffsetLong = buf.getInt(cursor + 4).toLong() and 0xFFFFFFFFL
        require(sentinelTs == SENTINEL_TIMESTAMP) {
            "Missing BIF end-of-index sentinel (found 0x${sentinelTs.toString(16)})"
        }
        require(endOffsetLong <= bytes.size.toLong()) {
            "BIF sentinel offset $endOffsetLong exceeds file length ${bytes.size}"
        }
        offsets[imageCount] = endOffsetLong.toInt()

        val frames = buildList(imageCount) {
            for (i in 0 until imageCount) {
                val start = offsets[i]
                val end = offsets[i + 1]
                require(end >= start) { "Non-monotonic BIF offset at frame $i ($start -> $end)" }
                add(
                    BifFrame(
                        index = i,
                        timestampMs = timestamps[i] * multiplierMs,
                        offset = start,
                        length = end - start,
                    ),
                )
            }
        }
        return BifArchive(
            version = version,
            timestampMultiplierMs = multiplierMs,
            frames = frames,
            rawBytes = bytes.copyOf(),
        )
    }

    /**
     * Encodes `(timestampUnits, jpegBytes)` pairs into a valid Roku/Emby BIF binary payload.
     */
    fun encode(
        frames: List<Pair<Long, ByteArray>>,
        timestampMultiplierMs: Int = 1000,
        version: Int = 0,
    ): ByteArray {
        val header = ByteBuffer.allocate(HEADER_SIZE_BYTES).order(ByteOrder.LITTLE_ENDIAN).apply {
            put(BIF_MAGIC)
            putInt(version)
            putInt(frames.size)
            putInt(timestampMultiplierMs)
        }.array()

        val indexSize = (frames.size + 1) * INDEX_ENTRY_BYTES
        val dataStart = HEADER_SIZE_BYTES + indexSize
        val indexBuf = ByteBuffer.allocate(indexSize).order(ByteOrder.LITTLE_ENDIAN)
        var currentOffset = dataStart
        for ((tsUnits, payload) in frames) {
            indexBuf.putInt(tsUnits.toInt())
            indexBuf.putInt(currentOffset)
            currentOffset += payload.size
        }
        indexBuf.putInt(SENTINEL_TIMESTAMP.toInt())
        indexBuf.putInt(currentOffset)

        val out = ByteArrayOutputStream(currentOffset)
        out.write(header)
        out.write(indexBuf.array())
        for ((_, payload) in frames) {
            out.write(payload)
        }
        return out.toByteArray()
    }
}

/**
 * Single part inside a multi-part stacked movie/episode timeline.
 */
data class StackedScrubPart(
    val partIndex: Int,
    val itemId: String,
    val mediaSourceId: String,
    val durationMs: Long,
    val bifArchive: BifArchive? = null,
    val trickplayManifest: TrickplayManifest? = null,
)

/**
 * Resolved scrub preview lookup across a multi-part stacked timeline.
 */
data class StackedScrubLookup(
    val partIndex: Int,
    val itemId: String,
    val mediaSourceId: String,
    val globalPositionMs: Long,
    val localPositionMs: Long,
    val bifFrame: BifFrame? = null,
    val bifImageBytes: ByteArray? = null,
    val trickplayCrop: TrickplayTileCrop? = null,
)

/**
 * Unified scrub timeline spanning stacked multi-part files (Part 1, Part 2, ...),
 * mapping global timeline milliseconds to the right part's BIF frame or Trickplay tile crop.
 */
class StackedScrubTimeline(
    parts: List<StackedScrubPart>,
) {
    val parts: List<StackedScrubPart> = parts.sortedBy { it.partIndex }

    private val partStartOffsetsMs: LongArray = LongArray(this.parts.size).also { arr ->
        var acc = 0L
        for (i in this.parts.indices) {
            arr[i] = acc
            acc += this.parts[i].durationMs.coerceAtLeast(0L)
        }
    }

    val totalDurationMs: Long = this.parts.sumOf { it.durationMs.coerceAtLeast(0L) }

    fun partStartOffsetMs(partIndex: Int): Long? {
        val idx = parts.indexOfFirst { it.partIndex == partIndex }
        return if (idx >= 0) partStartOffsetsMs[idx] else null
    }

    /**
     * Maps [globalPositionMs] onto the owning part and resolves BIF bytes and/or Trickplay tile crop.
     */
    fun resolve(
        globalPositionMs: Long,
        baseUrl: String? = null,
        apiKey: String? = null,
        includeBifBytes: Boolean = true,
    ): StackedScrubLookup? {
        if (parts.isEmpty()) return null
        val clampedGlobal = globalPositionMs.coerceIn(0L, totalDurationMs.coerceAtLeast(0L))
        var chosenIdx = parts.lastIndex
        for (i in parts.indices) {
            val partStart = partStartOffsetsMs[i]
            val partEnd = partStart + parts[i].durationMs.coerceAtLeast(0L)
            if (clampedGlobal < partEnd || i == parts.lastIndex) {
                chosenIdx = i
                break
            }
        }
        val part = parts[chosenIdx]
        val localPos = (clampedGlobal - partStartOffsetsMs[chosenIdx])
            .coerceIn(0L, part.durationMs.coerceAtLeast(0L))
        val bifFrame = part.bifArchive?.frameAtPositionMs(localPos)
        val bifBytes = if (includeBifBytes && bifFrame != null) {
            part.bifArchive.readFrameBytes(bifFrame)
        } else {
            null
        }
        val crop = if (!baseUrl.isNullOrBlank() && part.trickplayManifest != null) {
            part.trickplayManifest.tileCropForPositionMs(baseUrl, localPos, apiKey)
        } else {
            null
        }
        return StackedScrubLookup(
            partIndex = part.partIndex,
            itemId = part.itemId,
            mediaSourceId = part.mediaSourceId,
            globalPositionMs = clampedGlobal,
            localPositionMs = localPos,
            bifFrame = bifFrame,
            bifImageBytes = bifBytes,
            trickplayCrop = crop,
        )
    }
}

/**
 * Canonical alias matching multi-part stacked scrub preview resolver callers.
 */
typealias StackedScrubPreviewSource = StackedScrubTimeline
