package com.vinnineo.ijoydash;

import android.app.Dialog;
import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.DrawableContainer;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.StateListDrawable;
import android.util.TypedValue;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;

/** v45_39: темы — обёртка контекста (ThemedResources), библиотека файлов, встроенные темы,
 *  модалка выбора. При смене темы перестраивается только интерфейс. */
public final class Theme {
    private Theme() {}

    // ---------------- перекраска XML-вьюх под активную тему ----------------
    // XML инфлируется с дефолтной палитрой. Перекрашиваем до привязки контролов:
    // программные состояния уже получают активную палитру напрямую.
    public static void recolor(android.view.View root) {
        Palette p = Palette.get();
        Palette def = Palette.freshDefault(root.getContext());
        // v46_8 (identity-gate): активная тема == дефолт → XML уже отинфлян с этими цветами,
        // recolor не нужен (раньше на каждом старте он перекрашивал и ломал форму:
        // oval dot→квадрат, btn_translucent→непрозрачный btn, card_click→кнопка)
        boolean same = true;
        for (String k : Palette.KEYS) if (def.byName(k) != p.byName(k)) { same = false; break; }
        if (same) return;
        // обратная карта по RGB (без альфы) — чтобы красить и полупрозрачные тинты, сохраняя альфу
        android.util.SparseIntArray rev = new android.util.SparseIntArray();
        for (String k : Palette.KEYS) rev.put(def.byName(k) & 0x00FFFFFF, p.byName(k));
        walkRecolor(root, rev);
    }

    /** цвет → палитровый с сохранением исходной альфы; 0 = не палитровый. */
    private static int map(int c, android.util.SparseIntArray rev) {
        if (c == 0) return 0;
        int nk = rev.get(c & 0x00FFFFFF, 0);
        return nk == 0 ? 0 : (c & 0xFF000000) | (nk & 0x00FFFFFF);
    }

    private static void walkRecolor(android.view.View v, android.util.SparseIntArray rev) {
        try {
            if (v instanceof TextView) {
                TextView t = (TextView) v;
                if (!t.getTextColors().isStateful()) {
                    int nk = map(t.getCurrentTextColor(), rev);
                    if (nk != 0) t.setTextColor(nk);
                }
                android.content.res.ColorStateList hl = t.getHintTextColors();
                int hk = map(hl != null && !hl.isStateful() ? hl.getDefaultColor() : 0, rev);
                if (hk != 0) t.setHintTextColor(hk);
            }
            recolorDrawable(v.getBackground(), rev);
            recolorDrawable(v.getForeground(), rev);
        } catch (Throwable ignored) {}
        if (v instanceof ViewGroup) {
            ViewGroup vg = (ViewGroup) v;
            for (int i = 0; i < vg.getChildCount(); i++) walkRecolor(vg.getChildAt(i), rev);
        }
    }

    private static void recolorDrawable(Drawable d, android.util.SparseIntArray rev) {
        if (d instanceof PaletteShape) return;  // заливка и рамка уже взяты из активной палитры
        if (d instanceof GradientDrawable) {
            GradientDrawable g = (GradientDrawable) d;
            android.content.res.ColorStateList gc = g.getColor();
            int nk = map(gc != null && !gc.isStateful() ? gc.getDefaultColor() : 0, rev);
            if (nk != 0) {
                g.mutate();
                g.setColor(nk);
            }
        } else if (d instanceof StateListDrawable) {
            // Обходим все состояния без переключения текущего, сохраняя формы, stroke и padding.
            if (d.getConstantState() == null) return;
            Drawable.ConstantState state = d.mutate().getConstantState();
            if (state instanceof DrawableContainer.DrawableContainerState) {
                DrawableContainer.DrawableContainerState entries = (DrawableContainer.DrawableContainerState) state;
                for (int i = 0; i < entries.getChildCount(); i++) recolorDrawable(entries.getChild(i), rev);
            }
        } else if (d instanceof ColorDrawable) {
            ColorDrawable color = (ColorDrawable) d;
            int nk = map(color.getColor(), rev);
            if (nk != 0) {
                color.mutate();
                color.setColor(nk);
            }
        }
    }

