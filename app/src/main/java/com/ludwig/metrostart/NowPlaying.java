package com.ludwig.metrostart;

import android.app.NotificationManager;
import android.content.BroadcastReceiver;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.graphics.Bitmap;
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

    /** The player's queue item next to the playing one (+1 next, -1 previous), or null if it has no queue. */
    android.media.MediaDescription queueItem(int offset) {
        if (ctrl == null) return null;
        try {
            List<android.media.session.MediaSession.QueueItem> q = ctrl.getQueue();
            PlaybackState s = ctrl.getPlaybackState();
            if (q == null || q.isEmpty() || s == null) return null;
            long id = s.getActiveQueueItemId();
            if (id == android.media.session.MediaSession.QueueItem.UNKNOWN_ID) return null;
            for (int i = 0; i < q.size(); i++) {
                if (q.get(i).getQueueId() != id) continue;
                int j = i + offset;
                return j >= 0 && j < q.size() ? q.get(j).getDescription() : null;
            }
        } catch (Exception ignored) {
        }
        return null;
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
