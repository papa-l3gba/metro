package com.ludwig.metrostart;

import android.service.notification.NotificationListenerService;

/**
 * Exists only so Android lets Metro read the active media sessions
 * (Poweramp, Spotify, FiiO Music, ...) for the now playing tile.
 * It never reads or keeps notifications.
 */
public class MediaListener extends NotificationListenerService {
}
