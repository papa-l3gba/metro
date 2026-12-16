package com.ludwig.metrostart;

import android.app.Notification;
import android.os.Handler;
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
 */
public class MediaListener extends NotificationListenerService {

    interface CountsListener {
        void onCountsChanged();
    }

    static final Map<String, Integer> counts = new HashMap<>();
    static CountsListener listener;
    /** Called when a player's media notification changes (the music card re-reads it). */
    static Runnable musicListener;
    private static final Handler main = new Handler(Looper.getMainLooper());

    @Override
    public void onListenerConnected() {
        NotifStore.attach(this);
        try {
            MediaNotif.attach(this);
        } catch (Exception ignored) {
        }
        recount();
    }

    @Override
    public void onListenerDisconnected() {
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
        recount();
    }

    @Override
    public void onNotificationRemoved(StatusBarNotification sbn) {
        recount();
    }

    private void recount() {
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
            if (musicListener != null) musicListener.run();
        });
        notifyChanged();
    }

    private static void notifyChanged() {
        main.post(() -> {
            if (listener != null) listener.onCountsChanged();
        });
    }

    static int count(String pkg) {
        synchronized (counts) {
            Integer c = counts.get(pkg);
            return c == null ? 0 : c;
        }
    }
}
