package com.ludwig.metrostart;

import android.animation.TimeInterpolator;
import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.view.View;
import android.view.animation.PathInterpolator;

/**
 * Every number that shapes how Metro moves lives here, so the feel can be tuned in one place.
 *
 * Two values live in res/values/motion.xml instead, because the system reads them from an XML
 * animation: how long the opened app waits before it fades in, and how long it fades.
 * Keep (delay + fade) close to OPEN_DURATION_MS.
 */
final class Motion {
    private Motion() {
    }

    // ------------------------------------------------------------------ app open

    /** false = go back to the stock Android clip reveal (no custom transition at all). */
    static final boolean USE_LAUNCHER_TRANSITION = true;

    /** How long the tile takes to grow into the full screen. One UI 9 lands everything in 240 to 280.
     *  The app window's own growth is in res/anim/metro_open_*.xml (260 ms): keep them equal. */
    static final int OPEN_DURATION_MS = 240;

    /** The opening app window starts at this scale, centred on the tile (res/anim/metro_open_*.xml). */
    static final float OPEN_START_SCALE = 0.3f;

    /** Fast start, soft landing, no bounce and no slow tail. */
    static final TimeInterpolator OPEN_INTERPOLATOR = new PathInterpolator(0.2f, 0f, 0f, 1f);

    /** Corner radius of the tile the app grows from, in dp (Metro tiles use 14). */
    static final float TILE_CORNER_DP = 14f;

    /** Corner radius of the expanding surface once it fills the screen, in dp. 28 to 36 looks right. */
    static final float OPEN_END_CORNER_DP = 32f;

    /** The home screen shrinks to this scale behind the opening app (1 = no scaling). */
    static final float HOME_SCALE = 0.96f;

    /** How dark the home screen gets behind the opening app, 0 (none) to 1 (black). */
    static final float HOME_DIM = 0.12f;

    /** Tableau launcher style: the tile's picture stays on the card the whole way, growing this much... */
    static final float TILE_PICTURE_GROW = 0.4f;

    /** ...and losing only this much of its opacity, so the icon is still there when the app appears. */
    static final float TILE_PICTURE_FADE = 0.25f;

    /** The app is started at this part of the opening, so its first frame meets a full card. */
    static final float START_APP_AT = 0.6f;

    /** Windows Phone splash: the card keeps the tile's own colour instead of turning dark. */
    static final boolean SURFACE_KEEPS_TILE_COLOR = true;

    /** Home blurs up to this radius in dp behind the opening app (Android 12+). 0 = no blur. */
    static final float HOME_BLUR_DP = 12f;

    /** Used when the tile's colour can't be read. */
    static final int SURFACE_FALLBACK_COLOR = 0xFF1F1F1F;

    /** The expanding surface turns this colour while it grows, so the app fades in over a calm base. */
    static final int SURFACE_END_COLOR = 0xFF121212;

    /** The colour change is finished at this much of the opening (0 to 1). */
    static final float SURFACE_COLOR_BLEND_END = 0.7f;

    /**
     * If Metro is still on screen this long after an app was started (the app never took over),
     * the transition is rolled back so nothing is left covering the home screen.
     */
    static final int LAUNCH_SAFETY_MS = 2500;

    // ------------------------------------------------------------------ app close

    /**
     * Closing is the opening played backwards. It starts the moment Start is back: a wait before it
     * (360 ms, to let Android's back slide finish) felt slow (Ludwig, Dec 27). 230 ms was
     * too fast to follow ("it's so fast, dude"), so the shrink itself takes its time.
     */
    static final int CLOSE_DURATION_MS = 380;

    /** A softer settle than opening: the surface glides back onto the tile, no bounce. */
    static final TimeInterpolator CLOSE_INTERPOLATOR = new PathInterpolator(0.3f, 0f, 0.2f, 1f);

    /**
     * Closing starts with the card already this far from full (0 to 1), with the tiles around it, so
     * coming back never shows a full screen of colour (Ludwig, Dec 27: closer to One UI's swipe up).
     */
    static final float CLOSE_FROM = 0.85f;

    /** While closing, the card fades away below this progress (0 to 1), on its way to its tile. */
    static final float CLOSE_FADE_FROM = 0.4f;

    // ------------------------------------------------------------------ page swipe

    /** A drag past this fraction of the screen width changes page when you let go. */
    static final float PAGE_SWIPE_THRESHOLD = 0.25f;

    /** A flick faster than this (dp per second) changes page even before the threshold. */
    static final float PAGE_FLING_VELOCITY_DP = 400f;

    /** Settling onto a page takes between these two times, shorter when there's less distance left. */
    static final int PAGE_SETTLE_MIN_MS = 130;
    static final int PAGE_SETTLE_MAX_MS = 230;

    static final TimeInterpolator PAGE_SETTLE_INTERPOLATOR = new PathInterpolator(0.2f, 0f, 0f, 1f);

    /**
     * Strips at the left and right edge of the screen where the system back gesture is switched
     * off, so dragging a page from the edge isn't taken for "back". Android allows at most 200 dp
     * of height per edge, and the strips follow your finger's height.
     */
    static final boolean EDGE_EXCLUDE_ENABLED = true;
    static final float EDGE_EXCLUDE_WIDTH_DP = 32f;
    static final float EDGE_EXCLUDE_HEIGHT_DP = 200f;

    // ------------------------------------------------------------------ the expanding surface

    interface Progress {
        void onProgress(float p);
    }

