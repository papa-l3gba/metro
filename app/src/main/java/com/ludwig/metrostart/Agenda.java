package com.ludwig.metrostart;

import android.Manifest;
import android.content.ContentUris;
import android.content.Context;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.net.Uri;
import android.provider.CalendarContract;

import java.util.ArrayList;
import java.util.Calendar;
import java.util.List;
import java.util.TimeZone;

/** Today's events from the phone's calendars (Google, Samsung, Exchange...), for the clock tile. */
final class Agenda {
    private Agenda() {
    }

    static final class Event {
        String title;
        long begin, end;
        boolean allDay;
        String where;
    }

    static boolean allowed(Context c) {
        return c.checkSelfPermission(Manifest.permission.READ_CALENDAR) == PackageManager.PERMISSION_GRANTED;
    }

    /** Events of today that haven't ended yet, all-day ones first, then by start time. */
    static List<Event> today(Context c) {
        List<Event> out = new ArrayList<>();
        if (!allowed(c)) return out;
        Calendar cal = Calendar.getInstance();
        cal.set(Calendar.HOUR_OF_DAY, 0);
        cal.set(Calendar.MINUTE, 0);
        cal.set(Calendar.SECOND, 0);
        cal.set(Calendar.MILLISECOND, 0);
        long start = cal.getTimeInMillis();
        cal.add(Calendar.DAY_OF_MONTH, 1);
        long end = cal.getTimeInMillis();
        long now = System.currentTimeMillis();

        Uri.Builder b = CalendarContract.Instances.CONTENT_URI.buildUpon();
        ContentUris.appendId(b, start);
        ContentUris.appendId(b, end);
        String[] cols = {
                CalendarContract.Instances.TITLE,
                CalendarContract.Instances.BEGIN,
                CalendarContract.Instances.END,
                CalendarContract.Instances.ALL_DAY,
                CalendarContract.Instances.EVENT_LOCATION,
        };
        String sel = CalendarContract.Instances.VISIBLE + "=1 AND "
                + CalendarContract.Instances.STATUS + "!=" + CalendarContract.Instances.STATUS_CANCELED;
        try (Cursor cur = c.getContentResolver().query(b.build(), cols, sel, null,
                CalendarContract.Instances.ALL_DAY + " DESC, " + CalendarContract.Instances.BEGIN + " ASC")) {
            if (cur == null) return out;
            int utcOff = TimeZone.getDefault().getOffset(now);
            while (cur.moveToNext()) {
                Event e = new Event();
                e.title = cur.getString(0);
                if (e.title == null || e.title.trim().isEmpty()) e.title = "(no title)";
                e.begin = cur.getLong(1);
                e.end = cur.getLong(2);
                e.allDay = cur.getInt(3) == 1;
                e.where = cur.getString(4);
                if (e.allDay) {
                    // all-day events are stored in UTC midnights: shift them to local days
                    e.begin -= utcOff;
                    e.end -= utcOff;
                    if (e.end <= start || e.begin >= end) continue;
                } else if (e.end <= now) {
                    continue; // already over
                }
                out.add(e);
            }
        } catch (Exception ignored) {
        }
        return out;
    }
}
