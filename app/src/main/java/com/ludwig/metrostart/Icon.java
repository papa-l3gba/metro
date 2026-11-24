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
            NOTE = 6, CLOSE = 7, RESIZE = 8, COLOR = 9;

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
            default:
                break;
        }
        if (!path.isEmpty() && type != NOTE && type != RESIZE) c.drawPath(path, fill);
        c.restore();
    }

    private void tri(float x1, float y1, float x2, float y2, float x3, float y3) {
        path.moveTo(x1, y1);
        path.lineTo(x2, y2);
        path.lineTo(x3, y3);
        path.close();
    }
}
