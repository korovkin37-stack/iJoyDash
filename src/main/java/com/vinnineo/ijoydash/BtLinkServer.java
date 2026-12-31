package com.vinnineo.ijoydash;

import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothServerSocket;
import android.bluetooth.BluetoothSocket;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.os.Handler;
import android.os.Looper;
import android.util.Base64;

import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.LinkedBlockingQueue;

/** v45_13: BT SPP-сервер на ГУ — принимает сообщения от телефона-компаньона
 *  (время/батарея/уведомления/музыка/обложки). UUID общий с компаньоном.
 *  v46_6 (п.4/5): тяжёлая работа с UI-потока убрана — декод картинок и JSON-роутинг
 *  читающего потока не на главном; send() — bounded-очередь + writer-поток (тап не блокирует UI);
 *  каждый ui.post в try/catch — кривое сообщение (в т.ч. битый theme) не роняет процесс/SPP. */
public class BtLinkServer {
    public static final UUID SPP_UUID = UUID.fromString("00001101-0000-1000-8000-00805F9B34FB");

    public interface Host {
        void onPhoneLink(boolean connected, String name);
        void onPhoneTime(long epoch);
        void onPhoneBattery(int level, boolean charging);
        void onPhoneNotif(String id, String pkg, String app, String title, String text, Bitmap icon);
        void onPhoneNotifRm(String id);
        void onPhoneMusic(String state, String title, String artist, String key, long dur, long pos, double speed);
        void onPhoneArt(Bitmap bmp, String key);   // v45_24 (А5): обложка только своего трека
        void onPhoneSource(String src);   // v45_21: компаньон просит переключить источник (BT при подключении)
        void onPhoneCfg(String key, String value);   // v45_22: компаньон меняет настройку
        void onPhoneCfgGet();                        // v45_22: компаньон просит текущие настройки
        void onPhoneClim(String op);                 // v45_26: команда климата из компаньона
        // v45_37: очередь и «нравится» (компаньон v0.15)
        void onPhoneQueue(org.json.JSONArray items, int current, int total, int upcoming);
        void onPhoneLikeState(Boolean liked);        // null — приложение не сообщает
        void onPhoneInfo(org.json.JSONObject info);  // v45_38 (п.7): заряд/сеть/сигнал/модель/версия
        void onContactPhoto(String number, Bitmap bmp);   // v45_38 (п.8): фото контакта
        void onTheme(org.json.JSONObject theme);     // v45_39: тема оформления от компаньона
        void onNav(String title, String text, Bitmap icon);   // v45_42 (п.2): подсказка навигации
        void onNavRm();                              // v45_42: навигация снята
        void onPhoneGps(org.json.JSONObject gps);    // v46_2: GPS телефона (второй канал)
        // v45_34: журнал поездок для компаньона
        void onTripsReq();                           // индекс поездок
        void onTripReq(String id);                   // детали одной поездки (сэмплы)
        // v45_30: протокол совместимости — рукопожатие в обе стороны
        org.json.JSONObject onLinkHello();           // ГУ представляет себя (ver/proto/caps)
        void onPhoneHello(String name, String ver, int proto, String caps);   // компаньон представился
    }

    private static Bitmap decodeBmp(String b64, int maxDim) {
        try {
            byte[] b = Base64.decode(b64, Base64.NO_WRAP);
            // v46_8: inSampleSize — телефон шлёт обложки 500–1000 px, а рисуем в маленький ImageView;
            // полный размер держал multi-MB bitmap'ы в heap на AC8257
            BitmapFactory.Options o = new BitmapFactory.Options();
            o.inJustDecodeBounds = true;
            BitmapFactory.decodeByteArray(b, 0, b.length, o);
            int sample = 1;
            while (maxDim > 0 && (o.outWidth / (sample * 2)) >= maxDim && (o.outHeight / (sample * 2)) >= maxDim) sample *= 2;
            o.inJustDecodeBounds = false;
            o.inSampleSize = sample;
            return BitmapFactory.decodeByteArray(b, 0, b.length, o);
        } catch (Throwable t) { return null; }
    }