    // ---------------- библиотека тем (filesDir/themes/*.json) ----------------
    private static final String DEFAULT = "builtin:default";
    private static final String LIGHT = "builtin:light";
    private static final String AMBER = "builtin:amber";
    private static final String ACTIVE_ID = "theme_id";
    private static final String ACTIVE_JSON = "theme_json";
    private static final java.util.concurrent.ExecutorService imports =
            java.util.concurrent.Executors.newSingleThreadExecutor(r -> new Thread(r, "theme-import"));

    private static final class Entry {
        final String id;
        final JSONObject theme;
        final File file;

        Entry(String id, JSONObject theme, File file) {
            this.id = id;
            this.theme = theme;
            this.file = file;
        }
    }

    private static File dir(Context ctx) {
        return new File(ctx.getFilesDir(), "themes");
    }

    private static List<Entry> library(Context ctx) {
        List<Entry> out = new ArrayList<>();
        File[] fs = dir(ctx).listFiles((d, n) -> n.endsWith(".json"));
        if (fs == null) return out;
        Arrays.sort(fs, java.util.Comparator.comparing(File::getName));
        for (File f : fs) {
            try {
                String s = new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
                JSONObject j = new JSONObject(s);
                if (ThemeValidation.error(j) == null) out.add(new Entry("file:" + f.getName(), j, f));
            } catch (IOException | org.json.JSONException ignored) {}
        }
        return out;
    }

    static void save(Context ctx, JSONObject theme) throws IOException {
        String error = ThemeValidation.error(theme);
        if (error != null) throw new IOException(error);
        Path folder = Files.createDirectories(dir(ctx).toPath());
        Path partial = Files.createTempFile(folder, "theme-", ".part");
        try {
            try (FileOutputStream stream = new FileOutputStream(partial.toFile())) {
                stream.write(theme.toString().getBytes(StandardCharsets.UTF_8));
                stream.getFD().sync();
            }
            Files.move(partial, folder.resolve(UUID.randomUUID() + ".json"), StandardCopyOption.ATOMIC_MOVE);
        } finally {
            Files.deleteIfExists(partial);
        }
    }

    static void importTheme(MainActivity activity, JSONObject theme) {
        Context context = activity.getApplicationContext();
        imports.execute(() -> {
            String result;
            try {
                save(context, theme);
                result = "Тема «" + theme.optString("name") + "» сохранена";
            } catch (IOException | RuntimeException e) {
                result = "Тема не сохранена: " + e.getMessage();
            }
            String message = result;
            activity.runOnUiThread(() -> {
                if (activity.isDestroyed() || activity.isFinishing()) return;
                activity.log(message);
                android.widget.Toast.makeText(activity, message, android.widget.Toast.LENGTH_LONG).show();
            });
        });
    }

    private static SharedPreferences prefs(Context ctx) {
        return ctx.getSharedPreferences("ijoydash", 0);
    }

    private static void setActive(Context ctx, Entry entry) {
        prefs(ctx).edit().putString(ACTIVE_ID, entry != null ? entry.id : DEFAULT)
                .putString(ACTIVE_JSON, entry == null || DEFAULT.equals(entry.id) ? null : entry.theme.toString()).apply();
    }

    static JSONObject activeJson(Context ctx) {
        String id = prefs(ctx).getString(ACTIVE_ID, null);
        String json = prefs(ctx).getString(ACTIVE_JSON, null);
        if (LIGHT.equals(id) || (id == null && json != null && json.equals(lightTheme(true).toString()))) {
            return lightTheme(false);
        }
        return json != null ? parse(json) : null;
    }

    private static String activeId(Context context, List<Entry> entries) {
        String id = prefs(context).getString(ACTIVE_ID, null);
        if (id != null) return id;
        JSONObject active = activeJson(context);
        if (ThemeValidation.error(active) != null) return DEFAULT;
        String serialized = active.toString();
        for (Entry entry : entries) if (serialized.equals(entry.theme.toString())) return entry.id;
        return null;
    }

