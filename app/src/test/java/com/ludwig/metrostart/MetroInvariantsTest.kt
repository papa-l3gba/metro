package com.ludwig.metrostart

import android.content.SharedPreferences
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class MetroInvariantsTest {

    // ------------------------------------------------------------------ ServerUrl security

    @Test
    fun `public domain defaults to https and never falls back to http`() {
        assertEquals("https://ha.example.com", ServerUrl.normalizeSaved("ha.example.com/", false))
        assertEquals(listOf("https://photos.example.com"), ServerUrl.candidates("photos.example.com/api/", stripApiSuffix = true))
        assertEquals(listOf("https://myhome.duckdns.org:8123"), ServerUrl.candidates("myhome.duckdns.org:8123", stripApiSuffix = false))
    }

    @Test
    fun `private LAN and Tailscale hosts allow http fallback while explicit schemes stay fixed`() {
        assertTrue(ServerUrl.isPrivateHost("192.168.1.42"))
        assertTrue(ServerUrl.isPrivateHost("10.0.0.5"))
        assertTrue(ServerUrl.isPrivateHost("172.20.1.9"))
        assertTrue(ServerUrl.isPrivateHost("100.90.12.3")) // Tailscale CGNAT
        assertTrue(ServerUrl.isPrivateHost("homeassistant.local"))
        assertFalse(ServerUrl.isPrivateHost("8.8.8.8"))
        assertFalse(ServerUrl.isPrivateHost("172.32.0.1"))
        assertFalse(ServerUrl.isPrivateHost("photos.example.com"))

        assertEquals(
            listOf("https://192.168.1.42:2283", "http://192.168.1.42:2283"),
            ServerUrl.candidates("192.168.1.42:2283/api", stripApiSuffix = true),
        )
        assertEquals("http://homeassistant.local:8123", ServerUrl.normalizeSaved("homeassistant.local:8123/", false))
        assertEquals(listOf("https://192.168.1.42:2283"), ServerUrl.candidates("https://192.168.1.42:2283", stripApiSuffix = true))
    }

    @Test
    fun `redirect resolution supports chained relative paths and blocks https downgrade or cross-host token leak`() {
        val step1 = ServerUrl.resolveRedirect("https://api.github.com/repos/a/b/releases/assets/1", "/relative/step1", requireSameHost = false)
        assertEquals("https://api.github.com/relative/step1", step1)
        val step2 = ServerUrl.resolveRedirect(step1, "step2.apk", requireSameHost = false)
        assertEquals("https://api.github.com/relative/step2.apk", step2)

        assertThrows(SecurityException::class.java) {
            ServerUrl.resolveRedirect("https://ha.example.com/api/states", "http://ha.example.com/api/states", requireSameHost = true)
        }
        assertThrows(SecurityException::class.java) {
            ServerUrl.resolveRedirect("https://ha.example.com/api/states", "https://attacker.example.com/api/states", requireSameHost = true)
        }
    }

    // ------------------------------------------------------------------ Backup & PrefRepair

    @Test
    fun `backup preserves StringSet and primitives while filtering secret keys`() {
        val input = linkedMapOf<String, Any?>(
            "pins" to "clock|w;music|w;",
            "cols" to 6,
            "wxAt" to 1734567890123L,
            "wxTemp" to 21.5f,
            "wxBad" to Float.NaN,
            "nothing" to true,
            "players" to linkedSetOf("com.spotify.music", "com.maxmpz.audioplayer"),
            "lastKey" to "keep-me",
            "sportTabKey" to "esp.1",
            "haToken" to "super-secret-bearer",
            "immich_key" to "super-secret-immich",
            "custom_api_key" to "super-secret-api",
        )
        val json = Backup.serializePrefs(input)
        assertFalse(json.has("haToken"))
        assertFalse(json.has("immich_key"))
        assertFalse(json.has("custom_api_key"))
        assertFalse(json.has("wxBad"))
        assertTrue(json.has("lastKey"))
        assertTrue(json.has("sportTabKey"))

        val restored = Backup.deserializePrefs(json)
        assertEquals("clock|w;music|w;", restored["pins"])
        assertEquals(6, restored["cols"])
        assertEquals(1734567890123L, restored["wxAt"])
        assertEquals(21.5f, restored["wxTemp"] as Float, 0.0001f)
        assertEquals(true, restored["nothing"])
        assertEquals(setOf("com.spotify.music", "com.maxmpz.audioplayer"), restored["players"])
    }

    @Test
    fun `PrefRepair removes only wrong-typed keys and leaves valid layout and dynamic keys untouched`() {
        val sp = FakeSharedPreferences(
            mutableMapOf(
                "pins" to 999, // wrong type (should be String)
                "cols" to "six", // wrong type (should be Int)
                "accent" to 0xFF1BA1E2.toInt(),
                "players" to setOf("com.spotify.music"),
                "still_clock" to true, // dynamic per-tile key not in TYPES: must survive
                "fapps_folder:1" to "a/b\nc/d", // dynamic folder key: must survive
            )
        )
        val removed = PrefRepair.repair(sp)
        assertEquals(setOf("pins", "cols"), removed.toSet())
        assertFalse(sp.contains("pins"))
        assertFalse(sp.contains("cols"))
        assertEquals(0xFF1BA1E2.toInt(), sp.all["accent"])
        assertEquals(setOf("com.spotify.music"), sp.all["players"])
        assertEquals(true, sp.all["still_clock"])
        assertEquals("a/b\nc/d", sp.all["fapps_folder:1"])
    }

    // ------------------------------------------------------------------ PinRepository

    @Test
    fun `PinRepository roundtrips pins and custom ARGB colours losslessly`() {
        val pins = listOf(
            MainActivity.Pin("clock", 'w'),
            MainActivity.Pin("com.spotify.music/com.spotify.music.MainActivity#10", 'm'),
            MainActivity.Pin("widget:42", 'l'),
            MainActivity.Pin("people", 's'),
        )
        val formatted = PinRepository.formatPins(pins)
        val parsed = PinRepository.parsePins(formatted)
        assertEquals(4, parsed.size)
        assertEquals("com.spotify.music/com.spotify.music.MainActivity#10", parsed[1].key)
        assertEquals('m', parsed[1].size)

        val colors = linkedMapOf(
            "clock" to 0xFFE51400.toInt(),
            "com.spotify.music/.Main" to 0xFF1DB954.toInt(),
        )
        val parsedColors = PinRepository.parseColors(PinRepository.formatColors(colors))
        assertEquals(colors, parsedColors)
    }

    @Test
    fun `PinRepository never drops a saved tile with an unknown size`() {
        val parsed = PinRepository.parsePins("clock|w;com.app/.Main|z;people|s;")
        assertEquals(3, parsed.size)
        assertEquals("com.app/.Main", parsed[1].key)
        assertEquals('m', parsed[1].size)
    }

    // ------------------------------------------------------------------ Corners

    @Test
    fun `small round corners work in the windows style and auto stays square`() {
        val before = Corners.preset
        val style = Corners.styleRound
        try {
            Corners.styleRound = false
            Corners.preset = "auto"
            assertEquals(0f, Corners.tileDp(), 0f)
            assertEquals(false, Corners.round())
            Corners.preset = "small"
            assertEquals(8f, Corners.tileDp(), 0f)
            assertEquals(5f, Corners.innerDp(), 0f)
            assertEquals(true, Corners.round())
            // a value from another version falls back to the style's own corners
            Corners.preset = "unknown"
            assertEquals(0f, Corners.tileDp(), 0f)
        } finally {
            Corners.preset = before
            Corners.styleRound = style
        }
    }

    // ------------------------------------------------------------------ TilePacker & FreeGrid

    @Test
    fun `TilePacker packs mixed tile sizes across 4, 6, and 8 columns without overlaps or empty middle rows`() {
        val sizes = listOf('w', 's', 's', 'm', 's', 's', 'w', 'l', 's', 'm', 'f')
        for (cols in listOf(4, 6, 8)) {
            val spans = sizes.map { s -> intArrayOf(TileGrid.spanW(s, cols), TileGrid.spanH(s)) }
            val pos = TilePacker.pack(spans, cols)
            assertEquals(spans.size, pos.size)
            assertNoOverlapAndAligned(spans, pos, cols)
        }
    }

    @Test
    fun `FreeGrid drag and resize keep all tiles in bounds and non-overlapping`() {
        val sp = FakeSharedPreferences()
        val cols = 6
        val keys = listOf("clock", "a", "b", "c", "d", "music", "photos")
        val spans = mutableListOf(
            intArrayOf(4, 2),
            intArrayOf(1, 1),
            intArrayOf(1, 1),
            intArrayOf(1, 1),
            intArrayOf(1, 1),
            intArrayOf(6, 2),
            intArrayOf(2, 2),
        )
        val initial = FreeGrid.layout(sp, keys, spans, cols)
        assertNoOverlapAndAligned(spans, initial, cols)

        // Drag "photos" onto row 0, col 0 (where "clock" sits)
        FreeGrid.beginDrag()
        FreeGrid.dragTo(keys, spans, cols, "photos", 0, 0)
        FreeGrid.endDrag()
        val afterDrag = FreeGrid.layout(sp, keys, spans, cols)
        assertArrayEquals(intArrayOf(0, 0), afterDrag[keys.indexOf("photos")])
        assertNoOverlapAndAligned(spans, afterDrag, cols)

        // Resize "photos" to large 4x4 anchored in place
        spans[keys.indexOf("photos")] = intArrayOf(4, 4)
        FreeGrid.anchorNext("photos")
        val afterResize = FreeGrid.layout(sp, keys, spans, cols)
        assertNoOverlapAndAligned(spans, afterResize, cols)
    }

    @Test
    fun `an older copy of Start takes over the saved sizes and leaves every tile on its spot`() {
        // Ludwig's Start, Dec 22: claude, gmail and home assistant were made smaller in the other copy
        val keys = listOf("spotify", "photos", "gpt", "gemini", "firefox", "deepseek", "reddit", "claude", "gmail", "ha", "radio", "whatsapp")
        val spots = listOf(0 to 0, 0 to 1, 0 to 2, 0 to 3, 0 to 4, 1 to 0, 1 to 1, 1 to 2, 1 to 3, 2 to 0, 2 to 2, 2 to 4)
        fun pinsOf(sizes: String) = keys.indices.map { MainActivity.Pin(keys[it], sizes[it]) }.toMutableList()
        fun layout(sp: SharedPreferences, pins: List<MainActivity.Pin>) = FreeGrid.layout(
            sp, pins.map { it.key }, pins.map { intArrayOf(TileGrid.spanW(it.size, 6), TileGrid.spanH(it.size)) }, 6,
        ).map { it[0] to it[1] }

        val sp = FakeSharedPreferences()
        val newest = pinsOf("ssssmssssmmm")
        sp.edit().putString("pins", PinRepository.formatPins(newest))
            .putString("tilePos", "6#" + keys.indices.joinToString("") { "${keys[it]}|${spots[it].first}|${spots[it].second};" }).apply()
        assertEquals(spots, layout(sp, newest))

        val older = pinsOf("ssssmssmmwmm")
        assertTrue(PinRepository.syncPins(sp, older))
        assertEquals(PinRepository.formatPins(newest), PinRepository.formatPins(older))
        assertEquals(spots, layout(sp, older))
        assertEquals(spots, layout(sp, newest))
    }

    @Test
    fun `syncPins never drops tiles and ignores a different order`() {
        val sp = FakeSharedPreferences()
        val pins = mutableListOf(MainActivity.Pin("a", 's'), MainActivity.Pin("b", 'm'))
        assertFalse(PinRepository.syncPins(sp, pins)) // nothing saved yet
        sp.edit().putString("pins", "broken").apply()
        assertFalse(PinRepository.syncPins(sp, pins))
        sp.edit().putString("pins", "b|m;a|s;").apply()
        assertFalse(PinRepository.syncPins(sp, pins))
        assertEquals(listOf("a", "b"), pins.map { it.key })
    }

    @Test
    fun `undo puts tiles, spots and folders back and survives broken data`() {
        val sp = FakeSharedPreferences()
        sp.edit().putString("pins", "a|m;folder:1|m;").putString("tilePos", "6#a|0|0;folder:1|0|2;")
            .putString("fapps_folder:1", "x\ny").putString("fname_folder:1", "games").apply()
        val before = StartUndo.capture(sp)!!
        // the folder is unpacked and a tile moved
        sp.edit().putString("pins", "a|s;x|m;y|m;").putString("tilePos", "6#a|4|1;x|0|0;y|0|2;")
            .remove("fapps_folder:1").remove("fname_folder:1").apply()
        val store = FakeSharedPreferences()
        StartUndo.push(store, before)
        assertTrue(StartUndo.restore(sp, StartUndo.pop(store)!!))
        assertEquals(before, StartUndo.capture(sp))
        assertEquals("games", sp.getString("fname_folder:1", null))
        assertEquals(null, StartUndo.pop(store))

        assertFalse(StartUndo.restore(sp, "broken"))
        assertFalse(StartUndo.restore(sp, "[]"))
        assertEquals(before, StartUndo.capture(sp)) // unreadable: Start stays as it is
        // spots of another column count are not used
        sp.edit().putString("tilePos", "8#a|2|2;").apply()
        assertTrue(StartUndo.restore(sp, before))
        assertEquals("8#a|2|2;", sp.getString("tilePos", null))
        // only the newest steps are kept
        for (i in 1..StartUndo.MAX + 3) StartUndo.push(store, "s$i")
        assertEquals(StartUndo.MAX, StartUndo.steps(store).size)
        assertEquals("s${StartUndo.MAX + 3}", StartUndo.pop(store))
    }

    @Test
    fun `app search forgives accents and typos and puts the best match first`() {
        val apps = listOf("Calculator", "Fenêtres", "Gmail", "Google Maps", "Maps Go", "Home Assistant", "WhatsApp", "YouTube", "YouTube Music")
        fun find(q: String, used: Map<String, Float> = emptyMap()) = AppSearch.find(apps, q, { it }, { used[it] ?: 0f })
        assertEquals("YouTube", find("yuotube").first())
        assertEquals(listOf("WhatsApp"), find("watsap"))
        assertEquals(listOf("Fenêtres"), find("fenetr"))
        assertEquals(listOf("Fenêtres"), find("FENÊ"))
        assertEquals(listOf("Maps Go", "Google Maps"), find("maps"))
        assertEquals(listOf("Google Maps"), find("gogle maps"))
        assertEquals(listOf("Gmail", "Google Maps"), find("gm"))
        assertEquals(listOf("Home Assistant"), find("homeass"))
        assertEquals(listOf("YouTube Music", "YouTube"), find("you", mapOf("YouTube Music" to 3f)))
        assertEquals(emptyList<String>(), find("zzzz"))
        assertEquals(emptyList<String>(), find(" "))
    }

    @Test
    fun `most used apps need a few opens and skip apps that are gone`() {
        val sp = FakeSharedPreferences()
        fun open(vararg keys: String) = keys.forEach { AppUse.count(sp, it) }
        open("a", "b", "c", "a", "b", "gone", "gone", "gone")
        assertEquals(emptyList<String>(), AppUse.top(sp) { it != "gone" })
        open("c", "a")
        assertEquals(listOf("a", "c", "b"), AppUse.top(sp) { it != "gone" })
        sp.edit().putString("appOpens", "x=;=3;y=NaN;;ok=2").apply()
        assertEquals(mapOf("ok" to 2f), AppUse.scores(sp))
    }

    @Test
    fun `birthdays are read in every way phones save them`() {
        val today = java.time.LocalDate.of(2026, 12, 28)
        assertEquals(0L to 36, PeopleNews.daysUntil("1990-12-28", today))
        assertEquals(1L to null, PeopleNews.daysUntil("--12-29", today))
        assertEquals(5L to 27, PeopleNews.daysUntil("20000102", today))
        assertEquals(364L to 37, PeopleNews.daysUntil("1990-12-27", today))
        assertEquals(1L to null, PeopleNews.daysUntil("1604-12-29", today))
        assertEquals(3L to 5, PeopleNews.daysUntil("2021-12-31T00:00:00Z", today))
        assertEquals(1L, PeopleNews.daysUntil("2000-02-29", java.time.LocalDate.of(2027, 2, 27))?.first)
        for (bad in listOf("", "hello", "1990-13-01", "12/28/1990")) assertEquals(null, PeopleNews.daysUntil(bad, today))
        assertEquals("Mum", PeopleNews.whoCalled("Missed call", "Mum"))
        assertEquals("Mum", PeopleNews.whoCalled("Mum", "Appel manqué"))
        assertEquals("", PeopleNews.whoCalled("2 missed calls", ""))
    }

    private fun assertNoOverlapAndAligned(spans: List<IntArray>, pos: List<IntArray>, cols: Int) {
        val maxRow = pos.indices.maxOf { i -> pos[i][0] + spans[i][1] }
        val grid = Array(maxRow) { IntArray(cols) { -1 } }
        for (i in spans.indices) {
            val r = pos[i][0]
            val c = pos[i][1]
            val w = spans[i][0].coerceAtMost(cols)
            val h = spans[i][1]
            assertTrue("row >= 0", r >= 0)
            assertTrue("col in bounds: c=$c w=$w cols=$cols", c >= 0 && c + w <= cols)
            if (w >= 2 || h >= 2) {
                assertEquals("big tile row snapped to 2x2 grid", 0, r % 2)
                assertEquals("big tile col snapped to 2x2 grid", 0, c % 2)
            }
            for (rr in r until r + h) {
                for (cc in c until c + w) {
                    assertEquals("overlap at ($rr, $cc)", -1, grid[rr][cc])
                    grid[rr][cc] = i
                }
            }
        }
        for (rr in 0 until maxRow) {
            assertTrue("row $rr should not be completely empty", grid[rr].any { it != -1 })
        }
    }

    private class FakeSharedPreferences(
        private val data: MutableMap<String, Any?> = LinkedHashMap()
    ) : SharedPreferences {
        override fun getAll(): MutableMap<String, *> = LinkedHashMap(data)
        override fun getString(key: String?, defValue: String?): String? = (data[key] as? String) ?: defValue
        @Suppress("UNCHECKED_CAST")
        override fun getStringSet(key: String?, defValues: MutableSet<String>?): MutableSet<String>? =
            (data[key] as? Set<String>)?.toMutableSet() ?: defValues
        override fun getInt(key: String?, defValue: Int): Int = (data[key] as? Int) ?: defValue
        override fun getLong(key: String?, defValue: Long): Long = (data[key] as? Long) ?: defValue
        override fun getFloat(key: String?, defValue: Float): Float = (data[key] as? Float) ?: defValue
        override fun getBoolean(key: String?, defValue: Boolean): Boolean = (data[key] as? Boolean) ?: defValue
        override fun contains(key: String?): Boolean = data.containsKey(key)
        override fun edit(): SharedPreferences.Editor = EditorImpl()
        override fun registerOnSharedPreferenceChangeListener(l: SharedPreferences.OnSharedPreferenceChangeListener?) {}
        override fun unregisterOnSharedPreferenceChangeListener(l: SharedPreferences.OnSharedPreferenceChangeListener?) {}

        private inner class EditorImpl : SharedPreferences.Editor {
            private val staged = LinkedHashMap<String, Any?>()
            private val removals = HashSet<String>()
            private var clearAll = false

            override fun putString(key: String, value: String?): SharedPreferences.Editor = apply { staged[key] = value }
            override fun putStringSet(key: String, values: MutableSet<String>?): SharedPreferences.Editor =
                apply { staged[key] = values?.toSet() }
            override fun putInt(key: String, value: Int): SharedPreferences.Editor = apply { staged[key] = value }
            override fun putLong(key: String, value: Long): SharedPreferences.Editor = apply { staged[key] = value }
            override fun putFloat(key: String, value: Float): SharedPreferences.Editor = apply { staged[key] = value }
            override fun putBoolean(key: String, value: Boolean): SharedPreferences.Editor = apply { staged[key] = value }
            override fun remove(key: String): SharedPreferences.Editor = apply { removals.add(key); staged.remove(key) }
            override fun clear(): SharedPreferences.Editor = apply { clearAll = true; staged.clear(); removals.clear() }
            override fun commit(): Boolean {
                if (clearAll) data.clear()
                for (k in removals) data.remove(k)
                for ((k, v) in staged) {
                    if (v == null) data.remove(k) else data[k] = v
                }
                return true
            }
            override fun apply() {
                commit()
            }
        }
    }
}
