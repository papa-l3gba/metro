package com.ludwig.metrostart

import android.content.Context
import android.content.pm.LauncherApps
import android.content.pm.ShortcutInfo
import android.graphics.Rect
import android.os.Process
import android.widget.Toast

/** Android app shortcuts (LauncherApps.getShortcuts) for a tile's menu. Needs Fenêtres to be the home app. */
object AppShortcuts {

    fun list(ctx: Context, pkg: String): List<ShortcutInfo> {
        val la = ctx.getSystemService(LauncherApps::class.java) ?: return emptyList()
        return try {
            if (!la.hasShortcutHostPermission()) return emptyList()
            val q = LauncherApps.ShortcutQuery()
                .setPackage(pkg)
                .setQueryFlags(
                    LauncherApps.ShortcutQuery.FLAG_MATCH_MANIFEST or
                        LauncherApps.ShortcutQuery.FLAG_MATCH_DYNAMIC or
                        LauncherApps.ShortcutQuery.FLAG_MATCH_PINNED
                )
            (la.getShortcuts(q, Process.myUserHandle()) ?: emptyList())
                .filter { it.isEnabled }
                .sortedWith(compareBy({ if (it.isDeclaredInManifest) 0 else 1 }, { it.rank }))
                .take(5)
        } catch (e: Exception) {
            emptyList()
        }
    }

    fun label(s: ShortcutInfo): String =
        (s.shortLabel ?: s.longLabel)?.toString()?.lowercase() ?: s.id

    fun start(ctx: Context, s: ShortcutInfo, bounds: Rect?) {
        val la = ctx.getSystemService(LauncherApps::class.java) ?: return
        try {
            la.startShortcut(s, bounds, null)
        } catch (e: Exception) {
            Toast.makeText(ctx, "couldn't open that shortcut", Toast.LENGTH_SHORT).show()
        }
    }
}
