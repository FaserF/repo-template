package de.faserf.cast.crypto

import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.nio.file.attribute.PosixFilePermissions
import java.util.concurrent.ConcurrentHashMap
import org.json.JSONArray
import org.json.JSONObject

/**
 * Persistent pairing record for a trusted Cast peer.
 *
 * Security: stores only pairing identity and shared secret material.
 * Never store media-server `CastServerAccess` tokens in this record.
 */
data class CastPairedPeer(
    val peerId: String,
    val peerName: String,
    val sharedSecretBase64: String,
    val pairedAtMs: Long,
    val lastSeenMs: Long = pairedAtMs,
    val revoked: Boolean = false,
) {
    init {
        require(peerId.isNotBlank()) { "peerId must not be blank" }
        require(sharedSecretBase64.isNotBlank()) { "sharedSecretBase64 must not be blank" }
    }

    fun decodedSecret(): ByteArray = CastCrypto.decodeBase64(sharedSecretBase64)

    override fun toString(): String =
        "CastPairedPeer(peerId=$peerId, peerName=$peerName, sharedSecret=<REDACTED>, pairedAtMs=$pairedAtMs, lastSeenMs=$lastSeenMs, revoked=$revoked)"

    fun toJson(): JSONObject = JSONObject().apply {
        put("peerId", peerId)
        put("peerName", peerName)
        put("sharedSecretBase64", sharedSecretBase64)
        put("pairedAtMs", pairedAtMs)
        put("lastSeenMs", lastSeenMs)
        put("revoked", revoked)
    }

    companion object {
        fun fromJson(json: JSONObject): CastPairedPeer = CastPairedPeer(
            peerId = json.getString("peerId"),
            peerName = json.optString("peerName", json.getString("peerId")),
            sharedSecretBase64 = json.getString("sharedSecretBase64"),
            pairedAtMs = json.optLong("pairedAtMs", 0L),
            lastSeenMs = json.optLong("lastSeenMs", 0L),
            revoked = json.optBoolean("revoked", false),
        )
    }
}

/** Persistent store for paired Cast peers (implemented on Android/Desktop or via default JSON/in-memory stores). */
interface CastPairedPeerStore {
    fun get(peerId: String): CastPairedPeer?
    fun getAll(): List<CastPairedPeer>
    fun upsert(peer: CastPairedPeer)
    fun remove(peerId: String): Boolean
    fun touch(peerId: String, timestampMs: Long = System.currentTimeMillis())
    fun clear()
}

/** Thread-safe in-memory [CastPairedPeerStore] suitable for tests and ephemeral sessions. */
class InMemoryCastPairedPeerStore : CastPairedPeerStore {
    private val peers = ConcurrentHashMap<String, CastPairedPeer>()

    override fun get(peerId: String): CastPairedPeer? = peers[peerId]

    override fun getAll(): List<CastPairedPeer> = peers.values.sortedByDescending { it.lastSeenMs }

    override fun upsert(peer: CastPairedPeer) {
        peers[peer.peerId] = peer
    }

    override fun remove(peerId: String): Boolean = peers.remove(peerId) != null

    override fun touch(peerId: String, timestampMs: Long) {
        peers.computeIfPresent(peerId) { _, existing -> existing.copy(lastSeenMs = timestampMs) }
    }

    override fun clear() {
        peers.clear()
    }
}

/**
 * Atomic JSON-file-backed [CastPairedPeerStore] for Desktop JVM and simple Android setups.
 *
 * Uses lazy on-demand disk loading, debounced background [touch] writes, temp-file + atomic
 * rename writes, and attempts POSIX `0600` file permissions.
 * Strictly stores [CastPairedPeer] pairing entries only (never media server tokens).
 */
