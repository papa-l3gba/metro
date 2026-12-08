package com.ludwig.metrostart

import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.content.res.Resources
import android.graphics.Bitmap
import android.graphics.drawable.Drawable
import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlPullParserFactory

/**
 * Per-tile icons. Each tile can override the global icon style:
 *  - "white"            clean monochrome Metro glyph
 *  - "color"            the full-colour app icon (or the global icon pack's icon)
 *  - "pack:<pkg>/<name>" one specific icon from any installed icon pack
 * No override means the global settings (white icons on/off, global icon pack) apply.
 */
object TileIcons {

    const val WHITE = "white"
    const val COLOR = "color"
    private const val PACK = "pack:"

    fun prefKey(tileKey: String): String = "icon_$tileKey"

    fun override(sp: SharedPreferences, tileKey: String): String? = sp.getString(prefKey(tileKey), null)

    fun set(sp: SharedPreferences, tileKey: String, value: String?) {
        if (value == null) sp.edit().remove(prefKey(tileKey)).apply()
        else sp.edit().putString(prefKey(tileKey), value).apply()
    }

    fun packValue(pack: String, drawable: String): String = "$PACK$pack/$drawable"

    /** The glyph bitmap for a tile, or null (the caller then draws the app's first letter). */
    fun render(pm: PackageManager, icon: Drawable?, size: Int, override: String?, globalWhite: Boolean): Bitmap? {
        if (override != null && override.startsWith(PACK)) {
            val rest = override.substring(PACK.length)
            val slash = rest.indexOf('/')
            if (slash > 0) {
                val d = packDrawable(pm, rest.substring(0, slash), rest.substring(slash + 1))
                if (d != null) return Glyphs.original(d, size)
            }
        }
        val d = icon ?: return null
        val white = when (override) {
            WHITE -> true
            COLOR -> false
            else -> globalWhite
        }
        return if (white) Glyphs.white(d, size) else Glyphs.original(d, size)
    }

    fun packDrawable(pm: PackageManager, pack: String, name: String): Drawable? = try {
        val r = pm.getResourcesForApplication(pack)
        var id = r.getIdentifier(name, "drawable", pack)
        if (id == 0) id = r.getIdentifier(name, "mipmap", pack)
        if (id == 0) null else r.getDrawable(id, null)
    } catch (e: Exception) {
        null
    } catch (e: OutOfMemoryError) {
        null
    }

    /**
     * Every icon a pack offers, by drawable name. Packs list them in res/xml/drawable.xml;
     * packs without it still list every themed app in appfilter.xml.
     */
    fun packIcons(pm: PackageManager, pack: String): List<String> {
        val res: Resources = try {
            pm.getResourcesForApplication(pack)
        } catch (e: Exception) {
            return emptyList()
        }
        val out = LinkedHashSet<String>()
        readItems(res, pack, "drawable", "drawable", out)
        if (out.isEmpty()) readItems(res, pack, "appfilter", "drawable", out)
        return out.toList()
    }

    /** The drawable names [pack] uses for the app component "pkg/cls" (shown first in the picker). */
    fun suggestions(pm: PackageManager, pack: String, pkg: String, cls: String): List<String> {
        val res: Resources = try {
            pm.getResourcesForApplication(pack)
        } catch (e: Exception) {
            return emptyList()
        }
        val out = LinkedHashSet<String>()
        val parser = openXml(res, pack, "appfilter") ?: return emptyList()
        try {
            var ev = parser.eventType
            while (ev != XmlPullParser.END_DOCUMENT) {
                if (ev == XmlPullParser.START_TAG && parser.name == "item") {
                    val comp = parser.getAttributeValue(null, "component") ?: ""
                    val draw = parser.getAttributeValue(null, "drawable")
                    if (draw != null && comp.contains("{$pkg/")) out.add(draw)
                }
                ev = parser.next()
            }
        } catch (e: Exception) {
            // a broken pack: show what we have
        }
        return out.toList()
    }

    private fun readItems(res: Resources, pack: String, file: String, attr: String, out: MutableSet<String>) {
        val parser = openXml(res, pack, file) ?: return
        try {
            var ev = parser.eventType
            while (ev != XmlPullParser.END_DOCUMENT) {
                if (ev == XmlPullParser.START_TAG && parser.name == "item") {
                    parser.getAttributeValue(null, attr)?.let { if (it.isNotEmpty()) out.add(it) }
                }
                ev = parser.next()
            }
        } catch (e: Exception) {
            // keep what was read
        }
    }

    private fun openXml(res: Resources, pack: String, name: String): XmlPullParser? {
        val id = res.getIdentifier(name, "xml", pack)
        if (id != 0) {
            return try {
                res.getXml(id)
            } catch (e: Exception) {
                null
            }
        }
        return try {
            val input = res.assets.open("$name.xml")
            XmlPullParserFactory.newInstance().newPullParser().apply { setInput(input, "utf-8") }
        } catch (e: Exception) {
            null
        }
    }
}
