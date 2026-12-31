package com.vinnineo.ijoydash;

import android.content.Context;
import android.util.AtomicFile;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.File;
import java.io.FileReader;
import java.io.FileNotFoundException;
import java.io.FileOutputStream;
import java.io.FileWriter;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;

/**
 * Хранилище поездок (v38).
 *
 * Поездка = сессия от появления данных скорости (старт приложения — зажигание/BOOT или
 * запуск) до кнопки «Новая поездка», перезапуска приложения или обрыва питания.
 *
 * Каталог getExternalFilesDir/trips/:
 *   index.csv      — строка на завершённую поездку (сводка); источник для списка поездок
 *   trip_<id>.csv  — сэмплы каждые 0,5 с: ts_ms;speed_kmh;soc_wh;range_m;flow
 *                    (flow: 0 покой / 1 тяга / 2 рекуп), файл завершается строкой
 *                    «# end;<kind>;<endMs>» (kind: ok = кнопка «Новая поездка», power = выключено
 *                    зажигание — нормальный конец: ГУ теряет питание раньше приложения)
 *
 * Выключение зажигания = файл без «# end» (кнопкой поездки почти никто не завершает):
 * при следующем старте recoverOrphans() досчитывает сводку по сэмплам и добавляет её в
 * индекс — это ШТАТНЫЙ путь завершения, не ошибка. Пустые сессии (<1 м и <60 с) в индекс
 * не попадают, их файлы удаляются. Интегралы — трапециями с капом 5 с на пропуск кадра,
 * как в feedTrip(). Записи индекса синхронизованы через IDX_LOCK (финализация на UI +
 * восстановление в фоне не конфликтуют).
 */
public class TripStore {

    public static final String SUBDIR = "trips";
    private static final String IDX_HEAD = "id;start_ms;end_ms;dur_ms;moving_ms;dist_m;max_kmh;soc0;soc1;rng0;rng1;end_kind";
    private static final Object IDX_LOCK = new Object();
    private static volatile int indexRevision;

    static int indexRevision() { return indexRevision; }
    /** Поездки, которые пишутся или ждут финализации на trip-io. */
    private static final HashSet<String> activePaths = new HashSet<>();

    // ================= модель =================

    /** Сводка одной поездки: из index.csv либо вычислена из файла сэмплов. */
    public static class Trip {
        public String id;
        public long startMs, endMs, durMs, movingMs;
        public float distM, maxKmh;
        public Float soc0, soc1, rng0, rng1;   // Вт·ч / метры; null = нет данных
                                           // (v40: на этом ГУ EV_BATTERY_LEVEL/RANGE мёртвые)
        public String endKind = "ok";
        public int samples;
        public long[] t;                       // заполняется только в loadTrip()
        public float[] v;
        public int[] flow;                     // v40: колонка flow (0/1/2), для времени тяги/рекупа

        public float avgKmh()    { return durMs > 0 ? (distM / 1000f) / (durMs / 3600000f) : 0f; }
        public float avgMoving() { return movingMs > 0 ? (distM / 1000f) / (movingMs / 3600000f) : 0f; }

        /** Чистый расход Вт·ч/км; null если нет SOC или пробега (<300 м). <0 = нетто-заряд. */
        public Float whPerKm() {
            if (soc0 == null || soc1 == null || distM < 300f) return null;
            return (soc0 - soc1) / (distM / 1000f);
        }

        /** v40: время тяги/рекупа по flow-сэмплам (кап 5 с на пропуск кадра). [0]=тяга, [1]=рекуп. */
        public long[] flowTimesMs() {
            long[] out = {0L, 0L};
            if (t == null || flow == null || t.length < 2) return out;
            for (int i = 1; i < t.length; i++) {
                long dt = t[i] - t[i - 1];
                if (dt <= 0) continue;
                if (dt > 5000) dt = 5000;
                if (flow[i] == 1) out[0] += dt;      // A3=1: тяга/разряд
                else if (flow[i] == 2) out[1] += dt; // A4=1: рекуперация
            }
            return out;
        }
    }

