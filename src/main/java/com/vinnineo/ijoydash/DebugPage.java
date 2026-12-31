package com.vinnineo.ijoydash;

import android.app.Dialog;
import android.app.AlertDialog;
import android.content.res.ColorStateList;
import android.graphics.Typeface;
import android.util.TypedValue;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;

/** Разделы слева, параметры выбранного раздела справа. */
public class DebugPage {
    static LinearLayout build(MainActivity m) {
        LinearLayout page = new LinearLayout(m);
        page.setOrientation(LinearLayout.HORIZONTAL);
        page.setBaselineAligned(false);
        page.setPadding(m.dp(12), m.dp(12), m.dp(12), m.dp(12));

        ScrollView navScroll = new ScrollView(m);
        navScroll.setFillViewport(true);
        LinearLayout nav = m.mkCard();
        nav.addView(m.lab("Настройки"));
        navScroll.addView(nav);
        LinearLayout.LayoutParams left = new LinearLayout.LayoutParams(0, -1, 0.30f);
        left.setMarginEnd(m.dp(10));
        page.addView(navScroll, left);

        ScrollView detailScroll = new ScrollView(m);
        detailScroll.setFillViewport(true);
        LinearLayout detail = m.mkCard();
        detailScroll.addView(detail);
        page.addView(detailScroll, new LinearLayout.LayoutParams(0, -1, 0.70f));

        String[] titles = {"Экран", "Телефон", "Кнопки", "Автомобиль", "Обслуживание"};
        LinearLayout[] sections = {display(m), dialer(m), keys(m), vehicle(m), service(m)};
        Button[] menu = new Button[titles.length];
        for (int i = 0; i < titles.length; i++) {
            final int index = i;
            menu[i] = m.mkBtn(titles[i]);
            menu[i].setGravity(android.view.Gravity.CENTER_VERTICAL | android.view.Gravity.START);
            nav.addView(menu[i], m.lpV(m.dp(46)));
            detail.addView(sections[i]);
            menu[i].setOnClickListener(v -> {
                select(m, sections, menu, index);
                detailScroll.scrollTo(0, 0);
            });
        }
        select(m, sections, menu, m.settingsSection);
        return page;
    }

    private static void select(MainActivity m, LinearLayout[] sections, Button[] menu, int index) {
        m.settingsSection = index;
        for (int i = 0; i < sections.length; i++) {
            boolean selected = i == index;
            sections[i].setVisibility(selected ? View.VISIBLE : View.GONE);
            menu[i].setSelected(selected);
            m.btnState(menu[i], selected, m.C_CYAN);
        }
    }

    private static LinearLayout section(MainActivity m, String title, String hint) {
        LinearLayout c = col(m);
        c.addView(DashUi.text(m, title, 21, m.C_TEXT, true));
        TextView description = DashUi.text(m, hint, 13, m.C_DIM, false);
        description.setPadding(0, m.dp(3), 0, m.dp(10));
        c.addView(description);
        return c;
    }

    private static Button action(MainActivity m, LinearLayout c, String label, Runnable task) {
        Button b = m.mkBtn(label);
        b.setGravity(android.view.Gravity.CENTER_VERTICAL | android.view.Gravity.START);
        b.setOnClickListener(v -> task.run());
        c.addView(b, m.lpV(m.dp(44)));
        return b;
    }

    private static LinearLayout display(MainActivity m) {
        LinearLayout c = section(m, "Экран", "Оформление и время показа уведомлений.");
        action(m, c, "Тема: " + Palette.get().name, () -> Theme.showChooser(m));
        m.bNotifPopup = action(m, c, notificationDurationLabel(m.notifPopupSec), () -> showNotificationDuration(m));
        m.btnState(m.bNotifPopup, m.notifPopupSec > 0, m.C_MINT);
        return c;
    }

