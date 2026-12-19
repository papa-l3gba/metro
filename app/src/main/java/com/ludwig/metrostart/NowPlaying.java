package com.ludwig.metrostart;

import android.app.NotificationManager;
import android.content.BroadcastReceiver;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.media.AudioManager;
import android.media.MediaMetadata;
import android.media.session.MediaController;
import android.media.session.MediaSession;
import android.media.session.MediaSessionManager;
import android.media.session.PlaybackState;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.Settings;
import android.view.KeyEvent;

import java.util.List;

/**
 * Follows whichever music app is playing.
 * Best path: Android media sessions (needs notification access).
 * Fallback without access: track broadcasts from Poweramp, Spotify (with
 * "Device broadcast status" on) and players using the stock music broadcast,
 * and media keys for the controls.
 */
final class NowPlaying {

    interface Listener {
        void onMusicChanged();
    }

    private final Context ctx;
    private final Listener listener;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final ComponentName comp;
    private final MediaSessionManager msm;
    private MediaController ctrl;
    private boolean started;
    private boolean receiving;

    // fallback state from player broadcasts
    private String fbTitle, fbArtist, fbPkg;
    private boolean fbPlaying;
    private long fbDuration, fbPos = -1, fbPosAt;

    private static final String PA = "com.maxmpz.audioplayer";
    private static final String SPOTIFY = "com.spotify.music";

    private final BroadcastReceiver broadcasts = new BroadcastReceiver() {
        @Override
        public void onReceive(Context c, Intent i) {
            String a = i.getAction();
            if (a == null) return;
            if (a.startsWith(PA)) {
                fbPkg = PA;
                if (a.endsWith("TRACK_CHANGED")) {
                    Bundle t = i.getBundleExtra("track");
                    if (t != null) {
                        fbTitle = t.getString("title");
                        fbArtist = t.getString("artist");
                        fbDuration = t.getInt("dur", 0) * 1000L;
                        fbPos = 0;
                        fbPosAt = SystemClock.elapsedRealtime();
                    }
                } else if (a.endsWith("TPOS_SYNC")) {
                    fbPos = i.getIntExtra("pos", 0) * 1000L;
                    fbPosAt = SystemClock.elapsedRealtime();
                } else if (a.endsWith("STATUS_CHANGED")) {
                    fbPos = position();
                    fbPosAt = SystemClock.elapsedRealtime();
                    if (i.hasExtra("state")) fbPlaying = i.getIntExtra("state", 0) == 1;
                    else fbPlaying = !i.getBooleanExtra("paused", true);
                }
            } else {
                fbPkg = a.startsWith(SPOTIFY) ? SPOTIFY : fbPkg;
                if (a.endsWith("metachanged") || a.endsWith("metadatachanged")) {
                    String t = i.getStringExtra("track");
                    if (t != null) fbTitle = t;
                    String ar = i.getStringExtra("artist");
                    if (ar != null) fbArtist = ar;
                }
                if (i.hasExtra("playing")) fbPlaying = i.getBooleanExtra("playing", fbPlaying);
                if (i.hasExtra("isPlaying")) fbPlaying = i.getBooleanExtra("isPlaying", fbPlaying);
            }
            listener.onMusicChanged();
        }
    };

    private final MediaSessionManager.OnActiveSessionsChangedListener sessions = this::pick;

    private final MediaController.Callback cb = new MediaController.Callback() {
        @Override
        public void onPlaybackStateChanged(PlaybackState state) {
            if (state == null || !isPlayingState(state.getState())) {
                refresh(); // another player may have taken over
            } else {
                listener.onMusicChanged();
            }
        }

        @Override
        public void onMetadataChanged(MediaMetadata metadata) {
            listener.onMusicChanged();
        }

        @Override
        public void onSessionDestroyed() {
            refresh();
        }
    };

    NowPlaying(Context c, Listener l) {
        ctx = c;
        listener = l;
        comp = new ComponentName(c, MediaListener.class);
        msm = (MediaSessionManager) c.getSystemService(Context.MEDIA_SESSION_SERVICE);
    }

    ComponentName component() {
        return comp;
    }

    boolean hasAccess() {
        if (Build.VERSION.SDK_INT >= 27) {
            NotificationManager nm = ctx.getSystemService(NotificationManager.class);
            if (nm != null) return nm.isNotificationListenerAccessGranted(comp);
        }
        String s = Settings.Secure.getString(ctx.getContentResolver(), "enabled_notification_listeners");
        return s != null && s.contains(comp.flattenToString());
    }

