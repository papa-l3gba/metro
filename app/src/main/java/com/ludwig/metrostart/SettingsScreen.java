package com.ludwig.metrostart;

import android.Manifest;
import android.app.Dialog;
import android.app.NotificationManager;
import android.content.BroadcastReceiver;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.graphics.Color;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Build;
import android.provider.MediaStore;
import android.provider.Settings;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Settings screen, categories, backup/restore entry points, and GitHub release updater UI,
 * extracted from MainActivity to keep the home activity focused on Start and gestures.
 */
final class SettingsScreen {

    private final MainActivity act;
    private String settingsCat;
    private Dialog settingsDlg;
    private ScrollView settingsSv;

    private String updateStatus;
    private boolean updateBusy;
    private BroadcastReceiver updateReceiver;

    SettingsScreen(MainActivity act) {
        this.act = act;
    }

    void release() {
        if (updateReceiver != null) {
            try {
                act.unregisterReceiver(updateReceiver);
            } catch (Exception ignored) {
            }
            updateReceiver = null;
        }
    }

    void show() {
        act.hideKeyboard();
        final Dialog dlg = new Dialog(act, android.R.style.Theme_Black_NoTitleBar);
        final ScrollView sv = new ScrollView(act);
        sv.setBackgroundColor(Color.BLACK);
        dlg.setContentView(sv);
        settingsCat = null;
        dlg.setOnKeyListener((d, code, ev) -> {
            if (code != KeyEvent.KEYCODE_BACK || settingsCat == null) return false;
            if (ev.getAction() == KeyEvent.ACTION_UP) openCategory(null);
            return true;
        });
        fill(dlg, sv);
        dlg.show();
        CardMotion.rise(sv);
    }

    void openCategory(String cat) {
        settingsCat = SettingsGroups.valid(cat);
        if (settingsDlg == null || settingsSv == null) return;
        fill(settingsDlg, settingsSv);
        settingsSv.scrollTo(0, 0);
        CardMotion.rise(settingsSv);
    }

    void refresh() {
        if (settingsDlg != null && settingsDlg.isShowing()) fill(settingsDlg, settingsSv);
    }

    void dismiss() {
        if (settingsDlg != null && settingsDlg.isShowing()) {
            try {
                settingsDlg.dismiss();
            } catch (Exception ignored) {
            }
        }
    }

