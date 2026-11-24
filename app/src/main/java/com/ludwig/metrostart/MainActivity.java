package com.ludwig.metrostart;

import android.animation.ValueAnimator;
import android.app.Activity;
import android.app.Dialog;
import android.content.BroadcastReceiver;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorMatrix;
import android.graphics.ColorMatrixColorFilter;
import android.graphics.Typeface;
import android.graphics.drawable.AdaptiveIconDrawable;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.provider.AlarmClock;
import android.provider.Settings;
import android.text.format.DateFormat;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.VelocityTracker;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.view.animation.DecelerateInterpolator;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Metro Start - a Windows Phone style home screen.
 * Page 1: live tile "Start" screen. Page 2: alphabetical app list.
 */
public class MainActivity extends Activity {

    static final int[] PALETTE = {
            0xFFA4C400, 0xFF60A917, 0xFF008A00, 0xFF00ABA9, 0xFF1BA1E2,
            0xFF0050EF, 0xFF6A00FF, 0xFFAA00FF, 0xFFF472D0, 0xFFD80073,
            0xFFA20025, 0xFFE51400, 0xFFFA6800, 0xFFF0A30A, 0xFFE3C800,
            0xFF825A2C, 0xFF6D8764, 0xFF647687, 0xFF76608A, 0xFF87794E
    };

    static final String PREFS = "metro";
    static final String[] PREFERRED = {
            "com.android.settings",
            "com.spotify.music",
            "com.google.android.apps.youtube.music",
            "com.qobuz.music",
            "com.aspiro.tidal",
            "com.android.chrome",
            "com.google.android.documentsui",
            "com.android.vending"
    };

    static class AppEntry {
        String label;
        String key;
        String pkg;
        ComponentName cn;
        Drawable icon;
    }

    static class Pin {
        String key;
        char size; // 's' small, 'm' medium, 'w' wide
        Pin(String k, char s) {
            key = k;
            size = s;
        }
    }

    static class Glyph {
        Bitmap bmp;
        boolean tint;
        int box;
    }

    PackageManager pm;
    SharedPreferences sp;
    final List<AppEntry> apps = new ArrayList<>();
    final Map<String, AppEntry> byKey = new HashMap<>();
    final Map<String, Integer> colorCache = new HashMap<>();
    final List<Pin> pins = new ArrayList<>();
    float density;
    int accent;
    boolean mixed;
    int page = 0;

    Pager pager;
    ScrollView startScroll;
    FrameLayout canvas;
    ScrollView allScroll;
    LinearLayout allList;
    TextView clockTime, clockDate;
    final Handler handler = new Handler(Looper.getMainLooper());
    BroadcastReceiver pkgReceiver;

    final Runnable tick = new Runnable() {
        @Override
        public void run() {
            updateClock();
            handler.postDelayed(this, 15000);
        }
    };

    // ------------------------------------------------------------------ lifecycle