    void start() {
        if (!receiving) {
            IntentFilter f = new IntentFilter();
            f.addAction(PA + ".TRACK_CHANGED");
            f.addAction(PA + ".STATUS_CHANGED");
            f.addAction(PA + ".TPOS_SYNC");
            f.addAction(SPOTIFY + ".metadatachanged");
            f.addAction(SPOTIFY + ".playbackstatechanged");
            f.addAction("com.android.music.metachanged");
            f.addAction("com.android.music.playstatechanged");
            f.addAction("com.fiio.music.metachanged");
            f.addAction("com.fiio.music.playstatechanged");
            try {
                if (Build.VERSION.SDK_INT >= 33) {
                    ctx.registerReceiver(broadcasts, f, Context.RECEIVER_EXPORTED);
                } else {
                    ctx.registerReceiver(broadcasts, f);
                }
                receiving = true;
            } catch (Exception ignored) {
            }
        }
        if (started) {
            refresh();
            return;
        }
        if (msm == null || !hasAccess()) return;
        try {
            msm.addOnActiveSessionsChangedListener(sessions, comp, handler);
            started = true;
            refresh();
        } catch (SecurityException ignored) {
        }
    }

    /** Call from onDestroy. Broadcasts stay on while paused so no track change is missed. */
    void release() {
        stop();
        if (receiving) {
            try {
                ctx.unregisterReceiver(broadcasts);
            } catch (Exception ignored) {
            }
            receiving = false;
        }
    }

    void stop() {
        if (started) {
            try {
                msm.removeOnActiveSessionsChangedListener(sessions);
            } catch (Exception ignored) {
            }
        }
        started = false;
        handler.removeCallbacks(repickRun);
        watchOthers(null);
        setCtrl(null);
    }

    void refresh() {
        if (!started) return;
        try {
            pick(msm.getActiveSessions(comp));
        } catch (SecurityException e) {
            setCtrl(null);
            listener.onMusicChanged();
        }
    }

    private void pick(List<MediaController> list) {
        MediaController best = null;
        if (list != null) {
            // whatever plays wins (YouTube Shorts too, even without a title); among the rest,
            // one with a real song beats an empty session an app left behind
            for (MediaController c : list) {
                if (isPlaying(c) && hasTitle(c)) {
                    best = c;
                    break;
                }
            }
            if (best == null) for (MediaController c : list) {
                if (isPlaying(c)) {
                    best = c;
                    break;
                }
            }
            // nothing plays: the most recent session (Android lists it first), e.g. the Short
            // just paused, unless it is an empty leftover with no song and no player state
            // a paused song beats a paused app that never had a title (a video in a shopping app)
            if (best == null) for (MediaController c : list) {
                if (hasTitle(c)) {
                    best = c;
                    break;
                }
            }
            if (best == null) for (MediaController c : list) {
                if (isLive(c)) {
                    best = c;
                    break;
                }
            }
            if (best == null && !list.isEmpty()) best = list.get(0);
        }
        setCtrl(best);
        watchOthers(list);
        listener.onMusicChanged();
    }

    /** Every other player session, watched so the card switches the moment one starts playing. */
    private final java.util.Map<MediaSession.Token, MediaController> watched = new java.util.HashMap<>();

    private final MediaController.Callback watchCb = new MediaController.Callback() {
        @Override
        public void onPlaybackStateChanged(PlaybackState state) {
            // another session started playing (a YouTube Short, a new video): follow it
            if (state != null && isPlayingState(state.getState())) repick();
        }

        @Override
        public void onMetadataChanged(MediaMetadata metadata) {
            repick();
        }

        @Override
        public void onSessionDestroyed() {
            repick();
        }
    };

    private final Runnable repickRun = this::refresh;

    /** Re-reads the sessions a moment later (several changes at once count as one). */
    private void repick() {
        handler.removeCallbacks(repickRun);
        handler.postDelayed(repickRun, 150);
    }

    private void watchOthers(List<MediaController> list) {
        java.util.Map<MediaSession.Token, MediaController> keep = new java.util.HashMap<>();
        if (list != null && started) {
            for (MediaController c : list) {
                try {
                    MediaSession.Token t = c.getSessionToken();
                    if (ctrl != null && t.equals(ctrl.getSessionToken())) continue;
                    MediaController old = watched.remove(t);
                    if (old != null) {
                        keep.put(t, old);
                    } else {
                        c.registerCallback(watchCb, handler);
                        keep.put(t, c);
                    }
                } catch (Exception ignored) {
                }
            }
        }
        for (MediaController gone : watched.values()) {
            try {
                gone.unregisterCallback(watchCb);
            } catch (Exception ignored) {
            }
        }
        watched.clear();
        watched.putAll(keep);
    }

