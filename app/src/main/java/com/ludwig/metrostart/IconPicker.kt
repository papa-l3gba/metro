package com.ludwig.metrostart

import android.app.Dialog
import android.content.ComponentName
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Typeface
import android.text.Editable
import android.text.TextWatcher
import android.util.LruCache
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.AbsListView
import android.widget.BaseAdapter
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.GridView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import java.util.Locale
import java.util.concurrent.Executors

/**
 * "Edit icon" for one tile: Metro white glyph, full-colour icon, any icon from any installed
 * icon pack (searchable grid, the pack's own match for this app first), or back to default.
 */
object IconPicker {

    private val loader = Executors.newSingleThreadExecutor()

    fun open(a: MainActivity, tileKey: String, cn: ComponentName?, title: String, done: Runnable) {
        val current = TileIcons.override(a.sp, tileKey)
        val labels = mutableListOf<String>()
        val acts = mutableListOf<Runnable>()
        var sel = -1

        if (current == TileIcons.WHITE) sel = labels.size
        labels.add("white metro glyph")
        acts.add(Runnable { TileIcons.set(a.sp, tileKey, TileIcons.WHITE); done.run() })

        if (current == TileIcons.COLOR) sel = labels.size
        labels.add("full colour icon")
        acts.add(Runnable { TileIcons.set(a.sp, tileKey, TileIcons.COLOR); done.run() })

        val packs = IconPack.installed(a.pm)
        for ((pkg, name) in packs) {
            if (current?.startsWith("pack:$pkg/") == true) sel = labels.size
            labels.add("from $name...")
            acts.add(Runnable { showPack(a, tileKey, cn, pkg, name, done) })
        }
        if (packs.isEmpty()) {
            labels.add("get an icon pack...")
            acts.add(Runnable {
                try {
                    a.startActivity(
                        android.content.Intent(
                            android.content.Intent.ACTION_VIEW,
                            android.net.Uri.parse("market://search?q=icon%20pack&c=apps")
                        ).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
                    )
                } catch (e: Exception) {
                    // no store on this phone
                }
            })
        }

        if (current == null) sel = labels.size
        labels.add(if (current == null) "default" else "reset to default")
        acts.add(Runnable { TileIcons.set(a.sp, tileKey, null); done.run() })

        a.showMenu("$title icon", labels, acts, sel)
    }

    /** A full-screen, searchable grid of every icon in [pack]. */
    private fun showPack(a: MainActivity, tileKey: String, cn: ComponentName?, pack: String, packName: String, done: Runnable) {
        val dlg = Dialog(a, android.R.style.Theme_Black_NoTitleBar)
        val col = LinearLayout(a)
        col.orientation = LinearLayout.VERTICAL
        col.setBackgroundColor(Color.BLACK)
        col.setPadding(a.dp(16f), a.dp(28f), a.dp(16f), a.dp(8f))

        val head = TextView(a)
        head.text = packName.uppercase(Locale.getDefault())
        head.setTextColor(MainActivity.DIM_TEXT)
        head.textSize = 14f
        col.addView(head)

        val search = EditText(a)
        search.hint = "search icons"
        search.setHintTextColor(MainActivity.DIM_TEXT)
        search.setTextColor(Color.WHITE)
        search.textSize = 20f
        search.isSingleLine = true
        search.typeface = Typeface.create("sans-serif-light", Typeface.NORMAL)
        col.addView(search, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))

        val status = TextView(a)
        status.text = "loading icons..."
        status.setTextColor(MainActivity.DIM_TEXT)
        status.textSize = 13f
        status.setPadding(0, a.dp(6f), 0, a.dp(6f))
        col.addView(status)

        val cell = a.dp(64f)
        val grid = GridView(a)
        grid.numColumns = GridView.AUTO_FIT
        grid.columnWidth = cell
        grid.stretchMode = GridView.STRETCH_COLUMN_WIDTH
        grid.verticalSpacing = a.dp(6f)
        grid.setSelector(android.R.color.transparent)
        col.addView(grid, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))

        val adapter = PackAdapter(a, pack, cell)
        grid.adapter = adapter
        grid.setOnItemClickListener { _, _, pos, _ ->
            val name = adapter.item(pos) ?: return@setOnItemClickListener
            TileIcons.set(a.sp, tileKey, TileIcons.packValue(pack, name))
            dlg.dismiss()
            done.run()
        }
        search.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, st: Int, c: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, st: Int, b: Int, c: Int) {}
            override fun afterTextChanged(s: Editable?) {
                adapter.filter(s?.toString().orEmpty())
                status.text = "${adapter.count} icons"
            }
        })

        dlg.setContentView(col)
        dlg.show()
        CardMotion.rise(col)
        dlg.window?.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)

        val pm = a.pm
        loader.execute {
            val first = if (cn != null) TileIcons.suggestions(pm, pack, cn.packageName, cn.className) else emptyList()
            val all = TileIcons.packIcons(pm, pack)
            val ordered = (first + all).distinct()
            a.runOnUiThread {
                adapter.setAll(ordered)
                status.text = if (ordered.isEmpty()) "this pack has no icons Metro can read"
                else if (first.isNotEmpty()) "${ordered.size} icons. this app's own icon is first"
                else "${ordered.size} icons"
            }
        }
    }

    private class PackAdapter(val a: MainActivity, val pack: String, val cell: Int) : BaseAdapter() {
        private var all: List<String> = emptyList()
        private var shown: List<String> = emptyList()
        private val cache = object : LruCache<String, Bitmap>(8 * 1024 * 1024) {
            override fun sizeOf(key: String, value: Bitmap) = value.byteCount.coerceAtLeast(1)
        }

        fun setAll(list: List<String>) {
            all = list
            shown = list
            notifyDataSetChanged()
        }

        fun filter(q: String) {
            val t = q.trim().lowercase(Locale.ROOT).replace(' ', '_')
            shown = if (t.isEmpty()) all else all.filter { it.lowercase(Locale.ROOT).contains(t) }
            notifyDataSetChanged()
        }

        fun item(pos: Int): String? = shown.getOrNull(pos)

        override fun getCount(): Int = shown.size
        override fun getItem(pos: Int): Any? = shown.getOrNull(pos)
        override fun getItemId(pos: Int): Long = pos.toLong()

        override fun getView(pos: Int, convert: View?, parent: ViewGroup?): View {
            val box = (convert as? FrameLayout) ?: FrameLayout(a).also { f ->
                f.layoutParams = AbsListView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, cell)
                f.setBackgroundColor(MainActivity.CHROME)
                f.addView(ImageView(a), FrameLayout.LayoutParams(cell * 7 / 10, cell * 7 / 10, Gravity.CENTER))
            }
            val iv = box.getChildAt(0) as? ImageView ?: return box
            val name = shown.getOrNull(pos) ?: return box
            iv.tag = name
            val hit = cache.get(name)
            if (hit != null) {
                iv.setImageBitmap(hit)
            } else {
                iv.setImageDrawable(null)
                val size = cell * 7 / 10
                loader.execute {
                    val d = TileIcons.packDrawable(a.pm, pack, name)
                    val b = d?.let { Glyphs.original(it, size) }
                    a.runOnUiThread {
                        if (b != null) cache.put(name, b)
                        if (iv.tag == name && b != null) iv.setImageBitmap(b)
                    }
                }
            }
            return box
        }
    }
}
