package com.vinnineo.ijoydash;

import android.content.Context;
import android.graphics.*;
import android.util.AttributeSet;
import android.view.*;
import android.widget.*;

public class ChartScrollBar extends View {
    private final int C_CYAN = Palette.get().cyan;
    private final int C_FAINT = Palette.get().faint;

    private ChartView chartView;
    public void setChartView(ChartView cv) { chartView = cv; }
    private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF rr = new RectF();
    public ChartScrollBar(android.content.Context ctx) { super(ctx); }
    public ChartScrollBar(android.content.Context ctx, android.util.AttributeSet a) { super(ctx, a); }
    @Override public boolean onTouchEvent(MotionEvent e) {
        if (chartView == null) return false;
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                if (chartView.panMax() <= 0) return false;
                getParent().requestDisallowInterceptTouchEvent(true);
            case MotionEvent.ACTION_MOVE:
                long mp = chartView.panMax();
                if (mp > 0) chartView.panToFraction(e.getX() / Math.max(getWidth(), 1));
                invalidate();
                return true;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                return true;
        }
        return false;
    }
    @Override protected void onDraw(Canvas c) {
        float d = getResources().getDisplayMetrics().density;
        float W = getWidth(), H = getHeight();
        float cy = H / 2f;
        p.setStyle(Paint.Style.FILL);
        p.setColor(Palette.get().line);
        rr.set(0, cy - 2.5f * d, W, cy + 2.5f * d);
        c.drawRoundRect(rr, 3 * d, 3 * d, p);
        if (chartView == null) return;
        long span = chartView.panMax() + chartView.windowLen();
        long mp = chartView.panMax();
        if (span <= 0) return;
        // v43.4: knob = положение окна на полной шкале (pan=0 → хвост → справа)
        float kn = Math.max(W * chartView.windowLen() / (float) span, 8 * d);
        float kx = W * (span - chartView.windowLen() - chartView.panMillis()) / (float) span;
        if (kx + kn > W) kx = W - kn;
        if (kx < 0) kx = 0;
        p.setColor(mp > 0 ? C_CYAN : C_FAINT);
        rr.set(kx, cy - 4 * d, kx + kn, cy + 4 * d);
        c.drawRoundRect(rr, 4 * d, 4 * d, p);
    }
}
