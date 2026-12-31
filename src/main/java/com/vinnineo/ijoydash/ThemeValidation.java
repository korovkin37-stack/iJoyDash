package com.vinnineo.ijoydash;

import android.graphics.Color;
import org.json.JSONObject;

/** Условия импорта должны совпадать с ThemeValidation компаньона. */
final class ThemeValidation {
    static final String[] KEYS = {
            "bg", "panel", "panel2", "line", "cyan", "idle", "mint", "amber", "red", "text", "dim", "faint"};
    private static final String[] SURFACES = {"bg", "panel", "panel2"};
    private static final String[] TEXT_COLORS = {"text", "dim", "cyan", "mint", "amber", "red"};

    static String error(JSONObject theme) {
        if (theme == null || theme.optString("name").trim().isEmpty()) return "Нет названия";
        JSONObject colors = theme.optJSONObject("colors");
        if (colors == null) return "Нет палитры";
        java.util.Map<String, Integer> parsed = new java.util.HashMap<>();
        for (String key : KEYS) {
            String value = colors.optString(key, "");
            if (value.isEmpty()) return "Нет цвета " + key;
            try { parsed.put(key, Color.parseColor(value)); }
            catch (IllegalArgumentException e) { return "Некорректный цвет " + key; }
        }
        for (String surface : SURFACES) {
            int bg = parsed.get(surface);
            if (Color.alpha(bg) != 255) return "Поверхность " + surface + " должна быть непрозрачной";
            for (String text : TEXT_COLORS) {
                if (!legible(parsed.get(text), bg, 4.5)) return "Мало контраста: " + text + " / " + surface;
            }
        }
        if (!legible(parsed.get("idle"), parsed.get("panel"), 3)
                || !legible(parsed.get("idle"), parsed.get("bg"), 3)) {
            return "Мало контраста у линии скорости";
        }
        if (!theme.isNull("shadow")) {
            JSONObject shadow = theme.optJSONObject("shadow");
            if (shadow == null) return "Некорректные настройки тени";
            double elevation = shadow.optDouble("elevation", 0);
            if (!shadow.isNull("elevation") && (!Double.isFinite(shadow.optDouble("elevation")) || elevation < 0)) {
                return "Некорректная высота тени";
            }
            if (!shadow.isNull("color")) {
                try { Color.parseColor(shadow.optString("color", "")); }
                catch (IllegalArgumentException e) { return "Некорректный цвет тени"; }
            }
        }
        return null;
    }

    private static boolean legible(int fg, int bg, double threshold) {
        if (Color.alpha(fg) != 255) return false;
        double a = luminance(fg), b = luminance(bg);
        return (Math.max(a, b) + 0.05) / (Math.min(a, b) + 0.05) >= threshold;
    }

    private static double luminance(int color) {
        return 0.2126 * linear(Color.red(color)) + 0.7152 * linear(Color.green(color))
                + 0.0722 * linear(Color.blue(color));
    }

    private static double linear(int component) {
        double s = component / 255.0;
        return s <= 0.04045 ? s / 12.92 : Math.pow((s + 0.055) / 1.055, 2.4);
    }
}
