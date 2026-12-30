// SPDX-License-Identifier: MIT
package de.faserf.pixelai

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import com.google.mlkit.genai.common.DownloadStatus
import com.google.mlkit.genai.common.FeatureStatus
import com.google.mlkit.genai.prompt.GenerateContentRequest
import com.google.mlkit.genai.prompt.Generation
import com.google.mlkit.genai.prompt.GenerativeModel
import com.google.mlkit.genai.prompt.TextPart
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** High-level lifecycle status of the on-device Gemini Nano model managed by AICore. */
enum class GenAiModelStatus {
    AVAILABLE,
    DOWNLOADABLE,
    DOWNLOADING,
    UNAVAILABLE,
    UNKNOWN,
}

/** Progress states emitted while AICore downloads the on-device Gemini Nano model. */
sealed interface GenAiDownloadState {
    data class Started(val bytesToDownload: Long) : GenAiDownloadState
    data class Progress(val totalBytesDownloaded: Long) : GenAiDownloadState
    data object Completed : GenAiDownloadState
    data class Failed(val message: String) : GenAiDownloadState
}

/**
 * Production [AiCoreGenAiDelegate] backed directly by Google's ML Kit GenAI Prompt API
 * (`com.google.mlkit:genai-prompt:1.0.0`) communicating with Gemini Nano via Android AICore.
 *
 * Supports German and English natively without `genai-summarization`'s EN/JA/KO enum limit.
 * Calls are serialized with a process-wide [Mutex] because AICore executes one active Nano
 * inference session at a time.
 */
