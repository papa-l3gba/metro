package com.ludwig.metrostart;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.view.View;

/** Small flat vector icons drawn on a 24 unit grid, so no image assets are needed. */
class Icon extends View {

    static final int PREV = 0, PLAY = 1, PAUSE = 2, NEXT = 3, SEARCH = 4, SETTINGS = 5,
            NOTE = 6, CLOSE = 7, RESIZE = 8, COLOR = 9,
            SUN = 10, MOON = 11, PARTLY = 12, CLOUD = 13, RAIN = 14, SNOW = 15, STORM = 16, FOG = 17,
            PHOTO = 18, MOTION = 19, DOWNLOAD = 20, UPLOAD = 21;

    int type;
    int color = Color.WHITE;
    float pad;
    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint stroke = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path path = new Path();

    Icon(Context c, int type, float pad) {
        super(c);
        this.type = type;
        this.pad = pad;
        fill.setStyle(Paint.Style.FILL);
        stroke.setStyle(Paint.Style.STROKE);
        stroke.setStrokeCap(Paint.Cap.ROUND);
        stroke.setStrokeJoin(Paint.Join.ROUND);
    }

    void setType(int t) {
        if (t != type) {
            type = t;
            invalidate();
        }
    }

    void setColor(int c) {
        color = c;
        invalidate();
    }

    @Override
    protected void onDraw(Canvas c) {
        float s = Math.min(getWidth(), getHeight());
        float inner = s * (1 - 2 * pad);
        c.save();
        c.translate((getWidth() - inner) / 2f, (getHeight() - inner) / 2f);
        c.scale(inner / 24f, inner / 24f);
        fill.setColor(color);
        stroke.setColor(color);
        stroke.setStrokeWidth(2f);
        path.reset();
        switch (type) {
            case PLAY:
                tri(7, 4.5f, 19.5f, 12, 7, 19.5f);
                break;
            case PAUSE:
                c.drawRect(6, 5, 10, 19, fill);
                c.drawRect(14, 5, 18, 19, fill);
                break;
            case PREV:
                c.drawRect(5, 6, 7.5f, 18, fill);
                tri(19, 6, 9, 12, 19, 18);
                break;
            case NEXT:
                c.drawRect(16.5f, 6, 19, 18, fill);
                tri(5, 6, 15, 12, 5, 18);
                break;
            case SEARCH:
                stroke.setStrokeWidth(2.2f);
                c.drawCircle(10, 10, 6, stroke);
                c.drawLine(14.5f, 14.5f, 20, 20, stroke);
                break;
            case SETTINGS:
                stroke.setStrokeWidth(3f);
                c.drawCircle(12, 12, 6.3f, stroke);
                for (int i = 0; i < 8; i++) {
                    c.save();
                    c.rotate(i * 45f, 12, 12);
                    c.drawRect(10.4f, 1.6f, 13.6f, 5.2f, fill);
                    c.restore();
                }
                break;
            case NOTE:
                c.drawCircle(8, 17, 3.2f, fill);
                c.drawRect(9.6f, 4, 11.2f, 17, fill);
                path.moveTo(11.2f, 4);
                path.lineTo(18, 6.5f);
                path.lineTo(18, 9.5f);
                path.lineTo(11.2f, 7);
                path.close();
                c.drawPath(path, fill);
                break;
            case CLOSE:
                stroke.setStrokeWidth(2.4f);
                c.drawLine(6, 6, 18, 18, stroke);
                c.drawLine(18, 6, 6, 18, stroke);
                break;
            case RESIZE:
                stroke.setStrokeWidth(2.2f);
                c.drawLine(6, 6, 18, 18, stroke);
                path.moveTo(6, 13);
                path.lineTo(6, 6);
                path.lineTo(13, 6);
                path.moveTo(11, 18);
                path.lineTo(18, 18);
                path.lineTo(18, 11);
                c.drawPath(path, stroke);
                break;
            case COLOR:
                c.drawRect(4, 4, 11, 11, fill);
                c.drawRect(13, 4, 20, 11, fill);
                c.drawRect(4, 13, 11, 20, fill);
                c.drawRect(13, 13, 20, 20, fill);
                break;
            case SUN:
                sun(c, 12, 12, 4.2f, 1f);
                break;
            case MOON:
                path.addCircle(12, 12, 8, Path.Direction.CW);
                Path cut = new Path();
                cut.addCircle(16.5f, 8.5f, 7, Path.Direction.CW);
                path.op(cut, Path.Op.DIFFERENCE);
                c.drawPath(path, fill);
                path.reset();
                break;
            case PARTLY:
                sun(c, 8.5f, 8.5f, 3.2f, 0.75f);
                cloud(c, 2.5f, 3.5f, 0.85f);
                break;
            case CLOUD:
                cloud(c, 0, 0, 1f);
                break;
            case RAIN:
                cloud(c, 0, -3, 1f);
                stroke.setStrokeWidth(1.8f);
                c.drawLine(8, 17, 6.5f, 21, stroke);
                c.drawLine(12.5f, 17, 11, 21, stroke);
                c.drawLine(17, 17, 15.5f, 21, stroke);
                break;
            case SNOW:
                cloud(c, 0, -3, 1f);
                c.drawCircle(7.5f, 19, 1.3f, fill);
                c.drawCircle(12, 21, 1.3f, fill);
                c.drawCircle(16.5f, 19, 1.3f, fill);
                break;
            case STORM:
                cloud(c, 0, -3, 1f);
                path.moveTo(13, 15);
                path.lineTo(9.5f, 20);
                path.lineTo(12, 20);
                path.lineTo(10.5f, 23.5f);
                path.lineTo(15, 18);
                path.lineTo(12.5f, 18);
                path.close();
                c.drawPath(path, fill);
                path.reset();
                break;
            case FOG:
                stroke.setStrokeWidth(2f);
                c.drawLine(4, 8, 20, 8, stroke);
                c.drawLine(2, 12, 18, 12, stroke);
                c.drawLine(5, 16, 21, 16, stroke);
                break;
            case PHOTO:
                stroke.setStrokeWidth(2f);
                c.drawRect(3, 5, 21, 19, stroke);
                c.drawCircle(8.5f, 10, 1.8f, fill);
                path.moveTo(4, 18);
                path.lineTo(10, 12.5f);
                path.lineTo(14, 16);
                path.lineTo(16.5f, 13.5f);
                path.lineTo(20, 18);
                path.close();
                c.drawPath(path, fill);
                path.reset();
                break;
            case MOTION:
                stroke.setStrokeWidth(2f);
                c.drawRect(4, 4, 20, 20, stroke);
                path.moveTo(12, 7);
                path.lineTo(16, 11);
                path.lineTo(8, 11);
                path.close();
                path.moveTo(12, 17);
                path.lineTo(16, 13);
                path.lineTo(8, 13);
                path.close();
                c.drawPath(path, fill);
                path.reset();
                break;
            case DOWNLOAD:
            case UPLOAD:
                stroke.setStrokeWidth(2.2f);
                c.drawLine(12, 3, 12, 15, stroke);
                if (type == DOWNLOAD) {
                    path.moveTo(7, 10.5f);
                    path.lineTo(12, 15.5f);
                    path.lineTo(17, 10.5f);
                } else {
                    path.moveTo(7, 7.5f);
                    path.lineTo(12, 2.5f);
                    path.lineTo(17, 7.5f);
                }
                c.drawPath(path, stroke);
                path.reset();
                c.drawLine(4, 20, 20, 20, stroke);
                break;
            default:
                break;
        }
        if (!path.isEmpty() && type != NOTE && type != RESIZE) c.drawPath(path, fill);
        c.restore();
    }

