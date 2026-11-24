package com.ludwig.metrostart;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.drawable.AdaptiveIconDrawable;
import android.graphics.drawable.Drawable;
import android.os.Build;

/**
 * Turns any app icon into a flat white Windows Phone style glyph.
 *
 * Order of preference:
 *  1. the themed (monochrome) icon layer, when the app ships one
 *  2. the icon minus its background plate colour (keeps inner detail)
 *  3. the icon's silhouette
 * Returns null when nothing readable comes out; the caller then draws the
 * app's first letter instead.
 */
final class Glyphs {

    private Glyphs() {
    }

    static Bitmap original(Drawable d, int g) {
        Bitmap b = Bitmap.createBitmap(g, g, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(b);
        d.setBounds(0, 0, g, g);
        d.draw(c);
        return b;
    }

    static Bitmap white(Drawable d, int g) {
        if (d instanceof AdaptiveIconDrawable) {
            AdaptiveIconDrawable ai = (AdaptiveIconDrawable) d;
            if (Build.VERSION.SDK_INT >= 33 && ai.getMonochrome() != null) {
                return finish(silhouette(layer(ai.getMonochrome(), g)), g);
            }
            Bitmap bg = ai.getBackground() != null ? layer(ai.getBackground(), g) : null;
            Bitmap fg = ai.getForeground() != null ? layer(ai.getForeground(), g) : null;
            Bitmap src = Bitmap.createBitmap(g, g, Bitmap.Config.ARGB_8888);
            Canvas c = new Canvas(src);
            if (bg != null) c.drawBitmap(bg, 0, 0, null);
            if (fg != null) c.drawBitmap(fg, 0, 0, null);

            Integer plate = null;
            if (bg != null) {
                Mode m = mode(bg);
                if (m.frac > 0.6f) plate = m.color;
            }
            if (plate == null && fg != null && !fullBleed(fg)) {
                return finish(silhouette(fg), g);
            }
            if (plate == null) plate = mode(src).color;
            return finish(diff(src, plate), g);
        }

        Bitmap src = original(d, g);
        Mode m = mode(src);
        if (m.coverage > 0.5f && m.frac > 0.25f) return finish(diff(src, m.color), g);
        return finish(silhouette(src), g);
    }

    /** The dominant colour of an icon, or 0 if none stands out. */
    static int plateColor(Drawable d) {
        Bitmap b = original(d, 48);
        Mode m = mode(b);
        return m.frac > 0.3f ? m.color : 0;
    }

    // ------------------------------------------------------------------ internals

    static final class Mode {
        int color;
        float frac;      // share of opaque pixels in the most common colour
        float coverage;  // share of the square that is opaque
    }

    /** Renders an adaptive icon layer, cropped to the visible 72/108 area. */
    private static Bitmap layer(Drawable layer, int g) {
        Bitmap b = Bitmap.createBitmap(g, g, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(b);
        c.translate(-g / 4f, -g / 4f);
        layer.setBounds(0, 0, Math.round(g * 1.5f), Math.round(g * 1.5f));
        layer.draw(c);
        return b;
    }

    private static Mode mode(Bitmap b) {
        int w = b.getWidth(), h = b.getHeight();
        int[] px = new int[w * h];
        b.getPixels(px, 0, w, 0, 0, w, h);
        int[] count = new int[4096];
        long[] rs = new long[4096], gs = new long[4096], bs = new long[4096];
        int opaque = 0;
        for (int p : px) {
            if ((p >>> 24) < 200) continue;
            opaque++;
            int r = (p >> 16) & 0xFF, gg = (p >> 8) & 0xFF, bb = p & 0xFF;
            int k = ((r >> 4) << 8) | ((gg >> 4) << 4) | (bb >> 4);
            count[k]++;
            rs[k] += r;
            gs[k] += gg;
            bs[k] += bb;
        }
        Mode m = new Mode();
        m.coverage = opaque / (float) px.length;
        int best = 0;
        for (int k = 1; k < 4096; k++) if (count[k] > count[best]) best = k;
        int n = Math.max(1, count[best]);
        m.color = Color.rgb((int) (rs[best] / n), (int) (gs[best] / n), (int) (bs[best] / n));
        m.frac = opaque == 0 ? 0 : count[best] / (float) opaque;
        return m;
    }

    private static boolean fullBleed(Bitmap b) {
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

    private static Bitmap silhouette(Bitmap src) {
        int w = src.getWidth(), h = src.getHeight();
        int[] px = new int[w * h];
        src.getPixels(px, 0, w, 0, 0, w, h);
        for (int i = 0; i < px.length; i++) px[i] = (px[i] & 0xFF000000) | 0x00FFFFFF;
        Bitmap out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        out.setPixels(px, 0, w, 0, 0, w, h);
        return out;
    }

    /** Keeps every pixel that differs from the plate colour, painted white. */
    private static Bitmap diff(Bitmap src, int plate) {
        int w = src.getWidth(), h = src.getHeight();
        int[] px = new int[w * h];
        src.getPixels(px, 0, w, 0, 0, w, h);
        int pr = Color.red(plate), pg = Color.green(plate), pb = Color.blue(plate);
        for (int i = 0; i < px.length; i++) {
            int p = px[i];
            int a = p >>> 24;
            int d = Math.max(Math.abs(((p >> 16) & 0xFF) - pr),
                    Math.max(Math.abs(((p >> 8) & 0xFF) - pg), Math.abs((p & 0xFF) - pb)));
            int v = Math.max(0, Math.min(255, (d - 30) * 255 / 60));
            px[i] = ((v * a / 255) << 24) | 0x00FFFFFF;
        }
        Bitmap out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        out.setPixels(px, 0, w, 0, 0, w, h);
        return out;
    }

    /** Crops to the glyph, rejects blobs, and scales it to a consistent size. */
    private static Bitmap finish(Bitmap b, int g) {
        int w = b.getWidth(), h = b.getHeight();
        int[] px = new int[w * h];
        b.getPixels(px, 0, w, 0, 0, w, h);
        int l = w, t = h, r = -1, bt = -1, solid = 0;
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                int a = px[y * w + x] >>> 24;
                if (a > 40) {
                    if (x < l) l = x;
                    if (x > r) r = x;
                    if (y < t) t = y;
                    if (y > bt) bt = y;
                }
                if (a > 128) solid++;
            }
        }
        if (r < 0) return null;
        int bw = r - l + 1, bh = bt - t + 1;
        if (bw < g / 10 && bh < g / 10) return null;
        if (solid > bw * bh * 0.75f) return null; // a plain blob, not a glyph
        float s = g * 0.8f / Math.max(bw, bh);
        float dw = bw * s, dh = bh * s;
        Bitmap out = Bitmap.createBitmap(g, g, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(out);
        Paint p = new Paint(Paint.FILTER_BITMAP_FLAG | Paint.ANTI_ALIAS_FLAG);
        c.drawBitmap(b, new Rect(l, t, r + 1, bt + 1),
                new RectF((g - dw) / 2f, (g - dh) / 2f, (g + dw) / 2f, (g + dh) / 2f), p);
        return out;
    }
}