    private void fill(final Dialog dlg, final ScrollView sv) {
        settingsDlg = dlg;
        settingsSv = sv;
        sv.removeAllViews();
        LinearLayout col = new LinearLayout(act);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(act.dp(22), act.dp(18), act.dp(22), act.dp(40));
        sv.addView(col);

        TextView app = new TextView(act);
        app.setText(settingsCat == null ? "FENÊTRES · Made by Ludwig Stephan Toussaint" : "SETTINGS");
        app.setTextColor(NothingLook.textAccentOr(act.accent));
        app.setTextSize(14);
        app.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        col.addView(app);

        TextView title = new TextView(act);
        title.setText(settingsCat == null ? "settings" : settingsCat);
        title.setTextColor(Color.WHITE);
        title.setTextSize(50);
        title.setLetterSpacing(-0.02f);
        Typeface tfTitle = TileFont.light(title);
        title.setTypeface(tfTitle != null ? tfTitle : Typeface.create("sans-serif-light", Typeface.NORMAL));
        title.setPadding(0, 0, 0, act.dp(14));
        NothingChrome.settingsHeader(app, title); // nothing styles: dot-matrix title, mono line
        col.addView(title);

        final Runnable refresh = () -> fill(dlg, sv);

        if (settingsCat == null) {
            for (SettingsGroups.Group g : SettingsGroups.GROUPS) {
                final String name = g.getName();
                settingsRow(col, name, g.getSummary(), 0, () -> openCategory(name));
            }
        }

        settingsItem(col, "colour from album cover", act.albumAccent
                ? "on, tiles take the colour of the song playing" : "off, tiles keep your accent", 0, () -> {
            act.albumAccent = !act.albumAccent;
            act.sp.edit().putBoolean("albumAccent", act.albumAccent).apply();
            act.lastAccentArt = null;
            act.updateSongAccent(act.albumAccent && act.np.title() != null ? act.np.art() : null);
            if (!act.albumAccent && act.songAccent == 0 && act.accent != act.sp.getInt("accent", MainActivity.PALETTE[5])) {
                act.accent = act.sp.getInt("accent", MainActivity.PALETTE[5]);
                act.autoColors.clear();
                act.repaintTiles();
            }
            refresh.run();
        });

        final boolean you = MaterialYou.INSTANCE.enabled(act.sp);
        settingsItem(col, "material you accent", you ? "on, the accent follows your wallpaper"
                : "off. tap to take the accent from your wallpaper", 0, () -> {
            boolean on = !MaterialYou.INSTANCE.enabled(act.sp);
            act.sp.edit().putBoolean(MaterialYou.PREF, on).apply();
            if (on && MaterialYou.INSTANCE.color(act) == null) {
                Toast.makeText(act, "this phone doesn't share its wallpaper colour", Toast.LENGTH_SHORT).show();
            }
            if (on && MaterialYou.INSTANCE.sync(act, act.sp, MainActivity.PALETTE[5])) {
                act.accent = act.sp.getInt("accent", MainActivity.PALETTE[5]);
                act.songAccent = 0;
                act.lastAccentArt = null;
                act.autoColors.clear();
                act.applyBackground();
                act.rebuildStart();
                act.rebuildAll();
            }
            refresh.run();
        });

        if (NothingLook.getEnabled()) {
            final boolean picked = act.sp.contains("nothingAccent");
            settingsItem(col, "accent colour", picked ? "nothing style accent. tap to change" : "nothing red. tap to change",
                    NothingLook.RED, () -> {
                        act.pickerDefaultName = "red";
                        act.pickerDefaultFill = NothingLook.DEFAULT_RED;
                        try {
                            act.showColorPicker("accent colour", true, NothingLook.RED, c -> {
                                NothingLook.setAccent(act.sp, c);
                                act.rebuildStart();
                                CrashGuard.safe("app list", act::rebuildAll);
                                refresh.run();
                            });
                        } finally {
                            act.pickerDefaultName = null;
                            act.pickerDefaultFill = null;
                        }
                    });
        } else {
            settingsItem(col, "accent colour", you ? "from your wallpaper. picking one turns material you off" : "tap to change",
                    act.sp.getInt("accent", MainActivity.PALETTE[5]), () ->
                            act.showColorPicker("accent colour", false, c -> {
                                act.sp.edit().putBoolean(MaterialYou.PREF, false).apply();
                                act.accent = c;
                                act.songAccent = 0;
                                act.lastAccentArt = null;
                                act.sp.edit().putInt("accent", act.accent).apply();
                                act.autoColors.clear();
                                act.applyBackground();
                                act.rebuildStart();
                                act.rebuildAll();
                                act.animateTilesIn();
                                refresh.run();
                            }));
        }

        int wi = 0;
        for (int k = 0; k < MainActivity.WALL_KEYS.length; k++) {
            if (MainActivity.WALL_KEYS[k].equals(act.wall)) wi = k;
        }
        settingsItem(col, "background", MainActivity.WALL_NAMES[wi] + (act.glass ? "" : ". glass tile style looks best on it"), 0, () -> {
            List<String> labels = new ArrayList<>();
            List<Runnable> acts = new ArrayList<>();
            int sel = -1;
            for (int k = 0; k < MainActivity.WALL_KEYS.length; k++) {
                final String key = MainActivity.WALL_KEYS[k];
                if (key.equals(act.wall)) sel = k;
                labels.add(MainActivity.WALL_NAMES[k]);
                if (key.equals("picture")) {
                    acts.add(() -> {
                        if (new File(act.getFilesDir(), "background.jpg").exists()) act.setWall("picture");
                        else act.pickPicture();
                    });
                } else {
                    acts.add(() -> act.setWall(key));
                }
            }
            labels.add("choose a new picture...");
            acts.add(act::pickPicture);
            act.showMenu("background", labels, acts, sel);
        });

        final String[] styleNames = {
                "windows, flat rectangular tiles",
                "glass, frosted see-through tiles",
                "modern, rounded tiles in their full colour",
                "wallpaper in tiles, your background shows only through the tiles",
                "nothing dark, grey tiles, dot clock",
                "nothing light, white tiles, dot clock",
                "nothing dark rectangular, flat grey tiles",
                "nothing light rectangular, flat white tiles"
        };
        final int styleNow = NothingLook.getEnabled()
                ? 4 + (NothingLook.getSquare() ? 2 : 0) + (NothingLook.getLight() ? 1 : 0)
                : act.glass ? 1 : act.modern ? 2 : act.windowTiles ? 3 : 0;
        settingsItem(col, "tile style", styleNames[styleNow], 0, () -> {
            List<String> labels = new ArrayList<>();
            List<Runnable> acts = new ArrayList<>();
            for (int i = 0; i < styleNames.length; i++) {
                final int pick = i;
                labels.add(styleNames[i].substring(0, styleNames[i].indexOf(',')));
                acts.add(() -> {
                    CrashGuard.safe("tile style", () -> act.setTileStyle(pick));
                    refresh.run();
                });
            }
            act.showMenu("tile style", labels, acts, styleNow);
        });

        final String[] cornerKeys = {"auto", "sharp", "small", "soft", "rounded"};
        final String[] cornerNames = {
                "auto (follow tile style)",
                "sharp (0dp, classic windows phone 8)",
                "small round (8dp tiles / 5dp list)",
                "soft (12dp tiles / 8dp list)",
                "rounded (20dp tiles / 12dp list)"
        };
        String cornerCur = act.sp.getString("tileCorners", "auto");
        int cornerNow = 0;
        for (int i = 0; i < cornerKeys.length; i++) {
            if (cornerKeys[i].equals(cornerCur)) cornerNow = i;
        }
        final int cornerSel = cornerNow;
        settingsItem(col, "tile corners", cornerNames[cornerNow], 0, () -> {
            List<String> labels = new ArrayList<>();
            List<Runnable> acts = new ArrayList<>();
            for (int i = 0; i < cornerKeys.length; i++) {
                final String k = cornerKeys[i];
                labels.add(cornerNames[i]);
                acts.add(() -> {
                    act.sp.edit().putString("tileCorners", k).apply();
                    Corners.setPreset(k);
                    act.rebuildStart();
                    CrashGuard.safe("app list", act::rebuildAll);
                    refresh.run();
                });
            }
            act.showMenu("tile corners", labels, acts, cornerSel);
        });

        final boolean accentSquares = act.sp.getBoolean("drawerAccentSquares", false);
        settingsItem(col, "app list tiles", accentSquares
                ? "all accent (classic windows phone 8.1)"
                : "match start tile colours", 0, () -> {
            act.sp.edit().putBoolean("drawerAccentSquares", !accentSquares).apply();
            CrashGuard.safe("app list", act::rebuildAll);
            refresh.run();
        });

        final boolean amoled = TileLook.INSTANCE.amoled(act.wall, act.glass, act.tileAlpha);
        settingsItem(col, "amoled black", amoled ? "on, pure black with solid tiles (windows phone 8)"
                : "off. tap for pure black with solid tiles", 0, () -> {
            if (amoled) {
                String back = act.sp.getString("wallBeforeAmoled", "black");
                if ("system".equals(back)) back = "black";
                act.tileAlpha = act.sp.getInt("tileSeeBeforeAmoled", 70);
                act.sp.edit().putInt("tileSee", act.tileAlpha).apply();
                act.setWall(back);
            } else {
                act.sp.edit().putString("wallBeforeAmoled", act.wall).putInt("tileSeeBeforeAmoled", act.tileAlpha)
                        .putInt("tileSee", 100).putBoolean("glass", false).putBoolean("modern", false)
                        .putBoolean("windowTiles", false).putBoolean("nothing", false).putBoolean("nothingLight", false).apply();
                NothingLook.setEnabled(false);
                NothingLook.setLight(false);
                NothingLook.setSquare(false);
                act.tileAlpha = 100;
                act.glass = false;
                act.modern = false;
                act.windowTiles = false;
                act.setWall("black");
            }
            act.rebuildStart();
            CrashGuard.safe("app list", act::rebuildAll);
            refresh.run();
        });

        int ai = 0;
        for (int k = 0; k < TileLook.INSTANCE.getALPHAS().length; k++) {
            if (TileLook.INSTANCE.getALPHAS()[k] == act.tileAlpha) ai = k;
        }
        settingsItem(col, "tile transparency", TileLook.INSTANCE.getALPHA_NAMES()[ai]
                + ("black".equals(act.wall) ? ". shows on a picture or wallpaper background" : ""), 0, () -> {
            List<String> labels = new ArrayList<>();
            List<Runnable> acts = new ArrayList<>();
            int sel = -1;
            int[] al = TileLook.INSTANCE.getALPHAS();
            for (int k = 0; k < al.length; k++) {
                final int pct = al[k];
                if (pct == act.tileAlpha) sel = k;
                labels.add(TileLook.INSTANCE.getALPHA_NAMES()[k]);
                acts.add(() -> {
                    act.tileAlpha = pct;
                    act.sp.edit().putInt("tileSee", pct).apply();
                    act.repaintTiles();
                    refresh.run();
                });
            }
            act.showMenu("tile transparency", labels, acts, sel);
        });

        settingsItem(col, "dock", act.dockOn ? "on, search and two apps at the bottom. long-press an app to change it" : "off", 0, () -> {
            act.dockOn = !act.dockOn;
            act.sp.edit().putBoolean("dock", act.dockOn).apply();
            act.rebuildStart();
            refresh.run();
        });

        final String[] dockKeys = {"pill", "classic"};
        final String[] dockNames = {"floating glass pill (modern)", "classic flat bar (windows phone 8.1)"};
        String dockCur = act.sp.getString("dockStyle", "pill");
        int dockNow = "classic".equals(dockCur) ? 1 : 0;
        settingsItem(col, "dock style", dockNames[dockNow], 0, () -> {
            List<String> labels = new ArrayList<>();
            List<Runnable> acts = new ArrayList<>();
            for (int i = 0; i < dockKeys.length; i++) {
                final String k = dockKeys[i];
                labels.add(dockNames[i]);
                acts.add(() -> {
                    act.sp.edit().putString("dockStyle", k).apply();
                    act.refreshDock();
                    refresh.run();
                });
            }
            act.showMenu("dock style", labels, acts, dockNow);
        });

        final String[] gapKeys = {"tight", "classic", "airy"};
        final String[] gapNames = {"tight (2.5dp, dense wp8 mosaic)", "classic (4dp)", "airy (6dp)"};
        String gapCur = act.sp.getString("gridGap", "classic");
        int gapNow = "tight".equals(gapCur) ? 0 : "airy".equals(gapCur) ? 2 : 1;
        settingsItem(col, "grid gap", gapNames[gapNow], 0, () -> {
            List<String> labels = new ArrayList<>();
            List<Runnable> acts = new ArrayList<>();
            for (int i = 0; i < gapKeys.length; i++) {
                final String k = gapKeys[i];
                labels.add(gapNames[i]);
                acts.add(() -> {
                    act.sp.edit().putString("gridGap", k).apply();
                    TileGrid.setGapPreset(k);
                    act.rebuildStart();
                    refresh.run();
                });
            }
            act.showMenu("grid gap", labels, acts, gapNow);
        });

        final String[] animKeys = {"depth", "flip"};
        final String[] animNames = {"depth slide + fade (modern)", "3d card flip (classic windows phone)"};
        String animCur = act.sp.getString("slideAnim", "depth");
        int animNow = "flip".equals(animCur) ? 1 : 0;
        settingsItem(col, "live tile animation", animNames[animNow], 0, () -> {
            List<String> labels = new ArrayList<>();
            List<Runnable> acts = new ArrayList<>();
            for (int i = 0; i < animKeys.length; i++) {
                final String k = animKeys[i];
                labels.add(animNames[i]);
                acts.add(() -> {
                    act.sp.edit().putString("slideAnim", k).apply();
                    refresh.run();
                });
            }
            act.showMenu("live tile animation", labels, acts, animNow);
        });

        settingsItem(col, "app list order", AppNews.sortLabel(act), 0, () -> AppNews.pickSort(act, refresh));
        settingsItem(col, "hidden apps", HiddenApps.label(act), 0, () -> HiddenApps.manage(act, refresh));
        settingsItem(col, "most used apps", AppUse.on(act.sp) ? "on, your most opened apps sit on top of the app list"
                : "off", 0, () -> {
            AppUse.toggle(act);
            refresh.run();
        });

        settingsItem(col, "tile colours", act.mixed ? "original: every app in its logo colour"
                : act.customColors.isEmpty() ? "same colour for all tiles (accent colour)"
                : "accent colour, " + act.customColors.size() + " with their own colour", 0, () -> {
            List<String> labels = new ArrayList<>();
            List<Runnable> acts = new ArrayList<>();
            labels.add("same colour for all tiles");
            acts.add(() -> {
                act.mixed = false;
                act.sp.edit().putBoolean("mixed", false).apply();
                act.customColors.clear();
                act.saveCustomColors();
                AutoAccent.clear(act.sp);
                act.autoColors.clear();
                act.rebuildStart();
                act.rebuildAll();
                refresh.run();
            });
            labels.add("original: every app in its logo colour");
            acts.add(() -> {
                act.mixed = true;
                act.sp.edit().putBoolean("mixed", true).apply();
                act.autoColors.clear();
                act.rebuildStart();
                act.rebuildAll();
                refresh.run();
            });
            act.showMenu("tile colours", labels, acts, act.mixed ? 1 : act.customColors.isEmpty() ? 0 : -1);
        });

        if (!act.customColors.isEmpty()) {
            settingsItem(col, "clear custom tile colours",
                    act.customColors.size() + (act.customColors.size() == 1 ? " tile has" : " tiles have")
                            + " its own colour", 0, () -> {
                        act.customColors.clear();
                        act.saveCustomColors();
                        AutoAccent.clear(act.sp);
                        act.rebuildStart();
                        act.rebuildAll();
                        refresh.run();
                    });
        }

        settingsItem(col, "icons", act.whiteIcons ? "white, windows phone style" : "original app colours", 0, () -> {
            act.whiteIcons = !act.whiteIcons;
            act.sp.edit().putBoolean("whiteIcons", act.whiteIcons).apply();
            act.rebuildStart();
            act.rebuildAll();
            refresh.run();
        });

        if (NothingLook.getEnabled()) {
            boolean lineOn = LineIcons.on(act.sp);
            settingsItem(col, "line icons", act.packOn ? "your icon pack is used. pick none to get line icons"
                    : lineOn ? "on, thin white line icons" : "off, filled white icons", 0, () -> {
                LineIcons.set(act.sp, !LineIcons.on(act.sp));
                act.rebuildStart();
                act.rebuildAll();
                refresh.run();
            });
        }

        if (SettingsGroups.shows(settingsCat, "icon pack")) {
            final Map<String, String> packs = IconPack.installed(act.pm);
            String packNow = act.sp.getString("iconPack", null);
            settingsItem(col, "icon pack", packNow != null && packs.containsKey(packNow) ? packs.get(packNow)
                    : packs.isEmpty() ? "none installed. get one from the play store" : "none", 0, () -> {
                if (packs.isEmpty()) {
                    Intent i = new Intent(Intent.ACTION_VIEW, Uri.parse("market://search?q=icon%20pack&c=apps"))
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                    try {
                        act.startActivity(i);
                    } catch (Exception ex) {
                        Toast.makeText(act, "no store app found", Toast.LENGTH_SHORT).show();
                    }
                    return;
                }
                final List<String> ids = new ArrayList<>(), names = new ArrayList<>();
                ids.add(null);
                names.add("none (app icons)");
                for (Map.Entry<String, String> en : packs.entrySet()) {
                    ids.add(en.getKey());
                    names.add(en.getValue() + " on all tiles");
                }
                List<Runnable> acts = new ArrayList<>();
                for (int i = 0; i < ids.size(); i++) {
                    final int k = i;
                    acts.add(() -> {
                        if (ids.get(k) == null) act.sp.edit().remove("iconPack").apply();
                        else {
                            act.sp.edit().putString("iconPack", ids.get(k)).apply();
                            IconPackAll.INSTANCE.applyToAll(act.sp);
                        }
                        if (ids.get(k) != null && act.whiteIcons) {
                            act.whiteIcons = false;
                            act.sp.edit().putBoolean("whiteIcons", false).apply();
                        }
                        AppCatalog.invalidateIconPack();
                        AppCatalog.reloadAsync(act, null, refresh);
                    });
                }
                if (IconPackAll.INSTANCE.canUndo(act.sp)) {
                    names.add("undo: bring back my own tile icons");
                    acts.add(() -> {
                        IconPackAll.INSTANCE.undo(act.sp);
                        act.glyphCache.clear();
                        act.rebuildStart();
                        act.rebuildAll();
                        refresh.run();
                    });
                }
                act.showMenu("icon pack", names, acts, Math.max(0, ids.indexOf(act.sp.getString("iconPack", null))));
            });
        }

        settingsItem(col, "tiles per row", act.cols + " small tiles"
                + (act.cols == 6 ? " (windows 10 mobile)" : act.cols == 4 ? " (windows phone 8)" : ""), 0, () -> {
            List<String> labels = new ArrayList<>();
            List<Runnable> acts = new ArrayList<>();
            int[] opts = TileGrid.INSTANCE.getCOLUMN_CHOICES();
            int selC = -1;
            for (final int n : opts) {
                if (n == act.cols) selC = labels.size();
                labels.add(n + " small tiles" + (n == 4 ? ", big tiles" : n == 6 ? ", like windows 10 mobile" : ", most tiles"));
                acts.add(() -> {
                    act.cols = n;
                    act.sp.edit().putInt("cols", act.cols).apply();
                    act.rebuildStart();
                    act.animateTilesIn();
                    refresh.run();
                });
            }
            act.showMenu("tiles per row", labels, acts, selC);
        });

        settingsItem(col, "live tile motion", act.motion ? "on, tiles slide like windows phone" : "off, tiles stay still", 0, () -> {
            act.motion = !act.motion;
            act.sp.edit().putBoolean("motion", act.motion).apply();
            if (!act.motion) act.resetLives();
            refresh.run();
        });
        settingsItem(col, "tile turn animation", WpMotion.getEnabled()
                ? "on, tiles turn in like windows phone when start opens" : "off, tiles just appear", 0, () -> {
            boolean on = !WpMotion.getEnabled();
            WpMotion.setEnabled(on);
            act.sp.edit().putBoolean("tilesTurn", on).apply();
            if (on) act.animateTilesIn();
            else act.tilesBackIn();
            refresh.run();
        });
        settingsItem(col, "background parallax", Parallax.getEnabled()
                ? "on, the background drifts slowly as you scroll" : "off, the background stays still", 0, () -> {
            boolean on = !Parallax.getEnabled();
            Parallax.setEnabled(on);
            act.sp.edit().putBoolean("parallax", on).apply();
            act.parallax();
            refresh.run();
        });
        settingsItem(col, "thin tile font", TileFont.getEnabled()
                ? "on, thin segoe style text on tiles" : "off, android font on tiles", 0, () -> {
            boolean on = !TileFont.getEnabled();
            TileFont.setEnabled(on);
            act.sp.edit().putBoolean("thinFont", on).apply();
            act.rebuildStart();
            refresh.run();
        });
        settingsItem(col, "slide time", "every " + act.slideSec + " seconds", 0, () -> {
            List<String> labels = new ArrayList<>();
            List<Runnable> acts = new ArrayList<>();
            int selected = -1;
            for (final int sec : MainActivity.SLIDE_SECONDS) {
                if (sec == act.slideSec) selected = labels.size();
                labels.add(sec + " seconds");
                acts.add(() -> act.setSlideSec(sec));
            }
            if (selected < 0) selected = labels.size();
            labels.add(selected == labels.size() ? "custom: " + act.slideSec + " seconds" : "custom...");
            acts.add(act::askCustomSeconds);
            act.showMenu("slide time", labels, acts, selected);
        });
        settingsItem(col, "album covers",
                !act.hasAudioAccess() ? "show your albums on the music tile when nothing plays. tap to allow"
                        : act.covers ? "on, shown on the music tile when nothing plays" : "off", 0, () -> {
            if (!act.hasAudioAccess()) {
                act.covers = true;
                act.sp.edit().putBoolean("covers", true).apply();
                act.askAudio();
                return;
            }
            act.covers = !act.covers;
            act.sp.edit().putBoolean("covers", act.covers).apply();
            if (!act.covers) {
                for (MainActivity.Live l : act.lives) {
                    if (l.pin.key.equals(MainActivity.MUSIC)) act.showPage(l, 0, false);
                }
                if (act.musicIdle && act.musicArtFull != null) act.musicArtFull.setImageBitmap(act.lastArt);
            }
            refresh.run();
        });

        settingsItem(col, "weather city", act.weather.hasPlace() ? act.weather.city() : "not set. tap to choose", 0,
                act::showCityPicker);
        settingsItem(col, "temperature", act.weather.fahrenheit() ? "°F" : "°C", 0, () -> {
            act.weather.setFahrenheit(!act.weather.fahrenheit());
            act.weather.refresh(true, act::updateWeather);
            refresh.run();
        });
        settingsItem(col, "photos tile", act.isPinned(MainActivity.PHOTOS)
                ? (act.hasPhotoAccess() ? "pinned to start. tap to remove it" : "needs photo access. tap to allow")
                : "a slideshow of your pictures. tap to pin", 0, () -> {
            if (act.isPinned(MainActivity.PHOTOS) && act.hasPhotoAccess()) {
                for (int i = act.pins.size() - 1; i >= 0; i--) {
                    if (act.pins.get(i).key.equals(MainActivity.PHOTOS)) act.pins.remove(i);
                }
                act.savePins();
                act.rebuildStart();
            } else if (act.hasPhotoAccess()) {
                act.pinSpecial(MainActivity.PHOTOS, 'w');
            } else {
                act.askPhotos();
            }
            refresh.run();
        });
        if (act.isPinned(MainActivity.PHOTOS) && act.hasPhotoAccess()) {
            settingsItem(col, "photos folder", act.sp.getString("photoBucketName", "all pictures"), 0, () -> {
                act.bg.execute(() -> {
                    final List<String> ids = new ArrayList<>(), names = new ArrayList<>();
                    ids.add(null);
                    names.add("all pictures");
                    try (Cursor c = act.getContentResolver().query(MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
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
                    act.handler.post(() -> {
                        List<Runnable> acts = new ArrayList<>();
                        for (int i = 0; i < ids.size(); i++) {
                            final int k = i;
                            acts.add(() -> {
                                if (ids.get(k) == null) act.sp.edit().remove("photoBucket").remove("photoBucketName").apply();
                                else act.sp.edit().putString("photoBucket", ids.get(k)).putString("photoBucketName", names.get(k)).apply();
                                act.photoIds = null;
                                for (MainActivity.Live l : act.lives) if (l.photos) act.loadPhoto(l, l.idx, null);
                                refresh.run();
                            });
                        }
                        String cur = act.sp.getString("photoBucket", null);
                        act.showMenu("photos folder", names, acts, Math.max(0, ids.indexOf(cur)));
                    });
                });
            });
        }

        final boolean glanceOn = act.sp.getBoolean("glance", false);
        settingsItem(col, "glance screen", glanceOn
                ? "on. big clock and song when you wake the player"
                : "off. tap for a big clock and song when you wake the player", 0, () -> {
            boolean on = !act.sp.getBoolean("glance", false);
            act.sp.edit().putBoolean("glance", on).apply();
            GlanceActivity.setEnabled(act, on);
            if (on && Build.VERSION.SDK_INT >= 33
                    && act.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                act.askPermission(Manifest.permission.POST_NOTIFICATIONS, MainActivity.REQ_AUDIO + 10, "notifications");
            }
            if (on && Build.VERSION.SDK_INT >= 34) {
                NotificationManager nm = act.getSystemService(NotificationManager.class);
                if (nm != null && !nm.canUseFullScreenIntent()) {
                    Toast.makeText(act, "allow Metro to show full screen, then come back", Toast.LENGTH_LONG).show();
                    try {
                        act.startActivity(new Intent(Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT,
                                Uri.fromParts("package", act.getPackageName(), null)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
                    } catch (Exception ignored) {
                    }
                }
            }
            refresh.run();
        });

        settingsItem(col, "battery & volume tile", act.isPinned(MainActivity.SYSTEM) ? "pinned to start. tap to remove it"
                : "battery level and music volume. tap to pin", 0, () -> {
            if (act.isPinned(MainActivity.SYSTEM)) {
                for (int i = act.pins.size() - 1; i >= 0; i--) {
                    if (act.pins.get(i).key.equals(MainActivity.SYSTEM)) act.pins.remove(i);
                }
                act.savePins();
                act.rebuildStart();
            } else {
                act.pinSpecial(MainActivity.SYSTEM, 'm');
            }
            refresh.run();
        });
        settingsItem(col, "widget tile", "put any android widget in a wide or large tile. tap to add", 0, () ->
                WidgetTiles.INSTANCE.pick(act));
        settingsItem(col, "notifications tile", act.isPinned(MainActivity.ME) ? "pinned to start. tap to remove it"
                : "your newest notifications. tap to pin", 0, () -> {
            if (act.isPinned(MainActivity.ME)) {
                for (int i = act.pins.size() - 1; i >= 0; i--) {
                    if (act.pins.get(i).key.equals(MainActivity.ME)) act.pins.remove(i);
                }
                act.savePins();
                act.rebuildStart();
            } else {
                act.pinSpecial(MainActivity.ME, 'm');
                if (!act.np.hasAccess()) act.openListenerSettings();
            }
            refresh.run();
        });
        settingsItem(col, "clock tile", ClockNotif.on(act.sp)
                ? "shows your call while you're on the phone. tap for the plain clock"
                : "the plain clock. tap to show your calls on it", 0, () -> {
            boolean notif = !ClockNotif.on(act.sp);
            ClockNotif.setClassic(act.sp, !notif);
            for (MainActivity.Pin p : act.pins) {
                if (p.key.equals(MainActivity.CLOCK) && !notif && p.size == 'l') {
                    p.size = 'w';
                    FreeGrid.anchorNext(MainActivity.CLOCK);
                }
            }
            act.savePins();
            act.rebuildStart();
            refresh.run();
        });
        // the nothing styles have their own clock, without a sky
        if (!NothingLook.getEnabled()) settingsItem(col, "clock background", ClockSky.label(act), 0, () -> ClockSky.pick(act, refresh));
        settingsItem(col, "my teams tile", "all your teams: next matches and live scores. tap to pin", 0,
                () -> SportTile.INSTANCE.pinMenu(act));
        settingsItem(col, "weather tile", act.isPinned(WeatherTile.KEY)
                ? "pinned to start. tap to remove it"
                : "big weather icon, the next 5 days on the back. tap to pin", 0, () -> {
            if (act.isPinned(WeatherTile.KEY)) {
                for (int i = act.pins.size() - 1; i >= 0; i--) {
                    if (act.pins.get(i).key.equals(WeatherTile.KEY)) act.pins.remove(i);
                }
                act.savePins();
                act.rebuildStart();
            } else {
                act.pinSpecial(WeatherTile.KEY, 'm');
                if (!act.weather.hasPlace()) act.showCityPicker();
            }
            refresh.run();
        });
        settingsItem(col, "arcade tile", act.isPinned(ArcadeTile.KEY)
                ? "pinned to start. tap to remove it"
                : "dot-matrix tile you play on: snake, tetris, pong and more. tap to pin", 0, () -> {
            if (act.isPinned(ArcadeTile.KEY)) {
                for (int i = act.pins.size() - 1; i >= 0; i--) {
                    if (act.pins.get(i).key.equals(ArcadeTile.KEY)) act.pins.remove(i);
                }
                act.savePins();
                act.rebuildStart();
            } else {
                act.pinSpecial(ArcadeTile.KEY, 'l');
            }
            refresh.run();
        });
        settingsItem(col, "dot battery tile", act.isPinned(DotWidgets.BATTERY)
                ? "pinned to start. tap to remove it"
                : "nothing style battery in glyph dots. tap to pin", 0, () -> {
            if (act.isPinned(DotWidgets.BATTERY)) {
                for (int i = act.pins.size() - 1; i >= 0; i--) {
                    if (act.pins.get(i).key.equals(DotWidgets.BATTERY)) act.pins.remove(i);
                }
                act.savePins();
                act.rebuildStart();
            } else {
                act.pinSpecial(DotWidgets.BATTERY, 'm');
            }
            refresh.run();
        });
        settingsItem(col, "steps tile", act.isPinned(DotWidgets.STEPS)
                ? (DotWidgets.stepsAllowed(act) ? "pinned to start. tap to remove it" : "needs physical activity access. tap to allow")
                : "today's steps in dot-matrix numbers. tap to pin", 0, () -> {
            if (act.isPinned(DotWidgets.STEPS) && DotWidgets.stepsAllowed(act)) {
                for (int i = act.pins.size() - 1; i >= 0; i--) {
                    if (act.pins.get(i).key.equals(DotWidgets.STEPS)) act.pins.remove(i);
                }
                act.savePins();
                act.rebuildStart();
            } else {
                act.pinSpecial(DotWidgets.STEPS, 'm');
                if (!DotWidgets.stepsAllowed(act) && Build.VERSION.SDK_INT >= 29) {
                    act.askPermission(Manifest.permission.ACTIVITY_RECOGNITION, DotWidgets.REQ_STEPS, "physical activity");
                }
            }
            refresh.run();
        });
        settingsItem(col, "people tile", act.isPinned(MainActivity.PEOPLE)
                ? (PeopleTile.INSTANCE.allowed(act) ? "pinned to start. tap to remove it" : "needs contacts access. tap to allow")
                : "your contacts' photos, shuffling. tap to pin", 0, () -> {
            if (act.isPinned(MainActivity.PEOPLE) && PeopleTile.INSTANCE.allowed(act)) {
                for (int i = act.pins.size() - 1; i >= 0; i--) {
                    if (act.pins.get(i).key.equals(MainActivity.PEOPLE)) act.pins.remove(i);
                }
                act.savePins();
                act.rebuildStart();
            } else {
                act.pinSpecial(MainActivity.PEOPLE, 'm');
                if (!PeopleTile.INSTANCE.allowed(act)) {
                    act.askPermission(Manifest.permission.READ_CONTACTS, MainActivity.REQ_CONTACTS, "contacts");
                }
            }
            refresh.run();
        });
        settingsItem(col, "notifications on tiles", !act.np.hasAccess() ? "needs notification access. tap to set it up"
                : act.notifTiles ? "on, app tiles flip to show new messages" : "off", 0, () -> {
            if (!act.np.hasAccess()) {
                act.openListenerSettings();
                return;
            }
            act.notifTiles = !act.notifTiles;
            act.sp.edit().putBoolean("notifTiles", act.notifTiles).apply();
            if (!act.notifTiles) {
                for (MainActivity.Live l : act.lives) if (l.notif != null) act.showPage(l, 0, false);
            }
            refresh.run();
        });
        settingsItem(col, "notification counts", act.badges ? "on, shown on app tiles" : "off", 0, () -> {
            act.badges = !act.badges;
            act.sp.edit().putBoolean("badges", act.badges).apply();
            act.updateBadges();
            refresh.run();
        });

        final boolean access = act.np.hasAccess();
        String npValue = !access ? "controls work. tap to set up song info for every player"
                : act.isPinned(MainActivity.MUSIC) ? "on and pinned to start" : "on. tap to pin it to start";
        settingsItem(col, "now playing tile", npValue, 0, () -> {
            if (!access) {
                act.showMusicSetup();
            } else if (act.isPinned(MainActivity.MUSIC)) {
                String who = act.np.title() != null ? act.appName(act.np.pkg()) : null;
                Toast.makeText(act, who == null || who.isEmpty()
                        ? "song info is on. play a song and your player's tile shows it"
                        : "song info is on. playing in " + who, Toast.LENGTH_LONG).show();
            } else if (!act.isPinned(MainActivity.MUSIC)) {
                act.pins.add(0, new MainActivity.Pin(MainActivity.MUSIC, 'w'));
                act.savePins();
                act.rebuildStart();
                refresh.run();
            }
        });
        final boolean round = act.sp.getBoolean("roundMusicButtons", true);
        settingsItem(col, "music buttons", round ? "round, like Windows Phone" : "classic", 0, () -> {
            act.sp.edit().putBoolean("roundMusicButtons", !round).apply();
            act.rebuildStart();
            refresh.run();
        });
        settingsItem(col, "back up layout", "save tiles, colours, background and settings to a file", 0,
                this::pickBackupFile);
        settingsItem(col, "back up to Google Drive", "save the backup straight into your Drive", 0,
                () -> DriveBackup.backUp(act, act.sp, this::pickBackupFile));
        settingsItem(col, "restore from Google Drive", "pick a backup saved in your Drive", 0,
                () -> DriveBackup.restore(act, MainActivity.REQ_RESTORE));
        settingsItem(col, "share backup", "send the backup file to any app", 0,
                () -> DriveBackup.share(act, act.sp));
        settingsItem(col, "restore layout", "load a backup file", 0, () -> {
            Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                    .setType("*/*");
            try {
                act.startActivityForResult(i, MainActivity.REQ_RESTORE);
            } catch (Exception ex) {
                Toast.makeText(act, "no file picker found", Toast.LENGTH_SHORT).show();
            }
        });

        settingsItem(col, "lock start screen", StartLock.on(act)
                ? "on, holding a tile can't move or remove it" : "off, hold a tile to move, resize or remove it", 0, () -> {
            StartLock.set(act, !StartLock.on(act));
            refresh.run();
        });
        settingsItem(col, "undo last tile change", StartUndo.label(act), 0, () -> {
            StartUndo.undo(act);
            refresh.run();
        });

        settingsItem(col, "reset start screen", "back to the default tiles", 0, () -> {
            dlg.dismiss();
            act.exitEdit();
            act.defaultPins();
            act.savePins();
            act.mixed = true;
            act.sp.edit().putBoolean("mixed", true).apply();
            act.autoColors.clear();
            act.rebuildStart();
            act.rebuildAll();
            act.pager.setPage(0, true);
            act.animateTilesIn();
        });

        settingsItem(col, "default home app", "make Metro your home screen", 0, () -> {
            try {
                act.startActivity(new Intent(Settings.ACTION_HOME_SETTINGS));
            } catch (Exception ex) {
                try {
                    act.startActivity(new Intent(Settings.ACTION_SETTINGS));
                } catch (Exception ignored) {
                }
            }
        });

        String version = "";
        try {
            version = act.pm.getPackageInfo(act.getPackageName(), 0).versionName;
        } catch (Exception ignored) {
        }
        settingsItem(col, "home assistant", HomeAssistant.configured(act)
                ? "connected to " + HomeAssistant.url(act) + ". tap to change"
                : "show open doors and lights on its tile. tap to connect", 0, act::askHomeAssistant);
        settingsItem(col, "immich", ImmichTile.status(act), 0, () -> ImmichTile.setup(act));
        settingsItem(col, "calendar on the clock", Agenda.allowed(act)
                ? "on. today's events slide in on the clock tile"
                : "off. tap to allow calendar access", 0, () -> {
            if (!Agenda.allowed(act)) act.askPermission(Manifest.permission.READ_CALENDAR, MainActivity.REQ_CALENDAR, "calendar");
        });
        settingsItem(col, "check for updates", updateStatus != null ? updateStatus
                : "you have build " + Updater.installedBuild(act) + ". tap to look on github", 0, this::checkForUpdates);
        settingsItem(col, "about", "Fenêtres " + version + "\nMade by Ludwig Stephan Toussaint", 0, null);
        if (act.safeMode) {
            settingsItem(col, "safe mode", "on after a crash: tiles are plain. tap to start normally again", 0, () -> {
                CrashGuard.tryNormal(act);
                act.recreate();
            });
        }
        final String lastError = CrashGuard.lastError(act);
        if (lastError != null) {
            String firstLines = lastError.length() > 160 ? lastError.substring(0, 160) + "…" : lastError;
            settingsItem(col, "last error", firstLines + "\ntap to copy it (and clear it), then send it to fix it", 0, () -> {
                try {
                    ClipboardManager cb = (ClipboardManager) act.getSystemService(Context.CLIPBOARD_SERVICE);
                    if (cb != null) cb.setPrimaryClip(ClipData.newPlainText("Fenêtres error", lastError));
                    CrashGuard.clear(act);
                    Toast.makeText(act, "error copied and cleared", Toast.LENGTH_SHORT).show();
                    refresh.run();
                } catch (Exception ignored) {
                }
            });
        }
    }

    private void setUpdateStatus(String s, boolean finished) {
        updateStatus = s;
        if (finished) {
            updateBusy = false;
            Toast.makeText(act, s, Toast.LENGTH_SHORT).show();
        }
        refresh();
    }

    void checkForUpdates() {
        if (updateBusy) return;
        Updater.forgetOldToken(act);
        updateBusy = true;
        setUpdateStatus("looking on github…", false);
        final long mine = Updater.installedBuild(act);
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
                act.showMenu("build " + build + " is available", labels, acts);
            }
        });
    }

    private void installUpdate(String url) {
        if (Build.VERSION.SDK_INT >= 26 && !act.pm.canRequestPackageInstalls()) {
            Toast.makeText(act, "allow Fenêtres to install apps, then tap update again", Toast.LENGTH_LONG).show();
            try {
                act.startActivity(new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                        Uri.parse("package:" + act.getPackageName())));
            } catch (Exception ignored) {
            }
            return;
        }
        if (updateBusy) return;
        updateBusy = true;
        if (updateReceiver == null) updateReceiver = Updater.listen(act, this::setUpdateStatus);
        setUpdateStatus("downloading…", false);
        Updater.install(act, url, this::setUpdateStatus);
    }

