package com.vinnineo.ijoydash;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * График скорости поездки. live=true — текущая поездка, false — завершённая из файла.
 * В окне 10 минут последняя точка справа, в режиме «Вся поездка» видны все данные.
 * v41: линия раскрашивается по потоку (0 покой — циан, 1 тяга — янтарный, 2 рекуп — мятный).
 * v43: сегменты потока СОЕДИНЯЮТСЯ, легенда и полоса прокрутки вынесены из канвы в карточку,
 * децимация точек ближе 2px.
 */
public class ChartView extends View {

    private final int C_DIM = Palette.get().dim;
    private final int C_AMBER = Palette.get().amber;

    private static final long WINDOW_MS = 10L * 60000;
    private static final int PLOT_LEFT = 36, PLOT_RIGHT = 12;
    private static final int[] TICK_SECONDS = {1, 2, 5, 10, 15, 30, 60, 120, 300, 600, 900, 1800, 3600, 7200};

    private final Paint pGrid = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pLab  = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pLine = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pFill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pMark = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path path = new Path();
    private final Path stroke = new Path();

    private List<Long> ts = new ArrayList<>();
    private List<Float> vs = new ArrayList<>();
    private List<Integer> flow = new ArrayList<>();   // 0/1/2, может быть пустым
    private float maxV;
    private boolean live;
    private boolean showWhole;   // v44_4: «ЦЕЛИКОМ» — вся поездка; false = окно 10 мин (хвост)

    // Правая граница вручную выбранного окна. Ноль — следим за свежими данными.
    private long panAnchorEnd;
    private float lastDecPx;
    private float lastDecV;
    private float lastDownX, lastDownY;
    private long endAtDown;
    private boolean dragging;
    private Runnable onPan;

    public ChartView(Context ctx) { super(ctx); }
    public ChartView(Context ctx, android.util.AttributeSet a) { super(ctx, a); }

    public void setData(List<Long> t, List<Float> v, List<Integer> f, float maxValue, boolean liveChart) {
        ts = t;
        vs = v;
        flow = f != null ? f : new ArrayList<Integer>();
        maxV = maxValue;
        live = liveChart;
        invalidate();
    }

    /** v43: пан — к хвосту (кнопка «К ХВОСТУ» и тап по графику). */
    public void toTail() { panAnchorEnd = 0; redrawViewport(); }

    void restoreViewport(ChartView old) {
        panAnchorEnd = old.panAnchorEnd;
        redrawViewport();
    }

    void setOnPan(Runnable listener) { onPan = listener; }

    private void redrawViewport() {
        invalidate();
        if (onPan != null) onPan.run();
    }

    /** v44_4: переключение окна 10 мин ↔ вся поездка; при переключении — к хвосту. */
    public void setShowWhole(boolean whole) {
        if (showWhole == whole) return;
        showWhole = whole;
        toTail();
    }

    /** v43: доступ к состоянию для полосы прокрутки (ChartScrollBar вне канвы). */
    public long panMillis() {
        return panAnchorEnd == 0 ? 0 : Math.max(0, Math.min(panMax(), tLast() - panAnchorEnd));
    }

    public long panMax() {
        if (ts.isEmpty()) return 0;
        long span = tLast() - tFirst();
        return Math.max(span - effWindow(), 0);
    }

    public long windowLen() { return effWindow(); }

    public void panToFraction(float fr) {
        // v43.4: палец = центр knob'а; knob слева = старое, справа = хвост (pan=0 → справа)
        long span = panMax() + windowLen();
        long target = (long) (span * (1f - Math.max(0f, Math.min(1f, fr)))) - windowLen() / 2;
        setPan(target);
    }

    private long effWindow() {
        if (ts.isEmpty()) return 0;
        return showWhole ? Math.max(tLast() - tFirst(), 1) : WINDOW_MS;
    }

    // У всех элементов одна шкала: по меткам сэмплов, а не по времени вызова отрисовки.
    private long tFirst() { return ts.isEmpty() ? 0 : ts.get(0); }
    private long tLast()  { return ts.isEmpty() ? 0 : ts.get(ts.size() - 1); }

    private void setPan(long offset) {
        long pan = Math.max(0, Math.min(panMax(), offset));
        panAnchorEnd = pan == 0 ? 0 : tLast() - pan;
        redrawViewport();
    }

