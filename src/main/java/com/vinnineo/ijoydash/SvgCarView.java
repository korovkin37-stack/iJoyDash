package com.vinnineo.ijoydash;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Shader;
import android.util.AttributeSet;
import android.view.View;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** v44_22: рендер машины из векторного ассета v6 (res/raw/car_v6.svg) вместо программного CarView.
 *  Парсит path (M/L/C/Q/Z) + linearGradient один раз, рисует Canvas; повороты групп и видимость
 *  индикации — от состояния (колёса=руль, двери приоткрыты, багажник, стёкла, обогрев). */
public class SvgCarView extends View {

    private static final float VB_W = 460f, VB_H = 660f;
    private static final float AJAR = 40f, STEER_MAX = 30f;
    // v44_28: градусы руля → градусы колёс (передаточное ~15:1); 30° руля ≈ 2° колёс, не упор
    private static final float STEER_RATIO = 15f;
    private static final float WHEEL_HILITE_MIN = 0.5f;

    private static final class P {
        Path path;
        Paint fill, stroke;
    }

    private static final class Node {
        String id = "";
        float px, py;
        boolean hasPivot, svgHidden;
        RectF bounds;   // v44_28: габарит колеса для рамки подсветки
        final List<P> paths = new ArrayList<>();
        final List<Node> children = new ArrayList<>();
    }

    // v44_28: оранжевая полупрозрачная рамка вокруг повёрнутых колёс (тёмные на тёмном не видно)
    // v44_29: плотнее и жирнее (60%→80%, 3→4) — на тёмном фоне тонкая рамка терялась
    private final Paint wheelFrame = new Paint(Paint.ANTI_ALIAS_FLAG);
    {
        wheelFrame.setStyle(Paint.Style.STROKE);
        wheelFrame.setColor(0xCCF97316);
        wheelFrame.setStrokeWidth(4f);
    }

    private Node root;
    private final Map<String, LinearGradient> grads = new HashMap<>();
    private float steerDeg;
    private final boolean[] doors = new boolean[5];
    private final boolean[] windows = new boolean[4];
    private boolean heatOn;

    public SvgCarView(Context c, AttributeSet a) {
        super(c, a);
        load(c);
    }

    public void setSteer(float deg) {
        // v44_28: храним градусы РУЛЯ (кламп до упора руля), колёса считаются через STEER_RATIO
        deg = Math.max(-540f, Math.min(540f, deg));
        if (deg != steerDeg) { steerDeg = deg; invalidate(); }
    }

    public void setDoors(boolean[] d) {
        boolean ch = false;
        for (int i = 0; i < 5; i++) if (d[i] != doors[i]) { doors[i] = d[i]; ch = true; }
        if (ch) invalidate();
    }

    public void setWindows(boolean[] w) {
        boolean ch = false;
        for (int i = 0; i < 4; i++) if (w[i] != windows[i]) { windows[i] = w[i]; ch = true; }
        if (ch) invalidate();
    }

    public void setMirrorHeat(boolean on) {
        if (on != heatOn) { heatOn = on; invalidate(); }
    }

    private void load(Context c) {
        root = new Node();
        StringBuilder sb = new StringBuilder();
        try (BufferedReader r = new BufferedReader(
                new InputStreamReader(c.getResources().openRawResource(R.raw.car_v6), "UTF-8"))) {
            String line;
            while ((line = r.readLine()) != null) sb.append(line).append('\n');
        } catch (Throwable t) {
            android.util.Log.w("iJoyDash", "car_v6 load fail: " + t);
            return;
        }
        String s = sb.toString();
        Matcher mg = Pattern.compile("<linearGradient[^>]*>.*?</linearGradient>", Pattern.DOTALL).matcher(s);
        while (mg.find()) parseGrad(mg.group());
        Deque<Node> stack = new Deque<>();
        stack.push(root);
        Matcher m = Pattern.compile("<g\\b[^>]*>|</g>|<path\\b[^>]*/>").matcher(s);
        while (m.find()) {
            String tag = m.group();
            if (tag.startsWith("</g")) {
                if (stack.size() > 1) stack.pop();
            } else if (tag.startsWith("<g")) {
                Node n = new Node();
                n.id = attr(tag, "id");
                String piv = attr(tag, "data-pivot");
                if (!piv.isEmpty()) {
                    String[] pp = piv.trim().split("\\s+");
                    n.px = Float.parseFloat(pp[0]);
                    n.py = Float.parseFloat(pp[1]);
                    n.hasPivot = true;
                }
                n.svgHidden = "none".equals(attr(tag, "display"));
                stack.peek().children.add(n);
                stack.push(n);
            } else {
                P p = parsePath(tag);
                if (p != null) stack.peek().paths.add(p);
            }
        }
        // v44_29: колёса вложены глубже верхнего уровня (две безымянные группы) — ищем рекурсивно,
        // иначе bounds=null и рамка не рисуется вообще (баг 44_28)
        markWheelBounds(root);
        android.util.Log.i("iJoyDash", "car_v6 parsed: topGroups=" + root.children.size() + " grads=" + grads.size());
    }

