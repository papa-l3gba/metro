package com.ludwig.metrostart

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter

/**
 * Keeps Fenêtres opening after an update, whatever is in the saved data (Ludwig, Dec 11: "I
 * don't want to clean"). Nothing here ever clears the layout, colours or settings:
 *  - [safe] runs one startup step or one tile; if it throws, that step is skipped and logged
 *  - [install] keeps the home screen alive when a posted callback throws (it is logged instead)
 *  - the last error is kept in files/last_error.txt and shown in Settings, so it can be fixed
 */
object CrashGuard {

    private const val TAG = "Fenetres"
    private const val FILE = "last_error.txt"

    private var appDir: File? = null
    private var build = ""
    private var installed = false
    private val recent = ArrayDeque<Long>()
    private val traversalCrashes = ArrayDeque<Long>()
    @Volatile
    private var firstFrameDrawn = false

    @JvmStatic
    fun install(ctx: Context) {
        val appCtx = ctx.applicationContext
        appDir = appCtx.filesDir
        build = runCatching { ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName }.getOrNull().orEmpty()
        if (installed) return
        installed = true
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { t, e ->
            record("crash", e)
            bumpCrashCount(appCtx)
            previous?.uncaughtException(t, e)
        }
        // Main thread: an exception in a posted callback (a tile refresh, an animation, a
        // network answer) is logged and the loop goes on, instead of killing the launcher.
        Handler(Looper.getMainLooper()).post {
            while (true) {
                try {
                    Looper.loop()
                    return@post // the loop only ends when the app quits
                } catch (e: Throwable) {
                    // starting the screen itself failed, or traversal/callbacks keep failing: let Android handle it
                    if (fatal(e) || tooMany()) {
                        record("fatal", e)
                        bumpCrashCount(appCtx)
                        throw e
                    }
                    record("caught", e)
                }
            }
        }
    }

    internal fun fatal(e: Throwable): Boolean {
        if (e is OutOfMemoryError || e is StackOverflowError || e is VirtualMachineError) return true
        val msg = e.message.orEmpty()
        if (msg.startsWith("Unable to start activity") || msg.startsWith("Unable to resume activity") ||
            msg.startsWith("Unable to create") || msg.startsWith("Unable to instantiate")
        ) return true

        val frames = e.stackTrace
        val inActivityLifecycle = frames.any { f ->
            f.className == "android.app.ActivityThread" && (
                f.methodName.startsWith("performLaunch") ||
                    f.methodName.startsWith("handleLaunch") ||
                    f.methodName.startsWith("performResume") ||
                    f.methodName.startsWith("handleResume")
                )
        }
        if (inActivityLifecycle) return true

        val inTraversal = frames.any { f ->
            f.className == "android.view.ViewRootImpl" && f.methodName == "performTraversals"
        }
        if (inTraversal) {
            val now = SystemClock.elapsedRealtime()
            traversalCrashes.addLast(now)
            while (traversalCrashes.isNotEmpty() && now - traversalCrashes.first() > 2_000L) {
                traversalCrashes.removeFirst()
            }
            if (traversalCrashes.size > 3) return true
        }
        return false
    }

    private fun tooMany(): Boolean {
        val now = SystemClock.elapsedRealtime()
        recent.addLast(now)
        while (recent.isNotEmpty() && now - recent.first() > 10_000L) recent.removeFirst()
        return recent.size > 20
    }

    // ---------------------------------------------------------------- safe mode

    private const val STATE = "crashguard"
    private const val STARTS = "unfinishedStarts"

    private fun bumpCrashCount(ctx: Context) {
        runCatching {
            val st = ctx.getSharedPreferences(STATE, Context.MODE_PRIVATE)
            val n = st.getInt(STARTS, 0)
            st.edit().putInt(STARTS, n + 1).commit()
        }
    }

    /**
     * Call at the very start of the home screen. Counts starts that never drew a frame or crashed
     * fatally. After two of those in a row the home screen opens in safe mode: every tile is a
     * plain tile and live content is skipped, but nothing saved is touched.
     */
    @JvmStatic
    fun beginStart(ctx: Context): Boolean {
        firstFrameDrawn = false
        val st = ctx.getSharedPreferences(STATE, Context.MODE_PRIVATE)
        val n = runCatching { st.getInt(STARTS, 0) }.getOrDefault(0)
        st.edit().putInt(STARTS, n + 1).commit()
        return n >= 2
    }

    /** Called once the first frame of Start has rendered cleanly on screen. */
    @JvmStatic
    fun onFirstFrameDrawn() {
        firstFrameDrawn = true
    }

    /** Called when Start pauses cleanly (e.g. user tapped an app within < 2s of unlocking): not a crash! */
    @JvmStatic
    fun onCleanPause(ctx: Context, safeMode: Boolean) {
        if (firstFrameDrawn && !safeMode) {
            markStable(ctx, false)
        }
    }

    /** The home screen ran steadily: in normal mode, that clears the crash count. */
    @JvmStatic
    fun markStable(ctx: Context, safeMode: Boolean) {
        val st = ctx.getSharedPreferences(STATE, Context.MODE_PRIVATE)
        // safe mode stays until you try normal again (Settings), so a crash can't loop
        st.edit().putInt(STARTS, if (safeMode) 2 else 0).apply()
    }

    /** Leave safe mode: the next start is a normal one. */
    @JvmStatic
    fun tryNormal(ctx: Context) {
        ctx.getSharedPreferences(STATE, Context.MODE_PRIVATE).edit().putInt(STARTS, 0).commit()
    }

    /** Runs [step]; if it throws, logs it and goes on (used for startup steps and tiles). */
    @JvmStatic
    fun safe(where: String, step: Runnable): Boolean =
        try {
            step.run()
            true
        } catch (e: Exception) {
            record(where, e)
            false
        }

    @JvmStatic
    fun record(where: String, e: Throwable) {
        Log.e(TAG, "error in $where", e)
        val dir = appDir ?: return
        runCatching {
            val sw = StringWriter()
            e.printStackTrace(PrintWriter(sw))
            val text = "${java.util.Date()} · version $build · $where\n${sw.toString().take(6000)}"
            File(dir, FILE).writeText(text)
        }
    }

    /**
     * The last error, or null when there was none. An error saved by an older version is
     * dropped (that version is gone, and the fix came with the update), so it doesn't linger.
     */
    @JvmStatic
    fun lastError(ctx: Context): String? {
        val file = File(ctx.filesDir, FILE)
        val text = runCatching { file.takeIf { it.exists() }?.readText() }.getOrNull()?.takeIf { it.isNotBlank() } ?: return null
        val current = build.ifEmpty {
            runCatching { ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName }.getOrNull().orEmpty()
        }
        val saved = Regex("version (\\S+)").find(text.lineSequence().firstOrNull().orEmpty())?.groupValues?.getOrNull(1)
        if (current.isNotEmpty() && saved != null && saved != current) {
            runCatching { file.delete() }
            return null
        }
        return text
    }

    @JvmStatic
    fun clear(ctx: Context) {
        runCatching { File(ctx.filesDir, FILE).delete() }
    }
}
