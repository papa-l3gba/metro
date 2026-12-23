package com.ludwig.metrostart

import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.View
import android.view.ViewGroup
import android.view.animation.DecelerateInterpolator
import android.widget.BaseAdapter
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.ScrollView
import android.widget.TextView
import java.util.Locale

/**
 * Virtualized A-to-Z app drawer and universal search list using [ListView] + [BaseAdapter].
 * Replaces the old non-virtualized ScrollView + LinearLayout so cold start, background package
 * updates, and typing in search only bind the ~12 rows visible on screen instead of inflating
 * 300+ views synchronously on the UI thread.
 */
class AppDrawerController(private val act: MainActivity) {

    private sealed interface RowItem {
        class Letter(val ch: Char) : RowItem
        class App(val entry: MainActivity.AppEntry) : RowItem
        class SectionHeader(val text: String, val empty: Boolean = false) : RowItem
        class Setting(val page: UniversalSearch.SettingPage) : RowItem
        class Contact(val contact: UniversalSearch.Contact) : RowItem
        class Top(val apps: List<MainActivity.AppEntry>) : RowItem
    }

    private companion object {
        const val TYPE_LETTER = 0
        const val TYPE_APP = 1
        const val TYPE_SECTION = 2
        const val TYPE_SETTING = 3
        const val TYPE_CONTACT = 4
        const val TYPE_TOP = 5
        const val TYPE_COUNT = 6
    }

    private val items = ArrayList<RowItem>(256)
    private val letterPositions = HashMap<Char, Int>()
    private val adapter = DrawerAdapter()

    val listView: ListView = ListView(act).apply {
        divider = null
        dividerHeight = 0
        selector = ColorDrawable(Color.TRANSPARENT)
        cacheColorHint = Color.TRANSPARENT
        isVerticalScrollBarEnabled = false
        overScrollMode = View.OVER_SCROLL_NEVER
        clipToPadding = false
        setPadding(act.dp(16f), act.dp(2f), act.dp(16f), act.dp(40f))
        Squish.attach(this, true)
        this.adapter = this@AppDrawerController.adapter
    }

    fun matches(q: String): List<MainActivity.AppEntry> {
        val used = AppUse.scores(act.sp)
        return AppSearch.find(HiddenApps.shown(act), q, { it.label.orEmpty() }, { used[it.key] ?: 0f })
    }

    /** The keys in the "most used" row right now. */
    private var topKeys: List<String> = emptyList()

    /** The "most used" row (AppUse.kt), above the list while nothing is typed. */
    private fun addTop() {
        topKeys = AppUse.top(act.sp) { act.byKey.containsKey(it) && !HiddenApps.isHidden(act, it) }
        val apps = topKeys.mapNotNull { act.byKey[it] }
        if (apps.isEmpty()) return
        items.add(RowItem.SectionHeader("most used"))
        items.add(RowItem.Top(apps))
    }

    /** Another app made it into the "most used" row: show it, if the list isn't being searched. */
    fun refreshTop() {
        if (act.query().isNotEmpty()) return
        if (AppUse.top(act.sp) { act.byKey.containsKey(it) && !HiddenApps.isHidden(act, it) } != topKeys) rebuild()
    }

    fun rebuild() {
        NothingChrome.appsHeader(act) // nothing styles: dot-matrix header and mono search box
        val q = act.query()
        letterPositions.clear()
        if (q.isNotEmpty()) {
            val appMatches = matches(q)
            val settingMatches = UniversalSearch.matchSettings(q)
            buildSearchItems(appMatches, emptyList(), settingMatches)
            adapter.notifyDataSetChanged()
            listView.post { AppListMotion.cascade(listView) }
            UniversalSearch.searchContactsAsync(act, q) { people ->
                if (act.query() != q) return@searchContactsAsync
                if (people.isNotEmpty()) {
                    buildSearchItems(appMatches, people, settingMatches)
                    adapter.notifyDataSetChanged()
                }
            }
            return
        }

        UniversalSearch.cancelPendingSearch()
        AppNews.refresh(act)
        items.clear()
        addTop()
        if (AppNews.newestFirst(act)) {
            // newest installed first: one plain list, no letters
            for (e in AppNews.ordered(act)) items.add(RowItem.App(e))
            adapter.notifyDataSetChanged()
            return
        }
        var last = 0.toChar()
        for (e in HiddenApps.shown(act)) {
            val ch = letterOf(e)
            if (ch != last) {
                last = ch
                letterPositions[ch] = items.size
                items.add(RowItem.Letter(ch))
            }
            items.add(RowItem.App(e))
        }
        adapter.notifyDataSetChanged()
    }