    private void setCtrl(MediaController c) {
        if (ctrl != null && c != null && ctrl.getSessionToken().equals(c.getSessionToken())) return;
        if (ctrl != null) ctrl.unregisterCallback(cb);
        ctrl = c;
        if (c != null) c.registerCallback(cb, handler);
    }

    // ------------------------------------------------------------------ state

    /** The followed media session, or null (used by the music page for queue, shuffle, repeat). */
    MediaController controller() {
        return ctrl;
    }

    boolean hasSession() {
        return ctrl != null || fbTitle != null;
    }

    boolean isPlaying() {
        return ctrl != null ? isPlaying(ctrl) : fbPlaying;
    }

    private static boolean hasTitle(MediaController c) {
        try {
            MediaMetadata m = c.getMetadata();
            if (m != null) {
                CharSequence t = m.getText(MediaMetadata.METADATA_KEY_TITLE);
                if (t == null || t.toString().trim().isEmpty()) t = m.getText(MediaMetadata.METADATA_KEY_DISPLAY_TITLE);
                if (t != null && !t.toString().trim().isEmpty()) return true;
            }
            // no title in the session: its media notification may have one (YouTube)
            return MediaNotif.title(c.getPackageName()) != null;
        } catch (Exception e) {
            return false;
        }
    }

    private boolean sessionTitleMissing() {
        MediaMetadata m = ctrl == null ? null : ctrl.getMetadata();
        if (m == null) return true;
        return clean(m.getText(MediaMetadata.METADATA_KEY_TITLE)) == null
                && clean(m.getText(MediaMetadata.METADATA_KEY_DISPLAY_TITLE)) == null;
    }

    private String appLabel() {
        try {
            android.content.pm.PackageManager pm = ctx.getPackageManager();
            CharSequence l = pm.getApplicationLabel(pm.getApplicationInfo(ctrl.getPackageName(), 0));
            return clean(l);
        } catch (Exception e) {
            return null;
        }
    }

    private String notifTitle() {
        try {
            return ctrl == null ? null : MediaNotif.title(ctrl.getPackageName());
        } catch (Exception e) {
            return null;
        }
    }

    private String notifText() {
        try {
            return ctrl == null ? null : MediaNotif.text(ctrl.getPackageName());
        } catch (Exception e) {
            return null;
        }
    }

    /** Blank text counts as none, so an empty session shows the last song instead. */
    private static String clean(CharSequence t) {
        if (t == null) return null;
        String s = t.toString().trim();
        return s.isEmpty() ? null : s;
    }

    /** Playing or paused (a real player state), unlike an empty session left behind. */
    private static boolean isLive(MediaController c) {
        try {
            PlaybackState s = c.getPlaybackState();
            if (s == null) return false;
            int st = s.getState();
            return isPlayingState(st) || st == PlaybackState.STATE_PAUSED;
        } catch (Exception e) {
            return false;
        }
    }

    private static boolean isPlaying(MediaController c) {
        PlaybackState s = c.getPlaybackState();
        return s != null && isPlayingState(s.getState());
    }

    private static boolean isPlayingState(int st) {
        return st == PlaybackState.STATE_PLAYING || st == PlaybackState.STATE_BUFFERING;
    }

    /** True when the followed player gives a real song title (not just its app name). */
    boolean hasRealTitle() {
        try {
            return ctrl == null ? clean(fbTitle) != null : hasTitle(ctrl);
        } catch (Exception e) {
            return false;
        }
    }

    String pkg() {
        return ctrl == null ? fbPkg : ctrl.getPackageName();
    }

    String title() {
        if (ctrl == null) return clean(fbTitle);
        MediaMetadata m = ctrl.getMetadata();
        String t = null;
        if (m != null) {
            t = clean(m.getText(MediaMetadata.METADATA_KEY_TITLE));
            if (t == null) t = clean(m.getText(MediaMetadata.METADATA_KEY_DISPLAY_TITLE));
        }
        if (t == null) t = notifTitle(); // the session has no title: what its notification shows
        if (t == null && isLive(ctrl)) t = appLabel(); // playing or paused with no title at all (Shorts): the app's name
        return t;
    }

