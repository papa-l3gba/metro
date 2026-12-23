package com.ludwig.metrostart;

import android.app.Dialog;
import android.content.Context;
import android.graphics.Color;
import android.graphics.Typeface;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Windows Phone 8.1 folder tiles on Start: mini icon grid on the tile, slide-in folder overlay,
 * taking apps out, unpacking, creating folders, and renaming.
 */
final class FolderController {

    private FolderController() {
    }

    static boolean isFolder(String key) {
        return key != null && key.startsWith("folder:");
    }

    static List<String> folderApps(MainActivity act, String key) {
        List<String> out = new ArrayList<>();
        for (String k : act.sp.getString("fapps_" + key, "").split("\n")) {
            if (!k.isEmpty() && act.byKey.containsKey(k)) out.add(k);
        }
        return out;
    }

    static void setFolderApps(MainActivity act, String key, List<String> keys) {
        act.sp.edit().putString("fapps_" + key, TextUtils.join("\n", keys)).apply();
    }

    static String folderName(MainActivity act, String key) {
        return act.sp.getString("fname_" + key, "folder");
    }

    static void buildFolderTile(MainActivity act, FrameLayout t, MainActivity.Pin pin, int tw, int th) {
        List<String> keys = folderApps(act, pin.key);
        boolean small = pin.size == 's';
        int colsN = MainActivity.isWide(pin) || pin.size == 'l' ? 4 : 2;
        int rowsN = pin.size == 'l' ? 4 : 2;
        int pad = act.dp(small ? 5 : 10);
        int bottom = small ? pad : act.dp(26);
        int cell = Math.min((tw - 2 * pad) / colsN, (th - pad - bottom) / rowsN);
        int g = (int) (cell * 0.72f);
        for (int i = 0; i < Math.min(keys.size(), colsN * rowsN); i++) {
            MainActivity.AppEntry e = act.byKey.get(keys.get(i));
            FrameLayout c = new FrameLayout(act);
            FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(cell, cell, Gravity.TOP | Gravity.START);
            lp.leftMargin = pad + (i % colsN) * cell;
            lp.topMargin = pad + (i / colsN) * cell;
            t.addView(c, lp);
            act.addGlyph(c, e, g, Gravity.CENTER, true);
        }
        if (!small) {
            TextView lbl = act.label(folderName(act, pin.key), 12);
            lbl.setPadding(act.dp(8), 0, act.dp(28), act.dp(6));
            t.addView(lbl, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM | Gravity.START));
        }
        FolderStrip.addCount(act, t, pin); // notifications waiting inside
    }

    static void openFolder(final MainActivity act, final MainActivity.Pin pin) {
        final Dialog dlg = act.newOverlay();
        LinearLayout col = new LinearLayout(act);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(act.dp(28), act.dp(16), act.dp(28), act.dp(16));
        col.setClickable(true);
        TextView head = new TextView(act);
        head.setText(folderName(act, pin.key));
        head.setTextColor(Color.WHITE);
        head.setTextSize(40);
        head.setTypeface(Typeface.create("sans-serif-light", Typeface.NORMAL));
        head.setPadding(0, 0, 0, act.dp(12));
        col.addView(head);
        for (final String k : folderApps(act, pin.key)) {
            final MainActivity.AppEntry e = act.byKey.get(k);
            if (e == null) continue;
            LinearLayout row = new LinearLayout(act);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(0, act.dp(6), 0, act.dp(6));
            FrameLayout ic = new FrameLayout(act);
            ic.setBackgroundColor(act.tileBg(act.autoColor(e)));
            act.addGlyph(ic, e, act.dp(30), Gravity.CENTER);
            row.addView(ic, new LinearLayout.LayoutParams(act.dp(48), act.dp(48)));
            TextView name = new TextView(act);
            name.setText(e.label);
            name.setTextColor(Color.WHITE);
            name.setTextSize(20);
            name.setSingleLine(true);
            name.setEllipsize(TextUtils.TruncateAt.END);
            name.setTypeface(Typeface.create("sans-serif-light", Typeface.NORMAL));
            name.setPadding(act.dp(14), 0, 0, 0);
            row.addView(name, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            row.setOnClickListener(v -> {
                dlg.dismiss();
                act.launch(e, act.tileViews.get(pin));
            });
            row.setOnLongClickListener(v -> {
                v.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
                List<String> l = new ArrayList<>();
                List<Runnable> a = new ArrayList<>();
                l.add("take out of folder");
                a.add(() -> {
                    dlg.dismiss();
                    takeOutOfFolder(act, pin, k);
                });
                act.showMenu(e.label.toLowerCase(Locale.getDefault()), l, a);
                return true;
            });
            col.addView(row);
        }
        ScrollView sv = new ScrollView(act);
        sv.addView(col);
        act.showOverlay(dlg, sv);
    }

    static void takeOutOfFolder(MainActivity act, MainActivity.Pin folder, String appKey) {
        List<String> keys = folderApps(act, folder.key);
        keys.remove(appKey);
        int at = Math.max(0, act.pins.indexOf(folder));
        act.pins.add(Math.min(act.pins.size(), at + 1), new MainActivity.Pin(appKey, 'm'));
        if (keys.size() <= 1) {
            act.pins.remove(folder);
            if (keys.size() == 1) act.pins.add(Math.min(act.pins.size(), at), new MainActivity.Pin(keys.get(0), 'm'));
            act.sp.edit().remove("fapps_" + folder.key).remove("fname_" + folder.key).apply();
        } else {
            setFolderApps(act, folder.key, keys);
        }
        act.savePins();
        act.rebuildStart();
    }

    static void unpackFolder(MainActivity act, MainActivity.Pin folder) {
        List<String> keys = folderApps(act, folder.key);
        int at = Math.max(0, act.pins.indexOf(folder));
        act.pins.remove(folder);
        for (int i = 0; i < keys.size(); i++) {
            if (!act.isPinned(keys.get(i))) {
                act.pins.add(Math.min(act.pins.size(), at + i), new MainActivity.Pin(keys.get(i), 'm'));
            }
        }
        act.sp.edit().remove("fapps_" + folder.key).remove("fname_" + folder.key).apply();
        act.savePins();
        act.exitEdit();
        act.rebuildStart();
    }

    static void addToFolderMenu(final MainActivity act, final MainActivity.Pin pin) {
        List<String> labels = new ArrayList<>();
        List<Runnable> acts = new ArrayList<>();
        for (final MainActivity.Pin f : new ArrayList<>(act.pins)) {
            if (!isFolder(f.key)) continue;
            labels.add(folderName(act, f.key));
            acts.add(() -> {
                List<String> keys = folderApps(act, f.key);
                if (!keys.contains(pin.key)) keys.add(pin.key);
                setFolderApps(act, f.key, keys);
                act.pins.remove(pin);
                act.savePins();
                act.exitEdit();
                act.rebuildStart();
            });
        }
        labels.add("new folder with...");
        acts.add(() -> {
            List<String> l = new ArrayList<>();
            List<Runnable> a = new ArrayList<>();
            for (final MainActivity.Pin other : new ArrayList<>(act.pins)) {
                if (other == pin || !act.byKey.containsKey(other.key)) continue;
                l.add(act.titleOf(other.key));
                a.add(() -> {
                    String key = "folder:" + System.currentTimeMillis();
                    List<String> keys = new ArrayList<>();
                    keys.add(pin.key);
                    keys.add(other.key);
                    setFolderApps(act, key, keys);
                    act.sp.edit().putString("fname_" + key, "folder").apply();
                    act.pins.remove(other);
                    int idx = act.pins.indexOf(pin);
                    if (idx >= 0) {
                        act.pins.set(idx, new MainActivity.Pin(key, pin.size == 's' ? 'm' : pin.size));
                    } else {
                        act.pins.add(new MainActivity.Pin(key, 'm'));
                    }
                    act.savePins();
                    act.exitEdit();
                    act.rebuildStart();
                    renameFolder(act, key);
                });
            }
            act.showMenu("put it with", l, a);
        });
        act.showMenu("add to folder", labels, acts);
    }

    static void renameFolder(final MainActivity act, final String key) {
        final Dialog dlg = act.newOverlay();
        LinearLayout col = new LinearLayout(act);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(act.dp(28), act.dp(16), act.dp(28), act.dp(16));
        col.setClickable(true);
        TextView head = new TextView(act);
        head.setText("folder name");
        head.setTextColor(Color.WHITE);
        head.setTextSize(24);
        head.setTypeface(Typeface.create("sans-serif-light", Typeface.NORMAL));
        head.setPadding(0, 0, 0, act.dp(10));
        col.addView(head);
        final EditText in = new EditText(act);
        in.setText(folderName(act, key));
        in.setSelectAllOnFocus(true);
        in.setTextColor(Color.WHITE);
        in.setTextSize(22);
        in.setSingleLine(true);
        in.setBackgroundColor(MainActivity.CHROME);
        in.setPadding(act.dp(12), act.dp(10), act.dp(12), act.dp(10));
        in.setImeOptions(EditorInfo.IME_ACTION_DONE);
        col.addView(in);
        final Runnable save = () -> {
            String n = in.getText().toString().trim();
            act.sp.edit().putString("fname_" + key, n.isEmpty() ? "folder" : n).apply();
            InputMethodManager imm = (InputMethodManager) act.getSystemService(Context.INPUT_METHOD_SERVICE);
            if (imm != null) imm.hideSoftInputFromWindow(in.getWindowToken(), 0);
            dlg.dismiss();
            act.rebuildStart();
        };
        in.setOnEditorActionListener((v, id, ev) -> {
            save.run();
            return true;
        });
        TextView btn = new TextView(act);
        btn.setText("save");
        btn.setTextColor(Color.WHITE);
        btn.setTextSize(20);
        btn.setGravity(Gravity.CENTER);
        btn.setBackgroundColor(act.accent);
        btn.setPadding(0, act.dp(10), 0, act.dp(10));
        btn.setOnClickListener(v -> save.run());
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        blp.topMargin = act.dp(14);
        col.addView(btn, blp);
        act.showOverlay(dlg, col);
        in.requestFocus();
        if (dlg.getWindow() != null) {
            dlg.getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE
                    | WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        }
    }
}