    private static LinearLayout dialer(MainActivity m) {
        LinearLayout c = section(m, "Телефон", "Какой экран открывается во время звонка.");
        m.bOurDialer = toggle(m, c, m.dialerChanging ? "Проверка звонилки…" : "Экран звонка iJoy",
                m.ourDialer, m.C_MINT, m::setOurDialer);
        m.bOurDialer.setEnabled(!m.dialerChanging);
        c.addView(DashUi.text(m, "Выкл. — открывается штатный экран звонка.", 13, m.C_DIM, false));
        action(m, c, "Открыть телефон", m::openPhone);
        return c;
    }

    private static LinearLayout keys(MainActivity m) {
        LinearLayout c = section(m, "Кнопки", "Действия физических кнопок и клавиш руля.");
        m.bDispLaunch = toggle(m, c, "DISP запускает iJoyDash", m.dispLaunch, m.C_MINT, m::setDispLaunch);
        m.bKeyIntercept = toggle(m, c, "Перехват клавиш", m.keyIntercept, m.C_MINT, m::setKeyIntercept);
        m.bWheelKeys = toggle(m, c, "MODE листает источники", m.wheelKeysEnabled, m.C_MINT, m::setWheelKeysEnabled);
        m.bFmAm = toggle(m, c, "FM/AM открывает радио iJoy", m.fmamOurs, m.C_MINT, m::setFmAmOurs);
        return c;
    }

    private static LinearLayout vehicle(MainActivity m) {
        LinearLayout c = section(m, "Автомобиль", "Климат, ограничения в движении и источник координат.");
        m.bClimControl = toggle(m, c, "Управление климатом", m.climControl, m.C_MINT, m::setClimControl);
        m.bGuardModes = toggle(m, c, "Смена режимов только на стоянке", m.guardModes, m.C_MINT, m::setGuardModes);
        m.bGpsSource = action(m, c, gpsSourceLabel(m.gpsSource()), () -> showGpsSource(m));
        c.addView(DashUi.text(m, "ГУ и телефон: приоритет у ГУ, телефон помогает при слабом сигнале.", 13, m.C_DIM, false));
        return c;
    }

    static String gpsSourceLabel(int source) {
        return "Источник GPS: " + (source == GpsCenter.SRC_HU ? "ГУ"
                : source == GpsCenter.SRC_PHONE ? "телефон" : "ГУ и телефон");
    }

    private static void showGpsSource(MainActivity m) {
        int[] values = {GpsCenter.SRC_HU, GpsCenter.SRC_PHONE, GpsCenter.SRC_BOTH};
        String[] names = {"ГУ", "Телефон", "ГУ и телефон"};
        int selected = 2;
        for (int i = 0; i < values.length; i++) if (values[i] == m.gpsSource()) selected = i;
        new AlertDialog.Builder(m).setTitle("Источник GPS")
                .setSingleChoiceItems(names, selected, (dialog, which) -> {
                    m.setGpsSource(values[which]);
                    dialog.dismiss();
                }).setNegativeButton("Отмена", null).show();
    }

