package com.vinnineo.ijoydash;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.DashPathEffect;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.util.AttributeSet;
import android.view.View;

import java.util.Locale;

/** v44_29: схематичная колонка вместо легенды под машиной: ДВЕРИ (2×2 + багажник),
 *  ОКНА (2×2), РУЛЬ (угол). Закрыт — контур, открыт — янтарная заливка,
 *  нет данных — тусклый пунктир. Порядок квадратов = углы машины (нос сверху). */
public class StateColumnView extends View {
    private final int C_PANEL2 = Palette.get().panel2;
    private final int C_CYAN = Palette.get().cyan;
    private final int C_AMBER = Palette.get().amber;
    private final int C_DIM = Palette.get().dim;
    private final int C_FAINT = Palette.get().faint;

    private final int[] doors = {-1, -1, -1, -1, -1};
    private final int[] wins  = {-1, -1, -1, -1};
    private float steerDeg;
    private boolean steerKnown;

    private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF r = new RectF();

    public StateColumnView(Context c, AttributeSet a) { super(c, a); }

    // v46_8: guard по длине — arraycopy с константами иначе AIOOBE на коротком массиве
    public void setDoors(int[] d) {
        if (d == null || d.length < 5) return;
        System.arraycopy(d, 0, doors, 0, 5);
        invalidate();
    }

    public void setWindows(int[] w) {
        if (w == null || w.length < 4) return;
        System.arraycopy(w, 0, wins, 0, 4);
        invalidate();
    }

    public void setSteer(float deg, boolean known) {
        if (deg != steerDeg || known != steerKnown) { steerDeg = deg; steerKnown = known; invalidate(); }
    }

    public void clear() {
        for (int i = 0; i < 5; i++) doors[i] = -1;
        for (int i = 0; i < 4; i++) wins[i] = -1;
        steerKnown = false;
        invalidate();
    }

    @Override protected void onDraw(Canvas c) {
        float d = getResources().getDisplayMetrics().density;
        float W = getWidth();
        float pad = 8 * d, gap = 8 * d;
        float sq = (W - 2 * pad - gap) / 2f;
        float y = pad;

        label(c, "Двери", pad, y + 9 * d, d);
        y += 12 * d + 6 * d;
        y = grid(c, doors, y, pad, sq, gap, d);
        y += gap;
        cell(c, doors[4], pad, y, 2 * sq + gap, 14 * d, d);   // багажник: шириной в 2 квадрата
        y += 14 * d + 18 * d;

        label(c, "Окна", pad, y + 9 * d, d);
        y += 12 * d + 6 * d;
        y = grid(c, wins, y, pad, sq, gap, d);
        y += 18 * d;

        label(c, "Руль", pad, y + 9 * d, d);
        y += 12 * d + 6 * d;
        p.setTextSize(16 * d);
        p.setTypeface(Typeface.DEFAULT_BOLD);
        p.setColor(steerKnown ? C_CYAN : C_FAINT);
        String s = steerKnown
                ? String.format(Locale.US, "%.1f°", steerDeg).replace('.', ',').replace("-", "−")
                : "—";
        float maxWidth = W - 2 * pad;
        float textWidth = p.measureText(s);
        if (maxWidth > 0 && textWidth > maxWidth) p.setTextSize(p.getTextSize() * maxWidth / textWidth);
        c.drawText(s, pad, y + 16 * d, p);
    }

    private void label(Canvas canvas, String text, float x, float y, float density) {
        p.setTypeface(Typeface.DEFAULT);
        p.setTextSize(10 * density);
        p.setColor(C_DIM);
        p.setStyle(Paint.Style.FILL);
        canvas.drawText(text, x, y, p);
    }

    /** 2×2 квадрата; возвращает y нижнего края. */
    private float grid(Canvas c, int[] st, float y, float pad, float sq, float gap, float d) {
        for (int i = 0; i < 4; i++) {
            float x = pad + (i % 2) * (sq + gap);
            float yy = y + (i / 2) * (sq + gap);
            cell(c, st[i], x, yy, sq, sq, d);
        }
        return y + 2 * sq + gap;
    }

    private void cell(Canvas c, int state, float x, float y, float w, float h, float d) {
        r.set(x, y, x + w, y + h);
        float rad = 3 * d;
        p.setStyle(Paint.Style.FILL);
        p.setColor(state == 1 ? C_AMBER : C_PANEL2);
        c.drawRoundRect(r, rad, rad, p);
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(1.5f * d);
        if (state == 1) {
            p.setColor(C_AMBER);
            p.setPathEffect(null);
        } else if (state == 0) {
            p.setColor(C_DIM);
            p.setPathEffect(null);
        } else {
            p.setColor(C_FAINT);
            p.setPathEffect(new DashPathEffect(new float[]{3 * d, 2.5f * d}, 0));
        }
        c.drawRoundRect(r, rad, rad, p);
        p.setPathEffect(null);
    }
}
