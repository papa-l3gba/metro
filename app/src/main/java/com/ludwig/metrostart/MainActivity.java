package com.ludwig.metrostart;

import android.animation.ValueAnimator;
import android.Manifest;
import android.app.Activity;
import android.app.ActivityOptions;
import android.app.Dialog;
import android.content.BroadcastReceiver;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.database.Cursor;
import android.graphics.BitmapFactory;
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
import android.os.SystemClock;
import android.provider.AlarmClock;
import android.provider.CalendarContract;
import android.provider.MediaStore;
import android.util.Size;
import android.content.ContentUris;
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
import android.view.ViewOutlineProvider;
import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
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
import java.util.Random;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;

/**
 * Fenêtres - a Windows Phone style home screen for any Android phone.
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
    /** Fast-out, gentle-in curve that modern phones use for UI motion. */
    static final android.view.animation.PathInterpolator SNAPPY =
            new android.view.animation.PathInterpolator(0.2f, 0f, 0f, 1f);
    static final int DIM_TEXT = 0xFF8A8A8A;

    static final String PREFS = "metro";
    static final String CLOCK = "clock";
    static final String MUSIC = "music";
    static final String WEATHER = "weather";
    static final String PHOTOS = "photos";
    static final String SYSTEM = "system"; // battery and volume tile
    static final String PEOPLE = PeopleTile.KEY; // Windows Phone People hub tile
    static final String ME = MeTile.KEY;         // Windows Phone Me tile: your newest notifications
    static final int REQ_PICTURE = 11, REQ_BACKUP = 12, REQ_RESTORE = 13, REQ_PHOTOS = 14, REQ_AUDIO = 15, REQ_CALENDAR = 16, REQ_CONTACTS = 17;
    static final int[] SLIDE_SECONDS = {3, 5, 8, 10, 12, 15, 20, 30, 45, 60};

    static final String[] BG_NAMES = {"black", "phone wallpaper", "my picture"};
    static final int[] ALPHAS = {100, 80, 60, 40};
    static final String[] ALPHA_NAMES = {"solid", "slightly see-through", "see-through", "glass"};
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
        /** True when the chosen icon pack has its own icon for this app. */
        boolean themed;
    }

    static class Pin {
        String key;
        char size; // 's' small 1x1, 'm' medium 2x2, 'w' wide 4x2, 'l' large 4x4, 'f' full row x2 (grid cells)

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
    /** An icon pack is in use: apps it doesn't cover get a plain white glyph so every tile matches. */
    boolean packOn;
    int bgMode;      // 0 black, 1 phone wallpaper, 2 my picture
    int tileAlpha;   // tile opacity in percent when a background shows
    boolean motion;  // live tiles slide
    boolean badges;  // notification counts on tiles
    boolean notifTiles; // app tiles flip to show their newest notification
    int cols;
    int page = 0;
    int unit, gap, margin, slop;

    Pager pager;
    FrameLayout startPage, appsPage;
    CalendarPage calPage;
    SportsPage sportPage;
    ScrollView startScroll;
    FrameLayout canvas;
    ScrollView allScroll;
    LinearLayout allList;
    EditText search;
    TextView clockTime, clockDate;
    CoverView musicArt;
    View musicScrim;
    Icon musicNote, musicPlay;
    GlyphBars musicGlyph; // nothing styles: glyph dot bars on the music card
    TextView musicTitle, musicArtist, musicSource;
    View musicControls;
    View musicTile, musicFill, musicBar;
    TextView musicElapsed, musicTotal;
    boolean lastPlaying;
    float lastProgress = -1;
    final Handler handler = new Handler(Looper.getMainLooper());
    BroadcastReceiver pkgReceiver;
    boolean resumed;

    FrameLayout root;
    ImageView bgImage;
    FrameLayout paletteBar;
    Weather weather;
    final ExecutorService bg = Executors.newSingleThreadExecutor();
    final Random rnd = new Random();
    final Map<Pin, TextView> badgeViews = new HashMap<>();

    // live tiles: each has pages that slide up in turn
    static class Live {
        Pin pin;
        View tile;
        View[] pages;
        int idx;
        boolean photos;
        ValueAnimator anim;
        long nextAt;
        String player;      // music app tile: slides to its song while that app plays
        ImageView pArt;
        TextView pTitle, pArtist;
        boolean shownSong;
        boolean liveSong;   // page 1 shows the song playing right now (not a past one)
        String lastShown;
        String appLabel;
        PlayBars eq;
        String notif;       // app tile that flips to its newest notification (NotifStore)
        boolean home;       // Home Assistant tile: flips through HaFacts
        int haShown;        // facts shown since the icon was last up
    }

    /** Little accent-coloured equalizer bars that dance on the tile of the app that's playing. */
    static final class EqBars extends View {
        final android.graphics.Paint paint = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
        final float[] phase = {0f, 1.7f, 3.1f, 0.9f};
        ValueAnimator anim;
        float t;
        boolean playing;
        View pulse; // the app icon: beats gently with the bars

        EqBars(Context c) {
            super(c);
            paint.setColor(Color.WHITE);
        }

        void setPlaying(boolean p) {
            if (p == playing && (anim != null) == p) return;
            playing = p;
            if (p && anim == null) {
                anim = ValueAnimator.ofFloat(0f, (float) (Math.PI * 2));
                anim.setDuration(1400);
                anim.setRepeatCount(ValueAnimator.INFINITE);
                anim.setInterpolator(new LinearInterpolator());
                anim.addUpdateListener(a -> {
                    t = (float) a.getAnimatedValue();
                    if (pulse != null) {
                        // a calm heartbeat, about 70 beats a minute: a soft swell, then rest
                        float ph = (android.os.SystemClock.uptimeMillis() % 860L) / 860f;
                        float beat = ph < 0.35f ? (float) Math.sin(ph / 0.35f * Math.PI) : 0f;
                        float k = 1f + 0.045f * beat * beat;
                        pulse.setScaleX(k);
                        pulse.setScaleY(k);
                    }
                    invalidate();
                });
                anim.start();
            } else if (!p && anim != null) {
                anim.cancel();
                anim = null;
                if (pulse != null) {
                    pulse.animate().scaleX(1f).scaleY(1f).setDuration(200).start();
                }
                invalidate();
            }
        }

        @Override
        protected void onDetachedFromWindow() {
            super.onDetachedFromWindow();
            if (anim != null) anim.cancel();
            anim = null;
        }

        @Override
        protected void onDraw(android.graphics.Canvas c) {
            int n = phase.length;
            float w = getWidth(), h = getHeight();
            float bw = w / (n * 1.6f), step = w / n;
            // the accent (nothing accent in the nothing styles), white if the tile is that colour
            paint.setColor(EqColor.pick(this));
            for (int i = 0; i < n; i++) {
                float f = playing
                        ? 0.25f + 0.75f * Math.abs((float) Math.sin(t * (1 + i * 0.35f) + phase[i]))
                        : 0.18f;
                float x = i * step + (step - bw) / 2f;
                c.drawRect(x, h * (1f - f), x + bw, h, paint);
            }
        }
    }

    static final Set<String> PLAYERS = new HashSet<>(java.util.Arrays.asList(
            "com.spotify.music", "deezer.android.app", "com.maxmpz.audioplayer",
            "com.google.android.apps.youtube.music", "com.google.android.music",
            "com.fiio.music", "com.apple.android.music", "com.aspiro.tidal", "com.qobuz.music",
            "com.amazon.mp3", "com.soundcloud.android", "com.extreamsd.usbaudioplayerpro",
            "com.hiby.music", "com.neutroncode.mp", "in.krosbits.musicolet",
            "com.google.android.apps.youtube.music.pwa", "com.bandcamp.android"));
    Set<String> mediaApps;

    /** Music apps: the known ones plus any app offering a media browser service. */
    boolean isPlayerApp(String pkg) {
        if (pkg == null) return false;
        // a video in a browser isn't music: its tile stays a plain app tile (Ludwig: Firefox bug)
        if (Browsers.isBrowser(this, pkg)) return false;
        if (PLAYERS.contains(pkg)) return true;
        if (sp.getStringSet("players", Collections.emptySet()).contains(pkg)) return true;
        if (mediaApps == null) {
            mediaApps = new HashSet<>();
            try {
                for (ResolveInfo ri : pm.queryIntentServices(
                        new Intent("android.media.browse.MediaBrowserService"), 0)) {
                    if (ri.serviceInfo != null) mediaApps.add(ri.serviceInfo.packageName);
                }
            } catch (Exception ignored) {
            }
        }
        return mediaApps.contains(pkg);
    }

    final List<Live> lives = new ArrayList<>();
    TextView sysBattery, sysBatteryNote, sysVolume;
    View sysBatteryFill;
    BroadcastReceiver volReceiver;
    boolean albumAccent;  // tiles take their colour from the cover that's playing
    int songAccent;       // that colour, 0 when nothing plays
    View musicPanel;      // info half of the wide music tile
    boolean musicSwipe;   // finger started on the album cover: horizontal swipes skip songs
    int coverDir = 1;     // 1: next song (old cover leaves to the left), -1: previous
    long coverUserAt;     // when a finger last skipped a song on the card (slide), else covers cross-fade
    String coverSong;     // the song whose cover is showing
    Bitmap coverBmp;
    boolean coverSliding;
    boolean coverOut;
    boolean musicWide;      // old cover is still flying out
    boolean awaitingSong;  // swiped: waiting for the player to change song
    String swipeFrom;      // song showing when the swipe happened
    int coverDrag;         // 0: not decided yet, 1: dragging the cover sideways
    float coverGrabX;
    VelocityTracker coverVt;
    ValueAnimator coverAnim;
    float pullStartY = -2, pullStartX;
    boolean pulled;
    int liveTurn;
    TextView wxTemp, wxCity, wxDesc, wxHiLo;
    Icon wxIcon;
    TextView clockDay, clockBigDate, clockMonth;
    ImageView musicArtFull;
    List<Long> photoIds;
    List<Long> albumIds;
    Uri lastPhotoUri;
    int canvasBase;
    int insetTop, insetBottom; // status bar and navigation bar heights
    int overTop = -1, overBottom = -1; // how much of Metro's page those bars actually cover
    int albumPos;
    boolean musicIdle = true;
    boolean covers;
    boolean glass;  // modern glass tile style
    boolean windowTiles; // "wallpaper in tiles": black page, the picture only shows through the tiles
    Bitmap windowPic;    // the screen-sized picture those tiles show
    boolean modern; // rounded dark cards with a thin coloured contour (new Samsung look)
    String wall;    // background: black, glow, ocean, sunset, aurora, graphite or picture
    Bitmap wallBitmap; // the picture, decoded once at screen size
    Bitmap frost;      // small blurred copy of the background that glass tiles show through
    final ArrayList<View> frosted = new ArrayList<>();
    final int[] rootLoc = new int[2], viewLoc = new int[2];
    static final String[] WALL_KEYS = {"black", "glow", "ocean", "sunset", "aurora", "graphite", "picture"};
    static final String[] WALL_NAMES = {"black", "accent glow", "ocean", "sunset", "aurora", "graphite", "my picture"};
    boolean dockOn; // bottom dock with search
    FrameLayout dock;
    int slideSec;   // seconds between slides of the same tile
    long lastScrollAt;
    int bgGen;
    Runnable pendingTilt = () -> { };
    boolean tiltShown, tiltMoved;
    long tapTiltAt; // when a quick tap last leaned a tile, so the open waits for the lean
    boolean cameBack = true; // starts true so Start opens with the tiles flying in. Fenêtres was hidden (an app, the lock screen): tiles swing in on return
    float tiltX, tiltY;

    final Runnable liveTick = new Runnable() {
        @Override
        public void run() {
            advanceLive();
            handler.postDelayed(this, 1000);
        }
    };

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
            updateSystem();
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

    /** Two crashed starts in a row: plain tiles, no live content, until Settings says try again. */
    boolean safeMode;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        pm = getPackageManager();
        // never needs "clear data" after an update: errors are logged and skipped, and a value
        // saved in an old type is the only thing reset (CrashGuard, PrefRepair)
        CrashGuard.install(this);
        safeMode = CrashGuard.beginStart(this);
        sp = getSharedPreferences(PREFS, MODE_PRIVATE);
        PrefRepair.repair(sp);
        // fresh install (or cleared data): Nothing dark is the default tile style (Ludwig).
        // Only when nothing was ever saved: no layout and no style pick, so updates keep their style.
        CrashGuard.safe("default style", () -> {
            if (!sp.contains("pins") && !sp.contains("nothing") && !sp.contains("glass")
                    && !sp.contains("modern") && !sp.contains("windowTiles")) {
                sp.edit().putBoolean("nothing", true).putBoolean("nothingLight", false)
                        .putBoolean("nothingSquare", false).apply();
            }
        });
        density = getResources().getDisplayMetrics().density;
        slop = ViewConfiguration.get(this).getScaledTouchSlop();
        MaterialYou.INSTANCE.sync(this, sp, PALETTE[5]);
        accent = sp.getInt("accent", PALETTE[5]);
        albumAccent = sp.getBoolean("albumAccent", true);
        if (sp.getBoolean("glance", false)) GlanceActivity.setEnabled(this, true);
        mixed = sp.getBoolean("mixed", true); // fresh install or cleared data: brand colours by default
        whiteIcons = sp.getBoolean("whiteIcons", true);
        // the old system-wallpaper background is gone; "phone wallpaper" now lets Android draw it behind Metro
        bgMode = 0;
        if (sp.contains("bgMode")) sp.edit().remove("bgMode").remove("tileAlpha").remove("wallpaper").apply();
        tileAlpha = sp.getInt("tileSee", 100);
        wall = sp.getString("wall", "black");
        // "phone wallpaper" was removed (buggy, Ludwig): anyone who had it gets black
        if ("system".equals(wall)) {
            wall = "black";
            sp.edit().putString("wall", "black").apply();
        }
        motion = sp.getBoolean("motion", true);
        CrashGuard.safe("look options", () -> {
            WpMotion.setEnabled(sp.getBoolean("tilesTurn", true));
            Parallax.setEnabled(sp.getBoolean("parallax", true));
            TileFont.setEnabled(sp.getBoolean("thinFont", true));
        });
        covers = sp.getBoolean("covers", true);
        glass = sp.getBoolean("glass", false);
        modern = !glass && sp.getBoolean("modern", false);
        windowTiles = !glass && !modern && sp.getBoolean("windowTiles", false);
        // the "nothing" style (Nothing OS look); old data without the pref keeps its style
        CrashGuard.safe("nothing look", () -> NothingLook.load(sp));
        CrashGuard.safe("nothing colours", () -> NothingColors.load(sp));
        if (NothingLook.getEnabled()) { glass = false; modern = false; windowTiles = false; }
        dockOn = sp.getBoolean("dock", true);
        slideSec = sp.getInt("slideSec", new int[]{20, 12, 7}[Math.max(0, Math.min(2, sp.getInt("liveSpeed", 1)))]);
        badges = sp.getBoolean("badges", true);
        notifTiles = sp.getBoolean("notifTiles", true);
        weather = new Weather(sp);
        cols = TileGrid.INSTANCE.columns(sp);
        CrashGuard.safe("colours", this::loadCustomColors);
        np = new NowPlaying(this, this);

        buildUi();
        CrashGuard.safe("apps", this::loadApps);
        CrashGuard.safe("pins", this::loadPins);
        CrashGuard.safe("background", this::applyBackground);
        CrashGuard.safe("start", this::rebuildStart);
        CrashGuard.safe("lists", this::rebuildAll);
        CrashGuard.safe("tiles in", this::animateTilesIn);
        if (safeMode) Toast.makeText(this, "Fenêtres opened in safe mode after a crash. Settings > last error", Toast.LENGTH_LONG).show();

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
        resumed = true;
        CrashGuard.safe("wake tiles", Wake::resumed); // tile timers that slept while Start was hidden start again
        // running steadily for 8 seconds means this start didn't crash
        handler.postDelayed(() -> CrashGuard.markStable(this, safeMode), 8000);
        if (safeMode) return;
        CrashGuard.safe("resume", this::resumeStart);
        CrashGuard.safe("resume music", () -> {
            np.start();
            updateMusic();
            settleTiles();
        });
        CrashGuard.safe("resume tiles", this::resumeTiles);
        handler.postDelayed(this::askCalendarOnce, 800);
    }

    /** First half of onResume (each half is skipped on its own if it throws, see CrashGuard). */
    void resumeStart() {
        PeopleTile.setActive(true);
        WidgetTiles.INSTANCE.startListening(this);
        if (pager != null) pager.snapToRest();
        endLaunchTransition(); // back from an app: collapse the surface, restore the home screen
        // back from the lock screen or anywhere else: the tiles swing in, Windows Phone style
        if (cameBack && page == 0 && launchLayer == null) animateTilesIn();
        cameBack = false;
        // measure the bars again once Metro is fully back, so a stale value can never stick
        if (root != null) root.postDelayed(() -> {
            overTop = overBottom = -1;
            applyInsets();
        }, 400);
        handler.post(this::applyPlayerTiles);
        handler.post(tick);
        handler.post(progressTick);
        handler.postDelayed(liveTick, 1000);
        long now0 = SystemClock.uptimeMillis();
        for (Live l : lives) l.nextAt = Math.max(l.nextAt, now0 + slideGap() / 2);
    }

    void resumeTiles() {
        MediaListener.listener = this::onNotificationsChanged;
        MediaListener.musicListener = () -> CrashGuard.safe("music notif", () -> {
            if (resumed) { np.refresh(); updateMusic(); }
        });
        updateBadges();
        if (MaterialYou.INSTANCE.sync(this, sp, PALETTE[5]) && songAccent == 0) {
            // the wallpaper changed while Material You is on: follow its new colour
            accent = sp.getInt("accent", PALETTE[5]);
            autoColors.clear();
            applyBackground();
            rebuildStart();
            rebuildAll();
        }
        weather.refresh(false, this::updateWeather);
        updateAgenda(true);
        updateHome(true);
        if (page == -1 && calPage != null) calPage.refresh(); // new events, or calendar access just allowed
        if (page == -2 && sportPage != null) sportPage.refresh();
    }

    @Override
    protected void onPause() {
        super.onPause();
        resumed = false;
        CrashGuard.safe("pause", this::pauseSteps);
    }

    void pauseSteps() {
        PeopleTile.setActive(false);
        WidgetTiles.INSTANCE.stopListening(this);
        handler.removeCallbacks(tick);
        handler.removeCallbacks(progressTick);
        handler.removeCallbacks(liveTick);
        // nothing animates while Start isn't on screen, to save battery
        for (Live l : lives) if (l.eq != null) l.eq.setPlaying(false);
        snapLives();
        MediaListener.listener = null;
        np.stop();
        if (dragging) endDrag();
    }

    @Override
    protected void onStop() {
        super.onStop();
        cameBack = true;
    }

    @Override
    public void onTrimMemory(int level) {
        super.onTrimMemory(level);
        // Android wants memory back: empty picture caches (they reload when shown), never saved data
        CrashGuard.safe("trim memory", () -> {
            if (MemoryTrim.trim(level)) glyphCache.clear();
        });
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        np.release();
        if (updateReceiver != null) {
            try {
                unregisterReceiver(updateReceiver);
            } catch (Exception ignored) {
            }
        }
        if (volReceiver != null) {
            try {
                unregisterReceiver(volReceiver);
            } catch (Exception ignored) {
            }
        }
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
            pager.setPage(0, true); // the tiles fly in with the page (WpMotion.follow)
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
            pager.setPage(0, true); // the tiles fly in with the page (WpMotion.follow)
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
        // swipe down at the top of Start pulls down the notification shade, like any phone.
        // Watched on the page itself, so it works even when the tiles don't fill the screen
        // (then the scroller never sees the drag) and when the finger starts on a tile.
        startPage = new TouchSpyFrame(this, this::handlePull);
        startScroll = new ScrollView(this);
        startScroll.setVerticalScrollBarEnabled(false);
        startScroll.setOverScrollMode(View.OVER_SCROLL_NEVER);
        canvas = new FrameLayout(this);
        canvas.setClipChildren(false);
        canvas.setOnClickListener(v -> exitEdit());
        startScroll.addView(canvas, new ScrollView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        Squish.attach(startScroll, false); // Windows Phone squeeze at the bottom (top = notification shade)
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
        search.setHint("search apps, contacts, settings");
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
        Squish.attach(allScroll, true); // Windows Phone squeeze at both ends
        allList = new LinearLayout(this);
        allList.setOrientation(LinearLayout.VERTICAL);
        allList.setPadding(dp(16), dp(2), dp(16), dp(40));
        allScroll.addView(allList, new ScrollView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        appsCol.addView(allScroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        appsPage.addView(appsCol, match());

        // palette strip shown while a tile is selected in edit mode
        paletteBar = new FrameLayout(this);
        paletteBar.setBackgroundColor(0xF2101010);
        paletteBar.setClickable(true); // touches on the panel never reach the tiles or the pager
        paletteBar.setVisibility(View.GONE);
        dock = new FrameLayout(this);
        dock.setClickable(true);
        FrameLayout.LayoutParams dlp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(60), Gravity.BOTTOM);
        dlp.setMargins(dp(12), 0, dp(12), dp(12));
        startPage.addView(dock, dlp);
        startPage.addView(paletteBar, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM));

        startScroll.getViewTreeObserver().addOnScrollChangedListener(() -> {
            lastScrollAt = SystemClock.uptimeMillis();
            parallax();
        });

        pager = new Pager(this);
        pager.addView(startPage, match());
        pager.addView(appsPage, match());
        // swipe right from Start: the Windows style calendar (Google Calendar through the phone)
        calPage = new CalendarPage(this);
        pager.addView(calPage, match());
        // one more swipe right: sports scores and fixtures
        sportPage = new SportsPage(this);
        pager.addView(sportPage, match());

        root = new FrameLayout(this);
        bgImage = new ImageView(this);
        bgImage.setScaleType(ImageView.ScaleType.CENTER_CROP);

        bgImage.setVisibility(View.GONE);
        root.addView(bgImage, match());
        root.addView(pager, match());
        setContentView(root);

        // draw edge to edge: the background runs under the status and navigation bars,
        // tiles start right under the status bar and can use the full height of the screen
        getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION);
        if (Build.VERSION.SDK_INT >= 29) {
            getWindow().setNavigationBarContrastEnforced(false);
            getWindow().setStatusBarContrastEnforced(false);
        }
        root.setOnApplyWindowInsetsListener((v, ins) -> {
            int t = ins.getSystemWindowInsetTop(), b = ins.getSystemWindowInsetBottom();
            if (t != insetTop || b != insetBottom) {
                insetTop = t;
                insetBottom = b;
                applyInsets();
            }
            return ins;
        });
        root.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or2, ob) -> applyInsets());
    }

    /**
     * Keeps tiles clear of the status bar and navigation bar by measuring how much of the page
     * they really cover. Some phones draw Metro under the bars and some don't; padding by the
     * full bar height in the second case is what left a blank band on top and cut the bottom.
     */
    void applyInsets() {
        if (root == null || root.getHeight() == 0) return;
        // LOCKED (Ludwig, builds 47-56): tiles sit right under the status bar and the last row stops
        // right above the nav bar. Measure inside the window, never on screen: while Metro's window
        // is still sliding in after you come back from an app, its on-screen position is off, and
        // that left a big black band on top. Insets are already relative to the window.
        int[] loc = new int[2];
        root.getLocationInWindow(loc);
        View decor = getWindow().getDecorView();
        int top = Math.min(insetTop, Math.max(0, insetTop - loc[1]));
        int bottom = Math.min(insetBottom,
                Math.max(0, loc[1] + root.getHeight() - (decor.getHeight() - insetBottom)));
        if (top == overTop && bottom == overBottom) return;
        overTop = top;
        overBottom = bottom;
        startScroll.setClipToPadding(false);
        startScroll.setPadding(0, top, 0, 0);
        appsPage.setPadding(0, top, 0, bottom);
        if (calPage != null) calPage.setPadding(0, top, 0, bottom);
        if (sportPage != null) sportPage.setPadding(0, top, 0, bottom);
        paletteBar.setPadding(0, 0, 0, bottom);
        FrameLayout.LayoutParams dlp = (FrameLayout.LayoutParams) dock.getLayoutParams();
        if (dlp != null) {
            dlp.bottomMargin = dp(12) + bottom;
            dock.setLayoutParams(dlp);
        }
        root.post(() -> {
            if (canvas != null && !tileViews.isEmpty()) layoutTiles(false, null);
        });
    }

    /** Space kept under the last row: the navigation bar if it covers the page, plus the dock. */
    int dockSpace() {
        return Math.max(0, overBottom) + (dockOn ? dp(76) : 0);
    }

    FrameLayout.LayoutParams match() {
        return new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
    }

    /** Glass tiles redraw the blurred bit of it that is now behind them. */
    void parallax() {
        Parallax.apply(this); // the background drifts slowly behind the tiles
        if (!glass && !windowTiles) return;
        for (int i = 0; i < frosted.size(); i++) frosted.get(i).invalidate();
    }

    static final int FROST_SCALE = 10;

    /** Builds the blurred copy of whatever background is showing: shrink it, blur it, let scaling smooth it. */
    void buildFrost(GradientDrawable grad, Bitmap pic) {
        int W = root.getWidth() > 0 ? root.getWidth() : getResources().getDisplayMetrics().widthPixels;
        int H = root.getHeight() > 0 ? root.getHeight() : getResources().getDisplayMetrics().heightPixels;
        int sw = Math.max(1, W / FROST_SCALE), sh = Math.max(1, H / FROST_SCALE);
        Bitmap b = Bitmap.createBitmap(sw, sh, Bitmap.Config.ARGB_8888);
        android.graphics.Canvas c = new android.graphics.Canvas(b);
        c.drawColor(Color.BLACK);
        c.scale(sw / (float) W, sh / (float) H);
        if (grad != null) {
            grad.setBounds(0, 0, W, H);
            grad.draw(c);
        }
        if (pic != null) {
            android.graphics.Paint pp = new android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG);
            c.drawBitmap(pic, null, new Rect(0, 0, W, H), pp);
            c.drawColor(0x38000000); // same dim as the background itself
        }
        // a deep, smooth blur like Apple's glass
        boxBlur(b, 4);
        boxBlur(b, 4);
        boxBlur(b, 3);
        frost = b;
        parallax();
    }

    static void boxBlur(Bitmap b, int r) {
        int w = b.getWidth(), h = b.getHeight();
        int[] px = new int[w * h], out = new int[w * h];
        b.getPixels(px, 0, w, 0, 0, w, h);
        for (int pass = 0; pass < 2; pass++) {
            boolean horiz = pass == 0;
            int lines = horiz ? h : w, len = horiz ? w : h;
            for (int l = 0; l < lines; l++) {
                for (int i = 0; i < len; i++) {
                    int rs = 0, gs = 0, bs = 0, n = 0;
                    for (int k = Math.max(0, i - r); k <= Math.min(len - 1, i + r); k++) {
                        int v = horiz ? px[l * w + k] : px[k * w + l];
                        rs += (v >> 16) & 0xFF;
                        gs += (v >> 8) & 0xFF;
                        bs += v & 0xFF;
                        n++;
                    }
                    out[horiz ? l * w + i : i * w + l] = 0xFF000000 | ((rs / n) << 16) | ((gs / n) << 8) | (bs / n);
                }
            }
            int[] t = px;
            px = out;
            out = t;
        }
        b.setPixels(px, 0, w, 0, 0, w, h);
    }

    /**
     * Frosted glass: shows the blurred background exactly where the view sits on screen,
     * a light tint, a soft top highlight and a thin bright rim, all with rounded corners.
     */
    /** A brighter, more saturated version of a tile colour, so glass tints look alive. */
    static int vivid(int c) {
        float[] hsv = new float[3];
        Color.colorToHSV(c, hsv);
        if (hsv[1] > 0.15f) hsv[1] = Math.min(1f, hsv[1] * 1.15f);
        hsv[2] = Math.max(hsv[2], 0.75f);
        return Color.HSVToColor(hsv);
    }

    class FrostDrawable extends Drawable {
        final View host;
        final int tint;
        final float radius;
        final android.graphics.Paint bmp = new android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG | android.graphics.Paint.ANTI_ALIAS_FLAG);
        final android.graphics.Paint fill = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
        final android.graphics.Paint rim = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
        final android.graphics.Path clip = new android.graphics.Path();
        final android.graphics.RectF rf = new android.graphics.RectF();
        final Rect src = new Rect();
        android.graphics.Shader light, edge;
        int shaderTop = -1, shaderBottom = -1;

        FrostDrawable(View host, int tint, float radius) {
            this.host = host;
            this.tint = tint;
            this.radius = radius;
            rim.setStyle(android.graphics.Paint.Style.STROKE);
            rim.setStrokeWidth(Math.max(1, dp(1)));
        }

        @Override
        public void draw(android.graphics.Canvas c) {
            Rect bd = getBounds();
            if (bd.isEmpty()) return;
            rf.set(bd);
            clip.reset();
            float fr = TileCorners.fit(radius, (int) rf.width(), (int) rf.height());
            clip.addRoundRect(rf, fr, fr, android.graphics.Path.Direction.CW);
            int save = c.save();
            c.clipPath(clip);
            if (frost != null && root != null) {
                root.getLocationOnScreen(rootLoc);
                host.getLocationOnScreen(viewLoc);
                float sx = host.getScaleX();
                int x = viewLoc[0] - rootLoc[0], y = viewLoc[1] - rootLoc[1];
                int w = Math.round(bd.width() * sx), h = Math.round(bd.height() * host.getScaleY());
                src.set(x / FROST_SCALE, y / FROST_SCALE, (x + w) / FROST_SCALE, (y + h) / FROST_SCALE);
                c.drawBitmap(frost, src, bd, bmp);
            } else {
                c.drawColor(0xFF101418);
            }
            // tint: a little of the tile colour plus a milky white lift
            fill.setShader(null);
            // liquid glass: a clear, vivid wash of the tile colour and a faint milky lift
            fill.setColor((vivid(tint) & 0x00FFFFFF) | 0x3D000000);
            c.drawRect(bd, fill);
            fill.setColor(0x14FFFFFF);
            c.drawRect(bd, fill);
            if (bd.top != shaderTop || bd.bottom != shaderBottom) { // made once per size, not every frame
                shaderTop = bd.top;
                shaderBottom = bd.bottom;
                light = new android.graphics.LinearGradient(0, bd.top, 0, bd.top + bd.height() * 0.55f,
                        0x40FFFFFF, 0x00FFFFFF, android.graphics.Shader.TileMode.CLAMP);
                edge = new android.graphics.LinearGradient(0, bd.top, 0, bd.bottom,
                        new int[]{0xCCFFFFFF, 0x2EFFFFFF, 0x66FFFFFF}, new float[]{0f, 0.55f, 1f},
                        android.graphics.Shader.TileMode.CLAMP);
            }
            // soft light from the top
            fill.setShader(light);
            c.drawRect(bd, fill);
            fill.setShader(null);
            c.restoreToCount(save);
            // bright rim, stronger on top like light catching the edge
            float hw = rim.getStrokeWidth() / 2f;
            rf.inset(hw, hw);
            rim.setShader(edge);
            c.drawRoundRect(rf, radius, radius, rim);
        }

        @Override
        public void setAlpha(int a) {
        }

        @Override
        public void setColorFilter(android.graphics.ColorFilter cf) {
        }

        @Override
        public int getOpacity() {
            return android.graphics.PixelFormat.TRANSLUCENT;
        }
    }

    GradientDrawable wallGradient(String key) {
        int[] c;
        switch (key) {
            case "glow":
                c = new int[]{mix(accent, Color.WHITE, 0.10f), mix(accent, Color.BLACK, 0.40f), mix(accent, Color.BLACK, 0.75f)};
                break;
            case "ocean":
                c = new int[]{0xFF2B6CC4, 0xFF0F3566, 0xFF050B18};
                break;
            case "sunset":
                c = new int[]{0xFFE0644B, 0xFF7A2E5A, 0xFF120814};
                break;
            case "aurora":
                c = new int[]{0xFF1FA38A, 0xFF1C3F6E, 0xFF0A0F24};
                break;
            case "graphite":
                c = new int[]{0xFF50555E, 0xFF1C1E22, 0xFF070708};
                break;
            default:
                return null;
        }
        return new GradientDrawable(GradientDrawable.Orientation.TL_BR, c);
    }

    /**
     * Metro paints its own background: a colour, a built-in gradient, or your picture.
     * The picture is decoded once, off the main thread, cropped to the screen and kept in memory,
     * so switching pages or scrolling never redecodes or moves it.
     */
    void applyBackground() {
        final int gen = ++bgGen;
        // "phone wallpaper": Android itself draws the wallpaper once, full screen, behind Metro
        boolean system = "system".equals(wall);
        if (system) getWindow().addFlags(WindowManager.LayoutParams.FLAG_SHOW_WALLPAPER);
        else getWindow().clearFlags(WindowManager.LayoutParams.FLAG_SHOW_WALLPAPER);
        getWindow().setBackgroundDrawable(new ColorDrawable(system ? Color.TRANSPARENT : Color.BLACK));
        boolean picture = "picture".equals(wall);
        if (NothingLook.getEnabled()) {
            applyNothingBackground();
            return;
        }
        NothingLook.bars(getWindow(), false);
        if (windowTiles && !system) {
            applyWindowTiles(gen, picture);
            return;
        }
        windowPic = null;
        GradientDrawable grad = wallGradient(wall);
        // glass is see-through like Apple's (Ludwig): on plain black it gets a soft glow to show through
        if (grad == null && glass && !picture && !system) grad = wallGradient("glow");
        // gradients drift slowly behind the tiles like a picture (WP parallax); glass blurs a still copy
        if (grad != null) root.setBackground(glass ? grad : Parallax.wrap(grad));
        else root.setBackgroundColor(system ? Color.TRANSPARENT : Color.BLACK);
        final GradientDrawable fgrad = grad == null ? null : (GradientDrawable) grad.getConstantState().newDrawable().mutate();
        if (glass && !system) {
            buildFrost(fgrad, picture ? wallBitmap : null);
            if (root.getWidth() == 0) root.post(() -> { if (gen == bgGen && glass) buildFrost(fgrad, "picture".equals(wall) ? wallBitmap : null); });
        } else {
            frost = null;
        }

        if (picture) {
            if (wallBitmap != null) {
                showWall(wallBitmap, false);
            } else {
                final File f = new File(getFilesDir(), "background.jpg");
                final int W = getResources().getDisplayMetrics().widthPixels;
                final int H = getResources().getDisplayMetrics().heightPixels;
                bg.execute(() -> {
                    Bitmap pic = decodeWall(f, W, H);
                    handler.post(() -> {
                        if (gen != bgGen) return;
                        if (pic == null) {
                            Toast.makeText(this, "couldn't load your picture", Toast.LENGTH_SHORT).show();
                            setWall("black");
                            return;
                        }
                        wallBitmap = pic;
                        showWall(pic, true);
                        if (glass) buildFrost(fgrad, pic);
                    });
                });
            }
        } else {
            bgImage.animate().cancel();
            bgImage.setImageBitmap(null);
            bgImage.setVisibility(View.GONE);
        }
        boolean shows = !"black".equals(wall) || glass;
        getWindow().setStatusBarColor(Color.TRANSPARENT);
        getWindow().setNavigationBarColor(Color.TRANSPARENT);
        pager.setBackgroundColor(Color.TRANSPARENT);
        startPage.setBackgroundColor(Color.TRANSPARENT);
        appsPage.setBackgroundColor(shows ? 0xE0000000 : Color.TRANSPARENT);
    }

    /** 0 windows, 1 glass, 2 modern, 3 wallpaper in tiles, 4 nothing dark, 5 nothing light, 6/7 the same with flat rectangular tiles. */
    void setTileStyle(int pick) {
        glass = pick == 1;
        modern = pick == 2;
        windowTiles = pick == 3;
        boolean nothing = pick >= 4;
        boolean nLight = pick == 5 || pick == 7;
        boolean nSquare = pick == 6 || pick == 7;
        NothingLook.setEnabled(nothing);
        NothingLook.setLight(nLight);
        NothingLook.setSquare(nSquare);
        sp.edit().putBoolean("glass", glass).putBoolean("modern", modern).putBoolean("windowTiles", windowTiles)
                .putBoolean("nothing", nothing).putBoolean("nothingLight", nLight)
                .putBoolean("nothingSquare", nSquare).apply();
        // modern sits on AMOLED black; glass keeps your background showing through (Ludwig)
        if (modern && !"black".equals(wall)) { wall = "black"; sp.edit().putString("wall", "black").apply(); }
        // wallpaper in tiles: use your own picture when you have one (modern had switched to black)
        if (windowTiles && "black".equals(wall) && new File(getFilesDir(), "background.jpg").exists()) {
            wall = "picture";
            sp.edit().putString("wall", "picture").apply();
        }
        applyBackground();
        rebuildStart();
        CrashGuard.safe("app list", this::rebuildAll); // the app list follows the style too
        animateTilesIn();
    }

    /** The nothing style: black behind everything, a dotted black or light grey page under the tiles. */
    void applyNothingBackground() {
        frost = null;
        windowPic = null;
        getWindow().clearFlags(WindowManager.LayoutParams.FLAG_SHOW_WALLPAPER);
        getWindow().setBackgroundDrawable(new ColorDrawable(Color.BLACK));
        root.setBackgroundColor(Color.BLACK);
        bgImage.animate().cancel();
        bgImage.setImageBitmap(null);
        bgImage.setVisibility(View.GONE);
        getWindow().setStatusBarColor(Color.TRANSPARENT);
        getWindow().setNavigationBarColor(Color.TRANSPARENT);
        pager.setBackgroundColor(Color.TRANSPARENT);
        startPage.setBackgroundColor(NothingLook.pageColor()); // plain, no dots (Ludwig)
        appsPage.setBackgroundColor(Color.TRANSPARENT);
        NothingLook.bars(getWindow(), page == 0);
    }

    /** Wallpaper in tiles: the page stays black and only the tiles show the picture (or gradient). */
    void applyWindowTiles(final int gen, boolean picture) {
        frost = null;
        root.setBackgroundColor(Color.BLACK);
        bgImage.animate().cancel();
        bgImage.setImageBitmap(null);
        bgImage.setVisibility(View.GONE);
        getWindow().setStatusBarColor(Color.TRANSPARENT);
        getWindow().setNavigationBarColor(Color.TRANSPARENT);
        pager.setBackgroundColor(Color.TRANSPARENT);
        startPage.setBackgroundColor(Color.TRANSPARENT);
        appsPage.setBackgroundColor(Color.TRANSPARENT);
        final int W = getResources().getDisplayMetrics().widthPixels;
        final int H = getResources().getDisplayMetrics().heightPixels;
        if (picture && wallBitmap != null) {
            windowPic = wallBitmap;
        } else if (picture) {
            final File f = new File(getFilesDir(), "background.jpg");
            bg.execute(() -> {
                Bitmap pic = decodeWall(f, W, H);
                handler.post(() -> {
                    if (gen != bgGen || pic == null) return;
                    wallBitmap = pic;
                    windowPic = pic;
                    for (int i = 0; i < frosted.size(); i++) frosted.get(i).invalidate();
                });
            });
        } else {
            GradientDrawable g = wallGradient(wall);
            windowPic = WallWindow.gradientBitmap(g != null ? g : wallGradient("glow"), W, H);
        }
        for (int i = 0; i < frosted.size(); i++) frosted.get(i).invalidate();
    }

    void showWall(Bitmap b, boolean fade) {
        bgImage.setImageBitmap(b);
        bgImage.setColorFilter(0x38000000, android.graphics.PorterDuff.Mode.SRC_ATOP); // keeps white text readable
        bgImage.setVisibility(View.VISIBLE);
        if (fade) {
            bgImage.setAlpha(0f);
            bgImage.animate().alpha(1f).setDuration(250).start();
        } else {
            bgImage.setAlpha(1f);
        }
    }

    /** Decodes the saved picture and crops it to exactly the screen size (centre crop). */
    static Bitmap decodeWall(File f, int W, int H) {
        try {
            if (!f.exists()) return null;
            BitmapFactory.Options o = new BitmapFactory.Options();
            o.inJustDecodeBounds = true;
            BitmapFactory.decodeFile(f.getPath(), o);
            int sample = 1;
            while (o.outWidth / (sample * 2) >= W && o.outHeight / (sample * 2) >= H) sample *= 2;
            BitmapFactory.Options o2 = new BitmapFactory.Options();
            o2.inSampleSize = sample;
            Bitmap src = BitmapFactory.decodeFile(f.getPath(), o2);
            if (src == null) return null;
            float scale = Math.max(W / (float) src.getWidth(), H / (float) src.getHeight());
            int cw = Math.round(W / scale), ch = Math.round(H / scale);
            int cx = Math.max(0, (src.getWidth() - cw) / 2), cy = Math.max(0, (src.getHeight() - ch) / 2);
            Bitmap crop = Bitmap.createBitmap(src, cx, cy, Math.min(cw, src.getWidth() - cx), Math.min(ch, src.getHeight() - cy));
            Bitmap out = Bitmap.createScaledBitmap(crop, W, H, true);
            if (crop != src) src.recycle();
            if (out != crop) crop.recycle();
            return out;
        } catch (Throwable t) {
            return null;
        }
    }

    void setWall(String key) {
        wall = key;
        sp.edit().putString("wall", key).apply();
        applyBackground();
        repaintTiles(); // see-through tiles depend on the background
        refreshDock();
        refreshSettings();
    }

    // ------------------------------------------------------------------ data

    void loadApps() {
        apps.clear();
        byKey.clear();
        autoColors.clear();
        listColors.clear();
        glyphCache.clear();
        String packName = sp.getString("iconPack", null);
        IconPack pack = packName == null ? null : IconPack.load(pm, packName);
        packOn = pack != null;
        Intent q = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER);
        for (ResolveInfo ri : pm.queryIntentActivities(q, 0)) {
            String pkg = ri.activityInfo.packageName;
            if (pkg.equals(getPackageName())) continue;
            AppEntry e = new AppEntry();
            e.pkg = pkg;
            e.cn = new ComponentName(pkg, ri.activityInfo.name);
            e.key = e.cn.flattenToString();
            e.label = String.valueOf(ri.loadLabel(pm));
            Drawable themed = pack == null ? null : pack.icon(pkg, ri.activityInfo.name);
            e.icon = themed != null ? themed : ri.loadIcon(pm);
            e.themed = themed != null;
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
            sp.edit().putBoolean("musicSeeded", true).putBoolean("weatherSeeded", true)
                    .putBoolean("clockNotifSeeded", true).putBoolean("clockNotifSeeded2", true).apply();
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
        // Windows Phone People tile, once, right after the clock
        if (!sp.getBoolean("peopleSeeded", false)) {
            if (!isPinned(PEOPLE)) {
                int at = 0;
                for (int i = 0; i < pins.size(); i++) if (pins.get(i).key.equals(CLOCK)) at = i + 1;
                pins.add(Math.min(at, pins.size()), new Pin(PEOPLE, 'm'));
            }
            sp.edit().putBoolean("peopleSeeded", true).apply();
            savePins();
        }
        // The Me tile, the time/weather/sun tile and the photos tile, once (Ludwig asked for them)
        if (!sp.getBoolean("meDaySeeded", false)) {
            int at = 0;
            for (int i = 0; i < pins.size(); i++) if (pins.get(i).key.equals(CLOCK)) at = i + 1;
            if (!isPinned(ME)) pins.add(Math.min(at, pins.size()), new Pin(ME, 'm'));
            if (!isPinned(PHOTOS)) pins.add(Math.min(at + 1, pins.size()), new Pin(PHOTOS, 'm'));
            sp.edit().putBoolean("meDaySeeded", true).apply();
            savePins();
        }
        // The Me tile went missing for Ludwig after the 8 Dec update: put it back once
        if (!sp.getBoolean("meSeeded2", false)) {
            if (!isPinned(ME)) {
                int at = 0;
                for (int i = 0; i < pins.size(); i++) if (pins.get(i).key.equals(CLOCK)) at = i + 1;
                pins.add(Math.min(at, pins.size()), new Pin(ME, 'w'));
            }
            sp.edit().putBoolean("meSeeded2", true).apply();
            savePins();
        }
        // The clock tile became the big notification tile (Ludwig, Dec 15: "use it huge"): once,
        // it grows to large and keeps its spot; everything else stays where it is
        if (!sp.getBoolean("clockNotifSeeded", false)) {
            // (it used to grow the tile to large here; Ludwig wants the clock's own size, so no more)
            sp.edit().putBoolean("clockNotifSeeded", true).apply();
        }
        // Ludwig (Dec 15): the notification clock tile stays the clock's own size, and it replaces
        // the separate Me tile (one tile, not two). Undo the large size once; never touches others.
        if (!sp.getBoolean("clockNotifSeeded2", false)) {
            try {
                if (ClockNotif.on(sp) && isPinned(CLOCK)) {
                    for (Pin p : pins) {
                        if (p.key.equals(CLOCK) && p.size == 'l') {
                            p.size = 'f';
                            FreeGrid.anchorNext(CLOCK);
                        }
                    }
                    for (int i = pins.size() - 1; i >= 0; i--) if (pins.get(i).key.equals(ME)) pins.remove(i);
                }
                savePins();
            } catch (Exception e) {
                CrashGuard.record("clock tile upgrade 2", e);
            }
            sp.edit().putBoolean("clockNotifSeeded2", true).apply();
        }
        // The separate time/weather/sun tile (build of 8 Dec) is gone: the clock tile has all of it
        // (Ludwig: two clock tiles, remove the new one)
        for (int i = pins.size() - 1; i >= 0; i--) {
            if (pins.get(i).key.equals("day")) {
                pins.remove(i);
                savePins();
            }
        }
        // Weather now lives inside the clock tile, so the old separate weather tile goes away.
        boolean hadWeather = false;
        for (int i = pins.size() - 1; i >= 0; i--) {
            if (pins.get(i).key.equals(WEATHER)) {
                pins.remove(i);
                hadWeather = true;
            }
        }
        if (hadWeather) {
            if (!isPinned(CLOCK)) pins.add(0, new Pin(CLOCK, 'w'));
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
        pins.add(new Pin(PEOPLE, 'm'));
        final Pin music = new Pin(MUSIC, 'w');
        pins.add(music);
        Set<String> used = new HashSet<>();
        sp.edit().putBoolean("peopleSeeded", true).apply();
        // the phone's own core apps: phone, messages, camera and browser as a 2x2 block of small
        // tiles next to the now playing tile, then gallery, email, maps and the rest
        List<String> core = PhoneDefaults.INSTANCE.corePackages(this);
        for (int k = 0; k < core.size(); k++) {
            for (AppEntry e : apps) {
                if (!e.pkg.equals(core.get(k)) || !used.add(e.key)) continue;
                pins.add(new Pin(e.key, k < 4 ? 's' : k < 6 ? 'm' : 's'));
                break;
            }
            if (k == 1) {
                // the music tile slots in after the first two small tiles so the four line up
                pins.remove(music);
                pins.add(music);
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

    // Strict Windows 10 Mobile unit grid: every tile is a whole number of square cells, so four
    // small tiles are exactly one medium tile, a wide tile is two mediums side by side and a large
    // tile is two wides stacked. Cells are square, so tall phones never stretch a tile.
    int spanW(Pin p) {
        // the wide music card takes the whole row (cover + player), two cells tall
        if (p.key.equals(MUSIC) && p.size == 'w') return cols;
        return TileGrid.INSTANCE.spanW(p.size, cols);
    }

    /** Wide (4x2) and full row (all columns x 2) tiles use the same wide layouts. */
    static boolean isWide(Pin p) {
        return p.size == 'w' || p.size == 'f';
    }

    int spanH(Pin p) {
        return TileGrid.INSTANCE.spanH(p.size);
    }

    boolean valid(Pin p) {
        return p.key.equals(CLOCK) || p.key.equals(MUSIC) || p.key.equals(PEOPLE) || p.key.equals(WeatherTile.KEY)
                || p.key.equals(ArcadeTile.KEY) || DotWidgets.isDotWidget(p.key)
                || p.key.equals(ME) || SportTile.INSTANCE.isTeam(p.key)
                || (WidgetTiles.isWidget(p.key) && WidgetTiles.INSTANCE.exists(this, p.key))
                || p.key.equals(PHOTOS) || p.key.equals(SYSTEM) || byKey.containsKey(p.key)
                || (isFolder(p.key) && !folderApps(p.key).isEmpty());
    }

    void rebuildStart() {
        canvas.removeAllViews();
        tileViews.clear();
        frosted.clear();
        clockTime = clockDate = null;
        clockDay = clockBigDate = clockMonth = null;
        calList = null;
        haPages.clear();
        haBulbs.clear();
        wxTemp = wxCity = wxDesc = wxHiLo = null;
        wxIcon = null;
        musicArtFull = null;
        lives.clear();
        badgeViews.clear();
        musicArt = null;
        musicTile = musicFill = musicBar = null;
        musicGlyph = null;
        musicPanel = null;
        coverSliding = false;
        coverOut = false;
        awaitingSong = false;
        coverDrag = 0;
        handler.removeCallbacks(coverGiveUp);
        if (coverAnim != null) coverAnim.cancel();
        coverSong = null;
        sysBattery = sysBatteryNote = sysVolume = null;
        sysBatteryFill = null;
        musicElapsed = musicTotal = null;
        int W = getResources().getDisplayMetrics().widthPixels;
        gap = TileGrid.INSTANCE.gapPx(density);
        margin = dp(12); // LOCKED (Ludwig): 12dp black border at the sides, never edge to edge
        unit = (W - 2 * margin - (cols - 1) * gap) / cols;

        float textK = TileGrid.INSTANCE.textScale(unit, density);
        for (Pin pin : pins) {
            if (!valid(pin)) continue;
            int haBefore = haPages.size();
            int tw = spanW(pin) * unit + (spanW(pin) - 1) * gap;
            int th = spanH(pin) * unit + (spanH(pin) - 1) * gap + clockExtra(pin);
            View t;
            try {
                t = safeMode ? plainTile(pin) : makeTile(pin, tw, th);
            } catch (Exception e) {
                // one broken tile never stops Start from opening: it shows as a plain tile
                CrashGuard.record("tile " + pin.key, e);
                t = plainTile(pin);
            }
            if ((pin.key.equals(CLOCK) && !ClockNotif.on(sp)) || pin.key.equals(MUSIC) || pin.key.equals(SYSTEM) || haPages.size() > haBefore) {
                // compact info tiles on the smaller 6 and 8 column grids
                TileGrid.INSTANCE.scaleText(t, textK);
            }
            TileShadow.apply(t, wall, glass, tileAlpha); // subtle shadow under each tile
            canvas.addView(t, new FrameLayout.LayoutParams(tw, th, Gravity.TOP | Gravity.START));
            tileViews.put(pin, t);
        }
        layoutTiles(false, null);
        CrashGuard.safe("clock", this::updateClock);
        CrashGuard.safe("agenda", () -> updateAgenda(true));
        CrashGuard.safe("home", this::fillHome);
        CrashGuard.safe("music", this::updateMusic);
        CrashGuard.safe("weather", this::updateWeather);
        CrashGuard.safe("badges", this::updateBadges);
        if (editMode) {
            if (editing != null && !tileViews.containsKey(editing)) editing = null;
            applyEditVisuals();
        }
        refreshDock();
        // optional thin Segoe-style tile text, also for text live tiles add later
        CrashGuard.safe("tile font", () -> {
            TileFont.watch(canvas);
            TileFont.apply(canvas);
        });
        // the nothing style: dot-matrix numbers, dark ink on the light version
        CrashGuard.safe("nothing look", () -> {
            NothingLook.watch(canvas);
            NothingLook.apply(canvas);
        });
    }

    /**
     * Ludwig: only the clock is a bit taller than the other wide tiles (the notification tile stays
     * as it is). Only when it spans the whole row, so everything under it just moves down.
     */
    int clockExtra(Pin pin) {
        return pin.key.equals(CLOCK) && spanW(pin) >= cols ? Math.round(unit * 0.75f) : 0;
    }

    /** Places tiles on the grid in pin order. Tiles sit at translationX/Y so moves can animate. */
    void layoutTiles(boolean animate, View skip) {
        int rows = 0;
        pinRects.clear();
        List<Pin> laid = new ArrayList<>();
        List<int[]> spans = new ArrayList<>();
        for (Pin pin : pins) {
            if (tileViews.get(pin) == null) continue;
            laid.add(pin);
            spans.add(new int[]{spanW(pin), spanH(pin)});
        }
        List<String> keys = new ArrayList<>();
        for (Pin pin : laid) keys.add(pin.key);
        // each tile keeps its own spot, so it can be dropped anywhere (Windows Phone)
        List<int[]> packed = FreeGrid.layout(sp, keys, spans, cols);
        // rows under a taller full-width tile (clock, Me) get pushed down by its extra height
        List<int[]> pushes = new ArrayList<>(); // {first row under it, extra px}
        rowPushes = pushes;
        int extra = 0;
        for (int k = 0; k < laid.size(); k++) {
            int e = clockExtra(laid.get(k));
            if (e > 0) {
                pushes.add(new int[]{packed.get(k)[0] + spanH(laid.get(k)), e});
                extra += e;
            }
        }
        for (int k = 0; k < laid.size(); k++) {
            Pin pin = laid.get(k);
            View v = tileViews.get(pin);
            int cw = spanW(pin), ch = spanH(pin);
            int[] pos = packed.get(k);
            int x = margin + pos[1] * (unit + gap);
            int push = 0;
            for (int[] pu : pushes) if (pos[0] >= pu[0]) push += pu[1];
            int y = gap + pos[0] * (unit + gap) + push;
            pinRects.put(pin, new Rect(x, y, x + cw * unit + (cw - 1) * gap, y + ch * unit + (ch - 1) * gap + clockExtra(pin)));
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
        // scrolling ends with the last row's bottom right at the screen bottom (or the dock)
        canvasBase = gap + rows * (unit + gap) + extra + dockSpace(); // one thin gap above the first row and under the last
        canvas.setMinimumHeight(canvasBase + (editMode ? dp(240) : 0));
    }

    List<int[]> rowPushes = new ArrayList<>();

    /** The grid row whose top is closest to [y] on the canvas. */
    int rowAt(float y) {
        int best = 0;
        float bestD = Float.MAX_VALUE;
        for (int r = 0; r < 400; r++) {
            int push = 0;
            for (int[] pu : rowPushes) if (r >= pu[0]) push += pu[1];
            float d = Math.abs(gap + r * (unit + gap) + push - y);
            if (d < bestD) {
                bestD = d;
                best = r;
            } else if (d > bestD + unit) break;
        }
        return best;
    }

    int[] place(boolean[][] occ, int cw, int ch) {
        // Windows Phone packing: medium and bigger tiles snap to the 2x2 block grid, so four
        // small tiles always fill one medium slot and rows close up without odd holes
        boolean block = cw >= 2 || ch >= 2;
        for (int r = 0; r < occ.length - 4; r++) {
            if (block && r % 2 != 0) continue;
            for (int c = 0; c <= cols - cw; c++) {
                if (block && c % 2 != 0) continue;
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

    /** A tile with only its colour and name, used when its real content fails to build. */
    View plainTile(final Pin pin) {
        FrameLayout t = new FrameLayout(this);
        int c = accent;
        try {
            c = colorFor(pin.key);
        } catch (Exception ignored) {
        }
        if (NothingLook.getEnabled()) t.setBackground(NothingLook.tile(t, dp(20), NothingColors.get(pin.key)));
        else t.setBackgroundColor(c);
        AppEntry e = byKey.get(pin.key);
        TextView name = new TextView(this);
        String title = "";
        try {
            title = titleOf(pin.key);
        } catch (Exception ignored) {
        }
        // say what the tile is, so a live tile that failed is never a mystery blank box
        name.setText(e != null ? e.label : title);
        name.setTextColor(Color.WHITE);
        name.setTextSize(12);
        name.setPadding(dp(8), 0, dp(8), dp(6));
        t.addView(name, new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM | Gravity.START));
        if (e != null) t.setOnClickListener(v -> {
            try {
                Intent i = pm.getLaunchIntentForPackage(e.pkg);
                if (i != null) startActivity(i);
            } catch (Exception ignored) {
            }
        });
        else t.setOnClickListener(v -> {
            try {
                onTileClick(pin);
            } catch (Exception ex) {
                CrashGuard.record("tile tap " + pin.key, ex);
            }
        });
        // a plain tile can still be moved, resized and removed like any other (Ludwig couldn't delete it)
        t.setOnTouchListener((v, ev) -> onTileTouch(pin, v, ev));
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

    View makeTile(final Pin pin, int tw, int th) {
        FrameLayout t = new FrameLayout(this);
        paintTile(t, colorFor(pin.key), pin.key);
        // sliding pages must never draw outside their own tile
        t.setClipChildren(true);
        t.setOutlineProvider(glass || modern || NothingLook.getEnabled() ? rounded() : ViewOutlineProvider.BOUNDS);
        t.setClipToOutline(true);

        if (pin.key.equals(CLOCK) && ClockNotif.on(sp)) {
            // the clock tile is the big notification tile, a weather card when there's nothing
            clockTime = null;
            clockWx = null;
            clockWxIcon = null;
            clockNext = null;
            MeTile.build(this, t, pin.size, tw, th, true);
        } else if (pin.key.equals(CLOCK)) {
            buildClockTile(t, pin, tw, th);
        } else if (pin.key.equals(MUSIC)) {
            buildMusicTile(t, pin, tw, th);
        } else if (pin.key.equals(PHOTOS)) {
            buildPhotosTile(t, pin, tw, th);
        } else if (pin.key.equals(SYSTEM)) {
            buildSystemTile(t, pin, tw, th);
        } else if (pin.key.equals(PEOPLE)) {
            buildPeopleTile(t, pin, tw, th);
        } else if (pin.key.equals(ME)) {
            MeTile.build(this, t, pin.size, tw, th);
        } else if (pin.key.equals(WeatherTile.KEY)) {
            addLive(pin, t, WeatherTile.pages(this, pin.size, tw, th));
        } else if (pin.key.equals(ArcadeTile.KEY)) {
            ArcadeTile.build(this, t, pin.size, tw, th);
        } else if (DotWidgets.isDotWidget(pin.key)) {
            DotWidgets.build(this, t, pin.key, pin.size);
        } else if (SportTile.INSTANCE.isTeam(pin.key)) {
            SportTile.INSTANCE.build(this, t, pin.key, pin.size, tw, th);

        } else if (WidgetTiles.isWidget(pin.key)) {
            View wv = WidgetTiles.INSTANCE.view(this, pin.key, tw, th);
            if (wv != null) t.addView(wv, match());
        } else if (isFolder(pin.key)) {
            buildFolderTile(t, pin, tw, th);
        } else {
            AppEntry e = byKey.get(pin.key);
            int g = pin.size == 's' ? (int) (tw * 0.52f)
                    : pin.size == 'm' ? (int) (tw * 0.38f)
                    : pin.size == 'l' ? (int) (tw * 0.30f) : (int) (th * 0.40f);
            // YouTube (or Morphe...): the newest videos from your subscriptions, not past playback
            boolean yt = e != null && pin.size != 's' && YtSubs.isYouTube(e.pkg, e.label);
            // Immich: a live photo tile, like the gallery's (ImmichTile.kt)
            boolean immich = !yt && e != null && ImmichTile.isImmich(e.pkg, e.label);
            boolean player = !yt && !immich && e != null && isPlayerApp(e.pkg);
            // with no address/token yet it shows a "connect your home" face, not the app's notifications
            boolean home = !player && e != null && HomeAssistant.isApp(e.pkg);
            // medium, wide and large app tiles flip to their newest notification (Windows Phone live tile)
            boolean notifLive = !yt && !immich && !player && !home && e != null && pin.size != 's';
            FrameLayout front = yt || immich || player || home || notifLive ? page() : t;
            addGlyph(front, e, g, Gravity.CENTER, true);
            if (pin.size != 's') {
                TextView lbl = label(e.label, 12);
                lbl.setPadding(dp(8), 0, dp(30), dp(6));
                NothingLook.label(lbl);
                front.addView(lbl, new FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                        Gravity.BOTTOM | Gravity.START));
            }
            if (yt) YtSubs.build(this, t, e.pkg, front, pin.size);
            if (immich) ImmichTile.build(this, t, pin.key, front, pin.size);
            if (player) buildPlayerPages(t, pin, e, front, th);
            if (home) buildHomePages(t, pin, front, th);
            if (notifLive) buildNotifPages(t, pin, e, front, th);
            TextView bdg = new TextView(this);
            bdg.setTextColor(Color.WHITE);
            bdg.setTextSize(pin.size == 's' ? 11 : 14);
            bdg.setTypeface(Typeface.create("sans-serif", Typeface.NORMAL));
            bdg.setIncludeFontPadding(false);
            bdg.setPadding(dp(4), dp(2), dp(pin.size == 's' ? 4 : 8), dp(pin.size == 's' ? 3 : 6));
            bdg.setVisibility(View.GONE);
            NothingLook.badge(bdg); // red dot-matrix count in the nothing style
            // count in the bottom-right corner, the label keeps the bottom-left
            t.addView(bdg, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                    Gravity.BOTTOM | Gravity.END));
            badgeViews.put(pin, bdg);
        }

        t.setOnTouchListener((v, ev) -> onTileTouch(pin, v, ev));
        t.setOnClickListener(v -> {
            // a quick tap: let the tile lean in first (Windows Phone), then open
            long wait = Tilt.INSTANCE.clickDelay(tapTiltAt);
            tapTiltAt = 0;
            if (wait > 0) handler.postDelayed(() -> onTileClick(pin), wait);
            else onTileClick(pin);
        });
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

    TextView text(float size, boolean light) {
        TextView v = new TextView(this);
        v.setTextColor(Color.WHITE);
        v.setTextSize(size);
        v.setSingleLine(true);
        v.setEllipsize(TextUtils.TruncateAt.END);
        v.setIncludeFontPadding(false);
        v.setTypeface(Typeface.create(light ? "sans-serif-light" : "sans-serif", Typeface.NORMAL));
        return v;
    }

    FrameLayout page() {
        return new FrameLayout(this);
    }

    /** Registers a tile whose pages slide up in turn (Windows Phone live tile). */
    void addLive(Pin pin, FrameLayout t, View... pages) {
        int th = t.getLayoutParams() != null ? t.getLayoutParams().height : 0;
        for (int i = 0; i < pages.length; i++) {
            t.addView(pages[i], match());
            if (i > 0) pages[i].setVisibility(View.INVISIBLE);
        }
        if (pages.length < 2) return;
        Live l = new Live();
        l.pin = pin;
        l.tile = t;
        l.pages = pages;
        l.nextAt = firstSlide();
        lives.add(l);
    }

    /** App tile back page: its newest notification slides up, Windows Phone style. */
    void buildNotifPages(FrameLayout t, Pin pin, AppEntry e, FrameLayout front, int th) {
        FrameLayout back = NotifTile.page(this, e.label, density, th, pin.size, e.icon);
        t.addView(front, 0, match());
        t.addView(back, 1, match());
        back.setVisibility(View.INVISIBLE);
        Live l = new Live();
        l.pin = pin;
        l.tile = t;
        l.pages = new View[]{front, back};
        l.notif = e.pkg;
        l.appLabel = e.label;
        l.nextAt = firstSlide();
        lives.add(l);
    }

    /** Notifications came or went: counts update, and a tile with a new message flips soon. */
    void onNotificationsChanged() {
        updateBadges();
        // a new notification: the app's tile hops (every style), plus an accent blink in nothing styles
        if (!editMode) {
            for (Map.Entry<Pin, View> en : tileViews.entrySet()) {
                AppEntry ae = byKey.get(en.getKey().key);
                if (ae != null) AccentPulse.check(ae.pkg, en.getValue());
            }
        }
        long now = SystemClock.uptimeMillis();
        for (Live l : lives) {
            if (l.notif == null) continue;
            // dismissed or read: back to the icon right away
            if (!notifTiles || !NotifStore.hasPreviews(l.notif)) {
                if (l.idx != 0) showPage(l, 0, true);
                continue;
            }
            boolean fresh = NotifTile.isNew(l.pages[1], l.notif);
            if (l.idx == 1) {
                if (!NotifTile.fillFor(l.pages[1], l.notif, notifUnread(l), notifHidden(l.pin), false)) showPage(l, 0, true);
            } else if (fresh) l.nextAt = Math.min(l.nextAt, now + 600 + rnd.nextInt(1800));
        }
    }

    /** Unread count for a notification tile's back page (0 when counts are off). */
    int notifUnread(Live l) {
        return badges ? MediaListener.count(l.notif) : 0;
    }

    /** Per tile "hide message text": the back page shows only how many are waiting. */
    boolean notifHidden(Pin pin) {
        try {
            return sp.getBoolean("notifHide_" + pin.key, false);
        } catch (Exception ex) {
            return false;
        }
    }

    /** The back page carries its own glyph + count, so the tile's count steps aside while it shows. */
    void syncNotifBadge(Live l, boolean animate) {
        TextView b = badgeViews.get(l.pin);
        if (b == null) return;
        float a = l.idx == 0 ? 1f : 0f;
        b.animate().cancel();
        if (animate) b.animate().alpha(a).setDuration(300).start();
        else b.setAlpha(a);
    }

    /** Windows Phone People hub: round contact photos in a mini grid, flipping one by one. */
    void buildPeopleTile(FrameLayout t, Pin pin, int tw, int th) {
        final PeopleTile.GridView grid = new PeopleTile.GridView(this, PeopleTile.INSTANCE.rowsFor(pin.size), density);
        t.addView(grid, match());
        if (pin.size != 's') {
            TextView lbl = label("People", 12);
            lbl.setPadding(dp(8), 0, dp(30), dp(6));
            t.addView(lbl, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM | Gravity.START));
        }
        PeopleTile.INSTANCE.load(this, list -> {
            grid.setPhotos(list);
            return kotlin.Unit.INSTANCE;
        });
    }

    /** Windows 10 Mobile style clock: big thin time over the day, date slides in. */
    void buildClockTile(FrameLayout t, Pin pin, int tw, int th) {
        boolean small = pin.size == 's', wide = isWide(pin);
        FrameLayout front = page();
        clockWx = null;
        clockWxIcon = null;
        clockNext = null;
        if (small) {
            LinearLayout ll = new LinearLayout(this);
            ll.setGravity(Gravity.BOTTOM | Gravity.START);
            ll.setPadding(dp(6), dp(6), dp(10), dp(6));
            clockTime = text(17, true);
            ll.addView(clockTime);
            front.addView(ll, match());
        } else {
            // Windows Phone style (Ludwig's picture): big thin time top left, the full date
            // bottom right, the weather with sunrise and sunset on the right. It stays put, so
            // the time is always there (no flipping to a date page).
            float k = TileGrid.INSTANCE.textScale(unit, density);
            front.addView(ClockFace.view(this, pin.size, tw, th, k), match());
        }
        t.addView(front, match());
    }

    // ------------------------------------------------------------------ Home Assistant live tile

    /** One info page of the Home Assistant tile: a big count, what it counts, and the names. */
    static final class HaPage {
        View page;
        String key;         // which HaFacts fact this face shows
        TextView count, what, names;
    }

    final List<HaPage> haPages = new ArrayList<>();
    final List<HaControls.DeviceIcon> haBulbs = new ArrayList<>(); // tile buttons: glow while a light is on
    HaFacts.Snapshot haState;
    int haCursor;           // next fact to show; survives tile rebuilds so it never restarts on doors
    long haAt;
    boolean haBusy;

    /**
     * The Home Assistant tile flips from its icon through every fact (alerts, doors, lights,
     * inside, outside, locks, people...), using two faces that take turns, then back to the icon.
     */
    void buildHomePages(FrameLayout t, Pin pin, FrameLayout front, int th) {
        View a = haPage(pin, th), b = haPage(pin, th);
        t.addView(front, 0, match());
        t.addView(a, 1, match());
        t.addView(b, 2, match());
        a.setVisibility(View.INVISIBLE);
        b.setVisibility(View.INVISIBLE);
        Live l = new Live();
        l.pin = pin;
        l.tile = t;
        l.home = true;
        l.pages = new View[]{front, a, b};
        l.nextAt = firstSlide();
        lives.add(l);
        // round light button in the corner: opens the home controls card (Ludwig, Dec 16)
        if (pin.size != 's') {
            try {
                // a power button (Ludwig); it lights up in the accent while a light is on
                HaControls.DeviceIcon bulb = new HaControls.DeviceIcon(this, HaControls.Kind.POWER,
                        NothingLook.INSTANCE.accentOr(Color.WHITE));
                bulb.setClickable(true);
                bulb.setContentDescription("home controls");
                bulb.setOnClickListener(v -> openHomeControls());
                bulb.set(haLightsOn(), false);
                FrameLayout.LayoutParams blp = new FrameLayout.LayoutParams(dp(34), dp(34), Gravity.TOP | Gravity.END);
                blp.setMargins(0, dp(6), dp(6), 0);
                t.addView(bulb, blp);
                haBulbs.add(bulb);
            } catch (Exception ignored) {
                // the tile keeps working without its button
            }
        }
    }

    final Runnable haRefresh = () -> {
        haAt = 0;
        haBusy = false;
        updateHome(true);
    };

    boolean haLightsOn() {
        if (haState == null) return false;
        for (HaFacts.Fact f : haState.getFacts()) {
            if (f.getKey().equals("lights") && !f.getCount().equals("0")) return true;
        }
        return false;
    }

    /** Lights, fans and locks with on/off buttons, from the Home Assistant tile's round button. */
    void openHomeControls() {
        openHomeControls(false);
    }

    void openHomeControls(boolean choose) {
        if (!HomeAssistant.configured(this)) {
            askHomeAssistant();
            return;
        }
        final Dialog dlg = newOverlay();
        View card;
        try {
            card = HaControls.INSTANCE.card(this, NothingLook.INSTANCE.accentOr(accent), () -> {
                // the tile reads again a moment after the last tap, once the devices have reported back
                handler.removeCallbacks(haRefresh);
                handler.postDelayed(haRefresh, 1500);
            }, choose);
        } catch (Exception e) {
            Toast.makeText(this, "couldn't open home controls", Toast.LENGTH_SHORT).show();
            return;
        }
        showOverlay(dlg, card);
    }

    FrameLayout haPage(Pin pin, int th) {
        HaFace.Views v = HaFace.INSTANCE.page(this, false, pin.size == 's', isWide(pin));
        HaPage hp = new HaPage();
        hp.page = v.getPage();
        hp.count = v.getCount();
        hp.what = v.getWhat();
        hp.names = v.getNames();
        haPages.add(hp);
        return v.getPage();
    }

    /** Next face of a Home Assistant tile: the next fact, or the icon after a full round. */
    void advanceHome(Live l) {
        if (HaFacts.quiet(haState)) {
            // all quiet at home: the tile rests on its icon
            l.haShown = 0;
            if (l.idx != 0) showPage(l, 0, true);
            return;
        }
        List<HaFacts.Fact> fs = HaFacts.display(haState);
        if (l.idx != 0 && l.haShown >= fs.size()) {
            l.haShown = 0;
            showPage(l, 0, true);
            return;
        }
        int next = l.idx == 1 ? 2 : 1;
        HaFacts.Fact f = fs.get(Math.floorMod(haCursor, fs.size()));
        haCursor = (haCursor + 1) % Math.max(1, fs.size());
        for (HaPage hp : haPages) if (hp.page == l.pages[next]) fillHaPage(hp, f);
        l.haShown++;
        showPage(l, next, true);
    }

    void fillHaPage(HaPage hp, HaFacts.Fact f) {
        hp.key = f.getKey();
        hp.count.setText(f.getCount());
        hp.what.setText(f.getWhat());
        if (hp.names != null) hp.names.setText(f.getNames());
    }

    void updateHome(boolean force) {
        if (haPages.isEmpty() || haBusy) return;
        long now = System.currentTimeMillis();
        if (!force && now - haAt < 30_000) return;
        haAt = now;
        haBusy = true;
        final Context app = getApplicationContext();
        bg.execute(() -> {
            final HaFacts.Snapshot st = HaFacts.fetch(app);
            handler.post(() -> {
                haBusy = false;
                // keep showing the last good reading if the server can't be reached for a moment
                if (st.getError() == null || haState == null || haState.getError() != null) haState = st;
                fillHome();
                boolean lit = haLightsOn();
                for (HaControls.DeviceIcon bulb : haBulbs) bulb.set(lit, true);
            });
        });
    }

    /** Fresh numbers on the faces: each keeps its fact, or gets the first one if it is gone. */
    void fillHome() {
        List<HaFacts.Fact> fs = HaFacts.display(haState);
        for (HaPage hp : haPages) {
            HaFacts.Fact f = fs.get(0);
            for (HaFacts.Fact x : fs) if (x.getKey().equals(hp.key)) f = x;
            fillHaPage(hp, f);
        }
    }

    /** Home Assistant address and long-lived token, stored only on this device. */
    void askHomeAssistant() {
        final Dialog dlg = newOverlay();
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(dp(28), dp(16), dp(28), dp(16));
        col.setClickable(true);
        TextView tt = new TextView(this);
        tt.setText("HOME ASSISTANT");
        tt.setTextColor(DIM_TEXT);
        tt.setTextSize(14);
        col.addView(tt);
        TextView head = new TextView(this);
        head.setText("connect your home");
        head.setTextColor(Color.WHITE);
        head.setTextSize(24);
        head.setTypeface(Typeface.create("sans-serif-light", Typeface.NORMAL));
        head.setPadding(0, dp(4), 0, dp(10));
        col.addView(head);
        final EditText url = new EditText(this);
        url.setInputType(android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_VARIATION_URI);
        url.setText(HomeAssistant.url(this));
        url.setHint("http://homeassistant.local:8123");
        url.setHintTextColor(DIM_TEXT);
        url.setTextColor(Color.WHITE);
        url.setTextSize(17);
        url.setSingleLine(true);
        url.setBackgroundColor(CHROME);
        url.setPadding(dp(12), dp(10), dp(12), dp(10));
        col.addView(url);
        final EditText tok = new EditText(this);
        tok.setInputType(android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD);
        tok.setHint(HomeAssistant.token(this).isEmpty() ? "long-lived access token" : "token saved. paste a new one to replace it");
        tok.setHintTextColor(DIM_TEXT);
        tok.setTextColor(Color.WHITE);
        tok.setTextSize(17);
        tok.setSingleLine(true);
        tok.setBackgroundColor(CHROME);
        tok.setPadding(dp(12), dp(10), dp(12), dp(10));
        tok.setImeOptions(EditorInfo.IME_ACTION_DONE);
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        tlp.topMargin = dp(8);
        col.addView(tok, tlp);
        final Runnable save = () -> {
            InputMethodManager imm = (InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
            if (imm != null) imm.hideSoftInputFromWindow(tok.getWindowToken(), 0);
            dlg.dismiss();
            HomeAssistant.save(this, url.getText().toString(), tok.getText().toString());
            haState = null;
            haAt = 0;
            rebuildStart();
            updateHome(true);
            refreshSettings();
            Toast.makeText(this, HomeAssistant.configured(this) ? "saved. pin the Home Assistant app to see it live"
                    : "add both the address and the token", Toast.LENGTH_LONG).show();
        };
        tok.setOnEditorActionListener((v, id, ev) -> {
            save.run();
            return true;
        });
        TextView btn = new TextView(this);
        btn.setText("save");
        btn.setTextColor(Color.WHITE);
        btn.setTextSize(20);
        btn.setGravity(Gravity.CENTER);
        btn.setBackgroundColor(accent);
        btn.setPadding(0, dp(10), 0, dp(10));
        btn.setOnClickListener(v -> save.run());
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        blp.topMargin = dp(10);
        col.addView(btn, blp);
        TextView hint = new TextView(this);
        hint.setText("make the token in Home Assistant: your profile > security > long-lived access tokens. it stays on this device and never goes in backups.");
        hint.setTextColor(DIM_TEXT);
        hint.setTextSize(13);
        hint.setPadding(0, dp(8), 0, 0);
        col.addView(hint);
        if (HomeAssistant.configured(this)) {
            TextView off = new TextView(this);
            off.setText("disconnect");
            off.setTextColor(Color.WHITE);
            off.setTextSize(16);
            off.setPadding(0, dp(14), 0, 0);
            off.setOnClickListener(v -> {
                dlg.dismiss();
                HomeAssistant.clear(this);
                haState = null;
                rebuildStart();
                refreshSettings();
            });
            col.addView(off);
            TextView pick = new TextView(this);
            pick.setText("choose home devices");
            pick.setTextColor(Color.WHITE);
            pick.setTextSize(16);
            pick.setPadding(0, dp(14), 0, 0);
            pick.setOnClickListener(v -> {
                dlg.dismiss();
                openHomeControls(true);
            });
            col.addView(pick);
        }
        showOverlay(dlg, col);
        url.requestFocus();
        if (dlg.getWindow() != null) {
            dlg.getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE
                    | WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        }
    }

    // ------------------------------------------------------------------ calendar on the clock tile

    LinearLayout calList;   // today's events on the clock tile's calendar page
    int calRows;
    long calAt;

    /** Windows Phone calendar tile look: today's events, title over time and place. */
    FrameLayout calendarPage(boolean wide, int th) {
        FrameLayout w = page();
        w.setTag("calendar");
        calList = new LinearLayout(this);
        calList.setOrientation(LinearLayout.VERTICAL);
        calList.setPadding(dp(12), dp(10), dp(12), dp(10));
        int hdp = (int) (th / getResources().getDisplayMetrics().density);
        calRows = Math.max(1, Math.min(wide ? 4 : 3, (hdp - 34) / (wide ? 44 : 40)));
        w.addView(calList, match());
        return w;
    }

    void updateAgenda(boolean force) {
        if (calList == null) return;
        long now = System.currentTimeMillis();
        if (!force && now - calAt < 60_000) return;
        calAt = now;
        final Context app = getApplicationContext();
        bg.execute(() -> {
            final List<Agenda.Event> evs = Agenda.today(app);
            handler.post(() -> fillAgenda(evs));
        });
    }

    void fillAgenda(List<Agenda.Event> evs) {
        fillClockNext(evs);
        if (calList == null) return;
        calList.removeAllViews();
        Locale lc = Locale.getDefault();
        boolean wide = calRows >= 4 || calList.getWidth() > dp(250);
        TextView head = text(wide ? 13 : 11, false);
        head.setAlpha(0.8f);
        String today = new SimpleDateFormat("EEEE d", lc).format(new Date()).toLowerCase(lc);
        head.setText(evs.isEmpty() ? "today, " + today
                : "today, " + today + "  ·  " + evs.size() + (evs.size() == 1 ? " event" : " events"));
        head.setPadding(0, 0, 0, dp(4));
        calList.addView(head);
        if (evs.isEmpty()) {
            TextView t = text(wide ? 22 : 17, true);
            t.setText("nothing else today");
            calList.addView(t);
            return;
        }
        java.text.DateFormat tf = DateFormat.getTimeFormat(this);
        int shown = 0;
        for (Agenda.Event e : evs) {
            if (shown >= calRows) break;
            TextView t = text(wide ? 18 : 15, false);
            t.setText(e.title);
            TextView sub = text(wide ? 13 : 11, true);
            sub.setAlpha(0.85f);
            String when = e.allDay ? "all day" : tf.format(new Date(e.begin)) + " – " + tf.format(new Date(e.end));
            if (!e.allDay && e.begin <= System.currentTimeMillis()) when = "now · until " + tf.format(new Date(e.end));
            if (e.where != null && !e.where.trim().isEmpty()) when += "  ·  " + e.where.trim();
            sub.setText(when);
            sub.setPadding(0, dp(1), 0, dp(5));
            calList.addView(t);
            calList.addView(sub);
            shown++;
        }
        if (evs.size() > shown) {
            TextView more = text(11, true);
            more.setAlpha(0.7f);
            more.setText("+" + (evs.size() - shown) + " more");
            calList.addView(more);
        }
    }

    void askCalendarOnce() {
        if (Agenda.allowed(this) || sp.getBoolean("askedCal", false) || !isPinned(CLOCK)) return;
        sp.edit().putBoolean("askedCal", true).apply();
        askPermission(Manifest.permission.READ_CALENDAR, REQ_CALENDAR, "calendar");
    }

    /** The Windows 10 Mobile clock tile's weather side: icon, temperature, sky, high/low, city. */
    FrameLayout weatherPage(boolean wide, int th) {
        FrameLayout w = page();
        w.setTag("weather");
        wxIcon = new Icon(this, Icon.CLOUD, 0f);
        int ig = (int) (th * (wide ? 0.40f : 0.32f));
        FrameLayout.LayoutParams ilp = new FrameLayout.LayoutParams(ig, ig, Gravity.TOP | Gravity.START);
        ilp.setMargins(dp(12), dp(12), 0, 0);
        w.addView(wxIcon, ilp);
        wxTemp = text(wide ? 50 : 34, true);
        FrameLayout.LayoutParams tlp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP | Gravity.END);
        tlp.setMargins(0, dp(wide ? 8 : 10), dp(12), 0);
        w.addView(wxTemp, tlp);
        LinearLayout bl = new LinearLayout(this);
        bl.setOrientation(LinearLayout.VERTICAL);
        bl.setPadding(dp(12), 0, dp(10), dp(10));
        wxDesc = text(wide ? 17 : 13, false);
        wxHiLo = text(wide ? 13 : 11, true);
        wxHiLo.setAlpha(0.85f);
        wxCity = text(wide ? 13 : 11, false);
        wxCity.setAlpha(0.85f);
        bl.addView(wxDesc);
        bl.addView(wxHiLo);
        bl.addView(wxCity);
        w.addView(bl, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM));
        return w;
    }

    void buildMusicTile(FrameLayout t, Pin pin, int tw, int th) {
        boolean wide = isWide(pin);
        int artSize = wide ? th : tw;

        FrameLayout tile = t;
        musicTile = tile;
        FrameLayout info = page();
        t = info;
        musicFill = null;
        musicBar = null;
        musicElapsed = null;
        musicTotal = null;
        lastProgress = -1;
        musicArt = new CoverView(this);
        musicArt.setScaleType(ImageView.ScaleType.CENTER_CROP);
        musicWide = wide;
        if (wide) {
            // Wide player = two tiles on the grid: the cover is exactly two columns,
            // then the same black gutter as between app tiles, then the info panel.
            tile.setBackgroundColor(Color.TRANSPARENT);
            paintTile(musicArt, colorFor(pin.key), pin.key);
            if (glass || modern || NothingLook.getEnabled()) { // the cover follows the tile style (Ludwig)
                musicArt.setOutlineProvider(rounded());
                musicArt.setClipToOutline(true);
            }
        }
        t.addView(musicArt, new FrameLayout.LayoutParams(artSize, th, Gravity.START));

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
        musicGlyph = null;
        if (pin.size == 's') {
            t.addView(edgeBar(), new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, dp(3), Gravity.BOTTOM));
            tile.addView(info, match());
            return;
        }
        FrameLayout artPage = page();
        musicArtFull = new ImageView(this);
        musicArtFull.setScaleType(ImageView.ScaleType.CENTER_CROP);
        artPage.addView(musicArtFull, match());

        if (!wide) {
            musicScrim = new View(this);
            musicScrim.setBackground(new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                    new int[]{0x00000000, 0x00000000, 0xC0000000}));
            t.addView(musicScrim, match());
        }

        LinearLayout text = new LinearLayout(this);
        text.setOrientation(LinearLayout.VERTICAL);
        // Windows Phone music tile: song in light type, artist softer, the app's name small
        // bigger song text, without font padding so the card keeps its layout (Ludwig: too small)
        musicSource = label("", wide ? 13 : 12);
        musicSource.setIncludeFontPadding(false);
        musicSource.setAlpha(0.7f);
        musicSource.setTypeface(Typeface.create("sans-serif-light", Typeface.NORMAL));
        musicTitle = label("", wide ? 25 : 18);
        musicTitle.setIncludeFontPadding(false);
        musicTitle.setTypeface(Typeface.create("sans-serif-light", Typeface.NORMAL));
        musicArtist = label("", wide ? 18 : 14);
        musicArtist.setIncludeFontPadding(false);
        musicArtist.setTypeface(Typeface.create("sans-serif-light", Typeface.NORMAL));
        musicArtist.setAlpha(0.8f);

        if (wide) {
            text.setPadding(dp(12), dp(8), dp(12), dp(6));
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
            ctl.setGravity(Gravity.CENTER); // buttons centred under the song (Ludwig)
            // buttons fit the panel on the 6 and 8 column grids (same size as before on 4 columns)
            int panelW = tw - artSize - gap - dp(24);
            int cw = Math.min(dp(44), (int) (panelW / 3.2f)), pw = Math.min(dp(52), (int) (cw * 1.18f));
            int ch = Math.min(dp(40), Math.max(dp(28), (int) (th * 0.3f)));
            // round outline buttons like the Windows Phone music player (Ludwig, Dec 10)
            int rd = Math.min(ch, cw);
            int rgap = Math.max(dp(4), Math.min(dp(12), (panelW - 3 * rd) / 4));
            LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(rd, rd);
            LinearLayout.LayoutParams mlp = new LinearLayout.LayoutParams(rd, rd);
            mlp.setMargins(rgap, 0, rgap, 0);
            LinearLayout.LayoutParams nlp2 = new LinearLayout.LayoutParams(rd, rd);
            ctl.addView(roundControl(Icon.PREV, v -> {
                np.prev(); // the covers cross-fade (only a finger swipe slides them)
            }), plp);
            musicPlay = roundControl(Icon.PLAY, v -> np.playPause());
            musicPlay.setOnLongClickListener(v -> openMusicPage());
            NothingAccent.playButton(musicPlay, sp.getBoolean("roundMusicButtons", true)); // accent in nothing styles
            ctl.addView(musicPlay, mlp);
            ctl.addView(roundControl(Icon.NEXT, v -> {
                np.next();
            }), nlp2);
            musicControls = ctl;
            text.addView(ctl, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            RoundIcon.fitInside(text, ctl); // never cut off on small screens
            paintTile(text, colorFor(pin.key), pin.key);
            musicPanel = text;
            FrameLayout.LayoutParams tlp = new FrameLayout.LayoutParams(
                    tw - artSize - gap, ViewGroup.LayoutParams.MATCH_PARENT, Gravity.END);
            t.addView(text, tlp);
            addMusicGlyph(t, Gravity.TOP | Gravity.END, dp(12));
        } else {
            text.setPadding(dp(8), 0, dp(6), dp(6));
            text.addView(musicTitle);
            text.addView(musicArtist);
            t.addView(text, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                    Gravity.BOTTOM));
            musicPlay = roundControl(Icon.PLAY, v -> np.playPause());
            musicPlay.setOnLongClickListener(v -> openMusicPage());
            NothingAccent.playButton(musicPlay, sp.getBoolean("roundMusicButtons", true)); // accent in nothing styles
            FrameLayout.LayoutParams rlp = new FrameLayout.LayoutParams(dp(34), dp(34), Gravity.TOP | Gravity.END);
            rlp.setMargins(0, dp(6), dp(6), 0);
            t.addView(musicPlay, rlp);
            t.addView(edgeBar(), new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, dp(3), Gravity.BOTTOM));
            addMusicGlyph(t, Gravity.TOP | Gravity.START, dp(9));
        }
        addLive(pin, tile, info, artPage);
    }

    /** Nothing styles only: small glyph dot bars in a corner, on top of the card (layout unchanged). */
    void addMusicGlyph(FrameLayout t, int gravity, int side) {
        if (!NothingLook.getEnabled()) return;
        try {
            GlyphBars g = new GlyphBars(this, 5, 4);
            FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(dp(18), dp(14), gravity);
            lp.setMargins(side, dp(10), side, 0);
            t.addView(g, lp);
            g.setPlaying(lastPlaying);
            musicGlyph = g;
        } catch (Exception ignored) {
            musicGlyph = null;
        }
    }

    // ------------------------------------------------------------------ weather tile

    TextView clockWx, clockNext;
    Icon clockWxIcon;

    /** Weather line on the clock card's front. */
    void fillClockWeather() {
        if (clockWx == null) return;
        if (!weather.hasPlace()) {
            clockWx.setText("set your city");
            clockWxIcon.setType(Icon.PARTLY);
        } else if (!weather.hasReading()) {
            clockWx.setText("--°");
            clockWxIcon.setType(Icon.CLOUD);
        } else {
            clockWx.setText(weather.temp() + "°  " + Weather.describe(weather.code()).toLowerCase(Locale.getDefault()));
            clockWxIcon.setType(Weather.icon(weather.code(), weather.isDay()));
        }
    }

    /** Next event today on the clock card's front. */
    void fillClockNext(List<Agenda.Event> evs) {
        if (clockNext == null) return;
        java.text.DateFormat tf = DateFormat.getTimeFormat(this);
        long now = System.currentTimeMillis();
        Agenda.Event next = null;
        for (Agenda.Event e : evs) {
            if (e.allDay) continue;
            if (e.end > now) {
                next = e;
                break;
            }
        }
        if (next == null && !evs.isEmpty()) next = evs.get(0);
        if (next == null) {
            clockNext.setText("nothing else today");
        } else {
            String when = next.allDay ? "today" : next.begin <= now ? "now" : tf.format(new Date(next.begin));
            clockNext.setText(when + "  " + next.title);
        }
    }

    void updateWeather() {
        fillClockWeather();
        ClockFace.refresh();
        if (wxTemp == null) return;
        String unit = "°";
        if (!weather.hasPlace()) {
            wxTemp.setText("");
            wxIcon.setType(Icon.PARTLY);
            wxDesc.setText("weather");
            wxHiLo.setText("");
            wxCity.setText("tap here to choose your city");
            return;
        }
        if (!weather.hasReading()) {
            wxTemp.setText("--" + unit);
            wxIcon.setType(Icon.CLOUD);
            wxDesc.setText("updating...");
            wxHiLo.setText("");
            wxCity.setText(shortCity());
            return;
        }
        wxTemp.setText(weather.temp() + unit);
        wxIcon.setType(Weather.icon(weather.code(), weather.isDay()));
        wxDesc.setText(Weather.describe(weather.code()));
        wxHiLo.setText(weather.high() + unit + " / " + weather.low() + unit);
        wxCity.setText(shortCity());
    }

    String shortCity() {
        String c = weather.city();
        int i = c.indexOf(',');
        return i > 0 ? c.substring(0, i) : c;
    }

    // ------------------------------------------------------------------ music app tiles

    /** A music app's own tile: icon, then its song (cover, title, artist) slides up while it plays. */
    void buildPlayerPages(FrameLayout t, Pin pin, AppEntry e, FrameLayout front, int h) {
        boolean small = pin.size == 's', wide = isWide(pin);
        FrameLayout song = page();
        ImageView art = new ImageView(this);
        art.setScaleType(ImageView.ScaleType.CENTER_CROP);
        TextView ti = null, ar = null;
        if (wide) {
            // cover on the left, song info on the right (Windows Phone music tile)
            song.addView(art, new FrameLayout.LayoutParams(h, h, Gravity.START));
            LinearLayout col = new LinearLayout(this);
            col.setOrientation(LinearLayout.VERTICAL);
            col.setGravity(Gravity.BOTTOM);
            col.setPadding(h + dp(10), dp(8), dp(10), dp(8));
            ti = text(22, false);
            ar = text(17, true);
            ar.setAlpha(0.85f);
            TextView src = label(e.label, 13);
            src.setAlpha(0.7f);
            col.addView(ti);
            col.addView(ar);
            col.addView(src);
            song.addView(col, match());
        } else {
            song.addView(art, match());
            if (!small) {
                View scrim = new View(this);
                scrim.setBackground(new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                        new int[]{0x00000000, 0x00000000, 0xC8000000}));
                song.addView(scrim, match());
                LinearLayout col = new LinearLayout(this);
                col.setOrientation(LinearLayout.VERTICAL);
                col.setGravity(Gravity.BOTTOM);
                col.setPadding(dp(8), dp(6), dp(8), dp(6));
                ti = text(18, false);
                ar = text(15, true);
                ar.setAlpha(0.85f);
                col.addView(ti);
                col.addView(ar);
                song.addView(col, match());
            }
        }
        // pages go under the badge, so add them first
        t.addView(front, 0, match());
        t.addView(song, 1, match());
        song.setVisibility(View.INVISIBLE);
        Live l = new Live();
        l.pin = pin;
        l.tile = t;
        l.pages = new View[]{front, song};
        l.player = e.pkg;
        l.appLabel = e.label;
        PlayBars eq = new PlayBars(this);
        eq.setVisibility(View.GONE);
        int ew = dp(small ? 14 : 20), eh = dp(small ? 12 : 16);
        FrameLayout.LayoutParams elp = new FrameLayout.LayoutParams(ew, eh,
                small ? Gravity.BOTTOM | Gravity.END : Gravity.TOP | Gravity.END);
        elp.setMargins(0, dp(small ? 0 : 8), dp(small ? 5 : 9), dp(small ? 5 : 0));
        front.addView(eq, elp);
        if (front.getChildCount() > 0 && front.getChildAt(0) instanceof ImageView) eq.setPulse(front.getChildAt(0));
        l.eq = eq;
        l.pArt = art;
        l.pTitle = ti;
        l.pArtist = ar;
        l.nextAt = firstSlide();
        lives.add(l);
        t.post(this::applyPlayerTiles);
    }

    final Map<String, String> savedSong = new HashMap<>();

    /** Keeps the last songs played in each music app, so its tile can show them later. */
    void rememberSong(String pkg, String title, String artist, Bitmap art) {
        if (pkg == null || title == null) return;
        final String id = Integer.toHexString((title + "\t" + artist).hashCode());
        if (id.equals(savedSong.get(pkg))) return;
        if (art != null) savedSong.put(pkg, id); // the cover often arrives a moment after the title
        List<String> hist = new ArrayList<>();
        String old = sp.getString("hist_" + pkg, "");
        for (String line : old.split("\n")) if (!line.isEmpty() && !line.startsWith(id + "\t")) hist.add(line);
        hist.add(0, id + "\t" + title.replace('\t', ' ').replace('\n', ' ') + "\t"
                + (artist == null ? "" : artist.replace('\t', ' ').replace('\n', ' ')));
        while (hist.size() > 12) {
            String gone = hist.remove(hist.size() - 1);
            new File(getFilesDir(), "hist/" + pkg + "_" + gone.split("\t")[0] + ".png").delete();
        }
        sp.edit().putString("hist_" + pkg, TextUtils.join("\n", hist)).apply();
        if (art == null) return;
        final Bitmap a = art;
        bg.execute(() -> {
            try {
                File dir = new File(getFilesDir(), "hist");
                dir.mkdirs();
                int max = 360;
                float sc = Math.min(1f, max / (float) Math.max(a.getWidth(), a.getHeight()));
                Bitmap small = sc < 1f ? Bitmap.createScaledBitmap(a, Math.round(a.getWidth() * sc),
                        Math.round(a.getHeight() * sc), true) : a;
                try (FileOutputStream out = new FileOutputStream(new File(dir, pkg + "_" + id + ".png"))) {
                    small.compress(Bitmap.CompressFormat.PNG, 90, out);
                }
            } catch (Exception ignored) {
            }
        });
    }

    /** Picks a random past song of this app (or a library cover) for its tile's back page. */
    void loadIdleSong(final Live l, final Runnable then) {
        final String[] hist = sp.getString("hist_" + l.player, "").split("\n");
        bg.execute(() -> {
            String title = null, artist = null;
            Bitmap art = null;
            List<String> pick = new ArrayList<>();
            for (String line : hist) if (!line.isEmpty()) pick.add(line);
            if (pick.size() > 1 && l.lastShown != null) pick.remove(l.lastShown);
            // only what was played in this very app, never covers from other apps or the library
            Collections.shuffle(pick, rnd);
            for (String line : pick) {
                String[] f = line.split("\t", -1);
                File file = new File(getFilesDir(), "hist/" + l.player + "_" + f[0] + ".png");
                Bitmap a = file.exists() ? BitmapFactory.decodeFile(file.getPath()) : null;
                if (a != null && NowPlaying.isPlaceholder(a)) {
                    file.delete(); // a placeholder saved by an older version: never show it
                    a = null;
                }
                if (title == null || (art == null && a != null)) {
                    l.lastShown = line;
                    title = f.length > 1 ? f[1] : null;
                    artist = f.length > 2 ? f[2] : null;
                    art = a;
                }
                if (art != null) break;
            }
            if (art == null && title == null) return;
            final String t = title, ar = artist;
            final Bitmap b = art;
            handler.post(() -> {
                if (playerActive(l) || l.idx != 0) return;
                l.pArt.setImageBitmap(b);
                l.pArt.setBackgroundColor(b == null ? 0x33000000 : 0);
                if (l.pTitle != null) l.pTitle.setText(t == null ? l.appLabel : t);
                if (l.pArtist != null) l.pArtist.setText(ar == null ? "" : ar);
                then.run();
            });
        });
    }

    /** True while this music app is the one playing a song we can show. */
    boolean playerActive(Live l) {
        return l.player != null && np != null && np.hasSession()
                && np.title() != null && l.player.equals(np.pkg());
    }

    /** Fills each music app tile with its song, or sends it back to its icon when it stops. */
    void applyPlayerTiles() {
        // any app seen playing music becomes a music tile, even if it isn't on the known list
        String now = np != null && np.hasSession() && np.title() != null ? np.pkg() : null;
        if (now != null && !isPlayerApp(now) && !Browsers.isBrowser(this, now)) {
            Set<String> seen = new HashSet<>(sp.getStringSet("players", Collections.emptySet()));
            seen.add(now);
            sp.edit().putStringSet("players", seen).apply();
            for (Pin pin : pins) {
                AppEntry e = byKey.get(pin.key);
                if (e != null && now.equals(e.pkg)) {
                    handler.post(this::rebuildStart);
                    return;
                }
            }
        }
        for (Live l : lives) {
            if (l.player == null) continue;
            if (playerActive(l)) {
                l.liveSong = true;
                rememberSong(l.player, np.title(), np.artist(), np.art());
                // a song just started: show it right away instead of waiting for the next slide
                // nothing styles: the music card already shows the glyph dots, so the app's tile
                // keeps just its icon (Ludwig: the same dots twice); dots only without the card
                boolean cardDots = musicGlyph != null && NothingLook.getEnabled() && isPinned(MUSIC);
                l.eq.setVisibility(cardDots ? View.GONE : View.VISIBLE);
                l.eq.setPlaying(!cardDots && np.isPlaying() && resumed && page == 0);
                if (isPinned(MUSIC)) {
                    // the now playing tile already shows the cover: this tile just dances instead
                    if (l.idx != 0) showPage(l, 0, true);
                    continue;
                }
                if (l.idx == 0 && !l.shownSong && liveAllowed(l)) {
                    l.shownSong = true;
                    l.nextAt = SystemClock.uptimeMillis() + slideGap();
                    final Live fl = l;
                    handler.post(() -> showPage(fl, 1, true));
                }
                Bitmap art = np.art();
                l.pArt.setImageBitmap(art);
                l.pArt.setBackgroundColor(art == null ? 0x33000000 : 0);
                if (l.pTitle != null) l.pTitle.setText(np.title());
                if (l.pArtist != null) l.pArtist.setText(np.artist() == null ? "" : np.artist());
            } else {
                l.eq.setPlaying(false);
                l.eq.setVisibility(View.GONE);
                l.shownSong = false;
                if (l.liveSong) {
                    l.liveSong = false;
                    if (l.idx != 0) showPage(l, 0, true);
                }
            }
        }
    }

    // ------------------------------------------------------------------ battery & volume tile

    /** Battery level on one side, music volume on the other, flipping like a live tile. */
    void buildSystemTile(FrameLayout t, Pin pin, int tw, int th) {
        boolean small = pin.size == 's';
        FrameLayout bat = page(), vol = page();
        sysBatteryFill = new View(this);
        sysBatteryFill.setBackgroundColor(0x26FFFFFF);
        bat.addView(sysBatteryFill, new FrameLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT,
                Gravity.START));
        LinearLayout bl = new LinearLayout(this);
        bl.setOrientation(LinearLayout.VERTICAL);
        bl.setGravity(Gravity.BOTTOM | Gravity.START);
        bl.setPadding(dp(small ? 6 : 12), dp(6), dp(8), dp(small ? 6 : 10));
        sysBattery = text(small ? 20 : 40, true);
        NothingLook.number(sysBattery); // dot-matrix digits in the nothing styles
        bl.addView(sysBattery);
        if (!small) {
            sysBatteryNote = text(12, false);
            sysBatteryNote.setAlpha(0.85f);
            bl.addView(sysBatteryNote);
        }
        bat.addView(bl, match());

        LinearLayout vl = new LinearLayout(this);
        vl.setOrientation(LinearLayout.VERTICAL);
        vl.setGravity(Gravity.BOTTOM | Gravity.START);
        vl.setPadding(dp(small ? 6 : 12), dp(6), dp(8), dp(small ? 6 : 10));
        sysVolume = text(small ? 20 : 40, true);
        NothingLook.number(sysVolume); // dot-matrix digits in the nothing styles
        vl.addView(sysVolume);
        if (!small) {
            TextView vn = text(12, false);
            vn.setAlpha(0.85f);
            vn.setText("volume");
            vl.addView(vn);
        }
        vol.addView(vl, match());
        addLive(pin, t, bat, vol);
        if (volReceiver == null) {
            volReceiver = new BroadcastReceiver() {
                @Override
                public void onReceive(Context c, Intent i) {
                    updateSystem();
                }
            };
            IntentFilter f = new IntentFilter("android.media.VOLUME_CHANGED_ACTION");
            f.addAction(Intent.ACTION_BATTERY_CHANGED);
            try {
                if (Build.VERSION.SDK_INT >= 33) registerReceiver(volReceiver, f, Context.RECEIVER_EXPORTED);
                else registerReceiver(volReceiver, f);
            } catch (Exception ignored) {
            }
        }
        t.post(this::updateSystem);
    }

    void updateSystem() {
        if (sysBattery == null) return;
        Intent b = registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
        if (b != null) {
            int level = b.getIntExtra(BatteryManager.EXTRA_LEVEL, -1);
            int scale = Math.max(1, b.getIntExtra(BatteryManager.EXTRA_SCALE, 100));
            int pct = level < 0 ? 0 : Math.round(level * 100f / scale);
            int status = b.getIntExtra(BatteryManager.EXTRA_STATUS, -1);
            boolean charging = status == BatteryManager.BATTERY_STATUS_CHARGING
                    || status == BatteryManager.BATTERY_STATUS_FULL;
            sysBattery.setText(pct + "%");
            if (sysBatteryNote != null) {
                sysBatteryNote.setText(status == BatteryManager.BATTERY_STATUS_FULL ? "charged"
                        : charging ? "charging" : "battery");
            }
            View tile = (View) sysBatteryFill.getParent();
            int w = tile == null ? 0 : tile.getWidth();
            ViewGroup.LayoutParams lp = sysBatteryFill.getLayoutParams();
            if (w > 0 && lp.width != w * pct / 100) {
                lp.width = w * pct / 100;
                sysBatteryFill.setLayoutParams(lp);
            }
        }
        android.media.AudioManager am = (android.media.AudioManager) getSystemService(AUDIO_SERVICE);
        if (am != null && sysVolume != null) {
            int max = Math.max(1, am.getStreamMaxVolume(android.media.AudioManager.STREAM_MUSIC));
            int v = am.getStreamVolume(android.media.AudioManager.STREAM_MUSIC);
            // the M21 shows raw steps (0-120 style); keep that number when there are many steps
            sysVolume.setText(max > 30 ? String.valueOf(v) : Math.round(v * 100f / max) + "%");
        }
    }

    // ------------------------------------------------------------------ photos tile

    void buildPhotosTile(FrameLayout t, Pin pin, int tw, int th) {
        FrameLayout a = page(), b = page();
        for (FrameLayout f : new FrameLayout[]{a, b}) {
            ImageView iv = new ImageView(this);
            iv.setScaleType(ImageView.ScaleType.CENTER_CROP);
            iv.setTag("photo");
            f.addView(iv, match());
        }
        Icon ic = new Icon(this, Icon.PHOTO, 0f);
        int g = (int) (Math.min(tw, th) * 0.4f);
        a.addView(ic, new FrameLayout.LayoutParams(g, g, Gravity.CENTER));
        if (pin.size != 's') {
            TextView lbl = label("photos", 12);
            lbl.setPadding(dp(8), 0, dp(6), dp(6));
            b.addView(lbl, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                    Gravity.BOTTOM | Gravity.START));
        }
        t.addView(a, match());
        t.addView(b, match());
        b.setVisibility(View.INVISIBLE);
        Live l = new Live();
        l.pin = pin;
        l.tile = t;
        l.pages = new View[]{a, b};
        l.photos = true;
        l.nextAt = firstSlide();
        lives.add(l);
        t.post(() -> loadPhoto(l, 0, null));
    }

    boolean hasPhotoAccess() {
        String perm = Build.VERSION.SDK_INT >= 33
                ? Manifest.permission.READ_MEDIA_IMAGES : Manifest.permission.READ_EXTERNAL_STORAGE;
        return checkSelfPermission(perm) == PackageManager.PERMISSION_GRANTED;
    }

    /** Loads a random picture for the photos tile off the main thread. */
    void loadPhoto(final Live l, final int pageIdx, final Runnable then) {
        final View pageView = l.pages[pageIdx];
        final ImageView iv = pageView.findViewWithTag("photo");
        final int w = Math.max(256, l.tile.getWidth()), h = Math.max(256, l.tile.getHeight());
        if (iv == null || !hasPhotoAccess()) return;
        bg.execute(() -> {
            Bitmap bmp = null;
            Uri shown = null;
            try {
                if (photoIds == null) {
                    List<Long> ids = new ArrayList<>();
                    String bucket = sp.getString("photoBucket", null);
                    try (Cursor c = getContentResolver().query(MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                            new String[]{MediaStore.Images.Media._ID},
                            bucket == null ? null : MediaStore.Images.Media.BUCKET_ID + "=?",
                            bucket == null ? null : new String[]{bucket},
                            MediaStore.Images.Media.DATE_ADDED + " DESC")) {
                        while (c != null && c.moveToNext() && ids.size() < 400) ids.add(c.getLong(0));
                    }
                    photoIds = ids;
                }
                for (int tries = 0; bmp == null && tries < 5 && !photoIds.isEmpty(); tries++) {
                    long id = photoIds.get(rnd.nextInt(photoIds.size()));
                    Uri u = ContentUris.withAppendedId(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, id);
                    shown = u;
                    try { // one unreadable picture must not stop the slideshow
                        if (Build.VERSION.SDK_INT >= 29) {
                            bmp = getContentResolver().loadThumbnail(u, new Size(w, h), null);
                        } else {
                            BitmapFactory.Options o = new BitmapFactory.Options();
                            o.inSampleSize = 4;
                            try (InputStream in = getContentResolver().openInputStream(u)) {
                                bmp = BitmapFactory.decodeStream(in, null, o);
                            }
                        }
                    } catch (Exception skip) {
                        bmp = null;
                    }
                }
            } catch (Exception ignored) {
            }
            final Bitmap done = bmp;
            final Uri doneUri = shown;
            handler.post(() -> {
                if (done == null) return;
                iv.setImageBitmap(done);
                WpMotion.panPhoto(iv); // Windows Phone photos tile: a slow drift across the picture
                lastPhotoUri = doneUri;
                // the icon only shows until the first picture arrives
                if (pageView instanceof FrameLayout) {
                    FrameLayout f = (FrameLayout) pageView;
                    for (int i = 0; i < f.getChildCount(); i++) {
                        if (f.getChildAt(i) instanceof Icon) f.getChildAt(i).setVisibility(View.GONE);
                    }
                }
                if (then != null) then.run();
            });
        });
    }

    // ------------------------------------------------------------------ live tile motion

    boolean liveAllowed(Live l) {
        return motion && !sp.getBoolean("still_" + l.pin.key, false);
    }

    /** Every few seconds one live tile slides to its next page, taking turns. */
    void advanceLive() {
        if (!resumed || page != 0 || editMode || dragging || lives.isEmpty()) return;
        // hold still while the start screen is being scrolled so scrolling stays smooth
        if (SystemClock.uptimeMillis() - lastScrollAt < 900) return;
        for (int k = 0; k < lives.size(); k++) {
            final Live l = lives.get((liveTurn + k) % lives.size());
            if (!liveAllowed(l) || !l.tile.isShown()) continue;
            if (SystemClock.uptimeMillis() < l.nextAt) continue;
            if (l.player != null && playerActive(l) && isPinned(MUSIC)) {
                if (l.idx != 0) showPage(l, 0, true);
                continue;
            }
            if (l.player != null && !playerActive(l)) {
                // nothing playing in this app: like Windows Phone, it still flips through
                // songs you played in it (or covers from your library), on its own timing
                liveTurn = (liveTurn + k + 1) % lives.size();
                l.nextAt = SystemClock.uptimeMillis() + slideGap() + rnd.nextInt(Math.max(500, slideGap() / 2));
                if (l.idx != 0) showPage(l, 0, true);
                else loadIdleSong(l, () -> showPage(l, 1, true));
                return;
            }
            if (l.notif != null) {
                if (!notifTiles || !NotifStore.hasPreviews(l.notif)) {
                    if (l.idx != 0) showPage(l, 0, true);
                    continue;
                }
                liveTurn = (liveTurn + k + 1) % lives.size();
                l.nextAt = SystemClock.uptimeMillis() + slideGap() + rnd.nextInt(Math.max(500, slideGap() / 2));
                // each flip to the back shows the next of the newest 2-3 messages
                if (l.idx == 0 && !NotifTile.fillFor(l.pages[1], l.notif, notifUnread(l), notifHidden(l.pin), true)) continue;
                showPage(l, l.idx == 0 ? 1 : 0, true);
                return;
            }
            if (l.home) {
                liveTurn = (liveTurn + k + 1) % lives.size();
                l.nextAt = SystemClock.uptimeMillis() + slideGap() + rnd.nextInt(Math.max(500, slideGap() / 6));
                advanceHome(l);
                return;
            }
            boolean music = l.pin.key.equals(MUSIC);
            if (music && !musicIdle) {
                // a song is playing: keep the cover, song info and buttons steady
                if (l.idx != 0) showPage(l, 0, true);
                continue;
            }
            if (music && musicIdle) {
                // nothing playing: the card stays on the last song, steady, no flipping covers
                if (l.idx != 0) showPage(l, 0, false);
                continue;
            }
            liveTurn = (liveTurn + k + 1) % lives.size();
            l.nextAt = SystemClock.uptimeMillis() + slideGap() + rnd.nextInt(Math.max(500, slideGap() / 6));
            final int next = (l.idx + 1) % l.pages.length;
            if (l.photos) loadPhoto(l, next, () -> showPage(l, next, true));
            else if (music && musicIdle && next == 1) loadCover(() -> showPage(l, next, true));
            else showPage(l, next, true);
            return;
        }
    }

    void setSlideSec(int sec) {
        slideSec = Math.max(1, Math.min(3600, sec));
        sp.edit().putInt("slideSec", slideSec).apply();
        long now = SystemClock.uptimeMillis();
        for (Live l : lives) l.nextAt = Math.min(l.nextAt, now + slideGap());
        refreshSettings();
    }

    /** Type any number of seconds between slides. */
    void askCustomSeconds() {
        final Dialog dlg = newOverlay();
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(dp(28), dp(16), dp(28), dp(16));
        col.setClickable(true);
        TextView tt = new TextView(this);
        tt.setText("SLIDE TIME");
        tt.setTextColor(DIM_TEXT);
        tt.setTextSize(14);
        col.addView(tt);
        TextView head = new TextView(this);
        head.setText("seconds between slides");
        head.setTextColor(Color.WHITE);
        head.setTextSize(24);
        head.setTypeface(Typeface.create("sans-serif-light", Typeface.NORMAL));
        head.setPadding(0, dp(4), 0, dp(10));
        col.addView(head);
        final EditText in = new EditText(this);
        in.setInputType(android.text.InputType.TYPE_CLASS_NUMBER);
        in.setText(String.valueOf(slideSec));
        in.setSelectAllOnFocus(true);
        in.setTextColor(Color.WHITE);
        in.setTextSize(22);
        in.setSingleLine(true);
        in.setBackgroundColor(CHROME);
        in.setPadding(dp(12), dp(10), dp(12), dp(10));
        in.setImeOptions(EditorInfo.IME_ACTION_DONE);
        col.addView(in);
        final Runnable save = () -> {
            int v;
            try {
                v = Integer.parseInt(in.getText().toString().trim());
            } catch (NumberFormatException e) {
                Toast.makeText(this, "type a number of seconds", Toast.LENGTH_SHORT).show();
                return;
            }
            InputMethodManager imm = (InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
            if (imm != null) imm.hideSoftInputFromWindow(in.getWindowToken(), 0);
            dlg.dismiss();
            setSlideSec(v);
        };
        in.setOnEditorActionListener((v, id, ev) -> {
            save.run();
            return true;
        });
        TextView btn = new TextView(this);
        btn.setText("save");
        btn.setTextColor(Color.WHITE);
        btn.setTextSize(20);
        btn.setGravity(Gravity.CENTER);
        btn.setBackgroundColor(accent);
        btn.setPadding(0, dp(10), 0, dp(10));
        btn.setOnClickListener(v -> save.run());
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        blp.topMargin = dp(10);
        col.addView(btn, blp);
        TextView hint = new TextView(this);
        hint.setText("from 1 to 3600 seconds");
        hint.setTextColor(DIM_TEXT);
        hint.setTextSize(13);
        hint.setPadding(0, dp(8), 0, 0);
        col.addView(hint);
        showOverlay(dlg, col);
        in.requestFocus();
        if (dlg.getWindow() != null) {
            dlg.getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE
                    | WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        }
    }

    int slideGap() {
        return Math.max(1, slideSec) * 1000;
    }

    /** Spreads the first slides out so tiles never move together. */
    long firstSlide() {
        return SystemClock.uptimeMillis() + slideGap() / 2 + rnd.nextInt(slideGap());
    }

    /** Slides page `next` up into the tile. Always ends in a clean state, even if interrupted. */
    void showPage(final Live l, final int next, boolean animate) {
        if (l.anim != null) l.anim.cancel(); // its end listener snaps the old slide into place
        if (next == l.idx) return;
        final View cur = l.pages[l.idx], nxt = l.pages[next];
        final int h = Math.max(1, l.tile.getHeight());
        l.idx = next;
        if (l.notif != null) syncNotifBadge(l, animate);
        for (View p : l.pages) {
            p.animate().cancel();
            if (p != cur && p != nxt) {
                p.setVisibility(View.INVISIBLE);
                p.setTranslationY(0);
            }
        }
        nxt.setVisibility(View.VISIBLE);
        if (!animate) {
            cur.setVisibility(View.INVISIBLE);
            cur.setTranslationY(0);
            nxt.setTranslationY(0);
            return;
        }
        nxt.setTranslationY(h);
        ValueAnimator a = ValueAnimator.ofFloat(0f, 1f);
        a.setDuration(slideSec <= 3 ? 900 : 1200); // calm, Windows Phone pace
        a.setInterpolator(new DecelerateInterpolator(2.2f));
        a.addUpdateListener(va -> {
            float f = (float) va.getAnimatedValue();
            nxt.setTranslationY(h * (1f - f));
            cur.setTranslationY(-h * f);
        });
        a.addListener(new AnimatorListenerAdapter() {
            @Override
            public void onAnimationEnd(Animator an) {
                if (l.anim == an) l.anim = null;
                if (l.pages[l.idx] != cur) {
                    cur.setVisibility(View.INVISIBLE);
                    cur.setTranslationY(0);
                }
                l.pages[l.idx].setTranslationY(0);
                l.pages[l.idx].setVisibility(View.VISIBLE);
            }
        });
        l.anim = a;
        a.start();
    }

    /** Finishes any slide in progress instantly, leaving every live tile on one whole page. */
    void snapLives() {
        for (Live l : lives) {
            if (l.anim != null) l.anim.cancel();
            for (int i = 0; i < l.pages.length; i++) {
                l.pages[i].setTranslationY(0);
                l.pages[i].setVisibility(i == l.idx ? View.VISIBLE : View.INVISIBLE);
            }
        }
    }

    boolean hasAudioAccess() {
        String perm = Build.VERSION.SDK_INT >= 33
                ? Manifest.permission.READ_MEDIA_AUDIO : Manifest.permission.READ_EXTERNAL_STORAGE;
        return checkSelfPermission(perm) == PackageManager.PERMISSION_GRANTED;
    }

    void askAudio() {
        String perm = Build.VERSION.SDK_INT >= 33
                ? Manifest.permission.READ_MEDIA_AUDIO : Manifest.permission.READ_EXTERNAL_STORAGE;
        askPermission(perm, REQ_AUDIO, "music and audio");
    }

    /**
     * Asks for a permission. Android stops showing the dialog once it was refused,
     * so after that we open Metro's app settings page where it can be allowed.
     */
    void askPermission(String perm, int req, String what) {
        boolean asked = sp.getBoolean("asked_" + perm, false);
        if (asked && !shouldShowRequestPermissionRationale(perm)) {
            Toast.makeText(this, "allow \"" + what + "\" in permissions, then come back", Toast.LENGTH_LONG).show();
            try {
                startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                        Uri.fromParts("package", getPackageName(), null)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            } catch (Exception ignored) {
            }
            return;
        }
        sp.edit().putBoolean("asked_" + perm, true).apply();
        requestPermissions(new String[]{perm}, req);
    }

    void askAudioOnce() {
        if (sp.getBoolean("askedAudio", false)) return;
        sp.edit().putBoolean("askedAudio", true).apply();
        askAudio();
    }

    Bitmap lastArt;      // cover of the last song that played, kept across restarts
    String lastKey;
    boolean lastLoading;

    /** Keeps the playing song and its cover, so the card can show it after the music stops. */
    void rememberLast(Bitmap art, String key) {
        if (art == lastArt && key.equals(lastKey)) return;
        boolean same = key.equals(lastKey);
        lastArt = art;
        lastKey = key;
        sp.edit().putString("lastKey", key).putString("lastTitle", np.title())
                .putString("lastArtist", np.artist() == null ? "" : np.artist()).apply();
        if (same && lastSaved == art) return;
        lastSaved = art;
        final Bitmap a = art;
        bg.execute(() -> {
            try {
                float sc = Math.min(1f, 600f / Math.max(a.getWidth(), a.getHeight()));
                Bitmap small = sc < 1f ? Bitmap.createScaledBitmap(a, Math.round(a.getWidth() * sc),
                        Math.round(a.getHeight() * sc), true) : a;
                try (FileOutputStream out = new FileOutputStream(new File(getFilesDir(), "last_cover.png"))) {
                    small.compress(Bitmap.CompressFormat.PNG, 90, out);
                }
            } catch (Exception ignored) {
            }
        });
    }

    Bitmap lastSaved;

    /** After a restart: reads back the last song's cover. */
    void ensureLastLoaded() {
        if (lastArt != null || lastLoading) return;
        lastLoading = true;
        bg.execute(() -> {
            File f = new File(getFilesDir(), "last_cover.png");
            final Bitmap b = f.exists() ? BitmapFactory.decodeFile(f.getPath()) : null;
            handler.post(() -> {
                if (b != null && lastArt == null) {
                    lastArt = lastSaved = b;
                    lastKey = sp.getString("lastKey", null);
                    if (musicIdle) applyMusic();
                }
            });
        });
    }

    /** A random cover from the songs played in any music app (background thread only). */
    Bitmap randomHistoryCover() {
        File[] files = new File(getFilesDir(), "hist").listFiles();
        if (files == null || files.length == 0) return null;
        for (int tries = 0; tries < 6; tries++) {
            File f = files[rnd.nextInt(files.length)];
            Bitmap b = BitmapFactory.decodeFile(f.getPath());
            if (b == null) continue;
            if (NowPlaying.isPlaceholder(b) || isBlankArt(b)) {
                f.delete();
                continue;
            }
            if (b != coverBmp) return b;
        }
        return null;
    }

    /** An all-black (or nearly) picture: never shown as a cover. */
    static boolean isBlankArt(Bitmap b) {
        if (b == null) return true;
        try {
            Bitmap s = Bitmap.createScaledBitmap(b, 8, 8, true);
            int bright = 0;
            for (int y = 0; y < 8; y++) {
                for (int x = 0; x < 8; x++) {
                    int c = s.getPixel(x, y);
                    if (Math.max(Color.red(c), Math.max(Color.green(c), Color.blue(c))) > 28) bright++;
                }
            }
            return bright < 3;
        } catch (Exception e) {
            return false;
        }
    }

    /** Puts a random album cover from the music library on the music tile while nothing plays. */
    void loadCover(final Runnable then) {
        final ImageView target = musicArtFull;
        if (target == null) return;
        final int w = Math.max(1, target.getWidth()), h = Math.max(1, target.getHeight());
        final boolean lib = hasAudioAccess();
        if (!lib) askAudioOnce();
        bg.execute(() -> {
            Bitmap b = lib && rnd.nextBoolean() ? randomLibraryCover(w, h) : null;
            if (b == null) b = randomHistoryCover();
            if (b == null && lib) b = randomLibraryCover(w, h);
            final Bitmap done = b;
            handler.post(() -> {
                if (done == null || target != musicArtFull || !musicIdle) return;
                target.setImageBitmap(done);
                if (then != null) then.run();
            });
        });
    }

    /** A random album cover from the music on this device (background thread only). */
    Bitmap randomLibraryCover(int w, int h) {
            Bitmap bmp = null;
            try {
                if (albumIds == null) {
                    List<Long> ids = new ArrayList<>();
                    try (Cursor c = getContentResolver().query(MediaStore.Audio.Albums.EXTERNAL_CONTENT_URI,
                            new String[]{MediaStore.Audio.Albums._ID}, null, null, null)) {
                        while (c != null && c.moveToNext() && ids.size() < 2000) ids.add(c.getLong(0));
                    }
                    Collections.shuffle(ids, rnd);
                    albumIds = ids;
                    albumPos = 0;
                }
                for (int tries = 0; bmp == null && tries < 8 && !albumIds.isEmpty(); tries++) {
                    long id = albumIds.get(albumPos++ % albumIds.size());
                    bmp = albumArt(id, w, h);
                }
            } catch (Exception ignored) {
            }
            return bmp;
    }

    Bitmap albumArt(long id, int w, int h) {
        Uri u = ContentUris.withAppendedId(MediaStore.Audio.Albums.EXTERNAL_CONTENT_URI, id);
        try {
            if (Build.VERSION.SDK_INT >= 29) {
                Bitmap b = getContentResolver().loadThumbnail(u, new Size(w, h), null);
                return isBlankArt(b) ? null : b;
            }
            try (Cursor c = getContentResolver().query(u, new String[]{"album_art"}, null, null, null)) {
                if (c != null && c.moveToFirst() && c.getString(0) != null) {
                    BitmapFactory.Options o = new BitmapFactory.Options();
                    o.inSampleSize = 2;
                    Bitmap b = BitmapFactory.decodeFile(c.getString(0), o);
                    return isBlankArt(b) ? null : b;
                }
            }
        } catch (Exception ignored) {
        }
        return null;
    }

    /** Puts live tiles back on their first page (used when motion is switched off). */
    void resetLives() {
        for (Live l : lives) showPage(l, 0, false);
    }

    // ------------------------------------------------------------------ badges

    void updateBadges() {
        for (Map.Entry<Pin, TextView> en : badgeViews.entrySet()) {
            AppEntry e = byKey.get(en.getKey().key);
            int n = (badges && e != null) ? MediaListener.count(e.pkg) : 0;
            TextView v = en.getValue();
            if (n > 0) {
                v.setText(n > 99 ? "99+" : String.valueOf(n));
                if (v.getVisibility() != View.VISIBLE) {
                    v.setVisibility(View.VISIBLE);
                    v.setScaleX(0.4f);
                    v.setScaleY(0.4f);
                    v.animate().scaleX(1f).scaleY(1f).setDuration(220)
                            .setInterpolator(new OvershootInterpolator(2f)).start();
                }
            } else {
                v.setVisibility(View.GONE);
            }
        }
    }

    /** Thin progress strip along a tile's bottom edge. */
    View edgeBar() {
        FrameLayout bar = new FrameLayout(this);
        bar.setBackgroundColor(0x33FFFFFF);
        musicFill = new View(this);
        musicFill.setBackgroundColor(NothingLook.accentOr(Color.WHITE)); // the played part: accent in nothing styles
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
        musicFill.setBackgroundColor(NothingLook.accentOr(Color.WHITE)); // the played part: accent in nothing styles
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
        setIfChanged(musicElapsed, fmt(p));
        setIfChanged(musicTotal, fmt(d));
    }

    static void setIfChanged(TextView v, String s) {
        if (v != null && !s.contentEquals(v.getText())) v.setText(s);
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

    /** A music control drawn as a Windows Phone round outline button. */
    Icon roundControl(int type, View.OnClickListener l) {
        if (!sp.getBoolean("roundMusicButtons", true)) return control(type, l); // classic look (setting)
        Icon i = new Icon(this, type, RoundIcon.PAD);
        RoundIcon.ring(i);
        i.setOnClickListener(v -> {
            if (editMode) return;
            l.onClick(v);
            handler.postDelayed(this::updateMusic, 250);
        });
        return i;
    }

    /** Long press on the music card's play button: the Windows Phone now playing page. */
    boolean openMusicPage() {
        if (editMode) return false;
        MusicPage.show(this);
        return true;
    }

    void updateMusic() {
        MusicPage.refresh();
        applyPlayerTiles();
        if (musicArt == null) return;
        applyMusic();
    }

    /** Puts every tile back to its resting state (no half-finished animation left behind). */
    void settleTiles() {
        snapLives();
        for (View v : tileViews.values()) {
            v.animate().cancel();
            v.setRotationX(0f);
            v.setRotationY(0f);
            v.setAlpha(editMode ? v.getAlpha() : 1f);
            if (!editMode) {
                v.setScaleX(1f);
                v.setScaleY(1f);
                WpMotion.rest(v); // centred pivot and no picture layer left from a cut-off turn
            }
        }
    }

    void applyMusic() {
        if (musicArt == null) return;
        boolean access = np.hasAccess();
        Bitmap art = access ? np.art() : null;
        if (isPlaceholderArt(art) || (art != null && isBlankArt(art))) art = null; // never a blank cover
        boolean wasIdle = musicIdle;
        musicIdle = !np.hasSession() || np.title() == null;
        // The card always keeps the last song that played, with its cover, instead of an empty square
        if (!musicIdle) {
            String key = np.title() + "\t" + np.artist();
            if (art != null) rememberLast(art, key);
            else if (key.equals(lastKey) && lastArt != null) art = lastArt;
            else if (coverBmp != null) art = coverBmp; // cover not here yet: keep the one showing
            setCover(art, key);
        } else {
            ensureLastLoaded();
            if (lastArt != null) art = lastArt;
            setCover(art != null ? art : coverBmp, lastKey != null ? lastKey : coverSong);
        }
        updateSongAccent(musicIdle ? null : art);
        if (musicArtFull != null) {
            if (!musicIdle) {
                CoverFade.swap(musicArtFull, art);
            } else if (!wasIdle) {
                // music stopped: back to the info side, the last song stays on the card
                musicArtFull.setImageBitmap(lastArt);
                for (Live l : lives) if (l.pin.key.equals(MUSIC)) showPage(l, 0, false);
            }
        }
        if (musicIdle != wasIdle && !musicIdle) {
            for (Live l : lives) if (l.pin.key.equals(MUSIC)) showPage(l, 0, true);
        }
        // while a song plays without its cover yet (song change), the square stays plain
        musicNote.setVisibility(musicIdle && musicArt.getDrawable() == null ? View.VISIBLE : View.GONE);
        if (musicScrim != null) musicScrim.setVisibility(art == null ? View.GONE : View.VISIBLE);
        // only a player with a real song counts as the last player (an empty session never does)
        if (!musicIdle && np.pkg() != null) sp.edit().putString("lastPlayer", np.pkg()).apply();
        if (musicTitle == null) {
            updateProgress(true);
            return;
        }

        String title, artist, source;
        if (!np.hasSession() || np.title() == null) {
            String lt = sp.getString("lastTitle", null);
            title = lt != null ? lt : "music";
            artist = lt != null ? sp.getString("lastArtist", "")
                    : access ? "nothing playing" : "tap for track info setup";
            source = appName(sp.getString("lastPlayer", null));
        } else {
            title = np.title();
            artist = np.artist() == null ? "" : np.artist();
            source = appName(np.pkg());
        }
        musicTitle.setText(title);
        musicArtist.setText(artist);
        TextFit.oneLine(musicTitle); // the whole song name: shrinks, then scrolls slowly (Ludwig)
        TextFit.oneLine(musicArtist);
        if (musicSource != null) musicSource.setText(source.toLowerCase(Locale.getDefault()));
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
        if (musicGlyph != null) musicGlyph.setPlaying(playing);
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
        openPlayer(null);
    }

    void openPlayer(View from) {
        // an empty session (no song) doesn't count: open the app of the song the card shows
        String pkg = np.title() != null ? np.pkg() : null;
        if (pkg == null) pkg = sp.getString("lastPlayer", null);
        if (pkg == null) pkg = np.pkg();
        Intent i = pkg == null ? null : pm.getLaunchIntentForPackage(pkg);
        if (i == null) {
            for (AppEntry e : apps) {
                if (isPlayerApp(e.pkg)) {
                    launch(e, from);
                    return;
                }
            }
            Toast.makeText(this, "play something and it shows up here", Toast.LENGTH_SHORT).show();
            return;
        }
        startFrom(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), from, null);
    }

    static final String ADB_FIX =
            "adb shell appops set com.ludwig.metrostart ACCESS_RESTRICTED_SETTINGS allow";

    /** Explains the one-time unlock Android 13+ needs for apps installed from a file. */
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
                + "To show songs from every player (Spotify, Deezer...), Android needs "
                + "notification access. Turn it on below. If Android says it's a restricted "
                + "setting, open Fenêtres in Settings > Apps, tap the menu and \"Allow restricted "
                + "settings\", or unlock it once from a computer:\n\n"
                + "1. On the phone: Settings > About phone, tap Build number 7 times, then turn on "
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

    /** Start comes into view: the tiles swing in, Windows Phone turnstile. */
    void animateTilesIn() {
        tilesBackIn();
    }

    void updateClock() {
        ClockFace.refresh();
        boolean h24 = DateFormat.is24HourFormat(this);
        Date now = new Date();
        if (clockTime != null) clockTime.setText(new SimpleDateFormat(h24 ? "HH:mm" : "h:mm", Locale.getDefault()).format(now));
        Locale lc = Locale.getDefault();
        String day = new SimpleDateFormat("EEEE", lc).format(now).toLowerCase(lc);
        if (clockDay != null && String.valueOf(clockDay.getTag()).startsWith("full")) {
            // "Friday, November 21, 2025" on wide tiles, in the phone's own language
            clockDay.setText("full".equals(clockDay.getTag())
                    ? java.text.DateFormat.getDateInstance(java.text.DateFormat.FULL, lc).format(now)
                    : new SimpleDateFormat("EEE d MMM", lc).format(now));
        } else if (clockDay != null) {
            String d = "stacked".equals(clockDay.getTag())
                    ? (day + "\n" + new SimpleDateFormat("d MMMM", lc).format(now).toLowerCase(lc))
                    : new SimpleDateFormat(clockBigDate != null && clockBigDate.getTextSize() > dp(50)
                    ? "EEEE d MMMM" : "EEE d MMM", lc).format(now).toLowerCase(lc);
            clockDay.setText(d);
        }
        if (clockBigDate != null) clockBigDate.setText(new SimpleDateFormat("d", lc).format(now));
        if (clockDate != null) clockDate.setText(day);
        if (clockMonth != null) {
            clockMonth.setText(new SimpleDateFormat("MMMM yyyy", lc).format(now).toLowerCase(lc));
        }
        if (resumed && weather.stale()) weather.refresh(false, this::updateWeather);
        if (resumed) {
            updateAgenda(false);
            updateHome(false);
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
                        FreeGrid.beginDrag();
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

        // Me tile: swipe sideways through your notifications (tableau launcher style)
        if ((pin.key.equals(ME) || (pin.key.equals(CLOCK) && ClockNotif.on(sp))) && MeTile.touch(this, v, ev)) return true;

        // Music tile: swipe the cover sideways to skip songs. The cover stays still under the finger,
        // then the song change plays the same slide as the buttons. No tilt, no bounce, no paging.
        if (pin.key.equals(MUSIC) && (a != MotionEvent.ACTION_DOWN ? musicSwipe : onCover(ev))) {
            float sdx = ev.getRawX() - downRawX, sdy = ev.getRawY() - downRawY;
            if (a == MotionEvent.ACTION_DOWN) {
                musicSwipe = true;
                coverDrag = 0;
                handler.removeCallbacks(pendingTilt);
                v.getParent().requestDisallowInterceptTouchEvent(true);
                if (coverVt != null) coverVt.recycle();
                coverVt = VelocityTracker.obtain();
                coverVt.addMovement(ev);
                return false; // a tap still opens the player
            }
            if (coverVt != null) coverVt.addMovement(ev);
            if (a == MotionEvent.ACTION_MOVE) {
                if (coverDrag == 0) {
                    if (Math.abs(sdy) > slop && Math.abs(sdy) > Math.abs(sdx)) {
                        // a scroll: hand the gesture back to the page
                        musicSwipe = false;
                        v.getParent().requestDisallowInterceptTouchEvent(false);
                        return false;
                    }
                    if (Math.abs(sdx) > slop) {
                        coverDrag = 1;
                        v.cancelLongPress();
                        v.setPressed(false);
                    }
                }
                if (coverDrag == 1) return true;
                return false;
            }
            if (a == MotionEvent.ACTION_UP || a == MotionEvent.ACTION_CANCEL) {
                musicSwipe = false;
                v.getParent().requestDisallowInterceptTouchEvent(false);
                float vx = 0;
                if (coverVt != null) {
                    coverVt.computeCurrentVelocity(1000);
                    vx = coverVt.getXVelocity();
                    coverVt.recycle();
                    coverVt = null;
                }
                if (coverDrag != 1) return false;
                coverDrag = 0;
                v.setPressed(false);
                boolean fling = Math.abs(vx) > dp(400) && Math.signum(vx) == Math.signum(sdx);
                if (a == MotionEvent.ACTION_UP && (Math.abs(sdx) > dp(56) || (fling && Math.abs(sdx) > slop))) {
                    v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
                    // same as the buttons: the player changes song, then the cover slide plays
                    coverDir = sdx < 0 ? 1 : -1;
                    coverUserAt = SystemClock.uptimeMillis();
                    if (sdx < 0) np.next(); else np.prev();
                }
                return true;
            }
            return false;
        }

        // Normal mode: Windows Phone tilt on press
        switch (a) {
            case MotionEvent.ACTION_DOWN: {
                // Wait a moment before tilting: if the finger starts scrolling instead,
                // the tile never moves, so scrolls start without a hitch.
                final float nx = (ev.getX() / Math.max(1, v.getWidth()) - 0.5f) * 2f;
                final float ny = (ev.getY() / Math.max(1, v.getHeight()) - 0.5f) * 2f;
                handler.removeCallbacks(pendingTilt);
                final float tx = ev.getX(), ty = ev.getY();
                tiltShown = false;
                tiltMoved = false;
                tiltX = tx;
                tiltY = ty;
                pendingTilt = () -> {
                    tiltShown = true;
                    Tilt.INSTANCE.press(v, tx, ty, density);
                };
                handler.postDelayed(pendingTilt, 40);
                break;
            }
            case MotionEvent.ACTION_MOVE:
                if (Math.abs(ev.getRawX() - downRawX) > slop || Math.abs(ev.getRawY() - downRawY) > slop) {
                    handler.removeCallbacks(pendingTilt);
                    tiltMoved = true;
                }
                break;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                handler.removeCallbacks(pendingTilt);
                if (!editMode) {
                    final Runnable release = () -> v.animate().rotationY(0f).rotationX(0f).scaleX(1f).scaleY(1f)
                            .setDuration(220).setInterpolator(new android.view.animation.OvershootInterpolator(2.2f)).start();
                    if (a == MotionEvent.ACTION_UP && !tiltShown && !tiltMoved) {
                        // a quick tap still tilts, Windows Phone style: lean in, then spring back
                        Tilt.INSTANCE.press(v, tiltX, tiltY, density);
                        tapTiltAt = android.os.SystemClock.uptimeMillis();
                        handler.postDelayed(release, Tilt.TAP_HOLD_MS);
                    } else {
                        release.run();
                    }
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

        Pin pin = editing;
        if (pin == null) return;
        // the spot under the tile's top-left corner, Windows Phone style: drop it anywhere
        List<String> keys = new ArrayList<>();
        List<int[]> spans = new ArrayList<>();
        for (Pin p : pins) {
            if (tileViews.get(p) == null) continue;
            keys.add(p.key);
            spans.add(new int[]{spanW(p), spanH(p)});
        }
        int col = Math.round((v.getTranslationX() - margin) / (float) (unit + gap));
        int row = rowAt(v.getTranslationY());
        if (FreeGrid.dragTo(keys, spans, cols, pin.key, row, col)) layoutTiles(true, v);
    }

    void endDrag() {
        dragging = false;
        handler.removeCallbacks(autoScroll);
        swapGuard = null;
        FreeGrid.endDrag();
        // keep the pin order the same as the spots, top to bottom
        Collections.sort(pins, (a, b2) -> Integer.compare(FreeGrid.rank(a.key), FreeGrid.rank(b2.key)));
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
        if (isFolder(pin.key)) {
            openFolder(pin);
            return;
        }
        View tile = tileViews.get(pin);
        if (pin.key.equals(ArcadeTile.KEY)) {
            CrashGuard.safe("arcade", () -> ArcadeTile.tap(this, tile));
            return;
        }
        if (DotWidgets.isDotWidget(pin.key)) {
            CrashGuard.safe("dot widget", () -> DotWidgets.tap(this, pin.key));
            return;
        }
        if (pin.key.equals(WeatherTile.KEY)) {
            WeatherTile.tap(this, tile);
            return;
        }
        if (pin.key.equals(CLOCK) && ClockNotif.on(sp) && NotifStore.INSTANCE.getCall() != null) {
            MeTile.tap(this, tile); // on a call: back to the call
            return;
        }
        // otherwise the clock tile taps like it always did (Ludwig): the clock app, or the
        // forecast when the weather part was tapped
        if (pin.key.equals(CLOCK) && !weather.hasPlace()) {
            showCityPicker(); // the clock shows the weather: pick the city first
            return;
        }
        if (pin.key.equals(CLOCK)) {
            for (Live l : lives) {
                if (l.pin == pin && "weather".equals(l.pages[l.idx].getTag())) {
                    showCityPicker();
                    return;
                }
                if (l.pin == pin && "calendar".equals(l.pages[l.idx].getTag())) {
                    // calendar page showing: open today in the calendar app
                    Uri day = CalendarContract.CONTENT_URI.buildUpon().appendPath("time")
                            .appendPath(String.valueOf(System.currentTimeMillis())).build();
                    if (startFrom(new Intent(Intent.ACTION_VIEW, day)
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), tile, null)) return;
                }
            }
            if (ClockFace.dateTapped()) {
                // tap the date: Google Calendar (Ludwig)
                Intent cal = CalendarApp.launchIntent(this);
                launchGlyph = glyphFor(cal.getComponent() != null ? cal.getComponent().getPackageName() : cal.getPackage(), tile);
                boolean ok = startFrom(cal, tile, null);
                launchGlyph = null;
                if (ok) return;
            }
            if (ClockFace.weatherTapped()) {
                // tap the weather: Samsung Weather, same as the weather tile (Ludwig); forecast page only if no weather app
                WeatherTile.tap(this, tile);
                return;
            }
            // open the clock app exactly like its app tile: never through the alarms intent,
            // which goes through the clock's own screen that slides in sideways
            AppEntry clockApp = null;
            for (String cp : ClockApp.INSTANCE.candidates(this)) {
                for (AppEntry ae : apps) {
                    if (cp.equals(ae.pkg)) {
                        clockApp = ae;
                        break;
                    }
                }
                if (clockApp != null) break;
            }
            if (clockApp != null) {
                launchGlyph = glyphFor(clockApp.pkg, tile);
                launch(clockApp, tile);
                launchGlyph = null;
                return;
            }
            launchGlyph = Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888);
            startFrom(new Intent(AlarmClock.ACTION_SHOW_ALARMS)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), tile, null);
            launchGlyph = null;
        } else if (pin.key.equals(MUSIC)) {
            if (!np.hasAccess() && !np.hasSession()) showMusicSetup();
            else openPlayer(tile); // tap opens the playing app, as always (Ludwig)
        } else if (pin.key.equals(ME)) {
            MeTile.tap(this, tile);
        } else if (SportTile.INSTANCE.isTeam(pin.key)) {
            SportTile.INSTANCE.tap(this, tile); // the match card, or the sports page

        } else if (pin.key.equals(PEOPLE)) {
            if (!PeopleTile.INSTANCE.allowed(this)) {
                askPermission(Manifest.permission.READ_CONTACTS, REQ_CONTACTS, "contacts");
                return;
            }
            Intent ppl = Intent.makeMainSelectorActivity(Intent.ACTION_MAIN, Intent.CATEGORY_APP_CONTACTS)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            if (!startFrom(ppl, tile, null)) {
                startFrom(new Intent(Intent.ACTION_VIEW, android.provider.ContactsContract.Contacts.CONTENT_URI)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), tile, "no contacts app found");
            }
        } else if (pin.key.equals(SYSTEM)) {
            android.media.AudioManager am = (android.media.AudioManager) getSystemService(AUDIO_SERVICE);
            if (am != null) am.adjustStreamVolume(android.media.AudioManager.STREAM_MUSIC,
                    android.media.AudioManager.ADJUST_SAME, android.media.AudioManager.FLAG_SHOW_UI);
        } else if (pin.key.equals(PHOTOS)) {
            if (!hasPhotoAccess()) {
                askPhotos();
                return;
            }
            Intent g = Intent.makeMainSelectorActivity(Intent.ACTION_MAIN, Intent.CATEGORY_APP_GALLERY)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            if (startFrom(g, tile, null)) return;
            // no gallery app: open the picture on the tile in any viewer
            if (lastPhotoUri != null && startFrom(new Intent(Intent.ACTION_VIEW)
                    .setDataAndType(lastPhotoUri, "image/*")
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_GRANT_READ_URI_PERMISSION), tile, null)) {
                return;
            }
            Toast.makeText(this, "no app to show pictures is installed", Toast.LENGTH_SHORT).show();
        } else {
            // tap opens the app itself (Ludwig); the video on the tile is in the tile menu
            launch(byKey.get(pin.key), tile);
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
                // Windows Phone: the other tiles step back a little but keep their own colours (not grey)
                v.animate().rotationX(0).rotationY(0).scaleX(0.94f).scaleY(0.94f).alpha(0.88f)
                        .setDuration(150).start();
            }
        }
        showPalette();
        refreshDock();
    }

    /** The bottom panel is gone: tile options open from the colour button on the tile itself. */
    void showPalette() {
        hidePalette();
    }

    /** Colour, size and motion for one tile, from the little colour button on the tile. */
    void tileOptions(final Pin pin) {
        List<String> labels = new ArrayList<>();
        List<Runnable> acts = new ArrayList<>();
        // the app's own Android shortcuts first (new message, new tab...)
        final AppEntry sc = byKey.get(pin.key);
        final View ytTile = tileViews.get(pin);
        if (YtSubs.hasVideo(ytTile)) {
            labels.add("play this video");
            acts.add(() -> {
                exitEdit();
                YtSubs.tap(this, ytTile);
            });
        }
        if (sc != null) {
            for (final android.content.pm.ShortcutInfo si : AppShortcuts.INSTANCE.list(this, sc.pkg)) {
                labels.add(AppShortcuts.INSTANCE.label(si));
                acts.add(() -> {
                    exitEdit();
                    View tv = tileViews.get(pin);
                    Rect bounds = null;
                    if (tv != null) {
                        int[] loc = new int[2];
                        tv.getLocationOnScreen(loc);
                        bounds = new Rect(loc[0], loc[1], loc[0] + tv.getWidth(), loc[1] + tv.getHeight());
                    }
                    AppShortcuts.INSTANCE.start(this, si, bounds);
                });
            }
        }
        labels.add("change colour...");
        acts.add(() -> pickTileColor(pin.key, titleOf(pin.key).toLowerCase(Locale.getDefault()), c -> setTileColor(pin, c)));
        char[] codes = {'s', 'm', 'w', 'l', 'f'};
        String[] names = {"small", "medium", "wide", "large", "full row"};
        int sel = -1;
        for (int i = 0; i < codes.length; i++) {
            if (codes[i] == 'l' && !canBeLarge(pin)) continue;
            final char code = codes[i];
            if (pin.size == code) sel = labels.size();
            labels.add(names[i]);
            acts.add(() -> {
                if (pin.size == code) return;
                pin.size = code;
                FreeGrid.anchorNext(pin.key);
                savePins();
                rebuildStart();
            });
        }
        boolean live = false;
        for (Live l : lives) if (l.pin == pin) live = true;
        if (live) {
            final boolean still = sp.getBoolean("still_" + pin.key, false);
            labels.add(still ? "turn motion on" : "turn motion off");
            acts.add(() -> {
                sp.edit().putBoolean("still_" + pin.key, !still).apply();
                for (Live l : lives) if (l.pin == pin) showPage(l, 0, false);
            });
        }
        Live notifLive = null;
        for (Live l : lives) if (l.pin == pin && l.notif != null) notifLive = l;
        if (notifLive != null) {
            final Live nl = notifLive;
            final boolean hide = notifHidden(pin);
            labels.add(hide ? "show message text" : "hide message text (show count only)");
            acts.add(() -> {
                sp.edit().putBoolean("notifHide_" + pin.key, !hide).apply();
                if (nl.idx == 1) NotifTile.fillFor(nl.pages[1], nl.notif, notifUnread(nl), !hide, false);
            });
        }
        final AppEntry appE = byKey.get(pin.key);
        if (appE != null) {
            labels.add("edit icon...");
            acts.add(() -> IconPicker.INSTANCE.open(this, pin.key, appE.cn,
                    appE.label.toLowerCase(Locale.getDefault()), () -> {
                        glyphCache.clear();
                        rebuildStart();
                        rebuildAll(); // the app list shows the same icon
                    }));
        }
        if (byKey.containsKey(pin.key)) {
            labels.add("add to folder...");
            acts.add(() -> addToFolderMenu(pin));
        }
        if (isFolder(pin.key)) {
            labels.add("rename folder");
            acts.add(() -> renameFolder(pin.key));
            labels.add("unpack folder");
            acts.add(() -> unpackFolder(pin));
        }
        if (appE != null) {
            // Ludwig: hold a tile to get to Android's app info page
            labels.add("app info");
            acts.add(() -> {
                exitEdit();
                try {
                    startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                            Uri.parse("package:" + appE.pkg)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
                } catch (Exception ignored) {
                }
            });
        }
        labels.add("unpin");
        acts.add(() -> {
            if (WidgetTiles.isWidget(pin.key)) WidgetTiles.INSTANCE.remove(this, pin.key);
            pins.remove(pin);
            editing = null;
            savePins();
            rebuildStart();
        });
        showMenu(titleOf(pin.key).toLowerCase(Locale.getDefault()), labels, acts, sel);
    }

    // ------------------------------------------------------------------ folders (Windows Phone 8.1)

    static boolean isFolder(String key) {
        return key.startsWith("folder:");
    }

    List<String> folderApps(String key) {
        List<String> out = new ArrayList<>();
        for (String k : sp.getString("fapps_" + key, "").split("\n")) {
            if (!k.isEmpty() && byKey.containsKey(k)) out.add(k);
        }
        return out;
    }

    void setFolderApps(String key, List<String> keys) {
        sp.edit().putString("fapps_" + key, TextUtils.join("\n", keys)).apply();
    }

    String folderName(String key) {
        return sp.getString("fname_" + key, "folder");
    }

    /** Small app icons in a grid, like a Windows Phone folder tile, with its name. */
    void buildFolderTile(FrameLayout t, Pin pin, int tw, int th) {
        List<String> keys = folderApps(pin.key);
        boolean small = pin.size == 's';
        int colsN = isWide(pin) || pin.size == 'l' ? 4 : 2, rowsN = pin.size == 'l' ? 4 : 2;
        int pad = dp(small ? 5 : 10);
        int bottom = small ? pad : dp(26);
        int cell = Math.min((tw - 2 * pad) / colsN, (th - pad - bottom) / rowsN);
        int g = (int) (cell * 0.72f);
        for (int i = 0; i < Math.min(keys.size(), colsN * rowsN); i++) {
            AppEntry e = byKey.get(keys.get(i));
            FrameLayout c = new FrameLayout(this);
            FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(cell, cell, Gravity.TOP | Gravity.START);
            lp.leftMargin = pad + (i % colsN) * cell;
            lp.topMargin = pad + (i / colsN) * cell;
            t.addView(c, lp);
            addGlyph(c, e, g, Gravity.CENTER, true);
        }
        if (!small) {
            TextView lbl = label(folderName(pin.key), 12);
            lbl.setPadding(dp(8), 0, dp(6), dp(6));
            t.addView(lbl, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM | Gravity.START));
        }
    }

    /** Opens the folder: its apps slide in as a list over Start. Long-press one to take it out. */
    void openFolder(final Pin pin) {
        final Dialog dlg = newOverlay();
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(dp(28), dp(16), dp(28), dp(16));
        col.setClickable(true);
        TextView head = new TextView(this);
        head.setText(folderName(pin.key));
        head.setTextColor(Color.WHITE);
        head.setTextSize(40);
        head.setTypeface(Typeface.create("sans-serif-light", Typeface.NORMAL));
        head.setPadding(0, 0, 0, dp(12));
        col.addView(head);
        for (final String k : folderApps(pin.key)) {
            final AppEntry e = byKey.get(k);
            LinearLayout row = new LinearLayout(this);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(0, dp(6), 0, dp(6));
            FrameLayout ic = new FrameLayout(this);
            ic.setBackgroundColor(tileBg(autoColor(e)));
            addGlyph(ic, e, dp(30), Gravity.CENTER);
            row.addView(ic, new LinearLayout.LayoutParams(dp(48), dp(48)));
            TextView name = new TextView(this);
            name.setText(e.label);
            name.setTextColor(Color.WHITE);
            name.setTextSize(20);
            name.setSingleLine(true);
            name.setEllipsize(TextUtils.TruncateAt.END);
            name.setTypeface(Typeface.create("sans-serif-light", Typeface.NORMAL));
            name.setPadding(dp(14), 0, 0, 0);
            row.addView(name, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            row.setOnClickListener(v -> {
                dlg.dismiss();
                launch(e, tileViews.get(pin));
            });
            row.setOnLongClickListener(v -> {
                v.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
                List<String> l = new ArrayList<>();
                List<Runnable> a = new ArrayList<>();
                l.add("take out of folder");
                a.add(() -> {
                    dlg.dismiss();
                    takeOutOfFolder(pin, k);
                });
                showMenu(e.label.toLowerCase(Locale.getDefault()), l, a);
                return true;
            });
            col.addView(row);
        }
        ScrollView sv = new ScrollView(this);
        sv.addView(col);
        showOverlay(dlg, sv);
    }

    void takeOutOfFolder(Pin folder, String appKey) {
        List<String> keys = folderApps(folder.key);
        keys.remove(appKey);
        int at = Math.max(0, pins.indexOf(folder));
        pins.add(Math.min(pins.size(), at + 1), new Pin(appKey, 'm'));
        if (keys.size() <= 1) {
            // a folder of one is just a tile again
            pins.remove(folder);
            if (keys.size() == 1) pins.add(Math.min(pins.size(), at), new Pin(keys.get(0), 'm'));
            sp.edit().remove("fapps_" + folder.key).remove("fname_" + folder.key).apply();
        } else {
            setFolderApps(folder.key, keys);
        }
        savePins();
        rebuildStart();
    }

    void unpackFolder(Pin folder) {
        List<String> keys = folderApps(folder.key);
        int at = Math.max(0, pins.indexOf(folder));
        pins.remove(folder);
        for (int i = 0; i < keys.size(); i++) {
            if (!isPinned(keys.get(i))) pins.add(Math.min(pins.size(), at + i), new Pin(keys.get(i), 'm'));
        }
        sp.edit().remove("fapps_" + folder.key).remove("fname_" + folder.key).apply();
        savePins();
        exitEdit();
        rebuildStart();
    }

    /** Puts an app tile into an existing folder, or makes a new folder with another app tile. */
    void addToFolderMenu(final Pin pin) {
        List<String> labels = new ArrayList<>();
        List<Runnable> acts = new ArrayList<>();
        for (final Pin f : new ArrayList<>(pins)) {
            if (!isFolder(f.key)) continue;
            labels.add(folderName(f.key));
            acts.add(() -> {
                List<String> keys = folderApps(f.key);
                if (!keys.contains(pin.key)) keys.add(pin.key);
                setFolderApps(f.key, keys);
                pins.remove(pin);
                savePins();
                exitEdit();
                rebuildStart();
            });
        }
        labels.add("new folder with...");
        acts.add(() -> {
            List<String> l = new ArrayList<>();
            List<Runnable> a = new ArrayList<>();
            for (final Pin other : new ArrayList<>(pins)) {
                if (other == pin || !byKey.containsKey(other.key)) continue;
                l.add(titleOf(other.key));
                a.add(() -> {
                    String key = "folder:" + System.currentTimeMillis();
                    List<String> keys = new ArrayList<>();
                    keys.add(pin.key);
                    keys.add(other.key);
                    setFolderApps(key, keys);
                    sp.edit().putString("fname_" + key, "folder").apply();
                    pins.remove(other);
                    pins.set(pins.indexOf(pin), new Pin(key, pin.size == 's' ? 'm' : pin.size));
                    savePins();
                    exitEdit();
                    rebuildStart();
                    renameFolder(key);
                });
            }
            showMenu("put it with", l, a);
        });
        showMenu("add to folder", labels, acts);
    }

    void renameFolder(final String key) {
        final Dialog dlg = newOverlay();
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(dp(28), dp(16), dp(28), dp(16));
        col.setClickable(true);
        TextView head = new TextView(this);
        head.setText("folder name");
        head.setTextColor(Color.WHITE);
        head.setTextSize(24);
        head.setTypeface(Typeface.create("sans-serif-light", Typeface.NORMAL));
        head.setPadding(0, 0, 0, dp(10));
        col.addView(head);
        final EditText in = new EditText(this);
        in.setText(folderName(key));
        in.setSelectAllOnFocus(true);
        in.setTextColor(Color.WHITE);
        in.setTextSize(22);
        in.setSingleLine(true);
        in.setBackgroundColor(CHROME);
        in.setPadding(dp(12), dp(10), dp(12), dp(10));
        in.setImeOptions(EditorInfo.IME_ACTION_DONE);
        col.addView(in);
        final Runnable save = () -> {
            String n = in.getText().toString().trim();
            sp.edit().putString("fname_" + key, n.isEmpty() ? "folder" : n).apply();
            InputMethodManager imm = (InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
            if (imm != null) imm.hideSoftInputFromWindow(in.getWindowToken(), 0);
            dlg.dismiss();
            rebuildStart();
        };
        in.setOnEditorActionListener((v, id, ev) -> {
            save.run();
            return true;
        });
        TextView btn = new TextView(this);
        btn.setText("save");
        btn.setTextColor(Color.WHITE);
        btn.setTextSize(20);
        btn.setGravity(Gravity.CENTER);
        btn.setBackgroundColor(accent);
        btn.setPadding(0, dp(10), 0, dp(10));
        btn.setOnClickListener(v -> save.run());
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        blp.topMargin = dp(14);
        col.addView(btn, blp);
        showOverlay(dlg, col);
        in.requestFocus();
        if (dlg.getWindow() != null) {
            dlg.getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE
                    | WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        }
    }

    void hidePalette() {
        canvas.setMinimumHeight(canvasBase);
        if (paletteBar.getVisibility() != View.VISIBLE) return;
        paletteBar.animate().translationY(Math.max(dp(64), paletteBar.getHeight())).setDuration(180)
                .withEndAction(() -> paletteBar.setVisibility(View.GONE)).start();
    }

    void setTileColor(Pin pin, Integer c) {
        if (NothingLook.getEnabled()) {
            // nothing style: its own colours; default = the plain Nothing tile (Ludwig, Dec 16)
            NothingColors.set(sp, pin.key, c);
            rebuildStart(); // text and icons switch to dark or light ink for the new colour
            rebuildAll();
            return;
        }
        if (c == null) customColors.remove(pin.key);
        else customColors.put(pin.key, c);
        saveCustomColors();
        View t = tileViews.get(pin);
        if (t != null && pin.key.equals(MUSIC) && isWide(pin)) {
            rebuildStart(); // the wide player paints its two halves itself
        } else if (t != null) {
            paintTile(t, colorFor(pin.key), pin.key);
            t.setScaleX(0.97f);
            t.setScaleY(0.97f);
            t.animate().scaleX(1.04f).scaleY(1.04f).setDuration(160).start();
        }
        rebuildAll();
        showPalette();
    }

    void exitEdit() {
        if (!editMode) return;
        if (dragging) endDrag();
        editMode = false;
        editing = null;
        hidePalette();
        refreshDock();
        for (View v : tileViews.values()) {
            if (v instanceof FrameLayout) removeBadges((FrameLayout) v);
            v.setTranslationZ(0);
            v.animate().scaleX(1f).scaleY(1f).alpha(1f).setDuration(150).start();
        }
    }

    /** Large (4x4) is for app tiles, photos, folders, people and widgets; the clock and music cards stay wide. */
    boolean canBeLarge(Pin pin) {
        return !pin.key.equals(CLOCK) && !pin.key.equals(MUSIC) && !pin.key.equals(SYSTEM);
    }

    void removeBadges(FrameLayout t) {
        for (int i = t.getChildCount() - 1; i >= 0; i--) {
            if ("badge".equals(t.getChildAt(i).getTag())) t.removeViewAt(i);
        }
        EditBar.hideFor(canvas, t); // the round Windows Phone buttons on the tile's corners
    }

    void addBadges(FrameLayout t, final Pin pin) {
        // Windows Phone style: round unpin / resize buttons half outside the tile's corners
        EditBar.show(canvas, t, pin.size == 'f', () -> {
            if (WidgetTiles.isWidget(pin.key)) WidgetTiles.INSTANCE.remove(this, pin.key);
            pins.remove(pin);
            editing = null;
            savePins();
            rebuildStart();
        }, () -> {
            pin.size = pin.size == 's' ? 'm' : pin.size == 'm' ? 'w'
                    : pin.size == 'w' ? (canBeLarge(pin) ? 'l' : 'f')
                    : pin.size == 'l' ? 'f' : 's';
            FreeGrid.anchorNext(pin.key);
            savePins();
            rebuildStart();
        }, () -> tileOptions(pin));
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
        if (key.equals(WEATHER) || key.equals(WeatherTile.KEY)) return "weather";
        if (key.equals(PHOTOS)) return "photos";
        if (key.equals(ArcadeTile.KEY)) return "arcade";
        if (DotWidgets.isDotWidget(key)) return DotWidgets.title(key);
        if (key.equals(SYSTEM)) return "battery & volume";
        if (key.equals(PEOPLE)) return "people";
        if (key.equals(ME)) return "notifications";
        if (SportTile.INSTANCE.isTeam(key)) return SportTile.INSTANCE.title(this, key);
        if (WidgetTiles.isWidget(key)) return WidgetTiles.INSTANCE.title(this, key);
        if (isFolder(key)) return folderName(key);
        AppEntry e = byKey.get(key);
        return e == null ? "tile" : e.label;
    }

    // ------------------------------------------------------------------ glyphs / colours

    int colorFor(String key) {
        Integer c = customColors.get(key);
        if (c != null) return c;
        if (key.equals(CLOCK) || key.equals(MUSIC) || key.equals(WEATHER) || key.equals(WeatherTile.KEY) || key.equals(PHOTOS)
                || key.equals(SYSTEM) || key.equals(PEOPLE) || key.equals(ME) || SportTile.INSTANCE.isTeam(key)
                || WidgetTiles.isWidget(key) || isFolder(key) || key.equals(ArcadeTile.KEY) || DotWidgets.isDotWidget(key)) {
            return accent;
        }
        return autoColor(byKey.get(key));
    }

    /** The accent picked in Settings. The app list always uses it, even while the cover sets the tiles' colour. */
    int myAccent() {
        return sp.getInt("accent", PALETTE[5]);
    }

    /** An app's colour in the app list: exactly its Start tile colour (Ludwig, 8 Dec: lists must match tiles). */
    int listColor(AppEntry e) {
        return colorFor(e.key);
    }

    /** True when the touch starts on the album cover of the now playing tile. */
    boolean onCover(MotionEvent ev) {
        View c = musicArt;
        if (c == null || !c.isShown() || c.getWidth() == 0) return false;
        int[] loc = new int[2];
        c.getLocationOnScreen(loc);
        float x = ev.getRawX(), y = ev.getRawY();
        return x >= loc[0] && x < loc[0] + c.getWidth() && y >= loc[1] && y < loc[1] + c.getHeight();
    }

    /** Moves the cover picture inside its square (the square itself stays put). */
    void slideCover(int to, long ms, android.animation.TimeInterpolator in, Runnable end) {
        final ImageView c = musicArt;
        if (c == null) return;
        if (coverAnim != null) coverAnim.cancel();
        ValueAnimator va = ValueAnimator.ofInt(c.getScrollX(), to);
        va.setDuration(ms);
        va.setInterpolator(in);
        va.addUpdateListener(an -> c.setScrollX((Integer) an.getAnimatedValue()));
        va.addListener(new AnimatorListenerAdapter() {
            boolean cancelled;

            @Override
            public void onAnimationCancel(Animator an) {
                cancelled = true;
            }

            @Override
            public void onAnimationEnd(Animator an) {
                if (coverAnim == an) coverAnim = null;
                if (!cancelled && to == 0 && musicArt == c) c.post(() -> {
                    if (musicArt == c) coverBlack(false);
                });
                if (!cancelled && end != null && musicArt == c) end.run();
            }
        });
        coverAnim = va;
        va.start();
    }

    /** Black behind the cover while it slides, the tile colour again once it's back in place. */
    void coverBlack(boolean on) {
        ImageView c = musicArt;
        if (c == null) return;
        // stays black while anything moves, and while a song plays whose cover hasn't arrived yet
        boolean black = on || coverSliding || c.getScrollX() != 0;
        if (black) c.setBackgroundColor(Color.BLACK);
        else if (musicWide) paintTile(c, colorFor(MUSIC), MUSIC);
        else c.setBackground(null); // small tiles: the tile's own colour shows behind
    }

    /** After a swipe: the cover flies out the way it was thrown and waits for the next song. */
    /** The song didn't change after a swipe (nothing to skip to): the cover comes back. */
    final Runnable coverGiveUp = () -> {
        if (!awaitingSong || musicArt == null) return;
        awaitingSong = false;
        final CoverView c = musicArt;
        c.setImageBitmap(coverBmp);
        slideCover(0, 300, new DecelerateInterpolator(1.6f), () -> {
            coverSliding = false;
            c.setSide(null, 0);
        });
    };

    /** The pushed-in cover is now the cover: swap it in place, nothing visible changes. */
    void finishPush() {
        CoverView c = musicArt;
        if (c == null) return;
        handler.removeCallbacks(coverGiveUp);
        awaitingSong = false;
        c.setImageBitmap(coverBmp);
        c.setSide(null, 0);
        c.setScrollX(0);
        coverSliding = false;
        coverDir = 1;
        coverBlack(false);
    }

    /** The new cover arrived after the old one had left: it glides in from the same side. */
    void coverIn(int dir) {
        CoverView c = musicArt;
        if (c == null) return;
        handler.removeCallbacks(coverGiveUp);
        awaitingSong = false;
        c.setSide(null, 0);
        c.setImageBitmap(coverBmp);
        c.setScrollX(-dir * c.getWidth());
        slideCover(0, 320, new DecelerateInterpolator(1.8f), this::finishPush);
    }

    /**
     * Shows the cover. When the song changes, the old and new covers move together edge to edge,
     * like pages: next comes in from the right, previous from the left.
     */
    void setCover(final Bitmap art, String song) {
        final CoverView c = musicArt;
        boolean changed = song != null && coverSong != null && !song.equals(coverSong);
        coverSong = song;
        coverBmp = art;
        if (awaitingSong) {
            if (!TextUtils.equals(song, swipeFrom)) {
                if (coverOut) {
                    if (art != null) c.setSide(art, coverDir); // rides in right behind the old cover
                } else if (c.side != null && !c.sideDim) {
                    finishPush(); // the preview was already in place
                } else {
                    coverIn(coverDir);
                }
            }
            return;
        }
        if (coverSliding) {
            if (c.side != null && art != null && !awaitingSong) c.setSide(art, c.sideDir); // newest art coming in
            return;
        }
        if (!changed || !c.isShown() || c.getDrawable() == null || !resumed || c.getWidth() == 0) {
            CoverFade.swap(c, art); // a sharper or late cover of the same song melts in
            coverBlack(false);
            return;
        }
        if (SystemClock.uptimeMillis() - coverUserAt > 4000) {
            // the song changed on its own: the covers cross-fade (a skip by finger still slides)
            CoverFade.swap(c, art);
            coverBlack(false);
            return;
        }
        coverSliding = true;
        final int dir = coverDir;
        coverBlack(true);
        c.setSide(art, dir);
        slideCover(dir * c.getWidth(), 420, new android.view.animation.AccelerateDecelerateInterpolator(),
                this::finishPush);
    }

    /** Album cover that can also draw its neighbour, so two covers can slide edge to edge. */
    static class CoverView extends ImageView {
        Bitmap side;
        int sideDir;
        final Rect src = new Rect();
        final android.graphics.RectF dst = new android.graphics.RectF();
        final android.graphics.Paint paint = new android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG);

        CoverView(Context c) {
            super(c);
        }

        boolean sideDim;

        void setSide(Bitmap b, int dir) {
            setSide(b, dir, false);
        }

        void setSide(Bitmap b, int dir, boolean dim) {
            side = b;
            sideDir = b == null ? 0 : dir;
            sideDim = dim;
            paint.setAlpha(dim ? 70 : 255);
            invalidate();
        }

        @Override
        protected void onDraw(android.graphics.Canvas cv) {
            super.onDraw(cv);
            Bitmap b = side;
            if (b == null || b.isRecycled() || sideDir == 0) return;
            int w = getWidth(), h = getHeight();
            if (w == 0 || h == 0) return;
            float sc = Math.max(w / (float) b.getWidth(), h / (float) b.getHeight());
            int sw = Math.round(w / sc), sh = Math.round(h / sc);
            int sx = (b.getWidth() - sw) / 2, sy = (b.getHeight() - sh) / 2;
            src.set(sx, sy, sx + sw, sy + sh);
            dst.set(sideDir * w, 0, sideDir * w + w, h);
            cv.drawBitmap(b, src, dst, paint);
        }
    }

    /** Placeholder cover (Spotify's grey or green disc and the like): see NowPlaying.isPlaceholder. */
    boolean isPlaceholderArt(Bitmap b) {
        return NowPlaying.isPlaceholder(b);
    }

    /** Picks the strongest colour of an album cover, toned so white text stays readable. */
    static int coverColor(Bitmap b) {
        if (b == null) return 0;
        Bitmap s;
        try {
            s = Bitmap.createScaledBitmap(b, 24, 24, true);
        } catch (Exception e) {
            return 0;
        }
        float[] weight = new float[12];
        float[][] sum = new float[12][3];
        float[] hsv = new float[3];
        float light = 0;
        for (int y = 0; y < 24; y++) {
            for (int x = 0; x < 24; x++) {
                int c = s.getPixel(x, y);
                Color.colorToHSV(c, hsv);
                light += hsv[2];
                if (hsv[2] < 0.18f || hsv[1] < 0.2f) continue;
                int bin = (int) (hsv[0] / 30f) % 12;
                float w = hsv[1] * hsv[2];
                weight[bin] += w;
                sum[bin][0] += Color.red(c) * w;
                sum[bin][1] += Color.green(c) * w;
                sum[bin][2] += Color.blue(c) * w;
            }
        }
        int best = -1;
        for (int i = 0; i < 12; i++) if (weight[i] > 0 && (best < 0 || weight[i] > weight[best])) best = i;
        if (best < 0 || weight[best] < 1.5f) {
            // black and white covers: a dark grey for dark covers, a soft light grey for bright ones
            // black and white covers: keep the theme colour, grey everywhere looked dull (Ludwig)
            return 0;
        }
        int c = Color.rgb((int) (sum[best][0] / weight[best]), (int) (sum[best][1] / weight[best]),
                (int) (sum[best][2] / weight[best]));
        Color.colorToHSV(c, hsv);
        hsv[1] = Math.max(0.55f, Math.min(0.9f, hsv[1]));
        hsv[2] = Math.max(0.55f, Math.min(0.78f, hsv[2]));
        return Color.HSVToColor(hsv);
    }

    Bitmap lastAccentArt;

    void updateSongAccent(Bitmap art) {
        if (art == lastAccentArt && (art != null || songAccent == 0)) return;
        lastAccentArt = art;
        int c = albumAccent && art != null ? coverColor(art) : 0;
        if (c == songAccent) return;
        songAccent = c;
        int to = c != 0 ? c : sp.getInt("accent", PALETTE[5]);
        if (to == accent) return;
        accent = to;
        autoColors.clear();
        repaintTiles();
        repaintAppList();
    }

    /** Ludwig: the app list changes colour with the theme, like the tiles (album cover included). */
    void repaintAppList() {
        if (allList == null) return;
        for (int i = 0; i < allList.getChildCount(); i++) {
            View row = allList.getChildAt(i);
            if (!(row instanceof ViewGroup) || ((ViewGroup) row).getChildCount() == 0) continue;
            View box = ((ViewGroup) row).getChildAt(0);
            Object tag = box.getTag();
            if (tag instanceof AppEntry) {
                paintListBox(box, listColor((AppEntry) tag), ((AppEntry) tag).key);
            } else if ("letter".equals(tag) && box instanceof TextView && NothingLook.getEnabled()) {
                nothingLetter((TextView) box);
            } else if ("letter".equals(tag) && box instanceof TextView) {
                ((TextView) box).setTextColor(accent);
                if (box.getBackground() instanceof GradientDrawable) {
                    ((GradientDrawable) box.getBackground()).setStroke(dp(3), accent);
                }
            }
        }
    }

    /** Recolours every tile in place (no rebuild), used when the accent follows the song. */
    void repaintTiles() {
        for (Map.Entry<Pin, View> en : tileViews.entrySet()) {
            Pin pin = en.getKey();
            View v = en.getValue();
            if (pin.key.equals(MUSIC) && isWide(pin)) {
                if (musicPanel != null) paintTile(musicPanel, colorFor(pin.key), pin.key);
                coverBlack(false); // keeps black while the cover moves
            } else {
                paintTile(v, colorFor(pin.key), pin.key);
            }
        }
    }

    /** Classic flat Metro colour, or frosted glass that blurs the background behind the tile. */
    void paintTile(View v, int c) {
        paintTile(v, c, null);
    }

    /**
     * Wallpaper in tiles only goes on plain tiles (app icons, clock, battery, folders). Tiles with
     * their own live pictures (sports, photos, YouTube, music covers, notifications, people,
     * widgets) keep their colour (Ludwig).
     */
    boolean wallInTile(String key) {
        if (key == null) return false;
        if (key.equals(MUSIC) || key.equals(PHOTOS) || key.equals(ME) || key.equals(PEOPLE)) return false;
        if (SportTile.INSTANCE.isTeam(key) || WidgetTiles.isWidget(key)) return false;
        AppEntry e = byKey.get(key);
        if (e == null) return true;
        return !YtSubs.isYouTube(e.pkg, e.label) && !isPlayerApp(e.pkg);
    }

    void paintTile(View v, int c, String key) {
        if (NothingLook.getEnabled()) {
            // the nothing style: plain grey (or white) rounded tiles, or the colour picked for this tile
            frosted.remove(v);
            v.setBackground(NothingLook.tile(v, dp(20), NothingColors.get(key)));
            return;
        }
        if (windowTiles && !"system".equals(wall) && wallInTile(key)) {
            v.setBackground(new WallWindowDrawable(v, root, () -> windowPic));
            if (!frosted.contains(v)) frosted.add(v);
            return;
        }
        if (windowTiles) frosted.remove(v);
        if (modern) {
            // the normal full tile colour, only with rounded corners (Ludwig, Dec 15)
            v.setBackground(TileCorners.solid(tileBg(c), dp(20)));
            return;
        }
        if (!glass || "system".equals(wall)) {
            v.setBackgroundColor(tileBg(c));
            return;
        }
        v.setBackground(new FrostDrawable(v, c, dp(20)));
        if (!frosted.contains(v)) frosted.add(v);
    }

    /** App list icon square: rounded like the tiles in the modern and glass styles (Ludwig). */
    void paintListBox(View box, int c) {
        paintListBox(box, c, null);
    }

    /** The nothing style uses the colour picked for that tile here too, so list and tile match. */
    void paintListBox(View box, int c, String key) {
        Integer nc = NothingColors.get(key);
        if (NothingLook.getEnabled()) box.setBackground(TileLook.INSTANCE.roundSolid(nc != null ? nc : 0xFF1C1C1C, NothingLook.r(dp(12))));
        else if (modern || glass) box.setBackground(TileLook.INSTANCE.roundSolid(c, dp(12)));
        else box.setBackgroundColor(c);
    }

    ViewOutlineProvider rounded() {
        final float r = NothingLook.getEnabled() ? NothingLook.r(dp(20)) : dp(modern || glass ? 20 : 14);
        return new ViewOutlineProvider() {
            @Override
            public void getOutline(View v, android.graphics.Outline o) {
                o.setRoundRect(0, 0, v.getWidth(), v.getHeight(), TileCorners.fit(r, v.getWidth(), v.getHeight()));
            }
        };
    }

    // ------------------------------------------------------------------ dock

    static final String[] DOCK_LEFT_DEFAULT = {"com.samsung.android.dialer", "com.google.android.dialer", "com.android.dialer"};
    static final String[] DOCK_RIGHT_DEFAULT = {"com.sec.android.app.camera", "com.google.android.GoogleCamera", "com.android.camera", "com.android.settings"};

    /** Bottom dock: an app on each side and a search pill in the middle. */
    void refreshDock() {
        if (dock == null) return;
        if (!dockOn || editMode) {
            dock.setVisibility(View.GONE);
            return;
        }
        dock.setVisibility(View.VISIBLE);
        dock.removeAllViews();
        GradientDrawable bgd = new GradientDrawable();
        bgd.setCornerRadius(dp(24));
        bgd.setColor(0xF21C1C1C);
        bgd.setStroke(Math.max(1, dp(1)), glass ? 0x55FFFFFF : 0x22FFFFFF);
        if (glass) {
            dock.setBackground(new FrostDrawable(dock, Color.WHITE, dp(24)));
            if (!frosted.contains(dock)) frosted.add(dock);
        } else {
            dock.setBackground(bgd);
            frosted.remove(dock);
        }

        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(10), 0, dp(10), 0);
        row.addView(dockShortcut("dockLeft", DOCK_LEFT_DEFAULT), new LinearLayout.LayoutParams(dp(44), dp(44)));

        LinearLayout pill = new LinearLayout(this);
        pill.setGravity(Gravity.CENTER);
        GradientDrawable pd = new GradientDrawable();
        pd.setCornerRadius(dp(19));
        pd.setColor(glass ? 0x59FFFFFF : 0xFF333333);
        pill.setBackground(pd);
        Icon si = new Icon(this, Icon.SEARCH, 0.1f);
        pill.addView(si, new LinearLayout.LayoutParams(dp(18), dp(18)));
        TextView st = text(15, false);
        st.setText("search");
        st.setPadding(dp(8), 0, 0, 0);
        pill.addView(st);
        pill.setOnClickListener(v -> webSearch());
        LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(0, dp(38), 1f);
        plp.setMargins(dp(12), 0, dp(12), 0);
        row.addView(pill, plp);

        row.addView(dockShortcut("dockRight", DOCK_RIGHT_DEFAULT), new LinearLayout.LayoutParams(dp(44), dp(44)));
        dock.addView(row, match());
    }

    View dockShortcut(final String pref, String[] defaults) {
        String key = sp.getString(pref, null);
        if (key == null) {
            for (String pkg : defaults) {
                for (AppEntry e : apps) {
                    if (e.pkg.equals(pkg)) {
                        key = e.key;
                        break;
                    }
                }
                if (key != null) break;
            }
        }
        final AppEntry e = key == null ? null : byKey.get(key);
        View v;
        if (e != null && e.icon != null) {
            ImageView iv = new ImageView(this);
            iv.setImageDrawable(e.icon);
            iv.setPadding(dp(3), dp(3), dp(3), dp(3));
            iv.setContentDescription(e.label);
            v = iv;
        } else {
            TextView plus = text(26, true);
            plus.setText("+");
            plus.setGravity(Gravity.CENTER);
            plus.setAlpha(0.8f);
            v = plus;
        }
        final View fv = v;
        v.setOnClickListener(x -> {
            if (e != null) launch(e, fv);
            else pickDockApp(pref);
        });
        v.setOnLongClickListener(x -> {
            x.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
            pickDockApp(pref);
            return true;
        });
        return v;
    }

    void pickDockApp(final String pref) {
        List<String> labels = new ArrayList<>();
        List<Runnable> acts = new ArrayList<>();
        labels.add("nothing");
        acts.add(() -> {
            sp.edit().putString(pref, "").apply();
            refreshDock();
        });
        for (final AppEntry e : apps) {
            labels.add(e.label.toLowerCase(Locale.getDefault()));
            acts.add(() -> {
                sp.edit().putString(pref, e.key).apply();
                refreshDock();
            });
        }
        showMenu("dock app", labels, acts);
    }

    /** Jumps to the app list with the search box ready to type in. */
    /** Pulls down Android's notification shade (EXPAND_STATUS_BAR). */
    @SuppressWarnings({"WrongConstant", "JavaReflectionMemberAccess"})
    /** Returns true once the pull fired, so the touched tile is cancelled instead of opening. */
    boolean handlePull(MotionEvent ev) {
        LockService.onStartTouch(this, ev); // double-tap empty space: screen off
        if (SwipeUp.handle(this, ev)) return true; // swipe up at the end of the tiles: app list
        int act = ev.getActionMasked();
        if (act == MotionEvent.ACTION_DOWN) {
            pullStartY = startScroll.getScrollY() == 0 && !editMode && page == 0 ? ev.getRawY() : -1;
            pullStartX = ev.getRawX();
            pulled = false;
            return false;
        }
        if (act == MotionEvent.ACTION_MOVE) {
            if (pullStartY >= 0 && startScroll.getScrollY() == 0 && !pulled && !editMode
                    && ev.getRawY() - pullStartY > dp(72)
                    && Math.abs(ev.getRawX() - pullStartX) < ev.getRawY() - pullStartY) {
                pulled = true;
                openNotificationShade();
                return true;
            }
            if (startScroll.getScrollY() > 0) pullStartY = -1;
            return pulled;
        }
        boolean was = pulled;
        pullStartY = -2;
        return was;
    }

    void openNotificationShade() {
        try {
            Object sb = getSystemService("statusbar");
            sb.getClass().getMethod("expandNotificationsPanel").invoke(sb);
        } catch (Exception ex) {
            Toast.makeText(this, "can't open notifications here", Toast.LENGTH_SHORT).show();
        }
    }

    void openAppSearch() {
        pager.setPage(1, true);
        search.requestFocus();
        InputMethodManager imm = (InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
        if (imm != null) imm.showSoftInput(search, 0);
    }

    /** Google search when available, then the browser, then Metro's own app search. */
    void webSearch() {
        Intent[] tries = {
                new Intent("android.search.action.GLOBAL_SEARCH").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                pm.getLaunchIntentForPackage("com.google.android.googlequicksearchbox"),
                new Intent(Intent.ACTION_VIEW, Uri.parse("https://www.google.com/")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        };
        for (Intent i : tries) {
            if (i == null) continue;
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            if (i.resolveActivity(pm) != null && startFrom(i, dock, null)) return;
        }
        pager.setPage(1, true);
        search.requestFocus();
        InputMethodManager imm = (InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
        if (imm != null) imm.showSoftInput(search, 0);
    }

    static int mix(int a, int b, float t) {
        int r = (int) (Color.red(a) + (Color.red(b) - Color.red(a)) * t);
        int g = (int) (Color.green(a) + (Color.green(b) - Color.green(a)) * t);
        int bl = (int) (Color.blue(a) + (Color.blue(b) - Color.blue(a)) * t);
        return Color.rgb(r, g, bl);
    }

    int tileBg(int c) {
        return TileLook.INSTANCE.tileColor(c, wall, tileAlpha, glass);
    }

    /**
     * A tile's own colour, Windows Phone style: the phone's built-in apps use your accent,
     * downloaded apps their brand colour (TileColors: brand list, then the icon's Palette colour).
     */
    int autoColor(AppEntry e) {
        if (!mixed || e == null) return accent;
        Integer cached = autoColors.get(e.key);
        if (cached != null) return cached;
        Integer brand = TileColors.INSTANCE.colorFor(this, e.pkg, e.icon);
        if (brand == null) return accent; // built-in app: follows the accent (and album colour)
        autoColors.put(e.key, brand);
        return brand;
    }

    final Map<String, Integer> listColors = new HashMap<>();

    /** The app list's colour from the icon, exactly as before (the app list stays as it is). */
    int iconListColor(AppEntry e) {
        if (!mixed || e == null) return accent;
        Integer cached = listColors.get(e.key);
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
        listColors.put(e.key, c);
        return c;
    }

    void addGlyph(FrameLayout parent, AppEntry e, int g, int gravity) {
        addGlyph(parent, e, g, gravity, false);
    }

    /** onTile: Start tiles follow the tile's own "edit icon" choice; the app list doesn't. */
    void addGlyph(FrameLayout parent, AppEntry e, int g, int gravity, boolean onTile) {
        String ov = onTile ? TileIcons.INSTANCE.override(sp, e.key) : null;
        boolean wh = IconPackAll.INSTANCE.white(whiteIcons, packOn, e.themed);
        // the nothing style: monochrome icons on the tiles (an icon pack or own pick still wins)
        if (onTile && ov == null && !packOn && NothingLook.getEnabled()) wh = true;
        // nothing styles: thin white line icons (setting "line icons", on by default; a pack wins)
        boolean line = onTile && ov == null && !packOn && wh && LineIcons.on(sp);
        String ck = e.key + "@" + g + (ov != null ? ov : wh ? "w" : "o") + (line ? "L" : "");
        Bitmap b;
        if (glyphCache.containsKey(ck)) {
            b = glyphCache.get(ck);
        } else {
            b = TileIcons.INSTANCE.render(pm, e.icon, g, ov, wh);
            if (line) b = LineIcons.outline(b);
            glyphCache.put(ck, b);
        }
        if (b != null) {
            ImageView iv = new ImageView(this);
            iv.setImageBitmap(b);
            if (onTile) NothingLook.glyph(iv, !TileIcons.COLOR.equals(ov));
            parent.addView(iv, new FrameLayout.LayoutParams(g, g, gravity));
        } else {
            TextView letter = new TextView(this);
            letter.setText(e.label.isEmpty() ? "?" : e.label.substring(0, 1).toUpperCase(Locale.getDefault()));
            letter.setTextColor(onTile && NothingLook.getEnabled() ? NothingLook.ink() : Color.WHITE);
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
            // contacts and settings pages, grouped under the apps
            UniversalSearch.fill(this, allList, q, m.size());
            AppListMotion.cascade(allList); // results slide in one after another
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
        box.setTextColor(accent); // follows the live accent (album cover too), like the tiles
        box.setTextSize(28);
        box.setGravity(Gravity.BOTTOM | Gravity.START);
        box.setPadding(dp(6), 0, 0, dp(2));
        // bolder letters (Ludwig, Dec 11): a heavier letter and a stronger accent frame
        box.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        GradientDrawable border = new GradientDrawable();
        border.setStroke(dp(3), accent);
        if (modern || glass) border.setCornerRadius(dp(12)); // rounded like the tiles
        box.setBackground(border);
        box.setTag("letter");
        if (NothingLook.getEnabled()) nothingLetter(box);
        box.setOnClickListener(v -> showJumpGrid());
        row.addView(box, new LinearLayout.LayoutParams(dp(50), dp(50)));
        return row;
    }

    /** The nothing style: a letter in dot-matrix type on a grey rounded square, no accent colour. */
    void nothingLetter(TextView box) {
        box.setBackground(TileLook.INSTANCE.roundSolid(0xFF1C1C1C, NothingLook.r(dp(12))));
        box.setTextColor(NothingLook.RED); // red letters (Ludwig)
        Typeface d = NothingLook.dotsFont(box);
        if (d != null) box.setTypeface(d);
    }

    View appRow(final AppEntry e) {
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, dp(5), 0, dp(5));

        FrameLayout box = new FrameLayout(this);
        paintListBox(box, listColor(e), e.key);
        box.setTag(e); // so the list can be recoloured in place when the accent changes
        // Ludwig (Dec 11): the list shows the same icon as the tile ("edit icon" choice included)
        addGlyph(box, e, dp(32), Gravity.CENTER, true);
        // the list sits on black: icons stay white here even in the light nothing style
        for (int i = 0; i < box.getChildCount(); i++) {
            View c = box.getChildAt(i);
            if (c instanceof ImageView) ((ImageView) c).setColorFilter(null);
            else if (c instanceof TextView) ((TextView) c).setTextColor(Color.WHITE);
        }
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
            launch(e, box);
        });
        row.setOnLongClickListener(v -> {
            showAppMenu(e);
            return true;
        });
        Tilt.attachRow(row); // Windows Phone list tilt toward the finger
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
            if (NothingLook.getEnabled()) {
                t.setTextColor(has ? NothingLook.RED : 0xFF4A4A4A);
                // nothing style: grey rounded squares, dot-matrix letters, no accent colour
                t.setBackground(TileLook.INSTANCE.roundSolid(has ? 0xFF2A2A2A : 0xFF121212, NothingLook.r(dp(12))));
                Typeface d = NothingLook.dotsFont(t);
                if (d != null) t.setTypeface(d);
            } else {
                t.setBackgroundColor(has ? accent : 0xFF1A1A1A);
            }
            if (has) {
                t.setOnClickListener(v -> {
                    v.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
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
            t.animate().alpha(1f).rotationX(0f).setStartDelay(i * 8L).setDuration(190)
                    .setInterpolator(new DecelerateInterpolator(1.6f)).start();
        }
        ScrollView sv = new ScrollView(this);
        sv.addView(col);
        showOverlay(dlg, sv);
    }

    // ------------------------------------------------------------------ actions / menus

    void launch(AppEntry e) {
        launch(e, null);
    }

    /** Opens an app with the modern Android zoom from the tile or row that was tapped. */
    void launch(AppEntry e, View from) {
        if (e == null) return;
        Intent i = new Intent(Intent.ACTION_MAIN)
                .addCategory(Intent.CATEGORY_LAUNCHER)
                .setComponent(e.cn)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED);
        startFrom(i, from, "Can't open " + e.label);
        // opening the app reads its messages: its tile goes back to the icon
        try {
            NotifStore.markSeen(e.pkg);
            handler.postDelayed(this::onNotificationsChanged, 500);
        } catch (Exception ignored) {
        }
    }

    // ------------------------------------------------------------------ app open / close transition
    // All timings, scales and radii are in Motion.java.

    Motion.LaunchLayer launchLayer;
    /** When set, the open card shows this icon instead of a picture of the tile (clock tile). */
    Bitmap launchGlyph;

    /** The tile glyph of the app [pkg], sized for [from], or null. */
    Bitmap glyphFor(String pkg, View from) {
        if (pkg == null || from == null) return null;
        int g = (int) (Math.min(from.getWidth(), from.getHeight()) * 0.4f);
        if (g <= 0) return null;
        for (AppEntry ae : apps) {
            if (!pkg.equals(ae.pkg)) continue;
            Bitmap b = TileIcons.INSTANCE.render(pm, ae.icon, g, null,
                    IconPackAll.INSTANCE.white(whiteIcons, packOn, ae.themed));
            if (b != null) return b;
        }
        try {
            // not in the app list (Samsung Weather can be hidden): its own icon
            return TileIcons.INSTANCE.render(pm, pm.getApplicationIcon(pkg), g, null, whiteIcons || packOn);
        } catch (Exception ignored) {
        }
        // nothing to show: a plain card, never a stretched picture of the clock
        return Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888);
    }

    final Runnable launchSafety = () -> {
        if (launchLayer != null && resumed) endLaunchTransition();
    };

    /** Home screen sits at 1 (rest) or shrinks to Motion.HOME_SCALE while an app opens (p = 1). */
    void setHomeProgress(float p) {
        if (root == null) return;
        float s = 1f - (1f - Motion.HOME_SCALE) * p;
        float px = root.getWidth() / 2f, py = root.getHeight() / 2f;
        View[] vs = {bgImage, pager};
        for (View v : vs) {
            if (v == null) continue;
            v.setPivotX(px);
            v.setPivotY(py);
            v.setScaleX(s);
            v.setScaleY(s);
        }
        // blur the grid and background and zoom the phone wallpaper in step (One UI recession)
        HomeRecede.INSTANCE.apply(root, p, vs);
    }

    /** Puts the layer in place on top of the home screen, sized to the tile as it looks right now. */
    Motion.LaunchLayer beginLaunchTransition(View from) {
        int[] tl = new int[2], rl = new int[2];
        from.getLocationOnScreen(tl); // already includes the press shrink of the tile
        root.getLocationOnScreen(rl);
        float sx = from.getScaleX(), sy = from.getScaleY();
        float w = from.getWidth() * sx, h = from.getHeight() * sy;
        android.graphics.RectF r = new android.graphics.RectF(
                tl[0] - rl[0], tl[1] - rl[1], tl[0] - rl[0] + w, tl[1] - rl[1] + h);

        Bitmap snap = null;
        int color = Motion.SURFACE_FALLBACK_COLOR;
        try {
            int bw = from.getWidth(), bh = from.getHeight();
            if ((long) bw * bh <= 2_500_000L) {
                snap = Bitmap.createBitmap(bw, bh, Bitmap.Config.ARGB_8888);
                from.draw(new android.graphics.Canvas(snap));
                int px = snap.getPixel(Math.max(2, Math.min(bw - 1, (int) (bw * 0.06f))), bh / 2);
                if (Color.alpha(px) > 200) color = Color.rgb(Color.red(px), Color.green(px), Color.blue(px));
            }
        } catch (Throwable ignored) {
            snap = null;
        }
        if (launchGlyph != null && from.getWidth() > 0 && from.getHeight() > 0) {
            // a live face (the clock) would stretch: grow the app's icon instead, like an app tile
            snap = LaunchGlyph.INSTANCE.card(launchGlyph, from.getWidth(), from.getHeight());
        }

        Motion.LaunchLayer l = new Motion.LaunchLayer(this, r, snap, color, this::setHomeProgress);
        root.addView(l, match());
        return l;
    }

    /** Called when Metro is back in front: the surface collapses quickly and everything is restored. */
    void endLaunchTransition() {
        if (WpMotion.getOut()) tilesBackIn();
        final Motion.LaunchLayer l = launchLayer;
        if (l == null) return;
        handler.removeCallbacks(launchSafety);
        l.close(() -> dropLaunchLayer(l));
    }

    void dropLaunchLayer(Motion.LaunchLayer l) {
        l.finishNow();
        root.removeView(l);
        if (launchLayer == l) launchLayer = null;
        setHomeProgress(0f);
        if (WpMotion.getOut()) tilesBackIn();
    }

    /** The tiles swing back in (Windows Phone turnstile), each landing on its own grid spot. */
    void tilesBackIn() {
        cameBack = false;
        if (canvas == null || startScroll == null) return;
        if (!editMode) {
            for (Map.Entry<Pin, View> en : tileViews.entrySet()) {
                Rect r = pinRects.get(en.getKey());
                if (r == null) continue;
                en.getValue().setTranslationX(r.left); // the real grid spot, even if a move was cut short
                en.getValue().setTranslationY(r.top);
            }
        }
        WpMotion.turnstileIn(canvas, startScroll.getScrollY(), startScroll.getHeight(), unit + gap, density);
    }

    /**
     * Picks the pre-made open animation (res/anim/metro_open_X_Y) whose scale pivot puts the
     * small starting window right on the tapped tile. A window scaled by s around pivot P has its
     * centre at P + (C - P) * s, so P = (T - C * s) / (1 - s) for a tile centre T.
     */
    int openAnimFor(View from) {
        int[] tl = new int[2], rl = new int[2];
        from.getLocationOnScreen(tl);
        root.getLocationOnScreen(rl);
        float W = Math.max(1, root.getWidth()), H = Math.max(1, root.getHeight());
        float tx = (tl[0] - rl[0] + from.getWidth() * from.getScaleX() / 2f) / W;
        float ty = (tl[1] - rl[1] + from.getHeight() * from.getScaleY() / 2f) / H;
        float s = Motion.OPEN_START_SCALE;
        float px = Math.max(0f, Math.min(1f, (tx - 0.5f * s) / (1f - s)));
        float py = Math.max(0f, Math.min(1f, (ty - 0.5f * s) / (1f - s)));
        int xi = Math.round(px * 4), yi = Math.round(py * 8);
        int id = getResources().getIdentifier("metro_open_" + xi + "_" + yi, "anim", getPackageName());
        return id != 0 ? id : R.anim.metro_app_enter;
    }

    /** Starts something (an app, a notification) with the options it is given. */
    interface Starter {
        void start(Bundle opts) throws Exception;
    }

    boolean startFrom(Intent i, View from, String error) {
        if (from != null && from.getWidth() > 0 && i.getSourceBounds() == null) {
            int[] loc = new int[2];
            from.getLocationOnScreen(loc);
            i.setSourceBounds(new Rect(loc[0], loc[1],
                    loc[0] + from.getWidth(), loc[1] + from.getHeight()));
        }
        boolean custom = Motion.USE_LAUNCHER_TRANSITION && from != null && from.getWidth() > 0
                && root != null && root.getWidth() > 0;
        if (custom) {
            // the start happens a moment later, so make sure something can open it now
            try {
                if (i.resolveActivity(pm) == null) {
                    if (error != null) Toast.makeText(this, error, Toast.LENGTH_SHORT).show();
                    return false;
                }
            } catch (Exception ex) {
                return false;
            }
            return startWith(o -> {
                i.addFlags(Intent.FLAG_ACTIVITY_NO_ANIMATION);
                startActivity(i, o);
            }, from, error);
        }
        try {
            if (from != null && from.getWidth() > 0) {
                startActivity(i, ActivityOptions.makeClipRevealAnimation(
                        from, 0, 0, from.getWidth(), from.getHeight()).toBundle());
            } else {
                startActivity(i);
            }
            return true;
        } catch (Exception ex) {
            if (error != null) Toast.makeText(this, error, Toast.LENGTH_SHORT).show();
            return false;
        }
    }

    /** Opens a notification's own screen with the same tile zoom. False if it can't be sent. */
    boolean startPendingFrom(android.app.PendingIntent pi, View from) {
        Starter s = o -> {
            ActivityOptions ao = ActivityOptions.makeCustomAnimation(this, 0, 0);
            if (Build.VERSION.SDK_INT >= 34) {
                ao.setPendingIntentBackgroundActivityStartMode(ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED);
            }
            pi.send(this, 0, null, null, null, null, o != null ? ao.toBundle() : null);
        };
        if (Motion.USE_LAUNCHER_TRANSITION && from != null && from.getWidth() > 0
                && root != null && root.getWidth() > 0) {
            return startWith(s, from, null);
        }
        try {
            s.start(null);
            return true;
        } catch (Exception ex) {
            return false;
        }
    }

    /**
     * Tableau launcher style open, restyled Windows Phone: the tapped tile grows into a full
     * screen card in its own colour, with its icon growing in the middle, while the other tiles
     * swing away (turnstile). Fenêtres draws all of it itself (Samsung ignores the animations a
     * launcher asks for), then starts the app with no system animation while the card lands.
     */
    boolean startWith(Starter s, View from, String error) {
        if (launchLayer != null) {
            if (!launchLayer.isClosing()) return true; // second tap while opening: ignore
            dropLaunchLayer(launchLayer);              // still closing: cut it short
        }
        final Motion.LaunchLayer l = beginLaunchTransition(from);
        launchLayer = l;
        l.open();
        if (page == 0 && from.getParent() == canvas) {
            WpMotion.turnstileOut(canvas, from, startScroll.getScrollY(), startScroll.getHeight(),
                    unit + gap, density);
        }
        handler.removeCallbacks(launchSafety);
        handler.postDelayed(launchSafety, Motion.LAUNCH_SAFETY_MS);
        handler.postDelayed(() -> {
            if (launchLayer != l || l.isClosing() || l.isFinished()) return;
            try {
                ActivityOptions o = ActivityOptions.makeCustomAnimation(this, 0, 0);
                if (Build.VERSION.SDK_INT >= 33) {
                    o.setSplashScreenStyle(android.window.SplashScreen.SPLASH_SCREEN_STYLE_SOLID_COLOR);
                }
                s.start(o.toBundle());
            } catch (Exception ex) {
                if (error != null) Toast.makeText(this, error, Toast.LENGTH_SHORT).show();
                dropLaunchLayer(l);
            }
        }, (long) (Motion.OPEN_DURATION_MS * Motion.START_APP_AT));
        return true;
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
        // same icon picker as the tile menu; writes the same icon_<key> pref so tile and list match
        labels.add("edit icon...");
        acts.add(() -> IconPicker.INSTANCE.open(this, e.key, e.cn,
                e.label.toLowerCase(Locale.getDefault()), () -> {
                    glyphCache.clear();
                    rebuildStart();
                    rebuildAll();
                }));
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

    /**
     * The colour chooser for one tile. In the nothing style its first swatch is "default", the plain
     * Nothing tile, and the pick is kept with the nothing colours; otherwise the usual "auto".
     */
    void pickTileColor(String key, String title, ColorPick cb) {
        if (NothingLook.getEnabled()) {
            Integer nc = NothingColors.get(key);
            pickerDefaultName = "default";
            pickerDefaultFill = NothingLook.tileColor();
            try {
                showColorPicker(title + " colour", true, nc != null ? nc : NothingLook.tileColor(), cb);
            } finally {
                pickerDefaultName = null;
                pickerDefaultFill = null;
            }
            return;
        }
        showColorPicker(title + " colour", true, colorFor(key), cb);
    }

    String pickerDefaultName;
    Integer pickerDefaultFill;

    void showTileColor(final String key, String title) {
        pickTileColor(key, title, c -> {
            if (NothingLook.getEnabled()) {
                NothingColors.set(sp, key, c);
                rebuildStart();
                rebuildAll();
                return;
            }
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
    /** Extra ready-made colours: popular app colours and deeper/softer shades. */
    static final int[] MORE_COLORS = {
            0xFF1DB954, 0xFF1ED760, 0xFF25D366, 0xFF00C853, 0xFF2E7D32, 0xFF004D40,
            0xFFFF0000, 0xFFE50914, 0xFFC62828, 0xFFFA243C, 0xFFE1306C, 0xFFFF5500,
            0xFFFF9900, 0xFFFFC107, 0xFFFFEB3B, 0xFFCDDC39, 0xFF8BC34A, 0xFF009688,
            0xFF1877F2, 0xFF1DA1F2, 0xFF0A66C2, 0xFF3F51B5, 0xFF283593, 0xFF0D47A1,
            0xFF7C4DFF, 0xFFA238FF, 0xFF9C27B0, 0xFF5865F2, 0xFFFF4081, 0xFFFF80AB,
            0xFF795548, 0xFF5D4037, 0xFF9E9E9E, 0xFF607D8B, 0xFF37474F, 0xFF263238,
            0xFF1F1F1F, 0xFF000000, 0xFFFFFFFF, 0xFFB0BEC5, 0xFFFFE0B2, 0xFFB2DFDB
    };

    void showColorPicker(String title, boolean allowDefault, final ColorPick cb) {
        showColorPicker(title, allowDefault, accent, cb);
    }

    /**
     * Full-screen colour chooser: ready-made colours, plus any colour at all with hue,
     * saturation and brightness sliders. It covers the whole screen, so nothing behind it can swipe.
     */
    void showColorPicker(String title, boolean allowDefault, int start, final ColorPick cb) {
        final Dialog dlg = new Dialog(this, android.R.style.Theme_Black_NoTitleBar);
        ScrollView sv = new ScrollView(this);
        sv.setBackgroundColor(Color.BLACK);
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        int pad = dp(20);
        col.setPadding(pad, dp(18), pad, dp(30));
        sv.addView(col);

        TextView tt = new TextView(this);
        tt.setText(title.toUpperCase(Locale.getDefault()));
        tt.setTextColor(DIM_TEXT);
        tt.setTextSize(14);
        col.addView(tt);

        int W = getResources().getDisplayMetrics().widthPixels;
        int per = 6, g = dp(8);
        int s = (W - 2 * pad - (per - 1) * g) / per;

        // --- any colour
        final float[] hsv = new float[3];
        Color.colorToHSV(start, hsv);
        final View preview = new View(this);
        final TextView hex = new TextView(this);
        hex.setTextColor(Color.WHITE);
        hex.setTextSize(15);
        hex.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout top = new LinearLayout(this);
        top.setGravity(Gravity.CENTER_VERTICAL);
        top.setPadding(0, dp(14), 0, dp(6));
        top.addView(preview, new LinearLayout.LayoutParams(dp(84), dp(84)));
        LinearLayout side = new LinearLayout(this);
        side.setOrientation(LinearLayout.VERTICAL);
        side.setPadding(dp(16), 0, 0, 0);
        side.addView(hex);
        TextView use = new TextView(this);
        use.setText("use this colour");
        use.setTextColor(Color.WHITE);
        use.setTextSize(16);
        use.setGravity(Gravity.CENTER);
        use.setPadding(dp(16), dp(10), dp(16), dp(10));
        LinearLayout.LayoutParams ulp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        ulp.topMargin = dp(8);
        side.addView(use, ulp);
        top.addView(side, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        col.addView(top);

        final android.widget.SeekBar hue = new android.widget.SeekBar(this);
        final android.widget.SeekBar sat = new android.widget.SeekBar(this);
        final android.widget.SeekBar val = new android.widget.SeekBar(this);
        final Runnable[] paint = new Runnable[1];
        paint[0] = () -> {
            int c = Color.HSVToColor(hsv);
            preview.setBackgroundColor(c);
            hex.setText(String.format(Locale.US, "#%06X", c & 0xFFFFFF));
            GradientDrawable ub = new GradientDrawable();
            ub.setColor(c);
            ub.setStroke(dp(2), Color.WHITE);
            use.setBackground(ub);
            float[] full = {hsv[0], 1f, 1f};
            sat.setProgressDrawable(bar(new int[]{Color.HSVToColor(new float[]{hsv[0], 0f, hsv[2]}),
                    Color.HSVToColor(new float[]{hsv[0], 1f, hsv[2]})}));
            val.setProgressDrawable(bar(new int[]{Color.BLACK, Color.HSVToColor(new float[]{hsv[0], hsv[1], 1f})}));
            hue.setThumbTintList(android.content.res.ColorStateList.valueOf(Color.HSVToColor(full)));
        };
        int[] rainbow = new int[7];
        for (int i = 0; i < 7; i++) rainbow[i] = Color.HSVToColor(new float[]{i * 60f, 1f, 1f});
        hue.setProgressDrawable(bar(rainbow));
        hue.setMax(360);
        sat.setMax(100);
        val.setMax(100);
        hue.setProgress(Math.round(hsv[0]));
        sat.setProgress(Math.round(hsv[1] * 100));
        val.setProgress(Math.round(hsv[2] * 100));
        android.widget.SeekBar.OnSeekBarChangeListener l = new android.widget.SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(android.widget.SeekBar b, int v, boolean user) {
                if (!user) return;
                if (b == hue) hsv[0] = v;
                else if (b == sat) hsv[1] = v / 100f;
                else hsv[2] = v / 100f;
                paint[0].run();
            }

            @Override
            public void onStartTrackingTouch(android.widget.SeekBar b) {
            }

            @Override
            public void onStopTrackingTouch(android.widget.SeekBar b) {
            }
        };
        String[] names = {"colour", "strength", "brightness"};
        android.widget.SeekBar[] bars = {hue, sat, val};
        for (int i = 0; i < 3; i++) {
            TextView n = new TextView(this);
            n.setText(names[i]);
            n.setTextColor(DIM_TEXT);
            n.setTextSize(13);
            n.setPadding(0, dp(10), 0, dp(2));
            col.addView(n);
            bars[i].setOnSeekBarChangeListener(l);
            bars[i].setThumbTintList(android.content.res.ColorStateList.valueOf(Color.WHITE));
            bars[i].setPadding(dp(14), dp(8), dp(14), dp(8));
            col.addView(bars[i], new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(44)));
        }
        paint[0].run();
        use.setOnClickListener(v -> {
            dlg.dismiss();
            cb.picked(Color.HSVToColor(hsv));
        });

        // --- ready-made colours
        TextView rt = new TextView(this);
        rt.setText("READY-MADE");
        rt.setTextColor(DIM_TEXT);
        rt.setTextSize(14);
        rt.setPadding(0, dp(22), 0, dp(4));
        col.addView(rt);
        List<Integer> colors = new ArrayList<>();
        if (allowDefault) colors.add(null);
        for (int c : PALETTE) colors.add(c);
        for (int c : MORE_COLORS) colors.add(c);
        colors.addAll(AccentColors.extra(colors)); // Windows 10 Mobile accent colours too
        colors = new ArrayList<>(AccentColors.byFamily(colors)); // blues together, reds together...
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
                d.setText(pickerDefaultName != null ? pickerDefaultName : "auto");
                d.setTextColor(pickerDefaultFill != null ? NothingLook.ink() : Color.WHITE);
                d.setTextSize(13);
                d.setGravity(Gravity.CENTER);
                GradientDrawable bd = new GradientDrawable();
                if (pickerDefaultFill != null) bd.setColor(pickerDefaultFill);
                bd.setStroke(dp(2), Color.WHITE);
                d.setBackground(bd);
                sw = d;
            } else {
                sw = new View(this);
                GradientDrawable bd = new GradientDrawable();
                bd.setColor(c);
                if (c == start) bd.setStroke(dp(3), c == 0xFFFFFFFF ? accent : Color.WHITE);
                else if (c == Color.BLACK) bd.setStroke(dp(1), 0xFF444444);
                sw.setBackground(bd);
            }
            sw.setOnClickListener(v -> {
                dlg.dismiss();
                cb.picked(c);
            });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(s, s);
            lp.setMargins(0, 0, i % per == per - 1 ? 0 : g, g);
            row.addView(sw, lp);
        }

        TextView cancel = new TextView(this);
        cancel.setText("cancel");
        cancel.setTextColor(DIM_TEXT);
        cancel.setTextSize(16);
        cancel.setPadding(0, dp(18), 0, dp(10));
        cancel.setOnClickListener(v -> dlg.dismiss());
        col.addView(cancel);

        dlg.setContentView(sv);
        dlg.show();
        CardMotion.rise(sv);
    }

    /** A rounded horizontal colour strip used as a slider track. */
    Drawable bar(int[] colors) {
        GradientDrawable d = new GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT, colors);
        d.setCornerRadius(dp(14));
        d.setStroke(dp(1), 0x44FFFFFF);
        return d;
    }

    // ------------------------------------------------------------------ settings

    void showSettings() {
        hideKeyboard();
        final Dialog dlg = new Dialog(this, android.R.style.Theme_Black_NoTitleBar);
        final ScrollView sv = new ScrollView(this);
        sv.setBackgroundColor(Color.BLACK);
        dlg.setContentView(sv);
        settingsCat = null;
        // back from a category returns to the category list first
        dlg.setOnKeyListener((d, code, ev) -> {
            if (code != android.view.KeyEvent.KEYCODE_BACK || settingsCat == null) return false;
            if (ev.getAction() == android.view.KeyEvent.ACTION_UP) openSettingsCategory(null);
            return true;
        });
        fillSettings(dlg, sv);
        dlg.show();
        CardMotion.rise(sv);
    }

    /** Which settings category is open; null = the list of categories. */
    String settingsCat;

    void openSettingsCategory(String cat) {
        settingsCat = SettingsGroups.valid(cat);
        if (settingsDlg == null || settingsSv == null) return;
        fillSettings(settingsDlg, settingsSv);
        settingsSv.scrollTo(0, 0);
        CardMotion.rise(settingsSv);
    }

    Dialog settingsDlg;
    ScrollView settingsSv;

    void refreshSettings() {
        if (settingsDlg != null && settingsDlg.isShowing()) fillSettings(settingsDlg, settingsSv);
    }

    void fillSettings(final Dialog dlg, final ScrollView sv) {
        settingsDlg = dlg;
        settingsSv = sv;
        sv.removeAllViews();
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(dp(22), dp(18), dp(22), dp(40));
        sv.addView(col);

        TextView app = new TextView(this);
        app.setText(settingsCat == null ? "FENÊTRES · Made by Ludwig Stephan Toussaint" : "SETTINGS");
        app.setTextColor(NothingLook.accentOr(accent)); // the theme's accent (red in the nothing style)
        app.setTextSize(14);
        app.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        col.addView(app);
        TextView title = new TextView(this);
        title.setText(settingsCat == null ? "settings" : settingsCat);
        title.setTextColor(Color.WHITE);
        title.setTextSize(46);
        title.setTypeface(Typeface.create("sans-serif-light", Typeface.NORMAL));
        title.setPadding(0, 0, 0, dp(12));
        col.addView(title);

        final Runnable refresh = () -> fillSettings(dlg, sv);

        if (settingsCat == null) {
            for (SettingsGroups.Group g : SettingsGroups.GROUPS) {
                final String name = g.getName();
                settingsRow(col, name, g.getSummary(), 0, () -> openSettingsCategory(name));
            }
        }

        settingsItem(col, "colour from album cover", albumAccent
                ? "on, tiles take the colour of the song playing" : "off, tiles keep your accent", 0, () -> {
            albumAccent = !albumAccent;
            sp.edit().putBoolean("albumAccent", albumAccent).apply();
            lastAccentArt = null;
            updateSongAccent(albumAccent && np.title() != null ? np.art() : null);
            if (!albumAccent && songAccent == 0 && accent != sp.getInt("accent", PALETTE[5])) {
                accent = sp.getInt("accent", PALETTE[5]);
                autoColors.clear();
                repaintTiles();
            }
            refresh.run();
        });
        final boolean you = MaterialYou.INSTANCE.enabled(sp);
        settingsItem(col, "material you accent", you ? "on, the accent follows your wallpaper"
                : "off. tap to take the accent from your wallpaper", 0, () -> {
            boolean on = !MaterialYou.INSTANCE.enabled(sp);
            sp.edit().putBoolean(MaterialYou.PREF, on).apply();
            if (on && MaterialYou.INSTANCE.color(this) == null) {
                Toast.makeText(this, "this phone doesn't share its wallpaper colour", Toast.LENGTH_SHORT).show();
            }
            if (on && MaterialYou.INSTANCE.sync(this, sp, PALETTE[5])) {
                accent = sp.getInt("accent", PALETTE[5]);
                songAccent = 0;
                lastAccentArt = null;
                autoColors.clear();
                applyBackground();
                rebuildStart();
                rebuildAll();
            }
            refresh.run();
        });
        if (NothingLook.getEnabled()) {
            // the nothing styles have their own accent (red by default), picked here (Ludwig)
            final boolean picked = sp.contains("nothingAccent");
            settingsItem(col, "accent colour", picked ? "nothing style accent. tap to change" : "nothing red. tap to change",
                    NothingLook.RED, () -> {
                        pickerDefaultName = "red";
                        pickerDefaultFill = NothingLook.DEFAULT_RED;
                        try {
                            showColorPicker("accent colour", true, NothingLook.RED, c -> {
                                NothingLook.setAccent(sp, c);
                                rebuildStart();
                                CrashGuard.safe("app list", this::rebuildAll);
                                refresh.run();
                            });
                        } finally {
                            pickerDefaultName = null;
                            pickerDefaultFill = null;
                        }
                    });
        } else
        settingsItem(col, "accent colour", you ? "from your wallpaper. picking one turns material you off" : "tap to change",
                sp.getInt("accent", PALETTE[5]), () ->
                showColorPicker("accent colour", false, c -> {
                    sp.edit().putBoolean(MaterialYou.PREF, false).apply();
                    accent = c;
                    songAccent = 0;
                    lastAccentArt = null;
                    sp.edit().putInt("accent", accent).apply();
                    autoColors.clear();
                    applyBackground();
                    rebuildStart();
                    rebuildAll();
                    animateTilesIn();
                    refresh.run();
                }));

        int wi = 0;
        for (int k = 0; k < WALL_KEYS.length; k++) if (WALL_KEYS[k].equals(wall)) wi = k;
        settingsItem(col, "background", WALL_NAMES[wi] + (glass ? "" : ". glass tile style looks best on it"), 0, () -> {
            List<String> labels = new ArrayList<>();
            List<Runnable> acts = new ArrayList<>();
            int sel = -1;
            for (int k = 0; k < WALL_KEYS.length; k++) {
                final String key = WALL_KEYS[k];
                if (key.equals(wall)) sel = k;
                labels.add(WALL_NAMES[k]);
                if (key.equals("picture")) {
                    acts.add(() -> {
                        if (new File(getFilesDir(), "background.jpg").exists()) setWall("picture");
                        else pickPicture();
                    });
                } else {
                    acts.add(() -> setWall(key));
                }
            }
            labels.add("choose a new picture...");
            acts.add(this::pickPicture);
            showMenu("background", labels, acts, sel);
        });

        final String[] styleNames = {"windows, flat rectangular tiles", "glass, frosted see-through tiles",
                "modern, rounded tiles in their full colour", "wallpaper in tiles, your background shows only through the tiles",
                "nothing dark, grey tiles, dot clock", "nothing light, white tiles, dot clock",
                "nothing dark rectangular, flat grey tiles", "nothing light rectangular, flat white tiles"};
        final int styleNow = NothingLook.getEnabled() ? 4 + (NothingLook.getSquare() ? 2 : 0) + (NothingLook.getLight() ? 1 : 0)
                : glass ? 1 : modern ? 2 : windowTiles ? 3 : 0;
        settingsItem(col, "tile style", styleNames[styleNow], 0, () -> {
            // one list, one tap (Ludwig: cycling through every style took too many taps)
            List<String> labels = new ArrayList<>();
            List<Runnable> acts = new ArrayList<>();
            for (int i = 0; i < styleNames.length; i++) {
                final int pick = i;
                labels.add(styleNames[i].substring(0, styleNames[i].indexOf(',')));
                acts.add(() -> {
                    CrashGuard.safe("tile style", () -> setTileStyle(pick));
                    refresh.run();
                });
            }
            showMenu("tile style", labels, acts, styleNow);
        });

        final boolean amoled = TileLook.INSTANCE.amoled(wall, glass, tileAlpha);
        settingsItem(col, "amoled black", amoled ? "on, pure black with solid tiles (windows phone 8)"
                : "off. tap for pure black with solid tiles", 0, () -> {
            if (amoled) {
                String back = sp.getString("wallBeforeAmoled", "black");
                if ("system".equals(back)) back = "black";
                tileAlpha = sp.getInt("tileSeeBeforeAmoled", 70);
                sp.edit().putInt("tileSee", tileAlpha).apply();
                setWall(back);
            } else {
                sp.edit().putString("wallBeforeAmoled", wall).putInt("tileSeeBeforeAmoled", tileAlpha)
                        .putInt("tileSee", 100).putBoolean("glass", false).putBoolean("modern", false)
                        .putBoolean("windowTiles", false).putBoolean("nothing", false).putBoolean("nothingLight", false).apply();
                NothingLook.setEnabled(false);
                NothingLook.setLight(false);
                NothingLook.setSquare(false);
                tileAlpha = 100;
                glass = false;
                modern = false;
                windowTiles = false;
                setWall("black");
            }
            rebuildStart();
            CrashGuard.safe("app list", this::rebuildAll);
            refresh.run();
        });
        int ai = 0;
        for (int k = 0; k < TileLook.INSTANCE.getALPHAS().length; k++) if (TileLook.INSTANCE.getALPHAS()[k] == tileAlpha) ai = k;
        settingsItem(col, "tile transparency", TileLook.INSTANCE.getALPHA_NAMES()[ai]
                + ("black".equals(wall) ? ". shows on a picture or wallpaper background" : ""), 0, () -> {
            List<String> labels = new ArrayList<>();
            List<Runnable> acts = new ArrayList<>();
            int sel = -1;
            int[] al = TileLook.INSTANCE.getALPHAS();
            for (int k = 0; k < al.length; k++) {
                final int pct = al[k];
                if (pct == tileAlpha) sel = k;
                labels.add(TileLook.INSTANCE.getALPHA_NAMES()[k]);
                acts.add(() -> {
                    tileAlpha = pct;
                    sp.edit().putInt("tileSee", pct).apply();
                    repaintTiles();
                    refresh.run();
                });
            }
            showMenu("tile transparency", labels, acts, sel);
        });

        settingsItem(col, "dock", dockOn ? "on, search and two apps at the bottom. long-press an app to change it" : "off", 0, () -> {
            dockOn = !dockOn;
            sp.edit().putBoolean("dock", dockOn).apply();
            rebuildStart();
            refresh.run();
        });

        settingsItem(col, "tile colours", mixed ? "windows phone: built-in apps use the accent, other apps their brand colour"
                : customColors.isEmpty() ? "same colour for all tiles (accent colour)"
                : "accent colour, " + customColors.size() + " with their own colour", 0, () -> {
            List<String> labels = new ArrayList<>();
            List<Runnable> acts = new ArrayList<>();
            labels.add("same colour for all tiles");
            acts.add(() -> {
                mixed = false;
                sp.edit().putBoolean("mixed", false).apply();
                customColors.clear();
                saveCustomColors();
                autoColors.clear();
                rebuildStart();
                rebuildAll();
                refresh.run();
            });
            labels.add("windows phone: accent for built-in apps, brand colour for the rest");
            acts.add(() -> {
                mixed = true;
                sp.edit().putBoolean("mixed", true).apply();
                autoColors.clear();
                rebuildStart();
                rebuildAll();
                refresh.run();
            });
            showMenu("tile colours", labels, acts, mixed ? 1 : customColors.isEmpty() ? 0 : -1);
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
        if (NothingLook.getEnabled()) {
            boolean lineOn = LineIcons.on(sp);
            settingsItem(col, "line icons", packOn ? "your icon pack is used. pick none to get line icons"
                    : lineOn ? "on, thin white line icons" : "off, filled white icons", 0, () -> {
                LineIcons.set(sp, !LineIcons.on(sp));
                rebuildStart();
                rebuildAll();
                refresh.run();
            });
        }

        final java.util.Map<String, String> packs = IconPack.installed(pm);
        String packNow = sp.getString("iconPack", null);
        settingsItem(col, "icon pack", packNow != null && packs.containsKey(packNow) ? packs.get(packNow)
                : packs.isEmpty() ? "none installed. get one from the play store" : "none", 0, () -> {
            if (packs.isEmpty()) {
                Intent i = new Intent(Intent.ACTION_VIEW, Uri.parse("market://search?q=icon%20pack&c=apps"))
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                try {
                    startActivity(i);
                } catch (Exception ex) {
                    Toast.makeText(this, "no store app found", Toast.LENGTH_SHORT).show();
                }
                return;
            }
            final List<String> ids = new ArrayList<>(), names = new ArrayList<>();
            ids.add(null);
            names.add("none (app icons)");
            for (java.util.Map.Entry<String, String> en : packs.entrySet()) {
                ids.add(en.getKey());
                names.add(en.getValue() + " on all tiles");
            }
            List<Runnable> acts = new ArrayList<>();
            for (int i = 0; i < ids.size(); i++) {
                final int k = i;
                acts.add(() -> {
                    if (ids.get(k) == null) sp.edit().remove("iconPack").apply();
                    else {
                        sp.edit().putString("iconPack", ids.get(k)).apply();
                        // every tile follows the pack; the tiles' own icon choices are kept for "undo"
                        IconPackAll.INSTANCE.applyToAll(sp);
                    }
                    if (ids.get(k) != null && whiteIcons) {
                        // packs are drawn in colour: show them as they are
                        whiteIcons = false;
                        sp.edit().putBoolean("whiteIcons", false).apply();
                    }
                    loadApps();
                    rebuildStart();
                    rebuildAll();
                    refresh.run();
                });
            }
            if (IconPackAll.INSTANCE.canUndo(sp)) {
                names.add("undo: bring back my own tile icons");
                acts.add(() -> {
                    IconPackAll.INSTANCE.undo(sp);
                    glyphCache.clear();
                    rebuildStart();
                    rebuildAll();
                    refresh.run();
                });
            }
            showMenu("icon pack", names, acts, Math.max(0, ids.indexOf(sp.getString("iconPack", null))));
        });

        settingsItem(col, "tiles per row", cols + " small tiles"
                + (cols == 6 ? " (windows 10 mobile)" : cols == 4 ? " (windows phone 8)" : ""), 0, () -> {
            List<String> labels = new ArrayList<>();
            List<Runnable> acts = new ArrayList<>();
            int[] opts = TileGrid.INSTANCE.getCOLUMN_CHOICES();
            int selC = -1;
            for (final int n : opts) {
                if (n == cols) selC = labels.size();
                labels.add(n + " small tiles" + (n == 4 ? ", big tiles" : n == 6 ? ", like windows 10 mobile" : ", most tiles"));
                acts.add(() -> {
                    cols = n;
                    sp.edit().putInt("cols", cols).apply();
                    rebuildStart();
                    animateTilesIn();
                    refresh.run();
                });
            }
            showMenu("tiles per row", labels, acts, selC);
        });

        settingsItem(col, "live tile motion", motion ? "on, tiles slide like windows phone" : "off, tiles stay still", 0, () -> {
            motion = !motion;
            sp.edit().putBoolean("motion", motion).apply();
            if (!motion) resetLives();
            refresh.run();
        });
        settingsItem(col, "tile turn animation", WpMotion.getEnabled()
                ? "on, tiles turn in like windows phone when start opens" : "off, tiles just appear", 0, () -> {
            boolean on = !WpMotion.getEnabled();
            WpMotion.setEnabled(on);
            sp.edit().putBoolean("tilesTurn", on).apply();
            if (on) animateTilesIn(); else tilesBackIn();
            refresh.run();
        });
        settingsItem(col, "background parallax", Parallax.getEnabled()
                ? "on, the background drifts slowly as you scroll" : "off, the background stays still", 0, () -> {
            boolean on = !Parallax.getEnabled();
            Parallax.setEnabled(on);
            sp.edit().putBoolean("parallax", on).apply();
            parallax();
            refresh.run();
        });
        settingsItem(col, "thin tile font", TileFont.getEnabled()
                ? "on, thin segoe style text on tiles" : "off, android font on tiles", 0, () -> {
            boolean on = !TileFont.getEnabled();
            TileFont.setEnabled(on);
            sp.edit().putBoolean("thinFont", on).apply();
            rebuildStart();
            refresh.run();
        });
        settingsItem(col, "slide time", "every " + slideSec + " seconds", 0, () -> {
            List<String> labels = new ArrayList<>();
            List<Runnable> acts = new ArrayList<>();
            int selected = -1;
            for (final int sec : SLIDE_SECONDS) {
                if (sec == slideSec) selected = labels.size();
                labels.add(sec + " seconds");
                acts.add(() -> setSlideSec(sec));
            }
            if (selected < 0) selected = labels.size();
            labels.add(selected == labels.size() ? "custom: " + slideSec + " seconds" : "custom...");
            acts.add(this::askCustomSeconds);
            showMenu("slide time", labels, acts, selected);
        });
        settingsItem(col, "album covers",
                !hasAudioAccess() ? "show your albums on the music tile when nothing plays. tap to allow"
                        : covers ? "on, shown on the music tile when nothing plays" : "off", 0, () -> {
            if (!hasAudioAccess()) {
                covers = true;
                sp.edit().putBoolean("covers", true).apply();
                askAudio();
                return;
            }
            covers = !covers;
            sp.edit().putBoolean("covers", covers).apply();
            if (!covers) {
                for (Live l : lives) if (l.pin.key.equals(MUSIC)) showPage(l, 0, false);
                if (musicIdle && musicArtFull != null) musicArtFull.setImageBitmap(lastArt);
            }
            refresh.run();
        });

        settingsItem(col, "weather city", weather.hasPlace() ? weather.city() : "not set. tap to choose", 0, () -> {
            showCityPicker();
        });
        settingsItem(col, "temperature", weather.fahrenheit() ? "°F" : "°C", 0, () -> {
            weather.setFahrenheit(!weather.fahrenheit());
            weather.refresh(true, this::updateWeather);
            refresh.run();
        });
        settingsItem(col, "photos tile", isPinned(PHOTOS)
                ? (hasPhotoAccess() ? "pinned to start. tap to remove it" : "needs photo access. tap to allow")
                : "a slideshow of your pictures. tap to pin", 0, () -> {
            if (isPinned(PHOTOS) && hasPhotoAccess()) {
                for (int i = pins.size() - 1; i >= 0; i--) if (pins.get(i).key.equals(PHOTOS)) pins.remove(i);
                savePins();
                rebuildStart();
            } else if (hasPhotoAccess()) {
                pinSpecial(PHOTOS, 'w');
            } else {
                askPhotos();
            }
            refresh.run();
        });
        if (isPinned(PHOTOS) && hasPhotoAccess()) {
            settingsItem(col, "photos folder", sp.getString("photoBucketName", "all pictures"), 0, () -> {
                final List<String> ids = new ArrayList<>(), names = new ArrayList<>();
                ids.add(null);
                names.add("all pictures");
                try (Cursor c = getContentResolver().query(MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                        new String[]{MediaStore.Images.Media.BUCKET_ID, MediaStore.Images.Media.BUCKET_DISPLAY_NAME},
                        null, null, MediaStore.Images.Media.BUCKET_DISPLAY_NAME)) {
                    while (c != null && c.moveToNext()) {
                        String id = c.getString(0);
                        if (id == null || ids.contains(id)) continue;
                        ids.add(id);
                        names.add(c.getString(1) == null ? "folder" : c.getString(1));
                    }
                } catch (Exception ignored) {
                }
                List<Runnable> acts = new ArrayList<>();
                for (int i = 0; i < ids.size(); i++) {
                    final int k = i;
                    acts.add(() -> {
                        if (ids.get(k) == null) sp.edit().remove("photoBucket").remove("photoBucketName").apply();
                        else sp.edit().putString("photoBucket", ids.get(k)).putString("photoBucketName", names.get(k)).apply();
                        photoIds = null;
                        for (Live l : lives) if (l.photos) loadPhoto(l, l.idx, null);
                        refresh.run();
                    });
                }
                String cur = sp.getString("photoBucket", null);
                showMenu("photos folder", names, acts, Math.max(0, ids.indexOf(cur)));
            });
        }
        final boolean glanceOn = sp.getBoolean("glance", false);
        settingsItem(col, "glance screen", glanceOn
                ? "on. big clock and song when you wake the player"
                : "off. tap for a big clock and song when you wake the player", 0, () -> {
            boolean on = !sp.getBoolean("glance", false);
            sp.edit().putBoolean("glance", on).apply();
            GlanceActivity.setEnabled(this, on);
            if (on && Build.VERSION.SDK_INT >= 33
                    && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                askPermission(Manifest.permission.POST_NOTIFICATIONS, REQ_AUDIO + 10, "notifications");
            }
            if (on && Build.VERSION.SDK_INT >= 34) {
                android.app.NotificationManager nm = getSystemService(android.app.NotificationManager.class);
                if (nm != null && !nm.canUseFullScreenIntent()) {
                    Toast.makeText(this, "allow Metro to show full screen, then come back", Toast.LENGTH_LONG).show();
                    try {
                        startActivity(new Intent(Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT,
                                Uri.fromParts("package", getPackageName(), null)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
                    } catch (Exception ignored) {
                    }
                }
            }
            refresh.run();
        });
        settingsItem(col, "battery & volume tile", isPinned(SYSTEM) ? "pinned to start. tap to remove it"
                : "battery level and music volume. tap to pin", 0, () -> {
            if (isPinned(SYSTEM)) {
                for (int i = pins.size() - 1; i >= 0; i--) if (pins.get(i).key.equals(SYSTEM)) pins.remove(i);
                savePins();
                rebuildStart();
            } else {
                pinSpecial(SYSTEM, 'm');
            }
            refresh.run();
        });
        settingsItem(col, "widget tile", "put any android widget in a wide or large tile. tap to add", 0, () ->
                WidgetTiles.INSTANCE.pick(this));
        settingsItem(col, "notifications tile", isPinned(ME) ? "pinned to start. tap to remove it"
                : "your newest notifications. tap to pin", 0, () -> {
            if (isPinned(ME)) {
                for (int i = pins.size() - 1; i >= 0; i--) if (pins.get(i).key.equals(ME)) pins.remove(i);
                savePins();
                rebuildStart();
            } else {
                pinSpecial(ME, 'm');
                if (!np.hasAccess()) openListenerSettings();
            }
            refresh.run();
        });
        settingsItem(col, "clock tile", ClockNotif.on(sp)
                ? "shows your call while you're on the phone. tap for the plain clock"
                : "the plain clock. tap to show your calls on it", 0, () -> {
            boolean notif = !ClockNotif.on(sp);
            ClockNotif.setClassic(sp, !notif);
            for (Pin p : pins) {
                // the old clock can't be large: it goes back to wide
                if (p.key.equals(CLOCK) && !notif && p.size == 'l') {
                    p.size = 'w';
                    FreeGrid.anchorNext(CLOCK);
                }
            }
            savePins();
            rebuildStart();
            refresh.run();
        });
        settingsItem(col, "my teams tile", "all your teams: next matches and live scores. tap to pin", 0,
                () -> SportTile.INSTANCE.pinMenu(this));
        settingsItem(col, "weather tile", isPinned(WeatherTile.KEY)
                ? "pinned to start. tap to remove it"
                : "big weather icon, the next 5 days on the back. tap to pin", 0, () -> {
            if (isPinned(WeatherTile.KEY)) {
                for (int i = pins.size() - 1; i >= 0; i--) if (pins.get(i).key.equals(WeatherTile.KEY)) pins.remove(i);
                savePins();
                rebuildStart();
            } else {
                pinSpecial(WeatherTile.KEY, 'm');
                if (!weather.hasPlace()) showCityPicker();
            }
            refresh.run();
        });
        settingsItem(col, "arcade tile", isPinned(ArcadeTile.KEY)
                ? "pinned to start. tap to remove it"
                : "dot-matrix tile you play on: snake, tetris, pong and more. tap to pin", 0, () -> {
            if (isPinned(ArcadeTile.KEY)) {
                for (int i = pins.size() - 1; i >= 0; i--) if (pins.get(i).key.equals(ArcadeTile.KEY)) pins.remove(i);
                savePins();
                rebuildStart();
            } else {
                pinSpecial(ArcadeTile.KEY, 'l');
            }
            refresh.run();
        });
        settingsItem(col, "dot battery tile", isPinned(DotWidgets.BATTERY)
                ? "pinned to start. tap to remove it"
                : "nothing style battery in glyph dots. tap to pin", 0, () -> {
            if (isPinned(DotWidgets.BATTERY)) {
                for (int i = pins.size() - 1; i >= 0; i--) if (pins.get(i).key.equals(DotWidgets.BATTERY)) pins.remove(i);
                savePins();
                rebuildStart();
            } else {
                pinSpecial(DotWidgets.BATTERY, 'm');
            }
            refresh.run();
        });
        settingsItem(col, "steps tile", isPinned(DotWidgets.STEPS)
                ? (DotWidgets.stepsAllowed(this) ? "pinned to start. tap to remove it" : "needs physical activity access. tap to allow")
                : "today's steps in dot-matrix numbers. tap to pin", 0, () -> {
            if (isPinned(DotWidgets.STEPS) && DotWidgets.stepsAllowed(this)) {
                for (int i = pins.size() - 1; i >= 0; i--) if (pins.get(i).key.equals(DotWidgets.STEPS)) pins.remove(i);
                savePins();
                rebuildStart();
            } else {
                pinSpecial(DotWidgets.STEPS, 'm');
                if (!DotWidgets.stepsAllowed(this) && Build.VERSION.SDK_INT >= 29) {
                    askPermission(Manifest.permission.ACTIVITY_RECOGNITION, DotWidgets.REQ_STEPS, "physical activity");
                }
            }
            refresh.run();
        });
        settingsItem(col, "people tile", isPinned(PEOPLE)
                ? (PeopleTile.INSTANCE.allowed(this) ? "pinned to start. tap to remove it" : "needs contacts access. tap to allow")
                : "your contacts' photos, shuffling. tap to pin", 0, () -> {
            if (isPinned(PEOPLE) && PeopleTile.INSTANCE.allowed(this)) {
                for (int i = pins.size() - 1; i >= 0; i--) if (pins.get(i).key.equals(PEOPLE)) pins.remove(i);
                savePins();
                rebuildStart();
            } else {
                pinSpecial(PEOPLE, 'm');
                if (!PeopleTile.INSTANCE.allowed(this)) askPermission(Manifest.permission.READ_CONTACTS, REQ_CONTACTS, "contacts");
            }
            refresh.run();
        });
        settingsItem(col, "notifications on tiles", !np.hasAccess() ? "needs notification access. tap to set it up"
                : notifTiles ? "on, app tiles flip to show new messages" : "off", 0, () -> {
            if (!np.hasAccess()) {
                openListenerSettings();
                return;
            }
            notifTiles = !notifTiles;
            sp.edit().putBoolean("notifTiles", notifTiles).apply();
            if (!notifTiles) for (Live l : lives) if (l.notif != null) showPage(l, 0, false);
            refresh.run();
        });
        settingsItem(col, "notification counts", badges ? "on, shown on app tiles" : "off", 0, () -> {
            badges = !badges;
            sp.edit().putBoolean("badges", badges).apply();
            updateBadges();
            refresh.run();
        });

        final boolean access = np.hasAccess();
        String npValue = !access ? "controls work. tap to set up song info for every player"
                : isPinned(MUSIC) ? "on and pinned to start" : "on. tap to pin it to start";
        settingsItem(col, "now playing tile", npValue, 0, () -> {
            if (!access) {
                showMusicSetup();
            } else if (isPinned(MUSIC)) {
                String who = np.title() != null ? appName(np.pkg()) : null;
                Toast.makeText(this, who == null || who.isEmpty()
                        ? "song info is on. play a song and your player's tile shows it"
                        : "song info is on. playing in " + who, Toast.LENGTH_LONG).show();
            } else if (!isPinned(MUSIC)) {
                pins.add(0, new Pin(MUSIC, 'w'));
                savePins();
                rebuildStart();
                refresh.run();
            }
        });
        final boolean round = sp.getBoolean("roundMusicButtons", true);
        settingsItem(col, "music buttons", round ? "round, like Windows Phone" : "classic", 0, () -> {
            sp.edit().putBoolean("roundMusicButtons", !round).apply();
            rebuildStart();
            refresh.run();
        });
        settingsItem(col, "back up layout", "save tiles, colours, background and settings to a file", 0,
                this::pickBackupFile);
        settingsItem(col, "back up to Google Drive", "save the backup straight into your Drive", 0,
                () -> DriveBackup.backUp(this, sp, this::pickBackupFile));
        settingsItem(col, "restore from Google Drive", "pick a backup saved in your Drive", 0,
                () -> DriveBackup.restore(this, REQ_RESTORE));
        settingsItem(col, "share backup", "send the backup file to any app", 0,
                () -> DriveBackup.share(this, sp));
        settingsItem(col, "restore layout", "load a backup file", 0, () -> {
            Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                    .setType("*/*");
            try {
                startActivityForResult(i, REQ_RESTORE);
            } catch (Exception ex) {
                Toast.makeText(this, "no file picker found", Toast.LENGTH_SHORT).show();
            }
        });

        settingsItem(col, "reset start screen", "back to the default tiles", 0, () -> {
            dlg.dismiss();
            exitEdit();
            defaultPins();
            savePins();
            // a reset brings back the default windows phone colours (brand colours for your apps)
            mixed = true;
            sp.edit().putBoolean("mixed", true).apply();
            autoColors.clear();
            rebuildStart();
            rebuildAll();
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
        settingsItem(col, "home assistant", HomeAssistant.configured(this)
                ? "connected to " + HomeAssistant.url(this) + ". tap to change"
                : "show open doors and lights on its tile. tap to connect", 0, this::askHomeAssistant);
        settingsItem(col, "immich", ImmichTile.status(this), 0, () -> ImmichTile.setup(this));
        settingsItem(col, "calendar on the clock", Agenda.allowed(this)
                ? "on. today's events slide in on the clock tile"
                : "off. tap to allow calendar access", 0, () -> {
            if (!Agenda.allowed(this)) askPermission(Manifest.permission.READ_CALENDAR, REQ_CALENDAR, "calendar");
        });
        settingsItem(col, "check for updates", updateStatus != null ? updateStatus
                : "you have build " + Updater.installedBuild(this) + ". tap to look on github", 0, this::checkForUpdates);
        settingsItem(col, "about", "Fenêtres " + version + "\nMade by Ludwig Stephan Toussaint", 0, null);
        if (safeMode) settingsItem(col, "safe mode", "on after a crash: tiles are plain. tap to start normally again", 0, () -> {
            CrashGuard.tryNormal(this);
            recreate();
        });
        final String lastError = CrashGuard.lastError(this);
        if (lastError != null) {
            String firstLines = lastError.length() > 160 ? lastError.substring(0, 160) + "…" : lastError;
            settingsItem(col, "last error", firstLines + "\ntap to copy it (and clear it), then send it to fix it", 0, () -> {
                try {
                    android.content.ClipboardManager cb = (android.content.ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
                    if (cb != null) cb.setPrimaryClip(android.content.ClipData.newPlainText("Fenêtres error", lastError));
                    CrashGuard.clear(this);
                    Toast.makeText(this, "error copied and cleared", Toast.LENGTH_SHORT).show();
                } catch (Exception ignored) {
                }
            });
        }
    }

    // ------------------------------------------------------------------ updates

    String updateStatus;     // shown under "check for updates" while checking or downloading
    boolean updateBusy;
    BroadcastReceiver updateReceiver;

    void setUpdateStatus(String s, boolean finished) {
        updateStatus = s;
        if (finished) {
            updateBusy = false;
            Toast.makeText(this, s, Toast.LENGTH_SHORT).show();
        }
        refreshSettings();
    }

    void checkForUpdates() {
        if (updateBusy) return;
        Updater.forgetOldToken(this);
        updateBusy = true;
        setUpdateStatus("looking on github…", false);
        final long mine = Updater.installedBuild(this);
        Updater.check((build, url, error) -> {
            updateBusy = false;
            if (build < 0) {
                setUpdateStatus("couldn't reach github (" + error + "). tap to try again", false);
            } else if (build <= mine || url == null) {
                setUpdateStatus("you're up to date, build " + mine, false);
            } else {
                setUpdateStatus("build " + build + " is out. you have " + mine, false);
                List<String> labels = new ArrayList<>();
                List<Runnable> acts = new ArrayList<>();
                labels.add("download and install");
                acts.add(() -> installUpdate(url));
                labels.add("not now");
                acts.add(() -> { });
                showMenu("build " + build + " is available", labels, acts);
            }
        });
    }

    void installUpdate(String url) {
        // Android needs "install unknown apps" allowed for Fenêtres once
        if (Build.VERSION.SDK_INT >= 26 && !pm.canRequestPackageInstalls()) {
            Toast.makeText(this, "allow Fenêtres to install apps, then tap update again", Toast.LENGTH_LONG).show();
            try {
                startActivity(new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                        Uri.parse("package:" + getPackageName())));
            } catch (Exception ignored) {
            }
            return;
        }
        if (updateBusy) return;
        updateBusy = true;
        if (updateReceiver == null) updateReceiver = Updater.listen(this, this::setUpdateStatus);
        setUpdateStatus("downloading…", false);
        Updater.install(this, url, this::setUpdateStatus);
    }

    /** Lets you pick where to save a backup file (any folder, or Drive from the picker's menu). */
    void pickBackupFile() {
        String day = new SimpleDateFormat("yyyy-MM-dd", java.util.Locale.ROOT).format(new Date());
        Intent i = new Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                .setType("application/json").putExtra(Intent.EXTRA_TITLE, "fenetres-backup-" + day + ".json");
        try {
            startActivityForResult(i, REQ_BACKUP);
        } catch (Exception ex) {
            Toast.makeText(this, "no file picker found", Toast.LENGTH_SHORT).show();
        }
    }

    void settingsItem(LinearLayout col, String title, String value, int swatch, final Runnable action) {
        // only the settings of the open category (the first page lists the categories)
        if (!SettingsGroups.shows(settingsCat, title)) return;
        settingsRow(col, title, value, swatch, action);
    }

    void settingsRow(LinearLayout col, String title, String value, int swatch, final Runnable action) {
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
        v.setTextColor(action == null ? DIM_TEXT : NothingLook.accentOr(accent)); // nothing style: red; else the live accent, so it follows the album cover like the tiles (Ludwig)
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

    void pinSpecial(String key, char size) {
        if (isPinned(key)) return;
        pins.add(Math.min(2, pins.size()), new Pin(key, size));
        savePins();
        rebuildStart();
    }

    void pickPicture() {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                .setType("image/*");
        try {
            startActivityForResult(i, REQ_PICTURE);
        } catch (Exception ex) {
            Toast.makeText(this, "no picture picker found", Toast.LENGTH_SHORT).show();
        }
    }

    void askPhotos() {
        String perm = Build.VERSION.SDK_INT >= 33
                ? Manifest.permission.READ_MEDIA_IMAGES : Manifest.permission.READ_EXTERNAL_STORAGE;
        askPermission(perm, REQ_PHOTOS, "photos and videos");
    }

    @Override
    public void onRequestPermissionsResult(int req, String[] perms, int[] results) {
        super.onRequestPermissionsResult(req, perms, results);
        if (req == REQ_PHOTOS && results.length > 0 && results[0] == PackageManager.PERMISSION_GRANTED) {
            photoIds = null;
            pinSpecial(PHOTOS, 'w');
            refreshSettings();
        }
        if (req == DotWidgets.REQ_STEPS) {
            rebuildStart();
            refreshSettings();
        }
        if (req == REQ_CONTACTS) {
            rebuildStart();
            if (!query().isEmpty()) rebuildAll();
            refreshSettings();
        }
        if (req == REQ_CALENDAR) {
            rebuildStart();
            refreshSettings();
        }
        if (req == REQ_AUDIO) {
            albumIds = null;
            refreshSettings();
        }
        if (req == REQ_PHOTOS) {
            photoIds = null;
            rebuildStart();
            refreshSettings();
        }
        if (req == 41) { // photo access asked from the Immich card (ImmichTile.kt)
            ImmichTile.onPhotoAccess(this);
            refreshSettings();
        }
    }

    @Override
    protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (WidgetTiles.INSTANCE.onResult(this, req, res, data)) return;
        if (res != RESULT_OK || data == null || data.getData() == null) return;
        final Uri uri = data.getData();
        if (req == REQ_PICTURE) {
            final int W = getResources().getDisplayMetrics().widthPixels;
            final int H = getResources().getDisplayMetrics().heightPixels;
            bg.execute(() -> {
                boolean ok = false;
                try {
                    BitmapFactory.Options o = new BitmapFactory.Options();
                    o.inJustDecodeBounds = true;
                    try (InputStream in = getContentResolver().openInputStream(uri)) {
                        BitmapFactory.decodeStream(in, null, o);
                    }
                    int sample = 1;
                    while (o.outWidth / (sample * 2) >= W * 1.2f && o.outHeight / (sample * 2) >= H * 1.2f) {
                        sample *= 2;
                    }
                    BitmapFactory.Options o2 = new BitmapFactory.Options();
                    o2.inSampleSize = sample;
                    Bitmap b;
                    try (InputStream in = getContentResolver().openInputStream(uri)) {
                        b = BitmapFactory.decodeStream(in, null, o2);
                    }
                    if (b != null) {
                        try (FileOutputStream out = new FileOutputStream(new File(getFilesDir(), "background.jpg"))) {
                            b.compress(Bitmap.CompressFormat.JPEG, 90, out);
                        }
                        ok = true;
                    }
                } catch (Exception ignored) {
                }
                final boolean done = ok;
                handler.post(() -> {
                    if (!done) {
                        Toast.makeText(this, "couldn't open that picture", Toast.LENGTH_SHORT).show();
                        return;
                    }
                    wallBitmap = null; // decode the new picture
                    setWall("picture");
                    rebuildStart();
                    refreshSettings();
                });
            });
        } else if (req == REQ_BACKUP) {
            try {
                Backup.save(getContentResolver(), uri, sp, getFilesDir());
                Toast.makeText(this, "layout saved", Toast.LENGTH_SHORT).show();
            } catch (Exception e) {
                Toast.makeText(this, "couldn't save the backup", Toast.LENGTH_SHORT).show();
            }
        } else if (req == REQ_RESTORE) {
            try {
                Backup.load(getContentResolver(), uri, sp, getFilesDir());
                Toast.makeText(this, "layout restored", Toast.LENGTH_SHORT).show();
                if (settingsDlg != null) settingsDlg.dismiss();
                recreate();
            } catch (Exception e) {
                Toast.makeText(this, "that file isn't a Metro backup", Toast.LENGTH_SHORT).show();
            }
        }
    }

    /** Type a city, pick it from the results. */
    void showCityPicker() {
        final Dialog dlg = newOverlay();
        final LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(dp(24), dp(16), dp(24), dp(16));
        col.setClickable(true);

        TextView tt = new TextView(this);
        tt.setText("WEATHER");
        tt.setTextColor(DIM_TEXT);
        tt.setTextSize(14);
        col.addView(tt);
        TextView head = new TextView(this);
        head.setText("choose your city");
        head.setTextColor(Color.WHITE);
        head.setTextSize(26);
        head.setTypeface(Typeface.create("sans-serif-light", Typeface.NORMAL));
        head.setPadding(0, dp(4), 0, dp(10));
        col.addView(head);

        final EditText in = new EditText(this);
        in.setHint("city name");
        in.setHintTextColor(DIM_TEXT);
        in.setTextColor(Color.WHITE);
        in.setTextSize(18);
        in.setSingleLine(true);
        in.setBackgroundColor(CHROME);
        in.setPadding(dp(12), dp(10), dp(12), dp(10));
        in.setImeOptions(EditorInfo.IME_ACTION_SEARCH);
        col.addView(in);

        final LinearLayout results = new LinearLayout(this);
        results.setOrientation(LinearLayout.VERTICAL);
        results.setPadding(0, dp(8), 0, 0);
        col.addView(results);

        final Runnable go = () -> {
            String q = in.getText().toString().trim();
            if (q.length() < 2) return;
            results.removeAllViews();
            TextView wait = new TextView(this);
            wait.setText("searching...");
            wait.setTextColor(DIM_TEXT);
            wait.setTextSize(15);
            wait.setPadding(0, dp(8), 0, dp(8));
            results.addView(wait);
            weather.search(q, list -> {
                results.removeAllViews();
                if (list.isEmpty()) {
                    TextView none = new TextView(this);
                    none.setText("no city found. check the spelling or your WiFi");
                    none.setTextColor(DIM_TEXT);
                    none.setTextSize(15);
                    none.setPadding(0, dp(8), 0, dp(8));
                    results.addView(none);
                    return;
                }
                for (final Weather.Place p : list) {
                    TextView r = new TextView(this);
                    r.setText(p.name);
                    r.setTextColor(Color.WHITE);
                    r.setTextSize(19);
                    r.setTypeface(Typeface.create("sans-serif-light", Typeface.NORMAL));
                    r.setPadding(0, dp(9), 0, dp(9));
                    r.setOnClickListener(v -> {
                        InputMethodManager imm = (InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
                        if (imm != null) imm.hideSoftInputFromWindow(in.getWindowToken(), 0);
                        dlg.dismiss();
                        weather.setPlace(p);
                        if (!isPinned(CLOCK)) pinSpecial(CLOCK, 'w');
                        updateWeather();
                        weather.refresh(true, this::updateWeather);
                        refreshSettings();
                    });
                    results.addView(r);
                }
            });
        };
        in.setOnEditorActionListener((v, id, ev) -> {
            go.run();
            return true;
        });
        TextView btn = new TextView(this);
        btn.setText("search");
        btn.setTextColor(Color.WHITE);
        btn.setTextSize(20);
        btn.setGravity(Gravity.CENTER);
        btn.setBackgroundColor(accent);
        btn.setPadding(0, dp(10), 0, dp(10));
        btn.setOnClickListener(v -> go.run());
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        blp.topMargin = dp(10);
        col.addView(btn, 3, blp);

        ScrollView sv = new ScrollView(this);
        sv.addView(col);
        showOverlay(dlg, sv);
        in.requestFocus();
        if (dlg.getWindow() != null) {
            dlg.getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE
                    | WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        }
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
        CardMotion.rise(content);
    }

    void showMenu(String title, List<String> labels, final List<Runnable> actions) {
        showMenu(title, labels, actions, -1);
    }

    /** A Windows Phone style list menu; `selected` is drawn in the accent colour. Scrolls when long. */
    void showMenu(String title, List<String> labels, final List<Runnable> actions, int selected) {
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
            item.setTextColor(i == selected ? NothingLook.accentOr(accent) : Color.WHITE);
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
            item.animate().alpha(1f).translationX(0f).setStartDelay(30 + i * 18L).setDuration(180)
                    .setInterpolator(new DecelerateInterpolator(2f)).start();
        }
        ScrollView sv = new ScrollView(this);
        sv.setVerticalScrollBarEnabled(false);
        sv.addView(col);
        showOverlay(dlg, sv);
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

    static class HorizontalScrollViewCompat extends android.widget.HorizontalScrollView {
        HorizontalScrollViewCompat(Context c) {
            super(c);
        }
    }

    // ------------------------------------------------------------------ pager

    class Pager extends FrameLayout {
        float downX, downY, lastX;
        boolean paging;
        int pointerId = -1;
        VelocityTracker vt;
        float offset;
        float dragStartOffset; // where the pages were when the drag began
        int dragStartPage;     // and which page was showing
        ValueAnimator anim;
        final List<Rect> exclusion = new ArrayList<>(2);
        int exclusionY = -1;

        Pager(Context c) {
            super(c);
        }

        void applyOffset() {
            int w = getWidth();
            // Start in the middle, the app list on its right, the calendar on its left
            View start = getChildAt(0), list = getChildAt(1);
            start.setTranslationX(offset);
            // subtle parallax fade on the page being left
            float f = w == 0 ? 0 : -offset / w; // > 0 towards the apps, < 0 towards the calendar
            float fa = Math.min(1f, Math.abs(f));
            float fr = Math.max(0f, Math.min(1f, f));
            parallax();
            start.setAlpha(1f - 0.5f * fa);
            start.setScaleX(1f - 0.06f * fa);
            start.setScaleY(1f - 0.06f * fa);
            list.setAlpha(0.5f + 0.5f * fr);
            // the list header slides a little slower than the page for depth
            list.setTranslationX(offset + w + (1f - fr) * w * 0.12f);
            AppListMotion.follow(allList, allScroll, fr, w, headers.values()); // rows glide and rise in, letters fade in
            if (canvas != null && startScroll != null) {
                // the tiles turn away and fly back in with the finger, every time
                WpMotion.follow(canvas, startScroll.getScrollY(), startScroll.getHeight(), unit + gap, density, fa, editMode);
            }
            if (calPage != null) {
                float fl = Math.max(0f, Math.min(1f, -f));
                float fs = Math.max(0f, Math.min(1f, -f - 1f)); // on towards the sports page
                calPage.setAlpha(0.5f + 0.5f * fl - 0.5f * fs);
                calPage.setTranslationX(offset - w - (1f - fl) * w * 0.12f);
                if (sportPage != null) {
                    sportPage.setAlpha(0.5f + 0.5f * fs);
                    sportPage.setTranslationX(offset - 2 * w - (1f - fs) * w * 0.12f);
                }
            }
        }

        /** The calendar page (left of Start) is page -1, sports left of it is -2. */
        int minPage() {
            if (calPage == null) return 0;
            return sportPage != null ? -2 : -1;
        }

        @Override
        protected void onSizeChanged(int w, int h, int ow, int oh) {
            super.onSizeChanged(w, h, ow, oh);
            offset = -page * w;
            applyOffset();
            exclusionY = -1;
            keepEdgesForPaging(h / 2);
        }

        /** True while a finger drags the pages or they are gliding onto a page. */
        boolean busy() {
            return paging || (anim != null && anim.isRunning());
        }

        /** Pages sit exactly on the current page, whatever interrupted them. */
        void snapToRest() {
            if (busy()) return;
            float to = -page * (float) getWidth();
            if (offset != to) {
                offset = to;
                applyOffset();
            }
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
            boolean changed = p != page;
            page = p;
            if (changed) CrashGuard.safe("bars", () -> NothingLook.bars(getWindow(), p == 0));
            if (changed && p == -1 && calPage != null) calPage.refresh();
            if (changed && p == -2 && sportPage != null) sportPage.refresh();
            if (changed) applyPlayerTiles(); // bars only dance while Start is showing
            final float to = -p * (float) getWidth();
            if (anim != null) {
                anim.removeAllListeners();
                anim.cancel();
                anim = null;
            }
            final float dist = Math.abs(to - offset);
            if (!animate || dist < 1f) {
                offset = to;
                applyOffset();
                return;
            }
            float frac = Math.min(1f, dist / Math.max(1f, getWidth()));
            final ValueAnimator va = ValueAnimator.ofFloat(offset, to);
            va.setDuration((long) (Motion.PAGE_SETTLE_MIN_MS
                    + (Motion.PAGE_SETTLE_MAX_MS - Motion.PAGE_SETTLE_MIN_MS) * frac));
            va.setInterpolator(Motion.PAGE_SETTLE_INTERPOLATOR);
            va.addUpdateListener(a -> {
                offset = (float) a.getAnimatedValue();
                applyOffset();
            });
            va.addListener(new AnimatorListenerAdapter() {
                boolean cancelled;

                @Override
                public void onAnimationCancel(Animator an) {
                    cancelled = true;
                }

                @Override
                public void onAnimationEnd(Animator an) {
                    if (anim == va) anim = null;
                    if (!cancelled) { // always land exactly on the page
                        offset = to;
                        applyOffset();
                    }
                }
            });
            anim = va;
            va.start();
        }

        // ---- system back gesture: keep the screen edges for paging

        /** Switches the system back gesture off in a strip at both edges, around this height. */
        void keepEdgesForPaging(int centerY) {
            if (!Motion.EDGE_EXCLUDE_ENABLED || Build.VERSION.SDK_INT < 29) return;
            int w = getWidth(), h = getHeight();
            if (w == 0 || h == 0) return;
            if (exclusionY >= 0 && Math.abs(exclusionY - centerY) < dp(24)) return;
            exclusionY = centerY;
            int ew = Math.min(w / 4, dp(Motion.EDGE_EXCLUDE_WIDTH_DP));
            int eh = Math.min(h, dp(Motion.EDGE_EXCLUDE_HEIGHT_DP));
            int top = Math.max(0, Math.min(h - eh, centerY - eh / 2));
            exclusion.clear();
            exclusion.add(new Rect(0, top, ew, top + eh));
            exclusion.add(new Rect(w - ew, top, w, top + eh));
            setSystemGestureExclusionRects(exclusion);
        }

        @Override
        public boolean dispatchTouchEvent(MotionEvent ev) {
            // the strips move to where the finger is, ready for the next swipe from an edge
            if (ev.getActionMasked() == MotionEvent.ACTION_DOWN) keepEdgesForPaging((int) ev.getY());
            return super.dispatchTouchEvent(ev);
        }

        // ---- dragging

        private void beginPaging(MotionEvent ev, int idx) {
            paging = true;
            lastX = ev.getX(idx);
            dragStartOffset = offset; // a glide that is still running is caught right where it is
            dragStartPage = page;
            if (anim != null) {
                anim.removeAllListeners();
                anim.cancel();
                anim = null;
            }
            if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(true);
        }

        /** Lets go of the drag: past the threshold (or flicked) goes on, otherwise back to where it began. */
        private void endDrag(boolean up) {
            if (paging) {
                paging = false;
                float travelled = offset - dragStartOffset; // negative: dragged towards the next page
                float vx = 0;
                if (up && vt != null) {
                    vt.computeCurrentVelocity(1000);
                    vx = vt.getXVelocity();
                }
                int dir = travelled < 0 ? 1 : -1;
                boolean far = Math.abs(travelled) > getWidth() * Motion.PAGE_SWIPE_THRESHOLD;
                boolean flick = Math.abs(vx) > dp(Motion.PAGE_FLING_VELOCITY_DP)
                        && (vx < 0) == (travelled < 0) && Math.abs(travelled) > slop;
                int target = dragStartPage;
                if (far || flick) target = Math.max(minPage(), Math.min(1, dragStartPage + dir));
                setPage(target, true);
            } else if (!busy()) {
                snapToRest();
            }
            if (vt != null) {
                vt.recycle();
                vt = null;
            }
            pointerId = -1;
        }

        @Override
        public boolean onInterceptTouchEvent(MotionEvent ev) {
            // no page swipes while arranging or colouring tiles, or while skipping songs on the music tile
            if (dragging || editMode || musicSwipe) return false;
            switch (ev.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    downX = ev.getX();
                    downY = ev.getY();
                    paging = false;
                    pointerId = ev.getPointerId(0);
                    if (vt != null) vt.recycle();
                    vt = VelocityTracker.obtain();
                    vt.addMovement(ev);
                    break; // a glide in progress keeps going until the finger really starts a drag
                case MotionEvent.ACTION_MOVE: {
                    if (vt != null) vt.addMovement(ev);
                    int idx = ev.findPointerIndex(pointerId);
                    if (idx < 0) break;
                    float dx = ev.getX(idx) - downX;
                    float dy = ev.getY(idx) - downY;
                    if (!paging && Math.abs(dx) > slop && Math.abs(dx) > Math.abs(dy) * 1.5f) beginPaging(ev, idx);
                    break;
                }
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                    if (!paging) endDrag(false); // a tap or hold never leaves the pages off their spot
                    break;
                default:
                    break;
            }
            return paging;
        }

        @Override
        public boolean onTouchEvent(MotionEvent ev) {
            if (editMode) return false;
            if (vt == null) vt = VelocityTracker.obtain();
            vt.addMovement(ev);
            switch (ev.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    downX = ev.getX();
                    downY = ev.getY();
                    pointerId = ev.getPointerId(0);
                    return true;
                case MotionEvent.ACTION_MOVE: {
                    int idx = ev.findPointerIndex(pointerId);
                    if (idx < 0) return true;
                    if (!paging) {
                        float dx = ev.getX(idx) - downX;
                        float dy = ev.getY(idx) - downY;
                        if (Math.abs(dx) > slop && Math.abs(dx) > Math.abs(dy) * 1.5f) beginPaging(ev, idx);
                    }
                    if (paging) {
                        // the pages stay glued to the finger
                        float x = ev.getX(idx);
                        offset = Math.max(-getWidth(), Math.min(-minPage() * getWidth(), offset + (x - lastX)));
                        lastX = x;
                        applyOffset();
                    }
                    return true;
                }
                case MotionEvent.ACTION_POINTER_UP: {
                    // the finger that was dragging lifted while another stays: carry on with that one
                    if (ev.getPointerId(ev.getActionIndex()) == pointerId) {
                        int n = ev.getActionIndex() == 0 ? 1 : 0;
                        pointerId = ev.getPointerId(n);
                        lastX = ev.getX(n);
                        downX = lastX;
                        downY = ev.getY(n);
                    }
                    return true;
                }
                case MotionEvent.ACTION_UP:
                    endDrag(true);
                    return true;
                case MotionEvent.ACTION_CANCEL:
                    endDrag(false);
                    return true;
                default:
                    return true;
            }
        }
    }
}
