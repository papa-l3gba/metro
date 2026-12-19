package com.ludwig.metrostart

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.TextUtils
import android.text.style.StyleSpan
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView

/**
 * The back of a Windows Phone live tile: the app's newest messages (who it's from in bold, then
 * the message), one per flip, cycling through the last 2-3. Sized for medium (2x2), wide (4x2)
 * and large (4x4) tiles. The bottom right keeps a small white app glyph and the unread count;
 * wide and large tiles keep the app's name bottom left. "Hide message text" shows the count only.
 */
object NotifTile {

    private class Holder(
        val size: Char,
        val label: String,
        val col: LinearLayout,
        val title: TextView,
        val text: TextView,
        val stack: LinearLayout,
        val big: TextView,
        val bigSub: TextView,
        val count: TextView,
        val bodyLines: Int,
        val delivery: Boolean = false,
        val titleSp: Float = 17f,
    ) {
        var newestSig: String? = null
        var idx = 0
    }

    /**
     * [size] is the tile's size code (m, w, l, f). [icon] gives the small white glyph. [pkg] lets
     * the Amazon tile read its delivery messages as a package tile (AmazonInfo).
     */
    @JvmStatic
    @JvmOverloads
    fun page(ctx: Context, appLabel: String, density: Float, heightPx: Int, size: Char, icon: Drawable?, pkg: String? = null): FrameLayout {
        fun dp(v: Float) = (v * density).toInt()
        val large = size == 'l'
        val medium = size == 'm'
        // a touch bigger than before, for easier reading (Ludwig, Dec 11)
        val titleSp = if (large) 19f else if (medium) 15f else 17f
        val bodySp = if (large) 16f else if (medium) 14f else 15f
        val pad = if (medium) 10f else 12f
        val bottom = if (large) 30f else 26f
        // never more lines than fit above the bottom bar
        val hdp = heightPx / density
        val room = ((hdp - pad - bottom - titleSp * 1.4f) / (bodySp * 1.35f)).toInt()
        val want = if (large) 5 else if (medium) 2 else 3
        val bodyLines = want.coerceAtMost(room).coerceAtLeast(1)

        val p = FrameLayout(ctx)
        val col = LinearLayout(ctx)
        col.orientation = LinearLayout.VERTICAL
        col.setPadding(dp(pad), dp(pad - 2f), dp(pad), dp(bottom))
        val title = TextView(ctx)
        title.setTextColor(Color.WHITE)
        title.textSize = titleSp
        title.setSingleLine(true)
        title.ellipsize = TextUtils.TruncateAt.END
        title.typeface = Typeface.create("sans-serif", Typeface.BOLD)
        title.includeFontPadding = false
        val text = TextView(ctx)
        text.setTextColor(Color.WHITE)
        text.alpha = 0.9f
        text.textSize = bodySp
        text.typeface = Typeface.create("sans-serif", Typeface.NORMAL)
        text.setLineSpacing(0f, 1.05f)
        text.ellipsize = TextUtils.TruncateAt.END
        text.maxLines = bodyLines
        text.setPadding(0, dp(if (large) 6f else 3f), 0, 0)
        val stack = LinearLayout(ctx)
        stack.orientation = LinearLayout.VERTICAL
        stack.setPadding(0, dp(6f), 0, 0)
        stack.visibility = View.GONE
        // "hide message text": a big thin count, like Windows Phone
        val big = TextView(ctx)
        big.setTextColor(Color.WHITE)
        big.textSize = if (large) 64f else if (medium) 40f else 48f
        big.typeface = Typeface.create("sans-serif-light", Typeface.NORMAL)
        big.includeFontPadding = false
        big.visibility = View.GONE
        val bigSub = TextView(ctx)
        bigSub.setTextColor(Color.WHITE)
        bigSub.alpha = 0.9f
        bigSub.textSize = bodySp
        bigSub.setSingleLine(true)
        bigSub.ellipsize = TextUtils.TruncateAt.END
        bigSub.visibility = View.GONE
        col.addView(title)
        col.addView(text)
        col.addView(stack)
        col.addView(big)
        col.addView(bigSub)
        p.addView(col, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))