class JsonFileCastPairedPeerStore(
    private val file: File,
    private val touchDebounceMs: Long = 2_000L,
) : CastPairedPeerStore {
    private val lock = Any()
    private val peers = LinkedHashMap<String, CastPairedPeer>()
    private var loaded = false
    private var dirtyTouch = false
    private var touchFlushFuture: java.util.concurrent.ScheduledFuture<*>? = null

    override fun get(peerId: String): CastPairedPeer? = synchronized(lock) {
        ensureLoadedLocked()
        peers[peerId]
    }

    override fun getAll(): List<CastPairedPeer> = synchronized(lock) {
        ensureLoadedLocked()
        peers.values.sortedByDescending { it.lastSeenMs }
    }

    override fun upsert(peer: CastPairedPeer) {
        synchronized(lock) {
            ensureLoadedLocked()
            peers[peer.peerId] = peer
            cancelPendingTouchLocked()
            saveLocked()
        }
    }

    override fun remove(peerId: String): Boolean = synchronized(lock) {
        ensureLoadedLocked()
        val removed = peers.remove(peerId) != null
        if (removed) {
            cancelPendingTouchLocked()
            saveLocked()
        }
        removed
    }

    override fun touch(peerId: String, timestampMs: Long) {
        synchronized(lock) {
            ensureLoadedLocked()
            val existing = peers[peerId] ?: return
            peers[peerId] = existing.copy(lastSeenMs = timestampMs)
            dirtyTouch = true
            if (touchDebounceMs <= 0L) {
                dirtyTouch = false
                saveLocked()
            } else if (touchFlushFuture == null) {
                touchFlushFuture = touchWriter.schedule(
                    { flush() },
                    touchDebounceMs,
                    java.util.concurrent.TimeUnit.MILLISECONDS,
                )
            }
        }
    }

    override fun clear() {
        synchronized(lock) {
            loaded = true
            peers.clear()
            cancelPendingTouchLocked()
            saveLocked()
        }
    }

    /** Flushes any pending debounced [touch] updates immediately. */
    fun flush() {
        synchronized(lock) {
            touchFlushFuture?.cancel(false)
            touchFlushFuture = null
            if (!dirtyTouch) return
            dirtyTouch = false
            saveLocked()
        }
    }

    private fun ensureLoadedLocked() {
        if (loaded) return
        loaded = true
        loadLocked()
    }

    private fun cancelPendingTouchLocked() {
        touchFlushFuture?.cancel(false)
        touchFlushFuture = null
        dirtyTouch = false
    }

    companion object {
        private val touchWriter = java.util.concurrent.Executors.newSingleThreadScheduledExecutor { r ->
            Thread(r, "cast-peer-store-writer").apply { isDaemon = true }
        }
    }

    private fun loadLocked() {
        if (!file.exists() || file.length() == 0L) return
        val content = file.readText(Charsets.UTF_8).trim()
        if (content.isEmpty()) return
        val root = JSONObject(content)
        val array = root.optJSONArray("peers") ?: return
        peers.clear()
        for (i in 0 until array.length()) {
            val peer = CastPairedPeer.fromJson(array.getJSONObject(i))
            peers[peer.peerId] = peer
        }
    }

    private fun saveLocked() {
        file.parentFile?.mkdirs()
        val array = JSONArray()
        peers.values.forEach { array.put(it.toJson()) }
        val payload = JSONObject()
            .put("version", 1)
            .put("peers", array)
            .toString(2)
        val tmp = File(file.parentFile, "${file.name}.tmp")
        tmp.writeText(payload, Charsets.UTF_8)
        applyOwnerOnlyPermissions(tmp)
        try {
            Files.move(tmp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
        } catch (e: java.nio.file.AtomicMoveNotSupportedException) {
            Files.move(tmp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING)
        }
        applyOwnerOnlyPermissions(file)
    }

    private fun applyOwnerOnlyPermissions(target: File) {
        try {
            val perms = PosixFilePermissions.fromString("rw-------")
            Files.setPosixFilePermissions(target.toPath(), perms)
        } catch (e: UnsupportedOperationException) {
            // Non-POSIX filesystem (e.g., Windows): owner restriction skipped gracefully.
            target.setReadable(true, true)
            target.setWritable(true, true)
        }
    }
}
