package com.vinnineo.ijoydash;

import android.app.Activity;
import android.app.AlertDialog;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.PopupMenu;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Date;
import java.util.HashMap;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

/** Список завершённых поездок, итоги и детали выбранной поездки. */
public class TripListActivity extends Activity {
    private static final Locale RU = new Locale("ru", "RU");
    private static final String[] PERIOD_LABELS = {"Сегодня", "30 дней", "Всё время"};
    private static final int TODAY = 0, MONTH = 1, ALL = 2;
    private static final int MATCH = LinearLayout.LayoutParams.MATCH_PARENT;
    private static final int WRAP = LinearLayout.LayoutParams.WRAP_CONTENT;

    private final Palette colors = Palette.get();
    private final SimpleDateFormat dayFormat = new SimpleDateFormat("d MMMM yyyy", RU);
    private final SimpleDateFormat timeFormat = new SimpleDateFormat("HH:mm", RU);
    private final ExecutorService io = Executors.newSingleThreadExecutor(r -> new Thread(r, "trip-journal"));
    private final HashMap<String, View> rows = new HashMap<>();
    private final Button[] periods = new Button[PERIOD_LABELS.length];
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final Runnable liveTick = new Runnable() {
        @Override public void run() {
            if (!deleting) {
                if (seenRevision == TripStore.indexRevision()) {
                    long day = dayStart(DashClock.calendarNow()).getTimeInMillis();
                    if (day != displayedDay) {
                        renderList();
                        highlightSelection();
                    }
                    refreshLive();
                    reconcileLiveSelection();
                }
                else reloadIndex();
            }
            ui.postDelayed(this, 750);
        }
    };

    private ArrayList<TripStore.Trip> trips = new ArrayList<>();
    private Future<?> detailLoad;
    private int loadSequence;
    private int seenRevision = -1;
    private long displayedDay;
    private boolean indexLoading;
    private boolean deleting;
    private int periodMode = ALL;
    private String selectedId;
    private String displayedArchiveId;
    private Button manage;
    private LinearLayout list, detail, liveRow;
    private TextView liveRowTime, liveRowDistance;
    private TextView totalDistance, totalDuration, totalSpeed, totalEnergy;
    private TextView liveDetailTime;
    private TextView[] liveMetrics;
    private ChartPanel liveChart;
    private ScrollView detailScroll;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        if (state != null) {
            periodMode = state.getInt("period", ALL);
            selectedId = state.getString("trip");
        }
        LinearLayout root = column();
        root.setBackgroundColor(colors.bg);
        root.addView(header(), new LinearLayout.LayoutParams(MATCH, WRAP));

        LinearLayout body = new LinearLayout(this);
        body.setBaselineAligned(false);
        body.setPadding(dp(10), dp(10), dp(10), dp(10));
        root.addView(body, new LinearLayout.LayoutParams(MATCH, 0, 1));

        LinearLayout sidebar = card(colors.panel);
        LinearLayout.LayoutParams sideParams = new LinearLayout.LayoutParams(0, MATCH, 29);
        sideParams.setMarginEnd(dp(10));
        body.addView(sidebar, sideParams);
        sidebar.addView(DashUi.text(this, "Поездки", 16, colors.text, true));

        LinearLayout totalsCard = card(colors.bg);
        addWithGap(sidebar, totalsCard, 6);
        LinearLayout periodBar = new LinearLayout(this);
        for (int i = 0; i < PERIOD_LABELS.length; i++) {
            final int mode = i;
            periods[i] = DashUi.button(this, PERIOD_LABELS[i], false);
            periods[i].setPadding(dp(2), 0, dp(2), 0);
            periods[i].setOnClickListener(v -> {
                periodMode = mode;
                renderTotals();
            });
            periodBar.addView(periods[i], new LinearLayout.LayoutParams(0, WRAP, 1));
        }
        totalsCard.addView(periodBar);
        totalDistance = DashUi.text(this, "", 23, colors.cyan, true);
        totalDuration = DashUi.text(this, "", 12, colors.dim, false);
        totalSpeed = DashUi.text(this, "", 12, colors.dim, false);
        totalEnergy = DashUi.text(this, "", 12, colors.dim, false);
        totalsCard.addView(totalDistance);
        totalsCard.addView(totalDuration);
        totalsCard.addView(totalSpeed);
        totalsCard.addView(totalEnergy);
        renderTotals();

