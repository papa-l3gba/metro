package com.ludwig.metrostart

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView

/**
 * The back of a Windows Phone live tile: the newest notification of the tile's app (who it's
 * from, then the message), with the app's name in the bottom-left corner.
 */
object NotifTile {

    private class Holder(val title: TextView, val text: TextView) {
        var shownKey: String? = null
    }

    fun page(ctx: Context, appLabel: String, density: Float, heightPx: Int, wide: Boolean): FrameLayout {
        fun dp(v: Float) = (v * density).toInt()
        val p = FrameLayout(ctx)
        val col = LinearLayout(ctx)
        col.orientation = LinearLayout.VERTICAL
        col.setPadding(dp(10f), dp(8f), dp(10f), dp(24f))
        val title = TextView(ctx)
        title.setTextColor(Color.WHITE)
        title.textSize = if (wide) 17f else 15f
        title.setSingleLine(true)
        title.ellipsize = TextUtils.TruncateAt.END
        title.typeface = Typeface.create("sans-serif", Typeface.NORMAL)
        title.includeFontPadding = false
        val text = TextView(ctx)
        text.setTextColor(Color.WHITE)
        text.alpha = 0.88f
        text.textSize = if (wide) 14f else 13f
        text.typeface = Typeface.create("sans-serif-light", Typeface.NORMAL)
        text.setLineSpacing(0f, 1.05f)
        text.ellipsize = TextUtils.TruncateAt.END
        val hdp = heightPx / density
        text.maxLines = ((hdp - 58f) / 17f).toInt().coerceIn(1, 10)
        text.setPadding(0, dp(3f), 0, 0)
        col.addView(title)
        col.addView(text)
        p.addView(col, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        val lbl = TextView(ctx)
        lbl.text = appLabel
        lbl.setTextColor(Color.WHITE)
        lbl.textSize = 12f
        lbl.setSingleLine(true)
        lbl.ellipsize = TextUtils.TruncateAt.END
        lbl.setPadding(dp(8f), 0, dp(30f), dp(6f))
        p.addView(
            lbl, FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM or Gravity.START
            )
        )
        p.tag = Holder(title, text)
        return p
    }

    /** Puts [item] on the page. Returns true when it is a different notification than before. */
    fun fill(page: View, item: NotifStore.Item): Boolean {
        val h = page.tag as? Holder ?: return false
        h.title.text = item.title.ifBlank { item.text }
        h.text.text = if (item.title.isBlank()) "" else item.text
        val changed = h.shownKey != item.key + item.time
        h.shownKey = item.key + item.time
        return changed
    }

    fun shown(page: View): String? = (page.tag as? Holder)?.shownKey
}
