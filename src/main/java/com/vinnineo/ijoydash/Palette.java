package com.vinnineo.ijoydash;

import android.content.Context;
import org.json.JSONObject;

/** v45_39: единая runtime-палитра (путь B). Цвета + тени. Дефолт = colors.xml;
 *  тема = JSON {name, colors:{…}, shadow:{elevation,color}}. Канва-вьюхи и C_* читают отсюда,
 *  XML резолвится через ThemedResources. Смена темы = сохранить + recreate активности. */
public final class Palette {
    public static final String[] KEYS = ThemeValidation.KEYS;

    private static Palette instance;
    // запасная палитра (= colors.xml), чтобы канва-вьюхи не ловили NPE до init
    private static final Palette FALLBACK = new Palette();
    static {
        FALLBACK.bg = 0xFF0D141B; FALLBACK.panel = 0xFF17242F; FALLBACK.panel2 = 0xFF20313E;
        FALLBACK.line = 0xFF344753; FALLBACK.cyan = 0xFF8BE7EF; FALLBACK.idle = 0xFF8EB4F3;
        FALLBACK.mint = 0xFF83DFB9; FALLBACK.amber = 0xFFF5C984; FALLBACK.red = 0xFFFFACAA;
        FALLBACK.text = 0xFFF1F6FA; FALLBACK.dim = 0xFFB5C3D0; FALLBACK.faint = 0xFF8193A3;
    }
    public static Palette get() { return instance != null ? instance : FALLBACK; }

    public int bg, panel, panel2, line, cyan, idle, mint, amber, red, text, dim, faint;
    public float shadowElevation = 0f;   // dp, 0 = без теней
    public int shadowColor = 0x66000000;
    public String name = "Дефолт";

    private Palette() {}

    /** Свежая дефолт-палитра из colors.xml (для встроенных тем/экспорта). */
    public static Palette freshDefault(Context ctx) {
        Palette p = new Palette();
        p.loadDefault(ctx);
        return p;
    }

    /** Инициализация до inflation: активная тема из prefs или дефолт colors.xml. */
    public static void init(Context ctx) {
        Palette p = new Palette();
        p.loadDefault(ctx);
        JSONObject json = Theme.activeJson(ctx);
        if (ThemeValidation.error(json) == null) p.applyJson(json);
        instance = p;
    }

    private void loadDefault(Context ctx) {
        bg = ctx.getColor(R.color.bg);
        panel = ctx.getColor(R.color.panel);
        panel2 = ctx.getColor(R.color.panel2);
        line = ctx.getColor(R.color.line);
        cyan = ctx.getColor(R.color.cyan);
        idle = ctx.getColor(R.color.idle);
        mint = ctx.getColor(R.color.mint);
        amber = ctx.getColor(R.color.amber);
        red = ctx.getColor(R.color.red);
        text = ctx.getColor(R.color.text);
        dim = ctx.getColor(R.color.dim);
        faint = ctx.getColor(R.color.faint);
        name = "Дефолт";
        shadowElevation = 3f;   // v45_43: мягкие тени карточек по умолчанию (enterprise-глубина)
        shadowColor = 0x55000000;
    }

    public int byName(String key) {
        switch (key) {
            case "bg": return bg; case "panel": return panel; case "panel2": return panel2;
            case "line": return line; case "cyan": return cyan; case "idle": return idle;
            case "mint": return mint; case "amber": return amber; case "red": return red;
            case "text": return text; case "dim": return dim; case "faint": return faint;
            default: return 0;
        }
    }

    /** Применение уже проверенной палитры. */
    private void applyJson(JSONObject j) {
        name = j.optString("name", "Тема");
        JSONObject c = j.optJSONObject("colors");
        for (String k : KEYS) setByName(k, android.graphics.Color.parseColor(c.optString(k)));
        JSONObject s = j.optJSONObject("shadow");
        if (s != null) {
            shadowElevation = (float) Math.min(24, s.optDouble("elevation", shadowElevation));
            String sc = s.optString("color", null);
            if (sc != null) { try { shadowColor = android.graphics.Color.parseColor(sc); } catch (Throwable ignored) {} }
        }
    }

    private void setByName(String k, int v) {
        switch (k) {
            case "bg": bg = v; break; case "panel": panel = v; break; case "panel2": panel2 = v; break;
            case "line": line = v; break; case "cyan": cyan = v; break; case "idle": idle = v; break;
            case "mint": mint = v; break; case "amber": amber = v; break; case "red": red = v; break;
            case "text": text = v; break; case "dim": dim = v; break; case "faint": faint = v; break;
        }
    }

    /** Сериализация текущей палитры в JSON темы (для экспорта/встроенных). */
    public JSONObject toJson() {
        JSONObject j = new JSONObject();
        try {
            j.put("name", name);
            JSONObject c = new JSONObject();
            for (String k : KEYS) c.put(k, hex(byName(k)));
            j.put("colors", c);
            JSONObject s = new JSONObject();
            s.put("elevation", shadowElevation);
            s.put("color", hex(shadowColor));
            j.put("shadow", s);
        } catch (Throwable ignored) {}
        return j;
    }

    public static String hex(int c) { return String.format("#%08X", c); }
}
