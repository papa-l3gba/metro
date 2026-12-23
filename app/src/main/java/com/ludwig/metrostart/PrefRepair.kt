package com.ludwig.metrostart

import android.content.SharedPreferences

/**
 * Runs before anything reads the settings. A value saved by an older build in a type the
 * current build no longer expects (an int where a string is read now, and so on) would make
 * every start crash; only that one value is removed, so its default comes back. Everything
 * else (tiles, their spots, colours, settings) is left exactly as it is.
 */
object PrefRepair {

    private enum class T { STRING, INT, LONG, BOOLEAN, FLOAT, SET }

    private val TYPES: Map<String, T> = mapOf(
        "accent" to T.INT, "albumAccent" to T.BOOLEAN, "askedAudio" to T.BOOLEAN, "askedCal" to T.BOOLEAN,
        "badges" to T.BOOLEAN, "colors" to T.STRING, "accentTiles" to T.STRING, "cols" to T.INT, "covers" to T.BOOLEAN,
        "dock" to T.BOOLEAN, "glance" to T.BOOLEAN, "glass" to T.BOOLEAN, "gridVersion" to T.INT,
        "iconPack" to T.STRING, "lastArtist" to T.STRING, "lastKey" to T.STRING, "lastPlayer" to T.STRING,
        "lastTitle" to T.STRING, "liveSpeed" to T.INT, "meDaySeeded" to T.BOOLEAN, "meQuote" to T.STRING,
        "meSeeded2" to T.BOOLEAN, "mixed" to T.BOOLEAN, "modern" to T.BOOLEAN, "motion" to T.BOOLEAN,
        "musicSeeded" to T.BOOLEAN, "notifTiles" to T.BOOLEAN, "peopleSeeded" to T.BOOLEAN,
        "photoBucket" to T.STRING, "photoBucketName" to T.STRING, "pins" to T.STRING, "players" to T.SET,
        "roundMusicButtons" to T.BOOLEAN, "slideSec" to T.INT, "tileSee" to T.INT,
        "tileSeeBeforeAmoled" to T.INT, "wall" to T.STRING, "wallBeforeAmoled" to T.STRING,
        "weatherSeeded" to T.BOOLEAN, "whiteIcons" to T.BOOLEAN, "windowTiles" to T.BOOLEAN,
        "wxAt" to T.LONG, "wxCity" to T.STRING, "wxCode" to T.INT, "wxDay" to T.BOOLEAN, "wxF" to T.BOOLEAN,
        "wxHigh" to T.FLOAT, "wxLat" to T.FLOAT, "wxLon" to T.FLOAT, "wxLow" to T.FLOAT, "wxTemp" to T.FLOAT,
        "wxDaily" to T.STRING,
        // sports, start spots, Material You, YouTube
        "sportTeams" to T.STRING, "sportLeagues" to T.STRING, "sportTabKey" to T.STRING,
        "sportMineOnly" to T.BOOLEAN, "sportFighters" to T.STRING, "tilePos" to T.STRING,
        "accentYou" to T.BOOLEAN, "ytSubs" to T.STRING,
        // look options: tile turn animation, background parallax, thin tile font
        "tilesTurn" to T.BOOLEAN, "parallax" to T.BOOLEAN, "thinFont" to T.BOOLEAN,
        // nothing style (Nothing OS look), dark or light
        "eggTaps" to T.INT, "arcGame" to T.STRING, "nothing" to T.BOOLEAN, "nothingLight" to T.BOOLEAN, "nothingSquare" to T.BOOLEAN,
        // clock tile as the big notification tile
        // app list order and opened fresh installs
        "startLocked" to T.BOOLEAN, "appOpens" to T.STRING, "appTop" to T.BOOLEAN, "hiddenApps" to T.SET,
        "appSort" to T.STRING, "appNewOpened" to T.SET,
        // authentic Windows Phone look options
        "tileCorners" to T.STRING, "drawerAccentSquares" to T.BOOLEAN,
        "dockStyle" to T.STRING, "slideAnim" to T.STRING, "gridGap" to T.STRING,
        "clockClassic" to T.BOOLEAN, "clockSky" to T.BOOLEAN, "clockNotifSeeded" to T.BOOLEAN, "clockNotifSeeded2" to T.BOOLEAN,
    )

    private fun typeOf(v: Any?): T? = when (v) {
        is String -> T.STRING
        is Int -> T.INT
        is Long -> T.LONG
        is Boolean -> T.BOOLEAN
        is Float -> T.FLOAT
        is Set<*> -> T.SET
        else -> null
    }

    /** Removes only the values saved in the wrong type. Returns the keys it removed. */
    @JvmStatic
    fun repair(sp: SharedPreferences): List<String> {
        val all = runCatching { sp.all }.getOrNull() ?: return emptyList()
        val bad = all.filter { (k, v) ->
            val want = TYPES[k] ?: return@filter false
            typeOf(v) != want
        }.keys.toList()
        if (bad.isNotEmpty()) {
            val ed = sp.edit()
            for (k in bad) ed.remove(k)
            ed.commit()
            CrashGuard.record("settings", IllegalStateException("reset saved value(s) of the wrong type: $bad"))
        }
        return bad
    }
}
