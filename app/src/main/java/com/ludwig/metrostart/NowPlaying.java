package com.ludwig.metrostart;

import android.app.NotificationManager;
import android.content.ComponentName;
import android.content.Context;
import android.graphics.Bitmap;
import android.media.AudioManager;
import android.media.MediaMetadata;
import android.media.session.MediaController;
import android.media.session.MediaSessionManager;
import android.media.session.PlaybackState;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.Settings;
import android.view.KeyEvent;

import java.util.List;

/** Follows whichever music app is playing, through Android's media sessions. */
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
        return ctrl != null;
    }

    boolean isPlaying() {
        return ctrl != null && isPlaying(ctrl);
    }

    private static boolean isPlaying(MediaController c) {
        PlaybackState s = c.getPlaybackState();
        return s != null && isPlayingState(s.getState());
    }

    private static boolean isPlayingState(int st) {
        return st == PlaybackState.STATE_PLAYING || st == PlaybackState.STATE_BUFFERING;
    }

    String pkg() {
        return ctrl == null ? null : ctrl.getPackageName();
    }

    String title() {
        MediaMetadata m = ctrl == null ? null : ctrl.getMetadata();
        if (m == null) return null;
        CharSequence t = m.getText(MediaMetadata.METADATA_KEY_TITLE);
        if (t == null) t = m.getText(MediaMetadata.METADATA_KEY_DISPLAY_TITLE);
        return t == null ? null : t.toString();
    }

    String artist() {
        MediaMetadata m = ctrl == null ? null : ctrl.getMetadata();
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
        return b;
    }

    // ------------------------------------------------------------------ controls

    void playPause() {
        if (ctrl == null) {
            mediaKey(KeyEvent.KEYCODE_MEDIA_PLAY); // wakes the last used player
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