    @Override
    protected void onCreate(android.os.Bundle b) {
        super.onCreate(b);
        pm = getPackageManager();
        sp = getSharedPreferences(PREFS, MODE_PRIVATE);
        density = getResources().getDisplayMetrics().density;
        accent = sp.getInt("accent", PALETTE[5]);
        mixed = sp.getBoolean("mixed", false);

        // ---- Start page
        FrameLayout startPage = new FrameLayout(this);
        startScroll = new ScrollView(this);
        startScroll.setVerticalScrollBarEnabled(false);
        startScroll.setOverScrollMode(View.OVER_SCROLL_NEVER);
        canvas = new FrameLayout(this);
        canvas.setPadding(0, 0, 0, dp(96));
        startScroll.addView(canvas, new ScrollView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        startPage.addView(startScroll, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        TextView arrow = circle("→", 22);
        arrow.setOnClickListener(v -> pager.setPage(1, true));
        FrameLayout.LayoutParams alp = new FrameLayout.LayoutParams(dp(48), dp(48),
                Gravity.BOTTOM | Gravity.END);
        alp.setMargins(0, 0, dp(18), dp(18));
        startPage.addView(arrow, alp);

        TextView dots = circle("•••", 10);
        dots.setOnClickListener(v -> showSettings());
        FrameLayout.LayoutParams dlp = new FrameLayout.LayoutParams(dp(48), dp(48),
                Gravity.BOTTOM | Gravity.START);
        dlp.setMargins(dp(18), 0, 0, dp(18));
        startPage.addView(dots, dlp);

        // ---- All apps page
        FrameLayout appsPage = new FrameLayout(this);
        allScroll = new ScrollView(this);
        allScroll.setVerticalScrollBarEnabled(false);
        allScroll.setOverScrollMode(View.OVER_SCROLL_NEVER);
        allList = new LinearLayout(this);
        allList.setOrientation(LinearLayout.VERTICAL);
        allList.setPadding(dp(16), dp(14), dp(16), dp(96));
        allScroll.addView(allList, new ScrollView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        appsPage.addView(allScroll, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        TextView back = circle("←", 22);
        back.setOnClickListener(v -> pager.setPage(0, true));
        FrameLayout.LayoutParams blp = new FrameLayout.LayoutParams(dp(48), dp(48),
                Gravity.BOTTOM | Gravity.START);
        blp.setMargins(dp(18), 0, 0, dp(18));
        appsPage.addView(back, blp);

        pager = new Pager(this);
        pager.setBackgroundColor(Color.BLACK);
        pager.addView(startPage, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        pager.addView(appsPage, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        setContentView(pager);

        loadApps();
        loadPins();
        rebuildStart();
        rebuildAll();
        animateTilesIn();

        pkgReceiver = new BroadcastReceiver() {
            @Override
            public void onReceive(Context c, Intent i) {
                loadApps();
                rebuildStart();
                rebuildAll();
            }
        };
        IntentFilter f = new IntentFilter();
        f.addAction(Intent.ACTION_PACKAGE_ADDED);
        f.addAction(Intent.ACTION_PACKAGE_REMOVED);
        f.addAction(Intent.ACTION_PACKAGE_CHANGED);
        f.addDataScheme("package");
        if (Build.VERSION.SDK_INT >= 33) {
            registerReceiver(pkgReceiver, f, Context.RECEIVER_EXPORTED);
        } else {
            registerReceiver(pkgReceiver, f);
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        handler.post(tick);
    }

    @Override
    protected void onPause() {
        super.onPause();
        handler.removeCallbacks(tick);
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        try {
            unregisterReceiver(pkgReceiver);
        } catch (Exception ignored) {
        }
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        // Home button pressed
        if (page != 0) {
            pager.setPage(0, true);
        } else {
            startScroll.smoothScrollTo(0, 0);
            animateTilesIn();
        }
    }

    @Override
    public void onBackPressed() {
        if (page != 0) {
            pager.setPage(0, true);
        } else {
            startScroll.smoothScrollTo(0, 0);
        }
    }

    // ------------------------------------------------------------------ data

    void loadApps() {
        apps.clear();
        byKey.clear();
        colorCache.clear();
        Intent q = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER);
        for (ResolveInfo ri : pm.queryIntentActivities(q, 0)) {
            String pkg = ri.activityInfo.packageName;
            if (pkg.equals(getPackageName())) continue;
            AppEntry e = new AppEntry();
            e.pkg = pkg;
            e.cn = new ComponentName(pkg, ri.activityInfo.name);
            e.key = e.cn.flattenToString();
            e.label = String.valueOf(ri.loadLabel(pm));
            e.icon = ri.loadIcon(pm);
            apps.add(e);
            byKey.put(e.key, e);
        }
        Collections.sort(apps, (a, b2) -> a.label.compareToIgnoreCase(b2.label));
    }

    void loadPins() {
        pins.clear();
        String s = sp.getString("pins", null);
        if (s == null) {
            defaultPins();
            savePins();
            return;
        }
        for (String part : s.split(";")) {
            if (part.isEmpty()) continue;
            int i = part.lastIndexOf('|');
            if (i < 0 || i + 1 >= part.length()) continue;
            pins.add(new Pin(part.substring(0, i), part.charAt(i + 1)));
        }
    }

    void savePins() {
        StringBuilder sb = new StringBuilder();
        for (Pin p : pins) sb.append(p.key).append('|').append(p.size).append(';');
        sp.edit().putString("pins", sb.toString()).apply();
    }

    void defaultPins() {
        pins.clear();
        pins.add(new Pin("clock", 'w'));
        Set<String> used = new HashSet<>();
        int fiio = 0;
        for (AppEntry e : apps) {
            if (e.pkg.toLowerCase(Locale.ROOT).contains("fiio")
                    || e.label.toLowerCase(Locale.ROOT).contains("fiio")) {
                if (used.add(e.key)) {
                    pins.add(new Pin(e.key, 'm'));
                    if (++fiio >= 2) break;
                }
            }
        }
        for (String p : PREFERRED) {
            for (AppEntry e : apps) {
                if (e.pkg.equals(p) && used.add(e.key)) pins.add(new Pin(e.key, 'm'));
            }
        }
        for (AppEntry e : apps) {
            if (pins.size() >= 14) break;
            if (used.add(e.key)) pins.add(new Pin(e.key, 's'));
        }
    }

    boolean isPinned(String key) {
        for (Pin p : pins) if (p.key.equals(key)) return true;
        return false;
    }

    // ------------------------------------------------------------------ Start screen

    void rebuildStart() {
        canvas.removeAllViews();
        clockTime = null;
        clockDate = null;
        int W = getResources().getDisplayMetrics().widthPixels;
        int margin = dp(10);
        int gap = dp(6);
        int u = (W - 2 * margin - 3 * gap) / 4;
        boolean[][] occ = new boolean[400][4];

        for (Pin pin : pins) {
            if (!pin.key.equals("clock") && byKey.get(pin.key) == null) continue;
            int cw = pin.size == 's' ? 1 : pin.size == 'm' ? 2 : 4;
            int ch = pin.size == 's' ? 1 : 2;
            int[] pos = place(occ, cw, ch);
            int x = margin + pos[1] * (u + gap);
            int y = dp(10) + pos[0] * (u + gap);
            int tw = cw * u + (cw - 1) * gap;
            int th = ch * u + (ch - 1) * gap;
            View t = makeTile(pin, tw, th);
            FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(tw, th,
                    Gravity.TOP | Gravity.START);
            lp.leftMargin = x;
            lp.topMargin = y;
            canvas.addView(t, lp);
        }
        updateClock();
    }

    int[] place(boolean[][] occ, int cw, int ch) {
        for (int r = 0; r < 390; r++) {
            for (int c = 0; c <= 4 - cw; c++) {
                boolean ok = true;
                for (int rr = r; rr < r + ch && ok; rr++) {
                    for (int cc = c; cc < c + cw; cc++) {
                        if (occ[rr][cc]) {
                            ok = false;
                            break;
                        }
                    }
                }
                if (ok) {
                    for (int rr = r; rr < r + ch; rr++)
                        for (int cc = c; cc < c + cw; cc++) occ[rr][cc] = true;
                    return new int[]{r, c};
                }
            }
        }
        return new int[]{0, 0};
    }

    View makeTile(final Pin pin, int tw, int th) {
        FrameLayout t = new FrameLayout(this);
        final boolean isClock = pin.key.equals("clock");
        final AppEntry e = isClock ? null : byKey.get(pin.key);
        t.setBackgroundColor(isClock ? accent : tileColor(e));

        if (isClock) {
            LinearLayout ll = new LinearLayout(this);
            ll.setOrientation(LinearLayout.VERTICAL);
            ll.setGravity(Gravity.BOTTOM | Gravity.START);
            ll.setPadding(dp(10), dp(6), dp(10), dp(8));
            clockTime = new TextView(this);
            clockTime.setTextColor(Color.WHITE);
            clockTime.setTypeface(Typeface.create("sans-serif-light", Typeface.NORMAL));
            clockTime.setTextSize(pin.size == 's' ? 15 : pin.size == 'm' ? 34 : 50);
            clockTime.setIncludeFontPadding(false);
            ll.addView(clockTime);
            if (pin.size != 's') {
                clockDate = new TextView(this);
                clockDate.setTextColor(Color.WHITE);
                clockDate.setTextSize(pin.size == 'm' ? 12 : 16);
                clockDate.setTypeface(Typeface.create("sans-serif-light", Typeface.NORMAL));
                ll.addView(clockDate);
            }
            t.addView(ll, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        } else {
            int g = pin.size == 's' ? (int) (tw * 0.62f)
                    : pin.size == 'm' ? (int) (tw * 0.40f) : (int) (th * 0.40f);
            addGlyph(t, e, g, Gravity.CENTER);
            if (pin.size != 's') {
                TextView lbl = new TextView(this);
                lbl.setText(e.label);
                lbl.setTextColor(Color.WHITE);
                lbl.setTextSize(12);
                lbl.setSingleLine(true);
                lbl.setEllipsize(android.text.TextUtils.TruncateAt.END);
                lbl.setPadding(dp(9), 0, dp(6), dp(7));
                t.addView(lbl, new FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                        Gravity.BOTTOM | Gravity.START));
            }
        }

        t.setOnTouchListener((v, ev) -> {
            switch (ev.getActionMasked()) {
                case MotionEvent.ACTION_DOWN: {
                    float nx = (ev.getX() / Math.max(1, v.getWidth()) - 0.5f) * 2f;
                    float ny = (ev.getY() / Math.max(1, v.getHeight()) - 0.5f) * 2f;
                    v.setCameraDistance(8000f * density);
                    v.animate().rotationY(nx * 9f).rotationX(-ny * 9f)
                            .scaleX(0.95f).scaleY(0.95f).setDuration(80).start();
                    break;
                }
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                    v.animate().rotationY(0f).rotationX(0f).scaleX(1f).scaleY(1f)
                            .setDuration(110).start();
                    break;
                default:
                    break;
            }
            return false;
        });
        t.setOnClickListener(v -> {
            if (isClock) {
                try {
                    startActivity(new Intent(AlarmClock.ACTION_SHOW_ALARMS)
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
                } catch (Exception ignored) {
                }
            } else {
                launch(e);
            }
        });
        t.setOnLongClickListener(v -> {
            showTileMenu(pin);
            return true;
        });
        return t;
    }

    void animateTilesIn() {
        int n = canvas.getChildCount();
        for (int i = 0; i < n; i++) {
            View v = canvas.getChildAt(i);
            ViewGroup.LayoutParams lp = v.getLayoutParams();
            v.setCameraDistance(8000f * density);
            v.setPivotX(0f);
            v.setPivotY(lp.height / 2f);
            v.setAlpha(0f);
            v.setRotationY(-55f);
            v.animate().alpha(1f).rotationY(0f)
                    .setStartDelay(Math.min(i * 25L, 400L)).setDuration(320)
                    .setInterpolator(new DecelerateInterpolator(1.5f)).start();
        }
    }

    void updateClock() {
        if (clockTime == null) return;
        boolean h24 = DateFormat.is24HourFormat(this);
        Date now = new Date();
        clockTime.setText(new SimpleDateFormat(h24 ? "HH:mm" : "h:mm", Locale.getDefault()).format(now));
        if (clockDate != null) {
            clockDate.setText(new SimpleDateFormat("EEEE d MMMM", Locale.getDefault()).format(now));
        }
    }

    // ------------------------------------------------------------------ Glyphs / colours

    int tileColor(AppEntry e) {
        if (!mixed || e == null) return accent;
        Integer cached = colorCache.get(e.key);
        if (cached != null) return cached;
        int c = PALETTE[Math.abs(e.pkg.hashCode()) % PALETTE.length];
        if (e.icon instanceof AdaptiveIconDrawable) {
            Drawable bg = ((AdaptiveIconDrawable) e.icon).getBackground();
            if (bg instanceof ColorDrawable) {
                int bc = ((ColorDrawable) bg).getColor() | 0xFF000000;
                float[] hsv = new float[3];
                Color.colorToHSV(bc, hsv);
                if (hsv[1] > 0.35f && hsv[2] > 0.3f) c = bc;
            }
        }
        colorCache.put(e.key, c);
        return c;
    }

    Bitmap render(Drawable d, int size) {
        Bitmap b = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(b);
        d.setBounds(0, 0, size, size);
        d.draw(c);
        return b;
    }

    boolean fullBleed(Bitmap b) {
        int s = b.getWidth();
        int lo = s / 6, hi = s - s / 6;
        int n = 0, tot = 0;
        for (int i = 0; i < 24; i++) {
            for (int j = 0; j < 24; j++) {
                int x = lo + (hi - lo) * i / 24;
                int y = lo + (hi - lo) * j / 24;
                tot++;
                if (Color.alpha(b.getPixel(x, y)) > 200) n++;
            }
        }
        return n > tot * 0.8;
    }

    Glyph glyphOf(AppEntry e, int g) {
        Glyph out = new Glyph();
        Drawable d = e.icon;
        if (d instanceof AdaptiveIconDrawable) {
            AdaptiveIconDrawable ai = (AdaptiveIconDrawable) d;
            int big = (int) (g * 1.5f);
            Drawable layer = null;
            if (Build.VERSION.SDK_INT >= 33) layer = ai.getMonochrome();
            if (layer == null) layer = ai.getForeground();
            if (layer != null) {
                Bitmap b = render(layer, big);
                if (!fullBleed(b)) {
                    out.bmp = b;
                    out.tint = true;
                    out.box = big;
                    return out;
                }
            }
        }
        out.bmp = render(d, g);
        out.tint = false;
        out.box = g;
        return out;
    }

    void addGlyph(FrameLayout parent, AppEntry e, int g, int gravity) {
        Glyph gl = glyphOf(e, g);
        ImageView iv = new ImageView(this);
        iv.setImageBitmap(gl.bmp);
        iv.setScaleType(ImageView.ScaleType.FIT_CENTER);
        if (gl.tint) iv.setColorFilter(whiteFilter());
        parent.addView(iv, new FrameLayout.LayoutParams(gl.box, gl.box, gravity));
    }

    ColorMatrixColorFilter whiteFilter() {
        return new ColorMatrixColorFilter(new ColorMatrix(new float[]{
                0, 0, 0, 0, 255,
                0, 0, 0, 0, 255,
                0, 0, 0, 0, 255,
                0, 0, 0, 1, 0}));
    }

    // ------------------------------------------------------------------ All apps

    void rebuildAll() {
        allList.removeAllViews();
        char last = 0;
        for (AppEntry e : apps) {
            char ch = e.label.isEmpty() ? '#' : Character.toUpperCase(e.label.charAt(0));
            if (!Character.isLetter(ch)) ch = '#';
            if (ch != last) {
                last = ch;
                allList.addView(letterRow(ch));
            }
            allList.addView(appRow(e));
        }
    }

    View letterRow(char ch) {
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, dp(12), 0, dp(4));
        TextView box = new TextView(this);
        box.setText(String.valueOf(ch));
        box.setTextColor(accent);
        box.setTextSize(26);
        box.setGravity(Gravity.CENTER);
        box.setTypeface(Typeface.create("sans-serif-light", Typeface.NORMAL));
        box.setBackgroundColor(0xFF262626);
        row.addView(box, new LinearLayout.LayoutParams(dp(52), dp(52)));
        return row;
    }

    View appRow(final AppEntry e) {
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, dp(6), 0, dp(6));

        FrameLayout box = new FrameLayout(this);
        box.setBackgroundColor(tileColor(e));
        addGlyph(box, e, dp(30), Gravity.CENTER);
        row.addView(box, new LinearLayout.LayoutParams(dp(52), dp(52)));

        TextView name = new TextView(this);
        name.setText(e.label);
        name.setTextColor(Color.WHITE);
        name.setTextSize(22);
        name.setSingleLine(true);
        name.setEllipsize(android.text.TextUtils.TruncateAt.END);
        name.setTypeface(Typeface.create("sans-serif-light", Typeface.NORMAL));
        LinearLayout.LayoutParams nlp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        nlp.leftMargin = dp(16);
        row.addView(name, nlp);

        row.setOnClickListener(v -> launch(e));
        row.setOnLongClickListener(v -> {
            showAppMenu(e);
            return true;
        });
        return row;
    }

    // ------------------------------------------------------------------ actions / menus

    void launch(AppEntry e) {
        if (e == null) return;
        try {
            startActivity(new Intent(Intent.ACTION_MAIN)
                    .addCategory(Intent.CATEGORY_LAUNCHER)
                    .setComponent(e.cn)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED));
        } catch (Exception ex) {
            Toast.makeText(this, "Can't open " + e.label, Toast.LENGTH_SHORT).show();
        }
    }

    void showTileMenu(final Pin pin) {
        AppEntry e = byKey.get(pin.key);
        String title = pin.key.equals("clock") ? "clock" : (e != null ? e.label : "tile");
        List<String> labels = new ArrayList<>();
        List<Runnable> acts = new ArrayList<>();

        labels.add("unpin from start");
        acts.add(() -> {
            pins.remove(pin);
            savePins();
            rebuildStart();
        });
        for (final char s : new char[]{'s', 'm', 'w'}) {
            if (s == pin.size) continue;
            labels.add(s == 's' ? "small" : s == 'm' ? "medium" : "wide");
            acts.add(() -> {
                pin.size = s;
                savePins();
                rebuildStart();
            });
        }
        final int idx = pins.indexOf(pin);
        if (idx > 0) {
            labels.add("move earlier");
            acts.add(() -> {
                Collections.swap(pins, idx, idx - 1);
                savePins();
                rebuildStart();
            });
        }
        if (idx >= 0 && idx < pins.size() - 1) {
            labels.add("move later");
            acts.add(() -> {
                Collections.swap(pins, idx, idx + 1);
                savePins();
                rebuildStart();
            });
        }
        showMenu(title, labels, acts);
    }

    void showAppMenu(final AppEntry e) {
        List<String> labels = new ArrayList<>();
        List<Runnable> acts = new ArrayList<>();
        if (isPinned(e.key)) {
            labels.add("unpin from start");
            acts.add(() -> {
                for (int i = pins.size() - 1; i >= 0; i--)
                    if (pins.get(i).key.equals(e.key)) pins.remove(i);
                savePins();
                rebuildStart();
            });
        } else {
            labels.add("pin to start");
            acts.add(() -> {
                pins.add(new Pin(e.key, 'm'));
                savePins();
                rebuildStart();
                pager.setPage(0, true);
                startScroll.post(() -> startScroll.fullScroll(View.FOCUS_DOWN));
            });
        }
        labels.add("app info");
        acts.add(() -> {
            try {
                startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                        Uri.parse("package:" + e.pkg)));
            } catch (Exception ignored) {
            }
        });
        labels.add("uninstall");
        acts.add(() -> {
            try {
                startActivity(new Intent(Intent.ACTION_DELETE, Uri.parse("package:" + e.pkg)));
            } catch (Exception ignored) {
            }
        });
        showMenu(e.label, labels, acts);
    }

    void showSettings() {
        List<String> labels = new ArrayList<>();
        List<Runnable> acts = new ArrayList<>();
        labels.add("accent colour");
        acts.add(this::showAccentPicker);
        labels.add(mixed ? "mixed tile colours: on" : "mixed tile colours: off");
        acts.add(() -> {
            mixed = !mixed;
            sp.edit().putBoolean("mixed", mixed).apply();
            colorCache.clear();
            rebuildStart();
            rebuildAll();
            animateTilesIn();
        });
        labels.add("reset start screen");
        acts.add(() -> {
            defaultPins();
            savePins();
            rebuildStart();
            animateTilesIn();
        });
        labels.add("default home app");
        acts.add(() -> {
            try {
                startActivity(new Intent(Settings.ACTION_HOME_SETTINGS));
            } catch (Exception ex) {
                try {
                    startActivity(new Intent(Settings.ACTION_SETTINGS));
                } catch (Exception ignored) {
                }
            }
        });
        showMenu("settings", labels, acts);
    }

    void showAccentPicker() {
        final Dialog dlg = newOverlay();
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setGravity(Gravity.CENTER_HORIZONTAL);
        col.setPadding(dp(16), dp(16), dp(16), dp(16));

        TextView title = new TextView(this);
        title.setText("ACCENT COLOUR");
        title.setTextColor(0xFF999999);
        title.setTextSize(14);
        title.setPadding(0, 0, 0, dp(12));
        col.addView(title);

        int perRow = 5;
        for (int r = 0; r < PALETTE.length / perRow; r++) {
            LinearLayout row = new LinearLayout(this);
            for (int c = 0; c < perRow; c++) {
                final int color = PALETTE[r * perRow + c];
                View sw = new View(this);
                sw.setBackgroundColor(color);
                sw.setOnClickListener(v -> {
                    accent = color;
                    mixed = false;
                    sp.edit().putInt("accent", accent).putBoolean("mixed", false).apply();
                    colorCache.clear();
                    rebuildStart();
                    rebuildAll();
                    animateTilesIn();
                    dlg.dismiss();
                });
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(56), dp(56));
                lp.setMargins(dp(3), dp(3), dp(3), dp(3));
                row.addView(sw, lp);
            }
            col.addView(row);
        }
        showOverlay(dlg, col);
    }

    Dialog newOverlay() {
        return new Dialog(this, android.R.style.Theme_Translucent_NoTitleBar);
    }

    void showOverlay(final Dialog dlg, View content) {
        FrameLayout bg = new FrameLayout(this);
        bg.setBackgroundColor(0xE6000000);
        bg.setOnClickListener(v -> dlg.dismiss());
        bg.addView(content, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.CENTER_VERTICAL));
        dlg.setContentView(bg);
        dlg.show();
        if (dlg.getWindow() != null) {
            dlg.getWindow().setLayout(ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT);
        }
    }