    private void sun(Canvas c, float cx, float cy, float r, float scale) {
        c.drawCircle(cx, cy, r, fill);
        stroke.setStrokeWidth(1.8f * scale);
        for (int i = 0; i < 8; i++) {
            double a = Math.PI / 4 * i;
            float r1 = r + 2.2f * scale, r2 = r + 4.6f * scale;
            c.drawLine(cx + (float) Math.cos(a) * r1, cy + (float) Math.sin(a) * r1,
                    cx + (float) Math.cos(a) * r2, cy + (float) Math.sin(a) * r2, stroke);
        }
    }

    /** A flat cloud centred on the grid, nudged by dx/dy and scaled around its middle. */
    private void cloud(Canvas c, float dx, float dy, float s) {
        c.save();
        c.translate(dx, dy);
        c.scale(s, s, 12, 14);
        Path p = new Path();
        p.addCircle(8, 14, 4.5f, Path.Direction.CW);
        p.addCircle(13, 11, 5.5f, Path.Direction.CW);
        p.addCircle(17.5f, 14.5f, 4f, Path.Direction.CW);
        p.addRect(8, 14, 17.5f, 18.5f, Path.Direction.CW);
        c.drawPath(p, fill);
        c.restore();
    }

    private void tri(float x1, float y1, float x2, float y2, float x3, float y3) {
        path.moveTo(x1, y1);
        path.lineTo(x2, y2);
        path.lineTo(x3, y3);
        path.close();
    }
}
