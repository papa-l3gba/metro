package com.ludwig.metrostart;

import android.app.Activity;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.Typeface;
import android.os.BatteryManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.text.format.DateFormat;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.Random;

/**
 * Windows Phone style Glance screen: a dim big clock, the date, the song and the battery,
 * shown over the lock screen when you wake the player. Tap anywhere to go on.
 */
public class GlanceActivity extends Activity implements NowPlaying.Listener {

    static final String CHANNEL = "glance";
    static final int NOTE_ID = 7;
    private static BroadcastReceiver screenOff;

    /** Turns the glance screen on or off: it listens for the screen going off. */
    static void setEnabled(Context c, boolean on) {
        Context app = c.getApplicationContext();
        if (on && screenOff == null) {
            screenOff = new BroadcastReceiver() {
                @Override
                public void onReceive(Context ctx, Intent i) {
                    show(ctx);
                }
            };
            app.registerReceiver(screenOff, new IntentFilter(Intent.ACTION_SCREEN_OFF));
        } else if (!on && screenOff != null) {
            try {
                app.unregisterReceiver(screenOff);
            } catch (Exception ignored) {
            }
            screenOff = null;
        }
    }

    /** A full-screen notification is the one way Android lets a home screen show over the lock screen. */
    static void show(Context c) {
        NotificationManager nm = c.getSystemService(NotificationManager.class);
        if (nm == null) return;
        // Android 14+ requires explicit full-screen intent permission; skip posting if ungranted
        // so we never leave a stray notification banner in the lock-screen shade.
        if (Build.VERSION.SDK_INT >= 34 && !nm.canUseFullScreenIntent()) return;
        if (Build.VERSION.SDK_INT >= 26 && nm.getNotificationChannel(CHANNEL) == null) {
            NotificationChannel ch = new NotificationChannel(CHANNEL, "Glance screen", NotificationManager.IMPORTANCE_HIGH);
            ch.setSound(null, null);
            ch.enableVibration(false);
            ch.setShowBadge(false);
            nm.createNotificationChannel(ch);
        }
        Intent i = new Intent(c, GlanceActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_NO_USER_ACTION);
        PendingIntent pi = PendingIntent.getActivity(c, 0, i,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        Notification n = new Notification.Builder(c, CHANNEL)
                .setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
                .setContentTitle("Glance")
                .setCategory(Notification.CATEGORY_ALARM)
                .setFullScreenIntent(pi, true)
                .setAutoCancel(true)
                .setOngoing(false)
                .build();
        try {
            nm.notify(NOTE_ID, n);
        } catch (Exception ignored) {
        }
    }

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Random rnd = new Random();
    private FrameLayout root;
    private LinearLayout box;
    private TextView time, date, song, battery;
    private ImageView cover;
    private NowPlaying np;

    private final Runnable tick = new Runnable() {
        @Override
        public void run() {
            update();
            // move a little every minute so nothing burns in
            if (box != null && root.getWidth() > 0) {
                int maxX = Math.max(0, root.getWidth() - box.getWidth());
                int maxY = Math.max(0, root.getHeight() - box.getHeight());
                box.animate().translationX(maxX == 0 ? 0 : rnd.nextInt(maxX + 1))
                        .translationY(maxY == 0 ? 0 : maxY / 4 + rnd.nextInt(Math.max(1, maxY / 2)))
                        .setDuration(1200).start();
            }
            handler.postDelayed(this, 60000);
        }
    };

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        if (Build.VERSION.SDK_INT >= 27) {
            setShowWhenLocked(true);
        } else {
            getWindow().addFlags(WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED);
        }
        if (Build.VERSION.SDK_INT >= 30) {
            getWindow().setDecorFitsSystemWindows(false);
            android.view.WindowInsetsController ic = getWindow().getInsetsController();
            if (ic != null) {
                ic.hide(android.view.WindowInsets.Type.statusBars() | android.view.WindowInsets.Type.navigationBars());
                ic.setSystemBarsBehavior(android.view.WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
            }
        } else {
            //noinspection deprecation
            getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_FULLSCREEN
                    | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                    | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION);
        }
        NotificationManager nm = getSystemService(NotificationManager.class);
        if (nm != null) nm.cancel(NOTE_ID);

        float d = getResources().getDisplayMetrics().density;
        root = new FrameLayout(this);
        root.setBackgroundColor(Color.BLACK);
        root.setOnClickListener(v -> finish());
        box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding((int) (24 * d), (int) (16 * d), (int) (24 * d), (int) (16 * d));
        box.setAlpha(0.8f);
        time = label(76, "sans-serif-thin");
        date = label(18, "sans-serif-light");
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, (int) (22 * d), 0, 0);
        cover = new ImageView(this);
        cover.setScaleType(ImageView.ScaleType.CENTER_CROP);
        row.addView(cover, new LinearLayout.LayoutParams((int) (44 * d), (int) (44 * d)));
        song = label(15, "sans-serif");
        song.setMaxLines(2);
        song.setSingleLine(false);
        song.setPadding((int) (12 * d), 0, 0, 0);
        row.addView(song, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        battery = label(14, "sans-serif-light");
        battery.setPadding(0, (int) (14 * d), 0, 0);
        box.addView(time);
        box.addView(date);
        box.addView(row);
        box.addView(battery);
        root.addView(box, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP));
        setContentView(root);
        np = new NowPlaying(this, this);
    }

    private TextView label(float size, String face) {
        TextView t = new TextView(this);
        t.setTextColor(Color.WHITE);
        t.setTextSize(size);
        t.setSingleLine(true);
        t.setEllipsize(TextUtils.TruncateAt.END);
        t.setTypeface(Typeface.create(face, Typeface.NORMAL));
        return t;
    }

    @Override
    protected void onResume() {
        super.onResume();
        np.start();
        handler.removeCallbacks(tick);
        root.post(tick);
    }

    @Override
    protected void onPause() {
        super.onPause();
        handler.removeCallbacks(tick);
    }

    @Override
    protected void onStop() {
        super.onStop();
        // the glance is only for the moment you wake the player; next time it comes back fresh
        if (!isChangingConfigurations()) finish();
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        np.release();
    }

    @Override
    public void onMusicChanged() {
        update();
    }

    private void update() {
        Date now = new Date();
        boolean h24 = DateFormat.is24HourFormat(this);
        time.setText(new SimpleDateFormat(h24 ? "H:mm" : "h:mm", Locale.getDefault()).format(now));
        date.setText(new SimpleDateFormat("EEEE, MMMM d", Locale.getDefault()).format(now).toLowerCase(Locale.getDefault()));
        String t = np.hasSession() ? np.title() : null;
        if (t != null) {
            String a = np.artist();
            song.setText(a == null || a.isEmpty() ? t : t + "\n" + a);
            Bitmap art = np.art();
            cover.setImageBitmap(art);
            cover.setVisibility(art == null ? View.GONE : View.VISIBLE);
            ((View) song.getParent()).setVisibility(View.VISIBLE);
        } else {
            ((View) song.getParent()).setVisibility(View.GONE);
        }
        Intent bi = registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
        if (bi != null) {
            int level = bi.getIntExtra(BatteryManager.EXTRA_LEVEL, -1);
            int scale = Math.max(1, bi.getIntExtra(BatteryManager.EXTRA_SCALE, 100));
            int st = bi.getIntExtra(BatteryManager.EXTRA_STATUS, -1);
            String note = st == BatteryManager.BATTERY_STATUS_CHARGING ? "  charging" : "";
            battery.setText("battery " + Math.round(level * 100f / scale) + "%" + note);
        }
    }
}
