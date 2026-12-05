package com.ludwig.metrostart;

import android.app.Activity;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageInstaller;
import android.content.pm.PackageInfo;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Checks GitHub for a newer Fenêtres build and installs it.
 * Every push to main publishes a release tagged build-N whose N is the APK's versionCode,
 * so "newer" simply means a bigger N than the installed versionCode.
 */
final class Updater {

    static final String LATEST = "https://api.github.com/repos/papa-l3gba/metro/releases/latest";
    static final String ACTION_DONE = "com.ludwig.metrostart.UPDATE_INSTALLED";

    interface CheckResult {
        /** build is -1 when the check failed; url is null when no APK was attached. */
        void done(int build, String url, String error);
    }

    interface Progress {
        void step(String status, boolean finished);
    }

    private static final ExecutorService BG = Executors.newSingleThreadExecutor();
    private static final Handler MAIN = new Handler(Looper.getMainLooper());

    private Updater() {
    }

    static long installedBuild(Context c) {
        try {
            PackageInfo pi = c.getPackageManager().getPackageInfo(c.getPackageName(), 0);
            return Build.VERSION.SDK_INT >= 28 ? pi.getLongVersionCode() : pi.versionCode;
        } catch (Exception e) {
            return 0;
        }
    }

    /** The repo is private: GitHub needs the token Ludwig pastes in settings (kept only on the device). */
    static String token(Context c) {
        return c.getSharedPreferences("secret", Context.MODE_PRIVATE).getString("ghToken", "");
    }

    static void setToken(Context c, String t) {
        c.getSharedPreferences("secret", Context.MODE_PRIVATE).edit().putString("ghToken", t.trim()).apply();
    }

    static void check(final String token, final CheckResult cb) {
        BG.execute(() -> {
            int build = -1;
            String url = null, err = null;
            try {
                HttpURLConnection c = open(LATEST, token, "application/vnd.github+json");
                int code = c.getResponseCode();
                if (code == 401) throw new Exception("github token is wrong or expired");
                if (code == 404) throw new Exception("no release found. check the github token");
                if (code != 200) throw new Exception("github answered " + code);
                JSONObject rel = new JSONObject(read(c));
                c.disconnect();
                String tag = rel.optString("tag_name", "");
                build = Integer.parseInt(tag.replaceAll("[^0-9]", ""));
                JSONArray assets = rel.optJSONArray("assets");
                if (assets != null) {
                    for (int i = 0; i < assets.length(); i++) {
                        JSONObject a = assets.getJSONObject(i);
                        if (a.optString("name", "").toLowerCase().endsWith(".apk")) {
                            url = a.optString("url", null); // API asset url: works for private repos
                            break;
                        }
                    }
                }
            } catch (Exception e) {
                build = -1;
                err = e.getMessage() == null ? "no connection" : e.getMessage();
            }
            final int b = build;
            final String u = url, er = err;
            MAIN.post(() -> cb.done(b, u, er));
        });
    }

    /** Downloads the APK straight into a PackageInstaller session; Android then asks to update. */
    static void install(final Activity act, final String url, final String token, final Progress p) {
        BG.execute(() -> {
            PackageInstaller.Session session = null;
            try {
                PackageInstaller pi = act.getPackageManager().getPackageInstaller();
                PackageInstaller.SessionParams params =
                        new PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL);
                params.setAppPackageName(act.getPackageName());
                int id = pi.createSession(params);
                session = pi.openSession(id);

                HttpURLConnection c = download(url, token);
                int total = c.getContentLength();
                try (InputStream in = c.getInputStream();
                     OutputStream out = session.openWrite("fenetres.apk", 0, total > 0 ? total : -1)) {
                    byte[] buf = new byte[64 * 1024];
                    int n, got = 0, lastPct = -1;
                    while ((n = in.read(buf)) > 0) {
                        out.write(buf, 0, n);
                        got += n;
                        if (total > 0) {
                            int pct = (int) (got * 100L / total);
                            if (pct / 5 != lastPct / 5) {
                                lastPct = pct;
                                post(p, "downloading " + pct + "%", false);
                            }
                        }
                    }
                    session.fsync(out);
                } finally {
                    c.disconnect();
                }

                post(p, "installing…", false);
                Intent done = new Intent(ACTION_DONE).setPackage(act.getPackageName());
                int flags = PendingIntent.FLAG_UPDATE_CURRENT
                        | (Build.VERSION.SDK_INT >= 31 ? PendingIntent.FLAG_MUTABLE : 0);
                PendingIntent pend = PendingIntent.getBroadcast(act, 7, done, flags);
                session.commit(pend.getIntentSender());
                session.close();
                session = null;
            } catch (Exception e) {
                if (session != null) session.abandon();
                post(p, "update failed: " + (e.getMessage() == null ? "no connection" : e.getMessage()), true);
            }
        });
    }

    /** Android answers the install with "ask the user first": show its confirm screen. */
    static BroadcastReceiver listen(final Activity act, final Progress p) {
        BroadcastReceiver r = new BroadcastReceiver() {
            @Override
            public void onReceive(Context ctx, Intent i) {
                int status = i.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE);
                if (status == PackageInstaller.STATUS_PENDING_USER_ACTION) {
                    Intent confirm = i.getParcelableExtra(Intent.EXTRA_INTENT);
                    if (confirm != null) {
                        try {
                            act.startActivity(confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
                        } catch (Exception ignored) {
                        }
                    }
                    p.step("tap install to update", false);
                } else if (status == PackageInstaller.STATUS_SUCCESS) {
                    p.step("updated", true);
                } else {
                    String msg = i.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE);
                    p.step(status == PackageInstaller.STATUS_FAILURE_ABORTED ? "update cancelled"
                            : "update failed" + (msg == null ? "" : ": " + msg), true);
                }
            }
        };
        IntentFilter f = new IntentFilter(ACTION_DONE);
        if (Build.VERSION.SDK_INT >= 33) act.registerReceiver(r, f, Context.RECEIVER_NOT_EXPORTED);
        else act.registerReceiver(r, f);
        return r;
    }

    private static void post(Progress p, String s, boolean finished) {
        MAIN.post(() -> p.step(s, finished));
    }

    private static HttpURLConnection open(String url, String token, String accept) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setConnectTimeout(15000);
        c.setReadTimeout(30000);
        c.setInstanceFollowRedirects(false);
        c.setRequestProperty("User-Agent", "Fenetres-updater");
        if (accept != null) c.setRequestProperty("Accept", accept);
        if (token != null && !token.isEmpty()) {
            c.setRequestProperty("Authorization", "Bearer " + token);
            c.setRequestProperty("X-GitHub-Api-Version", "2022-11-28");
        }
        return c;
    }

    /** The asset API answers with a redirect to a signed file link; that host must not get the token. */
    private static HttpURLConnection download(String url, String token) throws Exception {
        HttpURLConnection c = open(url, token, "application/octet-stream");
        for (int hops = 0; hops < 5; hops++) {
            int code = c.getResponseCode();
            if (code == 200) return c;
            String next = c.getHeaderField("Location");
            c.disconnect();
            if (code / 100 != 3 || next == null) throw new Exception("download answered " + code);
            c = open(new URL(new URL(url), next).toString(), null, "application/octet-stream");
            url = next;
        }
        throw new Exception("too many redirects");
    }

    private static String read(HttpURLConnection c) throws Exception {
        try (InputStream in = c.getInputStream()) {
            ByteArrayOutputStream bo = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) bo.write(buf, 0, n);
            return bo.toString("UTF-8");
        }
    }
}