    /** Итоги по набору завершённых поездок (для «ВСЕГО» и заголовка журнала). */
    public static class Totals {
        public int n;
        public float distM, maxKmh;
        public long durMs, movingMs;
        public float whUsed;     // Σ положительных ΔSOC (≈, заряд внутри поездки не вычитаем)
        public boolean hasWh;

        public float avgKmh() { return durMs > 0 ? (distM / 1000f) / (durMs / 3600000f) : 0f; }
    }

    public static Totals totals(List<Trip> trips) {
        Totals s = new Totals();
        if (trips == null) return s;
        for (Trip t : trips) {
            s.n++;
            s.distM += t.distM;
            s.durMs += t.durMs;
            s.movingMs += t.movingMs;
            if (t.maxKmh > s.maxKmh) s.maxKmh = t.maxKmh;
            if (t.soc0 != null && t.soc1 != null) {
                s.whUsed += Math.max(0f, t.soc0 - t.soc1);
                s.hasWh = true;
            }
        }
        return s;
    }

    // ================= запись текущей поездки =================

    private final File file;
    private final String id;
    private FileOutputStream stream;
    private BufferedWriter w;
    private int rows;
    private boolean ioDead;

    public TripStore(Context c, long nowMs) {
        // v46_8: + мс в id — две поездки в одну секунду (рестарт приложения) не перезаписывают файл
        id = new SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(new Date(nowMs))
                + String.format(Locale.US, "_%03d", nowMs % 1000);
        file = new File(dir(c), "trip_" + id + ".csv");
        synchronized (IDX_LOCK) { activePaths.add(file.getAbsolutePath()); }
        try {
            stream = new FileOutputStream(file);
            w = new BufferedWriter(new OutputStreamWriter(stream, StandardCharsets.UTF_8));
            w.write("# iJoyDash trip v1;start=" + nowMs + "\n");
            w.write("ts_ms;speed_kmh;soc_wh;range_m;flow\n");
        } catch (Throwable t) {
            ioDead = true;
        }
    }

    public String id()   { return id; }
    public String path() { return file.getAbsolutePath(); }
    public boolean isDead() { return ioDead; }

    /** Один сэмпл (0,5 с, UI-поток): пишем в буфер, flush каждые 20 строк (~10 с). */
    public void sample(long ts, float speed, Float soc, Float rng, int flow) {
        if (ioDead || w == null) return;
        try {
            w.write(ts + ";" + String.format(Locale.US, "%.1f", speed)
                    + ";" + (soc == null ? "" : String.format(Locale.US, "%.0f", soc))
                    + ";" + (rng == null ? "" : String.format(Locale.US, "%.0f", rng))
                    + ";" + flow + "\n");
            if (++rows % 20 == 0) w.flush();
        } catch (Throwable t) {
            ioDead = true;   // поездка продолжается в памяти, файл — что успели
        }
    }

    /**
     * Финализация: сводка считается ИЗ ФАЙЛА (источник истины), пишется «# end» и строка
     * в index.csv. kind: «ok» (кнопка) или «power» (выключение зажигания / пауза данных).
     * Пустая сессия — файл удаляется, в индекс не попадает. Возвращает сводку или null.
     */
    public Trip finalizeNow(Context c, long nowMs, String kind) {
        try {
            try (BufferedWriter writer = w) {
                if (writer != null) {
                    writer.write("# end;" + kind + ";" + nowMs + "\n");
                    writer.flush();
                    stream.getFD().sync();
                }
            } catch (IOException e) {
                android.util.Log.w("iJoyDash", "ЖУРНАЛ: поездка ждёт восстановления " + id, e);
                return null;
            }
            w = null;
            stream = null;
            Trip sum = summarize(file, id, nowMs, kind);
            if (sum == null || (sum.distM < 1f && sum.durMs < 60000L)) {
                file.delete();
                return null;
            }
            synchronized (IDX_LOCK) {
                ArrayList<Trip> index = readIndex(c);
                index.add(sum);
                writeIndex(c, index);
            }
            return sum;
        } catch (IOException e) {
            android.util.Log.w("iJoyDash", "ЖУРНАЛ: поездка ждёт восстановления " + id, e);
            return null;
        } finally {
            synchronized (IDX_LOCK) { activePaths.remove(file.getAbsolutePath()); }
        }
    }