    private final Host host;
    private final DashUpdate dashUpdate;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private volatile Client client;
    private volatile boolean running;
    // v46_6 (п.4): декод картинок/обложек/фото контактов — НЕ на UI-потоке
    private final ExecutorService bg = Executors.newSingleThreadExecutor(r -> new Thread(r, "bt-bg"));
    private final java.util.Map<String, Object> pendingNotifs = new java.util.HashMap<>();
    private Object pendingNav;
    // v45_24 (Б3): одна запись в лог на причину ошибки listen/accept + пауза 2 с
    private String lastListenErr;
    private final Runnable pingRun = new Runnable() {
        @Override public void run() {
            Client current = client;
            if (current == null) return;
            if (android.os.SystemClock.elapsedRealtime() - current.lastRx > 70000) {
                android.util.Log.i("iJoyDash", "ТЕЛЕФОН: нет ответа 70 с — закрываю сокет");
                current.close();
                return;
            }
            try { send(new JSONObject().put("t", "ping")); } catch (Throwable ignored) {}
            ui.postDelayed(this, 30000);
        }
    };

    public BtLinkServer(Host host, android.content.Context context) {
        this.host = host;
        dashUpdate = DashUpdate.get(context);
    }

    static final class Client {
        final BluetoothSocket socket;
        final BlockingQueue<String> writes = new LinkedBlockingQueue<>(256);
        final Thread writer;
        volatile long lastRx = android.os.SystemClock.elapsedRealtime();
        private volatile boolean closed;

        Client(BluetoothSocket socket) {
            this.socket = socket;
            writer = new Thread(() -> {
                try {
                    BufferedWriter out = new BufferedWriter(new OutputStreamWriter(socket.getOutputStream(), StandardCharsets.UTF_8));
                    while (!closed) {
                        out.write(writes.take());
                        out.write("\n");
                        out.flush();
                    }
                } catch (Exception e) {
                    close();
                }
            }, "bt-writer");
        }

        void close() {
            closed = true;
            writer.interrupt();
            try { socket.close(); } catch (java.io.IOException ignored) {}
        }

        void send(String line, boolean update) {
            // Оставляем несколько мест для подтверждений приёма и установки.
            if (!closed && ((!update && writes.remainingCapacity() <= 8) || !writes.offer(line))) {
                android.util.Log.w("iJoyDash", "ТЕЛЕФОН: очередь отправки заполнена");
            }
        }
    }

    /** v45_25: MAC устройства на том конце линка (для подсветки в BT-настройках). */
    public String remoteAddress() {
        Client current = client;
        try { return current != null ? current.socket.getRemoteDevice().getAddress() : null; }
        catch (Throwable t) { return null; }
    }

    public void start() {
        if (running) return;
        BluetoothAdapter ad = BluetoothAdapter.getDefaultAdapter();
        if (ad == null) return;
        running = true;
        new Thread(() -> {
            while (running) {
                Client connection = null;
                boolean retryDelay = false;
                try {
                    final BluetoothSocket s;
                    try (BluetoothServerSocket ss = ad.listenUsingRfcommWithServiceRecord("iJoyLink", SPP_UUID)) {
                        s = ss.accept();
                    }
                    connection = new Client(s);
                    client = connection;
                    connection.writer.start();
                    lastListenErr = null;
                    // v45_30: ГУ представляется сразу (старый компаньон hello проигнорирует)
                    try { send(host.onLinkHello()); } catch (Throwable ignored) {}
                    ui.post(() -> { try { host.onPhoneLink(true, s.getRemoteDevice().getName()); } catch (Throwable t) { android.util.Log.i("iJoyDash","ТЕЛЕФОН: onPhoneLink FAIL "+t); } });
                    ui.postDelayed(pingRun, 30000);
                    BufferedReader in = new BufferedReader(new InputStreamReader(s.getInputStream(), StandardCharsets.UTF_8));
                    String line;
                    while (running && (line = in.readLine()) != null) dispatch(connection, line);
                } catch (Throwable t) {
                    // v45_24 (Б3): BT выключен/включается — не молотим циклом без паузы
                    if (running) {
                        String cause = t.getClass().getSimpleName() + ": " + t.getMessage();
                        if (!cause.equals(lastListenErr)) {
                            lastListenErr = cause;
                            android.util.Log.i("iJoyDash", "ТЕЛЕФОН: линк не встал — " + cause);
                        }
                        retryDelay = connection == null;
                    }
                } finally {
                    ui.removeCallbacks(pingRun);
                    if (connection != null) {
                        client = null;
                        connection.close();
                        dashUpdate.linkDown(connection);
                        uiSafe(() -> {
                            pendingNotifs.clear();
                            pendingNav = null;
                            host.onPhoneLink(false, null);
                        });
                    }
                }
                if (retryDelay) try { Thread.sleep(2000); } catch (InterruptedException ignored) {}
            }
        }, "bt-server").start();
    }

