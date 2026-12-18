package com.ludwig.metrostart;

import android.content.ContentResolver;
import android.content.SharedPreferences;
import android.net.Uri;
import android.util.Base64;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Saves every Metro setting (tile positions, sizes, colours, layout, weather city, player sets...)
 * and the background picture to a JSON file and back. Secrets live in the separate "secret" prefs
 * file and are never read here; any key that looks like a secret or API key is skipped both ways.
 */
final class Backup {

    private Backup() {
    }

    static boolean secretKey(String k) {
        if (k == null) return true;
        String l = k.toLowerCase(Locale.ROOT);
        return l.contains("token") || l.contains("secret") || l.contains("password")
                || l.contains("apikey") || l.contains("api_key") || l.contains("private_key")
                || l.contains("auth_key") || l.equals("immich_key");
    }

    static JSONObject serializePrefs(Map<String, ?> all) throws Exception {
        JSONObject prefs = new JSONObject();
        for (Map.Entry<String, ?> e : all.entrySet()) {
            String key = e.getKey();
            if (secretKey(key)) continue;
            Object v = e.getValue();
            JSONObject item = new JSONObject();
            if (v instanceof String) {
                item.put("s", v);
            } else if (v instanceof Integer) {
                item.put("i", v);
            } else if (v instanceof Long) {
                item.put("l", v);
            } else if (v instanceof Float) {
                float fv = (Float) v;
                if (Float.isNaN(fv) || Float.isInfinite(fv)) continue;
                item.put("f", (double) fv);
            } else if (v instanceof Boolean) {
                item.put("b", v);
            } else if (v instanceof Set<?>) {
                JSONArray arr = new JSONArray();
                for (Object elem : (Set<?>) v) {
                    if (elem instanceof String) arr.put(elem);
                }
                item.put("set", arr);
            } else {
                continue;
            }
            prefs.put(key, item);
        }
        return prefs;
    }

    /** Parses and validates all backed-up preference entries before mutating SharedPreferences. */
    static Map<String, Object> deserializePrefs(JSONObject prefs) throws Exception {
        Map<String, Object> out = new LinkedHashMap<>();
        Iterator<String> keys = prefs.keys();
        while (keys.hasNext()) {
            String k = keys.next();
            if (secretKey(k)) continue;
            JSONObject item = prefs.getJSONObject(k);
            if (item.has("s")) {
                out.put(k, item.getString("s"));
            } else if (item.has("i")) {
                out.put(k, item.getInt("i"));
            } else if (item.has("l")) {
                out.put(k, item.getLong("l"));
            } else if (item.has("f")) {
                out.put(k, (float) item.getDouble("f"));
            } else if (item.has("b")) {
                out.put(k, item.getBoolean("b"));
            } else if (item.has("set")) {
                JSONArray arr = item.getJSONArray("set");
                Set<String> set = new LinkedHashSet<>();
                for (int i = 0; i < arr.length(); i++) {
                    set.add(arr.getString(i));
                }
                out.put(k, set);
            }
        }
        return out;
    }

    static void save(ContentResolver cr, Uri uri, SharedPreferences sp, File filesDir) throws Exception {
        JSONObject root = new JSONObject();
        root.put("metroBackup", 1);
        root.put("prefs", serializePrefs(sp.getAll()));
        File bg = new File(filesDir, "background.jpg");
        if (bg.isFile()) {
            try (InputStream in = new FileInputStream(bg)) {
                root.put("background", Base64.encodeToString(readAll(in), Base64.NO_WRAP));
            }
        }
        try (OutputStream out = cr.openOutputStream(uri, "wt")) {
            if (out == null) throw new IllegalStateException("can't write");
            out.write(root.toString(2).getBytes(StandardCharsets.UTF_8));
        }
    }

    static byte[] readAll(InputStream in) throws Exception {
        ByteArrayOutputStream bo = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int n;
        while ((n = in.read(buf)) > 0) bo.write(buf, 0, n);
        return bo.toByteArray();
    }

    @SuppressWarnings("unchecked")
    static void load(ContentResolver cr, Uri uri, SharedPreferences sp, File filesDir) throws Exception {
        String text;
        try (InputStream in = cr.openInputStream(uri)) {
            if (in == null) throw new IllegalStateException("can't read");
            text = new String(readAll(in), StandardCharsets.UTF_8);
        }
        JSONObject root = new JSONObject(text);
        if (root.optInt("metroBackup", 0) != 1) throw new IllegalArgumentException("not a Metro backup");
        JSONObject prefsObj = root.getJSONObject("prefs");
        // Validate every entry and decode background bytes BEFORE clearing current SharedPreferences
        Map<String, Object> parsed = deserializePrefs(prefsObj);
        String bg = root.optString("background", "");
        byte[] bgBytes = bg.isEmpty() ? null : Base64.decode(bg, Base64.NO_WRAP);

        if (bgBytes != null) {
            File tmp = new File(filesDir, "background.jpg.tmp");
            File dst = new File(filesDir, "background.jpg");
            try (OutputStream out = new FileOutputStream(tmp)) {
                out.write(bgBytes);
            }
            if (!tmp.renameTo(dst)) {
                try (OutputStream out = new FileOutputStream(dst)) {
                    out.write(bgBytes);
                }
                //noinspection ResultOfMethodCallIgnored
                tmp.delete();
            }
        }

        SharedPreferences.Editor ed = sp.edit().clear();
        for (Map.Entry<String, Object> e : parsed.entrySet()) {
            String k = e.getKey();
            Object v = e.getValue();
            if (v instanceof String) ed.putString(k, (String) v);
            else if (v instanceof Integer) ed.putInt(k, (Integer) v);
            else if (v instanceof Long) ed.putLong(k, (Long) v);
            else if (v instanceof Float) ed.putFloat(k, (Float) v);
            else if (v instanceof Boolean) ed.putBoolean(k, (Boolean) v);
            else if (v instanceof Set<?>) ed.putStringSet(k, (Set<String>) v);
        }
        ed.commit();
    }
}