    // ================= чтение =================

    public static File dir(Context c) {
        File d = new File(c.getExternalFilesDir(null), SUBDIR);
        if (!d.exists()) d.mkdirs();
        return d;
    }

    /** Все завершённые поездки (хронологически, как в index.csv). */
    public static ArrayList<Trip> loadIndex(Context c) {
        synchronized (IDX_LOCK) {
            try { return readIndex(c); }
            catch (IOException e) {
                android.util.Log.w("iJoyDash", "ЖУРНАЛ: не прочитан индекс", e);
                return new ArrayList<>();
            }
        }
    }

    private static ArrayList<Trip> readIndex(Context c) throws IOException {
        ArrayList<Trip> out = new ArrayList<>();
        File idx = new File(dir(c), "index.csv");
        try (BufferedReader r = new BufferedReader(new InputStreamReader(new AtomicFile(idx).openRead(), StandardCharsets.UTF_8))) {
            String line;
            while ((line = r.readLine()) != null) {
                if (line.startsWith("id;") || line.trim().isEmpty()) continue;
                String[] p = line.split(";", -1);
                if (p.length < 12) continue;
                try {
                    Trip t = new Trip();
                    t.id = p[0];
                    t.startMs = Long.parseLong(p[1]);
                    t.endMs   = Long.parseLong(p[2]);
                    t.durMs   = Long.parseLong(p[3]);
                    t.movingMs = Long.parseLong(p[4]);
                    t.distM   = Float.parseFloat(p[5]);
                    t.maxKmh  = Float.parseFloat(p[6]);
                    t.soc0 = p[7].isEmpty()  ? null : Float.parseFloat(p[7]);
                    t.soc1 = p[8].isEmpty()  ? null : Float.parseFloat(p[8]);
                    t.rng0 = p[9].isEmpty()  ? null : Float.parseFloat(p[9]);
                    t.rng1 = p[10].isEmpty() ? null : Float.parseFloat(p[10]);
                    t.endKind = p[11];
                    out.add(t);
                } catch (NumberFormatException ignored) {}
            }
        } catch (FileNotFoundException e) {
            if (idx.exists() || new File(idx.getPath() + ".bak").exists()) throw e;
        }
        return out;
    }

    /** Одна поездка со сэмплами для детального экрана; null если файла нет. */
    public static Trip loadTrip(Context c, String idRaw) {
        String id = idRaw == null ? "" : idRaw.replaceAll("[^0-9_]", "");
        if (id.isEmpty()) return null;
        File f = new File(dir(c), "trip_" + id + ".csv");
        Trip sum;
        try { sum = summarize(f, id, -1L, "?"); }
        catch (IOException e) { return null; }
        if (sum == null) return null;
        ArrayList<Long> ts = new ArrayList<>();
        ArrayList<Float> vs = new ArrayList<>();
        ArrayList<Integer> fl = new ArrayList<>();   // v40: flow-колонка
        try (BufferedReader r = new BufferedReader(new FileReader(f))) {
            String line;
            while ((line = r.readLine()) != null) {
                if (line.startsWith("#")) continue;
                String[] p = line.split(";", -1);
                if (p.length < 2) continue;
                try {
                    long tsValue = Long.parseLong(p[0]);
                    float speed = Float.parseFloat(p[1]);
                    int fv = 0;
                    try { if (p.length > 4 && !p[4].isEmpty()) fv = Integer.parseInt(p[4].trim()); }
                    catch (NumberFormatException ignored) {}
                    ts.add(tsValue);
                    vs.add(speed);
                    fl.add(fv);
                } catch (NumberFormatException ignored) {}
            }
        } catch (Throwable ignored) {}
        sum.t = new long[ts.size()];
        sum.v = new float[vs.size()];
        sum.flow = new int[fl.size()];
        for (int i = 0; i < ts.size(); i++) {
            sum.t[i] = ts.get(i); sum.v[i] = vs.get(i); sum.flow[i] = fl.get(i);
        }
        sum.samples = ts.size();
        return sum;
    }

