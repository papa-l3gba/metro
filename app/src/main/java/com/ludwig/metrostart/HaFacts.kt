package com.ludwig.metrostart

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import kotlin.math.roundToInt

/**
 * What the Home Assistant live tile flips through, read from /api/states: alerts first (leaks,
 * smoke), then lights on (how many and which), doors, windows, locks, a person at the door,
 * motion, appliances running, media playing, curtains, fans, climate and the alarm. No weather. Each fact is one tile face: a big value, what it means, and which ones.
 * The tile used to have only a doors face and a lights face, and after every rebuild it started
 * on doors again, so it looked like it only ever showed the door (Ludwig).
 */
object HaFacts {

    class Fact(val key: String, val count: String, val what: String, val names: String)

    class Snapshot(val facts: List<Fact>, val error: String?)

    /** No address or token yet: the tile asks for them instead of showing the app's notifications. */
    const val SETUP = "setup"

    /** Blocking: call it off the main thread. */
    @JvmStatic
    fun fetch(c: Context): Snapshot {
        if (!HomeAssistant.configured(c)) return Snapshot(emptyList(), SETUP)
        var con: HttpURLConnection? = null
        return try {
            val conn = URL(HomeAssistant.url(c) + "/api/states").openConnection() as HttpURLConnection
            con = conn
            conn.connectTimeout = 6000
            conn.readTimeout = 10000
            conn.setRequestProperty("Authorization", "Bearer " + HomeAssistant.token(c))
            conn.setRequestProperty("Content-Type", "application/json")
            when (val code = conn.responseCode) {
                200 -> Unit
                401 -> return Snapshot(emptyList(), "token refused")
                else -> return Snapshot(emptyList(), "http $code")
            }
            val body = conn.inputStream.use { it.readBytes().toString(Charsets.UTF_8) }
            Snapshot(parse(JSONArray(body)), null)
        } catch (e: Exception) {
            Snapshot(emptyList(), e.message ?: e.javaClass.simpleName)
        } finally {
            con?.disconnect()
        }
    }

    /** The faces to show now; never empty, so the tile always has something to flip to. */
    @JvmStatic
    fun display(s: Snapshot?): List<Fact> {
        if (s == null) return listOf(Fact("wait", "…", "home assistant", ""))
        if (s.error == SETUP) return listOf(Fact("setup", "+", "connect your home", "settings > tiles > home assistant"))
        if (s.facts.isEmpty()) return listOf(Fact("error", "!", "home assistant", s.error ?: "nothing to show"))
        return s.facts
    }

    private class E(val id: String, val state: String, val name: String, val dc: String, val at: JSONObject?) {
        val domain = id.substringBefore('.')
    }

    private val ALERTS = mapOf(
        "moisture" to ("leak" to "leaks"),
        "smoke" to ("smoke alarm" to "smoke alarms"),
        "gas" to ("gas alarm" to "gas alarms"),
        "carbon_monoxide" to ("CO alarm" to "CO alarms"),
        "safety" to ("safety alert" to "safety alerts"),
    )
    private val DOORS = setOf("door", "garage_door", "opening")
    private val MOTION = setOf("motion", "occupancy", "presence")

    private fun parse(arr: JSONArray): List<Fact> {
        val all = ArrayList<E>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val id = o.optString("entity_id")
            if (id.isEmpty()) continue
            val at = o.optJSONObject("attributes")
            val name = at?.optString("friendly_name", "")?.trim().orEmpty().ifEmpty { id }
            all.add(E(id, o.optString("state"), name, at?.optString("device_class", "").orEmpty(), at))
        }
        val live = all.filter { it.state != "unavailable" && it.state != "unknown" }
        val out = ArrayList<Fact>()

        // alerts first: a leak or smoke matters more than anything else
        for ((dc, words) in ALERTS) {
            val on = names(live.filter { it.domain == "binary_sensor" && it.dc == dc && it.state == "on" })
            if (on.isNotEmpty()) out.add(Fact("alert_$dc", on.size.toString(), if (on.size == 1) words.first else words.second, on.joinToString(", ")))
        }

        // lights: how many are on and which (Ludwig: the main thing a home tile should say)
        val lightEs = live.filter { it.domain == "light" && it.at?.has("entity_id") != true }
            .ifEmpty { live.filter { it.domain == "light" } }
        if (lightEs.isNotEmpty()) {
            val on = names(lightEs.filter { it.state == "on" })
            out.add(
                if (on.isEmpty()) Fact("lights", "0", "lights on", "all ${lightEs.size} off")
                else Fact(
                    "lights", on.size.toString(), if (on.size == 1) "light on" else "lights on",
                    on.joinToString(", ") + " · ${lightEs.size - on.size} off",
                )
            )
        }

        // doors: which are open, or how many are all shut
        val doorEs = live.filter {
            (it.domain == "binary_sensor" && it.dc in DOORS) ||
                (it.domain == "cover" && it.dc in setOf("door", "garage", "gate"))
        }
        if (doorEs.isNotEmpty()) {
            val open = names(doorEs.filter { it.state == "on" || it.state == "open" || it.state == "opening" })
            out.add(
                if (open.isNotEmpty()) Fact("doors", open.size.toString(), if (open.size == 1) "door open" else "doors open", open.joinToString(", "))
                else Fact("doors", "0", "doors open", "all ${doorEs.size} closed")
            )
        }
        val windows = live.filter { it.domain == "binary_sensor" && it.dc == "window" && it.state == "on" }
        if (windows.isNotEmpty()) {
            val w = names(windows)
            out.add(Fact("windows", w.size.toString(), if (w.size == 1) "window open" else "windows open", w.joinToString(", ")))
        }