    private static void markWheelBounds(Node n) {
        if ("wheel-fl".equals(n.id) || "wheel-fr".equals(n.id)) n.bounds = boundsOf(n);
        for (Node ch : n.children) markWheelBounds(ch);
    }

    private static RectF boundsOf(Node n) {
        RectF r = new RectF();
        boolean first = true;
        for (P p : n.paths) {
            RectF b = new RectF();
            p.path.computeBounds(b, true);
            if (first) { r.set(b); first = false; } else r.union(b);
        }
        for (Node ch : n.children) {
            RectF b = boundsOf(ch);
            if (first) { r.set(b); first = false; } else r.union(b);
        }
        return r;
    }

    private static final class Deque<T> extends ArrayList<T> {
        void push(T t) { add(t); }
        T pop() { return remove(size() - 1); }
        T peek() { return get(size() - 1); }
    }

    private static String attr(String tag, String name) {
        Matcher m = Pattern.compile(name + "=\"([^\"]*)\"").matcher(tag);
        return m.find() ? m.group(1) : "";
    }

    private void parseGrad(String g) {
        String id = attr(g, "id");
        float x1 = f(attr(g, "x1")), y1 = f(attr(g, "y1")), x2 = f(attr(g, "x2")), y2 = f(attr(g, "y2"));
        List<Integer> cols = new ArrayList<>();
        List<Float> pos = new ArrayList<>();
        Matcher m = Pattern.compile("<stop[^>]*>").matcher(g);
        while (m.find()) {
            String st = m.group();
            float off = f(attr(st, "offset"));
            int col = Color.parseColor(attr(st, "stop-color"));
            String so = attr(st, "stop-opacity");
            if (!so.isEmpty()) col = (col & 0x00FFFFFF) | ((int) (f(so) * 255) << 24);
            cols.add(col);
            pos.add(off);
        }
        if (cols.size() >= 2) {
            int[] ca = new int[cols.size()];
            float[] pa = new float[pos.size()];
            for (int i = 0; i < ca.length; i++) { ca[i] = cols.get(i); pa[i] = pos.get(i); }
            grads.put(id, new LinearGradient(x1, y1, x2, y2, ca, pa, Shader.TileMode.CLAMP));
        }
    }

    private static float f(String s) {
        try { return Float.parseFloat(s); } catch (Throwable t) { return 0; }
    }

    private P parsePath(String tag) {
        String d = attr(tag, "d");
        if (d.isEmpty()) return null;
        P p = new P();
        p.path = buildPath(d);
        String fill = attr(tag, "fill");
        String stroke = attr(tag, "stroke");
        float fo = attr(tag, "fill-opacity").isEmpty() ? 1 : f(attr(tag, "fill-opacity"));
        float so = attr(tag, "stroke-opacity").isEmpty() ? 1 : f(attr(tag, "stroke-opacity"));
        if (!fill.isEmpty() && !"none".equals(fill)) {
            p.fill = new Paint(Paint.ANTI_ALIAS_FLAG);
            p.fill.setStyle(Paint.Style.FILL);
            if (fill.startsWith("url(")) {
                String gid = fill.substring(5, fill.indexOf(')'));
                Shader sh = grads.get(gid);
                if (sh != null) p.fill.setShader(sh);
            } else {
                p.fill.setColor(Color.parseColor(fill));
            }
            p.fill.setAlpha((int) (fo * 255));
        }
        if (!stroke.isEmpty() && !"none".equals(stroke)) {
            p.stroke = new Paint(Paint.ANTI_ALIAS_FLAG);
            p.stroke.setStyle(Paint.Style.STROKE);
            p.stroke.setColor(Color.parseColor(stroke));
            p.stroke.setAlpha((int) (so * 255));
            p.stroke.setStrokeWidth(f(attr(tag, "stroke-width")));
        }
        if (p.fill == null && p.stroke == null) return null;
        return p;
    }

