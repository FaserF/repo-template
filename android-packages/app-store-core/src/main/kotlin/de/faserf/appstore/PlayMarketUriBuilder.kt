// SPDX-License-Identifier: MIT
package de.faserf.appstore

import java.net.URLEncoder
import java.nio.charset.StandardCharsets

/**
 * Builds standard Google Play `market://` deep-link URIs and HTTPS web fallbacks.
 * Strictly validates package IDs and URL-encodes free-text parameters.
 */
object PlayMarketUriBuilder {
    private val PACKAGE_ID_REGEX = Regex("""^[A-Za-z][A-Za-z0-9_]*(\.[A-Za-z0-9_]+)+$""")
    private val COLLECTION_REGEX = Regex("""^[A-Za-z0-9._-]+$""")

    fun isValidPackageId(packageName: String): Boolean =
        PACKAGE_ID_REGEX.matches(packageName.trim())

    fun detailsUri(packageName: String): String {
        val clean = packageName.trim()
        require(isValidPackageId(clean)) { "Invalid package ID: '$clean'" }
        return "market://details?id=${encode(clean)}"
    }

    fun detailsWebUrl(packageName: String): String {
        val clean = packageName.trim()
        require(isValidPackageId(clean)) { "Invalid package ID: '$clean'" }
        return "https://play.google.com/store/apps/details?id=${encode(clean)}"
    }

    fun searchUri(query: String, category: StoreCategory? = null): String {
        val clean = query.trim()
        require(clean.isNotEmpty()) { "Search query must not be blank" }
        val base = "market://search?q=${encode(clean)}&c=apps"
        return if (category != null) "$base&cat=${encode(category.wireName)}" else base
    }

    fun searchWebUrl(query: String): String {
        val clean = query.trim()
        require(clean.isNotEmpty()) { "Search query must not be blank" }
        return "https://play.google.com/store/search?q=${encode(clean)}&c=apps"
    }

    fun collectionUri(collectionSlug: String): String {
        val clean = collectionSlug.trim()
        require(COLLECTION_REGEX.matches(clean)) { "Invalid collection slug: '$clean'" }
        return "market://apps/collection/$clean"
    }

    fun collectionWebUrl(collectionSlug: String): String {
        val clean = collectionSlug.trim()
        require(COLLECTION_REGEX.matches(clean)) { "Invalid collection slug: '$clean'" }
        return "https://play.google.com/store/apps/collection/$clean"
    }

    fun myAppsUpdatesUri(): String = "market://myapps"

    fun myAppsUpdatesWebUrl(): String = "https://play.google.com/store/account/orderhistory"

    /**
     * Returns ordered fallback candidates: native `market://` URI first, HTTPS Play URL second.
     */
    fun detailsCandidates(packageName: String): List<String> = listOf(
        detailsUri(packageName),
        detailsWebUrl(packageName),
    )

    private fun encode(raw: String): String =
        URLEncoder.encode(raw, StandardCharsets.UTF_8)
}