    /**
     * Завершение поездок, оборванных на выключении зажигания (штатный путь: файл без
     * строки в индексе, кроме активных): сводка досчитывается по сэмплам. Метка
     * конца может быть уже записана, если сбой произошёл до сохранения индекса.
     */
    public static int recoverOrphans(Context c) {
        synchronized (IDX_LOCK) {
            try {
                ArrayList<Trip> index = readIndex(c);
                HashSet<String> done = new HashSet<>();
                for (Trip t : index) done.add(t.id);
                File folder = dir(c);
                File[] staged = folder.listFiles((d, name) -> name.matches("trip_[0-9_]+\\.csv\\.deleted"));
                if (staged != null) for (File file : staged) {
                    String name = file.getName();
                    String id = name.substring(5, name.length() - ".csv.deleted".length());
                    File original = new File(folder, "trip_" + id + ".csv");
                    if (done.contains(id) && !original.exists()) {
                        if (!file.renameTo(original)) throw new IOException("Не восстановлен " + original);
                    } else {
                        file.delete();
                    }
                }
                File[] files = folder.listFiles((d, name) -> name.matches("trip_[0-9_]+\\.csv"));
                if (files == null) return 0;
                int n = 0;
                for (File f : files) {
                    if (activePaths.contains(f.getAbsolutePath())) continue;
                    String id = f.getName().substring(5, f.getName().length() - 4);
                    if (done.contains(id)) continue;
                    Trip trip;
                    try { trip = summarize(f, id, -1L, "power"); }
                    catch (IOException e) {
                        android.util.Log.w("iJoyDash", "ЖУРНАЛ: не прочитан " + id, e);
                        continue;
                    }
                    if (trip == null || (trip.distM < 1f && trip.durMs < 60000L)) {
                        f.delete();
                        continue;
                    }
                    index.add(trip);
                    n++;
                }
                if (n > 0) {
                    index.sort(java.util.Comparator.comparingLong(t -> t.startMs));
                    writeIndex(c, index);
                }
                return n;
            } catch (IOException e) {
                android.util.Log.w("iJoyDash", "ЖУРНАЛ: восстановление отложено", e);
                return 0;
            }
        }
    }

    // ================= утилиты =================

    public static String fmtDur(long ms) {
        long s = ms / 1000;
        if (s >= 3600) return String.format(Locale.US, "%d:%02d:%02d", s / 3600, (s % 3600) / 60, s % 60);
        return String.format(Locale.US, "%d:%02d", s / 60, s % 60);
    }

    private static void writeIndex(Context c, ArrayList<Trip> trips) throws IOException {
        AtomicFile index = new AtomicFile(new File(dir(c), "index.csv"));
        FileOutputStream out = index.startWrite();
        try {
            BufferedWriter w = new BufferedWriter(new OutputStreamWriter(out, StandardCharsets.UTF_8));
            w.write(IDX_HEAD + "\n");
            for (Trip t : trips) {
                w.write(rowOf(t) + "\n");
            }
            w.flush();
            out.getFD().sync();
            index.finishWrite(out);
            indexRevision++;
        } catch (IOException | RuntimeException e) {
            index.failWrite(out);
            throw e;
        }
    }

    /** Строка index.csv для поездки (id;тайминги;интегралы;SOC;запас;kind). */
    private static String rowOf(Trip t) {
        return t.id + ";" + t.startMs + ";" + t.endMs + ";" + t.durMs + ";" + t.movingMs + ";"
                + String.format(Locale.US, "%.1f", t.distM) + ";"
                + String.format(Locale.US, "%.1f", t.maxKmh) + ";"
                + nn(t.soc0) + ";" + nn(t.soc1) + ";" + nn(t.rng0) + ";" + nn(t.rng1) + ";"
                + t.endKind;
    }