    private fun buildSearchItems(
        apps: List<MainActivity.AppEntry>,
        contacts: List<UniversalSearch.Contact>,
        settings: List<UniversalSearch.SettingPage>,
    ) {
        items.clear()
        if (apps.isNotEmpty()) {
            items.add(RowItem.SectionHeader("apps"))
            for (e in apps) items.add(RowItem.App(e))
        }
        if (contacts.isNotEmpty()) {
            items.add(RowItem.SectionHeader("contacts"))
            for (c in contacts) items.add(RowItem.Contact(c))
        }
        if (settings.isNotEmpty()) {
            items.add(RowItem.SectionHeader("settings"))
            for (s in settings) items.add(RowItem.Setting(s))
        }
        if (items.isEmpty()) {
            items.add(RowItem.SectionHeader("nothing found", empty = true))
        }
    }

    /** Recolours visible rows in place when the live theme/album accent changes. */
    fun repaint() {
        adapter.notifyDataSetChanged()
    }

    fun resetScroll() {
        if (items.isNotEmpty()) {
            listView.setSelectionFromTop(0, listView.paddingTop)
        }
    }

    fun followPage(fr: Float, w: Int) {
        AppListMotion.followList(listView, fr, w)
    }

    fun showJumpGrid() {
        act.hideKeyboard()
        val dlg = act.newOverlay()
        val letters = "#ABCDEFGHIJKLMNOPQRSTUVWXYZ"
        val screenW = act.resources.displayMetrics.widthPixels
        val per = 4
        val g = act.dp(8f)
        val s = (screenW - 2 * act.dp(20f) - (per - 1) * g) / per

        val col = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(act.dp(20f), act.dp(20f), act.dp(20f), act.dp(20f))
        }
        var row: LinearLayout? = null
        for (i in letters.indices) {
            if (i % per == 0) {
                row = LinearLayout(act)
                col.addView(row)
            }
            val ch = letters[i]
            val pos = letterPositions[ch]
            val has = pos != null
            val t = TextView(act).apply {
                text = ch.toString().lowercase(Locale.ROOT)
                textSize = 30f
                typeface = TileFont.light(this) ?: Typeface.create("sans-serif-light", Typeface.NORMAL)
                gravity = Gravity.BOTTOM or Gravity.START
                setPadding(act.dp(8f), 0, 0, act.dp(4f))
                setTextColor(if (has) Color.WHITE else 0xFF4A4A4A.toInt())
                if (NothingLook.enabled) {
                    setTextColor(if (has) AccentText.readable(NothingLook.RED) else 0xFF4A4A4A.toInt())
                    background = TileCorners.solid(
                        if (has) 0xFF232323.toInt() else 0xFF111111.toInt(),
                        Corners.inner(act.density),
                        if (has) maxOf(1, (act.density * 0.8f).toInt()) else 0,
                        0xFF333333.toInt(),
                    )
                    NothingLook.dotsFont(this)?.let { typeface = it }
                } else {
                    val r = Corners.inner(act.density)
                    val bg = if (has) act.accent else 0xFF1A1A1A.toInt()
                    if (r > 0f) background = TileLook.roundSolid(bg, r)
                    else setBackgroundColor(bg)
                }
                if (pos != null) {
                    setOnClickListener { v ->
                        v.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                        dlg.dismiss()
                        listView.setSelectionFromTop(pos, listView.paddingTop)
                    }
                }
            }
            val lp = LinearLayout.LayoutParams(s, s)
            lp.setMargins(0, 0, if (i % per == per - 1) 0 else g, g)
            row?.addView(t, lp)
            t.cameraDistance = 8000f * act.density
            t.alpha = 0f
            t.rotationX = -80f
            t.animate().alpha(1f).rotationX(0f).setStartDelay(i * 8L).setDuration(190)
                .setInterpolator(DecelerateInterpolator(1.6f)).start()
        }
        val sv = ScrollView(act).apply { addView(col) }
        act.showOverlay(dlg, sv)
    }

    private fun letterOf(e: MainActivity.AppEntry): Char {
        val ch = if (e.label.isEmpty()) '#' else e.label[0].uppercaseChar()
        return if (ch in 'A'..'Z') ch else '#'
    }

    private class AppHolder(
        val row: LinearLayout,
        val box: FrameLayout,
        val glyphImg: ImageView,
        val glyphLetter: TextView,
        val name: TextView,
        val fresh: TextView,
    )

    private class ContactHolder(
        val row: LinearLayout,
        val box: FrameLayout,
        val initial: TextView,
        val photo: ImageView,
        val name: TextView,
    )

    private class SettingHolder(
        val row: LinearLayout,
        val box: FrameLayout,
        val name: TextView,
    )

    private inner class DrawerAdapter : BaseAdapter() {

        override fun getCount(): Int = items.size

        override fun getItem(position: Int): Any = items[position]

        override fun getItemId(position: Int): Long = position.toLong()

        override fun getViewTypeCount(): Int = TYPE_COUNT

        override fun getItemViewType(position: Int): Int = when (items[position]) {
            is RowItem.Letter -> TYPE_LETTER
            is RowItem.App -> TYPE_APP
            is RowItem.SectionHeader -> TYPE_SECTION
            is RowItem.Setting -> TYPE_SETTING
            is RowItem.Contact -> TYPE_CONTACT
            is RowItem.Top -> TYPE_TOP
        }

        private fun resetMotion(v: View) {
            if (v.translationX != 0f) v.translationX = 0f
            if (v.translationY != 0f) v.translationY = 0f
            if (v.alpha != 1f) v.alpha = 1f
        }

        override fun getView(position: Int, convertView: View?, parent: ViewGroup?): View {
            return when (val item = items[position]) {
                is RowItem.Letter -> bindLetter(item.ch, convertView)
                is RowItem.App -> bindApp(item.entry, convertView)
                is RowItem.SectionHeader -> bindSection(item, convertView)
                is RowItem.Setting -> bindSetting(item.page, convertView)
                is RowItem.Contact -> bindContact(item.contact, convertView)
                is RowItem.Top -> bindTop(item.apps, convertView)
            }
        }

        private fun bindLetter(ch: Char, convertView: View?): View {
            val row: LinearLayout
            val box: TextView
            if (convertView is LinearLayout && convertView.childCount == 1 && convertView.getChildAt(0) is TextView) {
                row = convertView
                box = row.getChildAt(0) as TextView
            } else {
                row = LinearLayout(act).apply {
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(0, act.dp(12f), 0, act.dp(4f))
                    tag = AppListMotion.LETTER_ROW_TAG
                }
                box = TextView(act).apply {
                    textSize = 28f
                    gravity = Gravity.BOTTOM or Gravity.START
                    setPadding(act.dp(6f), 0, 0, act.dp(2f))
                    setOnClickListener { showJumpGrid() }
                }
                row.addView(box, LinearLayout.LayoutParams(act.dp(50f), act.dp(50f)))
            }
            resetMotion(row)
            box.text = ch.toString().lowercase(Locale.ROOT)
            if (NothingLook.enabled) {
                act.nothingLetter(box)
            } else {
                box.setTextColor(AccentText.readable(act.accent))
                box.typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                val border = GradientDrawable().apply {
                    setStroke(act.dp(3f), AccentText.readable(act.accent))
                    val r = Corners.inner(act.density)
                    if (r > 0f) cornerRadius = r
                }
                box.background = border
            }
            return row
        }

        private fun bindApp(e: MainActivity.AppEntry, convertView: View?): View {
            val holder = (convertView?.tag as? AppHolder) ?: createAppHolder()
            resetMotion(holder.row)
            act.paintListBox(holder.box, act.listColor(e), e.key)
            val g = act.dp(32f)
            val bmp = act.renderGlyphBitmap(e, g, true)
            if (bmp != null) {
                holder.glyphImg.setImageBitmap(bmp)
                holder.glyphImg.colorFilter = null
                holder.glyphImg.visibility = View.VISIBLE
                holder.glyphLetter.visibility = View.GONE
            } else {
                holder.glyphLetter.text = if (e.label.isEmpty()) "?" else e.label.substring(0, 1).uppercase(Locale.getDefault())
                holder.glyphLetter.setTextColor(Color.WHITE)
                holder.glyphLetter.setTextSize(TypedValue.COMPLEX_UNIT_PX, g * 0.8f)
                holder.glyphLetter.visibility = View.VISIBLE
                holder.glyphImg.visibility = View.GONE
            }
            holder.name.text = e.label
            applyRowFont(holder.name)
            bindFresh(holder.fresh, AppNews.isNew(e))
            holder.row.setOnClickListener {
                act.hideKeyboard()
                act.launch(e, holder.box)
            }
            holder.row.setOnLongClickListener {
                act.showAppMenu(e)
                true
            }
            return holder.row
        }

        /** The most used apps side by side: the same squares as the list, each with its name under it. */
        private fun bindTop(apps: List<MainActivity.AppEntry>, convertView: View?): View {
            val row = (convertView as? LinearLayout) ?: LinearLayout(act).apply {
                setPadding(0, act.dp(4f), 0, act.dp(6f))
            }
            resetMotion(row)
            row.removeAllViews()
            for (i in 0 until AppUse.ROW) {
                val lp = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                val e = apps.getOrNull(i)
                if (e == null) {
                    row.addView(View(act), LinearLayout.LayoutParams(0, 1, 1f)) // fewer apps keep the same width
                    continue
                }
                val box = FrameLayout(act)
                act.paintListBox(box, act.listColor(e), e.key)
                val g = act.dp(32f)
                // white like the list's own squares, also in the light nothing style
                val bmp = act.renderGlyphBitmap(e, g, true)
                val glyph: View = if (bmp != null) ImageView(act).apply { setImageBitmap(bmp) } else TextView(act).apply {
                    text = e.label.take(1).uppercase(Locale.getDefault())
                    setTextColor(Color.WHITE)
                    setTextSize(TypedValue.COMPLEX_UNIT_PX, g * 0.8f)
                    gravity = Gravity.CENTER
                    includeFontPadding = false
                    typeface = Typeface.create("sans-serif-light", Typeface.NORMAL)
                }
                box.addView(glyph, FrameLayout.LayoutParams(g, g, Gravity.CENTER))
                val name = TextView(act).apply {
                    setTextColor(Color.WHITE)
                    text = e.label
                    isSingleLine = true
                    ellipsize = TextUtils.TruncateAt.END
                    gravity = Gravity.START
                    setPadding(0, act.dp(4f), act.dp(6f), 0)
                }
                applyRowFont(name)
                name.textSize = if (NothingLook.enabled) 10f else 12f
                val cell = LinearLayout(act).apply {
                    orientation = LinearLayout.VERTICAL
                    contentDescription = e.label
                    addView(box, LinearLayout.LayoutParams(act.dp(50f), act.dp(50f)))
                    addView(name, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
                    setOnClickListener {
                        act.hideKeyboard()
                        act.launch(e, box)
                    }
                    setOnLongClickListener {
                        act.showAppMenu(e)
                        true
                    }
                }
                Tilt.attachRow(cell)
                row.addView(cell, lp)
            }
            return row
        }

        private fun createAppHolder(): AppHolder {
            val row = LinearLayout(act).apply {
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, act.dp(5f), 0, act.dp(5f))
            }
            val box = FrameLayout(act)
            val g = act.dp(32f)
            val glyphImg = ImageView(act)
            box.addView(glyphImg, FrameLayout.LayoutParams(g, g, Gravity.CENTER))
            val glyphLetter = TextView(act).apply {
                gravity = Gravity.CENTER
                includeFontPadding = false
                typeface = Typeface.create("sans-serif-light", Typeface.NORMAL)
                visibility = View.GONE
            }
            box.addView(glyphLetter, FrameLayout.LayoutParams(g, g, Gravity.CENTER))
            row.addView(box, LinearLayout.LayoutParams(act.dp(50f), act.dp(50f)))

            val name = TextView(act).apply {
                setTextColor(Color.WHITE)
                textSize = 21f
                isSingleLine = true
                ellipsize = TextUtils.TruncateAt.END
                typeface = Typeface.create("sans-serif-light", Typeface.NORMAL)
            }
            // the name, with a small "new" under it for a fresh install
            val fresh = TextView(act).apply {
                isSingleLine = true
                includeFontPadding = false
                visibility = View.GONE
            }
            val texts = LinearLayout(act).apply {
                orientation = LinearLayout.VERTICAL
                addView(name, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
                addView(fresh, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            }
            val nlp = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                leftMargin = act.dp(14f)
            }
            row.addView(texts, nlp)
            Tilt.attachRow(row)
            return AppHolder(row, box, glyphImg, glyphLetter, name, fresh).also { row.tag = it }
        }

        /** "new" in the accent (windows phone), or a red dot-matrix "● NEW" in the nothing styles. */
        private fun bindFresh(tv: TextView, on: Boolean) {
            if (!on) {
                if (tv.visibility != View.GONE) tv.visibility = View.GONE
                return
            }
            tv.visibility = View.VISIBLE
            runCatching {
                if (NothingLook.enabled) {
                    tv.text = "● NEW"
                    tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                    tv.setTextColor(NothingLook.RED)
                    tv.typeface = NothingLook.monoFont(tv) ?: Typeface.MONOSPACE
                    tv.setPadding(0, act.dp(3f), 0, 0)
                } else {
                    tv.text = "new"
                    tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                    tv.setTextColor(AccentText.readable(act.accent))
                    tv.typeface = Typeface.create("sans-serif", Typeface.NORMAL)
                    tv.setPadding(0, act.dp(1f), 0, 0)
                }
            }
        }

        private fun bindSection(item: RowItem.SectionHeader, convertView: View?): View {
            val tv = (convertView as? TextView) ?: TextView(act).apply {
                typeface = Typeface.create("sans-serif-light", Typeface.NORMAL)
            }
            resetMotion(tv)
            tv.typeface = Typeface.create("sans-serif-light", Typeface.NORMAL)
            tv.text = item.text
            if (item.empty) {
                tv.setTextColor(MainActivity.DIM_TEXT)
                tv.textSize = if (NothingLook.enabled) 13f else 18f
                tv.isAllCaps = NothingLook.enabled
                tv.letterSpacing = if (NothingLook.enabled) 0.06f else 0f
                tv.typeface = if (NothingLook.enabled) NothingLook.monoFont(tv) ?: tv.typeface else Typeface.create("sans-serif-light", Typeface.NORMAL)
                tv.setPadding(0, act.dp(16f), 0, 0)
            } else {
                tv.setTextColor(NothingLook.textAccentOr(act.accent))
                if (NothingLook.enabled) {
                    tv.textSize = 12f
                    tv.isAllCaps = true
                    tv.letterSpacing = 0.08f
                    NothingLook.monoFont(tv)?.let { tv.typeface = it }
                } else {
                    tv.textSize = 20f
                    tv.isAllCaps = false
                    tv.letterSpacing = 0f
                    tv.typeface = TileFont.light(tv) ?: Typeface.create("sans-serif-light", Typeface.NORMAL)
                }
                tv.setPadding(0, act.dp(14f), 0, act.dp(4f))
                NothingChrome.section(tv, item.text)
            }
            return tv
        }

        private fun applyRowFont(tv: TextView) {
            if (NothingLook.enabled) {
                NothingLook.monoFont(tv)?.let {
                    if (tv.typeface !== it) tv.typeface = it
                }
                tv.textSize = 17f
            } else {
                val tf = TileFont.light(tv) ?: Typeface.create("sans-serif-light", Typeface.NORMAL)
                if (tv.typeface !== tf) tv.typeface = tf
                tv.textSize = 21f
            }
        }

        private fun paintPlainBox(box: View) {
            val r = Corners.inner(act.density)
            if (NothingLook.enabled) {
                box.background = TileCorners.solid(
                    0xFF1C1C1C.toInt(),
                    r,
                    maxOf(1, (act.density * 0.75f).toInt()),
                    0xFF2B2B2B.toInt(),
                )
            } else if (r > 0f) {
                box.background = TileLook.roundSolid(act.accent, r)
            } else {
                box.setBackgroundColor(act.accent)
            }
        }

        private fun applyBoxClip(box: View) {
            val r = Corners.inner(act.density)
            if (r > 0f) {
                box.outlineProvider = object : android.view.ViewOutlineProvider() {
                    override fun getOutline(view: View, outline: android.graphics.Outline) {
                        outline.setRoundRect(0, 0, view.width, view.height, r)
                    }
                }
                box.clipToOutline = true
            } else {
                box.clipToOutline = false
            }
        }

        private fun bindSetting(page: UniversalSearch.SettingPage, convertView: View?): View {
            val holder = (convertView?.tag as? SettingHolder) ?: run {
                val row = LinearLayout(act).apply {
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(0, act.dp(5f), 0, act.dp(5f))
                }
                val box = FrameLayout(act)
                val icon = Icon(act, Icon.SETTINGS, 0.24f).apply { setColor(Color.WHITE) }
                box.addView(icon, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
                row.addView(box, LinearLayout.LayoutParams(act.dp(50f), act.dp(50f)))
                val name = TextView(act).apply {
                    setTextColor(Color.WHITE)
                    textSize = 21f
                    isSingleLine = true
                    ellipsize = TextUtils.TruncateAt.END
                    typeface = Typeface.create("sans-serif-light", Typeface.NORMAL)
                }
                row.addView(name, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                    leftMargin = act.dp(14f)
                })
                Tilt.attachRow(row)
                SettingHolder(row, box, name).also { row.tag = it }
            }
            resetMotion(holder.row)
            paintPlainBox(holder.box)
            holder.name.text = page.label
            applyRowFont(holder.name)
            holder.row.setOnClickListener {
                act.hideKeyboard()
                UniversalSearch.openSetting(act, page)
            }
            return holder.row
        }

        private fun bindContact(c: UniversalSearch.Contact, convertView: View?): View {
            val holder = (convertView?.tag as? ContactHolder) ?: run {
                val row = LinearLayout(act).apply {
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(0, act.dp(5f), 0, act.dp(5f))
                }
                val box = FrameLayout(act)
                val initial = TextView(act).apply {
                    setTextColor(Color.WHITE)
                    textSize = 22f
                    gravity = Gravity.CENTER
                    typeface = Typeface.create("sans-serif-light", Typeface.NORMAL)
                }
                box.addView(initial, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
                val photo = ImageView(act).apply {
                    scaleType = ImageView.ScaleType.CENTER_CROP
                    visibility = View.GONE
                }
                box.addView(photo, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
                row.addView(box, LinearLayout.LayoutParams(act.dp(50f), act.dp(50f)))
                val name = TextView(act).apply {
                    setTextColor(Color.WHITE)
                    textSize = 21f
                    isSingleLine = true
                    ellipsize = TextUtils.TruncateAt.END
                    typeface = Typeface.create("sans-serif-light", Typeface.NORMAL)
                }
                row.addView(name, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                    leftMargin = act.dp(14f)
                })
                Tilt.attachRow(row)
                ContactHolder(row, box, initial, photo, name).also { row.tag = it }
            }
            resetMotion(holder.row)
            paintPlainBox(holder.box)
            applyBoxClip(holder.box)
            holder.initial.text = c.name.trim().take(1).uppercase(Locale.getDefault())
            UniversalSearch.bindContactPhoto(act, c.photo, holder.photo)
            holder.name.text = c.name
            applyRowFont(holder.name)
            holder.row.setOnClickListener {
                act.hideKeyboard()
                UniversalSearch.openContact(act, c)
            }
            return holder.row
        }
    }
}
