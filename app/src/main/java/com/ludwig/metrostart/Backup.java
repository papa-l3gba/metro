package com.ludwig.metrostart;

import android.content.ContentResolver;
import android.content.SharedPreferences;
import android.net.Uri;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.Iterator;
import java.util.Map;

/** Saves every Metro setting (tiles, colours, layout, weather city...) to a JSON file and back. */
final class Backup {

    private Backup() {
    }

    static void save(ContentResolver cr, Uri uri, SharedPreferences sp) throws Exception {
        JSONObject root = new JSONObject();
        root.put("metroBackup", 1);
        JSONObject prefs = new JSONObject();
        for (Map.Entry<String, ?> e : sp.getAll().entrySet()) {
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
        try (OutputStream out = cr.openOutputStream(uri, "wt")) {
            if (out == null) throw new IllegalStateException("can't write");
            out.write(root.toString(2).getBytes("UTF-8"));
        }
    }

    static void load(ContentResolver cr, Uri uri, SharedPreferences sp) throws Exception {
        String text;
        try (InputStream in = cr.openInputStream(uri)) {
            if (in == null) throw new IllegalStateException("can't read");
            ByteArrayOutputStream bo = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) bo.write(buf, 0, n);
            text = bo.toString("UTF-8");
        }
        JSONObject root = new JSONObject(text);
        if (root.optInt("metroBackup", 0) != 1) throw new IllegalArgumentException("not a Metro backup");
        JSONObject prefs = root.getJSONObject("prefs");
        SharedPreferences.Editor ed = sp.edit().clear();
        Iterator<String> keys = prefs.keys();
        while (keys.hasNext()) {
            String k = keys.next();
            JSONObject item = prefs.getJSONObject(k);
            if (item.has("s")) ed.putString(k, item.getString("s"));
            else if (item.has("i")) ed.putInt(k, item.getInt("i"));
            else if (item.has("l")) ed.putLong(k, item.getLong("l"));
            else if (item.has("f")) ed.putFloat(k, (float) item.getDouble("f"));
            else if (item.has("b")) ed.putBoolean(k, item.getBoolean("b"));
        }
        ed.commit();
    }
}