    private static JSONObject lightTheme(boolean oldColors) {
        String accents = oldColors
                ? "\"cyan\":\"#FF0891B2\",\"idle\":\"#FF2563EB\",\"mint\":\"#FF059669\",\"amber\":\"#FFD97706\",\"red\":\"#FFDC2626\","
                : "\"cyan\":\"#FF08647C\",\"idle\":\"#FF2563EB\",\"mint\":\"#FF076D49\",\"amber\":\"#FF904A07\",\"red\":\"#FFB91C1C\",";
        return parse("{\"name\":\"Светлая\",\"colors\":{"
                + "\"bg\":\"#FFF2F4F8\",\"panel\":\"#FFFFFFFF\",\"panel2\":\"#FFE9EDF3\",\"line\":\"#FFC9D2E0\","
                + accents + "\"text\":\"#FF111827\",\"dim\":\"#FF4B5563\",\"faint\":\"#FF9CA3AF\"},"
                + "\"shadow\":{\"elevation\":3,\"color\":\"#33000000\"}}");
    }

    private static List<Entry> builtins(Context ctx) {
        List<Entry> out = new ArrayList<>();
        out.add(new Entry(DEFAULT, Palette.freshDefault(ctx).toJson(), null));
        out.add(new Entry(LIGHT, lightTheme(false), null));
        out.add(new Entry(AMBER, parse("{\"name\":\"Янтарь\",\"colors\":{"
                + "\"bg\":\"#FF0A0805\",\"panel\":\"#FF15100A\",\"panel2\":\"#FF1F1810\",\"line\":\"#FF3A2E1A\","
                + "\"cyan\":\"#FFFBBF24\",\"idle\":\"#FFF59E0B\",\"mint\":\"#FFA3E635\",\"amber\":\"#FFFBBF24\","
                + "\"red\":\"#FFF87171\",\"text\":\"#FFF5EFE6\",\"dim\":\"#FFB0A088\",\"faint\":\"#FF6B5D45\"},"
                + "\"shadow\":{\"elevation\":5,\"color\":\"#88000000\"}}"), null));
        return out;
    }

    private static JSONObject parse(String s) {
        try { return new JSONObject(s); } catch (Throwable t) { return new JSONObject(); }
    }

    // ---------------- модалка выбора темы ----------------
    public static void showChooser(final MainActivity m) {
        final Dialog d = new Dialog(m);
        LinearLayout root = new LinearLayout(m);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(m.C_BG);
        root.setPadding(m.dp(16), m.dp(16), m.dp(16), m.dp(16));

        TextView title = new TextView(m);
        title.setText("Темы · " + Palette.get().name);
        title.setTextColor(m.C_TEXT);
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 17);
        title.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        title.setPadding(0, 0, 0, m.dp(10));
        root.addView(title);