class MlKitGenAiPromptDelegate(
    private val context: Context,
) : AiCoreGenAiDelegate {
    private val appContext = context.applicationContext

    @Volatile
    private var lastKnownStatus: GenAiModelStatus = GenAiModelStatus.UNKNOWN

    @Volatile
    private var cachedClient: GenerativeModel? = null

    private fun getOrCreateClient(): GenerativeModel {
        cachedClient?.let { return it }
        return synchronized(this) {
            cachedClient ?: Generation.getClient().also { cachedClient = it }
        }
    }

    override fun isReady(): Boolean {
        if (lastKnownStatus == GenAiModelStatus.AVAILABLE) return true
        if (lastKnownStatus == GenAiModelStatus.UNAVAILABLE) return false
        return PixelAiCoreRuntime.isAiCoreInstalled(appContext)
    }

    /** Probes AICore for Gemini Nano readiness without triggering a download. */
    suspend fun checkModelStatus(): GenAiModelStatus = withContext(Dispatchers.IO) {
        if (!PixelAiCoreRuntime.isAiCoreInstalled(appContext)) {
            lastKnownStatus = GenAiModelStatus.UNAVAILABLE
            return@withContext lastKnownStatus
        }
        try {
            val status = mapFeatureStatus(getOrCreateClient().checkStatus())
            lastKnownStatus = status
            status
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            lastKnownStatus = GenAiModelStatus.UNKNOWN
            lastKnownStatus
        }
    }

    /** Downloads the Gemini Nano model via AICore and emits structured progress updates. */
    fun downloadModel(): Flow<GenAiDownloadState> {
        if (!PixelAiCoreRuntime.isAiCoreInstalled(appContext)) {
            return flow {
                emit(GenAiDownloadState.Failed("AICore is not installed on this device"))
            }
        }
        return try {
            getOrCreateClient().download()
                .map { status -> mapDownloadStatus(status) }
                .catch { err ->
                    if (err is CancellationException) throw err
                    lastKnownStatus = GenAiModelStatus.UNKNOWN
                    emit(GenAiDownloadState.Failed(err.message ?: "Model download failed"))
                }
                .flowOn(Dispatchers.IO)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            flow { emit(GenAiDownloadState.Failed(e.message ?: "Failed to start model download")) }
        }
    }

    /**
     * Triggers Gemini Nano download only when the device is on unmetered Wi-Fi and AICore reports
     * [GenAiModelStatus.DOWNLOADABLE]. Returns `true` when the model is ready or download completed.
     */
    suspend fun prepareOnWifiIfDownloadable(): Boolean = withContext(Dispatchers.IO) {
        if (!isUnmeteredWifiConnected(appContext)) return@withContext false
        val status = checkModelStatus()
        if (status == GenAiModelStatus.AVAILABLE) return@withContext true
        if (status != GenAiModelStatus.DOWNLOADABLE) return@withContext false
        var completed = false
        downloadMutex.withLock {
            if (checkModelStatus() == GenAiModelStatus.AVAILABLE) {
                completed = true
                return@withLock
            }
            downloadModel().collect { state ->
                when (state) {
                    GenAiDownloadState.Completed -> {
                        lastKnownStatus = GenAiModelStatus.AVAILABLE
                        completed = true
                    }
                    is GenAiDownloadState.Failed -> completed = false
                    else -> Unit
                }
            }
        }
        completed
    }

    override suspend fun generate(
        request: AiSummaryRequest,
        task: GenAiTaskKind,
    ): Result<String> = withContext(Dispatchers.IO) {
        if (!PixelAiCoreRuntime.isAiCoreInstalled(appContext)) {
            lastKnownStatus = GenAiModelStatus.UNAVAILABLE
            return@withContext Result.failure(IllegalStateException("AICore package not installed"))
        }
        try {
            inferenceMutex.withLock {
                val client = getOrCreateClient()
                val status = mapFeatureStatus(client.checkStatus())
                lastKnownStatus = status
                if (status != GenAiModelStatus.AVAILABLE) {
                    return@withLock Result.failure(
                        IllegalStateException("Gemini Nano status is $status (expected AVAILABLE)"),
                    )
                }
                val prompt = formatPrompt(request)
                val genRequest = GenerateContentRequest.Builder(TextPart(prompt)).apply {
                    temperature = temperatureFor(task)
                    maxOutputTokens = maxOutputTokensFor(task)
                }.build()
                val response = client.generateContent(genRequest)
                val text = response.candidates.firstOrNull()?.text?.trim().orEmpty()
                if (text.isEmpty()) {
                    Result.failure(IllegalStateException("Gemini Nano returned an empty response"))
                } else {
                    Result.success(text)
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    companion object {
        private val inferenceMutex = Mutex()
        private val downloadMutex = Mutex()

        internal fun mapFeatureStatus(code: Int): GenAiModelStatus = when (code) {
            FeatureStatus.AVAILABLE -> GenAiModelStatus.AVAILABLE
            FeatureStatus.DOWNLOADABLE -> GenAiModelStatus.DOWNLOADABLE
            FeatureStatus.DOWNLOADING -> GenAiModelStatus.DOWNLOADING
            FeatureStatus.UNAVAILABLE -> GenAiModelStatus.UNAVAILABLE
            else -> GenAiModelStatus.UNKNOWN
        }

        private fun mapDownloadStatus(status: DownloadStatus): GenAiDownloadState = when (status) {
            is DownloadStatus.DownloadStarted -> GenAiDownloadState.Started(status.bytesToDownload)
            is DownloadStatus.DownloadProgress -> GenAiDownloadState.Progress(status.totalBytesDownloaded)
            DownloadStatus.DownloadCompleted -> GenAiDownloadState.Completed
            is DownloadStatus.DownloadFailed ->
                GenAiDownloadState.Failed(status.e.message ?: "Download failed")
            else -> GenAiDownloadState.Progress(0L)
        }

        internal fun temperatureFor(task: GenAiTaskKind): Float = when (task) {
            GenAiTaskKind.SUMMARIZATION -> 0.2f
            GenAiTaskKind.PROOFREADING -> 0.1f
            GenAiTaskKind.REWRITING -> 0.3f
            GenAiTaskKind.PROMPT -> 0.2f
        }

        internal fun maxOutputTokensFor(task: GenAiTaskKind): Int = when (task) {
            GenAiTaskKind.SUMMARIZATION -> 220
            GenAiTaskKind.PROOFREADING -> 180
            GenAiTaskKind.REWRITING -> 220
            GenAiTaskKind.PROMPT -> 220
        }

        private fun formatPrompt(request: AiSummaryRequest): String = buildString {
            append(request.prompt.trim())
            if (request.contextLines.isNotEmpty()) {
                append('\n')
                request.contextLines.forEach { line ->
                    val trimmed = line.trim()
                    if (trimmed.isNotEmpty()) append("- ").append(trimmed).append('\n')
                }
            }
        }

        private fun isUnmeteredWifiConnected(context: Context): Boolean {
            val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
                ?: return false
            val network = cm.activeNetwork ?: return false
            val caps = cm.getNetworkCapabilities(network) ?: return false
            return caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) &&
                caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
        }
    }
}