    private static LinearLayout service(MainActivity m) {
        LinearLayout c = section(m, "Обслуживание", "Состояние ГУ, журнал событий и диагностика.");
        m.tvNet = DashUi.text(m, m.appVersion + " · Подключение к авто…", 13, m.C_DIM, false);
        c.addView(m.tvNet);
        toggle(m, c, "Пульт с Mac", m.isRemoteEnabled(), m.C_MINT, m::setRemoteEnabled);
        action(m, c, "Журнал событий", () -> showLog(m));
        action(m, c, "Диагностика", () -> showDiag(m));
        action(m, c, "Настройки Android", m::openSettings);
        LinearLayout readings = col(m);
        c.addView(readings);
        readings.addView(m.lab("Кнопки руля"));
        m.tvKeyBig = new TextView(m);
        m.tvKeyBig.setText("—"); m.tvKeyBig.setTextColor(m.C_TEXT);
        m.tvKeyBig.setTextSize(TypedValue.COMPLEX_UNIT_SP, 24);
        m.tvKeyBig.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        m.tvKeyBig.setPadding(0, m.dp(6), 0, m.dp(2));
        readings.addView(m.tvKeyBig);
        m.tvKeySub = new TextView(m);
        m.tvKeySub.setText("источник: car_input\nсобытий пока нет");
        m.tvKeySub.setTextColor(m.C_DIM); m.tvKeySub.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        m.tvKeySub.setLineSpacing(0, 1.3f);
        readings.addView(m.tvKeySub);

        readings.addView(m.lab("Руль"));
        LinearLayout rSteer = new LinearLayout(m); rSteer.setOrientation(LinearLayout.HORIZONTAL);
        m.tvSteerRawDbg = new TextView(m); m.tvSteerRawDbg.setText("—");
        m.tvSteerRawDbg.setTextColor(m.C_TEXT); m.tvSteerRawDbg.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        m.tvSteerRawDbg.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        rSteer.addView(m.tvSteerRawDbg, m.lpW(1f));
        m.tvSteerCtrDbg = new TextView(m); m.tvSteerCtrDbg.setText(String.valueOf(m.steerCenter));
        m.tvSteerCtrDbg.setTextColor(m.C_CYAN); m.tvSteerCtrDbg.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        m.tvSteerCtrDbg.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        rSteer.addView(m.tvSteerCtrDbg, m.lpW(1f));
        readings.addView(rSteer);
        TextView steerHint = new TextView(m);
        steerHint.setText("raw · центр (калибровка: долгий тап по машине на АВТО)");
        steerHint.setTextColor(m.C_DIM); steerHint.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        steerHint.setPadding(0, m.dp(4), 0, 0);
        readings.addView(steerHint);
        return c;
    }

    // ================= модалки =================
    private static Dialog modal(MainActivity m, String title, LinearLayout body) {
        return modal(m, title, body, false);
    }

    private static Dialog modal(MainActivity m, String title, LinearLayout body, boolean wide) {
        Dialog d = new Dialog(m);
        LinearLayout root = new LinearLayout(m);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(m.C_BG);
        root.setPadding(m.dp(16), m.dp(16), m.dp(16), m.dp(16));
        TextView t = DashUi.text(m, title, 17, m.C_TEXT, true);
        t.setPadding(0, 0, 0, m.dp(10));
        root.addView(t);
        android.view.View content = body;
        if (!wide) {
            ScrollView sv = new ScrollView(m);
            sv.addView(body);
            content = sv;
        }
        root.addView(content, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        Button close = m.mkBtn("Закрыть"); close.setOnClickListener(v -> d.dismiss());
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, m.dp(40));
        clp.topMargin = m.dp(10);
        root.addView(close, clp);
        d.setContentView(root);
        android.view.Window w = d.getWindow();
        // v46_3: фиксированная высота — иначе ScrollView(weight=1) в WRAP_CONTENT схлопывается в 0 (модалки пустые)
        int h = Math.min(m.getResources().getDisplayMetrics().heightPixels - m.dp(24), m.dp(480));
        int width = m.getResources().getDisplayMetrics().widthPixels - m.dp(32);
        if (w != null) w.setLayout(Math.min(width, m.dp(wide ? 1060 : 440)), h);
        return d;
    }

    private static LinearLayout col(MainActivity m) {
        LinearLayout c = new LinearLayout(m);
        c.setOrientation(LinearLayout.VERTICAL);
        return c;
    }

    private static Switch toggle(MainActivity m, LinearLayout c, String label, boolean on, int color,
                                 java.util.function.Consumer<Boolean> action) {
        Switch b = new Switch(m);
        b.setText(label);
        b.setTextColor(m.C_TEXT);
        b.setTextSize(14);
        int[][] states = {{android.R.attr.state_checked}, {}};
        b.setThumbTintList(new ColorStateList(states, new int[]{color, m.C_DIM}));
        b.setTrackTintList(new ColorStateList(states, new int[]{color, m.C_LINE}));
        b.setPadding(m.dp(8), 0, m.dp(8), 0);
        b.setChecked(on);
        b.setOnCheckedChangeListener((view, checked) -> {
            if (!m.applyingSwitchState && view.isEnabled()) action.accept(checked);
        });
        b.setMinHeight(m.dp(48));
        c.addView(b, m.lpV(ViewGroup.LayoutParams.WRAP_CONTENT));
        return b;
    }

