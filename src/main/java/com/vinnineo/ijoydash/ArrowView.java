package com.vinnineo.ijoydash;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.util.AttributeSet;
import android.view.View;

public class ArrowView extends View {
    private final int C_MINT = Palette.get().mint;
    private final int C_AMBER = Palette.get().amber;
    private final int C_DIM = Palette.get().dim;
    private final int onArtMint = getContext().getColor(R.color.on_art_mint);
    private final int onArtAmber = getContext().getColor(R.color.on_art_amber);
    private final int onArtDim = getContext().getColor(R.color.on_art_dim);

    static final int NONE = 0, UP = 1, DOWN = 2;
    private int mode = NONE;
    private boolean onArt;
    private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path ph = new Path();
    private final RectF rr = new RectF();
    public ArrowView(Context ctx) { super(ctx); p.setStyle(Paint.Style.FILL); }
    public ArrowView(Context ctx, AttributeSet a) { super(ctx, a); p.setStyle(Paint.Style.FILL); }
    void setMode(int m) { if (m != mode) { mode = m; invalidate(); } }
    void setOnArt(boolean value) {
        if (value != onArt) {
            onArt = value;
            invalidate();
        }
    }

    int flowColor() {
        if (mode == UP) return onArt ? onArtAmber : C_AMBER;
        if (mode == DOWN) return onArt ? onArtMint : C_MINT;
        return onArt ? onArtDim : C_DIM;
    }

    @Override protected void onDraw(Canvas c) {
        float W = getWidth(), H = getHeight();
        p.setColor(flowColor());
        if (mode == NONE) {
            rr.set(W * 0.1f, H / 2f - 1, W * 0.9f, H / 2f + 1);
            c.drawRoundRect(rr, 1, 1, p);
            return;
        }
        ph.reset();
        if (mode == UP) {
            ph.moveTo(W / 2, 0); ph.lineTo(W, H * 0.72f); ph.lineTo(0, H * 0.72f);
        } else {
            ph.moveTo(W / 2, H); ph.lineTo(W, H * 0.28f); ph.lineTo(0, H * 0.28f);
        }
        ph.close();
        c.drawPath(ph, p);
    }
}