        ScrollView sv = new ScrollView(m);
        LinearLayout list = new LinearLayout(m);
        list.setOrientation(LinearLayout.VERTICAL);
        sv.addView(list);
        root.addView(sv, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        List<Entry> all = builtins(m);
        all.addAll(library(m));
        String active = activeId(m, all);
        for (Entry entry : all) {
            JSONObject t = entry.theme;
            final String name = t.optString("name", "Тема");
            boolean selected = entry.id.equals(active);
            LinearLayout row = new LinearLayout(m);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setPadding(m.dp(8), m.dp(6), m.dp(8), m.dp(6));
            android.graphics.drawable.GradientDrawable g = new android.graphics.drawable.GradientDrawable();
            g.setColor(m.C_PANEL2);
            g.setCornerRadius(m.dp(6));
            g.setStroke(1, selected ? m.C_CYAN : m.C_LINE);
            row.setBackgroundDrawable(g);
            // превью: 4 цветных квадратика
            LinearLayout sw = new LinearLayout(m);
            sw.setOrientation(LinearLayout.HORIZONTAL);
            JSONObject c = t.optJSONObject("colors");
            for (String k : new String[]{"bg", "cyan", "mint", "amber"}) {
                android.view.View v = new android.view.View(m);
                int col = m.C_FAINT;
                try { col = android.graphics.Color.parseColor(c.optString(k, "#FF566180")); } catch (Throwable ignored) {}
                android.graphics.drawable.GradientDrawable sg = new android.graphics.drawable.GradientDrawable();
                sg.setColor(col); sg.setCornerRadius(m.dp(3)); sg.setStroke(1, m.C_LINE);
                v.setBackgroundDrawable(sg);
                LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(m.dp(22), m.dp(22));
                slp.rightMargin = m.dp(3);
                sw.addView(v, slp);
            }
            row.addView(sw, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            TextView lab = new TextView(m);
            String source = entry.file == null ? "Встроенная"
                    : "Своя · " + entry.file.getName().replaceFirst("^([0-9a-f]{8})-[0-9a-f-]+\\.json$", "$1")
                            .replaceFirst("\\.json$", "");
            lab.setText(name + (selected ? "  ✓" : "") + "\n" + source);
            lab.setTextColor(selected ? m.C_CYAN : m.C_TEXT);
            lab.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
            lab.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
            lab.setPadding(m.dp(10), 0, 0, 0);
            lab.setGravity(android.view.Gravity.CENTER_VERTICAL);
            row.addView(lab, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f));
            row.setClickable(true);
            row.setOnClickListener(v -> {
                setActive(m, entry);
                d.dismiss();
                m.reloadTheme();
            });
            // удаление (только библиотечные, не встроенные)
            if (entry.file != null) {
                Button del = m.mkBtn("✕");
                del.setTextColor(m.C_RED);
                del.setContentDescription("Удалить " + name + " · " + source);
                del.setOnClickListener(v -> {
                    if (!entry.file.delete()) {
                        android.widget.Toast.makeText(m, "Не удалось удалить тему", android.widget.Toast.LENGTH_SHORT).show();
                        return;
                    }
                    d.dismiss();
                    if (selected) {
                        setActive(m, null);
                        m.reloadTheme();
                    }
                    showChooser(m);
                });
                row.addView(del, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            }
            LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            rlp.bottomMargin = m.dp(6);
            list.addView(row, rlp);
        }

        Button close = m.mkBtn("ЗАКРЫТЬ");
        close.setOnClickListener(v -> d.dismiss());
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, m.dp(40));
        clp.topMargin = m.dp(10);
        root.addView(close, clp);

        d.setContentView(root);
        android.view.Window w = d.getWindow();
        // v46_3: фиксированная высота, иначе ScrollView(weight) схлопывается (модалка пустая)
        int h = Math.min(m.getResources().getDisplayMetrics().heightPixels - m.dp(24), m.dp(480));
        if (w != null) w.setLayout(m.dp(420), h);
        d.show();
    }

    // ---------------- тени на карточках (п.3 «тени если возможно») ----------------
    /** Тени обычных карточек и явно помеченных карточек с selector-фоном. */
    public static void applyShadows(android.view.View root) {
        Palette p = Palette.get();
        float density = root.getResources().getDisplayMetrics().density;
        walkShadows(root, p.shadowElevation * density, p.shadowColor, density);
    }

    private static void walkShadows(android.view.View v, float elevPx, int color, float density) {
        Drawable background = v.getBackground();
        boolean card = "shadow_card".equals(v.getTag())
                || background instanceof GradientDrawable && ((GradientDrawable) background).getCornerRadius() >= density * 7f;
        if (elevPx > 0 && card) {
            v.setElevation(elevPx);
            v.setOutlineSpotShadowColor(color);
            v.setOutlineAmbientShadowColor(color);
        }
        if (v instanceof ViewGroup) {
            ViewGroup vg = (ViewGroup) v;
            for (int i = 0; i < vg.getChildCount(); i++) walkShadows(vg.getChildAt(i), elevPx, color, density);
        }
    }
}
