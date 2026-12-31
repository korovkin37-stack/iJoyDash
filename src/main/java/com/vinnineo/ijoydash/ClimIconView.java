package com.vinnineo.ijoydash;

import android.content.Context;
import android.graphics.*;
import android.util.AttributeSet;
import android.view.*;
import android.widget.*;

public class ClimIconView extends View {
    private final int C_BG = Palette.get().bg;
    private final int C_PANEL = Palette.get().panel;
    private final int C_PANEL2 = Palette.get().panel2;
    private final int C_LINE = Palette.get().line;
    private final int C_CYAN = Palette.get().cyan;
    private final int C_MINT = Palette.get().mint;
    private final int C_AMBER = Palette.get().amber;
    private final int C_RED = Palette.get().red;
    private final int C_TEXT = Palette.get().text;
    private final int C_DIM = Palette.get().dim;
    private final int C_FAINT = Palette.get().faint;

    static final int AC = 0, AUTO = 1, RECIRC = 2, FRONT = 3, PTC = 6, DIR = 7, HEAT = 8;
    private final int type;
    private boolean on;
    private int dirState;   // v44_7: положение обдува 0..3 для type=DIR
    void setDir(int s) { if (s != dirState) { dirState = s; invalidate(); } }
    private boolean readOnly;   // v44_29: индикатор без тумблера (РТС) — пунктирная обводка
    void setReadOnly(boolean ro) { if (ro != readOnly) { readOnly = ro; invalidate(); } }
    private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path ph = new Path();
    private final RectF rr = new RectF();
    public ClimIconView(android.content.Context ctx, int type) { super(ctx); this.type = type; }
    public ClimIconView(android.content.Context ctx, android.util.AttributeSet a) { super(ctx, a); this.type = a.getAttributeIntValue("http://schemas.android.com/apk/res-auto", "climType", 0); }
    void setOn(boolean o) { if (o != on) { on = o; invalidate(); } }
    @Override protected void onDraw(Canvas c) {
        float W = getWidth(), H = getHeight();
        float s = Math.min(W, H) / 24f;
        if (s <= 0) return;
        p.setStyle(Paint.Style.FILL);
        p.setColor(C_PANEL2);
        rr.set(0, 0, W, H);
        c.drawRoundRect(rr, 6 * s, 6 * s, p);
        p.setStyle(Paint.Style.STROKE);
        float stroke = 1.2f * s, inset = stroke / 2f;
        p.setStrokeWidth(stroke);
        // v44_29: RO — пунктир; в выключенном виде обводка ярче обычной, чтобы пунктир читался
        p.setColor(on ? C_CYAN : (readOnly ? C_DIM : C_LINE));
        if (readOnly) p.setPathEffect(new DashPathEffect(new float[]{3f * s, 2.2f * s}, 0));
        rr.inset(inset, inset);
        float radius = 6 * s - inset;
        c.drawRoundRect(rr, radius, radius, p);
        p.setPathEffect(null);
        c.save();
        c.translate(W / 2f, H / 2f);
        c.scale(s, s);
        p.setColor(on ? C_CYAN : C_FAINT);
        p.setStrokeWidth(1.6f);
        p.setStrokeCap(Paint.Cap.ROUND);
        p.setStrokeJoin(Paint.Join.ROUND);
        switch (type) {
            case AC:
                for (int i = 0; i < 3; i++) {
                    c.save(); c.rotate(i * 60);
                    c.drawLine(0, -8, 0, 8, p);
                    c.drawLine(-2.5f, -5.5f, 0, -8, p); c.drawLine(2.5f, -5.5f, 0, -8, p);
                    c.drawLine(-2.5f, 5.5f, 0, 8, p);  c.drawLine(2.5f, 5.5f, 0, 8, p);
                    c.restore();
                }
                break;
            case AUTO:
                c.drawCircle(0, 0, 8, p);
                p.setStyle(Paint.Style.FILL);
                p.setTextSize(9);
                p.setTypeface(Typeface.create(Typeface.MONOSPACE, Typeface.BOLD));
                c.drawText("A", -3, 3.2f, p);
                p.setStyle(Paint.Style.STROKE);
                break;
            case RECIRC:
                c.drawArc(-7, -7, 7, 7, 200, 140, false, p);
                c.drawArc(-7, -7, 7, 7, 20, 140, false, p);
                p.setStyle(Paint.Style.FILL);
                ph.reset(); ph.moveTo(6.2f, -3.4f); ph.lineTo(8.6f, -1.2f); ph.lineTo(5.4f, -0.6f); ph.close();
                c.drawPath(ph, p);
                ph.reset(); ph.moveTo(-6.2f, 3.4f); ph.lineTo(-8.6f, 1.2f); ph.lineTo(-5.4f, 0.6f); ph.close();
                c.drawPath(ph, p);
                p.setStyle(Paint.Style.STROKE);
                break;
            case FRONT:
                ph.reset(); ph.moveTo(-7, 4); ph.lineTo(-4, -5); ph.lineTo(4, -5); ph.lineTo(7, 4); ph.close();
                c.drawPath(ph, p);
                c.drawLine(0, 8, 0, 1, p);
                c.drawLine(-2, 3, 0, 1, p); c.drawLine(2, 3, 0, 1, p);
                break;
            // v46_8: REAR(4)/MIRROR(5) удалены (объединены в HEAT@8, layout 4/5 не использует);
            // номера остальных сохранены — climType в layout
            case PTC:   // электропечка РТС (имя как в машине) — корпус + зигзаг нагревателя
                rr.set(-7, -6, 7, 6);
                c.drawRoundRect(rr, 2, 2, p);
                ph.reset();
                ph.moveTo(-5, 0); ph.lineTo(-3, -3); ph.lineTo(-1, 3);
                ph.lineTo(1, -3); ph.lineTo(3, 3); ph.lineTo(5, 0);
                c.drawPath(ph, p);
                break;
            case DIR:   // v44_10: обдув — 5 положений; комбинации ВЕРТИКАЛЬНО (друг под другом)
                if (dirState == 0 || dirState == 1) {   // лицо: стрелка ВПРАВО к дефлектору
                    float oy = dirState == 1 ? -5 : 0;
                    c.drawLine(6, oy - 4, 6, oy + 4, p);
                    c.drawLine(-5, oy, 4, oy, p);
                    c.drawLine(2, oy - 2, 4, oy, p); c.drawLine(2, oy + 2, 4, oy, p);
                }
                if (dirState == 1 || dirState == 2 || dirState == 3) {   // ноги: стрелка вниз
                    float oy = (dirState == 1 || dirState == 3) ? 2 : 0;
                    c.drawLine(-4, oy + 7, 4, oy + 7, p);
                    c.drawLine(0, oy + 1, 0, oy + 6, p);
                    c.drawLine(-2, oy + 4, 0, oy + 6, p); c.drawLine(2, oy + 4, 0, oy + 6, p);
                }
                if (dirState == 3 || dirState == 4) {   // лобовое: изогнутое стекло + потоки (как кнопка)
                    float oy = dirState == 3 ? -4 : 0;
                    float hw = dirState == 3 ? 5 : 6;
                    ph.reset(); ph.moveTo(-hw, oy + 3); ph.quadTo(0, oy - 4, hw, oy + 3);
                    c.drawPath(ph, p);
                    for (int i = -1; i <= 1; i++) {
                        float x = i * (dirState == 3 ? 2.5f : 3);
                        ph.reset(); ph.moveTo(x, oy + 1); ph.quadTo(x + 1.2f, oy - 1, x, oy - 3);
                        c.drawPath(ph, p);
                    }
                }
                break;
            case HEAT:   // v44_19: объединённый обогрев зеркал+заднего (одна combined-кнопка @2)
                rr.set(-8, -5, 1, 5);
                c.drawRoundRect(rr, 2, 2, p);
                for (int i = 0; i < 3; i++) {
                    float y = -2.5f + i * 2.5f;
                    ph.reset(); ph.moveTo(-6, y); ph.quadTo(-3.5f, y - 2, -1, y);
                    c.drawPath(ph, p);
                }
                rr.set(3, -4, 9, 4);
                c.drawRoundRect(rr, 1.5f, 1.5f, p);
                ph.reset(); ph.moveTo(4.5f, 0); ph.quadTo(6, -2, 7.5f, 0);
                c.drawPath(ph, p);
                break;
        }
        c.restore();
    }
}
