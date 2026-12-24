// SPDX-License-Identifier: MIT
package de.faserf.wallpaperstyle

/**
 * Single source of truth catalog of curated built-in wallpapers grouped into
 * Pixel-style collections for Android Phone, Android TV, and Windows Desktop.
 */
object WallpaperCatalogRegistry {
    val entries: List<WallpaperCatalogEntry> = listOf(
        WallpaperCatalogEntry(
            id = "alpine-dusk",
            title = "Alpine Dusk",
            collection = WallpaperCollectionId.LANDSCAPES,
            drawableName = "flick_alpine_dusk",
            accentHintArgb = 0xFF5B7DB1.toInt(),
        ),
        WallpaperCatalogEntry(
            id = "deep-current",
            title = "Deep Current",
            collection = WallpaperCollectionId.LANDSCAPES,
            drawableName = "flick_deep_current",
            accentHintArgb = 0xFF2B6F8A.toInt(),
        ),
        WallpaperCatalogEntry(
            id = "twilight-floating-islands",
            title = "Twilight Floating Islands",
            collection = WallpaperCollectionId.LANDSCAPES,
            drawableName = "flick_twilight_floating_islands",
            accentHintArgb = 0xFF6B65A8.toInt(),
        ),
        WallpaperCatalogEntry(
            id = "ivory-fold",
            title = "Ivory Fold",
            collection = WallpaperCollectionId.ABSTRACT_MATERIAL_YOU,
            drawableName = "flick_ivory_fold",
            accentHintArgb = 0xFFC5B49A.toInt(),
        ),
        WallpaperCatalogEntry(
            id = "midnight-ribbon",
            title = "Midnight Ribbon",
            collection = WallpaperCollectionId.ABSTRACT_MATERIAL_YOU,
            drawableName = "flick_midnight_ribbon",
            accentHintArgb = 0xFF4F69C6.toInt(),
        ),
        WallpaperCatalogEntry(
            id = "ember-arc",
            title = "Ember Arc",
            collection = WallpaperCollectionId.ABSTRACT_MATERIAL_YOU,
            drawableName = "flick_ember_arc",
            accentHintArgb = 0xFFD96F43.toInt(),
        ),
        WallpaperCatalogEntry(
            id = "sunny-block-garden",
            title = "Sunny Block Garden",
            collection = WallpaperCollectionId.ABSTRACT_MATERIAL_YOU,
            drawableName = "flick_sunny_block_garden",
            accentHintArgb = 0xFFE3A83B.toInt(),
        ),
        WallpaperCatalogEntry(
            id = "midnight-herbarium",
            title = "Midnight Herbarium",
            collection = WallpaperCollectionId.BOTANICAL_AMBIENT,
            drawableName = "flick_midnight_herbarium",
            accentHintArgb = 0xFF4C806A.toInt(),
        ),
        WallpaperCatalogEntry(
            id = "fern-after-rain",
            title = "Fern After Rain",
            collection = WallpaperCollectionId.BOTANICAL_AMBIENT,
            drawableName = "flick_fern_after_rain",
            accentHintArgb = 0xFF5FA777.toInt(),
        ),
        WallpaperCatalogEntry(
            id = "petal-nocturne",
            title = "Petal Nocturne",
            collection = WallpaperCollectionId.BOTANICAL_AMBIENT,
            drawableName = "flick_petal_nocturne",
            accentHintArgb = 0xFFA66B9E.toInt(),
        ),
    )

    fun byCollection(collection: WallpaperCollectionId): List<WallpaperCatalogEntry> =
        entries.filter { it.collection == collection }

    fun findById(id: String): WallpaperCatalogEntry? =
        entries.firstOrNull { it.id == id }
}