        // locks: what's unlocked, or all locked
        val lockEs = live.filter { it.domain == "lock" }
        if (lockEs.isNotEmpty()) {
            val open = names(lockEs.filter { it.state != "locked" })
            out.add(
                if (open.isNotEmpty()) Fact("locks", open.size.toString(), "unlocked", open.joinToString(", "))
                else Fact("locks", lockEs.size.toString(), if (lockEs.size == 1) "locked" else "all locked", names(lockEs).joinToString(", "))
            )
        }

        // a person at the door (camera detection) or motion in a room, only when there is some
        val people = live.filter {
            it.domain == "binary_sensor" && it.dc in MOTION && it.state == "on" && it.name.lowercase().contains("person")
        }.map { room(it.name).replace(Regex("(?i)\\s*person$"), "").ifEmpty { it.name } }.distinct()
        if (people.isNotEmpty()) out.add(Fact("person", people.size.toString(), "person seen", people.joinToString(", ")))
        val moving = live.filter {
            it.domain == "binary_sensor" && it.dc == "motion" && it.state == "on"
        }.map { room(it.name) }.distinct()
        if (moving.isNotEmpty()) out.add(Fact("motion", moving.size.toString(), "motion", moving.joinToString(", ")))

        // washer, dryer, dishwasher... while they run
        val running = live.filter { e ->
            e.state == "on" && e.domain == "binary_sensor" && e.dc in setOf("running", "power", "vibration", "") &&
                APPLIANCES.any { e.name.lowercase().contains(it) }
        }.map { appliance(it.name) }.distinct()
        if (running.isNotEmpty()) out.add(Fact("appliances", running.size.toString(), "running", running.joinToString(", ")))

        // what's playing in the house
        val playing = live.filter { it.domain == "media_player" && it.state == "playing" }
            .distinctBy { it.name }
            .map { p ->
                val t = p.at?.optString("media_title", "").orEmpty()
                if (t.isEmpty()) p.name else "${p.name}: $t"
            }
        if (playing.isNotEmpty()) out.add(Fact("media", playing.size.toString(), "playing", playing.joinToString(", ")))

        // curtains and blinds that are open
        val covers = live.filter {
            it.domain == "cover" && it.dc !in setOf("door", "garage", "gate") && (it.state == "open" || it.state == "opening")
        }
        if (covers.isNotEmpty()) {
            val c = names(covers)
            out.add(Fact("covers", c.size.toString(), "open", c.joinToString(", ")))
        }

        // fans and vacuums at work
        val fans = names(live.filter { it.domain == "fan" && it.state == "on" })
        if (fans.isNotEmpty()) out.add(Fact("fans", fans.size.toString(), if (fans.size == 1) "fan on" else "fans on", fans.joinToString(", ")))
        val vac = names(live.filter { it.domain == "vacuum" && (it.state == "cleaning" || it.state == "returning") })
        if (vac.isNotEmpty()) out.add(Fact("vacuum", vac.size.toString(), "cleaning", vac.joinToString(", ")))

        // heating or cooling that's running
        for (c in live.filter { it.domain == "climate" && it.state != "off" }) {
            val cur = c.at?.optDouble("current_temperature", Double.NaN) ?: Double.NaN
            val target = c.at?.optDouble("temperature", Double.NaN) ?: Double.NaN
            out.add(
                Fact(
                    "climate_${c.id}", if (cur.isNaN()) c.state else "${cur.roundToInt()}°",
                    c.state.replace('_', ' '),
                    if (target.isNaN()) c.name else "${c.name} · set to ${target.roundToInt()}°",
                )
            )
        }

        // alarm armed or not
        for (a in live.filter { it.domain == "alarm_control_panel" }) {
            out.add(Fact("alarm_${a.id}", if (a.state == "disarmed") "off" else "on", "alarm", "${a.name} · ${a.state.replace('_', ' ')}"))
        }

        // who's home: only worth a face when more than one person lives there
        val persons = live.filter { it.domain == "person" }
        if (persons.size > 1) {
            val home = persons.filter { it.state == "home" }
            val away = persons.filter { it.state != "home" }.joinToString(", ") { "${it.name} ${it.state.replace("not_home", "away")}" }
            out.add(
                Fact(
                    "people", home.size.toString(), "home",
                    listOf(names(home).joinToString(", "), away).filter { it.isNotEmpty() }.joinToString(" · ").ifEmpty { "nobody home" },
                )
            )
        }

        // no weather or room temperatures: Ludwig found outside temperature useless on a home tile
        return out
    }

    private val APPLIANCES = listOf("washer", "dryer", "dishwasher", "washing", "oven", "laundry")

    /** "Washer Running" -> "Washer", "Dryer Active" -> "Dryer". */
    private fun appliance(name: String): String {
        var n = name
        for (w in listOf(" running", " active", " vibration", " power", " status")) {
            if (n.lowercase().endsWith(w)) n = n.dropLast(w.length)
        }
        return n.trim().ifEmpty { name }
    }

    private fun names(l: List<E>): List<String> = l.map { it.name }.distinct().sortedWith(String.CASE_INSENSITIVE_ORDER)

    /** "Kitchen Temperature" -> "Kitchen", "Stairs Occupancy" -> "Stairs". */
    private fun room(name: String): String {
        var n = name
        for (w in listOf(" temperature", " occupancy", " motion", " presence", " sensor")) {
            while (n.lowercase().endsWith(w)) n = n.dropLast(w.length)
        }
        return n.trim().ifEmpty { name }
    }
}
