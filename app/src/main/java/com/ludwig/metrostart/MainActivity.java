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
import android.graphics.Color;
import android.graphics.Rect;
import android.graphics.Typeface;
import android.graphics.drawable.AdaptiveIconDrawable;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.BatteryManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.AlarmClock;
import android.provider.Settings;
import android.text.Editable;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.text.format.DateFormat;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.VelocityTracker;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.view.animation.AccelerateInterpolator;
import android.view.animation.DecelerateInterpolator;
import android.view.animation.LinearInterpolator;
import android.view.animation.OvershootInterpolator;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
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
 * Metro - a Windows Phone style home screen for the FiiO M21.
 * Page 1: live tiles. Page 2: search, settings and the A to Z app list.
 */
public class MainActivity extends Activity implements NowPlaying.Listener {

    static final int[] PALETTE = {
            0xFFA4C400, 0xFF60A917, 0xFF008A00, 0xFF00ABA9, 0xFF1BA1E2,
            0xFF0050EF, 0xFF6A00FF, 0xFFAA00FF, 0xFFF472D0, 0xFFD80073,
            0xFFA20025, 0xFFE51400, 0xFFFA6800, 0xFFF0A30A, 0xFFE3C800,
            0xFF825A2C, 0xFF6D8764, 0xFF647687, 0xFF76608A, 0xFF87794E
    };
    static final int CHROME = 0xFF1F1F1F;
    static final int DIM_TEXT = 0xFF8A8A8A;

    static final String PREFS = "metro";
    static final String CLOCK = "clock";
    static final String MUSIC = "music";
    static final String[] PREFERRED = {
            "com.android.settings",
            "com.maxmpz.audioplayer",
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

    PackageManager pm;
    SharedPreferences sp;
    NowPlaying np;
    final List<AppEntry> apps = new ArrayList<>();
    final Map<String, AppEntry> byKey = new HashMap<>();
    final Map<String, Integer> autoColors = new HashMap<>();
    final Map<String, Integer> customColors = new HashMap<>();
    final Map<String, Bitmap> glyphCache = new HashMap<>();
    final List<Pin> pins = new ArrayList<>();
    final Map<Pin, View> tileViews = new HashMap<>();
    final Map<Pin, Rect> pinRects = new HashMap<>();
    final Map<Character, View> headers = new HashMap<>();
    float density;
    int accent;
    boolean mixed;
    boolean whiteIcons;
    boolean wallpaper;
    int cols;
    int page = 0;
    int unit, gap, margin, slop;

    Pager pager;
    FrameLayout startPage, appsPage;
    ScrollView startScroll;
    FrameLayout canvas;
    ScrollView allScroll;
    LinearLayout allList;
    EditText search;
    TextView clockTime, clockDate, clockBattery;
    ImageView musicArt;
    View musicScrim;
    Icon musicNote, musicPlay;
    TextView musicTitle, musicArtist, musicSource;
    View musicControls;
    View musicTile, musicFill, musicBar;
    TextView musicElapsed, musicTotal;
    String lastTrackKey;
    boolean lastPlaying;
    float lastProgress = -1;
    boolean launching;
    final Handler handler = new Handler(Looper.getMainLooper());
    BroadcastReceiver pkgReceiver;

    // edit mode (long-press a tile)
    boolean editMode;
    Pin editing;
    boolean dragging;
    View dragView;
    float downRawX, downRawY, lastRawX, lastRawY, startTx, startTy;
    int downScroll;
    Pin swapGuard;

    final Runnable tick = new Runnable() {
        @Override
        public void run() {
            updateClock();
            handler.postDelayed(this, 15000);
        }
    };

    final Runnable progressTick = new Runnable() {
        @Override
        public void run() {
            updateProgress(false);
            handler.postDelayed(this, 500);
        }
    };

    final Runnable autoScroll = new Runnable() {
        @Override
        public void run() {
            if (!dragging) return;
            int[] loc = new int[2];
            startScroll.getLocationOnScreen(loc);
            float y = lastRawY - loc[1];
            int zone = dp(72);
            int d = 0;
            if (y < zone) d = -dp(10);
            else if (y > startScroll.getHeight() - zone) d = dp(10);
            if (d != 0) {
                startScroll.scrollBy(0, d);
                updateDrag();
            }
            handler.postDelayed(this, 16);
        }
    };

    // ------------------------------------------------------------------ lifecycle

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        pm = getPackageManager();
        sp = getSharedPreferences(PREFS, MODE_PRIVATE);
        density = getResources().getDisplayMetrics().density;
        slop = ViewConfiguration.get(this).getScaledTouchSlop();
        accent = sp.getInt("accent", PALETTE[5]);
        mixed = sp.getBoolean("mixed", false);
        whiteIcons = sp.getBoolean("whiteIcons", true);
        wallpaper = sp.getBoolean("wallpaper", false);
        cols = sp.getInt("cols", 4);
        loadCustomColors();
        np = new NowPlaying(this, this);

        buildUi();
        loadApps();
        loadPins();
        applyWallpaper();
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
        handler.post(progressTick);
        np.start();
        updateMusic();
        if (launching) {
            // coming back from an app: tiles turnstile back in
            launching = false;
            resetList();
            if (page == 0) animateTilesIn();
        }
    }

    @Override
    protected void onPause() {
        super.onPause();
        handler.removeCallbacks(tick);
        handler.removeCallbacks(progressTick);
        np.stop();
        if (dragging) endDrag();
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        np.release();
        try {
            unregisterReceiver(pkgReceiver);
        } catch (Exception ignored) {
        }
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        // Home button pressed
        exitEdit();
        if (page != 0) {
            pager.setPage(0, true);
        } else {
            startScroll.smoothScrollTo(0, 0);
            animateTilesIn();
        }
    }

    @Override
    public void onBackPressed() {
        if (editMode) {
            exitEdit();
        } else if (page != 0) {
            pager.setPage(0, true);
        } else {
            startScroll.smoothScrollTo(0, 0);
        }
    }

    @Override
    public void onMusicChanged() {
        updateMusic();
    }

    // ------------------------------------------------------------------ layout

