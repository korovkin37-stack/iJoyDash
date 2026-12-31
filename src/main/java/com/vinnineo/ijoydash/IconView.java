package com.vinnineo.ijoydash;

import android.content.Context;
import android.graphics.*;
import android.util.AttributeSet;
import android.view.*;
import android.widget.*;

public class IconView extends View {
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

    // v46_8: мёртвые WIFI(3)/GEAR(4) удалены; номера сохранены (iconType в layout)
    static final int GAUGE = 0, CAR = 1, LIST = 2, GRID = 5, MEDIA = 6;
    static final int RADIO = 7, BT = 8, USB = 9;   // v45_19: иконки источника медиа
    static final int PHONE = 10;   // v45_36: телефонная трубка — вкладка ТЕЛЕФОН
    private int type;
    private boolean active;
    private int activeColor = C_CYAN;
    private float strokeScale = 1f;   // v45_26: тоньше штрих для отдельных иконок
    private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path ph = new Path();
    private final RectF rr = new RectF();
    public IconView(android.content.Context ctx, int type) { super(ctx); this.type = type; }
    public IconView(android.content.Context ctx, android.util.AttributeSet a) { super(ctx, a); this.type = a.getAttributeIntValue("http://schemas.android.com/apk/res-auto", "iconType", 0); }
    void setActive(boolean a, int color) {
        if (a != active || color != activeColor) { active = a; activeColor = color; invalidate(); }
    }
    void setType(int t) { if (t != type) { type = t; invalidate(); } }
    void setStrokeScale(float k) { if (k != strokeScale) { strokeScale = k; invalidate(); } }
    @Override protected void onDraw(Canvas c) {
        float s = getWidth() / 24f;
        p.setColor(active ? activeColor : C_FAINT);
        p.setStrokeWidth(1.7f * s * strokeScale);
        p.setStrokeCap(Paint.Cap.ROUND);
        p.setStrokeJoin(Paint.Join.ROUND);
        c.save();
        c.scale(s, s);
        switch (type) {
            case GAUGE:   // M4 17l6-10 3 5 2-3 5 8z + «солнце» — панель приборов
                ph.reset();
                ph.moveTo(4, 17); ph.rLineTo(6, -10); ph.rLineTo(3, 5);
                ph.rLineTo(2, -3); ph.rLineTo(5, 8); ph.close();
                p.setStyle(Paint.Style.STROKE);
                c.drawPath(ph, p);
                p.setStyle(Paint.Style.FILL);
                c.drawCircle(8.5f, 7f, 1.6f, p);
                break;
            case CAR:     // кузов + колёса
                ph.reset();
                ph.moveTo(3, 13); ph.rLineTo(2, -6); ph.rLineTo(14, 0); ph.rLineTo(2, 6);
                ph.rLineTo(0, 5); ph.rLineTo(-3, 0); ph.rLineTo(0, -2); ph.rLineTo(-12, 0);
                ph.rLineTo(0, 2); ph.rLineTo(-3, 0); ph.close();
                p.setStyle(Paint.Style.STROKE);
                c.drawPath(ph, p);
                p.setStyle(Paint.Style.FILL);
                c.drawCircle(7.5f, 15f, 1.4f, p);
                c.drawCircle(16.5f, 15f, 1.4f, p);
                break;
            case LIST:    // строки + точка
                p.setStyle(Paint.Style.STROKE);
                c.drawLine(4, 6, 20, 6, p);
                c.drawLine(4, 12, 20, 12, p);
                c.drawLine(4, 18, 14, 18, p);
                p.setStyle(Paint.Style.FILL);
                c.drawCircle(18, 18, 1.4f, p);
                break;
            case GRID:    // v44_5: сетка 3×3 — мини-лаунчер приложений
                p.setStyle(Paint.Style.FILL);
                for (int gy = 0; gy < 3; gy++)
                    for (int gx = 0; gx < 3; gx++) {
                        float x0 = 4 + gx * 6, y0 = 4 + gy * 6;
                        rr.set(x0, y0, x0 + 4, y0 + 4);
                        c.drawRoundRect(rr, 1, 1, p);
                    }
                break;
            case MEDIA:   // v45_1: нота — вкладка МЕДИА
                p.setStyle(Paint.Style.FILL);
                c.drawCircle(8f, 17f, 2.6f, p);
                p.setStyle(Paint.Style.STROKE);
                c.drawLine(10.6f, 17f, 10.6f, 5f, p);
                ph.reset();
                ph.moveTo(10.6f, 5f); ph.quadTo(16f, 6f, 17f, 10f);
                c.drawPath(ph, p);
                break;
            case RADIO:   // v45_19: антенна + волны
                p.setStyle(Paint.Style.STROKE);
                c.drawLine(12, 9, 12, 20, p);
                c.drawLine(8, 20, 16, 20, p);
                c.drawLine(12, 13, 8, 20, p);
                c.drawLine(12, 13, 16, 20, p);
                c.drawArc(12 - 6, 7 - 6, 12 + 6, 7 + 6, 200, 140, false, p);
                c.drawArc(12 - 9, 7 - 9, 12 + 9, 7 + 9, 200, 140, false, p);
                p.setStyle(Paint.Style.FILL);
                c.drawCircle(12, 7, 1.6f, p);
                break;
            case BT:   // v45_19: руна Bluetooth
                p.setStyle(Paint.Style.STROKE);
                ph.reset();
                ph.moveTo(12, 3); ph.lineTo(12, 21); ph.lineTo(17, 16); ph.lineTo(7, 8);
                ph.moveTo(7, 16); ph.lineTo(17, 8); ph.lineTo(12, 3);
                c.drawPath(ph, p);
                break;
            case USB:   // v45_19: штекер-трезубец
                p.setStyle(Paint.Style.STROKE);
                c.drawLine(12, 21, 12, 5, p);
                c.drawLine(12, 14, 8, 11, p);
                c.drawLine(12, 12, 16, 9, p);
                p.setStyle(Paint.Style.FILL);
                ph.reset(); ph.moveTo(12, 3); ph.lineTo(10, 6); ph.lineTo(14, 6); ph.close();
                c.drawPath(ph, p);
                c.drawCircle(8, 11, 1.4f, p);
                rr.set(14.6f, 7.6f, 17.4f, 10.4f); c.drawRect(rr, p);
                rr.set(9.5f, 18, 14.5f, 21); c.drawRect(rr, p);
                break;
            case PHONE:   // v45_36: телефонная трубка (контур Material phone, 24×24)
                ph.reset();
                ph.moveTo(6.62f, 10.79f);
                ph.cubicTo(8.06f, 13.62f, 10.38f, 15.94f, 13.21f, 17.38f);
                ph.rLineTo(2.2f, -2.2f);
                ph.cubicTo(15.68f, 14.91f, 16.08f, 14.82f, 16.43f, 14.94f);
                ph.cubicTo(17.55f, 15.31f, 18.76f, 15.51f, 20f, 15.51f);
                ph.cubicTo(20.55f, 15.51f, 21f, 15.96f, 21f, 16.51f);
                ph.rLineTo(0, 3.49f);
                ph.cubicTo(21f, 20.55f, 20.55f, 21f, 20f, 21f);
                ph.cubicTo(10.61f, 21f, 3f, 13.39f, 3f, 4f);
                ph.cubicTo(3f, 3.45f, 3.45f, 3f, 4f, 3f);
                ph.rLineTo(3.5f, 0);
                ph.cubicTo(8.05f, 3f, 8.5f, 3.45f, 8.5f, 4f);
                ph.cubicTo(8.5f, 5.25f, 8.7f, 6.45f, 9.07f, 7.57f);
                ph.cubicTo(9.18f, 7.92f, 9.1f, 8.31f, 8.82f, 8.59f);
                ph.rLineTo(-2.2f, 2.2f);
                ph.close();
                p.setStyle(Paint.Style.FILL);
                c.drawPath(ph, p);
                break;
        }
        c.restore();
    }
}
