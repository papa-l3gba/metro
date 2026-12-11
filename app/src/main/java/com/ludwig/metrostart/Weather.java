package com.ludwig.metrostart;

import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Weather from Open-Meteo (free, no account or key). The city is chosen by name
 * because the M21 has no GPS. Results are cached in prefs so the tile shows
 * the last reading instantly and works offline.
 */
final class Weather {

    interface Done<T> {
        void done(T result);
    }

    static final class Place {
        String name;
        double lat, lon;

        @Override
        public String toString() {
            return name;
        }
    }

    static final long MAX_AGE = 30 * 60 * 1000L;

    private final SharedPreferences sp;
    private final ExecutorService io = Executors.newSingleThreadExecutor();
    private final Handler main = new Handler(Looper.getMainLooper());
    private boolean busy;

    Weather(SharedPreferences sp) {
        this.sp = sp;
    }

    boolean hasPlace() {
        return sp.contains("wxLat");
    }

    String city() {
        return sp.getString("wxCity", "");
    }

    boolean fahrenheit() {
        return sp.getBoolean("wxF", false);
    }

    boolean hasReading() {
        return sp.contains("wxTemp");
    }

    int temp() {
        return Math.round(sp.getFloat("wxTemp", 0));
    }

    int high() {
        return Math.round(sp.getFloat("wxHigh", 0));
    }

    int low() {
        return Math.round(sp.getFloat("wxLow", 0));
    }

    int code() {
        return sp.getInt("wxCode", 0);
    }

    boolean isDay() {
        return sp.getBoolean("wxDay", true);
    }

    void setPlace(Place p) {
        sp.edit().putString("wxCity", p.name)
                .putFloat("wxLat", (float) p.lat).putFloat("wxLon", (float) p.lon)
                .remove("wxTemp").remove("wxAt").apply();
    }

    void setFahrenheit(boolean f) {
        sp.edit().putBoolean("wxF", f).remove("wxAt").apply();
    }

    boolean stale() {
        return System.currentTimeMillis() - sp.getLong("wxAt", 0) > MAX_AGE;
    }

    /** Fetches a fresh reading when the cached one is older than 30 minutes (or force). */
    private long lastTry;

    void refresh(boolean force, final Runnable changed) {
        if (!hasPlace() || busy || (!force && !stale())) return;
        long now = System.currentTimeMillis();
        if (!force && now - lastTry < 5 * 60 * 1000L) return; // offline: don't hammer
        lastTry = now;
        busy = true;
        final double lat = sp.getFloat("wxLat", 0), lon = sp.getFloat("wxLon", 0);
        final boolean f = fahrenheit();
        io.execute(() -> {
            try {
                String url = String.format(Locale.ROOT,
                        "https://api.open-meteo.com/v1/forecast?latitude=%.4f&longitude=%.4f"
                                + "&current=temperature_2m,weather_code,is_day"
                                + "&hourly=temperature_2m,weather_code,is_day"
                                + "&daily=weather_code,temperature_2m_max,temperature_2m_min,precipitation_probability_max"
                                + "&forecast_days=6&timezone=auto%s",
                        lat, lon, f ? "&temperature_unit=fahrenheit" : "");
                JSONObject j = new JSONObject(get(url));
                JSONObject cur = j.getJSONObject("current");
                JSONObject daily = j.getJSONObject("daily");
                final float t = (float) cur.getDouble("temperature_2m");
                final int c = cur.getInt("weather_code");
                final boolean day = cur.optInt("is_day", 1) == 1;
                final float hi = (float) daily.getJSONArray("temperature_2m_max").getDouble(0);
                final float lo = (float) daily.getJSONArray("temperature_2m_min").getDouble(0);
                HourlyWx.store(sp, j); // the clock tile's hourly strip
                DailyWx.store(sp, j); // the weather tile's 5-day back
                main.post(() -> {
                    busy = false;
                    sp.edit().putFloat("wxTemp", t).putInt("wxCode", c).putBoolean("wxDay", day)
                            .putFloat("wxHigh", hi).putFloat("wxLow", lo)
                            .putLong("wxAt", System.currentTimeMillis()).apply();
                    changed.run();
                });
            } catch (Exception e) {
                main.post(() -> busy = false);
            }
        });
    }

    /** City search for the location picker. Calls back with an empty list on failure. */
    void search(final String query, final Done<List<Place>> cb) {
        io.execute(() -> {
            final List<Place> out = new ArrayList<>();
            try {
                String url = "https://geocoding-api.open-meteo.com/v1/search?count=8&format=json&name="
                        + URLEncoder.encode(query, "UTF-8")
                        + "&language=" + Locale.getDefault().getLanguage();
                JSONObject j = new JSONObject(get(url));
                JSONArray rs = j.optJSONArray("results");
                if (rs != null) {
                    for (int i = 0; i < rs.length(); i++) {
                        JSONObject r = rs.getJSONObject(i);
                        Place p = new Place();
                        StringBuilder n = new StringBuilder(r.getString("name"));
                        String a1 = r.optString("admin1", "");
                        String co = r.optString("country", "");
                        if (!a1.isEmpty() && !a1.equals(r.getString("name"))) n.append(", ").append(a1);
                        if (!co.isEmpty()) n.append(", ").append(co);
                        p.name = n.toString();
                        p.lat = r.getDouble("latitude");
                        p.lon = r.getDouble("longitude");
                        out.add(p);
                    }
                }
            } catch (Exception ignored) {
            }
            main.post(() -> cb.done(out));
        });
    }

    private static String get(String url) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setConnectTimeout(10000);
        c.setReadTimeout(10000);
        try (InputStream in = c.getInputStream()) {
            ByteArrayOutputStream bo = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) bo.write(buf, 0, n);
            return bo.toString("UTF-8");
        } finally {
            c.disconnect();
        }
    }

    // ------------------------------------------------------------------ WMO weather codes

    static String describe(int code) {
        if (code == 0) return "clear";
        if (code <= 2) return "partly cloudy";
        if (code == 3) return "cloudy";
        if (code == 45 || code == 48) return "fog";
        if (code >= 51 && code <= 57) return "drizzle";
        if (code >= 61 && code <= 67) return "rain";
        if (code >= 71 && code <= 77) return "snow";
        if (code >= 80 && code <= 82) return "showers";
        if (code == 85 || code == 86) return "snow showers";
        if (code >= 95) return "thunderstorm";
        return "";
    }

    static int icon(int code, boolean day) {
        if (code == 0) return day ? Icon.SUN : Icon.MOON;
        if (code <= 2) return day ? Icon.PARTLY : Icon.CLOUD;
        if (code == 3) return Icon.CLOUD;
        if (code == 45 || code == 48) return Icon.FOG;
        if ((code >= 71 && code <= 77) || code == 85 || code == 86) return Icon.SNOW;
        if (code >= 95) return Icon.STORM;
        return Icon.RAIN;
    }
}
