package com.ludwig.metrostart

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Typeface
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.ContactsContract
import android.provider.Settings
import android.text.TextUtils
import android.util.LruCache
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import java.util.Locale
import java.util.concurrent.Executors

/**
 * Extra results for the app list search: contacts and Android settings pages, shown under the
 * apps in their own groups. Contacts access is asked for the first time a search is typed.
 * Contact photos are decoded asynchronously off the UI thread and cached in an LruCache.
 */
object UniversalSearch {

    class SettingPage(val label: String, val action: String, val words: String)

    class Contact(val id: Long, val lookup: String, val name: String, val photo: String?)

    private val pages = listOf(
        SettingPage("wi-fi", Settings.ACTION_WIFI_SETTINGS, "wifi wlan internet network réseau"),
        SettingPage("bluetooth", Settings.ACTION_BLUETOOTH_SETTINGS, "bt headphones casque écouteurs pair"),
        SettingPage("mobile data", Settings.ACTION_DATA_ROAMING_SETTINGS, "sim cellular roaming données mobiles"),
        SettingPage("airplane mode", Settings.ACTION_AIRPLANE_MODE_SETTINGS, "flight mode avion"),
        SettingPage("hotspot and tethering", "android.settings.TETHER_SETTINGS", "partage de connexion point d'accès"),
        SettingPage("nfc", Settings.ACTION_NFC_SETTINGS, "contactless pay sans contact"),
        SettingPage("display", Settings.ACTION_DISPLAY_SETTINGS, "screen brightness écran luminosité affichage"),
        SettingPage("night light", "android.settings.NIGHT_DISPLAY_SETTINGS", "eye comfort blue light confort des yeux"),
        SettingPage("sound and vibration", Settings.ACTION_SOUND_SETTINGS, "volume ringtone sonnerie son vibration"),
        SettingPage("do not disturb", "android.settings.ZEN_MODE_SETTINGS", "dnd silent ne pas déranger modes"),
        SettingPage("notifications", "android.settings.NOTIFICATION_SETTINGS", "alerts notifs"),
        SettingPage("battery", Intent.ACTION_POWER_USAGE_SUMMARY, "power saver batterie énergie"),
        SettingPage("storage", Settings.ACTION_INTERNAL_STORAGE_SETTINGS, "space memory stockage espace"),
        SettingPage("apps", Settings.ACTION_APPLICATION_SETTINGS, "applications manage"),
        SettingPage("default apps", Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS, "home launcher browser par défaut"),
        SettingPage("location", Settings.ACTION_LOCATION_SOURCE_SETTINGS, "gps localisation position"),
        SettingPage("security", Settings.ACTION_SECURITY_SETTINGS, "lock screen fingerprint face sécurité verrouillage empreinte"),
        SettingPage("privacy", Settings.ACTION_PRIVACY_SETTINGS, "permissions confidentialité"),
        SettingPage("accounts", Settings.ACTION_SYNC_SETTINGS, "sync google samsung comptes"),
        SettingPage("accessibility", Settings.ACTION_ACCESSIBILITY_SETTINGS, "accessibilité talkback"),
        SettingPage("language and input", Settings.ACTION_LOCALE_SETTINGS, "langue language"),
        SettingPage("keyboard", Settings.ACTION_INPUT_METHOD_SETTINGS, "clavier input"),
        SettingPage("date and time", Settings.ACTION_DATE_SETTINGS, "clock heure date fuseau timezone"),
        SettingPage("vpn", Settings.ACTION_VPN_SETTINGS, "private network"),
        SettingPage("cast", Settings.ACTION_CAST_SETTINGS, "screen mirror smart view caster"),
        SettingPage("developer options", Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS, "usb debugging développeur"),
        SettingPage("about phone", Settings.ACTION_DEVICE_INFO_SETTINGS, "software update info à propos téléphone"),
        SettingPage("all settings", Settings.ACTION_SETTINGS, "settings paramètres réglages"),
    )