    /**
     * A full-screen layer that draws the dimmed backdrop and one rounded surface which grows from
     * the tapped tile to the whole screen (open) or the other way round (close). It is added just
     * before an app starts and removed as soon as the home screen is back, so nothing is ever
     * left behind.
     */
    static final class LaunchLayer extends View {
        private final RectF from = new RectF();
        private final RectF cur = new RectF();
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
        private final Bitmap snap;
        private final int tileColor;
        private final float tileRadius, endRadius;
        private final Progress progress;
        private ValueAnimator anim;
        private float p;
        private boolean closing;
        /** The home screen behind is already at full size and sharp: only the card still moves. */
        private boolean homeAtRest;
        private boolean finished;

        LaunchLayer(Context c, RectF tile, Bitmap snapshot, int color, Progress progress) {
            super(c);
            float d = c.getResources().getDisplayMetrics().density;
            from.set(tile);
            snap = snapshot;
            tileColor = color;
            // the app grows from the tile's own corner (square styles square, rounded ones as the tile)
            tileRadius = Math.min(TileCorners.fit(Corners.tile(c), (int) tile.width(), (int) tile.height()),
                    Math.min(tile.width(), tile.height()) / 2f);
            endRadius = OPEN_END_CORNER_DP * d;
            this.progress = progress;
            setClickable(true); // swallow touches while it covers the screen
        }

        boolean isClosing() {
            return closing;
        }

        boolean isFinished() {
            return finished;
        }

        void open() {
            run(p, 1f, OPEN_DURATION_MS, OPEN_INTERPOLATOR, null);
        }

        /** The app covers Start: get ready for the way back, so its first frame is already right. */
        void park() {
            if (closing || finished) return;
            if (anim != null) {
                anim.removeAllUpdateListeners();
                anim.removeAllListeners();
                anim.cancel();
                anim = null;
            }
            restHome();
            setProgress(Math.min(p, CLOSE_FROM));
        }

        /** No blur, no zoom, no dim behind the card from now on. */
        private void restHome() {
            if (homeAtRest) return;
            homeAtRest = true;
            if (progress != null) progress.onProgress(0f);
        }

        void close(Runnable done) {
            if (closing) return;
            closing = true;
            restHome();
            p = Math.min(p, CLOSE_FROM);
            run(p, 0f, CLOSE_DURATION_MS, CLOSE_INTERPOLATOR, done);
        }

        /** Drops everything at once. */
        void finishNow() {
            finished = true;
            if (anim != null) {
                anim.removeAllUpdateListeners();
                anim.removeAllListeners();
                anim.cancel();
                anim = null;
            }
            setProgress(0f);
        }

        private void run(float a, float b, int ms, TimeInterpolator in, Runnable done) {
            if (anim != null) {
                anim.removeAllUpdateListeners();
                anim.removeAllListeners();
                anim.cancel();
            }
            ValueAnimator va = ValueAnimator.ofFloat(a, b);
            va.setDuration(ms);
            va.setInterpolator(in);
            va.addUpdateListener(v -> setProgress((Float) v.getAnimatedValue()));
            va.addListener(new android.animation.AnimatorListenerAdapter() {
                boolean cancelled;

                @Override
                public void onAnimationCancel(android.animation.Animator an) {
                    cancelled = true;
                }

                @Override
                public void onAnimationEnd(android.animation.Animator an) {
                    if (cancelled) return;
                    setProgress(b);
                    if (anim == va) anim = null;
                    if (done != null) done.run();
                }
            });
            anim = va;
            va.start();
        }

        private void setProgress(float v) {
            p = v;
            if (progress != null && !homeAtRest) progress.onProgress(v);
            invalidate();
        }

        private static float clamp01(float v) {
            return v < 0f ? 0f : (v > 1f ? 1f : v);
        }

        private static int mix(int a, int b, float t) {
            int r = (int) (Color.red(a) + (Color.red(b) - Color.red(a)) * t);
            int g = (int) (Color.green(a) + (Color.green(b) - Color.green(a)) * t);
            int bl = (int) (Color.blue(a) + (Color.blue(b) - Color.blue(a)) * t);
            return Color.rgb(r, g, bl);
        }

        @Override
        protected void onDraw(Canvas canvas) {
            float w = getWidth(), h = getHeight();
            if (p > 0f && !homeAtRest) {
                paint.setColor(Color.BLACK);
                paint.setAlpha((int) (255 * HOME_DIM * clamp01(p)));
                canvas.drawRect(0, 0, w, h, paint);
            }
            float alpha = closing ? clamp01(p / CLOSE_FADE_FROM) : 1f;
            if (alpha <= 0f) return;

            cur.left = from.left * (1f - p);
            cur.top = from.top * (1f - p);
            cur.right = from.right + (w - from.right) * p;
            cur.bottom = from.bottom + (h - from.bottom) * p;
            float radius = tileRadius + (endRadius - tileRadius) * p;

            paint.setColor(SURFACE_KEEPS_TILE_COLOR ? tileColor
                    : mix(tileColor, SURFACE_END_COLOR, clamp01(p / SURFACE_COLOR_BLEND_END)));
            paint.setAlpha((int) (255 * alpha));
            canvas.drawRoundRect(cur, radius, radius, paint);

            if (snap != null) {
                float sa = (1f - TILE_PICTURE_FADE * clamp01(p)) * alpha;
                if (sa > 0f) {
                    float cx = cur.centerX(), cy = cur.centerY();
                    float grow = 1f + TILE_PICTURE_GROW * clamp01(p);
                    float hw = from.width() / 2f * grow, hh = from.height() / 2f * grow;
                    paint.setColor(Color.WHITE);
                    paint.setAlpha((int) (255 * sa));
                    canvas.drawBitmap(snap, null, new RectF(cx - hw, cy - hh, cx + hw, cy + hh), paint);
                }
            }
        }
    }
}
