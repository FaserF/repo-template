// SPDX-License-Identifier: MIT
package de.faserf.agy.mascot

import java.time.LocalDateTime

/**
 * 1:1 Kotlin port of `packages/faserf-agy-theme/scripts/greetings.mjs`.
 */
enum class ZeroGSeason(val wire: String) {
    WINTER("winter"), SPRING("spring"), SUMMER("summer"), AUTUMN("autumn");

    companion object {
        fun fromMonth(month: Int): ZeroGSeason = when (month) {
            12, 1, 2 -> WINTER
            3, 4, 5 -> SPRING
            6, 7, 8 -> SUMMER
            else -> AUTUMN
        }
    }
}

enum class ZeroGTimeOfDay(val wire: String) {
    DAWN("dawn"), DAY("day"), DUSK("dusk"), NIGHT("night");

    companion object {
        fun fromHour(hour: Int): ZeroGTimeOfDay = when (hour) {
            in 5..8 -> DAWN
            in 9..17 -> DAY
            in 18..21 -> DUSK
            else -> NIGHT
        }
    }
}

enum class ZeroGWeather(val wire: String) {
    CLEAR("clear"), CLOUDY("cloudy"), RAIN("rain"), SNOW("snow"), STORM("storm"), FOG("fog");

    companion object {
        fun fromCondition(raw: String?): ZeroGWeather {
            val s = raw.orEmpty().lowercase()
            return when {
                "storm" in s || "thunder" in s || "lightning" in s -> STORM
                "snow" in s || "blizzard" in s || "sleet" in s -> SNOW
                "rain" in s || "drizzle" in s || "shower" in s -> RAIN
                "fog" in s || "mist" in s || "haze" in s -> FOG
                "cloud" in s || "overcast" in s -> CLOUDY
                else -> CLEAR
            }
        }
    }
}

object ZeroGGreetings {
    private val timeEn = mapOf(
        ZeroGTimeOfDay.DAWN to "Good morning",
        ZeroGTimeOfDay.DAY to "Ready to build",
        ZeroGTimeOfDay.DUSK to "Good evening",
        ZeroGTimeOfDay.NIGHT to "Late-night flow",
    )
    private val timeDe = mapOf(
        ZeroGTimeOfDay.DAWN to "Guten Morgen",
        ZeroGTimeOfDay.DAY to "Bereit zum Bauen",
        ZeroGTimeOfDay.DUSK to "Guten Abend",
        ZeroGTimeOfDay.NIGHT to "Nachtschicht aktiv",
    )
    private val weatherEn = mapOf(
        ZeroGWeather.CLEAR to "Clear skies · smooth zero-G ahead",
        ZeroGWeather.CLOUDY to "Cloudy outside · sharp focus inside",
        ZeroGWeather.RAIN to "Rainy outside · cozy builds inside",
        ZeroGWeather.SNOW to "Snowfall outside · warm coffee inside",
        ZeroGWeather.STORM to "Storm vibes · shipping cleanly",
        ZeroGWeather.FOG to "Foggy outside · crisp diffs inside",
    )
    private val weatherDe = mapOf(
        ZeroGWeather.CLEAR to "Klarer Himmel · volle Gravitation voraus",
        ZeroGWeather.CLOUDY to "Wolkig draußen · Fokus drinnen",
        ZeroGWeather.RAIN to "Regen draußen · trocken & im Flow drinnen",
        ZeroGWeather.SNOW to "Schnee draußen · gemütlich coden",
        ZeroGWeather.STORM to "Gewitter draußen · PRs landen sauber",
        ZeroGWeather.FOG to "Nebel draußen · klare Logs drinnen",
    )
    private val seasonEn = mapOf(
        ZeroGSeason.WINTER to "Winter mode · Royal Cobalt",
        ZeroGSeason.SPRING to "Spring energy · Fresh builds",
        ZeroGSeason.SUMMER to "Summer vibes · Smooth flow",
        ZeroGSeason.AUTUMN to "Autumn focus · Clean code ahead",
    )
    private val seasonDe = mapOf(
        ZeroGSeason.WINTER to "Winter-Modus · Royal Cobalt",
        ZeroGSeason.SPRING to "Frühlings-Energie · Frische Builds",
        ZeroGSeason.SUMMER to "Sommer-Vibes · Alles im Flow",
        ZeroGSeason.AUTUMN to "Herbst-Fokus · Sauberer Code",
    )

    fun normalizeLang(raw: String?): String =
        if (raw.orEmpty().lowercase().trim().startsWith("de")) "de" else "en"

    fun buildGreetings(
        name: String = "",
        lang: String = "en",
        season: ZeroGSeason = ZeroGSeason.WINTER,
        time: ZeroGTimeOfDay = ZeroGTimeOfDay.DAY,
        weather: ZeroGWeather = ZeroGWeather.CLEAR,
    ): List<String> {
        val de = normalizeLang(lang) == "de"
        val cleanName = name.trim()
        val baseTime = (if (de) timeDe else timeEn)[time] ?: "Ready to build"
        val g1 = if (cleanName.isNotEmpty()) "$baseTime, $cleanName" else baseTime
        val g2 = (if (de) weatherDe else weatherEn)[weather].orEmpty()
        val g3 = (if (de) seasonDe else seasonEn)[season].orEmpty()
        return listOf(g1, g2, g3)
    }

    fun currentSeason(now: LocalDateTime = LocalDateTime.now()): ZeroGSeason = ZeroGSeason.fromMonth(now.monthValue)
    fun currentTimeOfDay(now: LocalDateTime = LocalDateTime.now()): ZeroGTimeOfDay = ZeroGTimeOfDay.fromHour(now.hour)
}
