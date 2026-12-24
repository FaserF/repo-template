// SPDX-License-Identifier: MIT
package de.faserf.wallpaperstyle

/** Theme brightness mode shared across Android Phone, Android TV, and Desktop. */
enum class MaterialYouThemeMode(val label: String) {
    SYSTEM("System"),
    LIGHT("Light"),
    DARK("Dark"),
}

/** Source strategy for generating the active Material You (Monet) palette. */
enum class MaterialYouColorSource(val label: String) {
    SYSTEM_DYNAMIC("System Dynamic"),
    WALLPAPER_EXTRACT("Wallpaper"),
    BASIC_COLOR("Basic Colors"),
}

/** Palette chroma/hue transform style inspired by Android Material Color Utilities. */
enum class MaterialYouPaletteStyle(val label: String) {
    TONAL_SPOT("Tonal Spot"),
    VIBRANT("Vibrant"),
    EXPRESSIVE("Expressive"),
    MONOCHROME("Monochrome"),
}

/** WCAG contrast level multiplier applied when deriving foreground/surface tones. */
enum class MaterialYouContrast(val label: String, val delta: Double) {
    STANDARD("Standard", 0.0),
    MEDIUM("Medium", 0.08),
    HIGH("High", 0.16),
}

/** Curated wallpaper collections shared across Phone, TV, and Windows Desktop. */
enum class WallpaperCollectionId(val label: String, val subtitle: String) {
    LANDSCAPES("Landscapes & Horizons", "Atmospheric vistas and serene depth"),
    ABSTRACT_MATERIAL_YOU("Abstract & Material You", "Sculptural forms tuned for Monet palettes"),
    BOTANICAL_AMBIENT("Botanical & Ambient", "Organic textures and soft nocturnal tones"),
}

/** Target surface when applying a wallpaper on platforms supporting OS wallpaper setting. */
enum class SystemWallpaperTarget(val label: String) {
    LAUNCHER_ONLY("Launcher only"),
    HOME_SCREEN("Home screen"),
    LOCK_SCREEN("Lock screen"),
    BOTH("Home & lock screens"),
}

/** Curated Pixel-inspired basic color seed. */
data class BasicColorSeed(
    val id: String,
    val name: String,
    val argb: Int,
)

/** Unified persistent Material You configuration across Phone, TV, and Desktop. */
data class MaterialYouConfig(
    val themeMode: MaterialYouThemeMode = MaterialYouThemeMode.SYSTEM,
    val colorSource: MaterialYouColorSource = MaterialYouColorSource.WALLPAPER_EXTRACT,
    val paletteStyle: MaterialYouPaletteStyle = MaterialYouPaletteStyle.TONAL_SPOT,
    val contrast: MaterialYouContrast = MaterialYouContrast.STANDARD,
    val selectedSeedArgb: Int = 0xFF4C8DF6.toInt(),
    val selectedWallpaperSwatchIndex: Int = 0,
    val extractedSeeds: List<Int> = emptyList(),
)

/**
 * Full Material 3 tonal color scheme represented as pure ARGB ints so Android Phone,
 * Android TV, and Compose Desktop share the exact same color math.
 */
data class MonetPaletteArgb(
    val primary: Int,
    val onPrimary: Int,
    val primaryContainer: Int,
    val onPrimaryContainer: Int,
    val secondary: Int,
    val onSecondary: Int,
    val secondaryContainer: Int,
    val onSecondaryContainer: Int,
    val tertiary: Int,
    val onTertiary: Int,
    val tertiaryContainer: Int,
    val onTertiaryContainer: Int,
    val background: Int,
    val onBackground: Int,
    val surface: Int,
    val onSurface: Int,
    val surfaceVariant: Int,
    val onSurfaceVariant: Int,
    val surfaceContainerLowest: Int,
    val surfaceContainerLow: Int,
    val surfaceContainer: Int,
    val surfaceContainerHigh: Int,
    val surfaceContainerHighest: Int,
    val inverseSurface: Int,
    val inverseOnSurface: Int,
    val outline: Int,
    val outlineVariant: Int,
    val scrim: Int,
)

/** Unified built-in wallpaper entry referencing resource/asset basename. */
data class WallpaperCatalogEntry(
    val id: String,
    val title: String,
    val collection: WallpaperCollectionId,
    val drawableName: String,
    val accentHintArgb: Int,
)

/** Cross-platform snapshot of wallpaper & style preferences for sync/backup. */
data class WallpaperStyleSnapshot(
    val style: MaterialYouConfig = MaterialYouConfig(),
    val selectedWallpaperId: String? = null,
    val customWallpaperUri: String? = null,
    val dimAmount: Float = 0.18f,
    val blurAmount: Float = 0f,
)