        if (!medium) {
            val lbl = TextView(ctx)
            lbl.text = appLabel
            lbl.setTextColor(Color.WHITE)
            lbl.textSize = 12f
            lbl.setSingleLine(true)
            lbl.ellipsize = TextUtils.TruncateAt.END
            lbl.setPadding(dp(8f), 0, dp(64f), dp(6f))
            p.addView(
                lbl, FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                    Gravity.BOTTOM or Gravity.START
                )
            )
        }
        // bottom right: small white glyph + unread count, where the tile's own count sits
        val bar = LinearLayout(ctx)
        bar.orientation = LinearLayout.HORIZONTAL
        bar.gravity = Gravity.CENTER_VERTICAL or Gravity.END
        val g = dp(16f)
        val glyph: Bitmap? = if (icon != null) runCatching { Glyphs.white(icon, g) }.getOrNull() else null
        if (glyph != null) {
            val iv = ImageView(ctx)
            iv.setImageBitmap(glyph)
            val lp = LinearLayout.LayoutParams(g, g)
            lp.marginEnd = dp(5f)
            lp.bottomMargin = dp(6f)
            bar.addView(iv, lp)
        }
        // same look and padding as the tile's own count, so it doesn't jump when the page flips
        val count = TextView(ctx)
        count.setTextColor(Color.WHITE)
        count.textSize = 14f
        count.typeface = Typeface.create("sans-serif", Typeface.NORMAL)
        count.includeFontPadding = false
        count.setPadding(0, dp(2f), dp(8f), dp(6f))
        NothingLook.badge(count) // same dot-matrix accent count as the tile's own
        bar.addView(count, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        p.addView(
            bar, FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM or Gravity.END
            )
        )
        val delivery = runCatching { AmazonInfo.isAmazon(pkg, appLabel) }.getOrDefault(false)
        p.tag = Holder(size, appLabel, col, title, text, stack, big, bigSub, count, bodyLines, delivery, titleSp)
        return p
    }

    /** True when [pkg] has a message newer than the one this page last led with. */
    @JvmStatic
    fun isNew(page: View, pkg: String?): Boolean {
        val h = page.tag as? Holder ?: return false
        val first = NotifStore.previews(pkg).firstOrNull() ?: return false
        return first.sig != h.newestSig
    }

    /**
     * Puts one of [pkg]'s messages on the page: the newest when a new one came, else (with
     * [advance]) the next one along. Returns false when there is nothing to show.
     */
    @JvmStatic
    fun fillFor(page: View, pkg: String?, unread: Int, hidden: Boolean, advance: Boolean): Boolean {
        val h = page.tag as? Holder ?: return false
        val list = NotifStore.previews(pkg)
        if (list.isEmpty()) return false
        val newest = list[0].sig
        if (newest != h.newestSig) {
            h.newestSig = newest
            h.idx = 0
        } else if (advance) {
            h.idx = (h.idx + 1) % list.size
        }
        h.idx = h.idx.coerceIn(0, list.size - 1)
        return runCatching { show(h, list[h.idx], unread, hidden) }.isSuccess
    }

    private fun show(h: Holder, item: NotifStore.Preview, unread: Int, hidden: Boolean) {
        h.count.text = if (unread <= 0) "" else if (unread > 99) "99+" else unread.toString()
        h.count.visibility = if (unread > 0) View.VISIBLE else View.GONE
        if (hidden) {
            h.title.visibility = View.GONE
            h.text.visibility = View.GONE
            h.stack.visibility = View.GONE
            val n = maxOf(unread, 1)
            h.big.text = n.toString()
            h.big.visibility = View.VISIBLE
            h.bigSub.text = if (n == 1) "new notification" else "new notifications"
            h.bigSub.visibility = View.VISIBLE
            return
        }
        h.big.visibility = View.GONE
        h.bigSub.visibility = View.GONE
        if (h.delivery && showDelivery(h, item)) return
        plainTitle(h)
        var title = stripLabel(item.title, h.label)
        var body = stripLabel(item.text, h.label)
        if (title.equals(h.label, ignoreCase = true)) title = ""
        if (body.equals(title, ignoreCase = true)) body = ""
        if (title.isEmpty() && body.isEmpty()) title = item.title.ifBlank { h.label }
        h.title.text = title
        h.title.visibility = if (title.isEmpty()) View.GONE else View.VISIBLE
        // a group chat on a large tile: the last few "sender: message" lines stacked
        val lines = item.lines.filter { it.second.isNotBlank() }
        if (h.size == 'l' && lines.size >= 2) {
            h.text.visibility = View.GONE
            h.stack.removeAllViews()
            val ctx = h.stack.context
            for ((who, what) in lines.takeLast(h.bodyLines)) {
                val tv = TextView(ctx)
                tv.setTextColor(Color.WHITE)
                tv.alpha = 0.9f
                tv.textSize = h.text.textSize / ctx.resources.displayMetrics.scaledDensity
                tv.setSingleLine(true)
                tv.ellipsize = TextUtils.TruncateAt.END
                tv.setPadding(0, 0, 0, (2 * ctx.resources.displayMetrics.density).toInt())
                val sb = SpannableStringBuilder()
                if (who.isNotBlank()) {
                    sb.append(who)
                    sb.setSpan(StyleSpan(Typeface.BOLD), 0, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                    sb.append("  ")
                }
                sb.append(what)
                tv.text = sb
                h.stack.addView(tv)
            }
            h.stack.visibility = View.VISIBLE
            return
        }
        h.stack.visibility = View.GONE
        h.text.text = body
        // no title: the message gets the title's line too
        h.text.maxLines = if (title.isEmpty()) h.bodyLines + 1 else h.bodyLines
        h.text.visibility = if (body.isEmpty()) View.GONE else View.VISIBLE
    }

    /** Back to the normal bold one-line title (a delivery page may have changed it). */
    private fun plainTitle(h: Holder) {
        if (!h.delivery) return
        h.title.textSize = h.titleSp
        h.title.typeface = Typeface.create("sans-serif", Typeface.BOLD)
        h.title.setSingleLine(true)
        h.title.maxLines = 1
    }

    /**
     * Amazon: a Windows Phone package tile, the delivery status big and thin ("arriving today"),
     * the item under it. False when the message isn't about an order: it shows as a plain message.
     */
    private fun showDelivery(h: Holder, item: NotifStore.Preview): Boolean {
        val status = AmazonInfo.status(item.title, item.text) ?: return false
        val large = h.size == 'l'
        val medium = h.size == 'm'
        h.title.setSingleLine(false)
        h.title.maxLines = if (large) 2 else if (medium) 2 else 1
        h.title.textSize = if (large) 32f else if (medium) 22f else 26f
        h.title.typeface = Typeface.create("sans-serif-light", Typeface.NORMAL)
        h.title.text = status
        h.title.visibility = View.VISIBLE
        h.stack.visibility = View.GONE
        // the item: the message text, else its title, never the status twice or "Amazon"
        var body = stripLabel(item.text, h.label)
        val t = stripLabel(item.title, h.label)
        if (body.isEmpty() || body.equals(status, ignoreCase = true)) body = t
        if (body.equals(h.label, ignoreCase = true)) body = ""
        h.text.text = body
        val spare = if (medium) 0 else 1
        h.text.maxLines = (h.bodyLines + spare - (h.title.maxLines - 1)).coerceAtLeast(1)
        h.text.visibility = if (body.isEmpty()) View.GONE else View.VISIBLE
        return true
    }

    /** "WhatsApp: hi" on the WhatsApp tile reads "hi": the tile already says which app it is. */
    private fun stripLabel(s: String, label: String): String {
        val t = s.trim()
        if (label.isBlank() || !t.startsWith(label, ignoreCase = true)) return t
        val rest = t.substring(label.length)
        val cut = rest.trimStart(' ', ':', '-', '·', '•', '|', '—', '–')
        // only a real prefix ("Gmail: ...", "Reddit - ..."), never part of a word
        return if (cut.length < rest.length && rest.firstOrNull()?.isLetterOrDigit() == false && cut.isNotBlank()) cut.trim() else t
    }
}
