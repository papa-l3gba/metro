package com.ludwig.metrostart

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.MediaStore
import android.provider.Telephony
import android.telecom.TelecomManager

/**
 * Finds the phone's own core apps (dialer, messages, camera, browser, ...) through the standard
 * Android intents, so the default Start screen works on any phone instead of assuming one device.
 */
object PhoneDefaults {

    /** Dialers, cameras and so on that ship on common phones, used when no intent resolves. */
    val DIALERS = arrayOf(
        "com.samsung.android.dialer", "com.google.android.dialer", "com.android.dialer"
    )
    val CAMERAS = arrayOf(
        "com.sec.android.app.camera", "com.google.android.GoogleCamera", "com.android.camera",
        "com.android.camera2"
    )

    /**
     * Package names of the phone's core apps in Start screen order:
     * phone, messages, camera, browser, then gallery, email, maps, calendar, settings, store.
     * Apps that aren't installed are left out; nothing is listed twice.
     */
    fun corePackages(ctx: Context): List<String> {
        val pm = ctx.packageManager
        val out = LinkedHashSet<String>()

        fun add(pkg: String?) {
            if (!pkg.isNullOrEmpty() && pkg != "android" && pkg != ctx.packageName && launchable(pm, pkg)) {
                out.add(pkg)
            }
        }

        add(dialer(ctx))
        add(sms(ctx))
        add(resolve(pm, Intent(MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA)) ?: firstInstalled(pm, CAMERAS))
        add(browser(pm))
        add(category(pm, Intent.CATEGORY_APP_GALLERY))
        add(category(pm, Intent.CATEGORY_APP_EMAIL))
        add(category(pm, Intent.CATEGORY_APP_MAPS))
        add(category(pm, Intent.CATEGORY_APP_CALENDAR))
        add("com.android.settings")
        add("com.android.vending")
        return out.toList()
    }

    /** The default dialer (Phone app), or the first known one installed. */
    fun dialer(ctx: Context): String? {
        val tm = ctx.getSystemService(TelecomManager::class.java)
        val byRole = try {
            tm?.defaultDialerPackage
        } catch (e: Exception) {
            null
        }
        return byRole ?: resolve(ctx.packageManager, Intent(Intent.ACTION_DIAL))
            ?: firstInstalled(ctx.packageManager, DIALERS)
    }

    /** The default SMS app (Messages). */
    fun sms(ctx: Context): String? {
        val byRole = try {
            Telephony.Sms.getDefaultSmsPackage(ctx)
        } catch (e: Exception) {
            null
        }
        return byRole ?: resolve(ctx.packageManager, Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:")))
    }

    /** The default browser; when no default is set, the first browser installed. */
    fun browser(pm: PackageManager): String? {
        val view = Intent(Intent.ACTION_VIEW, Uri.parse("https://example.com"))
        val def = resolve(pm, view)
        if (def != null) return def
        return try {
            pm.queryIntentActivities(view, 0).firstOrNull()?.activityInfo?.packageName
        } catch (e: Exception) {
            null
        }
    }

    /** True for the phone's built-in contacts app. */
    fun contacts(pm: PackageManager): String? = category(pm, Intent.CATEGORY_APP_CONTACTS)

    private fun category(pm: PackageManager, cat: String): String? =
        resolve(pm, Intent.makeMainSelectorActivity(Intent.ACTION_MAIN, cat))

    /** The package that would open [i] without asking, or null when Android would show a chooser. */
    private fun resolve(pm: PackageManager, i: Intent): String? {
        return try {
            val pkg = pm.resolveActivity(i, PackageManager.MATCH_DEFAULT_ONLY)?.activityInfo?.packageName
            if (pkg == null || pkg == "android") null else pkg
        } catch (e: Exception) {
            null
        }
    }

    private fun firstInstalled(pm: PackageManager, pkgs: Array<String>): String? =
        pkgs.firstOrNull { launchable(pm, it) }

    private fun launchable(pm: PackageManager, pkg: String): Boolean = try {
        pm.getLaunchIntentForPackage(pkg) != null
    } catch (e: Exception) {
        false
    }
}
