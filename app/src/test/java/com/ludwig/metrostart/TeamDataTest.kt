package com.ludwig.metrostart

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Answers cut down from ESPN's real ones, plus the ways they come back incomplete. */
class TeamDataTest {

    @Test
    fun `football leaders give goals and assists with the club`() {
        val json = JSONObject(
            """{"stats":[
            {"name":"goalsLeaders","leaders":[
              {"displayValue":"Matches: 16, Goals: 22","value":22.0,"athlete":{"id":"231050","displayName":"Raphinha","jersey":"11",
                "team":{"id":"83","name":"Barcelona","color":"990000","logos":[{"href":"https://a.espncdn.com/x.png"}]}}},
              {"displayValue":"Matches: 1, Goals: 0","value":0.0,"athlete":{"id":"2","displayName":"No Goals"}},
              {"value":3.0},
              {"value":3.0,"athlete":{"id":"3","displayName":null}}]},
            {"name":"assistsLeaders","leaders":[{"displayValue":"Matches: 15, Assists: 11","value":11.0,"athlete":{"id":"4","displayName":"Lamine Yamal"}}]}]}""",
        )
        val b = TeamData.boards("soccer", json)
        assertEquals(listOf("goals", "assists"), b.map { it.title })
        val top = b[0].leaders.single()
        assertEquals(listOf("Raphinha", "83", "Barcelona", "22", "990000"), listOf(top.name, top.teamId, top.team, top.value, top.color))
        assertEquals("11", b[1].leaders.single().value)
        assertEquals("", b[1].leaders.single().teamId)
    }

    @Test
    fun `other sports read leaders categories and keep short values`() {
        val json = JSONObject(
            """{"leaders":{"categories":[
            {"name":"pointsPerGame","leaders":[{"displayValue":"36.1","value":36.136,"athlete":{"id":"1","displayName":"Luka Doncic",
              "headshot":{"href":"https://a.espncdn.com/h.png"}},"team":{"id":"13","name":"Lakers"}}]},
            {"name":"steals","leaders":[]}]}}""",
        )
        val l = TeamData.boards("basketball", json).single().leaders.single()
        assertEquals("36.1", l.value)
        assertEquals("Lakers", l.team)
        assertEquals("https://a.espncdn.com/h.png", l.photo)
        val mlb = JSONObject("""{"leaders":{"categories":[{"name":"avg","leaders":[{"displayValue":"179-567, 42 HR","value":0.3157,"athlete":{"displayName":"A"}}]}]}}""")
        assertEquals(".316", TeamData.boards("baseball", mlb).single().leaders.single().value)
    }

    @Test
    fun `answers without leaders or players are just empty`() {
        assertTrue(TeamData.boards("soccer", JSONObject("""{"status":"success"}""")).isEmpty())
        assertTrue(TeamData.squad(JSONObject("{}")).isEmpty())
    }

    @Test
    fun `a flat squad is grouped by position, keepers first, with the season's numbers`() {
        val json = JSONObject(
            """{"athletes":[
            {"id":"1","displayName":"Striker","jersey":"9","position":{"name":"Forward"},"statistics":{"splits":{"categories":[
               {"stats":[{"name":"appearances","value":16.0}]},{"stats":[{"name":"totalGoals","value":1.0},{"name":"goalAssists","value":0.0}]}]}}},
            {"id":"2","displayName":"Keeper","jersey":"1","age":34,"position":{"name":"Goalkeeper"}},
            {"id":"3","displayName":"","position":{"name":"Forward"}}]}""",
        )
        val s = TeamData.squad(json)
        assertEquals(listOf("goalkeepers", "forwards"), s.map { it.first })
        assertEquals("age 34", s[0].second.single().line)
        assertEquals("16 games · 1 goal", s[1].second.single().line)
    }

    @Test
    fun `a grouped squad keeps its groups`() {
        val json = JSONObject("""{"athletes":[{"position":"Left Wings","items":[{"id":"5","displayName":"X","position":{"displayName":"Left Wing"},"age":22}]},{"position":"specialTeam","items":[{"displayName":"Y"}]}]}""")
        assertEquals(listOf("left wings", "special team"), TeamData.squad(json).map { it.first })
        assertEquals("left wing · age 22", TeamData.squad(json)[0].second.single().line)
    }

    @Test
    fun `the table slice stays inside the table`() {
        val rows = (1..20).toList()
        assertEquals(listOf(1, 2, 3, 4, 5), TeamData.around(rows, 0))
        assertEquals(listOf(8, 9, 10, 11, 12), TeamData.around(rows, 9))
        assertEquals(listOf(16, 17, 18, 19, 20), TeamData.around(rows, 19))
        assertEquals(listOf(1, 2), TeamData.around(listOf(1, 2), 1))
        assertTrue(TeamData.around(rows, -1).isEmpty())
    }

    @Test
    fun `results use the winner flag, then the score`() {
        fun side(score: String?, won: Boolean = false) = SportsPage.Side("1", "x", score, null, won)
        assertEquals("W", TeamPage.result(side("1", true), side("1")))
        assertEquals("L", TeamPage.result(side("0"), side("2", true)))
        assertEquals("W", TeamPage.result(side("3"), side("2")))
        assertEquals("D", TeamPage.result(side("2"), side("2")))
        assertEquals("D", TeamPage.result(side(null), side(null)))
    }

    @Test
    fun `places read as words`() {
        assertEquals(listOf("1st", "2nd", "3rd", "4th", "11th", "12th", "13th", "21st", "112th"), listOf(1, 2, 3, 4, 11, 12, 13, 21, 112).map { TeamData.ordinal(it) })
    }
}
