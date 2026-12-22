package com.ludwig.metrostart

import android.content.SharedPreferences

/**
 * Serializes, parses, and migrates pinned Start tiles and custom tile colours without ever
 * discarding user customization across updates.
 */
object PinRepository {

    private val VALID_SIZES = setOf('s', 'm', 'w', 'l', 'f')

    @JvmStatic
    fun parsePins(raw: String?): MutableList<MainActivity.Pin> {
        val out = ArrayList<MainActivity.Pin>()
        if (raw.isNullOrEmpty()) return out
        for (part in raw.split(';')) {
            if (part.isEmpty()) continue
            val i = part.lastIndexOf('|')
            if (i <= 0 || i + 1 >= part.length) continue
            val key = part.substring(0, i)
            val size = part[i + 1]
            // never drop a saved tile: an unknown size becomes a medium tile
            out.add(MainActivity.Pin(key, if (size in VALID_SIZES) size else 'm'))
        }
        return out
    }

    @JvmStatic
    fun formatPins(pins: List<MainActivity.Pin>): String {
        val sb = StringBuilder()
        for (p in pins) {
            if (p.key.isNullOrEmpty()) continue
            sb.append(p.key).append('|').append(p.size).append(';')
        }
        return sb.toString()
    }

    @JvmStatic
    fun savedPinKeys(sp: SharedPreferences): Set<String> {
        val raw = sp.getString("pins", null) ?: return emptySet()
        val keys = HashSet<String>()
        for (p in parsePins(raw)) {
            keys.add(p.key)
            if (MainActivity.isFolder(p.key)) {
                sp.getString("fapps_" + p.key, "")?.split('\n')?.forEach { k ->
                    if (k.isNotEmpty()) keys.add(k)
                }
            }
        }
        return keys
    }

    @JvmStatic
    fun parseColors(raw: String?): MutableMap<String, Int> {
        val out = LinkedHashMap<String, Int>()
        if (raw.isNullOrEmpty()) return out
        for (part in raw.split(';')) {
            val i = part.lastIndexOf('=')
            if (i <= 0) continue
            try {
                out[part.substring(0, i)] = part.substring(i + 1).toLong(16).toInt()
            } catch (_: NumberFormatException) {
            }
        }
        return out
    }

    @JvmStatic
    fun formatColors(colors: Map<String, Int>): String {
        val sb = StringBuilder()
        for ((k, v) in colors) {
            sb.append(k).append('=').append(Integer.toHexString(v)).append(';')
        }
        return sb.toString()
    }

