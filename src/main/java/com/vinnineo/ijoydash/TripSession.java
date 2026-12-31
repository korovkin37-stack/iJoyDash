package com.vinnineo.ijoydash;

import java.util.ArrayList;
import java.util.Locale;

/** v45_5: текущая поездка — данные + сэмплинг + файловый писатель, вынесено из MainActivity
 *  (рефактор: тела перенесены 1-в-1, логика не менялась). UI поездки остаётся в MainActivity. */
public class TripSession {
    private final MainActivity m;

    final ArrayList<Long> tripT = new ArrayList<>();
    final ArrayList<Float> tripV = new ArrayList<>();
    final ArrayList<Integer> tripFlow = new ArrayList<>();   // v41: поток для цвета линии
    final ArrayList<TripStore.Trip> finishingTrips = new ArrayList<>();
    long tripStart = 0;
    float tripDistM = 0;
    long tripMovingMs = 0;
    float tripMax = 0;
    long lastSampleT = 0;
    float lastSpeedV = 0;
    private TripStore tripStore;                       // писатель текущей поездки
    final java.util.concurrent.ExecutorService tripIo;
    private boolean tripIoLogged;                      // «файл поездки умер» — логируем один раз

    /** v39: пауза данных больше этой — поездка завершается сама (ГУ пережил паузу). */
    private static final long TRIP_GAP_MS = 15L * 60 * 1000;

    TripSession(MainActivity m) {
        this.m = m;
        tripIo = java.util.concurrent.Executors.newSingleThreadExecutor(r -> new Thread(r, "trip-io"));
    }

    /** Сводка и график читаются на главном потоке, там же, где добавляются замеры. */
    TripStore.Trip currentTrip() {
        if (tripStore == null) return null;
        TripStore.Trip summary = new TripStore.Trip();
        summary.id = tripStore.id();
        summary.startMs = tripStart;
        summary.endMs = DashClock.now();
        summary.durMs = Math.max(0, summary.endMs - tripStart);
        summary.movingMs = tripMovingMs;
        summary.distM = tripDistM;
        summary.maxKmh = tripMax;
        summary.samples = tripT.size();
        return summary;
    }

    void showChart(ChartPanel panel) {
        panel.chart().setData(tripT, tripV, tripFlow, tripMax, true);
        panel.refreshScroll();
    }

    void feedTrip(MainActivity.Tiles t) {
        float speed = t.speed;
        long now = DashClock.now();
        // v39: страховка — данные молчали >15 мин (ГУ спал, а приложение выжило):
        // завершаем поездку сами, с нового сэмпла начнётся следующая. На этом ГУ обычно
        // не срабатывает: приложение умирает вместе с зажиганием, тогда файл дофиксирует
        // recoverOrphans() при следующем старте.
        if (!tripT.isEmpty() && now - lastSampleT > TRIP_GAP_MS) {
            m.log("ЖУРНАЛ: пауза данных " + (now - lastSampleT) / 60000L + " мин — авто-завершение поездки");
            newTrip("power");
        }
        if (tripT.isEmpty()) {
            // v45_38 (п.4): старт поездки = привязка к системному времени + заморозка смещения;
            // глобальный reanchor среди поездки (синхронизация с телефона) timeline не двигает
            DashClock.beginTrip();
            now = DashClock.now();
            tripStart = now;
            tripStore = new TripStore(m, now);   // v38: файл поездки (лениво, с первым сэмплом)
        } else {
            long dt = now - lastSampleT;
            if (dt > 0) {
                if (dt > 5000) dt = 5000; // пропуск кадра — не раздуваем интеграл
                float vavg = (lastSpeedV + speed) / 2f;
                tripDistM += vavg / 3.6f * (dt / 1000f);
                if (vavg > 0.5f) tripMovingMs += dt;
            }
        }
        // v41: поток (0=покой, 1=тяга, 2=рекуп) — в буфер живого графика и в файл поездки
        boolean gen  = t.engG instanceof Number && ((Number) t.engG).intValue() == 1;
        boolean trac = t.engT instanceof Number && ((Number) t.engT).intValue() == 1;
        int f = gen ? 2 : (trac ? 1 : 0);
        tripT.add(now);
        tripV.add(speed);
        tripFlow.add(f);
        lastSampleT = now;
        lastSpeedV = speed;
        if (speed > tripMax) tripMax = speed;
        // v38: сэмпл в файл поездки — SOC/запас/поток
        if (tripStore != null) {
            final TripStore st = tripStore;
            final MainActivity.Tiles tt = t;
            final long sn = now; final float sv = speed; final int sf = f;
            tripIo.execute(() -> {
                st.sample(sn, sv, tt.socWh, tt.rangeM, sf);
                if (st.isDead() && !tripIoLogged) {
                    tripIoLogged = true;
                    m.log("ПОЕЗДКА: файл недоступен (" + st.path() + ") — поездка только в памяти");
                }
            });
        }
    }

    /** kind: «ok» = кнопка «Новая поездка», «power» = авто (зажигание/пауза данных). */
    void newTrip(String kind) {
        // v38: текущая поездка финализируется в журнал (сводка считается из файла);
        // пустая (<1 м и <60 с) — файл удаляется, в индекс не попадает
        // v45_38 (п.4): конец поездки снимаем ПОКА смещение заморожено (точное время конца),
        // затем endTrip — следующие поездки/график снова следуют глобальным часам
        final long endNow = DashClock.now();
        final TripStore.Trip closing = currentTrip();
        DashClock.endTrip();
        if (tripStore != null) {
            final TripStore store = tripStore;
            tripStore = null;
            if (closing != null && (closing.distM >= 1f || closing.durMs >= 60000L)) finishingTrips.add(closing);
            // v44_8: через тот же executor — очередь гарантирует drain сэмплов до close;
            // итоги присваиваются на UI-потоке (visibility)
            tripIo.execute(() -> {
                TripStore.Trip done;
                try { done = store.finalizeNow(m, endNow, kind); }
                finally { m.handler.post(() -> finishingTrips.remove(closing)); }
                if (done != null && (done.distM >= 1f || done.durMs >= 60000L)) {
                    m.log("ПОЕЗДКА: в журнал — "
                            + String.format(Locale.US, "%.1f", done.distM / 1000f).replace('.', ',')
                            + " км, " + MainActivity.fmtDur(done.durMs) + " -> " + store.path());
                } else {
                    m.log("ПОЕЗДКА: не добавлена в журнал");
                }
                // v45_25: итоги «ВСЕГО» живут в Журнале поездок — здесь больше не считаем
                // v46_8: push ПОСЛЕ finalizeNow (раньше стоял рядом с execute → телефон
                // получал индекс до записи только что завершённой поездки)
                m.phonePushJournalSoon();
            });
        }
        tripT.clear(); tripV.clear(); tripFlow.clear();
        tripStart = 0; tripDistM = 0; tripMovingMs = 0; tripMax = 0;
        lastSampleT = 0; lastSpeedV = 0;
        m.resetTripUi(tripT, tripV, tripFlow);
        m.log("ok".equals(kind) ? "ПОЕЗДКА: сброс, начата новая" : "ПОЕЗДКА: авто-граница, начата новая");
    }

    void shutdown() {
        if (tripStore != null) {
            TripStore store = tripStore;
            long end = lastSampleT;
            tripStore = null;
            DashClock.endTrip();
            tripIo.execute(() -> store.finalizeNow(m, end, "power"));
        }
        tripIo.shutdown();
    }
}