    private val loader = Executors.newSingleThreadExecutor()
    private val photoPool = Executors.newFixedThreadPool(2)
    private val main = Handler(Looper.getMainLooper())
    private val photoCache = object : LruCache<String, Bitmap>(2 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap) = value.byteCount
    }

    /** Bumped on every search so late contact results for an older query are dropped. */
    @Volatile
    private var generation = 0

    @JvmStatic
    fun trim() = photoCache.evictAll()

    @JvmStatic
    fun matchSettings(query: String): List<SettingPage> {
        val q = query.lowercase(Locale.getDefault())
        if (q.isEmpty()) return emptyList()
        return pages.filter { matches(it, AppSearch.norm(q)) }
    }

    @JvmStatic
    fun searchContactsAsync(act: MainActivity, query: String, onDone: (List<Contact>) -> Unit) {
        val gen = ++generation
        val q = query.lowercase(Locale.getDefault())
        if (q.isEmpty()) {
            onDone(emptyList())
            return
        }
        if (!PeopleTile.allowed(act)) {
            askOnce(act)
            onDone(emptyList())
            return
        }
        val app = act.applicationContext
        loader.execute {
            val people = try {
                queryContacts(app, q)
            } catch (e: Exception) {
                emptyList()
            }
            main.post {
                if (gen != generation) return@post
                onDone(people)
            }
        }
    }

    @JvmStatic
    fun cancelPendingSearch() {
        generation++
    }

    @JvmStatic
    fun bindContactPhoto(ctx: Context, uriStr: String?, img: ImageView) {
        img.tag = uriStr
        if (uriStr.isNullOrEmpty()) {
            img.setImageDrawable(null)
            img.visibility = View.GONE
            return
        }
        val cached = photoCache.get(uriStr)
        if (cached != null) {
            img.setImageBitmap(cached)
            img.visibility = View.VISIBLE
            return
        }
        img.setImageDrawable(null)
        img.visibility = View.GONE
        val app = ctx.applicationContext
        photoPool.execute {
            val bmp = runCatching {
                app.contentResolver.openInputStream(Uri.parse(uriStr))?.use { BitmapFactory.decodeStream(it) }
            }.getOrNull()
            if (bmp != null) photoCache.put(uriStr, bmp)
            main.post {
                if (img.tag == uriStr && bmp != null) {
                    img.setImageBitmap(bmp)
                    img.visibility = View.VISIBLE
                }
            }
        }
    }

    @JvmStatic
    fun openSetting(act: MainActivity, p: SettingPage) {
        start(act, Intent(p.action))
    }

    @JvmStatic
    fun openContact(act: MainActivity, c: Contact) {
        start(act, Intent(Intent.ACTION_VIEW, ContactsContract.Contacts.getLookupUri(c.id, c.lookup)))
    }

    /** Legacy LinearLayout helper preserved for compatibility. */
    @JvmStatic
    fun fill(act: MainActivity, list: LinearLayout, query: String, appCount: Int) {
        val found = matchSettings(query)
        if (appCount > 0) list.addView(header(act, "apps"), 0)
        val contactSlot = LinearLayout(act).apply { orientation = LinearLayout.VERTICAL }
        list.addView(contactSlot)
        if (found.isNotEmpty()) {
            list.addView(header(act, "settings"))
            for (p in found) list.addView(settingRow(act, p))
        }
        val none = if (appCount == 0 && found.isEmpty()) emptyNote(act) else null
        none?.let { list.addView(it) }
        searchContactsAsync(act, query) { people ->
            if (people.isEmpty()) return@searchContactsAsync
            none?.let { list.removeView(it) }
            contactSlot.addView(header(act, "contacts"))
            for (c in people) contactSlot.addView(contactRow(act, c))
        }
    }

    private fun askOnce(act: MainActivity) {
        val key = "searchAskedContacts"
        if (act.sp.getBoolean(key, false)) return
        act.sp.edit().putBoolean(key, true).apply()
        act.askPermission(Manifest.permission.READ_CONTACTS, MainActivity.REQ_CONTACTS, "contacts")
    }

    private fun matches(p: SettingPage, q: String): Boolean {
        if (q.isEmpty()) return false
        if (p.label.contains(q)) return true
        val words = AppSearch.norm(p.words)
        return words.split(' ').any { it.startsWith(q) } || (q.length >= 3 && words.contains(q))
    }

    private fun queryContacts(ctx: Context, q: String): List<Contact> {
        val out = ArrayList<Contact>()
        if (q.isEmpty()) return out
        val name = ContactsContract.Contacts.DISPLAY_NAME_PRIMARY
        ctx.contentResolver.query(
            ContactsContract.Contacts.CONTENT_URI,
            arrayOf(
                ContactsContract.Contacts._ID,
                ContactsContract.Contacts.LOOKUP_KEY,
                name,
                ContactsContract.Contacts.PHOTO_THUMBNAIL_URI,
            ),
            "$name LIKE ?",
            arrayOf("%$q%"),
            ContactsContract.Contacts.STARRED + " DESC, " + name + " COLLATE LOCALIZED ASC",
        )?.use { c ->
            while (c.moveToNext()) {
                val n = c.getString(2) ?: continue
                val lookup = c.getString(1) ?: continue
                out.add(Contact(c.getLong(0), lookup, n, c.getString(3)))
            }
        }
        return out.sortedBy {
            val l = it.name.lowercase(Locale.getDefault())
            when {
                l.startsWith(q) -> 0
                l.split(' ').any { w -> w.startsWith(q) } -> 1
                else -> 2
            }
        }.take(8)
    }

    private fun header(act: MainActivity, text: String): View {
        val t = TextView(act)
        t.text = text
        t.setTextColor(NothingLook.textAccentOr(act.accent))
        if (NothingLook.enabled) {
            t.textSize = 12f
            t.isAllCaps = true
            t.letterSpacing = 0.08f
            NothingLook.monoFont(t)?.let { t.typeface = it }
        } else {
            t.textSize = 20f
            t.typeface = TileFont.light(t) ?: Typeface.create("sans-serif-light", Typeface.NORMAL)
        }
        t.setPadding(0, act.dp(14f), 0, act.dp(4f))
        return t
    }

    private fun plainBox(act: MainActivity, box: View) {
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

    private fun emptyNote(act: MainActivity): View {
        val t = TextView(act)
        t.text = "nothing found"
        t.setTextColor(MainActivity.DIM_TEXT)
        t.textSize = 18f
        t.setPadding(0, act.dp(16f), 0, 0)
        return t
    }

    private fun row(act: MainActivity, label: String, box: FrameLayout, open: () -> Unit): View {
        val row = LinearLayout(act)
        row.gravity = Gravity.CENTER_VERTICAL
        row.setPadding(0, act.dp(5f), 0, act.dp(5f))
        row.addView(box, LinearLayout.LayoutParams(act.dp(50f), act.dp(50f)))
        val name = TextView(act)
        name.text = label
        name.setTextColor(Color.WHITE)
        name.textSize = 21f
        name.isSingleLine = true
        name.ellipsize = TextUtils.TruncateAt.END
        name.typeface = Typeface.create("sans-serif-light", Typeface.NORMAL)
        val lp = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        lp.leftMargin = act.dp(14f)
        row.addView(name, lp)
        row.setOnClickListener {
            act.hideKeyboard()
            open()
        }
        return row
    }

    private fun settingRow(act: MainActivity, p: SettingPage): View {
        val box = FrameLayout(act)
        plainBox(act, box)
        val icon = Icon(act, Icon.SETTINGS, 0.24f)
        icon.setColor(Color.WHITE)
        box.addView(icon, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        return row(act, p.label, box) { openSetting(act, p) }
    }

    private fun contactRow(act: MainActivity, c: Contact): View {
        val box = FrameLayout(act)
        plainBox(act, box)
        val initial = TextView(act)
        initial.text = c.name.trim().take(1).uppercase(Locale.getDefault())
        initial.setTextColor(Color.WHITE)
        initial.textSize = 22f
        initial.gravity = Gravity.CENTER
        initial.typeface = Typeface.create("sans-serif-light", Typeface.NORMAL)
        box.addView(initial, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        val img = ImageView(act).apply { scaleType = ImageView.ScaleType.CENTER_CROP }
        box.addView(img, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        bindContactPhoto(act, c.photo, img)
        return row(act, c.name, box) { openContact(act, c) }
    }

    private fun start(act: MainActivity, i: Intent) {
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        try {
            act.startActivity(i)
        } catch (e: ActivityNotFoundException) {
            try {
                act.startActivity(Intent(Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            } catch (e2: Exception) {
                // nothing to open
            }
        } catch (e: SecurityException) {
            // page not available on this phone
        }
    }
}
