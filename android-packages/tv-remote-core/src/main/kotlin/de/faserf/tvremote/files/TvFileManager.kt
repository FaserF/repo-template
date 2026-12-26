// SPDX-License-Identifier: MIT
package de.faserf.tvremote.files

import de.faserf.tvremote.transport.TransferProgress
import de.faserf.tvremote.transport.TvFileEntry
import de.faserf.tvremote.transport.TvTransport
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File
import java.io.FileOutputStream

enum class FileActionChoice {
    INSTALL_APK,
    OPEN_MEDIA_HUB,
    OPEN_VLC,
    OPEN_PLAY_STORE_VLC,
    SAVE_TO_PHONE,
    DELETE_ON_TV,
}

data class LastTransferUndo(
    val remotePath: String,
    val localFile: File?,
    val wasUpload: Boolean,
)

/**
 * TV file browser & Phone <-> TV transfer controller with progress, cancel, undo,
 * APK action sheets, and media opening via Media Hub / VLC / Play Store offer.
 */
class TvFileManager {
    private val _progress = MutableStateFlow<TransferProgress?>(null)
    val progress: StateFlow<TransferProgress?> = _progress.asStateFlow()

    private val _lastUndo = MutableStateFlow<LastTransferUndo?>(null)
    val lastUndo: StateFlow<LastTransferUndo?> = _lastUndo.asStateFlow()

    @Volatile private var activeJob: Job? = null

    val quickFolders: List<Pair<String, String>> = listOf(
        "Download" to "/sdcard/Download",
        "Movies" to "/sdcard/Movies",
        "Pictures" to "/sdcard/Pictures",
        "Music" to "/sdcard/Music",
        "Shared" to "/sdcard",
    )

    suspend fun browse(transport: TvTransport, remotePath: String): Result<List<TvFileEntry>> =
        transport.listFiles(remotePath).map { entries ->
            entries.sortedWith(compareByDescending<TvFileEntry> { it.isDirectory }.thenBy { it.name.lowercase() })
        }

    suspend fun uploadToTv(
        transport: TvTransport,
        localFile: File,
        remoteDir: String,
    ): Result<String> {
        activeJob = currentCoroutineContext()[Job]
        val existing = runCatching { browse(transport, remoteDir).getOrDefault(emptyList()).map { it.name }.toSet() }.getOrDefault(emptySet())
        val finalName = resolveCollisionFreeName(localFile.name, existing)
        val remotePath = "${remoteDir.trimEnd('/')}/$finalName"
        return try {
            localFile.inputStream().use { input ->
                transport.pushFile(remotePath, input, localFile.length()) { p ->
                    _progress.value = p
                }.getOrThrow()
            }
            _lastUndo.value = LastTransferUndo(remotePath, localFile, wasUpload = true)
            Result.success(remotePath)
        } catch (ce: CancellationException) {
            _progress.value = _progress.value?.copy(cancelled = true)
            throw ce
        } catch (err: Throwable) {
            Result.failure(err)
        } finally {
            activeJob = null
        }
    }

    suspend fun downloadFromTv(
        transport: TvTransport,
        remotePath: String,
        targetLocalFile: File,
    ): Result<File> {
        activeJob = currentCoroutineContext()[Job]
        return try {
            targetLocalFile.parentFile?.mkdirs()
            FileOutputStream(targetLocalFile).use { fos ->
                transport.pullFile(
                    remotePath = remotePath,
                    onChunk = { bytes, len ->
                        currentCoroutineContext().ensureActive()
                        fos.write(bytes, 0, len)
                    },
                    onProgress = { p -> _progress.value = p },
                ).getOrThrow()
            }
            _lastUndo.value = LastTransferUndo(remotePath, targetLocalFile, wasUpload = false)
            Result.success(targetLocalFile)
        } catch (ce: CancellationException) {
            _progress.value = _progress.value?.copy(cancelled = true)
            targetLocalFile.delete()
            throw ce
        } catch (err: Throwable) {
            Result.failure(err)
        } finally {
            activeJob = null
        }
    }

    fun cancelActiveTransfer() {
        activeJob?.cancel()
        _progress.value = _progress.value?.copy(cancelled = true)
    }

    suspend fun undoLastTransfer(transport: TvTransport): Result<Unit> {
        val undo = _lastUndo.value ?: return Result.failure(IllegalStateException("Nothing to undo."))
        val res = if (undo.wasUpload) {
            deleteOnTv(transport, undo.remotePath)
        } else {
            runCatching {
                undo.localFile?.delete()
                Unit
            }
        }
        if (res.isSuccess) _lastUndo.value = null
        return res
    }

    suspend fun deleteOnTv(transport: TvTransport, remotePath: String): Result<Unit> =
        transport.shell("rm -rf \"${remotePath.replace("\"", "\\\"")}\"").map { Unit }

    fun actionsFor(entry: TvFileEntry, vlcInstalled: Boolean, mediaHubInstalled: Boolean): List<FileActionChoice> {
        if (entry.isDirectory) return listOf(FileActionChoice.DELETE_ON_TV)
        val ext = entry.name.substringAfterLast(".", "").lowercase()
        val list = mutableListOf<FileActionChoice>()
        when (ext) {
            "apk", "apks", "xapk", "apkm" -> {
                list.add(FileActionChoice.INSTALL_APK)
                list.add(FileActionChoice.SAVE_TO_PHONE)
            }
            "mp4", "mkv", "avi", "mov", "webm", "mp3", "flac", "wav", "m4a" -> {
                if (mediaHubInstalled) list.add(FileActionChoice.OPEN_MEDIA_HUB)
                if (vlcInstalled) list.add(FileActionChoice.OPEN_VLC) else list.add(FileActionChoice.OPEN_PLAY_STORE_VLC)
                list.add(FileActionChoice.SAVE_TO_PHONE)
            }
            else -> list.add(FileActionChoice.SAVE_TO_PHONE)
        }
        list.add(FileActionChoice.DELETE_ON_TV)
        return list
    }

    suspend fun openMediaOnTv(transport: TvTransport, remotePath: String, preferMediaHub: Boolean): Result<Unit> {
        val pkg = if (preferMediaHub) MEDIA_HUB_PACKAGE else VLC_PACKAGE
        val mime = if (remotePath.substringAfterLast(".", "").lowercase() in AUDIO_EXTS) "audio/*" else "video/*"
        return transport.shell(
            "am start -a android.intent.action.VIEW -d \"file://$remotePath\" -t \"$mime\" -p $pkg",
        ).map { Unit }
    }

    companion object {
        const val MEDIA_HUB_PACKAGE = "de.faserf.mediahub"
        const val VLC_PACKAGE = "org.videolan.vlc"
        private val AUDIO_EXTS = setOf("mp3", "flac", "wav", "m4a", "aac", "ogg")

        /** Returns collision-safe filename such as `name (1).ext` if [desiredName] exists. */
        fun resolveCollisionFreeName(desiredName: String, existingNames: Set<String>): String {
            if (desiredName !in existingNames) return desiredName
            val dot = desiredName.lastIndexOf('.')
            val base = if (dot > 0) desiredName.substring(0, dot) else desiredName
            val ext = if (dot > 0) desiredName.substring(dot) else ""
            var idx = 1
            while (true) {
                val candidate = "$base ($idx)$ext"
                if (candidate !in existingNames) return candidate
                idx++
            }
        }
    }
}