    private static Path buildPath(String d) {
        Path p = new Path();
        int i = 0, n = d.length();
        char cmd = 0;
        float[] a = new float[6];
        while (i < n) {
            char ch = d.charAt(i);
            if (Character.isLetter(ch)) { cmd = ch; i++; continue; }
            if (ch == ' ' || ch == ',' || ch == '\n' || ch == '\t') { i++; continue; }
            int nArgs = argsFor(cmd);
            if (nArgs == 0) { i++; continue; }
            for (int k = 0; k < nArgs; k++) {
                while (i < n && isSep(d.charAt(i))) i++;
                int st = i;
                while (i < n && isNum(d.charAt(i))) i++;
                a[k] = f(d.substring(st, i));
            }
            switch (cmd) {
                case 'M': p.moveTo(a[0], a[1]); cmd = 'L'; break;
                case 'L': p.lineTo(a[0], a[1]); break;
                case 'C': p.cubicTo(a[0], a[1], a[2], a[3], a[4], a[5]); break;
                case 'Q': p.quadTo(a[0], a[1], a[2], a[3]); break;
                case 'Z': p.close(); break;
                default: break;
            }
        }
        return p;
    }

    private static boolean isSep(char c) {
        return c == ' ' || c == ',' || c == '\n' || c == '\t' || c == '\r';
    }

    private static boolean isNum(char c) {
        return Character.isDigit(c) || c == '-' || c == '+' || c == '.' || c == 'e' || c == 'E';
    }

    private static int argsFor(char c) {
        switch (c) {
            case 'M': case 'L': return 2;
            case 'C': return 6;
            case 'Q': return 4;
            default: return 0;
        }
    }

    private float angleFor(String id) {
        // v44_23: знак инвертирован — колёса в ту же сторону, что руль; v44_28: через передаточное
        if ("wheel-fl".equals(id) || "wheel-fr".equals(id)) {
            float w = -steerDeg / STEER_RATIO;
            return Math.max(-STEER_MAX, Math.min(STEER_MAX, w));
        }
        if (id.startsWith("door-") && !id.endsWith("-ind") && !"door-trunk".equals(id)) return perDoor(id);
        if ("door-trunk".equals(id)) return doors[4] ? 180 : 0;
        return 0;
    }

    private float perDoor(String id) {
        switch (id) {
            case "door-fl": return doors[0] ? AJAR : 0;
            case "door-fr": return doors[1] ? -AJAR : 0;
            case "door-rl": return doors[2] ? AJAR : 0;
            case "door-rr": return doors[3] ? -AJAR : 0;
            default: return 0;
        }
    }

    private boolean hiddenByState(String id) {
        if (id.startsWith("steer-ind")) return true;
        if (id.equals("door-fl-ind")) return !doors[0];
        if (id.equals("door-fr-ind")) return !doors[1];
        if (id.equals("door-rl-ind")) return !doors[2];
        if (id.equals("door-rr-ind")) return !doors[3];
        if (id.equals("door-trunk-ind")) return !doors[4];
        if (id.equals("win-fl")) return !windows[0];
        if (id.equals("win-fr")) return !windows[1];
        if (id.equals("win-rl")) return !windows[2];
        if (id.equals("win-rr")) return !windows[3];
        if (id.equals("heat-mirrors-l") || id.equals("heat-mirrors-r") || id.equals("heat-rear")) return !heatOn;
        return false;
    }

    @Override
    protected void onDraw(Canvas c) {
        if (root == null) return;
        int w = getWidth(), h = getHeight();
        if (w == 0 || h == 0) return;
        float sc = Math.min(w / VB_W, h / VB_H);
        c.save();
        c.translate((w - VB_W * sc) / 2f, (h - VB_H * sc) / 2f);
        c.scale(sc, sc);
        drawNode(c, root);
        c.restore();
    }

    private static boolean isIndication(String id) {
        return (id.startsWith("door-") && id.endsWith("-ind")) || id.startsWith("win-") || id.startsWith("heat-");
    }

    private void drawNode(Canvas c, Node n) {
        // v44_23: слои индикации в ассете скрыты (display=none) — их видимость задаёт состояние,
        // а не флаг ассета; остальные слои уважают display.
        if (isIndication(n.id) ? hiddenByState(n.id) : n.svgHidden) return;
        float ang = angleFor(n.id);
        c.save();
        if (ang != 0 && n.hasPivot) c.rotate(ang, n.px, n.py);
        // v44_28: рамка вокруг повёрнутого колеса (в повёрнутых координатах, гаснет в нуле)
        if (n.bounds != null && Math.abs(ang) > WHEEL_HILITE_MIN) {
            RectF r = new RectF(n.bounds);
            r.inset(-4f, -4f);
            c.drawRoundRect(r, 6f, 6f, wheelFrame);
        }
        for (P p : n.paths) {
            if (p.fill != null) c.drawPath(p.path, p.fill);
            if (p.stroke != null) c.drawPath(p.path, p.stroke);
        }
        for (Node ch : n.children) drawNode(c, ch);
        c.restore();
    }
}