    void pickBackupFile() {
        String day = new SimpleDateFormat("yyyy-MM-dd", Locale.ROOT).format(new Date());
        Intent i = new Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                .setType("application/json").putExtra(Intent.EXTRA_TITLE, "fenetres-backup-" + day + ".json");
        try {
            act.startActivityForResult(i, MainActivity.REQ_BACKUP);
        } catch (Exception ex) {
            Toast.makeText(act, "no file picker found", Toast.LENGTH_SHORT).show();
        }
    }

    private void settingsItem(LinearLayout col, String title, String value, int swatch, final Runnable action) {
        if (!SettingsGroups.shows(settingsCat, title)) return;
        settingsRow(col, title, value, swatch, action);
    }

    private void settingsRow(LinearLayout col, String title, String value, int swatch, final Runnable action) {
        LinearLayout item = new LinearLayout(act);
        item.setGravity(Gravity.CENTER_VERTICAL);
        item.setPadding(0, act.dp(10), 0, act.dp(10));
        if (swatch != 0) {
            View sw = new View(act);
            sw.setBackgroundColor(swatch);
            LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(act.dp(40), act.dp(40));
            slp.rightMargin = act.dp(14);
            item.addView(sw, slp);
        }
        LinearLayout text = new LinearLayout(act);
        text.setOrientation(LinearLayout.VERTICAL);
        TextView t = new TextView(act);
        t.setText(title);
        t.setTextColor(Color.WHITE);
        t.setTextSize(23);
        Typeface tfRow = TileFont.light(t);
        t.setTypeface(tfRow != null ? tfRow : Typeface.create("sans-serif-light", Typeface.NORMAL));
        text.addView(t);
        TextView v = new TextView(act);
        v.setText(value);
        v.setTextColor(action == null ? MainActivity.DIM_TEXT : NothingLook.textAccentOr(act.accent));
        v.setTextSize(14);
        Typeface tfVal = TileFont.regular(v);
        if (tfVal != null) v.setTypeface(tfVal);
        NothingChrome.settingsRow(t, v); // nothing styles: Space Mono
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
}
