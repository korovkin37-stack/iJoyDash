package com.vinnineo.ijoydash;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.util.AttributeSet;
import android.view.View;

public class FanBarView extends View {
    private final int C_PANEL2 = Palette.get().panel2;
    private final int C_LINE = Palette.get().line;
    private final int C_CYAN = Palette.get().cyan;
    private final int onArtAccent = getContext().getColor(R.color.on_art_accent);
    private final int onArtTrack = getContext().getColor(R.color.on_art_track);
    private final int onArtPanel = getContext().getColor(R.color.on_art_panel);

    private int level = -1;
    private boolean onArt;
    private final Paint pFill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pOff = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF r = new RectF();
    public FanBarView(Context ctx) { this(ctx, null); }
    public FanBarView(Context ctx, AttributeSet a) {
        super(ctx, a);
        pFill.setStyle(Paint.Style.FILL);
        pOff.setStyle(Paint.Style.STROKE);
    }
    void setLevel(int lvl) {
        if (lvl == level) return;
        level = lvl;
        setContentDescription(lvl < 0 ? "Скорость вентилятора неизвестна" : "Вентилятор: " + lvl + " из 8");
        invalidate();
    }
    void setOnArt(boolean value) {
        if (value != onArt) {
            onArt = value;
            invalidate();
        }
    }

    @Override protected void onDraw(Canvas c) {
        int n = 8;
        float height = getHeight(), width = getWidth();
        if (height <= 0 || width <= 0) return;
        float gap = Math.min(height * 0.22f, width / (2 * n));
        float w = (width - gap * (n - 1)) / n;
        float stroke = Math.min(1.5f, Math.min(w, height) / 2f);
        float inset = stroke / 2f;
        float radius = Math.max(0, 3f - inset);
        int filled = onArt ? onArtAccent : C_CYAN;
        int empty = onArt ? onArtPanel : C_PANEL2;
        pOff.setColor(onArt ? onArtTrack : C_LINE);
        pOff.setStrokeWidth(stroke);
        for (int i = 0; i < n; i++) {
            boolean on = level > i;
            pFill.setColor(on ? filled : empty);
            r.set(i * (w + gap), 0, i * (w + gap) + w, height);
            c.drawRoundRect(r, 3, 3, pFill);
            if (!on) {
                r.inset(inset, inset);
                c.drawRoundRect(r, radius, radius, pOff);
            }
        }
    }
}
