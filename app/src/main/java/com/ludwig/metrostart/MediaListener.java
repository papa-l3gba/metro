package com.ludwig.metrostart;

import android.app.Notification;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Looper;
import android.service.notification.NotificationListenerService;
import android.service.notification.StatusBarNotification;

import java.util.HashMap;
import java.util.Map;

/**
 * Lets Metro read the active media sessions (Poweramp, Spotify, FiiO Music...)
 * for the now playing tile, and count unread notifications per app for the
 * tile badges. Live tiles also show the newest message per app (NotifStore keeps only the
 * sender and one line of text, never media, ongoing or secret notifications).
 *
 * Bursts of notification updates are coalesced with a short debounce on a background
 * worker thread, and ongoing download/progress ticks are skipped early.
 */
public class MediaListener extends NotificationListenerService {

    interface CountsListener {
        void onCountsChanged();
    }

    private static final long DEBOUNCE_MS = 120L;

    static final Map<String, Integer> counts = new HashMap<>();
    static volatile CountsListener listener;
    /** Called when a player's media notification changes (the music card re-reads it). */
    static volatile Runnable musicListener;
    private static final Handler main = new Handler(Looper.getMainLooper());

    private HandlerThread workerThread;
    private Handler worker;
    private final Runnable recountTask = this::recountNow;

    @Override
    public void onCreate() {
        super.onCreate();
        workerThread = new HandlerThread("metro-notifs");
        workerThread.start();
        worker = new Handler(workerThread.getLooper());
    }

    @Override
    public void onDestroy() {
        if (worker != null) worker.removeCallbacksAndMessages(null);
        if (workerThread != null) workerThread.quitSafely();
        super.onDestroy();
    }

    @Override
    public void onListenerConnected() {
        NotifStore.attach(this);
        try {
            MediaNotif.attach(this);
        } catch (Exception ignored) {
        }
        scheduleRecount(0L);
    }

    @Override
    public void onListenerDisconnected() {
        if (worker != null) worker.removeCallbacks(recountTask);
        NotifStore.attach(null);
        try {
            MediaNotif.attach(null);
        } catch (Exception ignored) {
        }
        synchronized (counts) {
            counts.clear();
        }
        NotifStore.clear();
        notifyChanged();
    }

    @Override
    public void onNotificationPosted(StatusBarNotification sbn) {
        if (isIgnoredProgressTick(sbn)) return;
        scheduleRecount(DEBOUNCE_MS);
    }

    @Override
    public void onNotificationRemoved(StatusBarNotification sbn) {
        scheduleRecount(DEBOUNCE_MS);
    }

    /** Ongoing progress bars (downloads, file copies) fire many times a second and never show on tiles. */
    static boolean isIgnoredProgressTick(StatusBarNotification sbn) {
        if (sbn == null || !sbn.isOngoing()) return false;
        Notification n = sbn.getNotification();
        if (n == null) return false;
        if (!Notification.CATEGORY_PROGRESS.equals(n.category)) return false;
        return n.extras == null || !n.extras.containsKey(Notification.EXTRA_MEDIA_SESSION);
    }

    private void scheduleRecount(long delayMs) {
        Handler h = worker;
        if (h == null) {
            recountNow();
            return;
        }
        h.removeCallbacks(recountTask);
        if (delayMs <= 0L) h.post(recountTask);
        else h.postDelayed(recountTask, delayMs);
    }

    private void recountNow() {
        StatusBarNotification[] all;
        try {
            all = getActiveNotifications();
        } catch (Exception e) {
            return;
        }
        Map<String, Integer> fresh = new HashMap<>();
        if (all != null) {
            for (StatusBarNotification s : all) {
                Notification n = s.getNotification();
                if (s.isOngoing() || n == null) continue;
                if ((n.flags & Notification.FLAG_GROUP_SUMMARY) != 0) continue;
                if (n.category != null && (Notification.CATEGORY_TRANSPORT.equals(n.category)
                        || Notification.CATEGORY_PROGRESS.equals(n.category)
                        || Notification.CATEGORY_SERVICE.equals(n.category))) continue;
                int add = n.number > 0 ? n.number : 1;
                Integer cur = fresh.get(s.getPackageName());
                fresh.put(s.getPackageName(), (cur == null ? 0 : cur) + add);
            }
        }
        synchronized (counts) {
            counts.clear();
            counts.putAll(fresh);
        }
        NotifStore.update(all);
        boolean music = false;
        try {
            music = MediaNotif.update(all); // players whose session has no title (YouTube)
        } catch (Exception ignored) {
        }
        if (music) main.post(() -> {
            Runnable ml = musicListener;
            if (ml != null) ml.run();
        });
        notifyChanged();
    }

    private static void notifyChanged() {
        main.post(() -> {
            CountsListener l = listener;
            if (l != null) l.onCountsChanged();
        });
    }

    static int count(String pkg) {
        synchronized (counts) {
            Integer c = counts.get(pkg);
            return c == null ? 0 : c;
        }
    }
}
