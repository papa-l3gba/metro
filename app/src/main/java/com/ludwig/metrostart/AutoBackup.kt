package com.ludwig.metrostart

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.widget.Toast
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executor

/**
 * Daily backup to Google Drive (Ludwig, Dec 16). Turning it on asks once for a file: "save" it in
 * Drive (Drive is in the picker's menu). The app keeps the right to write that one file, and
 * once a day, when Start comes up, it writes a fresh backup into it, quietly, in the background.
 * No sign-in or token in the app. Mobile data is fine. Every failure is only noted in Settings:
 * it never touches the layout, and Start keeps working.
 */
object AutoBackup {

    const val REQ_PICK = 41
    private const val KEY_URI = "autoBackupUri"
    private const val KEY_LAST = "autoBackupLast"
    private const val KEY_TRY = "autoBackupTry"
    private const val KEY_NOTE = "autoBackupNote"
    private const val DAY = 24L * 60 * 60 * 1000
    private const val SLACK = 60L * 60 * 1000 // a little early is fine: "once a day", not to the minute
    private const val RETRY = 60L * 60 * 1000 // after a failure, try again an hour later at the soonest

    private val main = Handler(Looper.getMainLooper())
    @Volatile private var busy = false

    private fun uri(sp: SharedPreferences?): Uri? {
        val s = runCatching { sp?.getString(KEY_URI, null) }.getOrNull()
        if (s.isNullOrEmpty()) return null
        return runCatching { Uri.parse(s) }.getOrNull()
    }

    private fun long(sp: SharedPreferences?, k: String): Long = runCatching { sp?.getLong(k, 0L) ?: 0L }.getOrDefault(0L)

    @JvmStatic
    fun isOn(sp: SharedPreferences?): Boolean = uri(sp) != null

    /** The line under the setting. */
    @JvmStatic
    fun summary(sp: SharedPreferences?): String {
        if (!isOn(sp)) return "off. tap to save a backup to Drive every day"
        val note = runCatching { sp?.getString(KEY_NOTE, null) }.getOrNull()
        if (!note.isNullOrEmpty()) return note
        val last = long(sp, KEY_LAST)
        return if (last > 0) "on, last saved ${stamp(last)}" else "on, first backup soon"
    }

    private fun stamp(t: Long): String = SimpleDateFormat("MMM d, HH:mm", Locale.getDefault()).format(Date(t))

    /** Opens the "save as" picker; the pick comes back to onActivityResult with [REQ_PICK]. */
    @JvmStatic
    fun choose(act: Activity) {
        val i = Intent(Intent.ACTION_CREATE_DOCUMENT)
            .addCategory(Intent.CATEGORY_OPENABLE)
            .setType("application/json")
            .putExtra(Intent.EXTRA_TITLE, "fenetres-daily-backup.json")
        try {
            act.startActivityForResult(i, REQ_PICK)
            Toast.makeText(act, "pick Google Drive in the menu, then save", Toast.LENGTH_LONG).show()
        } catch (e: Exception) {
            Toast.makeText(act, "no file picker found", Toast.LENGTH_SHORT).show()
        }
    }

    /** The file was picked: keep the right to write it, and save the first backup now. */
    @JvmStatic
    fun picked(act: Activity, sp: SharedPreferences?, picked: Uri?, bg: Executor, done: Runnable?) {
        val p = sp ?: return
        val u = picked ?: return
        runCatching {
            act.contentResolver.takePersistableUriPermission(
                u, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
            )
        }.onFailure { CrashGuard.record("daily backup", it) }
        val old = uri(p)
        if (old != null && old != u) release(act, old)
        runCatching {
            p.edit().putString(KEY_URI, u.toString()).putLong(KEY_LAST, 0L).putLong(KEY_TRY, 0L).remove(KEY_NOTE).apply()
        }
        runNow(act, p, bg, true, done)
    }

    @JvmStatic
    fun turnOff(ctx: Context, sp: SharedPreferences?) {
        val p = sp ?: return
        uri(p)?.let { release(ctx, it) }
        runCatching { p.edit().remove(KEY_URI).remove(KEY_LAST).remove(KEY_TRY).remove(KEY_NOTE).apply() }
    }

    private fun release(ctx: Context, u: Uri) {
        runCatching {
            ctx.contentResolver.releasePersistableUriPermission(
                u, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
            )
        }
    }

    /** Start came up: back up if the last one is a day old. Cheap when nothing is due. */
    @JvmStatic
    fun maybeRun(ctx: Context, sp: SharedPreferences?, bg: Executor) {
        val p = sp ?: return
        if (uri(p) == null || busy) return
        val now = System.currentTimeMillis()
        val last = long(p, KEY_LAST)
        if (last in 1..now && now - last < DAY - SLACK) return
        val tried = long(p, KEY_TRY)
        if (tried in 1..now && now - tried < RETRY) return
        runNow(ctx, p, bg, false, null)
    }

    /** Writes the backup now, on [bg]. [loud] shows a short message when done. */
    @JvmStatic
    fun runNow(ctx: Context, sp: SharedPreferences, bg: Executor, loud: Boolean, done: Runnable?) {
        val u = uri(sp) ?: return
        if (busy) return
        busy = true
        val app = ctx.applicationContext
        runCatching { sp.edit().putLong(KEY_TRY, System.currentTimeMillis()).apply() }
        val job = Runnable {
            val err = runCatching { write(app, sp, u) }.exceptionOrNull()
            val now = System.currentTimeMillis()
            runCatching {
                if (err == null) {
                    sp.edit().putLong(KEY_LAST, now).remove(KEY_NOTE).apply()
                } else {
                    CrashGuard.record("daily backup", err)
                    sp.edit().putString(KEY_NOTE, "on, last try failed ${stamp(now)}. tap to pick the file again").apply()
                }
            }
            busy = false
            main.post {
                if (loud) {
                    Toast.makeText(app, if (err == null) "backup saved" else "couldn't save the backup", Toast.LENGTH_SHORT).show()
                }
                done?.run()
            }
        }
        runCatching { bg.execute(job) }.onFailure {
            busy = false
            CrashGuard.record("daily backup", it)
        }
    }

    /** Builds the backup in a private file first, then copies it over the picked file. */
    private fun write(ctx: Context, sp: SharedPreferences, target: Uri) {
        val tmp = File(ctx.cacheDir, "daily-backup.json")
        try {
            Backup.save(ctx.contentResolver, Uri.fromFile(tmp), sp, ctx.filesDir)
            val bytes = tmp.readBytes()
            val cr = ctx.contentResolver
            // "wt" replaces the file; some storage apps only know "w"
            val out = runCatching { cr.openOutputStream(target, "wt") }.getOrNull() ?: cr.openOutputStream(target, "w")
            (out ?: throw IllegalStateException("can't write the backup file")).use { it.write(bytes) }
        } finally {
            runCatching { tmp.delete() }
        }
    }
}
