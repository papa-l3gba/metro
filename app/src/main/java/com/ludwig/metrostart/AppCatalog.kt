package com.ludwig.metrostart

import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.LauncherActivityInfo
import android.content.pm.LauncherApps
import android.graphics.Rect
import android.graphics.drawable.Drawable
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.os.UserHandle
import android.os.UserManager
import java.util.Collections
import java.util.concurrent.Executors

/**
 * Multi-profile app catalog using [LauncherApps] + [UserManager]:
 *  - Discovers primary apps plus Work Profile, Cloned apps (Dual Messenger), and Android 15+
 *    Private Space apps (automatically hiding quiet/locked Private Space profiles until unlocked).
 *  - Preserves existing pin/colour/icon keys ("pkg/cls") for primary-profile apps; secondary-profile
 *    apps use "pkg/cls#<userSerial>".
 *  - Caches labels on disk and parsed [IconPack]s in memory, loads icons eagerly only for pinned
 *    Start tiles during cold start, prewarms remaining icons off the UI thread, and performs all
 *    package/profile update reloads asynchronously off the main thread.
 */
object AppCatalog {

    private const val LABEL_CACHE = "app_labels_v1"
    private const val RELOAD_DEBOUNCE_MS = 250L

    private val worker = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())

    @Volatile
    private var cachedPackName: String? = null
    @Volatile
    private var cachedPack: IconPack? = null
    @Volatile
    private var prewarmGeneration = 0

    class Handle(
        private val act: MainActivity,
        private val launcherApps: LauncherApps?,
        private val callback: LauncherApps.Callback?,
        private val profileReceiver: BroadcastReceiver?,
        private val reloadRunnable: Runnable,
    ) {
        fun unregister() {
            main.removeCallbacks(reloadRunnable)
            if (callback != null) {
                runCatching { launcherApps?.unregisterCallback(callback) }
            }
            if (profileReceiver != null) {
                runCatching { act.unregisterReceiver(profileReceiver) }
            }
        }
    }

    private class Snapshot(
        val apps: List<MainActivity.AppEntry>,
        val byKey: Map<String, MainActivity.AppEntry>,
        val packOn: Boolean,
    )

    private fun resolveIconPack(act: MainActivity, forceReloadPkg: String? = null): IconPack? {
        val packName = act.sp.getString("iconPack", null)
        if (packName.isNullOrEmpty()) {
            cachedPackName = null
            cachedPack = null
            return null
        }
        val cur = cachedPack
        if (cur != null && cachedPackName == packName && forceReloadPkg != packName) {
            return cur
        }
        val loaded = IconPack.load(act.pm, packName)
        cachedPackName = packName
        cachedPack = loaded
        return loaded
    }

    /** Invalidates the cached icon pack when the user switches packs in Settings. */
    @JvmStatic
    fun invalidateIconPack() {
        cachedPackName = null
        cachedPack = null
    }

    /** Fast cold-start load: populates all app entries immediately, loading icons synchronously only for Start tiles. */
    @JvmStatic
    fun loadInitial(act: MainActivity) {
        val eagerKeys = HashSet(PinRepository.savedPinKeys(act.sp))
        act.sp.getString("dockLeft", null)?.let { eagerKeys.add(it) }
        act.sp.getString("dockRight", null)?.let { eagerKeys.add(it) }
        val freshInstall = !act.sp.contains("pins")
        val snap = scan(act, eagerKeys, eagerAll = freshInstall, forcePackPkg = null)
        applySnapshot(act, snap)
        if (!freshInstall) {
            val gen = ++prewarmGeneration
            val entries = ArrayList(snap.apps)
            val pack = cachedPack
            worker.execute {
                for (e in entries) {
                    if (gen != prewarmGeneration) return@execute
                    if (e.icon == null) {
                        runCatching { loadEntryIcon(act, e, pack) }
                    }
                }
            }
        }
    }

    /** Full reload (used when switching icon packs in Settings or from debounced background callbacks). */
    @JvmStatic
    fun reloadAsync(act: MainActivity, changedPkg: String? = null, onApplied: Runnable? = null) {
        val gen = ++prewarmGeneration
        worker.execute {
            val snap = runCatching {
                scan(act, emptySet(), eagerAll = true, forcePackPkg = changedPkg)
            }.getOrNull() ?: return@execute
            main.post {
                if (act.isDestroyed || act.isFinishing || gen != prewarmGeneration) return@post
                applySnapshot(act, snap)
                act.rebuildStart()
                act.rebuildAll()
                onApplied?.run()
            }
        }
    }

    /** Ensures [e.icon] is loaded on demand if accessed before background prewarm reaches it. */
    @JvmStatic
    fun ensureIcon(act: MainActivity, e: MainActivity.AppEntry?): Drawable? {
        if (e == null) return null
        e.icon?.let { return it }
        return runCatching { loadEntryIcon(act, e, cachedPack) }.getOrNull()
    }

    private fun applySnapshot(act: MainActivity, snap: Snapshot) {
        act.apps.clear()
        act.apps.addAll(snap.apps)
        act.byKey.clear()
        act.byKey.putAll(snap.byKey)
        act.autoColors.clear()
        act.listColors.clear()
        act.glyphCache.clear()
        act.packOn = snap.packOn
    }

    private fun scan(
        act: MainActivity,
        eagerKeys: Set<String>,
        eagerAll: Boolean,
        forcePackPkg: String?,
    ): Snapshot {
        val pack = resolveIconPack(act, forcePackPkg)
        val labelPrefs = act.getSharedPreferences(LABEL_CACHE, Context.MODE_PRIVATE)
        val cachedLabels = runCatching { labelPrefs.all }.getOrDefault(emptyMap())
        val updatedLabels = HashMap<String, String>()
        val seenCacheKeys = HashSet<String>()

        val myPkg = act.packageName
        val myUser = Process.myUserHandle()
        val la = act.getSystemService(LauncherApps::class.java)
        val um = act.getSystemService(UserManager::class.java)

        val entries = ArrayList<MainActivity.AppEntry>()
        val byKey = HashMap<String, MainActivity.AppEntry>()

        if (la != null && um != null) {
            val profiles = runCatching { um.userProfiles }.getOrNull().orEmpty().ifEmpty { listOf(myUser) }
            for (profile in profiles) {
                val primary = profile == myUser
                if (!primary && isHiddenQuietProfile(la, um, profile)) continue
                val serial = if (primary) 0L else runCatching { um.getSerialNumberForUser(profile) }.getOrDefault(0L)
                val list = runCatching { la.getActivityList(null, profile) }.getOrNull().orEmpty()
                for (lai in list) {
                    val pkg = lai.componentName.packageName
                    if (primary && pkg == myPkg) continue
                    val cn = lai.componentName
                    val key = if (primary) cn.flattenToString() else "${cn.flattenToString()}#$serial"
                    val stamp = runCatching { lai.firstInstallTime }.getOrDefault(0L)
                    val cacheKey = "$key@$stamp"
                    seenCacheKeys.add(cacheKey)
                    val label = (cachedLabels[cacheKey] as? String)?.takeIf { it.isNotEmpty() }
                        ?: (lai.label?.toString().orEmpty()).also { updatedLabels[cacheKey] = it }

                    val e = MainActivity.AppEntry()
                    e.pkg = pkg
                    e.cn = cn
                    e.key = key
                    e.label = label
                    e.user = profile
                    e.secondaryProfile = !primary
                    e.launcherInfo = lai
                    val themedName = pack?.drawableNameFor(pkg, cn.className)
                    e.themed = themedName != null
                    if (eagerAll || key in eagerKeys || pkg in MainActivity.PREFERRED) {
                        loadEntryIcon(act, e, pack)
                    }
                    entries.add(e)
                    byKey[e.key] = e
                }
            }
        } else {
            val q = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
            for (ri in act.pm.queryIntentActivities(q, 0)) {
                val pkg = ri.activityInfo.packageName
                if (pkg == myPkg) continue
                val cn = ComponentName(pkg, ri.activityInfo.name)
                val e = MainActivity.AppEntry()
                e.pkg = pkg
                e.cn = cn
                e.key = cn.flattenToString()
                e.label = ri.loadLabel(act.pm)?.toString().orEmpty()
                e.user = myUser
                e.secondaryProfile = false
                e.themed = pack?.drawableNameFor(pkg, cn.className) != null
                if (eagerAll || e.key in eagerKeys || pkg in MainActivity.PREFERRED) {
                    val themed = pack?.icon(pkg, cn.className)
                    e.icon = themed ?: ri.loadIcon(act.pm)
                }
                entries.add(e)
                byKey[e.key] = e
            }
        }

        if (updatedLabels.isNotEmpty() || cachedLabels.size > seenCacheKeys.size + 40) {
            val ed = labelPrefs.edit()
            if (cachedLabels.size > seenCacheKeys.size + 40) {
                for (oldKey in cachedLabels.keys) {
                    if (oldKey !in seenCacheKeys) ed.remove(oldKey)
                }
            }
            for ((k, v) in updatedLabels) ed.putString(k, v)
            ed.apply()
        }

        Collections.sort(entries) { a, b ->
            val cmp = a.label.compareTo(b.label, ignoreCase = true)
            if (cmp != 0) cmp else a.secondaryProfile.compareTo(b.secondaryProfile)
        }
        return Snapshot(entries, byKey, pack != null)
    }

    /** Android 15+ Private Space profiles hide their launcher icons when locked (quiet mode). */
    private fun isHiddenQuietProfile(la: LauncherApps, um: UserManager, profile: UserHandle): Boolean {
        val quiet = runCatching { um.isQuietModeEnabled(profile) }.getOrDefault(false)
        if (!quiet) return false
        if (Build.VERSION.SDK_INT >= 35) {
            val hidden = runCatching {
                val info = la.javaClass.getMethod("getLauncherUserInfo", UserHandle::class.java).invoke(la, profile)
                val userType = info?.javaClass?.getMethod("getUserType")?.invoke(info) as? String
                userType == "android.os.usertype.profile.PRIVATE"
            }.getOrDefault(false)
            if (hidden) return true
        }
        return false
    }

    private fun loadEntryIcon(act: MainActivity, e: MainActivity.AppEntry, pack: IconPack?): Drawable? {
        e.icon?.let { return it }
        val themed = pack?.icon(e.pkg, e.cn.className)
        val raw: Drawable? = if (themed != null && !e.secondaryProfile) {
            themed
        } else {
            val lai = e.launcherInfo as? LauncherActivityInfo
            if (lai != null) {
                if (themed != null && e.secondaryProfile) {
                    // Badge themed icon or fall back to badged system icon for work/clone profiles
                    runCatching { act.pm.getUserBadgedIcon(themed, e.user) }.getOrNull() ?: lai.getBadgedIcon(0)
                } else {
                    lai.getBadgedIcon(0)
                }
            } else {
                runCatching { act.pm.getActivityIcon(e.cn) }.getOrNull()
            }
        }
        e.icon = raw
        return raw
    }

    /** Registers debounced background listeners for app installs/updates and Work/Private profile state changes. */
    @JvmStatic
    fun observe(act: MainActivity): Handle {
        var pendingPkg: String? = null
        val trigger = Runnable {
            val pkg = pendingPkg
            pendingPkg = null
            reloadAsync(act, pkg)
        }
        fun schedule(pkg: String?) {
            if (pkg != null) pendingPkg = pkg
            main.removeCallbacks(trigger)
            main.postDelayed(trigger, RELOAD_DEBOUNCE_MS)
        }

        val la = act.getSystemService(LauncherApps::class.java)
        val cb = if (la != null) {
            object : LauncherApps.Callback() {
                override fun onPackageRemoved(packageName: String?, user: UserHandle?) = schedule(packageName)
                override fun onPackageAdded(packageName: String?, user: UserHandle?) = schedule(packageName)
                override fun onPackageChanged(packageName: String?, user: UserHandle?) = schedule(packageName)
                override fun onPackagesAvailable(packageNames: Array<out String>?, user: UserHandle?, replacing: Boolean) =
                    schedule(packageNames?.firstOrNull())
                override fun onPackagesUnavailable(packageNames: Array<out String>?, user: UserHandle?, replacing: Boolean) =
                    schedule(packageNames?.firstOrNull())
            }.also { runCatching { la.registerCallback(it, main) } }
        } else {
            null
        }

        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_MANAGED_PROFILE_AVAILABLE)
            addAction(Intent.ACTION_MANAGED_PROFILE_UNAVAILABLE)
            addAction(Intent.ACTION_MANAGED_PROFILE_ADDED)
            addAction(Intent.ACTION_MANAGED_PROFILE_REMOVED)
            if (Build.VERSION.SDK_INT >= 34) {
                addAction("android.intent.action.PROFILE_AVAILABLE")
                addAction("android.intent.action.PROFILE_UNAVAILABLE")
                addAction("android.intent.action.PROFILE_ADDED")
                addAction("android.intent.action.PROFILE_REMOVED")
            }
            if (cb == null) {
                addAction(Intent.ACTION_PACKAGE_ADDED)
                addAction(Intent.ACTION_PACKAGE_REMOVED)
                addAction(Intent.ACTION_PACKAGE_CHANGED)
                addDataScheme("package")
            }
        }
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(c: Context?, i: Intent?) {
                schedule(i?.data?.schemeSpecificPart)
            }
        }
        if (Build.VERSION.SDK_INT >= 33) {
            act.registerReceiver(receiver, filter, Context.RECEIVER_EXPORTED)
        } else {
            act.registerReceiver(receiver, filter)
        }
        return Handle(act, la, cb, receiver, trigger)
    }

    /** Launches a secondary-profile (Work / Cloned / Private Space) app via [LauncherApps]. */
    @JvmStatic
    fun startProfileApp(act: MainActivity, e: MainActivity.AppEntry, sourceBounds: Rect?, opts: Bundle?) {
        val la = act.getSystemService(LauncherApps::class.java)
            ?: throw IllegalStateException("LauncherApps unavailable")
        la.startMainActivity(e.cn, e.user ?: Process.myUserHandle(), sourceBounds, opts)
    }

    /** Opens App Info for any profile (Work / Private Space / Primary). */
    @JvmStatic
    fun openAppDetails(act: MainActivity, e: MainActivity.AppEntry) {
        val la = act.getSystemService(LauncherApps::class.java)
        val user = e.user ?: Process.myUserHandle()
        if (la != null) {
            try {
                la.startAppDetailsActivity(e.cn, user, null, null)
                return
            } catch (_: Exception) {
            }
        }
        runCatching {
            act.startActivity(
                Intent(
                    android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    android.net.Uri.parse("package:" + e.pkg)
                )
            )
        }
    }
}
