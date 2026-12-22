package com.ludwig.metrostart

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SportFactsTest {

    private val now = 1_800_000_000_000L
    private fun live(sport: String, type: String, detail: String, clock: String, ageMin: Int = 0) =
        SportFacts.live(sport, type, detail, clock, now - ageMin * 60_000L, now)

    @Test
    fun `the minute runs on between answers but not past the half`() {
        assertEquals("61'", live("soccer", "STATUS_SECOND_HALF", "61'", "61'"))
        assertEquals("63'", live("soccer", "STATUS_SECOND_HALF", "61'", "61'", 2))
        assertEquals("45'", live("soccer", "STATUS_FIRST_HALF", "44'", "44'", 4))
        assertEquals("90'", live("soccer", "STATUS_SECOND_HALF", "89'", "89'", 4))
        assertEquals("45'+2'", live("soccer", "STATUS_FIRST_HALF", "45'+2'", "45'+2'", 1))
    }

    @Test
    fun `breaks and other sports say where the game is`() {
        assertEquals("half time", live("soccer", "STATUS_HALFTIME", "HT", "45'"))
        assertEquals("penalties", live("soccer", "STATUS_SHOOTOUT", "PENS", "120'"))
        assertEquals("0:41 · 2nd", live("hockey", "STATUS_IN_PROGRESS", "0:41 - 2nd", "0:41"))
        assertEquals("top 5th", live("baseball", "STATUS_IN_PROGRESS", "Top 5th", "0:00"))
        assertEquals("half time", live("basketball", "STATUS_HALFTIME", "Halftime", "0.0"))
    }

    @Test
    fun `a postponed game is not a 0-0 final`() {
        assertEquals("postponed", SportFacts.calledOff("STATUS_POSTPONED", "Postponed"))
        assertEquals("cancelled", SportFacts.calledOff("STATUS_CANCELED", "Canceled"))
        assertNull(SportFacts.calledOff("STATUS_FULL_TIME", "FT"))
        assertEquals("final", SportFacts.finished("FT"))
        assertEquals("final · penalties", SportFacts.finished("FT-Pens"))
        assertEquals("final · extra time", SportFacts.finished("AET"))
        assertEquals("final · ot", SportFacts.finished("Final/OT"))
    }

    private fun goal(team: String, name: String, at: String, more: String = "") =
        """{"scoringPlay":true,"team":{"id":"$team"},"clock":{"displayValue":"$at"},"athletesInvolved":[{"shortName":"$name"}]$more}"""

    @Test
    fun `scorers are read per side and grouped`() {
        val comp = JSONObject(
            """{"details":[${goal("359", "C. Tzolis", "7'")},{"scoringPlay":false,"yellowCard":true},
            ${goal("360", "B. Fernandes", "45'+4'", ",\"penaltyKick\":true")},${goal("359", "Pedri", "49'")},
            ${goal("360", "B. Fernandes", "52'")},${goal("359", "X. Kick", "120'", ",\"shootout\":true")}]}""",
        )
        val (h, a) = SportFacts.sides(SportFacts.goals(comp), "359", "360", 2)
        assertEquals("Tzolis 7'\nPedri 49'", SportFacts.scorers(h, 2))
        assertEquals("Fernandes 45'+4' (p), 52'", SportFacts.scorers(a, 2))
        assertEquals("+2 more", SportFacts.scorers(h, 1))
        assertTrue(SportFacts.goals(JSONObject("{}")).isEmpty())
    }

    @Test
    fun `an own goal lands on the side it counts for, however it is listed`() {
        val own = ",\"ownGoal\":true"
        // listed under the scorer's own club (2), counts for club 1
        val byClub = SportFacts.goals(JSONObject("""{"details":[${goal("2", "A. Oops", "10'", own)}]}"""))
        assertEquals(1, SportFacts.sides(byClub, "1", "2", 1).first.size)
        // listed under the club it counts for
        val byGain = SportFacts.goals(JSONObject("""{"details":[${goal("1", "A. Oops", "10'", own)}]}"""))
        assertEquals(1, SportFacts.sides(byGain, "1", "2", 1).first.size)
        assertEquals("Oops 10' (og)", SportFacts.scorers(byGain, 2))
    }

    @Test
    fun `team colours always carry white text and stay apart`() {
        val arsenal = TeamTint.hex("e20520")
        val united = TeamTint.hex("da020e")
        val alt = TeamTint.hex("4169E1")
        val p = TeamTint.pair(arsenal, united, alt) ?: error("no colours")
        assertNotEquals(p, TeamTint.pair(arsenal, united, null))
        for (hex in listOf("ffffff", "fdb71a", "000000", "e20520", "0606fa", "00ff00")) {
            val q = TeamTint.pair(TeamTint.hex(hex), null, null) ?: error("no colours")
            assertTrue(hex, TeamTint.luminance(q.first) <= 0.141)
        }
        assertNull(TeamTint.pair(null, null, null))
        assertNull(TeamTint.hex(""))
        assertNull(TeamTint.hex("null"))
    }
}