    void showMenu(String title, List<String> labels, final List<Runnable> actions) {
        final Dialog dlg = newOverlay();
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(dp(28), dp(16), dp(28), dp(16));

        TextView tt = new TextView(this);
        tt.setText(title.toUpperCase(Locale.getDefault()));
        tt.setTextColor(0xFF999999);
        tt.setTextSize(14);
        tt.setPadding(0, 0, 0, dp(10));
        col.addView(tt);

        for (int i = 0; i < labels.size(); i++) {
            final int idx = i;
            TextView item = new TextView(this);
            item.setText(labels.get(i));
            item.setTextColor(Color.WHITE);
            item.setTextSize(26);
            item.setTypeface(Typeface.create("sans-serif-light", Typeface.NORMAL));
            item.setPadding(0, dp(9), 0, dp(9));
            item.setOnClickListener(v -> {
                dlg.dismiss();
                actions.get(idx).run();
            });
            col.addView(item);
        }
        showOverlay(dlg, col);
    }

    // ------------------------------------------------------------------ helpers

    int dp(float v) {
        return Math.round(v * density);
    }

    TextView circle(String s, int sp) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextColor(Color.WHITE);
        t.setTextSize(sp);
        t.setGravity(Gravity.CENTER);
        GradientDrawable g = new GradientDrawable();
        g.setShape(GradientDrawable.OVAL);
        g.setStroke(dp(2), Color.WHITE);
        g.setColor(0xB3000000);
        t.setBackground(g);
        return t;
    }

    // ------------------------------------------------------------------ pager

    class Pager extends FrameLayout {
        final int slop;
        float downX, downY, lastX;
        boolean dragging;
        VelocityTracker vt;
        float offset;
        ValueAnimator anim;

        Pager(Context c) {
            super(c);
            slop = ViewConfiguration.get(c).getScaledTouchSlop();
        }

        void applyOffset() {
            int w = getWidth();
            for (int i = 0; i < getChildCount(); i++) {
                getChildAt(i).setTranslationX(offset + i * w);
            }
        }

        @Override
        protected void onSizeChanged(int w, int h, int ow, int oh) {
            super.onSizeChanged(w, h, ow, oh);
            offset = -page * w;
            applyOffset();
        }

        void setPage(int p, boolean animate) {
            page = p;
            final float to = -p * (float) getWidth();
            if (anim != null) anim.cancel();
            if (!animate) {
                offset = to;
                applyOffset();
                return;
            }
            anim = ValueAnimator.ofFloat(offset, to);
            anim.setDuration(260);
            anim.setInterpolator(new DecelerateInterpolator(1.6f));
            anim.addUpdateListener(a -> {
                offset = (float) a.getAnimatedValue();
                applyOffset();
            });
            anim.start();
        }

        @Override
        public boolean onInterceptTouchEvent(MotionEvent ev) {
            switch (ev.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    downX = ev.getX();
                    downY = ev.getY();
                    dragging = false;
                    if (vt != null) vt.recycle();
                    vt = VelocityTracker.obtain();
                    vt.addMovement(ev);
                    if (anim != null) anim.cancel();
                    break;
                case MotionEvent.ACTION_MOVE: {
                    if (vt != null) vt.addMovement(ev);
                    float dx = ev.getX() - downX;
                    float dy = ev.getY() - downY;
                    if (!dragging && Math.abs(dx) > slop && Math.abs(dx) > Math.abs(dy) * 1.5f) {
                        dragging = true;
                        lastX = ev.getX();
                    }
                    break;
                }
                default:
                    break;
            }
            return dragging;
        }

        @Override
        public boolean onTouchEvent(MotionEvent ev) {
            if (vt == null) vt = VelocityTracker.obtain();
            vt.addMovement(ev);
            switch (ev.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    downX = ev.getX();
                    downY = ev.getY();
                    return true;
                case MotionEvent.ACTION_MOVE: {
                    if (!dragging) {
                        float dx = ev.getX() - downX;
                        float dy = ev.getY() - downY;
                        if (Math.abs(dx) > slop && Math.abs(dx) > Math.abs(dy) * 1.5f) {
                            dragging = true;
                            lastX = ev.getX();
                        }
                    }
                    if (dragging) {
                        float dx = ev.getX() - lastX;
                        lastX = ev.getX();
                        offset = Math.max(-getWidth(), Math.min(0, offset + dx));
                        applyOffset();
                    }
                    return true;
                }
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                    if (dragging) {
                        vt.computeCurrentVelocity(1000);
                        float vx = vt.getXVelocity();
                        int target;
                        if (Math.abs(vx) > 800) target = vx < 0 ? 1 : 0;
                        else target = offset < -getWidth() / 2f ? 1 : 0;
                        dragging = false;
                        setPage(target, true);
                    }
                    vt.recycle();
                    vt = null;
                    return true;
                default:
                    return true;
            }
        }
    }
}
