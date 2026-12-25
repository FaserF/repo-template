// SPDX-License-Identifier: MIT
package de.faserf.shorts

import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt
import org.json.JSONArray
import org.json.JSONObject

/**
 * 100% account-less on-device hybrid vector personalization engine.
 * Combines 256-dim L2-normalized sign-hashed feature vectors (unigrams, bigrams,
 * hashtags, creator, audio, duration bucket) with explicit topic/creator affinity tables.
 */
class OnDeviceShortVectorEngine(
    val dimensions: Int = DEFAULT_DIMENSIONS,
    private val learningRate: Float = 0.22f,
    private val decayFactor: Float = 0.992f,
) {
    private var userVector = FloatArray(dimensions)
    private var totalSignals: Int = 0
    private val topicWeights = linkedMapOf<String, Float>()
    private val creatorWeights = linkedMapOf<String, Float>()
    private val creatorNames = linkedMapOf<String, String>()
    private val blockedTopics = linkedSetOf<String>()
    private val blockedCreators = linkedSetOf<String>()

    /** Extracts a 256-dim L2-normalized feature vector for [item]. */
    fun vectorize(item: ShortItem): FloatArray {
        val vec = FloatArray(dimensions)
        val titleTokens = tokenize("${item.title} ${item.description.take(200)}")
        titleTokens.forEach { tok -> addHashedFeature(vec, "t:$tok", 1.0f) }
        for (i in 0 until titleTokens.size - 1) {
            addHashedFeature(vec, "bg:${titleTokens[i]}_${titleTokens[i + 1]}", 0.7f)
        }
        item.hashtags.forEach { tag ->
            val clean = normalizeToken(tag.removePrefix("#"))
            if (clean.length >= 2) addHashedFeature(vec, "h:$clean", 3.0f)
        }
        if (item.creatorId.isNotBlank()) {
            addHashedFeature(vec, "c:${item.creatorId.lowercase()}", 2.5f)
        }
        if (item.audioTrackId.isNotBlank()) {
            addHashedFeature(vec, "a:${item.audioTrackId.lowercase()}", 1.5f)
        }
        addHashedFeature(vec, "d:${durationBucket(item.durationSec)}", 0.8f)
        addHashedFeature(vec, "p:${item.provider.id}", 0.35f)
        return l2NormalizeInPlace(vec)
    }

    /** Records an implicit or explicit engagement event and updates the user vector. */
    fun recordEngagement(event: ShortEngagementEvent) {
        val item = event.item
        val delta = computeRewardSignal(event)
        if (event.blockedCreator && item.creatorId.isNotBlank()) {
            blockedCreators += item.creatorId.lowercase()
        }
        if (!event.blockedTopic.isNullOrBlank()) {
            blockedTopics += normalizeToken(event.blockedTopic)
        }
        if (abs(delta) < 0.001f) return

        val itemVec = vectorize(item)
        for (i in 0 until dimensions) {
            userVector[i] = (userVector[i] * decayFactor) + (itemVec[i] * learningRate * delta)
        }
        l2NormalizeInPlace(userVector)

        val topics = extractTopics(item)
        topics.forEach { topic ->
            val prev = topicWeights[topic] ?: 0f
            topicWeights[topic] = ((prev * decayFactor) + delta * 0.4f).coerceIn(-6f, 8f)
        }
        if (item.creatorId.isNotBlank()) {
            val key = item.creatorId.lowercase()
            val prev = creatorWeights[key] ?: 0f
            creatorWeights[key] = ((prev * decayFactor) + delta * 0.55f).coerceIn(-6f, 8f)
            if (item.creatorName.isNotBlank()) creatorNames[key] = item.creatorName
        }
        totalSignals += 1
    }

    fun score(item: ShortItem, nowEpochSec: Long = 0L): Float {
        if (isBlocked(item)) return Float.NEGATIVE_INFINITY
        val itemVec = vectorize(item)
        val cosine = dot(userVector, itemVec)
        val topics = extractTopics(item)
        val topicScore = if (topics.isEmpty()) 0f else topics.sumOf { (topicWeights[it] ?: 0f).toDouble() }.toFloat() / max(1, topics.size)
        val creatorScore = creatorWeights[item.creatorId.lowercase()] ?: 0f
        val freshness = if (nowEpochSec > 0L && item.publishedEpochSec > 0L) {
            val ageHours = max(0L, nowEpochSec - item.publishedEpochSec) / 3600.0
            (0.18 * exp(-ageHours / 96.0)).toFloat()
        } else {
            0f
        }
        return (cosine * 1.4f) + (topicScore * 0.25f) + (creatorScore * 0.30f) + freshness
    }

    fun isBlocked(item: ShortItem): Boolean {
        if (item.creatorId.isNotBlank() && item.creatorId.lowercase() in blockedCreators) return true
        val topics = extractTopics(item)
        return topics.any { it in blockedTopics }
    }

    /** Seeds cold-start preferences from 15-second onboarding interest chips. */
    fun applyOnboardingInterests(topics: Collection<String>) {
        topics.map(::normalizeToken).filter { it.length >= 2 }.distinct().forEach { topic ->
            topicWeights[topic] = max(topicWeights[topic] ?: 0f, 2.2f)
            addHashedFeature(userVector, "t:$topic", 0.9f)
            addHashedFeature(userVector, "h:$topic", 1.4f)
        }
        l2NormalizeInPlace(userVector)
        if (topics.isNotEmpty()) totalSignals += topics.size
    }

    /** Optional local cold-start seed derived from existing Video Hub subscriptions/history. */
    fun seedFromLocalVideoLibrary(channelNames: Collection<String>, recentTitles: Collection<String>) {
        channelNames.forEach { name ->
            val key = normalizeToken(name)
            if (key.length >= 2) {
                creatorWeights[key] = max(creatorWeights[key] ?: 0f, 1.8f)
                creatorNames[key] = name.trim()
                addHashedFeature(userVector, "t:$key", 0.6f)
            }
        }
        recentTitles.take(40).forEach { title ->
            tokenize(title).take(6).forEach { tok ->
                topicWeights[tok] = max(topicWeights[tok] ?: 0f, 0.8f)
                addHashedFeature(userVector, "t:$tok", 0.25f)
            }
        }
        l2NormalizeInPlace(userVector)
    }

    fun boostTopic(topic: String, delta: Float = 2.0f) {
        val clean = normalizeToken(topic)
        if (clean.length < 2) return
        blockedTopics.remove(clean)
        topicWeights[clean] = ((topicWeights[clean] ?: 0f) + delta).coerceIn(-6f, 8f)
        addHashedFeature(userVector, "t:$clean", 0.8f)
        addHashedFeature(userVector, "h:$clean", 1.2f)
        l2NormalizeInPlace(userVector)
    }

    fun muteTopic(topic: String, block: Boolean = false) {
        val clean = normalizeToken(topic)
        if (clean.length < 2) return
        topicWeights[clean] = -4.0f
        if (block) blockedTopics += clean
        addHashedFeature(userVector, "t:$clean", -0.8f)
        addHashedFeature(userVector, "h:$clean", -1.2f)
        l2NormalizeInPlace(userVector)
    }

    fun unblockTopic(topic: String) {
        val clean = normalizeToken(topic)
        blockedTopics.remove(clean)
        if ((topicWeights[clean] ?: 0f) < 0f) topicWeights.remove(clean)
    }

    fun unblockCreator(creatorId: String) {
        blockedCreators.remove(creatorId.trim().lowercase())
    }

    fun topSeedTopics(limit: Int = 6): List<String> =
        topicWeights.entries
            .filter { it.value > 0.25f && it.key !in blockedTopics }
            .sortedByDescending { it.value }
            .take(limit)
            .map { it.key }

    fun inspectProfile(): ShortAlgorithmInspection = ShortAlgorithmInspection(
        totalSignals = totalSignals,
        topTopics = topicWeights.entries
            .filter { it.value > 0.05f && it.key !in blockedTopics }
            .sortedByDescending { it.value }
            .take(20)
            .map { ShortTopicWeight(it.key, it.value) },
        mutedTopics = topicWeights.entries
            .filter { it.value < -0.05f || it.key in blockedTopics }
            .sortedBy { it.value }
            .take(10)
            .map { ShortTopicWeight(it.key, it.value) },
        topCreators = creatorWeights.entries
            .filter { it.value > 0.05f && it.key !in blockedCreators }
            .sortedByDescending { it.value }
            .take(12)
            .map { ShortCreatorWeight(it.key, creatorNames[it.key] ?: it.key, it.value) },
        blockedTopics = blockedTopics.toSet(),
        blockedCreators = blockedCreators.toSet(),
    )

    fun resetProfile() {
        userVector = FloatArray(dimensions)
        totalSignals = 0
        topicWeights.clear()
        creatorWeights.clear()
        creatorNames.clear()
        blockedTopics.clear()
        blockedCreators.clear()
    }

    fun toJson(): String = JSONObject().apply {
        put("dimensions", dimensions)
        put("totalSignals", totalSignals)
        put("userVector", JSONArray().apply { userVector.forEach { put(it.toDouble()) } })
        put("topicWeights", JSONObject().apply { topicWeights.forEach { (k, v) -> put(k, v.toDouble()) } })
        put("creatorWeights", JSONObject().apply { creatorWeights.forEach { (k, v) -> put(k, v.toDouble()) } })
        put("creatorNames", JSONObject().apply { creatorNames.forEach { (k, v) -> put(k, v) } })
        put("blockedTopics", JSONArray(blockedTopics.toList().sorted()))
        put("blockedCreators", JSONArray(blockedCreators.toList().sorted()))
    }.toString()

    fun loadFromJson(raw: String) {
        if (raw.isBlank()) return
        val obj = runCatching { JSONObject(raw) }.getOrNull() ?: return
        totalSignals = obj.optInt("totalSignals", 0)
        val vecArr = obj.optJSONArray("userVector")
        val nextVec = FloatArray(dimensions)
        if (vecArr != null) {
            val count = min(dimensions, vecArr.length())
            for (i in 0 until count) nextVec[i] = vecArr.optDouble(i, 0.0).toFloat()
        }
        userVector = l2NormalizeInPlace(nextVec)
        readFloatMap(obj.optJSONObject("topicWeights"), topicWeights)
        readFloatMap(obj.optJSONObject("creatorWeights"), creatorWeights)
        creatorNames.clear()
        obj.optJSONObject("creatorNames")?.let { names ->
            val keys = names.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                creatorNames[k] = names.optString(k, k)
            }
        }
        blockedTopics.clear()
        obj.optJSONArray("blockedTopics")?.let { arr ->
            for (i in 0 until arr.length()) arr.optString(i).takeIf { it.isNotBlank() }?.let { blockedTopics += it }
        }
        blockedCreators.clear()
        obj.optJSONArray("blockedCreators")?.let { arr ->
            for (i in 0 until arr.length()) arr.optString(i).takeIf { it.isNotBlank() }?.let { blockedCreators += it }
        }
    }

    internal fun computeRewardSignal(event: ShortEngagementEvent): Float {
        var signal = 0f
        val itemDurMs = max(1L, event.item.durationSec * 1000L)
        if (event.watchDurationMs > 0L) {
            val ratio = (event.watchDurationMs.toFloat() / itemDurMs.toFloat()).coerceIn(0f, 3f)
            signal += when {
                event.watchDurationMs < 2_000L || ratio < 0.15f -> -0.65f
                ratio < 0.35f -> -0.20f
                ratio < 0.75f -> 0.25f
                else -> 0.70f
            }
        }
        if (event.rewatchCount >= 1) signal += 1.05f * min(2, event.rewatchCount)
        if (event.liked) signal += 0.90f
        if (event.saved) signal += 1.10f
        if (event.shared) signal += 1.00f
        if (event.disliked) signal -= 1.00f
        if (event.lessLikeThis) signal -= 1.40f
        return signal.coerceIn(-2.5f, 3.0f)
    }

    internal fun extractTopics(item: ShortItem): List<String> = buildList {
        item.hashtags.forEach { h ->
            val clean = normalizeToken(h.removePrefix("#"))
            if (clean.length >= 2) add(clean)
        }
        tokenize(item.title).take(5).forEach { add(it) }
    }.distinct()

    private fun readFloatMap(src: JSONObject?, dst: MutableMap<String, Float>) {
        dst.clear()
        src ?: return
        val keys = src.keys()
        while (keys.hasNext()) {
            val k = keys.next()
            dst[k] = src.optDouble(k, 0.0).toFloat()
        }
    }

    private fun addHashedFeature(vec: FloatArray, feature: String, weight: Float) {
        val h1 = fnv1a(feature)
        val idx = (h1 and 0x7FFFFFFF) % dimensions
        val sign = if ((fnv1a("$feature#s") and 1) == 0) 1f else -1f
        vec[idx] += weight * sign
    }

    private fun fnv1a(value: String): Int {
        var hash = -0x7ee3623b
        for (ch in value) {
            hash = hash xor ch.code
            hash *= 0x01000193
        }
        return hash
    }

    private fun tokenize(text: String): List<String> =
        text.lowercase()
            .split(TOKEN_SPLIT_REGEX)
            .map(::normalizeToken)
            .filter { it.length >= 3 && it !in STOP_WORDS }

    private fun normalizeToken(raw: String): String =
        raw.trim().lowercase().replace(NON_ALNUM_REGEX, "")

    private fun durationBucket(sec: Int): String = when {
        sec <= 0 -> "unk"
        sec < 15 -> "xs"
        sec < 35 -> "sm"
        sec <= 60 -> "md"
        else -> "lg"
    }

    companion object {
        const val DEFAULT_DIMENSIONS = 256
        private val TOKEN_SPLIT_REGEX = Regex("[\\s,.;:!?()\\[\\]{}\"/|\\\\]+")
        private val NON_ALNUM_REGEX = Regex("[^\\p{L}\\p{N}_-]")
        private val STOP_WORDS = setOf(
            "the", "and", "for", "with", "that", "this", "from", "you", "your", "are", "was", "have", "not",
            "der", "die", "das", "und", "mit", "für", "von", "ist", "ein", "eine", "auf", "aus", "wie", "ich",
            "nicht", "auch", "noch", "nur", "aber", "oder", "zum", "zur", "bei", "nach", "über", "unter",
            "shorts", "short", "reels", "reel", "tiktok", "viral", "fyp", "foryou", "trending", "part",
        )

        fun dot(a: FloatArray, b: FloatArray): Float {
            val n = min(a.size, b.size)
            var sum = 0f
            for (i in 0 until n) sum += a[i] * b[i]
            return sum
        }

        fun l2NormalizeInPlace(vec: FloatArray): FloatArray {
            var normSq = 0f
            for (v in vec) normSq += v * v
            if (normSq <= 1e-12f) return vec
            val inv = 1f / sqrt(normSq)
            for (i in vec.indices) vec[i] *= inv
            return vec
        }
    }
}