    @Override public boolean onTouchEvent(MotionEvent e) {
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                lastDownX = e.getX();
                lastDownY = e.getY();
                endAtDown = tLast() - panMillis();
                dragging = false;
                return true;
            case MotionEvent.ACTION_MOVE:
                float dx = e.getX() - lastDownX;
                if (!dragging && panMax() > 0 && Math.abs(dx) >= ViewConfiguration.get(getContext()).getScaledTouchSlop()
                        && Math.abs(dx) > Math.abs(e.getY() - lastDownY)) {
                    dragging = true;
                    getParent().requestDisallowInterceptTouchEvent(true);
                }
                if (dragging) {
                    float w = Math.max(getWidth() - (PLOT_LEFT + PLOT_RIGHT) * getResources().getDisplayMetrics().density, 1);
                    float msPerPx = effWindow() / w;
                    setPan(tLast() - endAtDown + (long) (dx * msPerPx));
                }
                return true;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                int slop = ViewConfiguration.get(getContext()).getScaledTouchSlop();
                if (e.getActionMasked() == MotionEvent.ACTION_UP && !dragging && panMillis() > 0
                        && Math.abs(e.getX() - lastDownX) < slop && Math.abs(e.getY() - lastDownY) < slop) {
                    toTail();
                }
                dragging = false;
                return true;
        }
        return super.onTouchEvent(e);
    }

    @Override protected void onDraw(Canvas c) {
        float d = getResources().getDisplayMetrics().density;
        float W = getWidth(), H = getHeight();
        float padL = PLOT_LEFT * d, padB = 21 * d, padT = 11 * d, padR = PLOT_RIGHT * d;
        float w = W - padL - padR, h = H - padT - padB;
        if (w <= 0 || h <= 0) return;
        pGrid.setColor(Palette.get().line); pGrid.setStrokeWidth(1f);
        pLab.setColor(C_DIM); pLab.setTextSize(11 * d); pLab.setTypeface(Typeface.DEFAULT);

        int n = vs.size();
        // v44_6: адаптивный потолок шкалы — на фиксированных 60 creeping 2 км/ч был не виден
        float step = 5;
        float max = 20;
        for (int s : new int[]{5, 10, 20, 50}) {
            float m = Math.max(20, (float) Math.ceil(maxV / s) * s);
            if (m / s <= 6) { step = s; max = m; break; }
        }
        for (float v = 0; v <= max; v += step) {
            float y = padT + h * (1 - v / max);
            c.drawLine(padL, y, W - padR, y, pGrid);
            c.drawText(String.valueOf((int) v), 4 * d, y + 3 * d, pLab);
        }
        if (n == 0) {
            c.drawText(live ? "Ожидаем данные скорости" : "Недостаточно данных для графика",
                    padL + 8 * d, padT + h / 2, pLab);
            return;
        }
        long t1 = tLast() - panMillis();
        long span = effWindow();
        long t0 = t1 - span;
        if (showWhole) t0 = tFirst();
        drawTimeAxis(c, t0, span, t1, padL, w, H - 4 * d, d);
        // v44_3: собираем отрисованные точки, затем заливка + сегменты по цвету
        // с явным moveTo в начале каждого сегмента (без переиспользования якоря).
        float yBase = padT + h;
        lastDecPx = padL;
        java.util.ArrayList<float[]> pts = new java.util.ArrayList<>();
        boolean started = false;
        for (int i = 0; i < n; i++) {
            long t = ts.get(i);
            if (t < t0 - 60000) continue;
            if (t > t1 + 60000) break;
            float px = padL + w * (t - t0) / span;
            float py = padT + h * (1 - Math.min(vs.get(i), max) / max);
            // v44_6: децимация не имеет права выбрасывать изменение скорости (односэмпловый
            // пик давал плоскую линию и висящий маркер максимума)
            // v44_29: lastDecPx НЕ двигаем на пропущенных точках — иначе расстояние до последней
            // НАРИСОВАННОЙ никогда не копится и все нули стоянки после первого выбрасываются:
            // старт рисовался наклонной от момента остановки, а не от момента старта
            float vv = vs.get(i);
            if (started && i < n - 1 && px - lastDecPx < 2 * d && Math.abs(vv - lastDecV) <= 0.5f) continue;
            lastDecPx = px;
            lastDecV = vv;
            started = true;
            int f = i < flow.size() ? flow.get(i) : 0;
            pts.add(new float[]{px, py, f});
        }
        if (pts.isEmpty()) return;
        path.reset();
        path.moveTo(pts.get(0)[0], yBase);
        for (float[] q : pts) path.lineTo(q[0], q[1]);
        path.lineTo(pts.get(pts.size() - 1)[0], yBase);
        path.close();
        int fill = Palette.get().idle & 0x00FFFFFF;
        LinearGradient grad = new LinearGradient(0, padT, 0, padT + h,
                0x24000000 | fill, fill, Shader.TileMode.CLAMP);
        c.save();
        c.clipRect(padL, padT - 4 * d, W - padR, yBase + 4 * d);
        pFill.setShader(grad);
        c.drawPath(path, pFill);
        pFill.setShader(null);
        pLine.setStyle(Paint.Style.STROKE); pLine.setStrokeWidth(2 * d);
        pLine.setStrokeCap(Paint.Cap.ROUND);
        pLine.setStrokeJoin(Paint.Join.ROUND);
        int segStart = 0;
        for (int i = 1; i <= pts.size(); i++) {
            boolean end = i == pts.size();
            boolean change = !end && (int) pts.get(i)[2] != (int) pts.get(segStart)[2];
            if (end || change) {
                stroke.reset();
                stroke.moveTo(pts.get(segStart)[0], pts.get(segStart)[1]);
                for (int j = segStart + 1; j <= (end ? i - 1 : i); j++) stroke.lineTo(pts.get(j)[0], pts.get(j)[1]);
                pLine.setColor(colorOf((int) pts.get(segStart)[2]));
                c.drawPath(stroke, pLine);
                segStart = i;
            }
        }
        // v44_7: точка текущего состояния на конце линии (стоянка читается однозначно
        // даже когда мятная история торможения ещё внутри окна)
        c.restore();
        float[] lp = pts.get(pts.size() - 1);
        if (lp[0] >= padL && lp[0] <= W - padR) {
            pMark.setColor(colorOf((int) lp[2]));
            c.drawCircle(lp[0], lp[1], 3.2f * d, pMark);
        }
        // маркер максимума
        if (maxV > 0) {
            int mi = -1;
            for (int i = 0; i < n; i++) if (vs.get(i) >= maxV) { mi = i; break; }
            if (mi >= 0) {
                long tm = ts.get(mi);
                if (tm >= t0 && tm <= t1) {
                    float px = padL + w * (tm - t0) / span;
                    float py = padT + h * (1 - Math.min(maxV, max) / max);
                    pMark.setColor(C_AMBER);
                    c.drawCircle(px, py, 3.4f * d, pMark);
                    pLab.setColor(C_AMBER);
                    String label = String.format(Locale.US, "%.0f км/ч", maxV);
                    float x = Math.max(padL, Math.min(px - 14 * d, W - padR - pLab.measureText(label)));
                    c.drawText(label, x, py > padT + 16 * d ? py - 8 * d : py + 16 * d, pLab);
                }
            }
        }
    }

    private void drawTimeAxis(Canvas c, long start, long span, long end, float left, float width, float baseline, float d) {
        long from = start - tFirst();
        long to = end - tFirst();
        String endLabel = elapsedLabel(to);
        float endLabelLeft = left + width - pLab.measureText(endLabel);
        float labelSpace = left + width - endLabelLeft + 12 * d;
        long minimumSeconds = Math.max(1, (long) Math.ceil(span / (Math.max(1f, width / labelSpace) * 1000)));
        long step = minimumSeconds * 1000;
        for (int seconds : TICK_SECONDS) {
            if (seconds >= minimumSeconds) { step = seconds * 1000L; break; }
        }
        float previousRight = left - 6 * d;
        long firstTick = (Math.max(0, from) + step - 1) / step * step;
        for (long mark = firstTick; mark < to; mark += step) {
            float x = left + width * (mark - from) / span;
            String label = elapsedLabel(mark);
            float textWidth = pLab.measureText(label);
            float labelLeft = Math.max(left, Math.min(x - textWidth / 2, left + width - textWidth));
            if (labelLeft < previousRight + 5 * d || labelLeft + textWidth > endLabelLeft - 5 * d) continue;
            c.drawText(label, labelLeft, baseline, pLab);
            previousRight = labelLeft + textWidth;
        }
        c.drawText(endLabel, Math.max(left, endLabelLeft), baseline, pLab);
    }

    private static String elapsedLabel(long millis) {
        long seconds = millis / 1000;
        if (seconds >= 3600) return String.format(Locale.US, "%d:%02d:%02d", seconds / 3600, seconds / 60 % 60, seconds % 60);
        return String.format(Locale.US, "%d:%02d", seconds / 60, seconds % 60);
    }

    private static int colorOf(int f) {
        if (f == 1) return Palette.get().amber;   // тяга
        if (f == 2) return Palette.get().mint;    // рекуп
        return Palette.get().idle;                // v44_7: покой — отчётливо синий, не бирюза
    }
}