    /**
     * v39: удаление поездки из журнала — файл сэмплов + строка из index.csv
     * (индекс переписывается целиком: он маленький). Текущая поездка не удаляется.
     * Возвращает true, если хоть что-то удалили.
     */
    public static boolean deleteTrip(Context c, String idRaw) {
        String id = idRaw == null ? "" : idRaw.replaceAll("[^0-9_]", "");
        if (id.isEmpty()) return false;
        File f = new File(dir(c), "trip_" + id + ".csv");
        synchronized (IDX_LOCK) {
            if (activePaths.contains(f.getAbsolutePath())) return false;
            File staged = new File(f.getPath() + ".deleted");
            try {
                ArrayList<Trip> index = readIndex(c);
                boolean indexed = index.removeIf(t -> t.id.equals(id));
                if (!indexed && !f.exists() && !staged.exists()) return false;
                if (f.exists() && !f.renameTo(staged)) return false;
                if (indexed) writeIndex(c, index);
                staged.delete();   // при сбое после записи индекса recovery закончит удаление
                return true;
            } catch (IOException e) {
                if (staged.exists() && !f.exists()) staged.renameTo(f);
                android.util.Log.w("iJoyDash", "ЖУРНАЛ: поездка не удалена " + id, e);
                return false;
            }
        }
    }

    private static String nn(Float f) { return f == null ? "" : String.format(Locale.US, "%.0f", f); }

    /**
     * Сводка из файла сэмплов. endMs > 0 — длительность «до момента» (кнопка);
     * endMs < 0 — до последнего сэмпла (выключение зажигания). null — файл не читается.
     */
    private static Trip summarize(File f, String id, long endMs, String kind) throws IOException {
        if (!f.exists()) return null;
        Trip t = new Trip();
        t.id = id;
        t.endKind = kind;
        long lastTs = 0;
        try (BufferedReader r = new BufferedReader(new FileReader(f))) {
            String line;
            boolean first = true;
            long prevTs = 0;
            float prevV = 0;
            while ((line = r.readLine()) != null) {
                if (line.startsWith("# end;") && endMs < 0) {
                    String[] end = line.split(";", -1);
                    if (end.length >= 2 && ("ok".equals(end[1]) || "power".equals(end[1]))) t.endKind = end[1];
                    if (end.length >= 3) try { endMs = Long.parseLong(end[2]); } catch (NumberFormatException ignored) {}
                }
                if (line.startsWith("#")) continue;
                String[] p = line.split(";", -1);
                if (p.length < 5) continue;
                try {
                    long ts = Long.parseLong(p[0]);
                    float v = Float.parseFloat(p[1]);
                    if (first) {
                        t.startMs = ts;
                        first = false;
                    } else {
                        long dt = ts - prevTs;
                        if (dt > 5000) dt = 5000;   // пропуск кадра — не раздуваем интеграл
                        if (dt > 0) {
                            float va = (prevV + v) / 2f;
                            t.distM += va / 3.6f * (dt / 1000f);
                            if (va > 0.5f) t.movingMs += dt;
                        }
                    }
                    // v40: нулевые SOC/запас = мёртвый проп (на ходу батареей быть не может) —
                    // не данные, а мусор; пишем null → «нет данных» в UI
                    if (!p[2].isEmpty()) { float s = Float.parseFloat(p[2]); if (s > 0f) { if (t.soc0 == null) t.soc0 = s; t.soc1 = s; } }
                    if (!p[3].isEmpty()) { float s = Float.parseFloat(p[3]); if (s > 0f) { if (t.rng0 == null) t.rng0 = s; t.rng1 = s; } }
                    if (v > t.maxKmh) t.maxKmh = v;
                    t.samples++;
                    lastTs = ts;
                    prevTs = ts;
                    prevV = v;
                } catch (NumberFormatException ignored) {}
            }
        }
        if (t.samples == 0) return null;
        t.endMs = endMs > 0 ? endMs : lastTs;
        t.durMs = t.endMs - t.startMs;
        if (t.durMs < 0) t.durMs = 0;
        return t;
    }
}
