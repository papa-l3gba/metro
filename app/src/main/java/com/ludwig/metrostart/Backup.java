package com.ludwig.metrostart;

import android.content.ContentResolver;
import android.content.SharedPreferences;
import android.net.Uri;
import android.util.Base64;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.Iterator;
import java.util.Map;

/**
 * Saves every Metro setting (tile positions, sizes, colours, layout, weather city...) and the
 * background picture to a JSON file and back. The Home Assistant token lives in the separate "secret"
 * prefs file and is never read here; any key that looks like a secret is skipped both ways.
 */
final class Backup {

    private Backup() {
    }

    static boolean secretKey(String k) {
        String l = k.toLowerCase(java.util.Locale.ROOT);
        return l.contains("token") || l.contains("secret") || l.contains("password");
    }

    static void save(ContentResolver cr, Uri uri, SharedPreferences sp, File filesDir) throws Exception {
        JSONObject root = new JSONObject();
        root.put("metroBackup", 1);
        JSONObject prefs = new JSONObject();
        for (Map.Entry<String, ?> e : sp.getAll().entrySet()) {
            if (secretKey(e.getKey())) continue;
            Object v = e.getValue();
            JSONObject item = new JSONObject();
            if (v instanceof String) item.put("s", v);
            else if (v instanceof Integer) item.put("i", v);
            else if (v instanceof Long) item.put("l", v);
            else if (v instanceof Float) item.put("f", ((Float) v).doubleValue());
            else if (v instanceof Boolean) item.put("b", v);
            else continue;
            prefs.put(e.getKey(), item);
        }
        root.put("prefs", prefs);
        File bg = new File(filesDir, "background.jpg");
        if (bg.isFile()) {
            try (InputStream in = new FileInputStream(bg)) {
                root.put("background", Base64.encodeToString(readAll(in), Base64.NO_WRAP));
            }
        }
        try (OutputStream out = cr.openOutputStream(uri, "wt")) {
            if (out == null) throw new IllegalStateException("can't write");
            out.write(root.toString(2).getBytes("UTF-8"));
        }
    }

    static byte[] readAll(InputStream in) throws Exception {
        ByteArrayOutputStream bo = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int n;
        while ((n = in.read(buf)) > 0) bo.write(buf, 0, n);
        return bo.toByteArray();
    }

    static void load(ContentResolver cr, Uri uri, SharedPreferences sp, File filesDir) throws Exception {
        String text;
        try (InputStream in = cr.openInputStream(uri)) {
            if (in == null) throw new IllegalStateException("can't read");
            text = new String(readAll(in), "UTF-8");
        }
        JSONObject root = new JSONObject(text);
        if (root.optInt("metroBackup", 0) != 1) throw new IllegalArgumentException("not a Metro backup");
        JSONObject prefs = root.getJSONObject("prefs");
        SharedPreferences.Editor ed = sp.edit().clear();
        Iterator<String> keys = prefs.keys();
        while (keys.hasNext()) {
            String k = keys.next();
            if (secretKey(k)) continue;
            JSONObject item = prefs.getJSONObject(k);
            if (item.has("s")) ed.putString(k, item.getString("s"));
            else if (item.has("i")) ed.putInt(k, item.getInt("i"));
            else if (item.has("l")) ed.putLong(k, item.getLong("l"));
            else if (item.has("f")) ed.putFloat(k, (float) item.getDouble("f"));
            else if (item.has("b")) ed.putBoolean(k, item.getBoolean("b"));
        }
        ed.commit();
        String bg = root.optString("background", "");
        if (!bg.isEmpty()) {
            try (OutputStream out = new FileOutputStream(new File(filesDir, "background.jpg"))) {
                out.write(Base64.decode(bg, Base64.NO_WRAP));
            }
        }
    }
}
