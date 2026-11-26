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
            for (MediaController c : list) {
                if (isPlaying(c)) {
                    best = c;
                    break;
                }
            }
            if (best == null && !list.isEmpty()) best = list.get(0);
        }
        setCtrl(best);
        listener.onMusicChanged();
    }

    private void setCtrl(MediaController c) {
        if (ctrl != null && c != null && ctrl.getSessionToken().equals(c.getSessionToken())) return;
        if (ctrl != null) ctrl.unregisterCallback(cb);
        ctrl = c;
        if (c != null) c.registerCallback(cb, handler);
    }

    // ------------------------------------------------------------------ state

    boolean hasSession() {
        return ctrl != null || fbTitle != null;
    }

    boolean isPlaying() {
        return ctrl != null ? isPlaying(ctrl) : fbPlaying;
    }

    private static boolean isPlaying(MediaController c) {
        PlaybackState s = c.getPlaybackState();
        return s != null && isPlayingState(s.getState());
    }

    private static boolean isPlayingState(int st) {
        return st == PlaybackState.STATE_PLAYING || st == PlaybackState.STATE_BUFFERING;
    }

    String pkg() {
        return ctrl == null ? fbPkg : ctrl.getPackageName();
    }

    String title() {
        if (ctrl == null) return fbTitle;
        MediaMetadata m = ctrl.getMetadata();
        if (m == null) return null;
        CharSequence t = m.getText(MediaMetadata.METADATA_KEY_TITLE);
        if (t == null) t = m.getText(MediaMetadata.METADATA_KEY_DISPLAY_TITLE);
        return t == null ? null : t.toString();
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
        if (ctrl == null) return fbArtist;
        MediaMetadata m = ctrl.getMetadata();
        if (m == null) return null;
        CharSequence t = m.getText(MediaMetadata.METADATA_KEY_ARTIST);
        if (t == null) t = m.getText(MediaMetadata.METADATA_KEY_ALBUM_ARTIST);
        if (t == null) t = m.getText(MediaMetadata.METADATA_KEY_DISPLAY_SUBTITLE);
        return t == null ? null : t.toString();
    }

    Bitmap art() {
        MediaMetadata m = ctrl == null ? null : ctrl.getMetadata();
        if (m == null) return null;
        Bitmap b = m.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART);
        if (b == null) b = m.getBitmap(MediaMetadata.METADATA_KEY_ART);
        if (b == null) b = m.getBitmap(MediaMetadata.METADATA_KEY_DISPLAY_ICON);
        return isPlaceholder(b) ? null : b;
    }

    private static Bitmap phChecked;
    private static boolean phResult;

    /**
     * True for a stand-in cover rather than real album art: one flat colour with only white or grey
     * shapes on it, like Spotify's grey loading square or its green disc with a white ring.
     */
    static synchronized boolean isPlaceholder(Bitmap b) {
        if (b == null) return false;
        if (b == phChecked) return phResult;
        boolean res = false;
        try {
            Bitmap s = Bitmap.createScaledBitmap(b, 16, 16, true);
            int base = s.getPixel(0, 0);
            float[] hsv = new float[3];
            Color.colorToHSV(base, hsv);
            float baseV = hsv[2], baseH = hsv[0], baseS = hsv[1];
            int flat = 0, light = 0, grey = 0, other = 0;
            for (int y = 0; y < 16; y++) {
                for (int x = 0; x < 16; x++) {
                    int c = s.getPixel(x, y);
                    Color.colorToHSV(c, hsv);
                    if (hsv[1] < 0.12f) grey++;
                    if (Math.abs(Color.red(c) - Color.red(base)) < 24 && Math.abs(Color.green(c) - Color.green(base)) < 24
                            && Math.abs(Color.blue(c) - Color.blue(base)) < 24) {
                        flat++;
                    } else if (hsv[1] < 0.2f) {
                        if (hsv[2] > 0.45f) light++; // white or light grey drawing on top
                    } else {
                        float dh = Math.abs(hsv[0] - baseH);
                        if (baseS < 0.2f || Math.min(dh, 360f - dh) >= 20f) other++; // a colour of its own
                    }
                }
            }
            // grey square with a lighter icon
            if (grey == 256 && flat >= 150 && baseV > 0.08f && baseV < 0.6f) res = true;
            // flat background with only a white/grey ring or note: nothing like a photo or artwork
            // (edges blending the two count as the background's colour)
            if (baseV > 0.12f && flat >= 90 && light >= 8 && other <= 4) res = true;
        } catch (Exception ignored) {
        }
        phChecked = b;
        phResult = res;
        return res;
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
