package com.ludwig.metrostart

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.net.Uri
import android.widget.Toast
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Back up the layout to Google Drive and get it back, with no Google sign-in, API key or token in
 * the app: the backup file is handed to the Drive app ("Save to Drive"), and restore opens Drive's
 * own file picker (or the system picker, where Drive shows up in the side menu).
 */
object DriveBackup {

    private const val DRIVE = "com.google.android.apps.docs"
    private const val AUTHORITY = "com.ludwig.metrostart.backupfiles"

    fun shareDir(ctx: Context): File = File(ctx.cacheDir, "share").apply { mkdirs() }

    private fun driveInstalled(ctx: Context): Boolean = try {
        ctx.packageManager.getPackageInfo(DRIVE, 0)
        true
    } catch (e: Exception) {
        false
    }

    /** Writes a fresh backup into cache/share and returns the link other apps can read. */
    private fun writeBackup(act: Activity, sp: SharedPreferences): Uri? {
        val dir = shareDir(act)
        dir.listFiles()?.forEach { it.delete() }
        val day = SimpleDateFormat("yyyy-MM-dd", Locale.ROOT).format(Date())
        val f = File(dir, "fenetres-backup-$day.json")
        return try {
            Backup.save(act.contentResolver, Uri.fromFile(f), sp, act.filesDir)
            Uri.parse("content://$AUTHORITY/${Uri.encode(f.name)}")
        } catch (e: Exception) {
            CrashGuard.record("drive backup", e)
            null
        }
    }

    private fun sendIntent(uri: Uri): Intent = Intent(Intent.ACTION_SEND)
        .setType("application/json")
        .putExtra(Intent.EXTRA_STREAM, uri)
        .putExtra(Intent.EXTRA_TITLE, uri.lastPathSegment ?: "fenetres-backup.json")
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)

    /**
     * Opens Drive's "Save to Drive" screen with the backup. Without the Drive app it falls back to
     * [fallback] (the plain "save to a file" picker).
     */
    @JvmStatic
    fun backUp(act: Activity, sp: SharedPreferences, fallback: Runnable) {
        if (!driveInstalled(act)) {
            Toast.makeText(act, "Google Drive isn't installed, pick where to save", Toast.LENGTH_LONG).show()
            fallback.run()
            return
        }
        val uri = writeBackup(act, sp) ?: run {
            Toast.makeText(act, "couldn't make the backup", Toast.LENGTH_SHORT).show()
            return
        }
        try {
            act.startActivity(sendIntent(uri).setPackage(DRIVE))
        } catch (e: ActivityNotFoundException) {
            fallback.run()
        }
    }

    /** Share the backup with any app (Drive, Gmail, Messages, another phone...). */
    @JvmStatic
    fun share(act: Activity, sp: SharedPreferences) {
        val uri = writeBackup(act, sp) ?: run {
            Toast.makeText(act, "couldn't make the backup", Toast.LENGTH_SHORT).show()
            return
        }
        try {
            act.startActivity(Intent.createChooser(sendIntent(uri), "share backup"))
        } catch (e: ActivityNotFoundException) {
            Toast.makeText(act, "no app to share with", Toast.LENGTH_SHORT).show()
        }
    }

    /**
     * Picks a backup from Drive. The result comes back through onActivityResult with [req], the
     * same way as the normal "restore layout".
     */
    @JvmStatic
    fun restore(act: Activity, req: Int) {
        if (driveInstalled(act)) {
            val pick = Intent(Intent.ACTION_GET_CONTENT).addCategory(Intent.CATEGORY_OPENABLE)
                .setType("*/*").setPackage(DRIVE)
            if (pick.resolveActivity(act.packageManager) != null) {
                try {
                    act.startActivityForResult(pick, req)
                    return
                } catch (e: Exception) {
                    // fall through to the system picker
                }
            }
        }
        Toast.makeText(act, "pick Google Drive from the menu", Toast.LENGTH_LONG).show()
        val open = Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*")
        try {
            act.startActivityForResult(open, req)
        } catch (e: Exception) {
            Toast.makeText(act, "no file picker found", Toast.LENGTH_SHORT).show()
        }
    }
}
