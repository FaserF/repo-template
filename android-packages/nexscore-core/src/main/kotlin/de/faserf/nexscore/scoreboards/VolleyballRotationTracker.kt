// SPDX-License-Identifier: MIT
package de.faserf.nexscore.scoreboards

/** Pure-JVM 6-zone indoor volleyball rotation & substitution tracker. */
data class VolleyballSubstitution(
    val zone: Int,
    val outJersey: String,
    val inJersey: String,
)

data class VolleyballLineupState(
    val zones: List<String> = listOf("1", "2", "3", "4", "5", "6"), // Index 0 = Zone I (server)
    val substitutionsUsed: Int = 0,
    val maxSubstitutionsPerSet: Int = 6,
    val history: List<VolleyballSubstitution> = emptyList(),
) {
    val serverJersey: String get() = zones.firstOrNull().orEmpty()
}

class VolleyballRotationTracker(
    private val initialTeamA: List<String> = listOf("1", "2", "3", "4", "5", "6"),
    private val initialTeamB: List<String> = listOf("1", "2", "3", "4", "5", "6"),
) {
    var teamA: VolleyballLineupState = VolleyballLineupState(initialTeamA.take(6))
        private set
    var teamB: VolleyballLineupState = VolleyballLineupState(initialTeamB.take(6))
        private set

    fun rotateClockwise(isTeamA: Boolean) {
        val current = if (isTeamA) teamA else teamB
        if (current.zones.size < 2) return
        // Standard volleyball rotation: Zone II -> Zone I (server), III -> II, ..., I -> VI.
        val nextZones = current.zones.drop(1) + current.zones.first()
        val updated = current.copy(zones = nextZones)
        if (isTeamA) teamA = updated else teamB = updated
    }

    fun substitute(isTeamA: Boolean, zone1To6: Int, inJersey: String): Boolean {
        val idx = zone1To6 - 1
        val current = if (isTeamA) teamA else teamB
        if (idx !in current.zones.indices || current.substitutionsUsed >= current.maxSubstitutionsPerSet) return false
        val outJersey = current.zones[idx]
        val nextZones = current.zones.toMutableList().apply { this[idx] = inJersey.trim() }
        val updated = current.copy(
            zones = nextZones,
            substitutionsUsed = current.substitutionsUsed + 1,
            history = current.history + VolleyballSubstitution(zone1To6, outJersey, inJersey.trim()),
        )
        if (isTeamA) teamA = updated else teamB = updated
        return true
    }

    fun resetSet() {
        teamA = teamA.copy(substitutionsUsed = 0, history = emptyList())
        teamB = teamB.copy(substitutionsUsed = 0, history = emptyList())
    }
}