        ScrollView listScroll = new ScrollView(this);
        listScroll.setFillViewport(true);
        list = column();
        listScroll.addView(list, new ScrollView.LayoutParams(MATCH, WRAP));
        sidebar.addView(listScroll, new LinearLayout.LayoutParams(MATCH, 0, 1));

        detailScroll = new ScrollView(this);
        detailScroll.setFillViewport(true);
        detailScroll.setBackground(DashUi.surface(this, colors.panel, colors.line, 12));
        detail = column();
        detail.setPadding(dp(12), dp(10), dp(12), dp(12));
        detailScroll.addView(detail, new ScrollView.LayoutParams(MATCH, WRAP));
        body.addView(detailScroll, new LinearLayout.LayoutParams(0, MATCH, 71));
        setContentView(root);

        showMessage("Загружаем журнал…");
    }

    @Override protected void onStart() {
        super.onStart();
        reloadIndex();
        ui.post(liveTick);
    }

    @Override protected void onStop() {
        ui.removeCallbacks(liveTick);
        super.onStop();
    }

    private void reloadIndex() {
        if (indexLoading || deleting) return;
        indexLoading = true;
        int revision = TripStore.indexRevision();
        io.execute(() -> {
            ArrayList<TripStore.Trip> loaded = TripStore.loadIndex(this);
            runOnUiThread(() -> {
                indexLoading = false;
                if (deleting || isFinishing() || isDestroyed()) return;
                seenRevision = revision;
                applyIndex(loaded);
            });
        });
    }

    @Override protected void onSaveInstanceState(Bundle state) {
        super.onSaveInstanceState(state);
        state.putInt("period", periodMode);
        state.putString("trip", selectedId);
    }

    @Override protected void onDestroy() {
        if (detailLoad != null) detailLoad.cancel(false);
        io.shutdown(); // подтверждённое удаление должно закончиться, даже если окно закрыто
        super.onDestroy();
    }

    private LinearLayout header() {
        LinearLayout bar = new LinearLayout(this);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setPadding(dp(10), dp(3), dp(10), dp(3));
        bar.setBackgroundColor(colors.panel);
        Button back = DashUi.button(this, "На главную", true);
        back.setOnClickListener(v -> finish());
        bar.addView(back, new LinearLayout.LayoutParams(WRAP, WRAP));
        TextView title = DashUi.text(this, "Журнал поездок", 21, colors.text, true);
        LinearLayout.LayoutParams titleParams = new LinearLayout.LayoutParams(0, WRAP, 1);
        titleParams.setMarginStart(dp(12));
        bar.addView(title, titleParams);
        manage = DashUi.button(this, "Управление", true);
        manage.setEnabled(false);
        manage.setOnClickListener(this::showManagement);
        bar.addView(manage, new LinearLayout.LayoutParams(WRAP, WRAP));
        return bar;
    }

    private void applyIndex(ArrayList<TripStore.Trip> loaded) {
        if (isFinishing() || isDestroyed()) return;
        trips = loaded;
        manage.setEnabled(!trips.isEmpty());
        renderList();
        TripSession session = MainActivity.activeTripSession();
        TripStore.Trip live = session != null ? session.currentTrip() : null;
        refreshLive();
        if (live != null && (selectedId == null || live.id.equals(selectedId))) {
            if (liveChart == null) selectLive(live, session);
            return;
        }
        TripStore.Trip preferred = null;
        if (!trips.isEmpty()) {
            preferred = trips.get(trips.size() - 1);
            for (TripStore.Trip trip : trips) {
                if (trip.id.equals(selectedId)) {
                    preferred = trip;
                    break;
                }
            }
        }
        if (preferred != null) {
            if (preferred.id.equals(displayedArchiveId)) highlightSelection();
            else select(preferred);
        }
        else if (live != null) selectLive(live, session);
        else {
            selectedId = null;
            showMessage("Поездок пока нет. Завершённая поездка появится здесь автоматически.");
        }
    }

    private void renderTotals() {
        for (int i = 0; i < periods.length; i++) {
            periods[i].setSelected(i == periodMode);
            periods[i].setTextColor(i == periodMode ? colors.cyan : colors.dim);
        }
        long now = DashClock.calendarNow();
        long from = Long.MIN_VALUE;
        if (periodMode == TODAY) from = dayStart(now).getTimeInMillis();
        else if (periodMode == MONTH) from = now - 30L * 24 * 3600 * 1000;
        ArrayList<TripStore.Trip> periodTrips = new ArrayList<>();
        for (TripStore.Trip trip : trips) if (trip.startMs >= from) periodTrips.add(trip);
        TripSession session = MainActivity.activeTripSession();
        if (session != null) {
            TripStore.Trip live = session.currentTrip();
            if (live != null && live.startMs >= from) periodTrips.add(live);
            for (TripStore.Trip closing : session.finishingTrips) {
                if (closing.startMs >= from && !rows.containsKey(closing.id)) periodTrips.add(closing);
            }
        }
        TripStore.Totals result = TripStore.totals(periodTrips);
        totalDistance.setText(km(result.distM) + " км");
        totalDuration.setText(tripCount(result.n) + " · " + TripStore.fmtDur(result.durMs));
        totalSpeed.setVisibility(result.n > 0 ? View.VISIBLE : View.GONE);
        if (result.n > 0) totalSpeed.setText("Средняя " + num1(result.avgKmh())
                + " · макс. " + num0(result.maxKmh) + " км/ч");
        totalEnergy.setVisibility(result.hasWh ? View.VISIBLE : View.GONE);
        if (result.hasWh) {
            // У текущей поездки ещё нет итогового расхода; считаем удельный по завершённым.
            float measuredDistance = 0;
            for (TripStore.Trip trip : periodTrips) {
                if (trip.soc0 != null && trip.soc1 != null) measuredDistance += trip.distM;
            }
            String specific = measuredDistance >= 300
                    ? " · " + num0(result.whUsed / (measuredDistance / 1000f)) + " Вт·ч/км" : "";
            totalEnergy.setText("Завершённые: ≈ " + num1(result.whUsed / 1000f) + " кВт·ч" + specific);
        }
    }

    private void renderList() {
        list.removeAllViews();
        rows.clear();
        liveRow = new LinearLayout(this);
        liveRow.setGravity(Gravity.CENTER_VERTICAL);
        liveRow.setPadding(dp(8), dp(5), dp(8), dp(5));
        liveRow.setMinimumHeight(dp(52));
        liveRow.setFocusable(true);
        liveRow.setBackground(DashUi.selectable(this, false));
        liveRow.setVisibility(View.GONE);
        LinearLayout liveCaption = column();
        liveCaption.addView(DashUi.text(this, "Текущая поездка", 14, colors.text, true));
        liveRowTime = DashUi.text(this, "", 12, colors.dim, false);
        liveCaption.addView(liveRowTime);
        liveRow.addView(liveCaption, new LinearLayout.LayoutParams(0, WRAP, 1));
        liveRowDistance = DashUi.text(this, "", 17, colors.cyan, true);
        liveRow.addView(liveRowDistance);
        liveRow.setOnClickListener(v -> {
            TripSession session = MainActivity.activeTripSession();
            TripStore.Trip trip = session != null ? session.currentTrip() : null;
            if (!deleting && trip != null) selectLive(trip, session);
        });
        list.addView(liveRow, new LinearLayout.LayoutParams(MATCH, WRAP));
        long now = DashClock.calendarNow();
        Calendar start = dayStart(now);
        long today = start.getTimeInMillis();
        displayedDay = today;
        start.add(Calendar.DAY_OF_YEAR, -1);
        long yesterday = start.getTimeInMillis();
        String previousDay = "";
        for (int i = trips.size() - 1; i >= 0; i--) {
            TripStore.Trip trip = trips.get(i);
            long startOfTripDay = dayStart(trip.startMs).getTimeInMillis();
            String date = dayFormat.format(new Date(trip.startMs));
            if (!date.equals(previousDay)) {
                previousDay = date;
                String label = startOfTripDay == today ? "Сегодня · " + date
                        : startOfTripDay == yesterday ? "Вчера · " + date : date;
                TextView group = DashUi.text(this, label, 12, colors.dim, true);
                group.setPadding(dp(7), dp(8), dp(4), dp(4));
                list.addView(group);
            }
            LinearLayout row = new LinearLayout(this);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(dp(8), dp(5), dp(8), dp(5));
            row.setMinimumHeight(dp(48));
            row.setFocusable(true);
            row.setBackground(DashUi.selectable(this, false));
            LinearLayout caption = column();
            String time = timeLabel(trip);
            String duration = TripStore.fmtDur(trip.durMs);
            String distance = km(trip.distM) + " км";
            caption.addView(DashUi.text(this, time, 14, colors.text, true));
            caption.addView(DashUi.text(this, duration, 12, colors.dim, false));
            row.addView(caption, new LinearLayout.LayoutParams(0, WRAP, 1));
            row.addView(DashUi.text(this, distance, 17, colors.cyan, true));
            row.setContentDescription(date + ", " + time + ", пробег " + distance + ", длительность " + duration);
            row.setOnClickListener(v -> { if (!deleting) select(trip); });
            rows.put(trip.id, row);
            list.addView(row, new LinearLayout.LayoutParams(MATCH, WRAP));
        }
    }

    private void select(TripStore.Trip summary) {
        selectedId = summary.id;
        displayedArchiveId = summary.id;
        liveChart = null;
        highlightSelection();
        detailScroll.scrollTo(0, 0);
        detail.removeAllViews();
        addTripOverview(summary, false, false);
        addWithGap(detail, DashUi.text(this, "Загружаем график…", 14, colors.dim, false), 10);
        if (detailLoad != null) detailLoad.cancel(false);
        int sequence = ++loadSequence;
        detailLoad = io.submit(() -> {
            TripStore.Trip trip = TripStore.loadTrip(this, summary.id);
            runOnUiThread(() -> {
                if (!isFinishing() && !isDestroyed() && !deleting && sequence == loadSequence) {
                    renderDetail(trip, summary);
                }
            });
        });
    }

    private void highlightSelection() {
        for (HashMap.Entry<String, View> row : rows.entrySet()) {
            row.getValue().setSelected(row.getKey().equals(selectedId));
        }
        liveRow.setSelected(liveChart != null);
    }

    private void refreshLive() {
        if (liveRow == null) return;
        TripSession session = MainActivity.activeTripSession();
        TripStore.Trip live = session != null ? session.currentTrip() : null;
        liveRow.setVisibility(live != null ? View.VISIBLE : View.GONE);
        if (live != null) {
            liveRowTime.setText(liveTime(live));
            liveRowDistance.setText(km(live.distM) + " км");
            liveRow.setSelected(live.id.equals(selectedId));
            if (liveChart != null && live.id.equals(selectedId)) updateLiveDetail(live, session);
        }
        renderTotals();
    }

    private void reconcileLiveSelection() {
        TripSession session = MainActivity.activeTripSession();
        TripStore.Trip live = session != null ? session.currentTrip() : null;
        if (selectedId == null && live != null) {
            selectLive(live, session);
        } else if (liveChart != null && (live == null || !live.id.equals(selectedId))) {
            if (session != null) {
                for (TripStore.Trip closing : session.finishingTrips) {
                    if (closing.id.equals(selectedId)) return;
                }
            }
            liveChart = null;
            applyIndex(trips);
        }
    }

    private void selectLive(TripStore.Trip trip, TripSession session) {
        selectedId = trip.id;
        displayedArchiveId = null;
        if (detailLoad != null) detailLoad.cancel(false);
        ++loadSequence;
        detailScroll.scrollTo(0, 0);
        detail.removeAllViews();
        addTripOverview(trip, false, true);
        liveChart = new ChartPanel(this);
        addChart(liveChart);
        highlightSelection();
        updateLiveDetail(trip, session);
    }

    private void updateLiveDetail(TripStore.Trip live, TripSession session) {
        liveDetailTime.setText(liveTime(live));
        String[] values = metricValues(live);
        for (int i = 0; i < values.length; i++) liveMetrics[i].setText(values[i]);
        session.showChart(liveChart);
    }

    private String liveTime(TripStore.Trip trip) {
        return "С " + timeFormat.format(new Date(trip.startMs)) + " · " + TripStore.fmtDur(trip.durMs);
    }

    private void renderDetail(TripStore.Trip trip, TripStore.Trip summary) {
        detail.removeAllViews();
        addTripOverview(trip != null ? trip : summary, true, false);
        if (trip == null) {
            addWithGap(detail, DashUi.text(this, "Файл поездки недоступен. Показаны данные из журнала.",
                    14, colors.dim, false), 10);
            return;
        }
        ChartPanel panel = new ChartPanel(this);
        if (trip.t != null && trip.v != null && trip.t.length == trip.v.length) {
            ArrayList<Long> times = new ArrayList<>(trip.t.length);
            ArrayList<Float> speeds = new ArrayList<>(trip.v.length);
            ArrayList<Integer> flow = new ArrayList<>(trip.flow != null ? trip.flow.length : 0);
            for (long sample : trip.t) times.add(sample);
            for (float sample : trip.v) speeds.add(sample);
            if (trip.flow != null) for (int sample : trip.flow) flow.add(sample);
            panel.chart().setData(times, speeds, flow, trip.maxKmh, false);
            panel.refreshScroll();
        }
        addChart(panel);
        addBreakdown(trip);
    }

    private void addChart(ChartPanel panel) {
        int height = Math.max(dp(180), Math.min(dp(280), detailScroll.getHeight() - dp(162)));
        LinearLayout.LayoutParams chartParams = new LinearLayout.LayoutParams(MATCH, height);
        chartParams.topMargin = dp(8);
        detail.addView(panel, chartParams);
    }

    private void addTripOverview(TripStore.Trip trip, boolean actions, boolean live) {
        LinearLayout heading = new LinearLayout(this);
        heading.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout date = column();
        date.addView(DashUi.text(this, live ? "Текущая поездка" : dayFormat.format(new Date(trip.startMs)),
                21, colors.text, true));
        TextView time = DashUi.text(this, live ? liveTime(trip) : timeLabel(trip), 13, colors.dim, false);
        date.addView(time);
        if (live) liveDetailTime = time;
        heading.addView(date, new LinearLayout.LayoutParams(0, WRAP, 1));
        if (actions) {
            Button button = DashUi.button(this, "Действия", true);
            button.setOnClickListener(v -> {
                PopupMenu menu = new PopupMenu(this, v);
                menu.getMenu().add("Удалить поездку").setOnMenuItemClickListener(item -> {
                    confirmDelete("Удалить поездку?", dayFormat.format(new Date(trip.startMs))
                            + " · " + timeLabel(trip) + " · " + km(trip.distM) + " км", false, trip.id);
                    return true;
                });
                menu.show();
            });
            heading.addView(button, new LinearLayout.LayoutParams(WRAP, WRAP));
        }
        detail.addView(heading, new LinearLayout.LayoutParams(MATCH, WRAP));

        LinearLayout metrics = new LinearLayout(this);
        metrics.setBaselineAligned(false);
        metrics.setBackground(DashUi.surface(this, colors.bg, colors.line, 10));
        metrics.setPadding(dp(10), dp(6), dp(10), dp(6));
        String[] values = metricValues(trip);
        TextView distance = addMetric(metrics, "Пробег", values[0], colors.cyan);
        TextView duration = addMetric(metrics, "Длительность", values[1], colors.text);
        TextView average = addMetric(metrics, "Средняя", values[2], colors.text);
        TextView maximum = addMetric(metrics, "Максимум", values[3], colors.text);
        if (live) liveMetrics = new TextView[]{distance, duration, average, maximum};
        addWithGap(detail, metrics, 7);
    }

    private static String[] metricValues(TripStore.Trip trip) {
        return new String[]{km(trip.distM) + " км", TripStore.fmtDur(trip.durMs),
                num1(trip.avgKmh()) + " км/ч", num0(trip.maxKmh) + " км/ч"};
    }

    private TextView addMetric(LinearLayout row, String label, String value, int color) {
        LinearLayout cell = column();
        cell.setPadding(0, 0, dp(8), 0);
        cell.addView(DashUi.text(this, label, 12, colors.dim, false));
        TextView number = DashUi.text(this, value, 23, color, true);
        number.setFontFeatureSettings("tnum");
        number.setMaxLines(1);
        number.setEllipsize(TextUtils.TruncateAt.END);
        number.setAutoSizeTextTypeUniformWithConfiguration(13, 23, 1, TypedValue.COMPLEX_UNIT_SP);
        cell.addView(number, new LinearLayout.LayoutParams(MATCH, WRAP));
        row.addView(cell, new LinearLayout.LayoutParams(0, WRAP, 1));
        return number;
    }

    private void addBreakdown(TripStore.Trip trip) {
        Button disclosure = DashUi.button(this, "Энергия и подробности", true);
        disclosure.setGravity(Gravity.CENTER_VERTICAL | Gravity.START);
        disclosure.setCompoundDrawablesRelativeWithIntrinsicBounds(0, 0, R.drawable.ic_dash_next, 0);
        addWithGap(detail, disclosure, 8);
        LinearLayout extra = card(colors.bg);
        extra.setVisibility(View.GONE);
        addWithGap(detail, extra, 5);
        disclosure.setOnClickListener(v -> {
            boolean expanded = extra.getVisibility() == View.VISIBLE;
            disclosure.setSelected(!expanded);
            disclosure.setContentDescription(expanded ? "Энергия и подробности, свёрнуто"
                    : "Энергия и подробности, раскрыто");
            disclosure.setCompoundDrawablesRelativeWithIntrinsicBounds(0, 0,
                    expanded ? R.drawable.ic_dash_next : 0, 0);
            if (!expanded && extra.getChildCount() == 0) renderBreakdown(extra, trip);
            extra.setVisibility(expanded ? View.GONE : View.VISIBLE);
            if (!expanded) extra.post(() -> {
                int top = extra.getTop() - disclosure.getHeight();
                if (extra.getBottom() > detailScroll.getScrollY() + detailScroll.getHeight()) {
                    detailScroll.smoothScrollTo(0, Math.min(top, extra.getBottom() - detailScroll.getHeight()));
                }
            });
        });
    }

    private void renderBreakdown(LinearLayout extra, TripStore.Trip trip) {
        addFact(extra, "В движении", TripStore.fmtDur(trip.movingMs));
        addFact(extra, "Средняя в движении", num1(trip.avgMoving()) + " км/ч");
        if (trip.soc0 != null && trip.soc1 != null) {
            float delta = trip.soc0 - trip.soc1;
            addFact(extra, "Энергия батареи", num1(trip.soc0 / 1000f) + " → " + num1(trip.soc1 / 1000f) + " кВт·ч");
            addFact(extra, delta >= 0 ? "Израсходовано" : "Нетто-заряд", num1(Math.abs(delta) / 1000f) + " кВт·ч");
            Float specific = trip.whPerKm();
            addFact(extra, "Удельный расход", specific != null && specific > 0
                    ? num0(specific) + " Вт·ч/км · " + num1(specific / 10f) + " кВт·ч/100 км"
                    : "Нет измерения расхода");
        } else {
            addFact(extra, "Энергия батареи", "Нет показаний");
        }
        if (trip.rng0 != null && trip.rng1 != null) {
            addFact(extra, "Запас хода", km(trip.rng0) + " → " + km(trip.rng1) + " км");
            if (trip.distM >= 300f) {
                float predicted = (trip.rng0 - trip.rng1) / 1000f;
                float actual = trip.distM / 1000f;
                addFact(extra, "По прогнозу / по факту", num1(predicted) + " / " + num1(actual) + " км");
                float delta = predicted - actual;
                addFact(extra, "Разница", (delta >= 0 ? "+" : "−") + num1(Math.abs(delta)) + " км");
            }
        }
        long[] times = trip.flowTimesMs();
        if (times[0] > 0 || times[1] > 0) {
            addFact(extra, "Тяга / рекуперация", TripStore.fmtDur(times[0]) + " / " + TripStore.fmtDur(times[1]));
        }
        String end = "power".equals(trip.endKind) ? "Выключением зажигания"
                : "ok".equals(trip.endKind) ? "Командой «Новая поездка»" : trip.endKind;
        addFact(extra, "Завершена", end);
        addFact(extra, "Замеры (шаг 0,5 с)", String.valueOf(trip.samples));
        TextView path = DashUi.text(this, "Файл: " + TripStore.dir(this) + "/trip_" + trip.id + ".csv",
                11, colors.dim, false);
        addWithGap(extra, path, 5);
    }

    private void addFact(LinearLayout container, String label, String value) {
        LinearLayout row = new LinearLayout(this);
        row.setPadding(0, dp(4), 0, dp(4));
        row.addView(DashUi.text(this, label, 13, colors.dim, false), new LinearLayout.LayoutParams(0, WRAP, 1));
        TextView data = DashUi.text(this, value, 14, colors.text, true);
        data.setGravity(Gravity.END);
        row.addView(data, new LinearLayout.LayoutParams(0, WRAP, 1));
        container.addView(row);
    }

    private void showManagement(View anchor) {
        if (deleting || trips.isEmpty()) return;
        PopupMenu menu = new PopupMenu(this, anchor);
        menu.getMenu().add("Удалить поездки за сегодня").setOnMenuItemClickListener(item -> {
            confirmDelete("Удалить поездки за сегодня?", "Остальные поездки останутся в журнале.", true, null);
            return true;
        });
        menu.getMenu().add("Удалить всю историю").setOnMenuItemClickListener(item -> {
            confirmDelete("Удалить всю историю?", "Будут удалены все завершённые поездки.", false, null);
            return true;
        });
        menu.show();
    }

    private void confirmDelete(String title, String message, boolean todayOnly, String id) {
        if (deleting) return;
        AlertDialog confirm = new AlertDialog.Builder(this).setTitle(title).setMessage(message)
                .setNegativeButton("Отмена", null)
                .setPositiveButton("Удалить", (dialog, which) -> deleteTrips(todayOnly, id))
                .create();
        confirm.show();
        confirm.getButton(AlertDialog.BUTTON_POSITIVE).setTextColor(colors.red);
    }

    private void deleteTrips(boolean todayOnly, String id) {
        if (deleting) return;
        deleting = true;
        manage.setEnabled(false);
        if (detailLoad != null) detailLoad.cancel(false);
        ++loadSequence;
        showMessage("Удаляем поездки…");
        Calendar day = dayStart(DashClock.calendarNow());
        long from = day.getTimeInMillis();
        day.add(Calendar.DAY_OF_YEAR, 1);
        long until = day.getTimeInMillis();
        io.execute(() -> {
            int failed = 0;
            int targets = 0;
            if (id != null) {
                targets = 1;
                if (!TripStore.deleteTrip(this, id)) failed = 1;
            } else {
                for (TripStore.Trip trip : TripStore.loadIndex(this)) {
                    if (todayOnly && (trip.startMs < from || trip.startMs >= until)) continue;
                    targets++;
                    if (!TripStore.deleteTrip(this, trip.id)) failed++;
                }
            }
            int revision = TripStore.indexRevision();
            ArrayList<TripStore.Trip> updated = TripStore.loadIndex(this);
            if (targets > failed) MainActivity.onJournalDeleted();
            String message = targets == 0 ? "За сегодня нет поездок" : failed > 0 ? "Не удалось удалить: " + failed : "";
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;
                deleting = false;
                seenRevision = revision;
                applyIndex(updated);
                if (!message.isEmpty()) Toast.makeText(this, message, Toast.LENGTH_SHORT).show();
            });
        });
    }

    private void showMessage(String message) {
        liveChart = null;
        displayedArchiveId = null;
        detail.removeAllViews();
        detail.addView(DashUi.text(this, message, 14, colors.dim, false));
    }

    private LinearLayout column() {
        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);
        return layout;
    }

    private LinearLayout card(int fill) {
        LinearLayout card = column();
        card.setBackground(DashUi.surface(this, fill, colors.line, 12));
        card.setPadding(dp(10), dp(7), dp(10), dp(7));
        return card;
    }

    private void addWithGap(LinearLayout parent, View child, int gap) {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(MATCH, WRAP);
        params.topMargin = dp(gap);
        parent.addView(child, params);
    }

    private String timeLabel(TripStore.Trip trip) {
        return timeFormat.format(new Date(trip.startMs)) + "–" + timeFormat.format(new Date(trip.endMs));
    }

    private static Calendar dayStart(long time) {
        Calendar calendar = Calendar.getInstance();
        calendar.setTimeInMillis(time);
        calendar.set(Calendar.HOUR_OF_DAY, 0);
        calendar.set(Calendar.MINUTE, 0);
        calendar.set(Calendar.SECOND, 0);
        calendar.set(Calendar.MILLISECOND, 0);
        return calendar;
    }

    private static String tripCount(int count) {
        int ones = count % 10, tens = count % 100;
        if (tens >= 11 && tens <= 14) return count + " поездок";
        if (ones == 1) return count + " поездка";
        if (ones >= 2 && ones <= 4) return count + " поездки";
        return count + " поездок";
    }

    private int dp(int value) { return DashUi.dp(this, value); }
    private static String num1(float value) { return String.format(RU, "%.1f", value); }
    private static String num0(float value) { return String.format(RU, "%.0f", value); }
    private static String km(float meters) { return num1(meters / 1000f); }
}