    static String notificationDurationLabel(int seconds) {
        return "Показ уведомлений: " + (seconds > 0 ? seconds + " с" : "выкл");
    }

    private static void showNotificationDuration(MainActivity m) {
        int[] seconds = {0, 10, 15, 20, 30};
        String[] labels = {"Выключен", "10 секунд", "15 секунд", "20 секунд", "30 секунд"};
        int selected = -1;
        for (int i = 0; i < seconds.length; i++) if (seconds[i] == m.notifPopupSec) selected = i;
        new AlertDialog.Builder(m).setTitle("Показ уведомлений")
                .setSingleChoiceItems(labels, selected, (dialog, which) -> {
                    m.setNotifPopupSec(seconds[which]);
                    dialog.dismiss();
                }).setNegativeButton("Отмена", null).show();
    }

    static void showLog(MainActivity m) {
        LinearLayout c = col(m);
        LinearLayout r = new LinearLayout(m); r.setOrientation(LinearLayout.HORIZONTAL);
        Button bClear = m.mkBtn("Очистить"); bClear.setOnClickListener(v -> { m.lines.clear(); m.logDirty = true; });
        Button bSave = m.mkBtn("Сохранить"); bSave.setOnClickListener(v -> m.saveLog());
        m.bFilter = m.mkBtn(logFilterLabel(m.logFilter));
        m.bFilter.setOnClickListener(v -> {
            m.logFilter = (m.logFilter + 1) % 3;
            m.bFilter.setText(logFilterLabel(m.logFilter));
            m.logDirty = true;
        });
        r.addView(bClear, m.lpM(0, m.dp(40), 1f)); r.addView(bSave, m.lpM(0, m.dp(40), 1f)); r.addView(m.bFilter, m.lpM(0, m.dp(40), 1.3f));
        c.addView(r);
        ScrollView lsv = new ScrollView(m);
        m.tvLog = new TextView(m);
        m.tvLog.setTextColor(m.C_DIM); m.tvLog.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        m.tvLog.setTypeface(Typeface.MONOSPACE); m.tvLog.setLineSpacing(0, 1.4f);
        m.tvLog.setPadding(m.dp(4), m.dp(4), m.dp(4), m.dp(4));
        lsv.addView(m.tvLog);
        c.addView(lsv, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));
        m.logDirty = true;
        Dialog d = modal(m, "Журнал событий", c, true);
        d.setOnDismissListener(x -> { m.tvLog = null; m.bFilter = null; });
        d.show();
    }

    private static String logFilterLabel(int filter) {
        return filter == 0 ? "Фильтр: все" : filter == 1 ? "Фильтр: события" : "Фильтр: сервис";
    }

    static void showDiag(MainActivity m) {
        LinearLayout c = col(m);
        m.bSniff = toggle(m, c, "Сбор событий", m.sniffing, m.C_MINT, on -> m.toggleSniff());
        m.bSniff.setEnabled(!m.sniffToggling);
        m.bRec = toggle(m, c, "Запись изменений", m.recording, m.C_RED, on -> m.toggleRec());
        LinearLayout r2 = new LinearLayout(m); r2.setOrientation(LinearLayout.HORIZONTAL);
        Button bProbe = m.mkBtn("Проверить свойства"); bProbe.setOnClickListener(v -> m.probeAll());
        Button bDump = m.mkBtn("Снимок свойств"); bDump.setOnClickListener(v -> m.dumpProps());
        r2.addView(bProbe, m.lpM(0, m.dp(40), 1f)); r2.addView(bDump, m.lpM(0, m.dp(40), 1f));
        c.addView(r2);
        Dialog d = modal(m, "Диагностика", c);
        d.setOnDismissListener(x -> { m.bSniff = null; m.bRec = null; });
        d.show();
    }
}