    @JvmStatic
    fun loadPins(act: MainActivity) {
        val sp = act.sp
        val pins = act.pins
        pins.clear()
        val s = sp.getString("pins", null)
        if (s == null) {
            defaultPins(act)
            sp.edit()
                .putBoolean("musicSeeded", true)
                .putBoolean("weatherSeeded", true)
                .putBoolean("clockNotifSeeded", true)
                .putBoolean("clockNotifSeeded2", true)
                .apply()
            savePins(act)
            return
        }
        pins.addAll(parsePins(s))

        if (!sp.getBoolean("musicSeeded", false)) {
            if (!act.isPinned(MainActivity.MUSIC)) pins.add(minOf(1, pins.size), MainActivity.Pin(MainActivity.MUSIC, 'w'))
            sp.edit().putBoolean("musicSeeded", true).apply()
            savePins(act)
        }
        if (!sp.getBoolean("peopleSeeded", false)) {
            if (!act.isPinned(MainActivity.PEOPLE)) {
                var at = 0
                for (i in pins.indices) if (pins[i].key == MainActivity.CLOCK) at = i + 1
                pins.add(minOf(at, pins.size), MainActivity.Pin(MainActivity.PEOPLE, 'm'))
            }
            sp.edit().putBoolean("peopleSeeded", true).apply()
            savePins(act)
        }
        if (!sp.getBoolean("meDaySeeded", false)) {
            var at = 0
            for (i in pins.indices) if (pins[i].key == MainActivity.CLOCK) at = i + 1
            if (!act.isPinned(MainActivity.ME)) pins.add(minOf(at, pins.size), MainActivity.Pin(MainActivity.ME, 'm'))
            if (!act.isPinned(MainActivity.PHOTOS)) pins.add(minOf(at + 1, pins.size), MainActivity.Pin(MainActivity.PHOTOS, 'm'))
            sp.edit().putBoolean("meDaySeeded", true).apply()
            savePins(act)
        }
        if (!sp.getBoolean("meSeeded2", false)) {
            if (!act.isPinned(MainActivity.ME)) {
                var at = 0
                for (i in pins.indices) if (pins[i].key == MainActivity.CLOCK) at = i + 1
                pins.add(minOf(at, pins.size), MainActivity.Pin(MainActivity.ME, 'w'))
            }
            sp.edit().putBoolean("meSeeded2", true).apply()
            savePins(act)
        }
        if (!sp.getBoolean("clockNotifSeeded", false)) {
            sp.edit().putBoolean("clockNotifSeeded", true).apply()
        }
        if (!sp.getBoolean("clockNotifSeeded2", false)) {
            try {
                if (ClockNotif.on(sp) && act.isPinned(MainActivity.CLOCK)) {
                    for (p in pins) {
                        if (p.key == MainActivity.CLOCK && p.size == 'l') {
                            p.size = 'f'
                            FreeGrid.anchorNext(MainActivity.CLOCK)
                        }
                    }
                    for (i in pins.indices.reversed()) if (pins[i].key == MainActivity.ME) pins.removeAt(i)
                }
                savePins(act)
            } catch (e: Exception) {
                CrashGuard.record("clock tile upgrade 2", e)
            }
            sp.edit().putBoolean("clockNotifSeeded2", true).apply()
        }
        for (i in pins.indices.reversed()) {
            if (pins[i].key == "day") {
                pins.removeAt(i)
                savePins(act)
            }
        }
        var hadWeather = false
        for (i in pins.indices.reversed()) {
            if (pins[i].key == MainActivity.WEATHER) {
                pins.removeAt(i)
                hadWeather = true
            }
        }
        if (hadWeather) {
            if (!act.isPinned(MainActivity.CLOCK)) pins.add(0, MainActivity.Pin(MainActivity.CLOCK, 'w'))
            savePins(act)
        }
    }

    /**
     * Android can keep two copies of the home screen open (one from the app icon, one from the
     * home button). They share the saved spots, but each has its own list of tiles in memory: the
     * older one placed tiles with their old sizes and scattered the layout for both (Dec 22).
     * Takes over the saved tiles when [pins] has other tiles or sizes. Every edit is saved before
     * Start is rebuilt, so the saved list is always the newest. Returns true when it changed.
     */
    @JvmStatic
    fun syncPins(sp: SharedPreferences, pins: MutableList<MainActivity.Pin>): Boolean {
        val raw = runCatching { sp.getString("pins", null) }.getOrNull() ?: return false
        val saved = parsePins(raw)
        if (saved.isEmpty() && raw.isNotEmpty()) return false // unreadable: never drop the tiles on screen
        // the order alone doesn't matter: every tile has its own spot
        val same = saved.size == pins.size &&
            saved.map { it.key to it.size }.toSet() == pins.map { it.key to it.size }.toSet()
        if (same) return false
        pins.clear()
        pins.addAll(saved)
        return true
    }

    @JvmStatic
    fun savePins(act: MainActivity) {
        act.sp.edit().putString("pins", formatPins(act.pins)).apply()
    }

    @JvmStatic
    fun defaultPins(act: MainActivity) {
        val pins = act.pins
        pins.clear()
        pins.add(MainActivity.Pin(MainActivity.CLOCK, 'w'))
        pins.add(MainActivity.Pin(MainActivity.PEOPLE, 'm'))
        val music = MainActivity.Pin(MainActivity.MUSIC, 'w')
        pins.add(music)
        val used = HashSet<String>()
        act.sp.edit().putBoolean("peopleSeeded", true).apply()
        val core = PhoneDefaults.corePackages(act)
        for (k in core.indices) {
            for (e in act.apps) {
                if (e.pkg != core[k] || !used.add(e.key)) continue
                pins.add(MainActivity.Pin(e.key, if (k < 4) 's' else if (k < 6) 'm' else 's'))
                break
            }
            if (k == 1) {
                pins.remove(music)
                pins.add(music)
            }
        }
        for (p in MainActivity.PREFERRED) {
            for (e in act.apps) {
                if (e.pkg == p && used.add(e.key)) pins.add(MainActivity.Pin(e.key, 'm'))
            }
        }
        for (e in act.apps) {
            if (pins.size >= 15) break
            if (used.add(e.key)) pins.add(MainActivity.Pin(e.key, 's'))
        }
    }
}
