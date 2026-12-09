package com.ludwig.metrostart

import android.content.SharedPreferences

/**
 * "Apply the icon pack to every tile": clears each tile's own icon choice so all tiles follow
 * the chosen pack. The cleared choices are saved, so "undo" brings them back. Apps the pack
 * doesn't cover are drawn as a plain white glyph on the tile colour, so every tile matches.
 */
object IconPackAll {

    private const val UNDO = "iconOverridesUndo"
    private const val SEP = '\t'

    /** Whether an app's glyph is drawn white: the white style, or an app the active pack doesn't cover. */
    fun white(whiteIcons: Boolean, packOn: Boolean, themed: Boolean): Boolean =
        whiteIcons || (packOn && !themed)

    fun applyToAll(sp: SharedPreferences) {
        val prefix = TileIcons.prefKey("")
        val saved = sp.all.entries
            .filter { it.key.startsWith(prefix) && it.value is String }
            .map { "${it.key}$SEP${it.value}" }
        if (saved.isEmpty()) return
        val ed = sp.edit()
        saved.forEach { ed.remove(it.substringBefore(SEP)) }
        ed.putString(UNDO, saved.joinToString("\n"))
        ed.apply()
    }

    fun canUndo(sp: SharedPreferences): Boolean = !sp.getString(UNDO, null).isNullOrEmpty()

    fun undo(sp: SharedPreferences) {
        val text = sp.getString(UNDO, null) ?: return
        val ed = sp.edit()
        text.lineSequence().forEach { line ->
            val i = line.indexOf(SEP)
            if (i > 0) ed.putString(line.substring(0, i), line.substring(i + 1))
        }
        ed.remove(UNDO)
        ed.apply()
    }
}
