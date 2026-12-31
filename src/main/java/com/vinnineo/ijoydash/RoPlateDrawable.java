package com.vinnineo.ijoydash;

import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.DashPathEffect;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.RectF;
import android.graphics.drawable.Drawable;

/** v44_29: RO-плашка — фон панели + пунктирная обводка (GradientDrawable пунктир не умеет). */
public class RoPlateDrawable extends Drawable {
    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint line = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF r = new RectF();
    private final float radius;

    public RoPlateDrawable(int fillColor, int strokeColor, float radiusPx,
                           float strokePx, float dashOnPx, float dashOffPx) {
        fill.setStyle(Paint.Style.FILL);
        fill.setColor(fillColor);
        line.setStyle(Paint.Style.STROKE);
        line.setColor(strokeColor);
        line.setStrokeWidth(strokePx);
        line.setPathEffect(new DashPathEffect(new float[]{dashOnPx, dashOffPx}, 0));
        this.radius = radiusPx;
    }

    @Override public void draw(Canvas c) {
        r.set(getBounds());
        float inset = line.getStrokeWidth() / 2f;
        r.inset(inset, inset);
        c.drawRoundRect(r, radius, radius, fill);
        c.drawRoundRect(r, radius, radius, line);
    }

    @Override public void setAlpha(int a) { fill.setAlpha(a); line.setAlpha(a); }
    @Override public void setColorFilter(ColorFilter f) { fill.setColorFilter(f); line.setColorFilter(f); }
    @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
}