    void buildUi() {
        // ---- Start page
        startPage = new FrameLayout(this);
        startScroll = new ScrollView(this);
        startScroll.setVerticalScrollBarEnabled(false);
        startScroll.setOverScrollMode(View.OVER_SCROLL_NEVER);
        canvas = new FrameLayout(this);
        canvas.setClipChildren(false);
        canvas.setOnClickListener(v -> exitEdit());
        startScroll.addView(canvas, new ScrollView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        startPage.addView(startScroll, match());

        // ---- Apps page: search + settings on top, A to Z list below
        appsPage = new FrameLayout(this);
        LinearLayout appsCol = new LinearLayout(this);
        appsCol.setOrientation(LinearLayout.VERTICAL);

        LinearLayout bar = new LinearLayout(this);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setPadding(dp(16), dp(14), dp(6), dp(8));

        LinearLayout box = new LinearLayout(this);
        box.setGravity(Gravity.CENTER_VERTICAL);
        box.setBackgroundColor(CHROME);
        Icon glass = new Icon(this, Icon.SEARCH, 0.22f);
        glass.setColor(DIM_TEXT);
        box.addView(glass, new LinearLayout.LayoutParams(dp(40), dp(44)));
        search = new EditText(this);
        search.setHint("search apps");
        search.setHintTextColor(DIM_TEXT);
        search.setTextColor(Color.WHITE);
        search.setTextSize(17);
        search.setSingleLine(true);
        search.setBackground(null);
        search.setPadding(0, 0, dp(10), 0);
        search.setImeOptions(EditorInfo.IME_ACTION_GO);
        search.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int a, int b2, int c) {
            }

            @Override
            public void onTextChanged(CharSequence s, int a, int b2, int c) {
            }

            @Override
            public void afterTextChanged(Editable s) {
                rebuildAll();
                allScroll.scrollTo(0, 0);
            }
        });
        search.setOnEditorActionListener((v, id, ev) -> {
            List<AppEntry> m = matches(query());
            if (!m.isEmpty()) launch(m.get(0));
            return true;
        });
        box.addView(search, new LinearLayout.LayoutParams(0, dp(44), 1f));
        bar.addView(box, new LinearLayout.LayoutParams(0, dp(44), 1f));

        Icon gear = new Icon(this, Icon.SETTINGS, 0.26f);
        gear.setOnClickListener(v -> showSettings());
        gear.setContentDescription("settings");
        bar.addView(gear, new LinearLayout.LayoutParams(dp(48), dp(48)));
        appsCol.addView(bar);

        allScroll = new ScrollView(this);
        allScroll.setVerticalScrollBarEnabled(false);
        allScroll.setOverScrollMode(View.OVER_SCROLL_NEVER);
        allList = new LinearLayout(this);
        allList.setOrientation(LinearLayout.VERTICAL);
        allList.setPadding(dp(16), dp(2), dp(16), dp(40));
        allScroll.addView(allList, new ScrollView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        appsCol.addView(allScroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        appsPage.addView(appsCol, match());

        pager = new Pager(this);
        pager.addView(startPage, match());
        pager.addView(appsPage, match());
        setContentView(pager);
    }

    FrameLayout.LayoutParams match() {
        return new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
    }

    void applyWallpaper() {
        if (wallpaper) {
            getWindow().addFlags(WindowManager.LayoutParams.FLAG_SHOW_WALLPAPER);
            getWindow().setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            getWindow().setStatusBarColor(0x55000000);
            getWindow().setNavigationBarColor(0x55000000);
            pager.setBackgroundColor(Color.TRANSPARENT);
            startPage.setBackgroundColor(0x33000000);
            appsPage.setBackgroundColor(0xD9000000);
        } else {
            getWindow().clearFlags(WindowManager.LayoutParams.FLAG_SHOW_WALLPAPER);
            getWindow().setBackgroundDrawable(new ColorDrawable(Color.BLACK));
            getWindow().setStatusBarColor(Color.BLACK);
            getWindow().setNavigationBarColor(Color.BLACK);
            pager.setBackgroundColor(Color.BLACK);
            startPage.setBackgroundColor(Color.TRANSPARENT);
            appsPage.setBackgroundColor(Color.TRANSPARENT);
        }
    }

    // ------------------------------------------------------------------ data

    void loadApps() {
        apps.clear();
        byKey.clear();
        autoColors.clear();
        glyphCache.clear();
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
            sp.edit().putBoolean("musicSeeded", true).apply();
            savePins();
            return;
        }
        for (String part : s.split(";")) {
            if (part.isEmpty()) continue;
            int i = part.lastIndexOf('|');
            if (i < 0 || i + 1 >= part.length()) continue;
            pins.add(new Pin(part.substring(0, i), part.charAt(i + 1)));
        }
        // Existing users get the new now playing tile once, right under the clock.
        if (!sp.getBoolean("musicSeeded", false)) {
            if (!isPinned(MUSIC)) pins.add(Math.min(1, pins.size()), new Pin(MUSIC, 'w'));
            sp.edit().putBoolean("musicSeeded", true).apply();
            savePins();
        }
    }

    void savePins() {
        StringBuilder sb = new StringBuilder();
        for (Pin p : pins) sb.append(p.key).append('|').append(p.size).append(';');
        sp.edit().putString("pins", sb.toString()).apply();
    }

    void defaultPins() {
        pins.clear();
        pins.add(new Pin(CLOCK, 'w'));
        pins.add(new Pin(MUSIC, 'w'));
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
            if (pins.size() >= 15) break;
            if (used.add(e.key)) pins.add(new Pin(e.key, 's'));
        }
    }

    boolean isPinned(String key) {
        for (Pin p : pins) if (p.key.equals(key)) return true;
        return false;
    }

    void loadCustomColors() {
        customColors.clear();
        String s = sp.getString("colors", "");
        for (String part : s.split(";")) {
            int i = part.lastIndexOf('=');
            if (i <= 0) continue;
            try {
                customColors.put(part.substring(0, i), (int) Long.parseLong(part.substring(i + 1), 16));
            } catch (NumberFormatException ignored) {
            }
        }
    }

    void saveCustomColors() {
        StringBuilder sb = new StringBuilder();
        for (Map.Entry<String, Integer> en : customColors.entrySet()) {
            sb.append(en.getKey()).append('=')
                    .append(Integer.toHexString(en.getValue())).append(';');
        }
        sp.edit().putString("colors", sb.toString()).apply();
    }

    // ------------------------------------------------------------------ Start screen

    int spanW(Pin p) {
        return Math.min(cols, p.size == 's' ? 1 : p.size == 'm' ? 2 : 4);
    }

    int spanH(Pin p) {
        return p.size == 's' ? 1 : 2;
    }

    boolean valid(Pin p) {
        return p.key.equals(CLOCK) || p.key.equals(MUSIC) || byKey.containsKey(p.key);
    }

    void rebuildStart() {
        canvas.removeAllViews();
        tileViews.clear();
        clockTime = clockDate = clockBattery = null;
        musicArt = null;
        musicTile = musicFill = musicBar = null;
        musicElapsed = musicTotal = null;
        int W = getResources().getDisplayMetrics().widthPixels;
        margin = dp(cols == 4 ? 12 : 8);
        gap = dp(cols == 4 ? 6 : 4);
        unit = (W - 2 * margin - (cols - 1) * gap) / cols;

        for (Pin pin : pins) {
            if (!valid(pin)) continue;
            int tw = spanW(pin) * unit + (spanW(pin) - 1) * gap;
            int th = spanH(pin) * unit + (spanH(pin) - 1) * gap;
            View t = makeTile(pin, tw, th);
            canvas.addView(t, new FrameLayout.LayoutParams(tw, th, Gravity.TOP | Gravity.START));
            tileViews.put(pin, t);
        }
        layoutTiles(false, null);
        updateClock();
        updateMusic();
        if (editMode) {
            if (editing != null && !tileViews.containsKey(editing)) editing = null;
            applyEditVisuals();
        }
    }

    /** Places tiles on the grid in pin order. Tiles sit at translationX/Y so moves can animate. */
    void layoutTiles(boolean animate, View skip) {
        boolean[][] occ = new boolean[600][cols];
        int rows = 0;
        pinRects.clear();
        for (Pin pin : pins) {
            View v = tileViews.get(pin);
            if (v == null) continue;
            int cw = spanW(pin), ch = spanH(pin);
            int[] pos = place(occ, cw, ch);
            int x = margin + pos[1] * (unit + gap);
            int y = dp(14) + pos[0] * (unit + gap);
            pinRects.put(pin, new Rect(x, y, x + cw * unit + (cw - 1) * gap, y + ch * unit + (ch - 1) * gap));
            rows = Math.max(rows, pos[0] + ch);
            if (v == skip) continue;
            if (animate) {
                v.animate().translationX(x).translationY(y).setDuration(220)
                        .setInterpolator(new DecelerateInterpolator(1.4f)).start();
            } else {
                v.setTranslationX(x);
                v.setTranslationY(y);
            }
        }
        canvas.setMinimumHeight(dp(14) + rows * (unit + gap) + dp(60));
    }

    int[] place(boolean[][] occ, int cw, int ch) {
        for (int r = 0; r < occ.length - 4; r++) {
            for (int c = 0; c <= cols - cw; c++) {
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
        t.setBackgroundColor(tileBg(colorFor(pin.key)));

        if (pin.key.equals(CLOCK)) {
            buildClockTile(t, pin);
        } else if (pin.key.equals(MUSIC)) {
            buildMusicTile(t, pin, tw, th);
        } else {
            AppEntry e = byKey.get(pin.key);
            int g = pin.size == 's' ? (int) (tw * 0.52f)
                    : pin.size == 'm' ? (int) (tw * 0.38f) : (int) (th * 0.40f);
            addGlyph(t, e, g, Gravity.CENTER);
            if (pin.size != 's') {
                TextView lbl = label(e.label, 12);
                lbl.setPadding(dp(8), 0, dp(6), dp(6));
                t.addView(lbl, new FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                        Gravity.BOTTOM | Gravity.START));
            }
        }

        t.setOnTouchListener((v, ev) -> onTileTouch(pin, v, ev));
        t.setOnClickListener(v -> onTileClick(pin));
        t.setOnLongClickListener(v -> {
            v.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
            if (v.getParent() != null) v.getParent().requestDisallowInterceptTouchEvent(true);
            editMode = true;
            editing = pin;
            applyEditVisuals();
            return true;
        });
        return t;
    }

    TextView label(String s, float size) {
        TextView lbl = new TextView(this);
        lbl.setText(s);
        lbl.setTextColor(Color.WHITE);
        lbl.setTextSize(size);
        lbl.setSingleLine(true);
        lbl.setEllipsize(TextUtils.TruncateAt.END);
        return lbl;
    }

    void buildClockTile(FrameLayout t, Pin pin) {
        LinearLayout ll = new LinearLayout(this);
        ll.setOrientation(LinearLayout.VERTICAL);
        ll.setGravity(Gravity.BOTTOM | Gravity.START);
        ll.setPadding(dp(10), dp(6), dp(10), dp(8));
        clockTime = new TextView(this);
        clockTime.setTextColor(Color.WHITE);
        clockTime.setTypeface(Typeface.create("sans-serif-light", Typeface.NORMAL));
        clockTime.setTextSize(pin.size == 's' ? 15 : pin.size == 'm' ? 34 : 52);
        clockTime.setIncludeFontPadding(false);
        ll.addView(clockTime);
        if (pin.size != 's') {
            clockDate = new TextView(this);
            clockDate.setTextColor(Color.WHITE);
            clockDate.setTextSize(pin.size == 'm' ? 12 : 16);
            clockDate.setTypeface(Typeface.create("sans-serif-light", Typeface.NORMAL));
            ll.addView(clockDate);
            clockBattery = new TextView(this);
            clockBattery.setTextColor(Color.WHITE);
            clockBattery.setTextSize(pin.size == 'm' ? 11 : 13);
            clockBattery.setPadding(0, dp(6), dp(10), 0);
            t.addView(clockBattery, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                    Gravity.TOP | Gravity.END));
        }
        t.addView(ll, 0, match());
    }

    void buildMusicTile(FrameLayout t, Pin pin, int tw, int th) {
        boolean wide = pin.size == 'w';
        int artSize = wide ? th : tw;

        musicTile = t;
        musicFill = null;
        musicBar = null;
        musicElapsed = null;
        musicTotal = null;
        lastTrackKey = null;
        lastProgress = -1;
        musicArt = new ImageView(this);
        musicArt.setScaleType(ImageView.ScaleType.CENTER_CROP);
        t.addView(musicArt, new FrameLayout.LayoutParams(artSize, wide ? th : th, Gravity.START));

        musicNote = new Icon(this, Icon.NOTE, 0f);
        int ng = (int) (Math.min(artSize, th) * (pin.size == 's' ? 0.5f : 0.4f));
        FrameLayout.LayoutParams nlp = new FrameLayout.LayoutParams(ng, ng, Gravity.START | Gravity.TOP);
        nlp.leftMargin = (artSize - ng) / 2;
        nlp.topMargin = (th - ng) / 2 - (pin.size == 'm' ? dp(8) : 0);
        t.addView(musicNote, nlp);

        musicTitle = null;
        musicArtist = null;
        musicSource = null;
        musicControls = null;
        musicScrim = null;
        musicPlay = null;
        if (pin.size == 's') {
            t.addView(edgeBar(), new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, dp(3), Gravity.BOTTOM));
            return;
        }

        if (!wide) {
            musicScrim = new View(this);
            musicScrim.setBackground(new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                    new int[]{0x00000000, 0x00000000, 0xC0000000}));
            t.addView(musicScrim, match());
        }

        LinearLayout text = new LinearLayout(this);
        text.setOrientation(LinearLayout.VERTICAL);
        musicSource = label("", 11);
        musicSource.setAlpha(0.75f);
        musicTitle = label("", wide ? 17 : 13);
        musicTitle.setTypeface(Typeface.create("sans-serif", Typeface.NORMAL));
        musicArtist = label("", wide ? 13 : 11);
        musicArtist.setAlpha(0.85f);

        if (wide) {
            text.setPadding(dp(12), dp(8), dp(8), dp(4));
            text.addView(musicSource);
            text.addView(musicTitle);
            text.addView(musicArtist);
            LinearLayout.LayoutParams sp1 = new LinearLayout.LayoutParams(1, 0, 1f);
            text.addView(new View(this), sp1);
            text.addView(seekBar(), new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, dp(14)));
            LinearLayout times = new LinearLayout(this);
            musicElapsed = label("", 11);
            musicElapsed.setAlpha(0.85f);
            musicTotal = label("", 11);
            musicTotal.setAlpha(0.6f);
            musicTotal.setGravity(Gravity.END);
            times.addView(musicElapsed, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            times.addView(musicTotal, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            text.addView(times);
            LinearLayout ctl = new LinearLayout(this);
            ctl.setGravity(Gravity.CENTER_VERTICAL);
            ctl.addView(control(Icon.PREV, v -> np.prev()), new LinearLayout.LayoutParams(dp(44), dp(40)));
            musicPlay = control(Icon.PLAY, v -> np.playPause());
            ctl.addView(musicPlay, new LinearLayout.LayoutParams(dp(52), dp(40)));
            ctl.addView(control(Icon.NEXT, v -> np.next()), new LinearLayout.LayoutParams(dp(44), dp(40)));
            musicControls = ctl;
            text.addView(ctl);
            FrameLayout.LayoutParams tlp = new FrameLayout.LayoutParams(
                    tw - artSize, ViewGroup.LayoutParams.MATCH_PARENT, Gravity.END);
            t.addView(text, tlp);
        } else {
            text.setPadding(dp(8), 0, dp(6), dp(6));
            text.addView(musicTitle);
            text.addView(musicArtist);
            t.addView(text, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                    Gravity.BOTTOM));
            musicPlay = control(Icon.PLAY, v -> np.playPause());
            t.addView(musicPlay, new FrameLayout.LayoutParams(dp(40), dp(40), Gravity.TOP | Gravity.END));
            t.addView(edgeBar(), new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, dp(3), Gravity.BOTTOM));
        }
    }

    /** Thin progress strip along a tile's bottom edge. */
    View edgeBar() {
        FrameLayout bar = new FrameLayout(this);
        bar.setBackgroundColor(0x33FFFFFF);
        musicFill = new View(this);
        musicFill.setBackgroundColor(Color.WHITE);
        musicFill.setPivotX(0);
        musicFill.setScaleX(0);
        bar.addView(musicFill, match());
        musicBar = bar;
        bar.setVisibility(View.INVISIBLE);
        return bar;
    }

    /** Progress track for the wide tile; tap or drag along it to seek. */
    View seekBar() {
        FrameLayout hit = new FrameLayout(this);
        FrameLayout track = new FrameLayout(this);
        track.setBackgroundColor(0x40FFFFFF);
        musicFill = new View(this);
        musicFill.setBackgroundColor(Color.WHITE);
        musicFill.setPivotX(0);
        musicFill.setScaleX(0);
        track.addView(musicFill, match());
        hit.addView(track, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(3), Gravity.CENTER_VERTICAL));
        musicBar = hit;
        hit.setVisibility(View.INVISIBLE);
        hit.setOnTouchListener((v, ev) -> {
            if (editMode || !np.canSeek()) return false;
            int a = ev.getActionMasked();
            float f = Math.max(0, Math.min(1, ev.getX() / Math.max(1, v.getWidth())));
            if (a == MotionEvent.ACTION_DOWN) {
                v.getParent().requestDisallowInterceptTouchEvent(true);
                track.animate().scaleY(2.2f).setDuration(120).start();
            }
            if (a == MotionEvent.ACTION_DOWN || a == MotionEvent.ACTION_MOVE) {
                musicFill.animate().cancel();
                musicFill.setScaleX(f);
                if (musicElapsed != null) musicElapsed.setText(fmt((long) (f * np.duration())));
            } else if (a == MotionEvent.ACTION_UP || a == MotionEvent.ACTION_CANCEL) {
                track.animate().scaleY(1f).setDuration(160).start();
                if (a == MotionEvent.ACTION_UP) {
                    np.seekTo((long) (f * np.duration()));
                    lastProgress = f;
                }
            }
            return true;
        });
        return hit;
    }

    static String fmt(long ms) {
        long s = Math.max(0, ms / 1000);
        long h = s / 3600;
        if (h > 0) return String.format(Locale.ROOT, "%d:%02d:%02d", h, (s / 60) % 60, s % 60);
        return String.format(Locale.ROOT, "%d:%02d", s / 60, s % 60);
    }

    /** Moves the progress bar smoothly; big jumps (new song, seek) ease in instead. */
    void updateProgress(boolean snap) {
        if (musicFill == null || musicBar == null) return;
        long d = np.duration();
        long p = np.position();
        if (d <= 0 || p < 0) {
            if (musicBar.getVisibility() == View.VISIBLE) {
                musicBar.animate().alpha(0f).setDuration(200)
                        .withEndAction(() -> musicBar.setVisibility(View.INVISIBLE)).start();
            }
            if (musicElapsed != null) musicElapsed.setText("");
            if (musicTotal != null) musicTotal.setText("");
            lastProgress = -1;
            return;
        }
        if (musicBar.getVisibility() != View.VISIBLE) {
            musicBar.setVisibility(View.VISIBLE);
            musicBar.setAlpha(0f);
            musicBar.animate().alpha(1f).setDuration(250).start();
        }
        float f = Math.min(1f, p / (float) d);
        if (snap || lastProgress < 0 || Math.abs(f - lastProgress) > 0.03f) {
            musicFill.animate().scaleX(f).setDuration(450)
                    .setInterpolator(new DecelerateInterpolator(2f)).start();
        } else {
            // glide continuously to where we'll be at the next tick
            float next = np.isPlaying() ? Math.min(1f, (p + 500) / (float) d) : f;
            musicFill.animate().scaleX(next).setDuration(500)
                    .setInterpolator(new LinearInterpolator()).start();
        }
        lastProgress = f;
        if (musicElapsed != null) musicElapsed.setText(fmt(p));
        if (musicTotal != null) musicTotal.setText(fmt(d));
    }

    Icon control(int type, View.OnClickListener l) {
        Icon i = new Icon(this, type, 0.24f);
        i.setOnClickListener(v -> {
            if (editMode) return;
            l.onClick(v);
            handler.postDelayed(this::updateMusic, 250);
        });
        return i;
    }

    void updateMusic() {
        if (musicArt == null) return;
        String key = np.hasSession() && np.title() != null
                ? np.title() + "\u0000" + np.artist() + "\u0000" + np.pkg() : "";
        boolean changed = lastTrackKey != null && !key.equals(lastTrackKey);
        lastTrackKey = key;
        if (changed && musicTile != null && page == 0 && !editMode && musicTile.isShown()) {
            flipTile(musicTile, this::applyMusic);
        } else {
            applyMusic();
        }
    }

    /** Windows Phone live tile flip: fold away, swap content, fold back in. */
    void flipTile(final View t, final Runnable swap) {
        t.setCameraDistance(9000f * density);
        t.setPivotY(t.getHeight() / 2f);
        t.animate().cancel();
        t.animate().rotationX(90f).setDuration(170).setStartDelay(0)
                .setInterpolator(new AccelerateInterpolator(1.4f))
                .withEndAction(() -> {
                    swap.run();
                    t.setRotationX(-90f);
                    t.animate().rotationX(0f).setDuration(260)
                            .setInterpolator(new DecelerateInterpolator(1.6f)).withEndAction(null).start();
                }).start();
    }

    void applyMusic() {
        if (musicArt == null) return;
        boolean access = np.hasAccess();
        Bitmap art = access ? np.art() : null;
        musicArt.setImageBitmap(art);
        musicNote.setVisibility(art == null ? View.VISIBLE : View.GONE);
        if (musicScrim != null) musicScrim.setVisibility(art == null ? View.GONE : View.VISIBLE);
        if (np.pkg() != null) sp.edit().putString("lastPlayer", np.pkg()).apply();
        if (musicTitle == null) {
            updateProgress(true);
            return;
        }

        String title, artist, source;
        if (!np.hasSession() || np.title() == null) {
            title = "music";
            artist = access ? "nothing playing" : "tap for track info setup";
            source = appName(sp.getString("lastPlayer", null));
        } else {
            title = np.title();
            artist = np.artist() == null ? "" : np.artist();
            source = appName(np.pkg());
        }
        musicTitle.setText(title);
        musicArtist.setText(artist);
        if (musicSource != null) musicSource.setText(source.toUpperCase(Locale.getDefault()));
        boolean playing = np.isPlaying();
        if (musicPlay != null) {
            musicPlay.setType(playing ? Icon.PAUSE : Icon.PLAY);
            if (playing != lastPlaying) {
                musicPlay.setScaleX(0.6f);
                musicPlay.setScaleY(0.6f);
                musicPlay.animate().scaleX(1f).scaleY(1f).setDuration(260)
                        .setInterpolator(new OvershootInterpolator(2.5f)).start();
            }
        }
        lastPlaying = playing;
        updateProgress(true);
    }

    String appName(String pkg) {
        if (pkg == null) return "";
        for (AppEntry e : apps) if (e.pkg.equals(pkg)) return e.label;
        return "";
    }

    void openMusic() {
        if (!np.hasAccess() && !np.hasSession()) {
            showMusicSetup();
            return;
        }
        openPlayer();
    }

    void openPlayer() {
        String pkg = np.pkg();
        if (pkg == null) pkg = sp.getString("lastPlayer", null);
        Intent i = pkg == null ? null : pm.getLaunchIntentForPackage(pkg);
        if (i == null) {
            for (AppEntry e : apps) {
                if (e.pkg.toLowerCase(Locale.ROOT).contains("fiio")) {
                    launch(e);
                    return;
                }
            }
            Toast.makeText(this, "play something and it shows up here", Toast.LENGTH_SHORT).show();
            return;
        }
        try {
            startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        } catch (Exception ignored) {
        }
    }

    static final String ADB_FIX =
            "adb shell appops set com.ludwig.metrostart ACCESS_RESTRICTED_SETTINGS allow";

    /** Explains the one-time unlock FiiO's Android needs for sideloaded apps. */
    void showMusicSetup() {
        final Dialog dlg = newOverlay();
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(dp(24), dp(16), dp(24), dp(16));

        TextView tt = new TextView(this);
        tt.setText("NOW PLAYING");
        tt.setTextColor(DIM_TEXT);
        tt.setTextSize(14);
        col.addView(tt);

        TextView head = new TextView(this);
        head.setText("show any player's song");
        head.setTextColor(Color.WHITE);
        head.setTextSize(26);
        head.setTypeface(Typeface.create("sans-serif-light", Typeface.NORMAL));
        head.setPadding(0, dp(4), 0, dp(10));
        col.addView(head);

        TextView body = new TextView(this);
        body.setTextColor(0xFFCCCCCC);
        body.setTextSize(15);
        body.setLineSpacing(0, 1.15f);
        body.setText("Play, pause and skip already work with any player. "
                + "Poweramp also shows its song right away.\n\n"
                + "To show songs from every player (FiiO Music, Spotify...), Android needs "
                + "notification access, which the M21 blocks for apps installed from a file. "
                + "Unlock it once from a computer:\n\n"
                + "1. On the M21: Settings > About, tap Build number 7 times, then turn on "
                + "USB debugging in Developer options.\n"
                + "2. Plug it into your computer and run:");
        col.addView(body);

        TextView cmd = new TextView(this);
        cmd.setText(ADB_FIX);
        cmd.setTextIsSelectable(true);
        cmd.setTextColor(Color.WHITE);
        cmd.setTextSize(13);
        cmd.setTypeface(Typeface.MONOSPACE);
        cmd.setBackgroundColor(CHROME);
        cmd.setPadding(dp(10), dp(8), dp(10), dp(8));
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        clp.setMargins(0, dp(8), 0, dp(8));
        col.addView(cmd, clp);

        TextView body2 = new TextView(this);
        body2.setTextColor(0xFFCCCCCC);
        body2.setTextSize(15);
        body2.setText("3. Then tap \"turn on access\" below and switch Metro on.");
        col.addView(body2);

        TextView go = new TextView(this);
        go.setText("turn on access");
        go.setTextColor(Color.WHITE);
        go.setTextSize(22);
        go.setTypeface(Typeface.create("sans-serif-light", Typeface.NORMAL));
        go.setPadding(0, dp(14), 0, dp(6));
        go.setOnClickListener(v -> {
            dlg.dismiss();
            openListenerSettings();
        });
        col.addView(go);

        TextView open = new TextView(this);
        open.setText("open my music player");
        open.setTextColor(Color.WHITE);
        open.setTextSize(22);
        open.setTypeface(Typeface.create("sans-serif-light", Typeface.NORMAL));
        open.setPadding(0, dp(6), 0, dp(6));
        open.setOnClickListener(v -> {
            dlg.dismiss();
            openPlayer();
        });
        col.addView(open);

        ScrollView sv = new ScrollView(this);
        sv.addView(col);
        sv.setOnClickListener(null);
        showOverlay(dlg, sv);
    }

    void openListenerSettings() {
        try {
            if (Build.VERSION.SDK_INT >= 30) {
                startActivity(new Intent(Settings.ACTION_NOTIFICATION_LISTENER_DETAIL_SETTINGS)
                        .putExtra(Settings.EXTRA_NOTIFICATION_LISTENER_COMPONENT_NAME,
                                np.component().flattenToString()));
                return;
            }
        } catch (Exception ignored) {
        }
        try {
            startActivity(new Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS));
        } catch (Exception ignored) {
        }
    }

    void animateTilesIn() {
        int n = canvas.getChildCount();
        for (int i = 0; i < n; i++) {
            View v = canvas.getChildAt(i);
            ViewGroup.LayoutParams lp = v.getLayoutParams();
            v.setCameraDistance(8000f * density);
            v.setPivotX(0f);
            v.setPivotY(lp.height / 2f);
            v.animate().cancel();
            v.setAlpha(0f);
            v.setRotationY(-70f);
            v.setRotationX(0f);
            v.setScaleX(1f);
            v.setScaleY(1f);
            long delay = (long) (Math.max(0, v.getTranslationY() - startScroll.getScrollY())
                    / Math.max(1, unit + gap)) * 35L + (long) (v.getTranslationX() / Math.max(1, unit + gap)) * 10L;
            v.animate().alpha(1f).rotationY(0f)
                    .setStartDelay(Math.min(delay, 420L)).setDuration(360)
                    .setInterpolator(new DecelerateInterpolator(1.6f))
                    .withEndAction(() -> {
                        v.setPivotX(v.getWidth() / 2f);
                        v.setPivotY(v.getHeight() / 2f);
                    }).start();
        }
    }

    void updateClock() {
        if (clockTime == null) return;
        boolean h24 = DateFormat.is24HourFormat(this);
        Date now = new Date();
        clockTime.setText(new SimpleDateFormat(h24 ? "HH:mm" : "h:mm", Locale.getDefault()).format(now));
        if (clockDate != null) {
            clockDate.setText(new SimpleDateFormat("EEEE d MMMM", Locale.getDefault())
                    .format(now).toLowerCase(Locale.getDefault()));
        }
        if (clockBattery != null) {
            BatteryManager bm = (BatteryManager) getSystemService(BATTERY_SERVICE);
            if (bm != null) {
                int pct = bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY);
                clockBattery.setText(pct + "%" + (bm.isCharging() ? " charging" : ""));
            }
        }
    }

    // ------------------------------------------------------------------ tile touch + edit mode

    boolean onTileTouch(Pin pin, View v, MotionEvent ev) {
        int a = ev.getActionMasked();
        if (a == MotionEvent.ACTION_DOWN) {
            downRawX = lastRawX = ev.getRawX();
            downRawY = lastRawY = ev.getRawY();
            downScroll = startScroll.getScrollY();
            startTx = v.getTranslationX();
            startTy = v.getTranslationY();
            dragging = false;
            swapGuard = null;
        }

        if (editMode) {
            if (editing != pin) return false;
            switch (a) {
                case MotionEvent.ACTION_DOWN:
                    v.getParent().requestDisallowInterceptTouchEvent(true);
                    return false;
                case MotionEvent.ACTION_MOVE:
                    lastRawX = ev.getRawX();
                    lastRawY = ev.getRawY();
                    if (!dragging && Math.hypot(lastRawX - downRawX, lastRawY - downRawY) > slop) {
                        dragging = true;
                        dragView = v;
                        v.cancelLongPress();
                        v.setPressed(false);
                        v.animate().scaleX(1.08f).scaleY(1.08f).alpha(0.92f).setDuration(120).start();
                        handler.post(autoScroll);
                    }
                    if (dragging) {
                        updateDrag();
                        return true;
                    }
                    return false;
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                    if (dragging) {
                        endDrag();
                        return true;
                    }
                    return false;
                default:
                    return false;
            }
        }

        // Normal mode: Windows Phone tilt on press
        switch (a) {
            case MotionEvent.ACTION_DOWN: {
                float nx = (ev.getX() / Math.max(1, v.getWidth()) - 0.5f) * 2f;
                float ny = (ev.getY() / Math.max(1, v.getHeight()) - 0.5f) * 2f;
                v.setCameraDistance(8000f * density);
                v.animate().rotationY(nx * 9f).rotationX(-ny * 9f)
                        .scaleX(0.96f).scaleY(0.96f).setDuration(80).start();
                break;
            }
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                if (!editMode) {
                    v.animate().rotationY(0f).rotationX(0f).scaleX(1f).scaleY(1f)
                            .setDuration(110).start();
                }
                break;
            default:
                break;
        }
        return false;
    }

    void updateDrag() {
        View v = dragView;
        if (v == null) return;
        float dx = lastRawX - downRawX;
        float dy = lastRawY - downRawY + (startScroll.getScrollY() - downScroll);
        v.setTranslationX(startTx + dx);
        v.setTranslationY(startTy + dy);

        int[] loc = new int[2];
        canvas.getLocationOnScreen(loc);
        int fx = (int) (lastRawX - loc[0]);
        int fy = (int) (lastRawY - loc[1]);
        Pin over = null;
        for (Pin p : pins) {
            if (p == editing) continue;
            Rect r = pinRects.get(p);
            if (r != null && r.contains(fx, fy)) {
                over = p;
                break;
            }
        }
        if (over == null) {
            swapGuard = null;
            return;
        }
        if (over == swapGuard) return;
        swapGuard = over;
        int to = pins.indexOf(over);
        pins.remove(editing);
        pins.add(to, editing);
        layoutTiles(true, v);
    }

    void endDrag() {
        dragging = false;
        handler.removeCallbacks(autoScroll);
        swapGuard = null;
        if (dragView != null) {
            dragView.animate().scaleX(1.04f).scaleY(1.04f).alpha(1f).setDuration(150).start();
        }
        dragView = null;
        layoutTiles(true, null);
        savePins();
    }

    void onTileClick(Pin pin) {
        if (editMode) {
            if (editing != pin) {
                editing = pin;
                applyEditVisuals();
            }
            return;
        }
        View tile = tileViews.get(pin);
        if (pin.key.equals(CLOCK)) {
            turnstileOut(tile, () -> {
                try {
                    startActivity(new Intent(AlarmClock.ACTION_SHOW_ALARMS)
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
                    overridePendingTransition(android.R.anim.fade_in, android.R.anim.fade_out);
                } catch (Exception ex) {
                    launchFailed();
                }
            });
        } else if (pin.key.equals(MUSIC)) {
            if (!np.hasAccess() && !np.hasSession()) showMusicSetup();
            else turnstileOut(tile, this::openPlayer);
        } else {
            final AppEntry e = byKey.get(pin.key);
            turnstileOut(tile, () -> launch(e));
        }
    }

    void applyEditVisuals() {
        for (Pin p : pins) {
            View v = tileViews.get(p);
            if (!(v instanceof FrameLayout)) continue;
            removeBadges((FrameLayout) v);
            v.setPivotX(v.getLayoutParams().width / 2f);
            v.setPivotY(v.getLayoutParams().height / 2f);
            if (p == editing) {
                v.setTranslationZ(dp(8));
                v.animate().rotationX(0).rotationY(0).scaleX(1.04f).scaleY(1.04f).alpha(1f)
                        .setDuration(150).start();
                addBadges((FrameLayout) v, p);
            } else {
                v.setTranslationZ(0);
                v.animate().rotationX(0).rotationY(0).scaleX(0.9f).scaleY(0.9f).alpha(0.6f)
                        .setDuration(150).start();
            }
        }
    }

    void exitEdit() {
        if (!editMode) return;
        if (dragging) endDrag();
        editMode = false;
        editing = null;
        for (View v : tileViews.values()) {
            if (v instanceof FrameLayout) removeBadges((FrameLayout) v);
            v.setTranslationZ(0);
            v.animate().scaleX(1f).scaleY(1f).alpha(1f).setDuration(150).start();
        }
    }

    void removeBadges(FrameLayout t) {
        for (int i = t.getChildCount() - 1; i >= 0; i--) {
            if ("badge".equals(t.getChildAt(i).getTag())) t.removeViewAt(i);
        }
    }

    void addBadges(FrameLayout t, final Pin pin) {
        badge(t, Icon.CLOSE, Gravity.TOP | Gravity.END, "unpin", v -> {
            pins.remove(pin);
            editing = null;
            savePins();
            rebuildStart();
        });
        badge(t, Icon.RESIZE, Gravity.BOTTOM | Gravity.END, "resize", v -> {
            pin.size = pin.size == 'w' ? 's' : pin.size == 's' ? 'm' : 'w';
            savePins();
            rebuildStart();
        });
        badge(t, Icon.COLOR, Gravity.BOTTOM | Gravity.START, "tile colour",
                v -> showTileColor(pin.key, titleOf(pin.key)));
    }

    void badge(FrameLayout t, int type, int gravity, String desc, View.OnClickListener l) {
        Icon i = new Icon(this, type, 0.2f);
        i.setColor(Color.BLACK);
        i.setBackgroundColor(Color.WHITE);
        i.setTag("badge");
        i.setContentDescription(desc);
        i.setOnClickListener(l);
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(dp(28), dp(28), gravity);
        lp.setMargins(dp(3), dp(3), dp(3), dp(3));
        t.addView(i, lp);
    }

    String titleOf(String key) {
        if (key.equals(CLOCK)) return "clock";
        if (key.equals(MUSIC)) return "now playing";
        AppEntry e = byKey.get(key);
        return e == null ? "tile" : e.label;
    }

    // ------------------------------------------------------------------ glyphs / colours

    int colorFor(String key) {
        Integer c = customColors.get(key);
        if (c != null) return c;
        if (key.equals(CLOCK) || key.equals(MUSIC)) return accent;
        return autoColor(byKey.get(key));
    }

    int tileBg(int c) {
        return wallpaper ? (c & 0x00FFFFFF) | 0xD9000000 : c;
    }

    int autoColor(AppEntry e) {
        if (!mixed || e == null) return accent;
        Integer cached = autoColors.get(e.key);
        if (cached != null) return cached;
        int c = PALETTE[Math.abs(e.pkg.hashCode()) % PALETTE.length];
        int found = 0;
        if (e.icon instanceof AdaptiveIconDrawable) {
            Drawable bg = ((AdaptiveIconDrawable) e.icon).getBackground();
            if (bg instanceof ColorDrawable) found = ((ColorDrawable) bg).getColor() | 0xFF000000;
        }
        if (found == 0) found = Glyphs.plateColor(e.icon);
        if (found != 0) {
            float[] hsv = new float[3];
            Color.colorToHSV(found, hsv);
            if (hsv[1] > 0.35f && hsv[2] > 0.3f) {
                hsv[2] = Math.min(hsv[2], 0.85f); // keep white glyphs readable
                c = Color.HSVToColor(hsv);
            }
        }
        autoColors.put(e.key, c);
        return c;
    }

    void addGlyph(FrameLayout parent, AppEntry e, int g, int gravity) {
        String ck = e.key + "@" + g + (whiteIcons ? "w" : "o");
        Bitmap b;
        if (glyphCache.containsKey(ck)) {
            b = glyphCache.get(ck);
        } else {
            b = whiteIcons ? Glyphs.white(e.icon, g) : Glyphs.original(e.icon, g);
            glyphCache.put(ck, b);
        }
        if (b != null) {
            ImageView iv = new ImageView(this);
            iv.setImageBitmap(b);
            parent.addView(iv, new FrameLayout.LayoutParams(g, g, gravity));
        } else {
            TextView letter = new TextView(this);
            letter.setText(e.label.isEmpty() ? "?" : e.label.substring(0, 1).toUpperCase(Locale.getDefault()));
            letter.setTextColor(Color.WHITE);
            letter.setGravity(Gravity.CENTER);
            letter.setIncludeFontPadding(false);
            letter.setTypeface(Typeface.create("sans-serif-light", Typeface.NORMAL));
            letter.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, g * 0.8f);
            parent.addView(letter, new FrameLayout.LayoutParams(g, g, gravity));
        }
    }

    // ------------------------------------------------------------------ All apps

    String query() {
        return search.getText().toString().trim().toLowerCase(Locale.getDefault());
    }

    List<AppEntry> matches(String q) {
        List<AppEntry> out = new ArrayList<>();
        if (q.isEmpty()) return out;
        for (AppEntry e : apps) {
            if (e.label.toLowerCase(Locale.getDefault()).startsWith(q)) out.add(e);
        }
        for (AppEntry e : apps) {
            String l = e.label.toLowerCase(Locale.getDefault());
            if (!l.startsWith(q) && l.contains(q)) out.add(e);
        }
        return out;
    }

    static char letterOf(AppEntry e) {
        char ch = e.label.isEmpty() ? '#' : Character.toUpperCase(e.label.charAt(0));
        return ch >= 'A' && ch <= 'Z' ? ch : '#';
    }

    void rebuildAll() {
        allList.removeAllViews();
        headers.clear();
        String q = query();
        if (!q.isEmpty()) {
            List<AppEntry> m = matches(q);
            for (AppEntry e : m) allList.addView(appRow(e));
            if (m.isEmpty()) {
                TextView none = new TextView(this);
                none.setText("no apps found");
                none.setTextColor(DIM_TEXT);
                none.setTextSize(18);
                none.setPadding(0, dp(16), 0, 0);
                allList.addView(none);
            }
            return;
        }
        char last = 0;
        for (AppEntry e : apps) {
            char ch = letterOf(e);
            if (ch != last) {
                last = ch;
                View h = letterRow(ch);
                headers.put(ch, h);
                allList.addView(h);
            }
            allList.addView(appRow(e));
        }
    }

    View letterRow(char ch) {
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, dp(12), 0, dp(4));
        TextView box = new TextView(this);
        box.setText(String.valueOf(ch).toLowerCase(Locale.ROOT));
        box.setTextColor(accent);
        box.setTextSize(26);
        box.setGravity(Gravity.BOTTOM | Gravity.START);
        box.setPadding(dp(6), 0, 0, dp(2));
        box.setTypeface(Typeface.create("sans-serif-light", Typeface.NORMAL));
        GradientDrawable border = new GradientDrawable();
        border.setStroke(dp(2), accent);
        box.setBackground(border);
        box.setOnClickListener(v -> showJumpGrid());
        row.addView(box, new LinearLayout.LayoutParams(dp(50), dp(50)));
        return row;
    }

    View appRow(final AppEntry e) {
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, dp(5), 0, dp(5));

        FrameLayout box = new FrameLayout(this);
        box.setBackgroundColor(colorFor(e.key));
        addGlyph(box, e, dp(32), Gravity.CENTER);
        row.addView(box, new LinearLayout.LayoutParams(dp(50), dp(50)));

        TextView name = new TextView(this);
        name.setText(e.label);
        name.setTextColor(Color.WHITE);
        name.setTextSize(21);
        name.setSingleLine(true);
        name.setEllipsize(TextUtils.TruncateAt.END);
        name.setTypeface(Typeface.create("sans-serif-light", Typeface.NORMAL));
        LinearLayout.LayoutParams nlp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        nlp.leftMargin = dp(14);
        row.addView(name, nlp);

        row.setOnClickListener(v -> {
            hideKeyboard();
            turnstileList(row, () -> launch(e));
        });
        row.setOnLongClickListener(v -> {
            showAppMenu(e);
            return true;
        });
        return row;
    }

    void showJumpGrid() {
        hideKeyboard();
        final Dialog dlg = newOverlay();
        final String letters = "#ABCDEFGHIJKLMNOPQRSTUVWXYZ";
        int W = getResources().getDisplayMetrics().widthPixels;
        int per = 4;
        int g = dp(8);
        int s = (W - 2 * dp(20) - (per - 1) * g) / per;

        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(dp(20), dp(20), dp(20), dp(20));
        LinearLayout row = null;
        for (int i = 0; i < letters.length(); i++) {
            if (i % per == 0) {
                row = new LinearLayout(this);
                col.addView(row);
            }
            final char ch = letters.charAt(i);
            final boolean has = headers.containsKey(ch);
            TextView t = new TextView(this);
            t.setText(String.valueOf(ch).toLowerCase(Locale.ROOT));
            t.setTextSize(30);
            t.setTypeface(Typeface.create("sans-serif-light", Typeface.NORMAL));
            t.setGravity(Gravity.BOTTOM | Gravity.START);
            t.setPadding(dp(8), 0, 0, dp(4));
            t.setTextColor(has ? Color.WHITE : 0xFF4A4A4A);
            t.setBackgroundColor(has ? accent : 0xFF1A1A1A);
            if (has) {
                t.setOnClickListener(v -> {
                    dlg.dismiss();
                    View h = headers.get(ch);
                    if (h != null) allScroll.scrollTo(0, h.getTop());
                });
            }
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(s, s);
            lp.setMargins(0, 0, i % per == per - 1 ? 0 : g, g);
            row.addView(t, lp);
            t.setCameraDistance(8000f * density);
            t.setAlpha(0f);
            t.setRotationX(-80f);
            t.animate().alpha(1f).rotationX(0f).setStartDelay(i * 14L).setDuration(260)
                    .setInterpolator(new DecelerateInterpolator(1.6f)).start();
        }
        ScrollView sv = new ScrollView(this);
        sv.addView(col);
        showOverlay(dlg, sv);
    }

    // ------------------------------------------------------------------ actions / menus

    void launch(AppEntry e) {
        if (e == null) {
            launchFailed();
            return;
        }
        try {
            startActivity(new Intent(Intent.ACTION_MAIN)
                    .addCategory(Intent.CATEGORY_LAUNCHER)
                    .setComponent(e.cn)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED));
            overridePendingTransition(android.R.anim.fade_in, android.R.anim.fade_out);
        } catch (Exception ex) {
            Toast.makeText(this, "Can't open " + e.label, Toast.LENGTH_SHORT).show();
            launchFailed();
        }
    }

    /** Nothing opened: bring the screen straight back. */
    void launchFailed() {
        launching = false;
        resetList();
        animateTilesIn();
    }

    /**
     * Windows Phone turnstile: tiles swing away around the left edge, row by row,
     * with the tapped tile going last, then the app opens.
     */
    void turnstileOut(View tapped, Runnable then) {
        if (launching) return;
        launching = true;
        long last = 0;
        int screenH = getResources().getDisplayMetrics().heightPixels;
        int scroll = startScroll.getScrollY();
        for (Map.Entry<Pin, View> en : tileViews.entrySet()) {
            View v = en.getValue();
            if (v == tapped) continue;
            float y = v.getTranslationY() - scroll;
            if (y + v.getHeight() < 0 || y > screenH) continue; // off screen
            long delay = (long) (Math.max(0, y) / Math.max(1, unit + gap)) * 30L
                    + (long) (v.getTranslationX() / Math.max(1, unit + gap)) * 8L;
            last = Math.max(last, delay);
            swingOut(v, delay, 210);
        }
        if (tapped != null) {
            last += 45;
            swingOut(tapped, last, 230);
        }
        handler.postDelayed(then, last + 190);
        handler.postDelayed(this::launchWatchdog, last + 1500);
    }

    /** If nothing actually opened (no player, blocked intent), bring the tiles back. */
    void launchWatchdog() {
        if (launching && hasWindowFocus()) launchFailed();
    }

    void swingOut(View v, long delay, long dur) {
        v.animate().cancel();
        v.setCameraDistance(8000f * density);
        v.setPivotX(0f);
        v.setPivotY(v.getHeight() / 2f);
        v.animate().rotationY(85f).alpha(0f).scaleX(1f).scaleY(1f).rotationX(0f)
                .setStartDelay(delay).setDuration(dur)
                .setInterpolator(new AccelerateInterpolator(1.6f)).withEndAction(null).start();
    }

    /** Same idea for the app list: visible rows swing away top to bottom. */
    void turnstileList(View tapped, Runnable then) {
        if (launching) return;
        launching = true;
        int top = allScroll.getScrollY(), bottom = top + allScroll.getHeight();
        long delay = 0;
        for (int i = 0; i < allList.getChildCount(); i++) {
            View v = allList.getChildAt(i);
            if (v == tapped || v.getBottom() < top || v.getTop() > bottom) continue;
            swingOut(v, delay, 180);
            delay += 18;
        }
        long end = delay + 40;
        if (tapped != null) swingOut(tapped, end, 200);
        handler.postDelayed(then, end + 170);
        handler.postDelayed(this::launchWatchdog, end + 1500);
    }

    void resetList() {
        for (int i = 0; i < allList.getChildCount(); i++) {
            View v = allList.getChildAt(i);
            v.animate().cancel();
            v.setRotationY(0f);
            v.setAlpha(1f);
        }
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
        labels.add("tile colour");
        acts.add(() -> showTileColor(e.key, e.label));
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

    void showTileColor(final String key, String title) {
        showColorPicker(title + " colour", true, c -> {
            if (c == null) customColors.remove(key);
            else customColors.put(key, c);
            saveCustomColors();
            rebuildStart();
            rebuildAll();
        });
    }

    interface ColorPick {
        void picked(Integer color);
    }

    /** Palette grid. With allowDefault, a first "default" swatch passes null back. */
    void showColorPicker(String title, boolean allowDefault, final ColorPick cb) {
        final Dialog dlg = newOverlay();
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(dp(20), dp(16), dp(20), dp(16));

        TextView tt = new TextView(this);
        tt.setText(title.toUpperCase(Locale.getDefault()));
        tt.setTextColor(DIM_TEXT);
        tt.setTextSize(14);
        tt.setPadding(0, 0, 0, dp(12));
        col.addView(tt);

        int W = getResources().getDisplayMetrics().widthPixels;
        int per = 5;
        int g = dp(6);
        int s = (W - 2 * dp(20) - (per - 1) * g) / per;
        List<Integer> colors = new ArrayList<>();
        if (allowDefault) colors.add(null);
        for (int c : PALETTE) colors.add(c);
        colors.add(0xFF1F1F1F);
        colors.add(0xFF000000);
        LinearLayout row = null;
        for (int i = 0; i < colors.size(); i++) {
            if (i % per == 0) {
                row = new LinearLayout(this);
                col.addView(row);
            }
            final Integer c = colors.get(i);
            View sw;
            if (c == null) {
                TextView d = new TextView(this);
                d.setText("auto");
                d.setTextColor(Color.WHITE);
                d.setTextSize(13);
                d.setGravity(Gravity.CENTER);
                GradientDrawable bd = new GradientDrawable();
                bd.setStroke(dp(2), Color.WHITE);
                d.setBackground(bd);
                sw = d;
            } else {
                sw = new View(this);
                if (c == Color.BLACK) {
                    GradientDrawable bd = new GradientDrawable();
                    bd.setColor(Color.BLACK);
                    bd.setStroke(dp(1), 0xFF444444);
                    sw.setBackground(bd);
                } else {
                    sw.setBackgroundColor(c);
                }
            }
            sw.setOnClickListener(v -> {
                dlg.dismiss();
                cb.picked(c);
            });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(s, s);
            lp.setMargins(0, 0, i % per == per - 1 ? 0 : g, g);
            row.addView(sw, lp);
        }
        showOverlay(dlg, col);
    }

    // ------------------------------------------------------------------ settings

    void showSettings() {
        hideKeyboard();
        final Dialog dlg = new Dialog(this, android.R.style.Theme_Black_NoTitleBar);
        final ScrollView sv = new ScrollView(this);
        sv.setBackgroundColor(Color.BLACK);
        dlg.setContentView(sv);
        fillSettings(dlg, sv);
        dlg.show();
        sv.setAlpha(0f);
        sv.setTranslationY(dp(40));
        sv.animate().alpha(1f).translationY(0).setDuration(220)
                .setInterpolator(new DecelerateInterpolator(1.5f)).start();
    }

    void fillSettings(final Dialog dlg, final ScrollView sv) {
        sv.removeAllViews();
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(dp(22), dp(18), dp(22), dp(40));
        sv.addView(col);

        TextView app = new TextView(this);
        app.setText("METRO");
        app.setTextColor(Color.WHITE);
        app.setTextSize(14);
        col.addView(app);
        TextView title = new TextView(this);
        title.setText("settings");
        title.setTextColor(Color.WHITE);
        title.setTextSize(46);
        title.setTypeface(Typeface.create("sans-serif-light", Typeface.NORMAL));
        title.setPadding(0, 0, 0, dp(12));
        col.addView(title);

        final Runnable refresh = () -> fillSettings(dlg, sv);

        settingsItem(col, "accent colour", "tap to change", accent, () ->
                showColorPicker("accent colour", false, c -> {
                    accent = c;
                    sp.edit().putInt("accent", accent).apply();
                    autoColors.clear();
                    rebuildStart();
                    rebuildAll();
                    animateTilesIn();
                    refresh.run();
                }));

        settingsItem(col, "tile colours", mixed ? "from each app's icon" : "accent colour", 0, () -> {
            mixed = !mixed;
            sp.edit().putBoolean("mixed", mixed).apply();
            autoColors.clear();
            rebuildStart();
            rebuildAll();
            refresh.run();
        });

        if (!customColors.isEmpty()) {
            settingsItem(col, "clear custom tile colours",
                    customColors.size() + (customColors.size() == 1 ? " tile has" : " tiles have")
                            + " its own colour", 0, () -> {
                        customColors.clear();
                        saveCustomColors();
                        rebuildStart();
                        rebuildAll();
                        refresh.run();
                    });
        }

        settingsItem(col, "icons", whiteIcons ? "white, windows phone style" : "original app colours", 0, () -> {
            whiteIcons = !whiteIcons;
            sp.edit().putBoolean("whiteIcons", whiteIcons).apply();
            rebuildStart();
            rebuildAll();
            refresh.run();
        });

        settingsItem(col, "show more tiles", cols == 6 ? "on, 6 small tiles per row" : "off, 4 small tiles per row", 0, () -> {
            cols = cols == 6 ? 4 : 6;
            sp.edit().putInt("cols", cols).apply();
            rebuildStart();
            refresh.run();
        });

        settingsItem(col, "wallpaper behind tiles", wallpaper ? "on" : "off, plain black", 0, () -> {
            wallpaper = !wallpaper;
            sp.edit().putBoolean("wallpaper", wallpaper).apply();
            applyWallpaper();
            rebuildStart();
            refresh.run();
        });
        if (wallpaper) {
            settingsItem(col, "choose wallpaper", "opens Android's wallpaper picker", 0, () -> {
                try {
                    startActivity(Intent.createChooser(new Intent(Intent.ACTION_SET_WALLPAPER), "wallpaper"));
                } catch (Exception ignored) {
                }
            });
        }

        final boolean access = np.hasAccess();
        String npValue = !access ? "controls work. tap to set up song info for every player"
                : isPinned(MUSIC) ? "on and pinned to start" : "on. tap to pin it to start";
        settingsItem(col, "now playing tile", npValue, 0, () -> {
            if (!access) {
                showMusicSetup();
            } else if (!isPinned(MUSIC)) {
                pins.add(0, new Pin(MUSIC, 'w'));
                savePins();
                rebuildStart();
                refresh.run();
            }
        });
        settingsItem(col, "reset start screen", "back to the default tiles", 0, () -> {
            dlg.dismiss();
            exitEdit();
            defaultPins();
            savePins();
            rebuildStart();
            pager.setPage(0, true);
            animateTilesIn();
        });

        settingsItem(col, "default home app", "make Metro your home screen", 0, () -> {
            try {
                startActivity(new Intent(Settings.ACTION_HOME_SETTINGS));
            } catch (Exception ex) {
                try {
                    startActivity(new Intent(Settings.ACTION_SETTINGS));
                } catch (Exception ignored) {
                }
            }
        });

        String version = "";
        try {
            version = pm.getPackageInfo(getPackageName(), 0).versionName;
        } catch (Exception ignored) {
        }
        settingsItem(col, "about", "Metro " + version + " for FiiO M21", 0, null);
    }

    void settingsItem(LinearLayout col, String title, String value, int swatch, final Runnable action) {
        LinearLayout item = new LinearLayout(this);
        item.setGravity(Gravity.CENTER_VERTICAL);
        item.setPadding(0, dp(10), 0, dp(10));
        if (swatch != 0) {
            View sw = new View(this);
            sw.setBackgroundColor(swatch);
            LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(dp(40), dp(40));
            slp.rightMargin = dp(14);
            item.addView(sw, slp);
        }
        LinearLayout text = new LinearLayout(this);
        text.setOrientation(LinearLayout.VERTICAL);
        TextView t = new TextView(this);
        t.setText(title);
        t.setTextColor(Color.WHITE);
        t.setTextSize(22);
        t.setTypeface(Typeface.create("sans-serif-light", Typeface.NORMAL));
        text.addView(t);
        TextView v = new TextView(this);
        v.setText(value);
        v.setTextColor(action == null ? DIM_TEXT : accent);
        v.setTextSize(14);
        text.addView(v);
        item.addView(text, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        if (action != null) {
            item.setOnClickListener(x -> action.run());
            item.setOnTouchListener((x, ev) -> {
                if (ev.getActionMasked() == MotionEvent.ACTION_DOWN) {
                    x.animate().scaleX(0.97f).scaleY(0.97f).setDuration(80).start();
                } else if (ev.getActionMasked() == MotionEvent.ACTION_UP
                        || ev.getActionMasked() == MotionEvent.ACTION_CANCEL) {
                    x.animate().scaleX(1f).scaleY(1f).setDuration(110).start();
                }
                return false;
            });
        }
        col.addView(item);
    }

    // ------------------------------------------------------------------ overlays

    Dialog newOverlay() {
        return new Dialog(this, android.R.style.Theme_Translucent_NoTitleBar);
    }

    void showOverlay(final Dialog dlg, View content) {
        FrameLayout bg = new FrameLayout(this);
        bg.setBackgroundColor(0xEE000000);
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
        content.setAlpha(0f);
        content.setTranslationY(dp(30));
        content.animate().alpha(1f).translationY(0).setDuration(200)
                .setInterpolator(new DecelerateInterpolator(1.5f)).start();
    }

    void showMenu(String title, List<String> labels, final List<Runnable> actions) {
        final Dialog dlg = newOverlay();
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(dp(28), dp(16), dp(28), dp(16));

        TextView tt = new TextView(this);
        tt.setText(title.toUpperCase(Locale.getDefault()));
        tt.setTextColor(DIM_TEXT);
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
            item.setAlpha(0f);
            item.setTranslationX(dp(48));
            item.animate().alpha(1f).translationX(0f).setStartDelay(60 + i * 35L).setDuration(260)
                    .setInterpolator(new DecelerateInterpolator(2f)).start();
        }
        showOverlay(dlg, col);
    }

    // ------------------------------------------------------------------ helpers

    int dp(float v) {
        return Math.round(v * density);
    }

    void hideKeyboard() {
        InputMethodManager imm = (InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
        if (imm != null) imm.hideSoftInputFromWindow(search.getWindowToken(), 0);
        search.clearFocus();
    }

    // ------------------------------------------------------------------ pager

    class Pager extends FrameLayout {
        float downX, downY, lastX;
        boolean paging;
        VelocityTracker vt;
        float offset;
        ValueAnimator anim;

        Pager(Context c) {
            super(c);
        }

        void applyOffset() {
            int w = getWidth();
            for (int i = 0; i < getChildCount(); i++) {
                View v = getChildAt(i);
                v.setTranslationX(offset + i * w);
            }
            // subtle parallax fade on the page being left
            float f = w == 0 ? 0 : -offset / w;
            View start = getChildAt(0), list = getChildAt(1);
            start.setAlpha(1f - 0.5f * f);
            start.setScaleX(1f - 0.06f * f);
            start.setScaleY(1f - 0.06f * f);
            list.setAlpha(0.5f + 0.5f * f);
            // the list header slides a little slower than the page for depth
            list.setTranslationX(offset + w + (1f - f) * w * 0.12f);
        }

        @Override
        protected void onSizeChanged(int w, int h, int ow, int oh) {
            super.onSizeChanged(w, h, ow, oh);
            offset = -page * w;
            applyOffset();
        }

        void setPage(int p, boolean animate) {
            if (p != page) {
                if (p != 0) exitEdit();
                if (p == 0) {
                    hideKeyboard();
                    if (search.length() > 0) search.setText("");
                    allScroll.scrollTo(0, 0);
                }
            }
            page = p;
            final float to = -p * (float) getWidth();
            if (anim != null) anim.cancel();
            if (!animate) {
                offset = to;
                applyOffset();
                return;
            }
            anim = ValueAnimator.ofFloat(offset, to);
            anim.setDuration(280);
            anim.setInterpolator(new DecelerateInterpolator(1.8f));
            anim.addUpdateListener(a -> {
                offset = (float) a.getAnimatedValue();
                applyOffset();
            });
            anim.start();
        }

        @Override
        public boolean onInterceptTouchEvent(MotionEvent ev) {
            if (dragging) return false;
            switch (ev.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    downX = ev.getX();
                    downY = ev.getY();
                    paging = false;
                    if (vt != null) vt.recycle();
                    vt = VelocityTracker.obtain();
                    vt.addMovement(ev);
                    if (anim != null) anim.cancel();
                    break;
                case MotionEvent.ACTION_MOVE: {
                    if (vt != null) vt.addMovement(ev);
                    float dx = ev.getX() - downX;
                    float dy = ev.getY() - downY;
                    if (!paging && Math.abs(dx) > slop && Math.abs(dx) > Math.abs(dy) * 1.5f) {
                        paging = true;
                        lastX = ev.getX();
                    }
                    break;
                }
                default:
                    break;
            }
            return paging;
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
                    if (!paging) {
                        float dx = ev.getX() - downX;
                        float dy = ev.getY() - downY;
                        if (Math.abs(dx) > slop && Math.abs(dx) > Math.abs(dy) * 1.5f) {
                            paging = true;
                            lastX = ev.getX();
                        }
                    }
                    if (paging) {
                        float dx = ev.getX() - lastX;
                        lastX = ev.getX();
                        offset = Math.max(-getWidth(), Math.min(0, offset + dx));
                        applyOffset();
                    }
                    return true;
                }
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                    if (paging) {
                        vt.computeCurrentVelocity(1000);
                        float vx = vt.getXVelocity();
                        int target;
                        if (Math.abs(vx) > 800) target = vx < 0 ? 1 : 0;
                        else target = offset < -getWidth() / 2f ? 1 : 0;
                        paging = false;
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