    /** v45_32: caps может прийти массивом (новый компаньон) или строкой через запятую.
     *  optString по массиву давал «["a","b"]» с кавычками — contains() не срабатывал. */
    private static String capsOf(JSONObject m) {
        org.json.JSONArray a = m.optJSONArray("caps");
        if (a != null) {
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < a.length(); i++) {
                if (i > 0) sb.append(',');
                sb.append(a.optString(i));
            }
            return sb.toString();
        }
        return m.optString("caps");
    }

    /** v46_6 (п.4/5): ui.post с защитой — никакое сообщение не роняет главный поток. */
    private void uiSafe(Runnable r) {
        ui.post(() -> { try { r.run(); } catch (Throwable t) { android.util.Log.i("iJoyDash", "ТЕЛЕФОН: dispatch UI FAIL " + t); } });
    }

    private boolean isCurrent(Client from) { return client == from && !from.closed; }

    private void uiCurrent(Client from, Runnable action) {
        uiSafe(() -> { if (isCurrent(from)) action.run(); });
    }

    /** Вызывается из интерфейса при удалении уведомлений на ГУ. */
    void discardPendingNotifications(String id) {
        if (id == null) pendingNotifs.clear();
        else pendingNotifs.remove(id);
    }

    /** v46_6 (п.4): декод битмапа в фоне, затем ui-пост результата (не блокирует ни read, ни UI).
     *  v46_8: maxDim — целевой размер стороны (0 = как есть). */
    private void decodeBg(String b64, int maxDim, java.util.function.Consumer<Bitmap> onUi) {
        if (b64 == null || b64.isEmpty()) { uiSafe(() -> onUi.accept(null)); return; }
        bg.execute(() -> {
            final Bitmap b = decodeBmp(b64, maxDim);
            uiSafe(() -> onUi.accept(b));
        });
    }

    private void dispatch(Client from, String line) {
        JSONObject m;
        try { m = new JSONObject(line); } catch (Throwable t) { return; }
        from.lastRx = android.os.SystemClock.elapsedRealtime();
        String t = m.optString("t");
        // v46_6: JSON-парсинг и роутинг — в read-потоке; на UI уходит только мутация (в uiSafe).
        switch (t) {
            case "hello": uiCurrent(from, () -> host.onPhoneHello(m.optString("name"), m.optString("verName"),
                    m.optInt("proto", 1), capsOf(m))); break;
            case "time":
                try {
                    long epoch = Long.parseLong(m.getString("epoch"));
                    uiCurrent(from, () -> host.onPhoneTime(epoch));
                } catch (org.json.JSONException | NumberFormatException e) {
                    android.util.Log.w("iJoyDash", "Время телефона отклонено: нет корректного epoch");
                }
                break;
            case "bat": uiSafe(() -> host.onPhoneBattery(m.optInt("level"), m.optBoolean("charging"))); break;
            case "notif": {
                String id = m.optString("id");
                Object token = new Object();
                uiSafe(() -> pendingNotifs.put(id, token));
                decodeBg(m.optString("icon"), 96, ic -> {
                    if (client != from || pendingNotifs.get(id) != token) return;
                    pendingNotifs.remove(id);
                    host.onPhoneNotif(id, m.optString("pkg"), m.optString("app"), m.optString("title"), m.optString("text"), ic);
                });
                break;
            }
            case "notif_rm": uiSafe(() -> {
                String id = m.optString("id");
                pendingNotifs.remove(id);
                host.onPhoneNotifRm(id);
            }); break;
            case "music": uiCurrent(from, () -> host.onPhoneMusic(m.optString("state"),
                    m.optString("title"), m.optString("artist"), m.optString("key"), m.optLong("dur", 0),
                    m.optLong("pos", -1), m.optDouble("speed", 0))); break;
            case "src": uiCurrent(from, () -> host.onPhoneSource(m.optString("src"))); break;
            case "setcfg": uiSafe(() -> host.onPhoneCfg(m.optString("key"), m.optString("value"))); break;
            case "cfg_get": uiSafe(() -> host.onPhoneCfgGet()); break;
            case "clim_set": uiSafe(() -> host.onPhoneClim(m.optString("op"))); break;
            case "trips_req": uiSafe(() -> host.onTripsReq()); break;      // v45_34
            case "trip_req": uiSafe(() -> host.onTripReq(m.optString("id"))); break;   // v45_34
            case "queue":   // v45_37: очередь плейлиста
                uiCurrent(from, () -> host.onPhoneQueue(m.optJSONArray("items"), m.optInt("current", -1),
                        m.optInt("total", 0), m.optInt("upcoming", 0)));
                break;
            case "like_state":   // v45_37: «нравится» (null — не сообщается)
                uiCurrent(from, () -> host.onPhoneLikeState(m.isNull("liked") ? null : m.optBoolean("liked")));
                break;
            case "phone_info":   // v45_38 (п.7): сводка о телефоне
                uiSafe(() -> host.onPhoneInfo(m));
                break;
            case "contact_photo":   // v45_38 (п.8): фото контакта по номеру
                decodeBg(m.optString("bmp"), 256, cp -> {
                    if (isCurrent(from)) host.onContactPhoto(m.optString("number"), cp);
                });
                break;
            case "theme":   // v45_39: тема оформления (кладётся в сторедж, применение в модалке)
                uiSafe(() -> host.onTheme(m.optJSONObject("theme")));
                break;
            case "nav": {
                Object token = new Object();
                uiSafe(() -> pendingNav = token);
                decodeBg(m.optString("icon"), 96, ic -> {
                    if (client != from || pendingNav != token) return;
                    pendingNav = null;
                    host.onNav(m.optString("title"), m.optString("text"), ic);
                });
                break;
            }
            case "nav_rm": uiSafe(() -> { pendingNav = null; host.onNavRm(); }); break;
            case "gps": uiSafe(() -> host.onPhoneGps(m)); break;   // v46_2
            // Файл пишется читающим потоком; проверка и установка идут в отдельном потоке.
            case "dash_update_begin":  dashUpdate.feed(from, "begin", m);  break;
            case "dash_update_chunk":  dashUpdate.feed(from, "chunk", m);  break;
            case "dash_update_end":    dashUpdate.feed(from, "end", m);    break;
            case "dash_update_cancel": dashUpdate.feed(from, "cancel", m); break;
            case "pong": break;   // v45_24 (Б4): ответ на ping — lastRx уже обновлён
            case "art":
                decodeBg(m.optString("bmp"), 1024, bmp -> {
                    if (bmp != null && isCurrent(from)) host.onPhoneArt(bmp, m.optString("key"));
                });
                break;
        }
    }

    /** v46_6 (п.4): неблокирующая отправка — строка уходит в bounded-очередь writer-потоку.
     *  При переполнении (компаньон мёртв/медленный) дропаем с логом, UI не блокируем. */
    public void send(JSONObject msg) {
        if (msg == null) return;
        send(msg.toString());
    }

    public void send(String line) {
        Client current = client;
        if (current != null) current.send(line, false);
    }
}
