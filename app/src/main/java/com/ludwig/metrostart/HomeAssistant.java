package com.ludwig.metrostart;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Reads Home Assistant's REST API (/api/states) for the Home Assistant live tile: which doors are
 * open and which lights are on. The URL and long-lived token Ludwig types in Settings live in the
 * "secret" prefs file on the device only, never in the app, the code or a layout backup.
 */
final class HomeAssistant {
    private HomeAssistant() {
    }

    static final String[] APPS = {
            "io.homeassistant.companion.android",
            "io.homeassistant.companion.android.minimal",
    };

    static boolean isApp(String pkg) {
        for (String a : APPS) if (a.equals(pkg)) return true;
        return false;
    }

    static final class State {
        final List<String> doors = new ArrayList<>();   // names of open doors
        final List<String> lights = new ArrayList<>();  // names of lights that are on
        String error;
        long at;
    }

    private static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences("secret", Context.MODE_PRIVATE);
    }

    static String url(Context c) {
        return prefs(c).getString("haUrl", "");
    }

    static String token(Context c) {
        return prefs(c).getString("haToken", "");
    }

    static boolean configured(Context c) {
        return !url(c).isEmpty() && !token(c).isEmpty();
    }

    static void save(Context c, String url, String token) {
        SharedPreferences.Editor ed = prefs(c).edit();
        if (url != null) {
            ed.putString("haUrl", ServerUrl.normalizeSaved(url, false));
        }
        if (token != null && !token.trim().isEmpty()) ed.putString("haToken", token.trim());
        ed.apply();
    }

    static void clear(Context c) {
        prefs(c).edit().remove("haUrl").remove("haToken").apply();
    }

    /** Blocking: call it off the main thread. */
    static State fetch(Context c) {
        State s = new State();
        s.at = System.currentTimeMillis();
        try {
            java.util.Map<String, String> headers = new java.util.LinkedHashMap<>();
            headers.put("Authorization", "Bearer " + token(c));
            headers.put("Content-Type", "application/json");
            kotlin.Pair<Integer, byte[]> res = ServerUrl.executeAuth(
                    url(c) + "/api/states", "GET", 6000, 10000, headers, null);
            int code = res.getFirst();
            byte[] body = res.getSecond();
            if (code == 401) throw new Exception("token refused");
            if (code != 200 || body == null) throw new Exception("http " + code);
            JSONArray arr = new JSONArray(new String(body, "UTF-8"));
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.optJSONObject(i);
                if (o == null) continue;
                String id = o.optString("entity_id");
                String st = o.optString("state");
                JSONObject at = o.optJSONObject("attributes");
                String name = at != null ? at.optString("friendly_name", id) : id;
                String dc = at != null ? at.optString("device_class", "") : "";
                if (id.startsWith("light.")) {
                    if ("on".equals(st)) s.lights.add(name);
                } else if (id.startsWith("binary_sensor.")) {
                    if ("on".equals(st) && (dc.equals("door") || dc.equals("garage_door") || dc.equals("opening")))
                        s.doors.add(name);
                } else if (id.startsWith("cover.")) {
                    if (("open".equals(st) || "opening".equals(st)) && (dc.equals("door") || dc.equals("garage") || dc.equals("gate")))
                        s.doors.add(name);
                }
            }
            Collections.sort(s.doors, String.CASE_INSENSITIVE_ORDER);
            Collections.sort(s.lights, String.CASE_INSENSITIVE_ORDER);
        } catch (Exception e) {
            s.error = e.getMessage() != null ? e.getMessage() : e.getClass().getSimpleName();
        }
        return s;
    }
}