    /** Track length in ms, or 0 if unknown. */
    long duration() {
        if (ctrl == null) return fbDuration;
        MediaMetadata m = ctrl.getMetadata();
        return m == null ? 0 : Math.max(0, m.getLong(MediaMetadata.METADATA_KEY_DURATION));
    }

    /** Current position in ms, extrapolated while playing, or -1 if unknown. */
    long position() {
        long now = SystemClock.elapsedRealtime();
        if (ctrl == null) {
            if (fbPos < 0) return -1;
            return fbPos + (fbPlaying ? now - fbPosAt : 0);
        }
        PlaybackState s = ctrl.getPlaybackState();
        if (s == null || s.getPosition() < 0) return -1;
        long p = s.getPosition();
        if (s.getState() == PlaybackState.STATE_PLAYING && s.getLastPositionUpdateTime() > 0) {
            p += (long) ((now - s.getLastPositionUpdateTime()) * s.getPlaybackSpeed());
        }
        long d = duration();
        return d > 0 ? Math.min(p, d) : p;
    }

    boolean canSeek() {
        if (ctrl == null) return false;
        PlaybackState s = ctrl.getPlaybackState();
        return s != null && (s.getActions() & PlaybackState.ACTION_SEEK_TO) != 0;
    }

    void seekTo(long ms) {
        if (canSeek()) ctrl.getTransportControls().seekTo(ms);
    }

    String artist() {
        if (ctrl == null) return clean(fbArtist);
        MediaMetadata m = ctrl.getMetadata();
        String t = null;
        if (m != null) {
            t = clean(m.getText(MediaMetadata.METADATA_KEY_ARTIST));
            if (t == null) t = clean(m.getText(MediaMetadata.METADATA_KEY_ALBUM_ARTIST));
            if (t == null) t = clean(m.getText(MediaMetadata.METADATA_KEY_DISPLAY_SUBTITLE));
        }
        if (t == null && notifTitle() != null && sessionTitleMissing()) t = notifText();
        return t;
    }

    Bitmap art() {
        if (ctrl == null) return null;
        MediaMetadata m = ctrl.getMetadata();
        Bitmap b = null;
        if (m != null) {
            b = m.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART);
            if (b == null) b = m.getBitmap(MediaMetadata.METADATA_KEY_ART);
            if (b == null) b = m.getBitmap(MediaMetadata.METADATA_KEY_DISPLAY_ICON);
        }
        // no cover in the session (YouTube): the picture its media notification shows
        if (b == null) {
            try {
                b = MediaNotif.art(ctrl.getPackageName());
            } catch (Exception ignored) {
            }
        }
        return isPlaceholder(b) ? null : b;
    }

    private static Bitmap phChecked;
    private static boolean phResult;

    /**
     * True for a stand-in cover rather than real album art: Spotify's grey loading square, its
     * green disc with a white ring, or its grey ring and dot on a see-through background.
     */
    static synchronized boolean isPlaceholder(Bitmap b) {
        if (b == null) return false;
        if (b == phChecked) return phResult;
        boolean res = false;
        try {
            Bitmap s = Bitmap.createScaledBitmap(b, PH, PH, true);
            int[] px = new int[PH * PH];
            s.getPixels(px, 0, PH, 0, 0, PH, PH);
            res = isPlaceholder(px, PH);
        } catch (Exception ignored) {
        }
        phChecked = b;
        phResult = res;
        return res;
    }

    static final int PH = 24;

    /** The check itself, on an n x n ARGB grid (kept free of Android types so it can be tested). */
    static boolean isPlaceholder(int[] px, int n) {
        int total = n * n;
        // 1. See-through pictures: real album covers are always opaque. A picture that is partly
        //    transparent and only holds grey or white shapes is an icon (the ring and dot), never art.
        int clear = 0, greyish = 0, opaque = 0;
        for (int c : px) {
            if ((c >>> 24) < 128) {
                clear++;
                continue;
            }
            opaque++;
            if (sat(c) < 0.25f) greyish++;
        }
        if (clear >= total * 0.3f) return true;
        if (clear >= total * 0.08f && greyish >= opaque * 0.8f) return true;

        // 2. Flat colour with a light drawing on it (the older rules)
        int base = px[0] | 0xFF000000;
        float baseV = val(base), baseH = hue(base), baseS = sat(base);
        int flat = 0, light = 0, grey = 0, other = 0;
        for (int c : px) {
            float cs = sat(c), cv = val(c);
            if (cs < 0.12f) grey++;
            if (near(c, base, 24)) {
                flat++;
            } else if (cs < 0.25f) {
                if (cv > 0.3f) light++; // white or grey drawing on top
            } else {
                float dh = Math.abs(hue(c) - baseH);
                if (baseS < 0.2f || Math.min(dh, 360f - dh) >= 20f) other++; // a colour of its own
            }
        }
        float k = total / 256f; // the rules were tuned on a 16 x 16 grid
        if (grey == total && flat >= 150 * k && baseV > 0.08f && baseV < 0.6f) return true;
        if (baseV > 0.12f && flat >= 90 * k && light >= 8 * k && other <= 4 * k) return true;

        // 3. A centred symbol (ring, disc, note) on a flat colour: two or three colours in all,
        //    and the same when mirrored both ways. Real covers, even plain ones with text, are not.
        int[] count = new int[512];
        for (int c : px) count[bucket(c)]++;
        int a = 0, b2 = 0, c3 = 0;
        for (int v : count) {
            if (v > a) {
                c3 = b2;
                b2 = a;
                a = v;
            } else if (v > b2) {
                c3 = b2;
                b2 = v;
            } else if (v > c3) {
                c3 = v;
            }
        }
        if (a + b2 + c3 < total * 0.8f || a > total * 0.97f) return false;
        int sym = 0;
        for (int y = 0; y < n; y++) {
            for (int x = 0; x < n; x++) {
                int c = px[y * n + x];
                if (near(c, px[y * n + (n - 1 - x)], 48) && near(c, px[(n - 1 - y) * n + x], 48)) sym++;
            }
        }
        return sym >= total * 0.92f;
    }

    private static int bucket(int c) {
        return (((c >> 16) & 0xFF) >> 5) << 6 | (((c >> 8) & 0xFF) >> 5) << 3 | ((c & 0xFF) >> 5);
    }

    private static boolean near(int a, int b, int d) {
        return Math.abs(((a >> 16) & 0xFF) - ((b >> 16) & 0xFF)) < d
                && Math.abs(((a >> 8) & 0xFF) - ((b >> 8) & 0xFF)) < d
                && Math.abs((a & 0xFF) - (b & 0xFF)) < d;
    }

    private static float val(int c) {
        return Math.max((c >> 16) & 0xFF, Math.max((c >> 8) & 0xFF, c & 0xFF)) / 255f;
    }

    private static float sat(int c) {
        int r = (c >> 16) & 0xFF, g = (c >> 8) & 0xFF, b = c & 0xFF;
        int mx = Math.max(r, Math.max(g, b)), mn = Math.min(r, Math.min(g, b));
        return mx == 0 ? 0 : (mx - mn) / (float) mx;
    }

    private static float hue(int c) {
        int r = (c >> 16) & 0xFF, g = (c >> 8) & 0xFF, b = c & 0xFF;
        int mx = Math.max(r, Math.max(g, b)), mn = Math.min(r, Math.min(g, b));
        if (mx == mn) return 0;
        float d = mx - mn, h;
        if (mx == r) h = (g - b) / d;
        else if (mx == g) h = 2 + (b - r) / d;
        else h = 4 + (r - g) / d;
        h *= 60;
        return h < 0 ? h + 360 : h;
    }

    // ------------------------------------------------------------------ controls

    void playPause() {
        if (ctrl == null) {
            // no session access: play/pause key goes to the last used player
            mediaKey(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE);
            fbPlaying = !fbPlaying;
        } else if (isPlaying()) {
            ctrl.getTransportControls().pause();
        } else {
            ctrl.getTransportControls().play();
        }
    }

    void next() {
        if (ctrl == null) mediaKey(KeyEvent.KEYCODE_MEDIA_NEXT);
        else ctrl.getTransportControls().skipToNext();
    }

    void prev() {
        if (ctrl == null) mediaKey(KeyEvent.KEYCODE_MEDIA_PREVIOUS);
        else ctrl.getTransportControls().skipToPrevious();
    }

    private void mediaKey(int code) {
        AudioManager am = (AudioManager) ctx.getSystemService(Context.AUDIO_SERVICE);
        if (am == null) return;
        long t = SystemClock.uptimeMillis();
        am.dispatchMediaKeyEvent(new KeyEvent(t, t, KeyEvent.ACTION_DOWN, code, 0));
        am.dispatchMediaKeyEvent(new KeyEvent(t, t, KeyEvent.ACTION_UP, code, 0));
    }
}
