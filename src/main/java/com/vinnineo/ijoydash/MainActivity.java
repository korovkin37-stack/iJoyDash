package com.vinnineo.ijoydash;

import android.app.Activity;
import android.app.Presentation;
import android.content.Context;
import android.hardware.display.DisplayManager;
import android.view.Display;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.StateListDrawable;
import android.net.ConnectivityManager;
import android.net.wifi.WifiConfiguration;
import android.net.wifi.WifiManager;
import android.os.Bundle;
import android.os.Handler;
import android.os.SystemClock;
import android.text.SpannableString;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.style.ForegroundColorSpan;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.io.FileOutputStream;
import java.io.FileWriter;
import java.lang.reflect.Method;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.HashMap;
import java.util.Locale;

/**
 * iJoyDash v35 — продуктовый UI по утверждённому прототипу.
 * 3 вкладки: ГЛАВНАЯ (скорость 25% + климат / поездка с графиком),
 * АВТО (климат инфо, двери/зеркала, руль с калибровкой, кнопки руля),
 * ДЕБАГ (весь инструментарий: sniff/REC/MCU/REMOTE, запись, тесты, лог).
 * v34: PHONE по эталону DualInteraction, whitelist += A2/A3.
 * v35: ревью v33 — hudText вручную UTF-16BE + hex-лог, MEDIA = эталонный MUSIC_BT
 * (A3=0, A2=1→3, title последним), boolState для капота/зеркал, fmt потокобезопасен,
 * REC += приборочный банк, guard «на ходу» на FAN/KEY/MCU, sniff-тумблер в фоне.
 * v36: кнопки руля через CarInputManager (event-канал, 0x21410160 не читается),
 * капот/зеркала убраны (в HAL их нет: 0x16200B02@0x1 = ЦЗ водителя, 0x11200B45 мёртв),
 * стёкла 0x13400BC0 по зонам, на ГЛАВНОЙ блок «Энергия»: поток 0x214059A3/A4 и
 * режимы MyCar — ДРАЙВ 0x214058F8 / РЕКУП 0x21405916 / ЭУР 0x214058F7 (R/W, guard на ходу).
 * v37: PHONE ATTR (кластерная команда cluster_phone_attrib), плитка CLU RA=/F= (рукопожатие).
 * v38: журнал поездок — TripStore (trips/index.csv + trip_*.csv, сэмплы 0,5 с с SOC/запасом/
 * потоком), экраны TripListActivity + TripDetailActivity, блок «ВСЕГО» на ГЛАВНОЙ,
 * ChartView экстрагирован в отдельный класс. Поездка = сессия до «Новая поездка»/
 * перезапуска приложения/выключения зажигания (дофиксируется при старте).
 * v39: удаление поездки из журнала (файл + строка индекса, двухшаговая кнопка в деталях),
 * «power» = выключение зажигания (штатное завершение, не «обрыв»), авто-граница поездки
 * при паузе данных >15 мин, итоги «ВСЕГО» перечитываются в onResume.
 * v40: EV_BATTERY_LEVEL/RANGE/ODO/CHARGE_RATE на этом ГУ мёртвые (всегда 0.0 — подтверждено
 * логами 30.11–01.12) — нули не пишутся как данные (nz-гвард: пустое поле = «нет данных»),
 * SOC-блоки показывают честное «нет данных»; в деталях поездки — время тяги/рекупа
 * из живых флагов 0x214059A3/A4 (парсится flow-колонка сэмплов).
 * v41: живой график скорости — окно 10 мин + пан пальцем (история) + раскраска линии
 * по потоку (покой/тяга/рекуп из 0x214059A3/A4); климат: чипы подогрева заднего/боковых
 * стёкол (0x13200504 ID_WINDOW_DEFROSTER_ON, зоны 0x1/0x2).
 * v43: по правке владельца 02.12 — ДРАЙВ 0x214058F8 значения 0=НОРМ 1=ЭКО 2=СПОРТ
 * (запись «OK», но значение не применяется — только чтение); ЭУР = 0x214058F7 (1/2/3).
 * Вёрстка по утверждённому макету: АВТО — один кузов CarView с оверлеями в долях сцены,
 * рейл — пиктограммы вкладок, график — легенда и полоса прокрутки вне канвы, «К ХВОСТУ».
 * v43.1: фиксы вёрстки (letterbox сцены 660:460, сетка графика до max, knob-scrollbar 1:1,
 * WiFi-иконка без клиппинга) + перенос ClusterLink 41.2 (SYNC-пульс, MEDIA USB/RADIO/
 * HEARTBEAT, responder на RESP_ACTION, remote cluster_media_usb/radio/heartbeat).
 * v43.2: контраст кузова/дверей/зеркал, крупнее пипсы/руль/подписи АВТО; LAYOUT-строка
 * с точными rect сцены в лог; диагностика отказа WiFi AP (apState + STA SSID).
 * v43.3: REAL RADIO — тюн через car_radio (switchBand/tuneChannel), как штатный BwCarSource;
 * radio-face приборки питается состоянием тюнера в MCU, а не HUD-пропами.
 * v43.4: переделка вёрстки по скриншотам 02.12 17:46: АВТО — сцена только кузов+пипсы+угол,
 * климат/режимы/руль в правой колонке с ограниченной шириной детей; CarView.onMeasure держит
 * 660:460, оверлеи якорятся к rect кузова; ГЛАВНАЯ — скорость 96sp с весом, климат компактнее
 * и по центру, кнопки поездок уже; график 10 мин, инверсия панорамирования, knob справа при pan=0.
 * v43.5: HUD ON/OFF — мастер-выключатель HUD-моста ID_HUD_SWITCH (RW, false): кандидат
 * «минимального выреза» локализации; HUD_SET_FACE для проверки реакции приборки.
 * v43.6: перехват клавиш отключаемый (ПЕРЕХВАТ: ВЫКЛ по умолчанию, prefs key_intercept):
 * регистрация car_input listener уводит медиа-клавиши от штатного обработчика звука.
 * v43.7: климат — пиктограммы 3x2 с цветом состояния (обе вкладки); режимы — 3 цвета по
 * варианту, ДРАЙВ серым (чтение); убраны подпись режимов и пустая плашка снизу; рейл —
 * 3 буквы + шестерёнка системных настроек вместо WiFi AP; график без «К хвосту»;
 * плашки статистики по центру с равными отступами 8dp; кузов крупнее + колёса.
 * v43.8 по референсам reff1/reff2: портретный кузов 460x660 (нос вверх, зеркала, швы,
 * руль с циан-указателем), климат-пиктограммы на носу, пипсы вне кузова, багажник снизу,
 * угол руля под колесом, зеркала+подпись в корме; справа режимы+руль без пустых плашек.
 */
public class MainActivity extends Activity implements MediaCenter.Host, BtLinkServer.Host {

    private static final long TICK_MS = 500;      // обновление UI + сэмпл поездки
    private static final long CSV_MS = 30000;     // фоновый ijoy_log.csv
    public static final String ACTION_CONTROL = "com.vinnineo.ijoydash.CONTROL";

    String appVersion = "unknown";
    private final CarProps car = new CarProps();
    final Handler handler = new Handler();
    private SharedPreferences prefs;
    private final SimpleDateFormat fmt = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US);
    private final SimpleDateFormat fmtTime = new SimpleDateFormat("HH:mm:ss", Locale.US);
    private final SimpleDateFormat fmtHm = new SimpleDateFormat("HH:mm", Locale.US);

    // ---- палитра v45_5: единый источник = colors.xml (значения грузятся в onCreate) ----
    int C_BG, C_PANEL, C_PANEL2, C_LINE, C_CYAN, C_MINT, C_AMBER, C_RED, C_TEXT, C_DIM, C_FAINT;
    private int[] modeColors;   // v43.7: 3 варианта = 3 цвета (инициализация после палитры)

    // ---- шапка ----
    private View dotCar, dotRemote, dotRec;
    private TextView tvClock;
    private String lastClockMin = "";

    // ---- вкладки ----
    // v45_1: МЕДИА вторая (после ГЛАВНОЙ), дальше АВТО/ПРИЛОЖЕНИЯ/НАСТРОЙКИ
    // v45_36: ТЕЛЕФОН третьей (после МЕДИА); АВТО/ПРИЛОЖЕНИЯ/НАСТРОЙКИ сдвинуты
    private static final int TAB_MAIN = 0, TAB_MEDIA = 1, TAB_PHONE = 2, TAB_CAR = 3, TAB_APPS = 4, TAB_DEBUG = 5;
    private final TextView[] tabTexts = new TextView[6];
    private final View[] tabs = new View[6];
    private final IconView[] tabIcons = new IconView[6];   // v43: пиктограммы вкладок (макет .tabbtn svg)
    private LinearLayout pageMain, pageMedia, pagePhone, pageCar, pageDebug, pageApps;
    private PhonePage phonePage;   // v45_36: вкладка ТЕЛЕФОН (книга + последние + dialpad)
    private MediaCenter media;   // v45_1: вкладка МЕДИА
    // v45_13: телефон-компаньон (BT SPP): время/батарея/уведомления/обложки
    private BtLinkServer btServer;
    // v45_35: наша звонилка — штатные HFP/PBAP/telecom, компаньон не участвует
    PhoneCenter phoneCenter;
    boolean ourDialer;
    Switch bOurDialer;
    private android.widget.LinearLayout phoneNotifList;     // панель на МЕДИА
    private android.widget.LinearLayout mainNotifList;      // v45_21: панель на ГЛАВНОЙ
    private TextView mainNotifLab, phoneNotifLab;           // v45_22: счётчик в заголовке панелей
    // v45_22: попап уведомления на месте скорости (время настраивается, 0 = выкл)
    private View notifPopup;
    private String notifPopupId;
    private ImageView notifPopupIcon;
    private TextView notifPopupApp, notifPopupTitle, notifPopupText;
    int notifPopupSec = 15;
    Button bNotifPopup;
    int settingsSection;
    // v45_22: статус телефона в шапке
    private View dotPhone;
    private TextView tvPhone;
    private final java.util.HashSet<Integer> shadeIds = new java.util.HashSet<>();
    private boolean activityResumed;   // v45_22: MODE из фона поднимает приложение
    private android.app.Dialog notifDialog;
    private LinearLayout notifDlgList;
    private TextView notifDlgTitle;
    private static class Notif { String app, title, text; android.graphics.Bitmap icon; }
    private final java.util.LinkedHashMap<String, Notif> notifs = new java.util.LinkedHashMap<>();
    private boolean phoneConnected;
    private String phoneName, phoneBatStr;
    private String phoneTrackKey;   // v45_24 (А5): ключ текущего трека телефона
    // v45_30: протокол совместимости — кто на том конце линка
    private String peerCompanionVer;
    private boolean peerHelloReceived;   // v45_31: legacy (без hello) = полный набор до v0.12
    private final java.util.HashSet<String> peerCaps = new java.util.HashSet<>();
    private int activeTab = TAB_MAIN;

    // ---- приложения (v44_6: мини-лаунчер, сетка строками) ----
    private LinearLayout appsRows;
    private TextView tvAppsCnt;
    private boolean appsLoaded;
    private final ArrayList<AppEntry> apps = new ArrayList<>();
    private static class AppEntry { String pkg; String label; Drawable icon; }

    // ---- главная ----
    private TextView tvSpeed, tvTempMain, tvFlow;
    private TextView speedLabel, speedUnit, speedClimateLabel;
    private ArrowView arrowMain;                // v43: стрелка потока (макет #flow)
    private final ClimIconView[] climM = new ClimIconView[7];   // v44_19: обогрев объединён (зеркала+заднее)
    private ChartPanel mainChart;
    private Button bDrive, bRegen, bEps;   // v42: bEps возвращён (ЭУР 0x214058F7 — рабочий)
    private FanBarView fanBarMain;
    private ChartView chartView;
    private TextView tvDur, tvMoving, tvAvg, tvAvgM, tvMax, tvDist;
    // v44_8: один writer-поток на сэмплы и finalize (очередь = drain перед close), без churn
    volatile boolean destroyed;                // v44_8: фоновые посты после onDestroy

    // ---- авто (v43: машина единым CarView, оверлеи в пропорциях сцены — как в макете) ----
    TextView tvClimTemp, tvKeyBig, tvKeySub;
    private FanBarView fanBarCar;
    private final ClimIconView[] climC = new ClimIconView[7];   // v44_19: обогрев объединён
    private SvgCarView carView;   // v44_22: рендер из векторного ассета v6
    private BtSettings btSettings;   // v46_8: диалог BT держит receiver+прокси — гасим в onDestroy
    private StateColumnView stateCol;   // v44_29: схема двери/окна/руль слева вместо легенды
    // v46_1: GPS ГУ — сухие данные на АВТО
    private GpsCenter gps;
    private TextView gpsStatus, gpsLat, gpsLon, gpsSpeed, gpsAlt, gpsAcc, gpsBear, gpsSats;
    Button bGpsSource;   // v46_2: селектор источника в настройках
    TextView tvSteerRawDbg, tvSteerCtrDbg;   // v44_29: raw/центр живут в ДЕБАГ
    // v44_23: оптимистичная индикация — попытка видна сразу, потом сверка с фактом (откат если не применилось)
    private static final long OPTIM_MS = 2000;
    private final java.util.HashMap<Integer, long[]> optimMode = new java.util.HashMap<>();  // prop -> {value, ts}
    private final java.util.HashMap<Integer, long[]> optimClim = new java.util.HashMap<>();  // idx -> {on/dir, ts}
    private final java.util.HashMap<Integer, Integer> lastMode = new java.util.HashMap<>();
    private final boolean[] lastClimOn = new boolean[7];
    private int lastDir = -1;
    private boolean lastHvacOn = false;
    // v44_25: событийные тики — один serial-исполнитель + флаг «повторить» + seq-порядок снапшотов
    private final java.util.concurrent.ExecutorService tickExec = java.util.concurrent.Executors.newSingleThreadExecutor();
    private final java.util.concurrent.atomic.AtomicBoolean tickPending = new java.util.concurrent.atomic.AtomicBoolean(false);
    private final java.util.concurrent.atomic.AtomicLong tickSeq = new java.util.concurrent.atomic.AtomicLong(0);
    private long appliedSeq = 0;   // только UI-поток

    // ---- дебаг ----
    Switch bSniff, bRec, bGuardModes;
    boolean applyingSwitchState;
    private volatile boolean remoteEnabled = false; // v46_8: volatile — читается из read-потока линка
    private boolean wifiApOn = false;      // v42: WiFi-точка (toggle в рейле)
    TextView tvLog, tvNet;

    Button bFilter;

    // ---- лог ----
    private static class LogLine { String text; int kind; LogLine(String t, int k){text=t;kind=k;} }
    final ArrayList<LogLine> lines = new ArrayList<>(); // свежие в начале
    private static final int MAX_LINES = 800;
    int logFilter = 0; // 0=все 1=только события 2=только сервис
    volatile boolean logDirty = false;
    private final HashMap<Integer, String> lastEvtVal = new HashMap<>();

    private long lastCsv = 0;
    private long recStartTs = 0;

    // ---- поездка (сэмплинг скорости 500 мс, интеграл пробега) ----
    private TripSession trip;   // v45_5: данные+сэмплинг+файл поездки вынесены в TripSession

    // ---- руль ----
    int steerCenter = 8000;
    private float steerCenterF = 8000f;
    private boolean steerDirty = false;
    private long lastSteerSave = 0;
    private int lastSteerRaw = 8000;
    private float lastSpeedKmh = -1;   // v46_2: CAN-скорость для сверки GPS
    private final Runnable calibRun = new Runnable() {
        @Override public void run() {
            steerCenter = lastSteerRaw;
            steerCenterF = lastSteerRaw;
            prefs.edit().putInt("steer_center", steerCenter).apply();
            tvSteerCtrDbg.setText(String.valueOf(steerCenter));
            log("РУЛЬ калибровка: центр = " + steerCenter + " (сохранён)");
        }
    };

    private final Runnable tickTask = new Runnable() {
        @Override public void run() {
            updateClock();
            if (steerDirty && SystemClock.elapsedRealtime() - lastSteerSave > 15000) {
                steerDirty = false;
                lastSteerSave = SystemClock.elapsedRealtime();
                prefs.edit().putInt("steer_center", steerCenter).apply();
            }
            if (logDirty && activeTab == TAB_DEBUG) { renderLog(); logDirty = false; }
            if (media != null) media.tick();   // v45_6: всегда (восстановление источника при старте)
            if (activeTab == TAB_CAR) renderGps();   // v46_1: возраст фикса GPS
            if (recording && bRec != null) {
                long s = (SystemClock.elapsedRealtime() - recStartTs) / 1000;
                bRec.setText(String.format(Locale.US, "Запись · %d:%02d", s / 60, s % 60));
            }
            handler.postDelayed(this, TICK_MS);
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        // v46_8: канал уведомлений телефона — один раз (раньше создавался на каждое уведомление)
        try {
            android.app.NotificationManager nm0 = (android.app.NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            android.app.NotificationChannel ch0 = new android.app.NotificationChannel(
                    PHONE_CH, "Уведомления телефона", android.app.NotificationManager.IMPORTANCE_DEFAULT);
            nm0.createNotificationChannel(ch0);
            notifChannelMade = true;
        } catch (Throwable ignored) {}
        // v45_39: палитра (дефолт colors.xml или активная тема). XML красится после inflation
        // (Theme.recolor), канва и программные страницы читают Palette/C_*. Обёртку Resources
        // убрали (v0.18-аудит): она роняла ГУ на старте.
        loadPalette();
        try {
            android.content.pm.PackageInfo pi = getPackageManager().getPackageInfo(getPackageName(), 0);
            appVersion = "v" + pi.versionCode + " · " + pi.versionName;
        } catch (Throwable ignored) {}
        prefs = getSharedPreferences("ijoydash", 0);
        keyIntercept = prefs.getBoolean("key_intercept", false);
        dispLaunch = prefs.getBoolean("disp_launch", false);
        climControl = prefs.getBoolean("climate_control", false);
        guardModes = prefs.getBoolean("guard_modes", true);
        wheelKeysEnabled = prefs.getBoolean("wheel_keys_enabled", false);
        fmamOurs = prefs.getBoolean("fmam_ours", true);   // v45_41 (п.6): FM/AM → наше радио
        notifPopupSec = prefs.getInt("notif_popup_sec", 15);   // v45_22: показ уведомления у скорости
        setStockMediaUi(!wheelKeysEnabled);   // v45_18: восстановить/применить состояние штатного UI
        steerCenter = prefs.getInt("steer_center", 8000);
        steerCenterF = steerCenter;
        phoneCenter = new PhoneCenter(this, this::log);
        phoneCenter.init(null);
        phonePage = new PhonePage(this);
        media = new MediaCenter(this, car, this::log, this);
        setContentView(buildUi());
        media.init();
        int tab = getIntent().getIntExtra("show_tab", TAB_MAIN);
        finishUi(tab >= TAB_MAIN && tab <= TAB_DEBUG ? tab : TAB_MAIN);
        applyPhoneIntent(getIntent());
        startService(new Intent(this, LinkService.class));
        btServer = LinkService.server(this);
        LinkService.uiHost = this;
        applyDialerPreference(null);
        try { requestPermissions(CAR_PERMS, 1); } catch (Throwable ignored) {}
        handler.post(tickTask);
        trip = new TripSession(this);   // v45_5: исполнитель trip-io внутри TripSession
        gps = new GpsCenter(this);   // v46_1/46_2: GPS ГУ + телефон, корреляция
        gps.setListener(() -> handler.post(this::renderGps));
        gps.setCarMotion(new GpsCenter.CarMotion() {
            @Override public float speedKmh() { return lastSpeedKmh; }
            @Override public float steerDeg() { return lastSteerRaw; }
        });
        gps.setSource(prefs.getInt("gps_source", GpsCenter.SRC_BOTH));
        gps.start();
        renderGps();
        startPollThread();
        // v38: авто-завершение поездок, оборванных выключением зажигания (штатный путь).
        // v45_25: итоги «ВСЕГО» переехали в Журнал поездок — здесь только recoverOrphans.
        new Thread(() -> {
            final int rec = TripStore.recoverOrphans(this);
            if (rec > 0) handler.post(() -> {
                if (!destroyed) {
                    log("ЖУРНАЛ: завершено выключением зажигания — " + rec + " поездк.");
                    phonePushJournalSoon();
                }
            });
        }, "trips-init").start();
        android.util.DisplayMetrics display = getResources().getDisplayMetrics();
        log("APP START " + appVersion + " · " + display.widthPixels + "×" + display.heightPixels
                + " d" + display.density + " · REMOTE ВЫКЛ · запись с Mac заблокирована");
        connectWithRetry();
        handleRemoteIntent(getIntent());
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        handleRemoteIntent(intent);
        int tabExtra = intent.getIntExtra("show_tab", -1);
        if (tabExtra >= 0) showTab(tabExtra);
        applyPhoneIntent(intent);
    }

    /** v45_36: номер из DIAL/CALL-интента (PhoneActivity-трамплин) → вкладка ТЕЛЕФОН. */
    private void applyPhoneIntent(Intent i) {
        if (i == null || phonePage == null) return;
        String n = i.getStringExtra("phone_number");
        if (n != null && !n.isEmpty()) phonePage.prefill(n);
    }

    // ================= UI: каркас =================

    private void loadPalette() {
        Palette.init(this);
        Palette p = Palette.get();
        C_BG = p.bg; C_PANEL = p.panel; C_PANEL2 = p.panel2;
        C_LINE = p.line; C_CYAN = p.cyan; C_MINT = p.mint;
        C_AMBER = p.amber; C_RED = p.red; C_TEXT = p.text;
        C_DIM = p.dim; C_FAINT = p.faint;
        modeColors = new int[]{C_CYAN, C_MINT, C_AMBER};
    }

    void reloadTheme() {
        int tab = activeTab;
        ChartView oldChart = chartView;
        boolean whole = mainChart.showsWholeTrip();
        boolean hasNav = navCard.getVisibility() == View.VISIBLE;
        CharSequence navHeading = navTitle.getText(), navBody = navText.getText();
        Drawable navPicture = navIcon.getDrawable();
        hideNotifPopup();
        loadPalette();
        setContentView(buildUi());
        media.refreshViews();
        finishUi(tab);
        if (hasNav) {
            navTitle.setText(navHeading);
            navText.setText(navBody);
            navIcon.setImageDrawable(navPicture);
            navIcon.setVisibility(navPicture == null ? View.GONE : View.VISIBLE);
            navCard.setVisibility(View.VISIBLE);
        }
        mainChart.showWhole(whole);
        updateTripUi();
        chartView.restoreViewport(oldChart);
        lastSpeedArt = null;
        updateMainMedia();
        renderGps();
        tickNow();
    }

    private void finishUi(int tab) {
        try { Theme.applyShadows(getWindow().getDecorView()); } catch (Throwable ignored) {}
        logDirty = true;
        if (appsLoaded) {
            tvAppsCnt.setText(apps.size() + " прил.");
            rebuildAppsRows();
        }
        showTab(tab);
        refreshPhoneStatus();
        renderNotifs();
        lastClockMin = "";
        updateClock();
        setDot(dotRemote, remoteEnabled ? C_MINT : C_FAINT, remoteEnabled);
        setDot(dotRec, recording ? C_RED : C_FAINT, recording);
    }

    private ViewGroup buildUi() {
        ViewGroup root = (ViewGroup) getLayoutInflater().inflate(R.layout.activity_main, null);
        Theme.recolor(root);
        int[] tTxt = {R.id.tab_text_0, R.id.tab_text_1, R.id.tab_text_2, R.id.tab_text_3, R.id.tab_text_4, R.id.tab_text_5};
        int[] tIco = {R.id.tab_icon_0, R.id.tab_icon_1, R.id.tab_icon_2, R.id.tab_icon_3, R.id.tab_icon_4, R.id.tab_icon_5};
        for (int i = 0; i < 6; i++) {
            final int idx = i;
            tabTexts[i] = (TextView) root.findViewById(tTxt[i]);
            tabIcons[i] = (IconView) root.findViewById(tIco[i]);
            View tab = (View) tabTexts[i].getParent();
            tabs[i] = tab;
            tab.setBackground(DashUi.selectable(this, false));
            tab.setContentDescription(tabTexts[i].getText());
            tab.setOnClickListener(v -> showTab(idx));
        }
        tvClock = (TextView) root.findViewById(R.id.tv_clock);
        dotCar = root.findViewById(R.id.dot_car);
        dotRemote = root.findViewById(R.id.dot_remote);
        dotRec = root.findViewById(R.id.dot_rec);
        dotPhone = root.findViewById(R.id.dot_phone);
        tvPhone = root.findViewById(R.id.tv_phone);
        setDot(dotPhone, C_FAINT, false);

        FrameLayout pages = (FrameLayout) root.findViewById(R.id.pages);
        pageMain = (LinearLayout) getLayoutInflater().inflate(R.layout.page_main, pages, false);
        Theme.recolor(pageMain);
        wireMain(pageMain);
        pages.addView(pageMain);
        pageMedia = (LinearLayout) getLayoutInflater().inflate(R.layout.page_media, pages, false);
        Theme.recolor(pageMedia);
        media.attach(pageMedia);
        media.setMainLike((android.widget.ImageView) pageMain.findViewById(R.id.media_main_like));   // v45_41 (п.3)
        wireMediaControls(pageMedia);
        wirePhoneCard(pageMedia);
        pages.addView(pageMedia);
        // v45_36: вкладка ТЕЛЕФОН (dialpad + книга + последние)
        pagePhone = phonePage.build();
        pages.addView(pagePhone);
        pageCar = (LinearLayout) getLayoutInflater().inflate(R.layout.page_car, pages, false);
        Theme.recolor(pageCar);
        wireCar(pageCar);
        pages.addView(pageCar);
        pageDebug = DebugPage.build(this);   // v45_5: построение вынесено в DebugPage
        pages.addView(pageDebug);
        pageApps = (LinearLayout) getLayoutInflater().inflate(R.layout.page_apps, pages, false);
        Theme.recolor(pageApps);
        wireApps(pageApps);
        pages.addView(pageApps);
        return root;
    }

    private void wireMain(View p) {
        tvSpeed = (TextView) p.findViewById(R.id.tv_speed);
        speedLabel = p.findViewById(R.id.speed_label);
        speedUnit = p.findViewById(R.id.speed_unit);
        speedClimateLabel = p.findViewById(R.id.speed_climate_label);
        tvFlow = (TextView) p.findViewById(R.id.tv_flow);
        arrowMain = (ArrowView) p.findViewById(R.id.arrow_main);
        tvTempMain = (TextView) p.findViewById(R.id.tv_temp_main);
        fanBarMain = (FanBarView) p.findViewById(R.id.fan_bar_main);
        mediaMainIcon = (IconView) p.findViewById(R.id.media_main_icon);
        mediaMainInfo = (TextView) p.findViewById(R.id.media_main_info);
        mediaMainArt = (android.widget.ImageView) p.findViewById(R.id.media_main_art);
        navCard = p.findViewById(R.id.nav_card);
        navIcon = (android.widget.ImageView) p.findViewById(R.id.nav_icon);
        navTitle = (TextView) p.findViewById(R.id.nav_title);
        navText = (TextView) p.findViewById(R.id.nav_text);
        mainNotifList = (android.widget.LinearLayout) p.findViewById(R.id.main_notif_list);
        mainNotifLab = (TextView) p.findViewById(R.id.main_notif_lab);
        p.findViewById(R.id.main_notif_card).setOnClickListener(v -> openNotifManager());
        notifPopup = p.findViewById(R.id.notif_popup);
        notifPopupIcon = (ImageView) p.findViewById(R.id.notif_popup_icon);
        notifPopupApp = (TextView) p.findViewById(R.id.notif_popup_app);
        notifPopupTitle = (TextView) p.findViewById(R.id.notif_popup_title);
        notifPopupText = (TextView) p.findViewById(R.id.notif_popup_text);
        notifPopup.setOnClickListener(v -> { hideNotifPopup(); openNotifManager(); });
        renderNotifs();
        int[] cm = {R.id.clim_m_0, R.id.clim_m_1, R.id.clim_m_2, R.id.clim_m_3, R.id.clim_m_4, R.id.clim_m_5, R.id.clim_m_6};
        for (int i = 0; i < 7; i++) climM[i] = (ClimIconView) p.findViewById(cm[i]);
        for (int i = 0; i < 7; i++) if (CLIM_KEY[i] < 0) climM[i].setReadOnly(true);   // v44_29: RO-пунктир (РТС)
        mainChart = p.findViewById(R.id.main_chart);
        chartView = mainChart.chart();
        tvDur = (TextView) p.findViewById(R.id.tv_dur);
        tvMoving = (TextView) p.findViewById(R.id.tv_moving);
        tvAvg = (TextView) p.findViewById(R.id.tv_avg);
        tvAvgM = (TextView) p.findViewById(R.id.tv_avg_m);
        tvMax = (TextView) p.findViewById(R.id.tv_max);
        tvDist = (TextView) p.findViewById(R.id.tv_dist);
        // v45_26 (п.2): кнопки убраны — тап по плашке поездки = журнал, долгий тап = новая
        View tripCard = p.findViewById(R.id.trip_card);
        tripCard.setOnClickListener(v -> startActivity(new Intent(this, TripListActivity.class)));
        tripCard.setOnLongClickListener(v -> {
            trip.newTrip("ok");
            Toast.makeText(this, "Новая поездка начата", Toast.LENGTH_SHORT).show();
            return true;
        });
        // v45_26 (п.14): тап по медиа-плашке = вкладка МЕДИА
        p.findViewById(R.id.media_main_card).setOnClickListener(v -> showTab(TAB_MEDIA));
        // v45_26 (п.1): иконка источника тоньше
        mediaMainIcon.setStrokeScale(0.65f);
        // v45_33: обложка фоном всего левого блока; скругление по контуру карточки
        View leftCard = p.findViewById(R.id.left_card);
        leftCard.setClipToOutline(true);
        speedArtBg = (android.widget.ImageView) p.findViewById(R.id.speed_art_bg);
        speedScrim = p.findViewById(R.id.speed_scrim);
    }

    // ================= мини-лаунчер (v44_5) =================

    private void wireApps(View p) {
        appsRows = (LinearLayout) p.findViewById(R.id.apps_rows);
        tvAppsCnt = (TextView) p.findViewById(R.id.tv_apps_cnt);
        p.findViewById(R.id.b_apps_refresh).setOnClickListener(v -> loadApps(true));
    }

    /** v44_6: детерминированная сетка — строки по 8 ячеек (weight), неполная строка
     *  добивается пустыми слотами ради выравнивания; клик по ячейке = запуск. */
    private void rebuildAppsRows() {
        appsRows.removeAllViews();
        for (int i = 0; i < apps.size(); i += 8) {
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            rlp.bottomMargin = dp(10);
            row.setLayoutParams(rlp);
            for (int j = 0; j < 8; j++) {
                int idx = i + j;
                LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                        0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
                clp.setMargins(dp(3), 0, dp(3), 0);
                if (idx < apps.size()) {
                    final AppEntry e = apps.get(idx);
                    View cell = getLayoutInflater().inflate(R.layout.item_app, row, false);
                    cell.setForeground(getDrawable(R.drawable.press_overlay));   // v45_29: отклик нажатия
                    ((ImageView) cell.findViewById(R.id.app_icon)).setImageDrawable(e.icon);
                    ((TextView) cell.findViewById(R.id.app_label)).setText(e.label);
                    cell.setOnClickListener(v -> launchApp(e));
                    row.addView(cell, clp);
                } else {
                    row.addView(new View(this), clp);
                }
            }
            appsRows.addView(row);
        }
        handler.post(() -> log("ЛАУНЧЕР: сетка " + appsRows.getWidth() + "x" + appsRows.getHeight()
                + " · ячеек " + apps.size() + " · строк " + appsRows.getChildCount()));
    }

    /** Список запускаемых (MAIN+LAUNCHER), дедуп по пакету, сортировка по имени;
     *  запрос и loadIcon — в фоне, кэш = список apps, дефолт-иконка при ошибке. */
    private void loadApps(boolean force) {
        if (appsLoaded && !force) return;
        tvAppsCnt.setText("загрузка…");
        new Thread(() -> {
            final PackageManager pm = getPackageManager();
            Intent q = new Intent(Intent.ACTION_MAIN);
            q.addCategory(Intent.CATEGORY_LAUNCHER);
            final ArrayList<AppEntry> list = new ArrayList<>();
            HashMap<String, Boolean> seen = new HashMap<>();
            for (ResolveInfo ri : pm.queryIntentActivities(q, 0)) {
                String pkg = ri.activityInfo.packageName;
                if (seen.containsKey(pkg)) continue;
                seen.put(pkg, true);
                AppEntry e = new AppEntry();
                e.pkg = pkg;
                CharSequence l = ri.loadLabel(pm);
                e.label = l != null ? l.toString() : pkg;
                try { e.icon = ri.loadIcon(pm); } catch (Throwable ignored) {}
                if (e.icon == null) e.icon = pm.getDefaultActivityIcon();
                list.add(e);
            }
            Collections.sort(list, (a, b) -> a.label.compareToIgnoreCase(b.label));
            handler.post(() -> {
                if (destroyed) return;
                apps.clear();
                apps.addAll(list);
                appsLoaded = true;
                rebuildAppsRows();
                tvAppsCnt.setText(apps.size() + " ПРИЛОЖЕНИЙ");
            });
        }, "apps-load").start();
    }

    private void launchApp(AppEntry e) {
        Intent i = getPackageManager().getLaunchIntentForPackage(e.pkg);
        if (i == null) {
            Toast.makeText(this, e.label + ": нет интента запуска", Toast.LENGTH_SHORT).show();
            return;
        }
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        try {
            startActivity(i);
            log("ЛАУНЧЕР: запуск " + e.pkg);
        } catch (Throwable t) {
            Toast.makeText(this, e.label + ": не запускается", Toast.LENGTH_SHORT).show();
            log("ЛАУНЧЕР: отказ " + e.pkg + " — " + t.getClass().getSimpleName());
        }
    }


    /** v46_1/46_2: сухие данные GPS на карточке АВТО (без карт) + источник/корреляция. */
    private void renderGps() {
        if (gps == null || gpsStatus == null) return;
        gps.fuse();
        GpsCenter.Channel h = gps.hu(), p = gps.phone();
        if (!gps.hasFix()) {
            gpsStatus.setText("GPS · " + gps.status());
            gpsStatus.setTextColor(C_FAINT);
            gpsLat.setText("широта —"); gpsLon.setText("долгота —");
            gpsSpeed.setText("скорость —"); gpsAlt.setText("высота —");
            gpsAcc.setText("точность —"); gpsBear.setText("курс —");
        } else {
            gpsStatus.setText("GPS · " + gps.sourceLabel());
            gpsStatus.setTextColor(gps.status().contains("аномалия") || gps.status().contains("расхождение")
                    || gps.status().contains("(слаб)") ? C_AMBER : C_MINT);
            gpsLat.setText(String.format(Locale.US, "широта %.5f", gps.lat()));
            gpsLon.setText(String.format(Locale.US, "долгота %.5f", gps.lon()));
            gpsSpeed.setText(String.format(Locale.US, "скорость %.0f км/ч", gps.speedKmh()));
            gpsAlt.setText(String.format(Locale.US, "высота %.0f м", gps.altitude()));
            gpsAcc.setText(String.format(Locale.US, "точность ±%.0f м", gps.accuracy()));
            gpsBear.setText(String.format(Locale.US, "курс %.0f°", gps.bearing()));
        }
        gpsSats.setText("ГУ " + (h.hasFix ? h.sats + "/" + h.satsTotal + " ±" + (int) h.acc + "м " + h.ageSec + "с" : "—")
                + " · ТЕЛ " + (p.hasFix ? p.sats + "/" + p.satsTotal + " ±" + (int) p.acc + "м " + p.ageSec + "с" : "—"));
    }

    private void wireCar(View p) {
        carView = (SvgCarView) p.findViewById(R.id.car_view);
        stateCol = (StateColumnView) p.findViewById(R.id.state_col);
        // долгий тап по машине = автокалибровка центра руля (как было на сцене)
        carView.setOnTouchListener((v, ev) -> {
            switch (ev.getAction()) {
                case MotionEvent.ACTION_DOWN:
                    handler.postDelayed(calibRun, 600);
                    return true;
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                    handler.removeCallbacks(calibRun);
                    return true;
            }
            return false;
        });
        tvClimTemp = (TextView) p.findViewById(R.id.tv_clim_temp);
        fanBarCar = (FanBarView) p.findViewById(R.id.fan_bar_car);
        gpsStatus = (TextView) p.findViewById(R.id.gps_status);
        gpsLat = (TextView) p.findViewById(R.id.gps_lat);
        gpsLon = (TextView) p.findViewById(R.id.gps_lon);
        gpsSpeed = (TextView) p.findViewById(R.id.gps_speed);
        gpsAlt = (TextView) p.findViewById(R.id.gps_alt);
        gpsAcc = (TextView) p.findViewById(R.id.gps_acc);
        gpsBear = (TextView) p.findViewById(R.id.gps_bear);
        gpsSats = (TextView) p.findViewById(R.id.gps_sats);
        int[] cc = {R.id.clim_c_0, R.id.clim_c_1, R.id.clim_c_2, R.id.clim_c_3, R.id.clim_c_4, R.id.clim_c_5, R.id.clim_c_6};
        for (int i = 0; i < 7; i++) climC[i] = (ClimIconView) p.findViewById(cc[i]);
        for (int i = 0; i < 7; i++) if (CLIM_KEY[i] < 0) climC[i].setReadOnly(true);   // v44_29: RO-пунктир (РТС)
        bEps = (Button) p.findViewById(R.id.b_eps);
        bDrive = (Button) p.findViewById(R.id.b_drive);
        bRegen = (Button) p.findViewById(R.id.b_regen);
        bEps.setOnClickListener(v -> cycleMode(P_EPS, EPS_NAMES, 1));
        // v44_28: ДРАЙВ — только чтение (поле подтвердило: запись не применяется), тапа нет
        bRegen.setOnClickListener(v -> cycleMode(P_REGEN, REGEN_NAMES, 0));
        for (int i = 0; i < 7; i++) {
            final int idx = i;
            ((View) climC[i].getParent()).setOnClickListener(v -> onClimateTap(idx));
        }
        p.findViewById(R.id.b_temp_plus).setOnClickListener(v -> tempAdjust(1));
        p.findViewById(R.id.b_temp_minus).setOnClickListener(v -> tempAdjust(-1));
        p.findViewById(R.id.b_fan_plus).setOnClickListener(v -> fanAdjust(1));
        p.findViewById(R.id.b_fan_minus).setOnClickListener(v -> fanAdjust(-1));
        handler.post(() -> log("LAYOUT carView=" + carView.getWidth() + "x" + carView.getHeight()));
    }

    private void setDot(View dot, int color, boolean glow) {
        GradientDrawable gd = new GradientDrawable();
        gd.setShape(GradientDrawable.OVAL);
        gd.setColor(color);
        dot.setBackgroundDrawable(gd);
    }
    private void showTab(int idx) {
        activeTab = idx;
        pageMain.setVisibility(idx == TAB_MAIN ? View.VISIBLE : View.GONE);
        pageMedia.setVisibility(idx == TAB_MEDIA ? View.VISIBLE : View.GONE);
        pagePhone.setVisibility(idx == TAB_PHONE ? View.VISIBLE : View.GONE);
        pageCar.setVisibility(idx == TAB_CAR ? View.VISIBLE : View.GONE);
        pageDebug.setVisibility(idx == TAB_DEBUG ? View.VISIBLE : View.GONE);
        pageApps.setVisibility(idx == TAB_APPS ? View.VISIBLE : View.GONE);
        for (int i = 0; i < 6; i++) {
            tabTexts[i].setTextColor(i == idx ? C_CYAN : C_DIM);
            tabs[i].setSelected(i == idx);
            tabIcons[i].setActive(i == idx, C_CYAN);   // v43: пиктограмма активной вкладки горит
        }
        if (idx == TAB_DEBUG && logDirty) { renderLog(); logDirty = false; }
        if (idx == TAB_APPS) loadApps(false);
        if (idx == TAB_PHONE && phonePage != null) phonePage.onTabShown();   // v45_36: книга/последние
        // v45_4: уход с МЕДИА снимает подписку USB-браузера; возврат — переоценка + переподключение
        if (media != null) {
            if (idx == TAB_MEDIA) { media.onTabShown(); media.tick(); }
            else media.onTabHidden();
        }
    }
    /** v45_27: полоса шапки модалки со скруглённым верхом по контуру окна. */
    private GradientDrawable topBarBg() {
        GradientDrawable gd = new GradientDrawable();
        gd.setColor(C_PANEL2);
        float r = dp(12);
        gd.setCornerRadii(new float[]{r, r, r, r, 0, 0, 0, 0});
        return gd;
    }

    private GradientDrawable roundRect(int fill, int stroke, int radiusPx) {
        GradientDrawable gd = new GradientDrawable();
        gd.setColor(fill);
        gd.setCornerRadius(radiusPx);
        if (stroke != 0) gd.setStroke(1, stroke);
        return gd;
    }
    LinearLayout mkCard() {
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setBackground(DashUi.surface(this, C_PANEL, C_LINE, 12));
        c.setPadding(dp(12), dp(10), dp(12), dp(10));
        return c;
    }
    TextView lab(String text) {
        TextView t = DashUi.text(this, text, 14, C_TEXT, true);
        t.setPadding(0, 0, 0, dp(4));
        return t;
    }
    Button mkBtn(String text) {
        Button b = new Button(this);
        b.setText(text);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        b.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        b.setLetterSpacing(0);
        b.setTextColor(C_TEXT);
        b.setAllCaps(false);
        b.setMinHeight(0); b.setMinimumHeight(0);
        b.setPadding(dp(6), dp(8), dp(6), dp(8));
        b.setBackgroundDrawable(btnBg());
        b.setBackgroundTintList(null);   // v46_3: Material-tint делал кнопки непрозрачными/серыми
        return b;
    }
    private StateListDrawable btnBg() {
        StateListDrawable s = new StateListDrawable();
        s.addState(new int[]{android.R.attr.state_pressed},  roundRect(C_LINE, C_CYAN, dp(6)));
        s.addState(new int[]{-android.R.attr.state_enabled}, roundRect(C_PANEL,    C_LINE, dp(6)));
        s.addState(new int[]{},                              roundRect(C_PANEL2,  C_LINE, dp(6)));
        return s;
    }
    void btnState(Button b, boolean active, int activeColor) {
        b.setBackgroundDrawable(roundRect(C_PANEL2, active ? activeColor : C_LINE, dp(6)));
        b.setTextColor(active ? activeColor : C_TEXT);
    }

    void showSwitchState(Switch control, boolean enabled) {
        if (control == null) return;
        applyingSwitchState = true;
        try { control.setChecked(enabled); }
        finally { applyingSwitchState = false; }
    }
    LinearLayout.LayoutParams lpW(float weight) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, weight);
        return p;
    }
    LinearLayout.LayoutParams lpM(int w, int h, float weight) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(w, h, weight);
        p.setMargins(dp(3), dp(3), dp(3), dp(3));
        return p;
    }
    /** v46_5 (п.3): параметр для кнопки в ВЕРТИКАЛЬНОЙ колонке — width=MATCH_PARENT.
     *  lpM(0,…,0) в вертикали давал ширину 0 → кнопка невидима (модалки пустые). */
    LinearLayout.LayoutParams lpV(int h) {
        return lpM(ViewGroup.LayoutParams.MATCH_PARENT, h, 0);
    }
    int dp(int v) { return (int) (v * getResources().getDisplayMetrics().density + 0.5f); }
    private float dpf(float v) { return v * getResources().getDisplayMetrics().density; }



    // ================= UI: ДЕБАГ =================

    LinearLayout.LayoutParams lpCard() {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        p.setMargins(0, 0, 0, dp(10));
        return p;
    }

    // ================= кастомные view =================

    /** Сегменты вентилятора 0..8. */


    /**
     * v43: цельная машина (макет v42 #car-svg, viewBox 660×460):
     * лобовое/заднее трапецией, зеркала по бортам (горят при подогреве),
     * линии дверей, руль в центре (угол = raw-центр). Руль — ЧАСТЬ кузова и всегда меньше него.
     * v43.1: сцена letterbox 660:460 (CarStageLayout) — масштаб равномерный, без анаморфоза.
     */


    /**
     * v43: сцена машины с оверлеями в долях ширины/высоты (макет .ov: top 16%/52%/94%,
     * пипсы по углам). Дети с Flp(fx,fy) центрируются в (fx·W, fy·H).
     */


    /**
     * v43: пиктограммы рейла (макет .tabbtn svg) — приборка/машина/список/wifi, 24×24.
     * setActive красит цианом (вкладка) или мятным (AP вкл).
     */


    /** v43.7: пиктограмма климата вместо текстовых чипов; цвет = состояние (циан = вкл). */


    /**
     * v43: пиктограмма обогрева зеркал — зеркало с волнами тепла. Стоит в блоке климата
     * ГЛАВНОЙ и в чипе «ЗАДНЕЕ+ЗЕРКАЛА» на АВТО (в машине подогрев заднего стекла
     * и зеркал — одна кнопка).
     */


    /** v43: стрелка потока под скоростью (макет #flow): вверх — тяга, вниз — рекуперация. */


    /**
     * v43: полоса прокрутки графика (макет #scrl) — трек + knob под графиком:
     * тянуть пальцем или тапнуть — окно переезжает в точку пальца. Прокрутка больше
     * не «спрятана» в канве графика (v42: палец по графику работал криво, knob не видно).
     */


    // ================= тик: часы + данные =================

    private void updateClock() {
        String s = fmtHm.format(new Date(DashClock.calendarNow()));
        if (!s.equals(lastClockMin)) { lastClockMin = s; tvClock.setText(s); }
    }

    // известные свойства дашборда
    private static final int P_SPEED     = 0x11600207; // float км/ч
    private static final int P_ODO       = 0x11600204; // float (MCU не шлёт)
    private static final int P_RANGE     = 0x11600308; // float метры
    private static final int P_STEER     = 0x21405841; // s16, центр ~7763, 0,1°/ед
    private static final int P_KEY       = 0x21410160; // кнопки руля [src,?,key] — только события HAL; живой канал = CarInputManager
    private static final int P_FAN       = 0x15400500; // вентилятор 0..8
    private static final int P_TEMPSET   = 0x15600503; // уставка, raw/2 °C
    private static final int P_AC        = 0x15200505;
    private static final int P_AUTO      = 0x1520050A;
    private static final int P_RECIRC    = 0x15200508;
    private static final int P_FRONT     = 0x13200504; // обдув лобового
    // v44_6: PTC-печка; vendor-имя пропа MAX_AC_ON, но по логам 04.12 зона 0x75 = электропечка
    private static final int P_PTC       = 0x15200506;
    private static final int PTC_AREA    = 0x75;
    // v44_7: обдув; цикл 0..3 по снифу 04.12 20:52; имена — гипотеза, сверка в поле
    private static final int P_DIR       = 0x15400501;
    private static final int DIR_AREA    = 0x5;
    private static final String[] DIR_NAMES = {"лицо", "лицо+ноги", "ноги", "ноги+лобовое", "лобовое"};
    private static final int P_DOOR      = 0x16400B00; // открытие дверей int по area: 0x1/0x4/0x10/0x40 + багажник 0x20000000
    private static final int P_LOCKS     = 0x16200B02; // ЦЗ: @0x1 = блокировка двери водителя (НЕ капот — капота в HAL нет)
    private static final int P_WINPOS    = 0x13400BC0; // позиции стёкол 0..4 по зонам, RW ON_CHANGE
    // режимы и энергия — карта MyCar.apk (mycar-props.md); v41: сверено сниффом 01.12 17:04
    private static final int P_REGEN     = 0x21405916; // рекуперация R/W: 0=Низкий 1=Средний 2=Высокий (живой)
    // v42: ЭУР возвращён — 0x214058F7 это ЭУР (усилитель руля), РАБОТАЕТ: 1=Стандарт 2=Комфорт 3=Спорт.
    // В v41 я ошибочно переинтерпретировал его как «режим езды» (кнопку назвал ДРАЙВ) — из-за этого
    // «ДРАЙВ ничего не менял»: запись шла в ЭУР, менялся руль, не езда. Теперь ЭУР — отдельная кнопка.
    // v44_21: ЭУР/ДРАЙВ штатно пишутся через CarVehicleSettingManager ("vehicle_setting"),
    // а не generic property — потому наш setInt «OK, но не применяется» (лог 01.12 17:30).
    // MyCar.PreferViewModel.setESPMode/setDriveMode → vehicle_setting.setIntProperty(prop,0,val).
    private static final int P_EPS       = 0x214058F7; // ЭУР: 1=Стандарт 2=Комфорт 3=Спорт (vehicle_setting)
    private static final int P_DRIVE     = 0x214058F8; // режим езды: 0=НОРМ 1=ЭКО 2=СПОРТ (vehicle_setting)
    private static final int P_ENG_TRAC  = 0x214059A3; // поток: 1 = тяга/разряд (放电)
    private static final int P_ENG_GEN   = 0x214059A4; // поток: 1 = рекуперация/заряд (充电)
    // v41: подогревы стёкол — ID_WINDOW_DEFROSTER_ON, Boolean по зонам (заднее/боковые)
    private static final int P_DEFROST   = 0x13200504;
    private static final int DEF_AREA_SIDE = 0x2;  // зона «боковые/зеркала»
    // v44_11: кнопка «выключить климат»; при off глиф обдува и «лобовое» не горят
    private static final int P_HVAC_POWER = 0x15200510;
    private static final int POWER_AREA   = 0x5;
    // v43: имена режимов. ЭУР — base 1 (значения 1/2/3). ДРАЙВ 0x214058F8 — base 0:
    // 0=НОРМ 1=ЭКО 2=СПОРТ — сверено владельцем 02.12 (в v42 считал base 1, из-за чего
    // спорт подписывался «НОРМ», а нормал выходил сырым «0»)
    private static final String[] EPS_NAMES   = {"Стандарт", "Комфорт", "Спорт"}; // ЭУР 0x214058F7, значения 1/2/3
    private static final String[] DRIVE_NAMES = {"Норм", "Эко", "Спорт"};          // 0x214058F8, значения 0/1/2
    private static final String[] REGEN_NAMES = {"Низк", "Сред", "Выс"};
    private static final int[] DOOR_AREAS = {0x1, 0x4, 0x10, 0x40}; // FL FR RL RR
    private static final int HATCH_AREA  = 0x20000000; // багажник = зона P_DOOR (подтверждено snap-дампом)
    private static final int[] WIN_AREAS = {0x10, 0x40, 0x100, 0x400}; // стёкла FL FR RL RR

    /** Снапшот значений плиток: заполняется в потоке tiles-poll, применяется на UI. */
    static class Tiles {
        boolean connected;
        Float speed;
        Object fan, tset, ac, auto, recirc, front, steer, hatch;
        Object regen, drive, eps, engT, engG;
        Object defrSide;                 // v44_10: электрообогрев зеркал+заднего (0x13200504 @2); @1 не индикация
        Object ptc;                       // v44_6: электропечка РТС (0x15200506 @ зона 0x75)
        Object dir;                       // v44_7: обдув (0x15400501 @ зона 0x5, 0..4)
        Object power;                     // v44_11: климат включён (0x15200510 @ зона 0x5)
        Integer respAction, curFace;   // v37: рукопожатие приборки (0x21403140/3141)
        Float socWh, rangeM;           // v38: сэмплы поездки (SOC Вт·ч, запас метры)
        final int[] doors = new int[5];   // FL FR RL RR + багажник (t.doors[4]); int[4] = AIOOBE-краш при подключённом Car API
        final int[] win = {-1, -1, -1, -1};
    }

    private Thread pollThread;

    /** Фоновый опрос Car API: все binder-вызовы и CSV — вне UI-потока. */
    private void startPollThread() {
        pollThread = new Thread(() -> {
            while (!Thread.currentThread().isInterrupted()) {
                long t0 = SystemClock.elapsedRealtime();
                final Tiles t = new Tiles();
                final long seq = tickSeq.incrementAndGet();   // v44_25: общий порядок с событийными тиками
                try {
                    t.connected = car.isConnected();
                    if (t.connected) collectTiles(t);
                } catch (Throwable ignored) {}
                postSnapshot(t, seq);
                long dt = SystemClock.elapsedRealtime() - t0;
                try { Thread.sleep(dt >= TICK_MS ? 100 : TICK_MS - dt); }
                catch (InterruptedException e) { return; }
            }
        }, "tiles-poll");
        pollThread.setDaemon(true);
        pollThread.start();
    }

    /** Только чтения Car API + файловый CSV. Выполняется в потоке tiles-poll. */
    private void collectTiles(Tiles t) {
        t.speed   = car.getFloat(P_SPEED);
        t.fan     = car.getRaw(P_FAN);
        t.tset    = car.getRaw(P_TEMPSET);
        t.ac      = car.getRaw(P_AC);
        t.auto    = car.getRaw(P_AUTO);
        t.recirc  = car.getRaw(P_RECIRC);
        t.front   = car.getRaw(P_FRONT);
        t.ptc     = car.getRaw(P_PTC, PTC_AREA);
        t.dir     = car.getRaw(P_DIR, DIR_AREA);
        t.power   = car.getRaw(P_HVAC_POWER, POWER_AREA);
        t.steer   = car.getRaw(P_STEER);
        for (int i = 0; i < DOOR_AREAS.length; i++) t.doors[i] = doorState(P_DOOR, DOOR_AREAS[i]);
        t.doors[4] = doorState(P_DOOR, 0x20000000);   // багажник
        t.hatch   = car.getRaw(P_DOOR, HATCH_AREA);
        // кнопки — НЕ здесь: 0x21410160 вне конфига подписок, живой канал = CarInputManager
        for (int i = 0; i < WIN_AREAS.length; i++) {
            Object w = car.getRaw(P_WINPOS, WIN_AREAS[i]);
            t.win[i] = w instanceof Number ? ((Number) w).intValue() : -1;
        }
        // v41: состояния режимов — из кэша подписки (getProperty протухает), fallback — getProperty
        t.regen     = stateOf(P_REGEN);
        t.drive     = stateOf(P_DRIVE);
        t.eps       = stateOf(P_EPS);   // v42: ЭУР (0x214058F7)
        t.defrSide  = zoneState(P_DEFROST, DEF_AREA_SIDE);
        t.engT    = car.getRaw(P_ENG_TRAC);
        t.engG    = car.getRaw(P_ENG_GEN);
        // v40: EV_BATTERY_LEVEL и RANGE на этом ГУ мёртвые — отдают всегда 0.0 (подтверждено
        // логами 30.11–01.12: нули во всех дампах). Ноль — не «пустая батарея», а битый
        // проп: не пишем его как данные, пустое поле = «нет данных».
        t.socWh   = nz(car.getFloat(CarProps.EV_BATTERY_LEVEL));   // v38: сэмплы поездки
        t.rangeM  = nz(car.getFloat(P_RANGE));

        // v37: рукопожатие приборки — RESP_ACTION/CURRENT_FACE (R- ON_CHANGE, читаются напрямую)
        try {
            Object ra = car.getRaw(0x21403140);
            t.respAction = ra instanceof Number ? ((Number) ra).intValue() : null;
            Object cf = car.getRaw(0x21403141);
            t.curFace = cf instanceof Number ? ((Number) cf).intValue() : null;
        } catch (Throwable ignored) {}

        // CSV раз в 30с (совместимость с ijoy_log.csv); интервал на монотонных часах
        long now = SystemClock.elapsedRealtime();
        if (now - lastCsv > CSV_MS) {
            lastCsv = now;
            // v40: строку пишем всегда (скорость/время — живые данные), а мёртвые EV-пропы
            // не мусорят нулями: soc/range/odo/charge пустые = «нет данных»
            writeCsv(nz(car.getFloat(CarProps.EV_BATTERY_LEVEL)), nz(car.getFloat(P_RANGE)),
                    nz(car.getFloat(P_ODO)), t.speed,
                    nz(car.getFloat(CarProps.EV_BATTERY_INSTANTANEOUS_CHARGE_RATE)),
                    car.getBool(CarProps.EV_CHARGE_PORT_CONNECTED));
        }
    }

    /** Только UI. Выполняется на главном потоке (handler.post из tiles-poll). */
    private void applyTiles(Tiles t) {
        if (!t.connected) {
            // v44_25: без связи оптимизм не держим (иконка не горит ложно до реконнекта)
            optimMode.clear();
            optimClim.clear();
            // v44_26: гасим и ВИЗУАЛ оптимизма (иконки/кнопки не висят как поставил тап)
            for (int i = 0; i < 6; i++) { climM[i].setOn(false); climC[i].setOn(false); }
            climM[6].setOn(false); climC[6].setOn(false);
            climM[6].setDir(-1); climC[6].setDir(-1);
            setModeBtn(bEps, "ЭУР", null, EPS_NAMES, 1);
            setModeBtn(bDrive, "Драйв", null, DRIVE_NAMES, 0);
            setModeBtn(bRegen, "Рекуперация", null, REGEN_NAMES, 0);
            stateCol.clear();   // v44_29: без связи схема = «нет данных»
            setDot(dotCar, C_FAINT, false);
            return;
        }
        setDot(dotCar, C_MINT, true);

        // скорость + поездка
        tvSpeed.setText(t.speed != null ? String.format(Locale.US, "%.0f", t.speed) : "—");
        lastSpeedKmh = t.speed != null ? t.speed : -1;   // v46_2
        if (t.speed != null) trip.feedTrip(t);
        updateTripUi();

        // климат
        int fanLvl = t.fan instanceof Number ? ((Number) t.fan).intValue() : -1;
        fanBarMain.setLevel(fanLvl);
        fanBarCar.setLevel(fanLvl);
        String tempS = "—";
        if (t.tset instanceof Number) tempS = String.format(Locale.US, "%.1f°", ((Number) t.tset).doubleValue() / 2.0).replace('.', ',');
        tvTempMain.setText(tempS);
        tvClimTemp.setText(tempS);
        // v43.12: единая схема индикации на ОБЕИХ вкладках; v44_23: состояния в массив + оптимизм
        boolean hvacOn = boolState(t.power) == 1;   // v44_11: гейт выключенного климата
        lastHvacOn = hvacOn;   // v44_25: для гейта оптимизма на тапе
        int dirV = t.dir instanceof Number ? ((Number) t.dir).intValue() : -1;
        boolean[] on = new boolean[7];
        on[0] = boolState(t.ac) == 1;
        on[1] = boolState(t.auto) == 1;
        on[2] = boolState(t.recirc) == 1;
        on[3] = hvacOn && dirV == 4;   // v44_10: «лобовое» = только dir4
        on[4] = boolState(t.defrSide) == 1;   // обогрев зеркал+заднего @2
        on[5] = boolState(t.ptc) == 1;
        on[6] = hvacOn && dirV >= 0;
        System.arraycopy(on, 0, lastClimOn, 0, 7);
        lastDir = dirV;

        // руль (v43: руль рисует CarView в центре кузова, надписи — оверлей)
        if (t.steer instanceof Number) {
            lastSteerRaw = ((Number) t.steer).intValue();
            // автоцентр: на скорости >25 км/ч руль в среднем прямо — медленная EMA против дрейфа центра
            if (t.speed != null && t.speed > 25f) {
                steerCenterF = steerCenterF * 0.995f + lastSteerRaw * 0.005f;
                int ni = Math.round(steerCenterF);
                if (ni != steerCenter) {
                    steerCenter = ni;
                    steerDirty = true;
                    tvSteerCtrDbg.setText(String.valueOf(ni));
                }
            }
            float deg = (lastSteerRaw - steerCenter) * 0.1f;
            carView.setSteer(deg);
            stateCol.setSteer(deg, true);
            tvSteerRawDbg.setText(String.valueOf(lastSteerRaw));
        }

        // v44_29: схема-колонка слева вместо текстовой легенды (двери 2×2 + багажник, окна 2×2).
        // t.doors уже -1/0/1; окна: позиция <0 = нет данных, >0 = открыто.
        stateCol.setDoors(t.doors);
        int[] wst = new int[4];
        for (int i = 0; i < 4; i++) wst[i] = t.win[i] < 0 ? -1 : (t.win[i] > 0 ? 1 : 0);
        stateCol.setWindows(wst);

        // режимы (теперь во вкладке АВТО); v44_23: оптимистичное значение пока не сверено с фактом
        if (t.eps instanceof Number) lastMode.put(P_EPS, ((Number) t.eps).intValue());
        if (t.drive instanceof Number) lastMode.put(P_DRIVE, ((Number) t.drive).intValue());
        if (t.regen instanceof Number) lastMode.put(P_REGEN, ((Number) t.regen).intValue());
        setModeBtn(bEps,   "ЭУР",   optimModeVal(P_EPS, t.eps),   EPS_NAMES,   1);
        setModeBtn(bDrive, "Драйв", optimModeVal(P_DRIVE, t.drive), DRIVE_NAMES, 0);
        setModeBtn(bRegen, "Рекуперация", optimModeVal(P_REGEN, t.regen), REGEN_NAMES, 0);
        // v44_19: обогрев зеркал+заднего — один индикатор «Обогрев» (clim_4), обе вкладки + кузов цианом
        carView.setMirrorHeat(on[4]);
        // v44_23: оптимистичная индикация климата — попытка видна сразу, сверка с фактом/откат по таймауту
        int dirShow = dirV;
        long nowOpt = SystemClock.elapsedRealtime();   // v44_25: монотонно (системные часы прыгают)
        for (int i = 0; i < 7; i++) {
            long[] o = optimClim.get(i);
            if (o == null) continue;
            int av = i == 6 ? dirV : (on[i] ? 1 : 0);
            if (av == o[0] || nowOpt - o[1] > OPTIM_MS) optimClim.remove(i);
            else if (i == 6) { if (hvacOn) dirShow = (int) o[0]; }   // v44_25: гейт выключенного климата
            else if (i == 3) on[i] = hvacOn && o[0] == 1;
            else on[i] = o[0] == 1;
        }
        for (int i = 0; i < 6; i++) { climM[i].setOn(on[i]); climC[i].setOn(on[i]); }
        climM[6].setDir(dirShow); climC[6].setDir(dirShow);   // обдув
        climM[6].setOn(hvacOn && dirShow >= 0); climC[6].setOn(hvacOn && dirShow >= 0);
        pushClimate(t, fanLvl, on, dirShow, hvacOn);   // v45_26 (п.10): показания климата → компаньон
        if (carView != null) {
            carView.setDoors(new boolean[]{t.doors[0] == 1, t.doors[1] == 1, t.doors[2] == 1, t.doors[3] == 1, t.doors[4] == 1});
            carView.setWindows(new boolean[]{t.win[0] > 0, t.win[1] > 0, t.win[2] > 0, t.win[3] > 0});
        }
        boolean gen = t.engG instanceof Number && ((Number) t.engG).intValue() == 1;
        boolean trac = t.engT instanceof Number && ((Number) t.engT).intValue() == 1;
        if (t.engG == null && t.engT == null) {
            arrowMain.setMode(ArrowView.NONE);
            tvFlow.setText("Поток —");
        } else if (gen) {
            arrowMain.setMode(ArrowView.DOWN);
            tvFlow.setText("Рекуперация");
        } else if (trac) {
            arrowMain.setMode(ArrowView.UP);
            tvFlow.setText("Тяга");
        } else {
            arrowMain.setMode(ArrowView.NONE);
            tvFlow.setText("Покой");
        }
        tvFlow.setTextColor(arrowMain.flowColor());

        // статус-строка в дебаге
        StringBuilder nb = new StringBuilder(appVersion)
                .append(remoteEnabled ? " · REMOTE ВКЛ" : " · REMOTE ВЫКЛ")
                .append(" · Car API [").append(car.activeApi).append("]");
        if (sniffing) nb.append(" · SNIFF ").append(sniffCount).append(" соб.");
        if (recording) nb.append(" · REC ").append(recRows).append(" стр.");
        // v37: живая плитка рукопожатия приборки (RA=7 + F=3 = ждёт контент, «Loading»)
        if (t.respAction != null || t.curFace != null) {
            nb.append(" · CLU RA=").append(t.respAction != null ? t.respAction : "—");
            nb.append(" F=").append(t.curFace != null ? t.curFace : "—");
        }
        // v45_26 (п.16): служебная строка канала/сессий переехала с МЕДИА сюда
        if (media != null) nb.append(" · ").append(media.channelInfo());
        tvNet.setText(nb.toString());
    }

    // ================= v45_26 (п.10): климат → компаньон и обратно =================

    private String lastClimJson;

    /** Показания климата шлём при изменении (компаньон рисует вкладку КЛИМАТ). */
    private void pushClimate(Tiles t, int fan, boolean[] on, int dir, boolean power) {
        if (btServer == null || !phoneConnected) return;
        try {
            org.json.JSONObject j = new org.json.JSONObject();
            j.put("t", "clim");
            j.put("temp", t.tset instanceof Number ? ((Number) t.tset).doubleValue() / 2.0 : -1);
            j.put("fan", fan);
            j.put("ac", on[0]); j.put("auto", on[1]); j.put("recirc", on[2]);
            j.put("front", on[3]); j.put("heat", on[4]); j.put("ptc", on[5]);
            j.put("dir", dir); j.put("power", power);
            j.put("ctrl", climControl);
            String s = j.toString();
            if (s.equals(lastClimJson)) return;
            lastClimJson = s;
            btServer.send(j);
        } catch (Throwable ignored) {}
    }

    /** Команды климата из компаньона — штатными методами, с тем же гейтом УПР КЛИМАТОМ. */
    @Override public void onPhoneClim(String op) {
        if (!climControl) {
            climErr("УПР КЛИМАТОМ выключен на ГУ (НАСТРОЙКИ)");
            return;
        }
        if (!car.isConnected()) { climErr("нет связи Car API"); return; }
        log("ТЕЛЕФОН: климат " + op);
        switch (op) {
            case "temp+": tempAdjust(1); break;
            case "temp-": tempAdjust(-1); break;
            case "fan+": fanAdjust(1); break;
            case "fan-": fanAdjust(-1); break;
            case "ac": onClimateTap(0); break;
            case "auto": onClimateTap(1); break;
            case "recirc": onClimateTap(2); break;
            case "front": onClimateTap(3); break;
            case "heat": onClimateTap(4); break;
            case "dir": onClimateTap(6); break;
            case "power": powerToggle(); break;
            default: log("ТЕЛЕФОН: неизвестная команда климата " + op);
        }
    }

    private void climErr(String msg) {
        log("ТЕЛЕФОН: климат отклонён — " + msg);
        try {
            btServer.send(new org.json.JSONObject().put("t", "clim_err").put("msg", msg));
        } catch (Throwable ignored) {}
    }

    // ================= v45_34: журнал поездок → компаньон =================

    private static org.json.JSONObject tripMeta(TripStore.Trip t) {
        org.json.JSONObject j = new org.json.JSONObject();
        try {
            j.put("id", t.id);
            j.put("startMs", t.startMs);
            j.put("endMs", t.endMs);
            j.put("durMs", t.durMs);
            j.put("movingMs", t.movingMs);
            j.put("distM", t.distM);
            j.put("maxKmh", t.maxKmh);
            j.put("avgKmh", t.avgKmh());
            j.put("avgMoving", t.avgMoving());
            j.put("endKind", t.endKind);
            j.put("samples", t.samples);
            if (t.soc0 != null) j.put("soc0", t.soc0);
            if (t.soc1 != null) j.put("soc1", t.soc1);
        } catch (Throwable ignored) {}
        return j;
    }

    @Override public void onTripsReq() {
        // v46_6 (п.3): push индекса при завершении поездки тоже зовёт этот путь (не только pull компаньона)
        sendJournalIndex();
    }

    /** v46_6 (п.3): индекс журнала → телефон (push при завершении поездки + pull по trips_req). */
    private void sendJournalIndex() {
        new Thread(() -> {
            try {
                java.util.ArrayList<TripStore.Trip> list = TripStore.loadIndex(this);
                org.json.JSONArray arr = new org.json.JSONArray();
                for (TripStore.Trip t : list) arr.put(tripMeta(t));
                org.json.JSONObject msg = new org.json.JSONObject().put("t", "trips").put("list", arr);
                if (btServer != null) btServer.send(msg);
                log("ТЕЛЕФОН: журнал отправлен (" + list.size() + " поездок)");
            } catch (Throwable t) {
                log("ТЕЛЕФОН: trips FAIL " + t);
            }
        }, "trips-send").start();
    }

    static TripSession activeTripSession() {
        BtLinkServer.Host host = LinkService.uiHost;
        return host instanceof MainActivity ? ((MainActivity) host).trip : null;
    }

    static void onJournalDeleted() {
        BtLinkServer.Host host = LinkService.uiHost;
        if (host instanceof MainActivity) ((MainActivity) host).phonePushJournalSoon();
    }

    private final Runnable journalPush = () -> {
        if (!destroyed && btServer != null && phoneConnected) sendJournalIndex();
    };

    /** После записи индекса отправляем один актуальный снимок, даже если изменилось несколько поездок. */
    void phonePushJournalSoon() {
        handler.post(() -> {
            if (destroyed || btServer == null || !phoneConnected) return;
            handler.removeCallbacks(journalPush);
            handler.postDelayed(journalPush, 750);
        });
    }

    @Override public void onTripReq(String id) {
        new Thread(() -> {
            try {
                TripStore.Trip t = TripStore.loadTrip(this, id);
                if (t == null) {
                    if (btServer != null) btServer.send(new org.json.JSONObject().put("t", "trip").put("id", id).put("missing", true));
                    log("ТЕЛЕФОН: trip " + id + " — файл не найден, missing");
                    return;
                }
                org.json.JSONObject msg = tripMeta(t);
                msg.put("t", "trip");
                org.json.JSONArray at = new org.json.JSONArray(), av = new org.json.JSONArray(), af = new org.json.JSONArray();
                if (t.t != null) for (long x : t.t) at.put(x);
                if (t.v != null) for (float x : t.v) av.put(x);
                if (t.flow != null) for (int x : t.flow) af.put(x);
                msg.put("tArr", at); msg.put("vArr", av); msg.put("flowArr", af);
                btServer.send(msg);
                log("ТЕЛЕФОН: поездка " + id + " отправлена (" + (t.t != null ? t.t.length : 0) + " сэмплов)");
            } catch (Throwable t) {
                log("ТЕЛЕФОН: trip FAIL " + t);
            }
        }, "trip-send").start();
    }

    private void powerToggle() {
        new Thread(() -> {
            int nv = lastHvacOn ? 0 : 1;
            log("КЛИМАТ питание -> " + nv + ": " + car.setIntArea(P_HVAC_POWER, POWER_AREA, nv));
        }, "clim-power").start();
    }

    private int doorState(int prop, int area) {
        try {
            Object v = car.getRaw(prop, area);
            if (v instanceof Number) return ((Number) v).intValue() != 0 ? 1 : 0;
        } catch (Throwable ignored) {}
        return -1;
    }

    /** -1 неизвестно, 0 false, 1 true — Boolean-пропы (капот, зеркала) через getRaw приходят как Boolean. */
    private static int boolState(Object v) {
        if (v instanceof Boolean) return (Boolean) v ? 1 : 0;
        if (v instanceof Number)  return ((Number) v).intValue() != 0 ? 1 : 0;
        return -1;
    }

    /** Кнопка режима: подпись = имя + текущее значение (base — смещение нумерации, у ЭУР=1). */
    /** v41: свежее состояние пропа: сначала кэш подписки (onChangeEvent), потом getProperty. */
    private Object stateOf(int prop) {
        Object v = car.getCached(prop, 0);
        return v != null ? v : car.getRaw(prop);
    }

    /** v41: состояние зонного пропа (подогревы стёкол): кэш по зоне, fallback getProperty. */
    private Object zoneState(int prop, int area) {
        Object v = car.getCached(prop, area);
        if (v != null) return v;
        return car.getRaw(prop, area);
    }

    private void setModeBtn(Button b, String label, Object v, String[] names, int base) {
        if (b == bDrive) {
            // v44_29: ДРАЙВ RO — ПУНКТИРНАЯ цветная обводка по режиму + «· RO»;
            // сплошная обводка активных ЭУР/РЕКУП не меняется, форма отличает RO
            int i = v instanceof Number ? ((Number) v).intValue() - base : -1;
            boolean known = i >= 0 && i < modeColors.length;
            int col = known ? modeColors[i] : C_DIM;
            String nm = i >= 0 && i < names.length ? names[i]
                    : (v instanceof Number ? String.valueOf(((Number) v).intValue()) : "—");
            b.setText(label + " · " + nm + " · RO");
            b.setTextColor(known ? col : C_DIM);
            b.setBackgroundDrawable(new RoPlateDrawable(C_PANEL2, col, dp(6), dpf(1.6f), dpf(5), dpf(3)));
            return;
        }
        if (v instanceof Number) {
            int i = ((Number) v).intValue() - base;
            b.setText(label + " · " + (i >= 0 && i < names.length ? names[i] : String.valueOf(((Number) v).intValue())));
            if (i >= 0 && i < modeColors.length) btnState(b, true, modeColors[i]);
        } else {
            b.setText(label + " · —");
            btnState(b, false, 0);
        }
    }

    /** Цикл режима по тапу: читаем -> следующее значение -> запись -> readback в лог.
     *  v44_21: ЭУР/ДРАЙВ пишутся через vehicle_setting (штатный MyCar.setESPMode/setDriveMode);
     *  generic setInt в 0x214058F7/F8 MCU игнорировал → «жму и ничего не происходит».
     *  РЕКУП штатно пишется generic property (HomeViewModel.setEnergyManages) — оставляем. */
    private void cycleMode(final int prop, final String[] names, final int base) {
        final String hex = String.format("0x%08X", prop);
        final boolean veh = prop != P_REGEN;
        // v44_28: ДРАЙВ только чтение — запись не применяется (поле), тапов нет
        if (prop == P_DRIVE) { log("MODE " + hex + ": только чтение (RO)"); return; }
        // v44_26: без связи оптимизм не ставим и не пишем
        if (!car.isConnected()) { log("MODE " + hex + ": нет связи Car API"); return; }
        // v44_23: оптимистично показываем следующее значение СРАЗУ (видно, что попытка была);
        // applyTiles сверит с фактом: применилось — оставит, нет — откатит по таймауту.
        // v44_25: повторный тап до подтверждения — cur из активного оптимизма (иначе пишем то же значение)
        long[] pend = optimMode.get(prop);
        final int cur = pend != null ? (int) pend[0] : (lastMode.containsKey(prop) ? lastMode.get(prop) : base);
        final int next = base + ((cur - base + 1) % names.length);
        optimMode.put(prop, new long[]{next, SystemClock.elapsedRealtime()});
        setModeBtn(modeBtn(prop), modeLabel(prop), next, names, base);
        new Thread(() -> {
            // v44_28: гуард стоянки для активных режимов (ЭУР/РЕКУП); ДРАЙВ RO выше
            if (guardModes && isVehicleMoving()) {
                // v44_25: доступ к optimMode только с UI-потока
                handler.post(() -> {
                    optimMode.remove(prop);
                    setModeBtn(modeBtn(prop), modeLabel(prop), lastMode.get(prop), names, base);
                });
                log("MODE " + hex + ": отклонено — гуард (смена только на стоянке)");
                return;
            }
            String r = veh ? car.setIntVehicle(prop, 0, next) : car.setInt(prop, next);
            Object rb = car.getCached(prop, 0);   // запись тут же приедет событием в кэш
            int vr = veh ? car.getIntVehicle(prop, 0) : -1;
            log("MODE " + hex + " " + PropNames.propName(prop) + ": " + cur + " -> " + next
                    + " (" + names[next - base] + ") · " + r + " · readback=" + rb + (veh ? " · veh=" + vr : ""));
            // v44_25: отказ записи — снимаем оптимизм сразу, откат к факту
            if (r.startsWith("FAIL")) {
                handler.post(() -> {
                    optimMode.remove(prop);
                    setModeBtn(modeBtn(prop), modeLabel(prop), lastMode.get(prop), names, base);
                });
            }
        }, "mode-write").start();
    }

    private Button modeBtn(int prop) { return prop == P_EPS ? bEps : prop == P_DRIVE ? bDrive : bRegen; }
    private String modeLabel(int prop) { return prop == P_EPS ? "ЭУР" : prop == P_DRIVE ? "Драйв" : "Рекуперация"; }

    /** v44_23: оптимистичное значение режима, пока не сверено с фактом / не истёк grace. */
    private Object optimModeVal(int prop, Object actual) {
        long[] o = optimMode.get(prop);
        if (o == null) return actual;
        int av = actual instanceof Number ? ((Number) actual).intValue() : Integer.MIN_VALUE;
        if (av == o[0] || SystemClock.elapsedRealtime() - o[1] > OPTIM_MS) { optimMode.remove(prop); return actual; }
        return (int) o[0];
    }

    /** v44_25: мгновенный тик по событию ON_CHANGE (опрос 500 мс остаётся fallback).
     *  Один serial-исполнитель; события, пришедшие во время тика, не теряются (флаг «повторить»);
     *  снапшоты применяются только в порядке seq (старый не ложится поверх нового). */
    private void tickNow() {
        if (destroyed) return;   // v44_27: после destroy исполнители погашены — не планируем тик
        if (tickPending.getAndSet(true)) return;
        tickExec.execute(() -> {
            do {
                tickPending.set(false);
                final Tiles t = new Tiles();
                final long seq = tickSeq.incrementAndGet();
                try {
                    t.connected = car.isConnected();
                    if (t.connected) collectTiles(t);
                } catch (Throwable ignored) {}
                postSnapshot(t, seq);
            } while (tickPending.get());
        });
    }

    /** v44_25: применить снапшот только если он не старше уже применённого. */
    private void postSnapshot(final Tiles t, final long seq) {
        handler.post(() -> {
            // v44_26: снапшот после destroy не применяем (tripIo уже погашен → иначе краш на выходе)
            if (destroyed) return;
            if (seq >= appliedSeq) {
                appliedSeq = seq;
                applyTiles(t);
                updateMainMedia();   // v45_15: текущее медиа на ГЛАВНОЙ
            }
        });
    }

    // v45_15: сводка медиа на ГЛАВНОЙ (радио/волна или BT/трек + обложка)
    private IconView mediaMainIcon;
    private android.widget.ImageView mediaMainArt;
    // v45_42 (п.2): подсказка навигации на главной
    private android.view.View navCard;
    private android.widget.ImageView navIcon;
    private TextView navTitle, navText;
    private android.widget.ImageView speedArtBg;   // v45_26 (п.9)
    private android.graphics.Bitmap lastSpeedArt;
    private View speedScrim;
    private TextView mediaMainInfo;
    private void updateMainMedia() {
        if (media == null || mediaMainIcon == null) return;
        mediaMainIcon.setType(media.mainSourceIcon());
        mediaMainIcon.setActive(true, C_CYAN);
        mediaMainInfo.setText(media.mainInfo());
        // v45_25: слот обложки виден ВСЕГДА (постоянная ширина блока); у радио — заглушка
        android.graphics.Bitmap art = media.mainArt();
        if (art != null) {
            mediaMainArt.setScaleType(android.widget.ImageView.ScaleType.CENTER_CROP);
            mediaMainArt.setImageBitmap(art);
        } else {
            mediaMainArt.setScaleType(android.widget.ImageView.ScaleType.CENTER_INSIDE);
            mediaMainArt.setImageResource(R.drawable.ic_media_note);
        }
        if (art != lastSpeedArt || (art != null) != (speedScrim.getVisibility() == View.VISIBLE)) {
            lastSpeedArt = art;
            speedArtBg.setImageBitmap(art);
            boolean onArt = art != null;
            speedArtBg.setVisibility(onArt ? View.VISIBLE : View.GONE);
            speedScrim.setVisibility(onArt ? View.VISIBLE : View.GONE);
            int text = onArt ? getColor(R.color.on_art_text) : C_TEXT;
            int dim = onArt ? getColor(R.color.on_art_dim) : C_DIM;
            tvSpeed.setTextColor(text);
            tvTempMain.setTextColor(text);
            speedLabel.setTextColor(dim);
            speedUnit.setTextColor(dim);
            speedClimateLabel.setTextColor(dim);
            arrowMain.setOnArt(onArt);
            fanBarMain.setOnArt(onArt);
            tvFlow.setTextColor(arrowMain.flowColor());
        }
    }

    // ================= v42: WiFi-точка доступа =================

    /** v42: запуск/стоп WiFi-точки. Приложение — system uid (sharedUserId=android.uid.system)
     *  + platform-подпись, поэтому скрытый WifiManager.setWifiApEnabled(WifiConfiguration, boolean)
     *  доступен через reflection на AC8257/Android 9. SSID = «iJoy-Dash», открытая. Best-effort:
     *  результат пишем в лог; при неудаче откатываем индикатор. */
    /** v43.7: WiFi-точка не поднимается на этом ГУ — вместо неё системные настройки. */
    void openSettings() {
        // именно системные настройки Android, а не настроечные экраны лаунчера
        try {
            Intent i = new Intent();
            i.setClassName("com.android.settings", "com.android.settings.Settings");
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(i);
        } catch (Throwable t) {
            try {
                startActivity(new Intent(android.provider.Settings.ACTION_SETTINGS));
            } catch (Throwable t2) {
                log("SETTINGS fail: " + t2.getMessage());
            }
        }
    }



    // ================= кнопки руля: CarInputManager =================

    private boolean keyFeedOn = false;
    // v45_14: перехват кнопки MODE (1043), opt-in. v45_24 (Б2): медиа 1035/радио 1033
    // не перехватываются с 45_14 — подписи по факту поведения.
    boolean wheelKeysEnabled;   // v45_25: тумблер в настройках (DebugPage читает состояние)
    private boolean wheelKeysFeedOn;
    Switch bWheelKeys;
    // v43.6: перехват клавиш — отключаемый, по умолчанию ВЫКЛ: регистрация listener'а
    // уводит медиа-клавиши от штатного обработчика (звук/треки перестают регулироваться)
    boolean keyIntercept = false;
    Switch bKeyIntercept;
    // v44_16: DISP-кнопка (1010/1011) → запуск дашборда; opt-in, по умолчанию ВЫКЛ
    boolean dispLaunch = false;
    private boolean dispFeedOn = false;
    Switch bDispLaunch;
    // v44_16: активные кнопки климата; opt-in, по умолчанию ВЫКЛ
    boolean climControl = false;
    Switch bClimControl;
    private long lastClimTap = 0;
    // v44_19: гуард смены режимов (ЭУР/РЕКУП) на ходу; по умолчанию ВКЛ (только стоянка)
    boolean guardModes = true;
    // пары иконка→код из байт-кода BwAirCondition (100%): кондей/авто/рецирк/лобовое/заднее/зеркала/РТС/обдув
    // кондей/авто/рецирк/лобовое/заднее/зеркала/РТС/обдув; -2 = РТС прямая запись (нет штатной кнопки)
    // v44_19: 7 иконок — кондей/авто/рецирк/лобовое/обогрев/РТС/обдув; -2 = РТС прямая запись
    // v44_28: РТС (idx5) = -1 индикатор (поле: тумблер не включает печку), тумблера нет
    private static final int[] CLIM_KEY = {0, 2, 14, 13, 10, -1, 9};

    /** Имена стандартных Android-кодов; кастомные 10xx/12xx размечаем по факту. */
    private static String keyName(int code) {
        switch (code) {
            case 24: return "VOL+";
            case 25: return "VOL−";
            case 85: return "PLAY/PAUSE";
            case 86: return "STOP";
            case 87: return "NEXT";
            case 88: return "PREV";
            case 91: return "MUTE";
            case 126: return "PLAY";
            case 127: return "PAUSE";
            default: return null;
        }
    }

    private void startKeyFeed() {
        if (keyFeedOn) return;
        String r = car.startKeyListener((keyCode, action) -> {
            if (action != 0) return; // только нажатие, отпускание не показываем
            String nm = keyName(keyCode);
            String big = nm != null ? nm : "KEY " + keyCode;
            handler.post(() -> {
                tvKeyBig.setText(big);
                tvKeySub.setText("источник: car_input\nкод " + keyCode + " · " + fmtHm.format(new Date()));
            });
            log("KEY " + keyCode + (nm != null ? " " + nm : "") + " ↓");
        });
        log("KEY LISTENER: " + r);
        keyFeedOn = r.startsWith("OK");
    }

    /** v43.6: тумблер перехвата. ВЫКЛ = listener снят, штатная регулировка звука жива. */
    void setKeyIntercept(boolean on) {
        keyIntercept = on;
        prefs.edit().putBoolean("key_intercept", on).apply();
        if (on) {
            startKeyFeed();
        } else {
            car.stopKeyListener();
            keyFeedOn = false;
            log("KEY LISTENER: перехват выключен — штатные клавиши звука/треков работают");
        }
        showSwitchState(bKeyIntercept, on);
        sendCfg();
    }

    // ================= DISP-кнопка → запуск дашборда (v44_16) =================

    void setDispLaunch(boolean on) {
        dispLaunch = on;
        prefs.edit().putBoolean("disp_launch", on).apply();
        if (on) {
            startDispFeed();
        } else {
            car.stopDispLaunch();
            dispFeedOn = false;
            log("DISP ЗАПУСК: выключен — штатные часы DISP работают");
        }
        showSwitchState(bDispLaunch, on);
        sendCfg();
    }

    private void startDispFeed() {
        if (dispFeedOn) return;
        String r = car.startDispLaunch((code, action) -> {
            if (action != 0) return; // только нажатие
            log("DISP KEY " + code + " → вывод дашборда");
            // v45_26 (п.7): даш уже на экране — DISP переключает на ГЛАВНУЮ
            handler.post(() -> {
                if (activityResumed) showTab(TAB_MAIN);
                else launchSelf();
            });
        });
        log("DISP LISTENER: " + r);
        dispFeedOn = r.startsWith("OK");
    }

    private void launchSelf() {
        Intent i = new Intent(this, MainActivity.class);
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_REORDER_TO_FRONT);
        startActivity(i);
    }

    // ================= v45_6: МЕДИА-контролы (BT-настройки) =================

    private void wireMediaControls(View p) {
        // v45_25: MODE-тумблер переехал в НАСТРОЙКИ (DebugPage); BT-окну передаём статус линка
        p.findViewById(R.id.media_bt_settings).setOnClickListener(v -> {
            BtSettings bs = new BtSettings(this, this::log, phoneConnected, phoneName,
                    btServer != null ? btServer.remoteAddress() : null);
            btSettings = bs;
            bs.show();
        });
    }

    // v45_14: один тумблер на кнопку MODE (1043). v45_24 (Б2): кнопка листает источники
    // по кругу (BT → РАДИО → USB), короткое нажатие; пока ВКЛ — штатный экран скрыт.
    void setWheelKeysEnabled(boolean on) {
        wheelKeysEnabled = on;
        prefs.edit().putBoolean("wheel_keys_enabled", on).apply();
        showSwitchState(bWheelKeys, on);
        log("MODE: " + (on ? "ВКЛ — кнопка MODE листает источники (BT · РАДИО · USB)" : "ВЫКЛ — штатная"));
        applyWheelKeys();
        setStockMediaUi(!on);   // v45_18: ВКЛ → штатный экран отключён (без мелькания)
        sendCfg();
    }

    // v45_18: пока MODE ведёт к нашему МЕДИА, штатный media-UI отключён — смена источника
    // MCU не может поднять его экран (мелькания нет). Выключение тумблера/выход → восстановлен.
    private static final android.content.ComponentName STOCK_MEDIA =
            new android.content.ComponentName("com.bw.mediaplayer", "com.bw.mediaplayer.activity.MainActivity");
    private boolean stockMediaUiEnabled = true;   // v45_24 (А6): текущее состояние компонента
    @Override public void setStockMediaUi(boolean enabled) {
        stockMediaUiEnabled = enabled;
        try {
            getPackageManager().setComponentEnabledSetting(STOCK_MEDIA,
                    enabled ? android.content.pm.PackageManager.COMPONENT_ENABLED_STATE_ENABLED
                            : android.content.pm.PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
                    android.content.pm.PackageManager.DONT_KILL_APP);
            log("MODE: штатный media-UI " + (enabled ? "восстановлен" : "отключён"));
        } catch (Throwable t) {
            log("MODE: setComponentEnabled FAIL " + t);
        }
    }
    /** v45_24 (А6): после фолбэка вернуть состояние компонента по тумблеру MODE. */
    @Override public void restoreStockMediaUi() { setStockMediaUi(!wheelKeysEnabled); }

    // Назначение звонилки и переключение компонентов должны выполняться последовательно при пересоздании UI.
    private static final java.util.concurrent.ExecutorService dialerIo =
            java.util.concurrent.Executors.newSingleThreadExecutor(r -> new Thread(r, "dialer-settings"));
    boolean dialerChanging;

    void setOurDialer(boolean on) {
        applyDialerPreference(on);
    }

    private void applyDialerPreference(Boolean userChoice) {
        if (dialerChanging) return;
        dialerChanging = true;
        if (bOurDialer != null) {
            showSwitchState(bOurDialer, ourDialer);
            bOurDialer.setEnabled(false);
            bOurDialer.setText("Проверка звонилки…");
        }
        dialerIo.execute(() -> {
            boolean startup = userChoice == null;
            if (startup && prefs.getInt("dialer_migrated", 0) == 0) {
                prefs.edit().putBoolean("our_dialer", true).putInt("dialer_migrated", 1).apply();
            }
            boolean on = startup ? prefs.getBoolean("our_dialer", true) : userChoice;
            if (!startup && !on) prefs.edit().putBoolean("our_dialer", false).commit();
            boolean ok = startup && !on ? phoneCenter.restoreStockDialerIfNeeded() : phoneCenter.setOurDialer(on);
            if (!startup && on && ok) prefs.edit().putBoolean("our_dialer", true).apply();
            handler.post(() -> updateDialerToggle(on, ok, !startup));
        });
    }

    private void updateDialerToggle(boolean on, boolean ok, boolean manual) {
        if (destroyed || isFinishing()) return;
        dialerChanging = false;
        ourDialer = on && ok;
        if (ok) {
            log("ЗВОНИЛКА: " + (on ? "наша включена" : "штатная возвращена"));
        } else {
            String error = on ? "Не удалось включить звонилку iJoyDash" : "Не удалось полностью вернуть штатную звонилку";
            log("ЗВОНИЛКА: " + error);
            if (manual) android.widget.Toast.makeText(this, error, android.widget.Toast.LENGTH_LONG).show();
        }
        if (bOurDialer != null) {
            bOurDialer.setEnabled(true);
            bOurDialer.setText("Экран звонка iJoy");
            showSwitchState(bOurDialer, ourDialer);
        }
        applyCallKeys();   // v45_36: кнопки руля 1053/1054 живут только при нашей звонилке
    }

    void openPhone() { startActivity(new Intent(this, PhoneActivity.class)); }

    // ================= v45_36: кнопки звонка на руле (1053/1054) =================
    private boolean callKeysFeedOn;
    private final boolean[] callLongMark = {false};

    private void applyCallKeys() {
        if (destroyed) return;
        if (ourDialer && car.isConnected()) {
            if (callKeysFeedOn) return;
            String r = car.startCallKeys(this::onCallKey);
            log("CALL KEYS: " + r);
            callKeysFeedOn = r.startsWith("OK");
        } else {
            car.stopCallKeys();
            callKeysFeedOn = false;
        }
    }

    // ================= v45_41 (п.6): панельная FM/AM → наше радио =================
    boolean fmamOurs = true;
    private boolean fmamFeedOn;
    Switch bFmAm;

    private void applyFmAm() {
        if (destroyed) return;
        if (fmamOurs && car.isConnected()) {
            if (fmamFeedOn) return;
            String r = car.startFmAmKeys((code, action) -> handler.post(() -> {
                log("FMAM KEY " + code + " → наше РАДИО");
                if (!activityResumed) launchMedia();
                if (media != null) media.selectSource("РАДИО");
            }));
            log("FMAM KEYS: " + r);
            fmamFeedOn = r.startsWith("OK");
        } else {
            car.stopFmAmKeys();
            fmamFeedOn = false;
        }
    }

    void setFmAmOurs(boolean on) {
        fmamOurs = on;
        prefs.edit().putBoolean("fmam_ours", on).apply();
        log("FM/AM: " + (on ? "наше радио" : "штатное"));
        showSwitchState(bFmAm, on);
        applyFmAm();
    }

    // ================= v45_41 (п.7): стандартные telecom-клавиши (колесо/гарнитура) =================
    @Override public boolean onKeyDown(int keyCode, android.view.KeyEvent event) {
        if (handleTelecomKey(keyCode, event)) {
            TelecomKeyPress.rememberDown(event);
            return true;
        }
        return super.onKeyDown(keyCode, event);
    }

    @Override public boolean onKeyUp(int keyCode, android.view.KeyEvent event) {
        if (TelecomKeyPress.consumeUp(event)) return true;
        if (handleTelecomKey(keyCode, event)) return true;
        return super.onKeyUp(keyCode, event);
    }

    private android.telecom.TelecomManager tm() {
        return (android.telecom.TelecomManager) getSystemService(TELECOM_SERVICE);
    }

    private Method mTmIsRinging;   // v46_8: кэш reflection-метода (звонит часто, getMethod каждый раз — CPU)
    private boolean tmRinging(android.telecom.TelecomManager t) {
        if (t == null) return false;
        try {
            if (mTmIsRinging == null) mTmIsRinging = android.telecom.TelecomManager.class.getMethod("isRinging");
            return Boolean.TRUE.equals(mTmIsRinging.invoke(t));
        }
        catch (Throwable e) { return false; }
    }

    private boolean handleTelecomKey(int keyCode, android.view.KeyEvent event) {
        if (event.getRepeatCount() != 0) return false;
        IJoyInCallService s = IJoyInCallService.instance;
        android.telecom.Call c = s != null ? s.current() : null;
        android.telecom.TelecomManager t = tm();
        boolean ringing = c != null ? c.getState() == android.telecom.Call.STATE_RINGING : tmRinging(t);
        boolean inCall = c != null || (t != null && t.isInCall());
        switch (keyCode) {
            case android.view.KeyEvent.KEYCODE_CALL:
            case android.view.KeyEvent.KEYCODE_HEADSETHOOK:
                log("TELECOM KEY " + keyCode + " (call/hook)");
                if (ringing) { if (s != null) s.answer(); else if (phoneCenter != null) phoneCenter.hfpAccept(); return true; }
                if (inCall) { if (s != null) s.hangup(); else if (phoneCenter != null) phoneCenter.hfpTerminate(); return true; }
                if (keyCode == android.view.KeyEvent.KEYCODE_CALL) { showTab(TAB_PHONE); return true; }
                return false;
            case android.view.KeyEvent.KEYCODE_ENDCALL:
                log("TELECOM KEY ENDCALL");
                if (ringing) { if (s != null) s.reject(); else if (phoneCenter != null) phoneCenter.hfpReject(); return true; }
                if (inCall) { if (s != null) s.hangup(); else if (phoneCenter != null) phoneCenter.hfpTerminate(); return true; }
                return false;
            default: return false;
        }
    }

    /** Логика 1-в-1 штатной InCallServiceImpl.handleCarPhoneKeyUp (разобрана по дексу). */
    private void onCallKey(int code, int action, int repeat, boolean isLong) {
        handler.post(() -> {
            IJoyInCallService s = IJoyInCallService.instance;
            android.telecom.Call c = s != null ? s.current() : null;
            if (code == 1054) {
                // вторая кнопка: в звонке = положить; вне звонка не трогаем (штатная функция)
                android.telecom.TelecomManager t = tm();
                boolean inCall = c != null || (t != null && t.isInCall());
                if (inCall && action == android.view.KeyEvent.ACTION_UP) {
                    log("CALL KEY 1054 → положить");
                    if (s != null) s.hangup(); else if (phoneCenter != null) phoneCenter.hfpTerminate();
                }
                return;
            }
            // 1053: длинное нажатие = отклонить (сразу на DOWN), короткое = по состоянию на UP
            if (isLong) { callLongMark[0] = true; handleCarPhoneKey(true); return; }
            if (action == android.view.KeyEvent.ACTION_DOWN && repeat == 0) { callLongMark[0] = false; return; }
            if (action == android.view.KeyEvent.ACTION_UP) {
                if (!callLongMark[0]) handleCarPhoneKey(false);
                callLongMark[0] = false;
            }
        });
    }

    private void handleCarPhoneKey(boolean longPress) {
        IJoyInCallService s = IJoyInCallService.instance;
        android.telecom.Call c = s != null ? s.current() : null;
        android.telecom.TelecomManager t = tm();
        if (c == null) {
            // v45_44: HFP-звонок без нашего InCallService (не default-dialer) — управляем профилем
            if (tmRinging(t)) {
                log("CALL KEY 1053 → входящий (HFP): " + (longPress ? "отклонить" : "поднять"));
                if (phoneCenter != null) { if (longPress) phoneCenter.hfpReject(); else phoneCenter.hfpAccept(); }
                return;
            }
            if (t != null && t.isInCall()) {
                log("CALL KEY 1053 → разговор (HFP): положить");
                if (phoneCenter != null) phoneCenter.hfpTerminate();
                return;
            }
            log("CALL KEY 1053 → нет звонка, открываю ТЕЛЕФОН");
            if (activityResumed) showTab(TAB_PHONE); else launchPhone();
            return;
        }
        int st = c.getState();
        if (st == android.telecom.Call.STATE_RINGING) {
            log("CALL KEY 1053 → входящий: " + (longPress ? "отклонить" : "поднять"));
            if (longPress) s.reject(); else s.answer();
        } else if (st == android.telecom.Call.STATE_DIALING || st == android.telecom.Call.STATE_CONNECTING
                || st == android.telecom.Call.STATE_ACTIVE) {
            log("CALL KEY 1053 → разговор/набор: положить");
            s.hangup();
        }
    }

    private void launchPhone() {
        Intent i = new Intent(this, MainActivity.class);
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_REORDER_TO_FRONT);
        i.putExtra("show_tab", TAB_PHONE);
        startActivity(i);
    }

    private void applyWheelKeys() {
        if (destroyed) return;
        if (wheelKeysEnabled && car.isConnected()) {
            if (wheelKeysFeedOn) return;
            String r = car.startWheelKeys((code, action) -> {
                if (action != 0) return;
                log("MODE KEY " + code + " → переключение источника");
                // v45_19: MODE листает источники по кругу, БЕЗ перехода на вкладку,
                // когда приложение на экране. v45_22: если свернуто — поднимаем наше
                // приложение (МЕДИА), иначе кнопка «не показывает» (поле 17.12, п.10).
                handler.post(() -> {
                    if (!activityResumed) launchMedia();
                    if (media != null) media.cycleSource();
                });
            });
            log("MODE LISTENER: " + r);
            wheelKeysFeedOn = r.startsWith("OK");
        } else {
            car.stopWheelKeys();
            wheelKeysFeedOn = false;
        }
    }

    // ================= v45_13: телефон-компаньон =================

    private void wirePhoneCard(View p) {
        phoneNotifList = (android.widget.LinearLayout) p.findViewById(R.id.phone_notif_list);
        phoneNotifLab = (TextView) p.findViewById(R.id.phone_notif_lab);
        p.findViewById(R.id.phone_notif_card).setOnClickListener(v -> openNotifManager());
    }

    private void refreshPhoneStatus() {
        // v45_22: статус в шапке (линк + батарея + зарядка); v45_25: только шапка
        if (tvPhone == null) return;
        if (!phoneConnected) {
            tvPhone.setText("Телефон");
            tvPhone.setTextColor(C_DIM);
            setDot(dotPhone, C_FAINT, false);
        } else {
            StringBuilder hb = new StringBuilder("Телефон");
            if (phoneBatStr != null) hb.append(" · ").append(phoneBatStr);
            tvPhone.setText(hb.toString());
            tvPhone.setTextColor(C_MINT);
            setDot(dotPhone, C_MINT, true);
        }
    }

    @Override public void onPhoneLink(boolean connected, String name) {
        phoneConnected = connected;
        phoneName = name;
        if (media != null) media.setPhoneLink(connected, name,
                btServer != null ? btServer.remoteAddress() : null, peerCompanionVer);   // v45_26/27/30 (п.6)
        if (connected) lastClimJson = null;
        if (!connected) {
            peerHelloReceived = false;
            peerCaps.clear();
            phoneBatStr = null;
            notifs.clear(); renderNotifs(); hideNotifPopup();
            android.app.NotificationManager nm = (android.app.NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            for (Integer id : shadeIds) nm.cancel(id);
            shadeIds.clear();
            onNavRm();
            if (gps != null) gps.clearPhone();
            phoneTrackKey = null;   // v45_24 (А5): телефон ушёл — обложка не висит
            if (media != null) media.clearPhoneArt();
            if (phonePage != null) phonePage.clearPhonePhotos();
        }
        else sendCfg();   // v45_22: компаньон получает текущие настройки сразу
        refreshPhoneStatus();
        log("ТЕЛЕФОН: " + (connected ? "подключён " + name : "отключён"));
    }

    private static final long MIN_PHONE_EPOCH = 1577836800000L; // 2020-01-01 UTC
    private static final long MAX_PHONE_EPOCH = 4133980800000L; // 2101-01-01 UTC (exclusive)
    private long lastLargeTimeAttempt = -1;

    @Override public void onPhoneTime(long epoch) {
        long old = System.currentTimeMillis();
        if (epoch < MIN_PHONE_EPOCH || epoch >= MAX_PHONE_EPOCH) {
            log("Время телефона отклонено: вне диапазона, было " + old + ", получено " + epoch);
            return;
        }
        long delta = epoch - old;
        if (Math.abs(delta) < 2000) return;
        String details = "было " + old + ", получено " + epoch + ", Δ " + delta + " мс";
        long now = SystemClock.elapsedRealtime();
        if (Math.abs(delta) >= 120_000) {
            if (lastLargeTimeAttempt >= 0 && now - lastLargeTimeAttempt < 600_000) {
                log("Время телефона отклонено: повторный большой скачок, " + details);
                return;
            }
            lastLargeTimeAttempt = now;
        }
        try {
            if (!SystemClock.setCurrentTimeMillis(epoch)) {
                log("Android отказал в установке времени: " + details);
                return;
            }
            DashClock.reanchor();
            updateClock();
            log("Время синхронизировано: " + details);
        } catch (Throwable t) {
            log("Ошибка установки времени: " + details + " · " + t);
        }
    }

    @Override public void onPhoneBattery(int level, boolean charging) {
        phoneBatStr = level + "%" + (charging ? " зарядка" : "");
        refreshPhoneStatus();
        if (media != null) media.setPhoneBattery(level, charging);   // v45_38 (п.7): карточка ТЕЛЕФОН
    }

    @Override public void onPhoneNotif(String id, String pkg, String app, String title, String text, android.graphics.Bitmap icon) {
        Notif n = new Notif();
        n.app = app != null && !app.isEmpty() ? app : pkg;
        n.title = title; n.text = text; n.icon = icon;
        notifs.remove(id);
        notifs.put(id, n);
        renderNotifs();
        showNotifPopup(id, n);
        postPhoneShade(id, pkg, title, text);   // дубль в системную шторку (если система показывает)
    }

    @Override public void onPhoneNotifRm(String id) {
        notifs.remove(id);
        if (id.equals(notifPopupId)) hideNotifPopup();
        renderNotifs();
        cancelPhoneShade(id);
    }

    // v45_21: компаньон просит переключить источник (BT при подключении телефона)
    @Override public void onPhoneSource(String src) {
        if (media != null && src != null && !src.isEmpty()) {
            log("ТЕЛЕФОН: переключение источника → " + src);
            media.selectPhoneSource(src);
        }
    }

    private void renderNotifs() {
        fillNotifList(phoneNotifList);
        fillNotifList(mainNotifList);
        // v45_25: лаконичный заголовок — только счётчик, в одну строку на обеих панелях
        String lab = notifs.isEmpty() ? "Уведомления" : "Уведомления · " + notifs.size();
        if (mainNotifLab != null) mainNotifLab.setText(lab);
        if (phoneNotifLab != null) phoneNotifLab.setText(lab);
        if (notifDialog != null && notifDialog.isShowing()) fillNotifDlg();
    }

    /** v45_22: на панелях только 2 последних (без прокрутки); полный список — в менеджере. */
    private void fillNotifList(android.widget.LinearLayout list) {
        if (list == null) return;
        list.removeAllViews();
        if (notifs.isEmpty()) {
            TextView e = DashUi.text(this, "Пока нет уведомлений", 12, C_DIM, false);
            list.addView(e);
            return;
        }
        java.util.ArrayList<Notif> rev = new java.util.ArrayList<>(notifs.values());
        java.util.Collections.reverse(rev);   // новые сверху
        int shown = 0;
        for (Notif n : rev) {
            if (shown++ >= 2) break;
            list.addView(buildNotifRow(n));
        }
    }

    // ================= v45_22: менеджер уведомлений =================

    /** Тап по панели → окно: полный текст, удалить конкретное / все (уходит и на телефон).
     *  v45_25: стилизовано под дашборд (образец окна BT-настроек): тёмная панель,
     *  моноширинный шрифт, высота ограничена экраном — кнопки не улезают за край. */
    private void openNotifManager() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundDrawable(roundRect(C_PANEL, C_LINE, dp(12)));
        root.setPadding(0, 0, 0, 0);

        // v45_26 (п.4): выраженный верхний бар — полоса panel2 с линией снизу
        LinearLayout hdr = new LinearLayout(this);
        hdr.setOrientation(LinearLayout.HORIZONTAL);
        hdr.setGravity(Gravity.CENTER_VERTICAL);
        hdr.setBackgroundDrawable(topBarBg());
        hdr.setPadding(dp(16), dp(10), dp(16), dp(10));
        TextView title = new TextView(this);
        notifDlgTitle = title;
        title.setText("Уведомления телефона · " + notifs.size());
        title.setTextColor(C_TEXT);
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 17);
        title.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        hdr.addView(title, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        Button close = mkBtn("Закрыть");
        close.setOnClickListener(v -> { if (notifDialog != null) notifDialog.dismiss(); });
        hdr.addView(close, new LinearLayout.LayoutParams(dp(120), dp(44)));
        root.addView(hdr);
        View hdrLine = new View(this);
        hdrLine.setBackgroundColor(C_LINE);
        root.addView(hdrLine, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1)));
        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(dp(16), 0, dp(16), dp(16));
        root.addView(content, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        ScrollView sv = new ScrollView(this);
        sv.setVerticalScrollBarEnabled(true);   // v45_28: переполнение видно
        notifDlgList = new LinearLayout(this);
        notifDlgList.setOrientation(LinearLayout.VERTICAL);
        notifDlgList.setPadding(0, dp(10), 0, dp(6));
        sv.addView(notifDlgList);
        content.addView(sv, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        TextView legacyHint = new TextView(this);
        legacyHint.setText("компаньон этой версии не удаляет уведомления на телефоне — удаление только здесь");
        legacyHint.setTextColor(C_DIM);
        legacyHint.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        legacyHint.setPadding(0, dp(6), 0, 0);
        legacyHint.setVisibility(canCancelOnPhone() ? View.GONE : View.VISIBLE);
        content.addView(legacyHint);
        Button bAll = mkBtn("Удалить все");
        bAll.setVisibility(canCancelOnPhone() ? View.VISIBLE : View.GONE);
        bAll.setTextColor(C_RED);
        bAll.setOnClickListener(v -> {
            btServer.discardPendingNotifications(null);
            notifs.clear();
            hideNotifPopup();
            renderNotifs();
            log("ТЕЛЕФОН: удалены все уведомления (запрос на телефон отправлен)");
            sendNotifClear();
        });
        content.addView(bAll, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(44)));

        notifDialog = new android.app.Dialog(this, android.R.style.Theme_Material_NoActionBar);
        notifDialog.setContentView(root);
        notifDialog.setOnDismissListener(d -> { notifDialog = null; notifDlgList = null; });
        android.view.Window w = notifDialog.getWindow();
        if (w != null) {
            w.setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(0x00000000));
            android.util.DisplayMetrics dm = getResources().getDisplayMetrics();
            int width = Math.min(dm.widthPixels - dp(32), dp(680));
            int height = Math.min(dm.heightPixels - dp(24), dp(460));
            w.setLayout(width, height);
        }
        fillNotifDlg();
        notifDialog.show();
    }

    private void fillNotifDlg() {
        if (notifDlgList == null) return;
        if (notifDlgTitle != null) notifDlgTitle.setText("Уведомления телефона · " + notifs.size());
        notifDlgList.removeAllViews();
        if (notifs.isEmpty()) {
            TextView e = new TextView(this);
            e.setText("уведомлений нет");
            e.setTextColor(C_DIM); e.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
            e.setPadding(0, dp(8), 0, dp(8));
            notifDlgList.addView(e);
            return;
        }
        java.util.ArrayList<String> ids = new java.util.ArrayList<>(notifs.keySet());
        java.util.Collections.reverse(ids);   // новые сверху
        for (final String id : ids) {
            Notif n = notifs.get(id);
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setBackgroundDrawable(roundRect(C_PANEL2, C_LINE, dp(6)));
            row.setPadding(dp(10), dp(8), dp(6), dp(8));
            LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            rlp.bottomMargin = dp(6);
            row.setLayoutParams(rlp);
            ImageView ic = new ImageView(this);
            ic.setLayoutParams(new LinearLayout.LayoutParams(dp(34), dp(34)));
            if (n.icon != null) ic.setImageBitmap(n.icon); else ic.setImageResource(R.drawable.ic_media_note);
            row.addView(ic);
            LinearLayout col = new LinearLayout(this);
            col.setOrientation(LinearLayout.VERTICAL);
            LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            clp.leftMargin = dp(8);
            col.setLayoutParams(clp);
            TextView a = new TextView(this);
            a.setText(n.app); a.setTextColor(C_CYAN); a.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
            a.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
            col.addView(a);
            TextView t = new TextView(this);
            t.setText(n.title != null && !n.title.isEmpty() ? n.title : n.app);
            t.setTextColor(C_TEXT); t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
            t.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
            col.addView(t);
            if (n.text != null && !n.text.isEmpty()) {
                TextView x = new TextView(this);
                x.setText(n.text); x.setTextColor(C_DIM); x.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
                x.setLineSpacing(0, 1.2f);   // полный текст, без обрезки
                col.addView(x);
            }
            row.addView(col);
            Button del = mkBtn("✕");
            del.setVisibility(canCancelOnPhone() ? View.VISIBLE : View.GONE);
            del.setTextColor(C_RED);
            del.setOnClickListener(v -> {
                cancelNotifEverywhere(id);
                log("ТЕЛЕФОН: уведомление удалено (запрос на телефон отправлен)");
            });
            row.addView(del, new LinearLayout.LayoutParams(dp(44), dp(40)));
            notifDlgList.addView(row);
        }
    }

    /** Удаление у нас + запрос компаньону убрать то же уведомление на телефоне. */
    private void cancelNotifEverywhere(String id) {
        btServer.discardPendingNotifications(id);
        onPhoneNotifRm(id);
        try {
            btServer.send(new org.json.JSONObject().put("t", "notif_cancel").put("id", id));
        } catch (Throwable ignored) {}
    }

    private void sendNotifClear() {
        try {
            btServer.send(new org.json.JSONObject().put("t", "notif_clear"));
        } catch (Throwable ignored) {}
        android.app.NotificationManager nm = (android.app.NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        for (Integer sid : shadeIds) nm.cancel(sid);
        shadeIds.clear();
    }

    // ================= v45_22: попап уведомления на месте скорости =================

    private final Runnable hidePopupRun = this::hideNotifPopup;

    private void showNotifPopup(String id, Notif n) {
        if (notifPopupSec <= 0 || notifPopup == null) return;
        notifPopupId = id;
        if (n.icon != null) notifPopupIcon.setImageBitmap(n.icon);
        else notifPopupIcon.setImageResource(R.drawable.ic_media_note);
        notifPopupApp.setText(n.app);
        notifPopupTitle.setText(n.title != null && !n.title.isEmpty() ? n.title : n.app);
        notifPopupText.setText(n.text != null ? n.text : "");
        notifPopup.setVisibility(View.VISIBLE);
        handler.removeCallbacks(hidePopupRun);
        handler.postDelayed(hidePopupRun, notifPopupSec * 1000L);
    }

    private void hideNotifPopup() {
        notifPopupId = null;
        handler.removeCallbacks(hidePopupRun);
        if (notifPopup != null) notifPopup.setVisibility(View.GONE);
    }

    /** v45_22: время показа плашки уведомления (0 = выкл); доступно и из компаньона. */
    void setNotifPopupSec(int sec) {
        notifPopupSec = sec;
        prefs.edit().putInt("notif_popup_sec", sec).apply();
        if (bNotifPopup != null) {
            bNotifPopup.setText(DebugPage.notificationDurationLabel(sec));
            btnState(bNotifPopup, sec > 0, C_MINT);
        }
        if (sec <= 0) hideNotifPopup();
        log("УВЕДОМЛЕНИЯ: показ у скорости " + (sec > 0 ? sec + " с" : "выключен"));
        sendCfg();
    }

    private View buildNotifRow(Notif n) {
        android.widget.LinearLayout row = new android.widget.LinearLayout(this);
        row.setOrientation(android.widget.LinearLayout.HORIZONTAL);
        row.setGravity(android.view.Gravity.CENTER_VERTICAL);
        row.setPadding(0, dp(5), 0, dp(5));
        android.widget.ImageView ic = new android.widget.ImageView(this);
        android.widget.LinearLayout.LayoutParams ilp = new android.widget.LinearLayout.LayoutParams(dp(34), dp(34));
        ic.setLayoutParams(ilp);
        if (n.icon != null) ic.setImageBitmap(n.icon); else ic.setImageResource(R.drawable.ic_media_note);
        row.addView(ic);
        android.widget.LinearLayout col = new android.widget.LinearLayout(this);
        col.setOrientation(android.widget.LinearLayout.VERTICAL);
        android.widget.LinearLayout.LayoutParams clp = new android.widget.LinearLayout.LayoutParams(0,
                android.view.ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        clp.leftMargin = dp(8);
        col.setLayoutParams(clp);
        TextView a = DashUi.text(this, n.app, 11, C_DIM, false);
        a.setMaxLines(1); a.setEllipsize(android.text.TextUtils.TruncateAt.END);
        col.addView(a);
        TextView t = DashUi.text(this, n.title != null && !n.title.isEmpty() ? n.title : n.app, 13, C_TEXT, true);
        t.setMaxLines(1); t.setEllipsize(android.text.TextUtils.TruncateAt.END);
        col.addView(t);
        if (n.text != null && !n.text.isEmpty()) {
            TextView x = DashUi.text(this, n.text, 12, C_DIM, false);
            x.setMaxLines(1); x.setEllipsize(android.text.TextUtils.TruncateAt.END);
            col.addView(x);
        }
        row.addView(col);
        return row;
    }

    // v45_17: уведомления телефона в стандартной шторке ГУ (видны даже при свёрнутом приложении)
    private static final String PHONE_CH = "phone_notif";
    private boolean notifChannelMade;   // v46_8: канал создаётся один раз в onCreate, не на каждое уведомление
    private void postPhoneShade(String id, String pkg, String title, String text) {
        try {
            android.app.NotificationManager nm = (android.app.NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            if (android.os.Build.VERSION.SDK_INT >= 26) {
                android.app.NotificationChannel ch = new android.app.NotificationChannel(
                        PHONE_CH, "Уведомления телефона", android.app.NotificationManager.IMPORTANCE_DEFAULT);
                if (!notifChannelMade) { nm.createNotificationChannel(ch); notifChannelMade = true; }
            }
            android.app.Notification.Builder b = android.os.Build.VERSION.SDK_INT >= 26
                    ? new android.app.Notification.Builder(this, PHONE_CH)
                    : new android.app.Notification.Builder(this);
            b.setSmallIcon(R.drawable.ic_media_note)
                    .setContentTitle(title != null && !title.isEmpty() ? title : pkg)
                    .setContentText(text != null ? text : "")
                    .setSubText(pkg)
                    .setAutoCancel(true)
                    .setWhen(System.currentTimeMillis());
            Intent ci = new Intent(this, MainActivity.class);
            ci.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_REORDER_TO_FRONT);
            ci.putExtra("show_tab", TAB_MEDIA);
            b.setContentIntent(android.app.PendingIntent.getActivity(this, id.hashCode(), ci,
                    android.app.PendingIntent.FLAG_UPDATE_CURRENT));
            nm.notify(id.hashCode(), b.build());
            shadeIds.add(id.hashCode());
        } catch (Throwable t) {
            log("ТЕЛЕФОН: шторка FAIL " + t);
        }
    }

    private void cancelPhoneShade(String id) {
        try {
            android.app.NotificationManager nm = (android.app.NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            nm.cancel(id.hashCode());
            shadeIds.remove(id.hashCode());
        } catch (Throwable ignored) {}
    }

    // ================= v45_22: настройки → компаньон (cfg/setcfg) =================

    private org.json.JSONObject cfgSnapshot() {
        org.json.JSONObject j = new org.json.JSONObject();
        try {
            j.put("t", "cfg");
            j.put("wheel", wheelKeysEnabled);
            j.put("intercept", keyIntercept);
            j.put("disp", dispLaunch);
            j.put("clim", climControl);
            j.put("guard", guardModes);
            j.put("popup", notifPopupSec);
            j.put("ver", appVersion);   // v45_26: компаньон показывает версию ГУ
        } catch (Throwable ignored) {}
        return j;
    }

    private void sendCfg() {
        if (btServer != null && phoneConnected) btServer.send(cfgSnapshot());
    }

    @Override public void onPhoneCfgGet() { sendCfg(); }

    // ================= v45_30: рукопожатие протокола =================

    /** ГУ представляется: версия, proto, возможности. v46_4: единый источник с LinkService
     *  (раньше тут и в LinkService.hello разъезжались ver/caps). Старый компаньон hello игнорирует. */
    @Override public org.json.JSONObject onLinkHello() {
        return LinkService.helloJson(this);
    }

    /** v45_31: удаление на телефоне доступно, если компаньон объявил notif_cancel
     *  либо это legacy без hello (набор до v0.12 считаем полным). */
    private boolean canCancelOnPhone() {
        return !peerHelloReceived || peerCaps.contains("notif_cancel");
    }

    /** Компаньон представился. Legacy (без hello) считаем полным набором до v0.12 —
     *  новых требований к нему не навязываем. */
    @Override public void onPhoneHello(String name, String ver, int proto, String caps) {
        peerCompanionVer = ver;
        peerHelloReceived = true;
        peerCaps.clear();
        if (caps != null) for (String c : caps.split(",")) if (!c.isEmpty()) peerCaps.add(c);
        log("ТЕЛЕФОН: hello " + name + " ver=" + ver + " proto=" + proto + " caps=" + peerCaps);
        if (media != null) media.setPhoneLink(phoneConnected, phoneName,
                btServer != null ? btServer.remoteAddress() : null, peerCompanionVer);
        if (activeTab == TAB_PHONE && phonePage != null && phoneHasCap("contact_photo")) phonePage.onTabShown();
    }

    /** Компаньон просит изменить настройку. Применяем штатными сеттерами и шлём cfg обратно. */
    @Override public void onPhoneCfg(String key, String value) {
        boolean on = "true".equals(value) || "1".equals(value);
        log("ТЕЛЕФОН: настройка " + key + " = " + value);
        switch (key) {
            case "wheel": setWheelKeysEnabled(on); break;
            case "intercept": setKeyIntercept(on); break;
            case "disp": setDispLaunch(on); break;
            case "clim": setClimControl(on); break;
            case "guard": setGuardModes(on); break;
            case "popup":
                try { setNotifPopupSec(Integer.parseInt(value)); } catch (Throwable ignored) {}
                break;
            default: log("ТЕЛЕФОН: неизвестная настройка " + key);
        }
        sendCfg();
    }

    @Override public void onPhoneMusic(String state, String title, String artist, String key, long dur, long pos, double speed) {
        if (media != null) media.setPhoneMusic(title, artist, key, dur, pos, speed, "playing".equals(state));
        // v45_43: при смене трека НЕ гасим обложку (держим прежнюю до прихода новой) —
        // иначе чёрная вспышка под scrim; новая обложка придёт с тем же ключом в onPhoneArt
        if (key != null && !key.isEmpty() && !key.equals(phoneTrackKey)) {
            phoneTrackKey = key;
        }
    }

    @Override public void onPhoneArt(android.graphics.Bitmap bmp, String key) {
        if (media == null) return;
        // v45_24 (А5): обложка принимается только для текущего трека;
        // ключа нет (старый компаньон) — работаем как раньше
        if (key == null || key.isEmpty()) { media.setPhoneArt(bmp); return; }
        if (phoneTrackKey == null) phoneTrackKey = key;   // первый art до music — принимаем
        if (key.equals(phoneTrackKey)) media.setPhoneArt(bmp);
    }

    // v45_37: очередь плейлиста и «нравится» — рисует MediaCenter (раздел BT)
    @Override public void onPhoneQueue(org.json.JSONArray items, int current, int total, int upcoming) {
        if (media != null) media.setPhoneQueue(items, current, total, upcoming);
    }

    @Override public void onPhoneLikeState(Boolean liked) {
        if (media != null) media.setPhoneLikeState(liked);
    }

    // v45_38 (п.7): сводка о телефоне → карточка ТЕЛЕФОН
    @Override public void onPhoneInfo(org.json.JSONObject info) {
        if (media != null) media.setPhoneInfo(info);
    }

    // v45_38 (п.8): фото контакта → вкладка ТЕЛЕФОН (кэш + список)
    @Override public void onContactPhoto(String number, android.graphics.Bitmap bmp) {
        if (phonePage != null) phonePage.setContactPhoto(number, bmp);
    }

    // v45_39: тема от компаньона → сторедж (применение — в модалке ТЕМЫ)
    @Override public void onTheme(org.json.JSONObject theme) {
        Theme.importTheme(this, theme);
    }

    // v45_42 (п.2): подсказка навигации с телефона → плашка на главной
    @Override public void onNav(String title, String text, android.graphics.Bitmap icon) {
        if (navCard == null) return;
        navTitle.setText(title != null ? title : "");
        navText.setText(text != null ? text : "");
        navIcon.setImageBitmap(icon);
        navIcon.setVisibility(icon != null ? View.VISIBLE : View.GONE);
        navCard.setVisibility(android.view.View.VISIBLE);
    }

    @Override public void onNavRm() {
        if (navCard != null) navCard.setVisibility(android.view.View.GONE);
    }

    // v46_2: GPS телефона — второй канал
    @Override public void onPhoneGps(org.json.JSONObject g) {
        if (gps != null) gps.setPhone(g);
    }

    int gpsSource() { return prefs.getInt("gps_source", GpsCenter.SRC_BOTH); }

    /** v46_2: выбор источника GPS (ГУ / ТЕЛЕФОН / ОБА). */
    void setGpsSource(int s) {
        prefs.edit().putInt("gps_source", s).apply();
        if (gps != null) gps.setSource(s);
        if (bGpsSource != null) {
            bGpsSource.setText(DebugPage.gpsSourceLabel(s));
        }
        renderGps();
    }

    private void launchMedia() {
        Intent i = new Intent(this, MainActivity.class);
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_REORDER_TO_FRONT | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        i.putExtra("show_tab", TAB_MEDIA);
        try { startActivity(i); } catch (Throwable t) { log("МЕДИА: startActivity FAIL " + t); }
        // v45_15: штатный mediaplayer поднимается реакцией MCU на смену источника (не клавишей),
        // REORDER_TO_FRONT может не перебить. Принудительно поднимаем свою задачу (system uid).
        try {
            android.app.ActivityManager am = (android.app.ActivityManager) getSystemService(ACTIVITY_SERVICE);
            java.util.List<android.app.ActivityManager.RunningTaskInfo> t = am.getRunningTasks(64);
            if (t != null) for (android.app.ActivityManager.RunningTaskInfo ti : t) {
                android.content.ComponentName root = ti.baseActivity != null ? ti.baseActivity : ti.topActivity;
                if (root != null && getPackageName().equals(root.getPackageName())) {
                    am.moveTaskToFront(ti.id, 0);
                    break;
                }
            }
        } catch (Throwable ignored) {}
    }

    // ---- MediaCenter.Host: фолбэк-переключение через штатный сорс-экран ----

    @Override public void openStockSource(String actionOrPackage) {
        try {
            Intent i;
            if (actionOrPackage.startsWith("pkg:")) {
                i = getPackageManager().getLaunchIntentForPackage(actionOrPackage.substring(4));
                if (i == null) { log("МЕДИА: фолбэк — нет launch-интента " + actionOrPackage); return; }
            } else {
                i = new Intent(actionOrPackage);
                i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            }
            startActivity(i);
        } catch (Throwable t) {
            log("МЕДИА: фолбэк FAIL " + t);
        }
    }

    @Override public void bringMediaToFront() {
        launchMedia();
    }

    // v45_37: очередь/«нравится» — команда компаньону + гейт по его caps.
    // queue/like — возможности v0.15: legacy-компаньон (без hello) их НЕ имеет → скрыто.
    @Override public void phoneSend(org.json.JSONObject msg) {
        if (btServer != null) btServer.send(msg);
    }

    @Override public boolean phoneHasCap(String cap) {
        return peerHelloReceived && peerCaps.contains(cap);
    }

    // ================= активные кнопки климата (v44_16) =================

    void setClimControl(boolean on) {
        climControl = on;
        prefs.edit().putBoolean("climate_control", on).apply();
        log("КЛИМАТ: управление " + (on ? "ВКЛ" : "ВЫКЛ"));
        showSwitchState(bClimControl, on);
        sendCfg();
    }

    /** v44_19: гуард смены режимов на ходу (ЭУР/РЕКУП). ВКЛ = только стоянка. */
    void setGuardModes(boolean on) {
        guardModes = on;
        prefs.edit().putBoolean("guard_modes", on).apply();
        log("ГУАРД РЕЖИМОВ: " + (on ? "ВКЛ (смена только на стоянке)" : "ВЫКЛ (смена на ходу разрешена)"));
        showSwitchState(bGuardModes, on);
        sendCfg();
    }

    private void onClimateTap(int idx) {
        if (!climControl) { log("КЛИМАТ: управление выключено (тумблер УПР)"); return; }
        // v44_26: без связи оптимизм не ставим (иконка не горит ложно до реконнекта)
        if (!car.isConnected()) { log("КЛИМАТ: нет связи Car API"); return; }
        int key = CLIM_KEY[idx];
        // v44_25: интервалы на монотонных часах (системные прыгают назад от GPS-глушения)
        long now = SystemClock.elapsedRealtime();
        if (now - lastClimTap < 350) return; // debounce как штатный тап 300 мс
        lastClimTap = now;
        // v44_28: коды-«индикаторы» (key<0, в т.ч. РТС) ВЫШЕ оптимизма — только чтение, не зажигаем
        if (key < 0) { log("КЛИМАТ: кнопка " + idx + " только чтение (индикатор)"); return; }
        // v44_26: обдув — pend-логика как у режимов: повторный тап до факта идёт от активного оптимизма
        long[] p6 = optimClim.get(6);
        int baseDir = p6 != null ? (int) p6[0] : lastDir;
        int obduvNext = (baseDir >= 0 && baseDir < 3) ? baseDir + 1 : 0;
        // v44_23: оптимистично показываем попытку сразу (видно, что тап был), сверка в applyTiles
        // v44_25: оптимизм обдува/лобового гейтится hvacOn (не зажигать при выключенном климате)
        if (idx == 6) {
            optimClim.put(6, new long[]{obduvNext, now});
            climM[6].setDir(obduvNext); climC[6].setDir(obduvNext);
            climM[6].setOn(lastHvacOn); climC[6].setOn(lastHvacOn);
        } else {
            boolean attempt = !lastClimOn[idx];
            if (idx == 3) attempt = attempt && lastHvacOn;
            optimClim.put(idx, new long[]{attempt ? 1 : 0, now});
            climM[idx].setOn(attempt); climC[idx].setOn(attempt);
        }
        climateTap(key, obduvNext);
    }

    /** Штатный тап BwAirCondition: кей-ивент 0x2141051E [key,1] + [key,0] через 300 мс. */
    private void climateTap(final int key, final int obduvNext) {
        if (!car.isConnected()) { log("КЛИМАТ: нет связи Car API"); return; }
        if (key == 9) { obduvCycle(obduvNext); return; }   // v44_20: обдув = цикл, не одиночный тап
        new Thread(() -> {
            String rd = car.setIntArray(0x2141051E, 0, new int[]{key, 1});
            log("КЛИМАТ key=" + key + " down: " + rd);
            try { Thread.sleep(300); } catch (InterruptedException ignored) {}
            String ru = car.setIntArray(0x2141051E, 0, new int[]{key, 0});
            log("КЛИМАТ key=" + key + " up: " + ru);
            // v44_25: отказ записи — снимаем оптимизм сразу (не держим ложную попытку)
            if (rd.startsWith("FAIL") || ru.startsWith("FAIL")) handler.post(optimClim::clear);
        }, "clim-tap").start();
    }

    /** v44_21: обдув-цикл. Штатный sendWindModeProperty определяет ТОЛЬКО mode 0..3
     *  (down=2*mode+1, lift=2*mode); «лобовое»/MAX (dir4) — отдельная кнопка, не эта.
     *  v44_25: next приходит из onClimateTap (один расчёт на индикатор и запись), не пересчитываем. */
    private void obduvCycle(final int next) {
        new Thread(() -> {
            String rd = car.setIntArray(0x2141051E, 0, new int[]{9, 2 * next + 1});
            log("ОБДУВ ->" + next + " down: " + rd);
            try { Thread.sleep(300); } catch (InterruptedException ignored) {}
            String ru = car.setIntArray(0x2141051E, 0, new int[]{9, 2 * next});
            log("ОБДУВ up: " + ru);
            if (rd.startsWith("FAIL") || ru.startsWith("FAIL")) handler.post(optimClim::clear);
        }, "clim-obduv").start();
    }

    /** +/− вентилятор: штатная прямая запись 0x15400500 @0x8005, ступень 0..8. */
    private void fanAdjust(final int delta) {
        if (!climControl) { log("КЛИМАТ: управление выключено (тумблер УПР)"); return; }
        if (!car.isConnected()) { log("КЛИМАТ: нет связи Car API"); return; }
        new Thread(() -> {
            Object cur = car.getRaw(P_FAN);
            int lvl = cur instanceof Number ? ((Number) cur).intValue() : 0;
            int nv = Math.max(0, Math.min(8, lvl + delta));
            // v45_33: вентилятор 0 гасит климат (штатно); обратный ход должен включать питание
            if (delta > 0 && (lvl == 0 || !lastHvacOn)) {
                log("КЛИМАТ питание -> 1 (вентилятор с нуля): " + car.setIntArea(P_HVAC_POWER, POWER_AREA, 1));
            }
            log("ВЕНТ " + lvl + "->" + nv + ": " + car.setIntArea(P_FAN, 0x8005, nv));
        }, "clim-fan").start();
    }

    /** +/− температура: штатная запись float 0x15600503 @0x8031, raw = °C×2 (шаг 0.5° = raw 1). */
    private void tempAdjust(final int deltaRaw) {
        if (!climControl) { log("КЛИМАТ: управление выключено (тумблер УПР)"); return; }
        if (!car.isConnected()) { log("КЛИМАТ: нет связи Car API"); return; }
        new Thread(() -> {
            Object cur = car.getRaw(P_TEMPSET);
            float raw = cur instanceof Number ? ((Number) cur).floatValue() : 44f;
            float nv = Math.max(32f, Math.min(64f, raw + deltaRaw)); // 16..32 °C
            log("ТЕМП " + (raw / 2f) + "->" + (nv / 2f) + ": " + car.setFloatArea(P_TEMPSET, 0x8031, nv));
        }, "clim-temp").start();
    }

    // ================= поездка =================

    private void updateTripUi() {
        if (trip.tripStart == 0) return;
        long now = DashClock.now();   // v44_25: trip.tripStart в часах даша — длительность не прыгает
        long dur = now - trip.tripStart;
        tvDur.setText(fmtDur(dur));
        tvMoving.setText(fmtDur(trip.tripMovingMs));
        float km = trip.tripDistM / 1000f;
        tvDist.setText(String.format(Locale.US, "%.1f", km).replace('.', ','));
        tvMax.setText(String.format(Locale.US, "%.0f", trip.tripMax));
        float avg = dur > 0 ? km / (dur / 3600000f) : 0;
        float avgM = trip.tripMovingMs > 0 ? km / (trip.tripMovingMs / 3600000f) : 0;
        tvAvg.setText(String.format(Locale.US, "%.1f", avg).replace('.', ','));
        tvAvgM.setText(String.format(Locale.US, "%.1f", avgM).replace('.', ','));
        mainChart.setSubtitle("С " + fmtHm.format(new Date(trip.tripStart)));
        trip.showChart(mainChart);
    }

    static String fmtDur(long ms) {
        long s = ms / 1000;
        // v46_6 (п.1): возврат часов при >=1ч (v46_5 ломал «125:05» и вторую строку панели —
        // причина была в layout_weight/0dp, здесь не в формате). Ширина не прыгает:
        // значения в page_main.xml match_parent + autosize/maxLines=1 (v46_5 не трогаем как фикс ширины).
        if (s >= 3600) return String.format(Locale.US, "%d:%02d:%02d", s / 3600, (s % 3600) / 60, s % 60);
        return String.format(Locale.US, "%d:%02d", s / 60, s % 60);
    }

    /** v45_5: сброс UI поездки (зовётся из TripSession.newTrip). */
    void resetTripUi(ArrayList<Long> t, ArrayList<Float> v, ArrayList<Integer> f) {
        tvDur.setText("—"); tvMoving.setText("—"); tvAvg.setText("—");
        tvAvgM.setText("—"); tvMax.setText("—"); tvDist.setText("—");
        mainChart.setSubtitle("");
        chartView.setData(t, v, f, 0, true);
        chartView.toTail();
    }

    // ================= управление с Mac через ADB =================

    /**
     * Пульт отправляет explicit Activity Intent. singleTask гарантирует, что запущенный
     * сниффер/рекордер не пересоздаются: новая команда приходит в onNewIntent().
     * Подтверждение пишется в remote_status.txt, который пульт читает через adb shell.
     */
    private void handleRemoteIntent(Intent intent) {
        if (intent == null || !ACTION_CONTROL.equals(intent.getAction())) return;
        String cmd = intent.getStringExtra("cmd");
        String req = intent.getStringExtra("req");
        if (cmd == null || cmd.trim().isEmpty()) return;
        cmd = cmd.trim();
        if (req == null || req.trim().isEmpty()) req = "no-request-id";

        // v44_8: всё тело в фоне — binder-вызовы (guard движения, cluster.*) не на UI-потоке
        final String fcmd = cmd, freq = req;
        final Intent fi = intent;
        new Thread(() -> handleRemoteCommand(fi, fcmd, freq), "remote-cmd").start();
    }

    private void handleRemoteCommand(Intent intent, String cmd, String req) {
        String state = "ok";
        String message;
        log("REMOTE " + req + ": " + cmd);
        if (!remoteEnabled) {
            log("REMOTE ОТКЛОНЁН: " + cmd + " (REMOTE ВЫКЛ)");
            remoteAck(req, cmd, "error", "REMOTE ВЫКЛ · нажми REMOTE на экране ГУ и повтори");
            return;
        }
        if (isRemoteWriteCommand(cmd) && isVehicleMoving()) {
            log("REMOTE ОТКЛОНЁН: " + cmd + " (машина движется)");
            remoteAck(req, cmd, "error", "Запись запрещена на ходу · остановись и повтори");
            return;
        }
        try {
            switch (cmd) {
                case "ping":
                    message = appVersion + " · REMOTE=" + (remoteEnabled ? "ВКЛ" : "ВЫКЛ")
                            + " · Car API=" + (car.isConnected() ? car.activeApi : "нет")
                            + " · SNIFF=" + sniffing + " · REC=" + recording;
                    break;
                case "sniff_start":
                    if (!sniffing) toggleSniff();
                    message = "SNIFF запускается в фоне · статус и файл — в логе";
                    break;
                case "sniff_stop":
                    if (sniffing) toggleSniff();
                    message = "SNIFF останавливается · итог в логе";
                    break;
                case "rec_start":
                    if (!recording) toggleRec();
                    state = recording ? "ok" : "error";
                    message = recording ? "REC работает · " + recPath : "REC не запустился, смотри лог";
                    break;
                case "rec_stop":
                    if (recording) toggleRec();
                    message = "REC остановлен · строк=" + recRows;
                    break;
                case "stop_all":
                    if (sniffing) toggleSniff();
                    if (recording) toggleRec();
                    message = "SNIFF и REC останавливаются";
                    break;
                case "save_log":
                    saveLog();
                    message = "Лог сохранён";
                    break;
                case "dump_props":
                    dumpProps();
                    message = "DUMP PROPS запущен";
                    break;
                case "probe_all":
                    probeAll();
                    message = "PROBE ALL запущен";
                    break;
                case "cluster_keys_on":
                    handler.post(() -> setKeyIntercept(true));   // v44_8: UI-ответ на UI-поток
                    message = "ПЕРЕХВАТ КЛАВИШ ВКЛ (штатные звук/треки могут не работать)";
                    break;
                case "cluster_keys_off":
                    handler.post(() -> setKeyIntercept(false));
                    message = "ПЕРЕХВАТ КЛАВИШ ВЫКЛ — штатные клавиши работают";
                    break;
                case "write": {
                    Integer propId = parsePropId(intent.getStringExtra("prop"));
                    if (propId == null) {
                        state = "error";
                        message = "Неверный prop hex";
                    } else if (!isRemotePropAllowed(propId)) {
                        state = "error";
                        message = String.format("Запись 0x%08X (%s) вне белого списка",
                                propId, PropNames.propName(propId));
                        log("REMOTE ЗАПИСЬ ОТКЛОНЕНА: " + message);
                    } else if (!isValidWriteValue(intent.getStringExtra("value"))) {
                        state = "error";
                        message = "Неверный value: int, 0xHEX, int,int,..., float:ЧИСЛО или bytes:HEX";
                    } else if (!isValidOptionalArea(intent.getStringExtra("area"))) {
                        state = "error";
                        message = "Неверный area hex";
                    } else {
                        uniWrite(intent.getStringExtra("prop"), intent.getStringExtra("value"),
                                intent.getStringExtra("area"), true);
                        message = "ЗАПИСЬ принята · результат и readback в логе";
                    }
                    break;
                }
                default:
                    state = "error";
                    message = "Неизвестная команда: " + cmd;
            }
        } catch (Throwable t) {
            state = "error";
            message = t.getClass().getSimpleName() + ": " + t.getMessage();
            log("REMOTE fail: " + message);
        }
        remoteAck(req, cmd, state, message);
    }

    private static boolean isRemoteWriteCommand(String cmd) {
        return "write".equals(cmd)
                || "cluster_keys_on".equals(cmd) || "cluster_keys_off".equals(cmd);
    }

    /** Только факт speed > 0. Неизвестная скорость не считается движением. */
    private boolean isVehicleMoving() {
        Float speed = car.getFloat(P_SPEED);
        return speed != null && speed > 0.5f;
    }

    /** Экранные пишущие тесты (FAN/FAN8005/KEY/MCU) — тот же guard «на ходу», что у remote-записи. */
    private void guardedWrite(String name, Runnable r) {
        new Thread(() -> {
            if (isVehicleMoving()) {
                log(name + ": отклонено — машина движется, тесты пишущие только на стоянке");
                return;
            }
            r.run();
        }, "guard-write").start();
    }

    /** prop из Intent может быть "0x2141051E" или "2141051E"; int в Android-подписях трактуем как hex. */
    private static Integer parsePropId(String text) {
        try {
            if (text == null) return null;
            String s = text.trim();
            if (s.isEmpty()) return null;
            return (int) Long.parseLong(s.replace("0x", "").replace("0X", ""), 16);
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static boolean isValidOptionalArea(String text) {
        return text == null || text.trim().isEmpty() || parsePropId(text) != null;
    }

    /** Синхронная проверка remote-value, чтобы пульт получал error ACK сразу, а не только строку в логе. */
    private static boolean isValidWriteValue(String text) {
        if (text == null) return false;
        String s = text.trim();
        if (s.isEmpty()) return false;
        String lower = s.toLowerCase(Locale.ROOT);
        try {
            if (lower.startsWith("bytes:")) {
                parseHexBytes(s.substring(6));
                return true;
            }
            if (lower.startsWith("float:")) {
                Float.parseFloat(s.substring(6));
                return true;
            }
            if (s.contains(".")) {
                Float.parseFloat(s);
                return true;
            }
            if (s.contains(",")) {
                for (String p : s.split(",")) Integer.parseInt(p.trim());
                return true;
            }
            if (s.startsWith("0x") || s.startsWith("0X")) {
                Long.parseLong(s.substring(2), 16);
            } else {
                Integer.parseInt(s);
            }
            return true;
        } catch (Throwable ignored) {
            return false;
        }
    }

    /**
     * Remote-ЗАПИСЬ не произвольная: только свойства текущих экспериментов.
     * Жёсткие тесты проходят своими проверенными путями; whitelist закрывает свободное поле.
     */
    private static boolean isRemotePropAllowed(int propId) {
        if (propId >= 0x21403120 && propId <= 0x21403126) return true; // команды приборки
        if (propId >= 0x214068C1 && propId <= 0x214068C8) return true; // нави-структура
        switch (propId) {
            case 0x214000E4: // второй путь темы
            case 0x214168C0: // lat/lng
            case 0x214168C8: // limited speed
            case 0x21700180: // APU display status
            case 0x217001A0: // media info BYTES
            case 0x214001A2: // BT-состояние (звонок: 4 active/5 ringing/6 dialing/2 disconnect)
            case 0x214001A3: // playState
            case 0x217068C9: // navi description BYTES
            case 0x217068CA: // navi info BYTES
            case 0x15200510: // HVAC power
            case 0x15400500: // fan speed
            case 0x15600503: // temperature setpoint
            case 0x2141051E: // HVAC key event
            case 0x21405916: // рекуперация (MyCar R/W, живой)
            case 0x214058F7: // v41: режим езды ЭКО/НОРМ/СПОРТ (бывш. «ЭУР», живой)
            case 0x214058F8: // v41: ID_VEHICLE_DRIVE_MODE — мёртв (значение не применяется)
            case 0x21206040: // v43.5: ID_HUD_SWITCH — мастер-выключатель HUD-моста (RW)
            case 0x21406041: // v43.5: HUD_LANGUAGE
            case 0x21406042: // v43.5: HUD_SET_HEIGHT
            case 0x21406043: // v43.5: HUD_SET_LUMI
            case 0x21406044: // v43.5: HUD_SET_FACE
                return true;
            default:
                return false;
        }
    }

    private void remoteAck(String req, String cmd, String state, String message) {
        new Thread(() -> {
        File tmp = null;
        try {
            File dir = getExternalFilesDir(null);
            if (dir == null) throw new IllegalStateException("external files unavailable");
            tmp = new File(dir, "remote_status.tmp");
            File dst = new File(dir, "remote_status.txt");
            FileWriter w = new FileWriter(tmp, false);
            w.write("req=" + req + "\n");
            w.write("cmd=" + cmd + "\n");
            w.write("state=" + state + "\n");
            w.write("version=" + appVersion + "\n");
            w.write("message=" + (message == null ? "" : message.replace('\n', ' ')) + "\n");
            w.write("ts_ms=" + System.currentTimeMillis() + "\n");
            w.close();
            if (!tmp.renameTo(dst)) throw new IllegalStateException("rename remote_status failed");
        } catch (Throwable t) {
            android.util.Log.e("iJoyDash", "remoteAck: " + t.getMessage());
            if (tmp != null) tmp.delete();
        }
        }, "remote-ack").start();
    }

    void setRemoteEnabled(boolean enabled) {
        remoteEnabled = enabled;
        setDot(dotRemote, remoteEnabled ? C_MINT : C_FAINT, remoteEnabled);
        log(remoteEnabled
                ? "REMOTE ВКЛ: команды Mac принимаются до перезапуска приложения"
                : "REMOTE ВЫКЛ: команды Mac отклоняются");
    }

    boolean isRemoteEnabled() { return remoteEnabled; }

    private static String onOff(Object v) {
        if (v == null) return "?";
        if (v instanceof Boolean) return ((Boolean) v) ? "вкл" : "выкл";
        if (v instanceof Number) return ((Number) v).intValue() != 0 ? "вкл" : "выкл";
        return String.valueOf(v);
    }

    private static String fmtAny(Object v) {
        if (v instanceof int[]) {
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < ((int[]) v).length; i++) {
                if (i > 0) sb.append(',');
                sb.append(((int[]) v)[i]);
            }
            return sb.toString();
        }
        if (v instanceof byte[]) {
            StringBuilder sb = new StringBuilder("0x");
            for (byte b : (byte[]) v) sb.append(String.format(Locale.US, "%02X", b));
            return sb.toString();
        }
        return String.valueOf(v);
    }

    // Полная таблица имён из classes2.dex (bw.car framework, 268 констант)

    // ================= лог =================

    void log(String s) {
        String ts;
        synchronized (fmt) { ts = fmt.format(new Date()); } // SimpleDateFormat не потокобезопасен
        addLine(ts + "  " + s, 0);
        android.util.Log.i("iJoyDash", s);
    }

    private void logEvent(int propId, String value) {
        String prev = lastEvtVal.get(propId);
        if (lastEvtVal.size() > 512) lastEvtVal.clear();
        lastEvtVal.put(propId, value);
        String line = fmtTime.format(new Date())
                + "  0x" + String.format("%08X", propId)
                + " " + PropNames.propName(propId)
                + ": " + (prev != null && !prev.equals(value) ? prev + " → " : "")
                + value;
        addLine(line, 1);
    }

    private void addLine(String text, int kind) {
        synchronized (lines) {
            lines.add(0, new LogLine(text, kind));
            while (lines.size() > MAX_LINES) lines.remove(lines.size() - 1);
        }
        logDirty = true;
    }

    private void renderLog() {
        SpannableStringBuilder sb = new SpannableStringBuilder();
        int shown = 0;
        synchronized (lines) {
            for (LogLine l : lines) {
                if (logFilter == 1 && l.kind != 1) continue;
                if (logFilter == 2 && l.kind != 0) continue;
                int start = sb.length();
                sb.append(l.text).append('\n');
                sb.setSpan(new ForegroundColorSpan(l.kind == 1 ? C_CYAN : C_DIM),
                        start, sb.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                if (++shown >= 400) break;
            }
        }
        if (tvLog != null) tvLog.setText(sb);   // v45_42: лог теперь в модалке (может быть закрыт)
    }

    void saveLog() {
        try {
            String ts = new SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(new Date());
            File f = new File(getExternalFilesDir(null), "log_" + ts + ".txt");
            FileWriter w = new FileWriter(f, false);
            w.write("# iJoyDash " + appVersion + "\n");
            synchronized (lines) {
                for (int i = lines.size() - 1; i >= 0; i--) {
                    LogLine l = lines.get(i);
                    if (logFilter == 1 && l.kind != 1) continue;
                    if (logFilter == 2 && l.kind != 0) continue;
                    w.write(l.text); w.write('\n');
                }
            }
            w.close();
            log("ЛОГ сохранён -> " + f.getAbsolutePath());
        } catch (Throwable t) {
            log("save log err: " + t.getMessage());
        }
    }

    // ================= опрос MCU напрямую =================

    /** Read-request (mod=2, sub=0x12): 55 78 00 08 30 4C 02 12. Обычно упадёт по правам — ловим и логируем. */
    // ================= подключение =================

    private boolean apiDumped = false;

    private volatile boolean connectBusy = false;

    /** Подключение к Car API в фоновом потоке: car.connect() ждёт сервис
     *  до 4 сек Thread.sleep'ами — на UI-потоке это вешало интерфейс. */
    private void connectWithRetry() {
        if (connectBusy) return;
        connectBusy = true;
        final boolean needDump = !apiDumped;
        new Thread(() -> {
          try {
            final boolean ok = car.connect(this);
            // v41: лёгкая подписка на живые состояния (режимы, подогревы) — кэш значений;
            // getProperty на этом ГУ протухает, onChangeEvent всегда свежий
            // v44_23: + климат-пропы и мгновенный тик по событию (убирает воспринимаемую задержку)
            car.stateListener = this::tickNow;
            final String sub = ok ? car.subscribe(P_DRIVE, P_EPS, P_REGEN, P_DEFROST,
                    P_AC, P_AUTO, P_RECIRC, P_PTC, P_DIR, P_HVAC_POWER) : null;
            final String err = car.lastError, api = car.activeApi;
            String dump = null;
            if (!ok && needDump) {
                dump = "--- DUMP BW STACK ---\n" + CarProps.dumpBwApi()
                        + "\n--- DUMP AOSP STACK ---\n" + CarProps.dumpCarApi();
            }
            final String dumpF = dump;
            handler.post(() -> {
                connectBusy = false;
                if (ok) {
                    tvNet.setText("Car API [" + api + "]: подключено");
                    log("Car API connected via " + api);
                    if (sub != null) log("v41: подписка состояний: " + sub);
                    // v45_7: reconnect = новый inputMgr; сбрасываем флаги фидов, иначе
                    // startKeyFeed/startDispFeed/applyModeKey делают ранний return по
                    // протухшему флагу и listener не регистрируется на новом manager.
                    keyFeedOn = false; dispFeedOn = false; wheelKeysFeedOn = false; callKeysFeedOn = false; fmamFeedOn = false;
                    if (keyIntercept) startKeyFeed();
                    else log("KEY LISTENER: перехват выключен — штатные клавиши звука/треков работают");
                    if (dispLaunch) startDispFeed();
                    applyWheelKeys(); // v45_14: перехват кнопок руля после подключения
                    applyCallKeys(); // v45_36: кнопки звонка после подключения (если наша звонилка ВКЛ)
                    applyFmAm(); // v45_41 (п.6): FM/AM после подключения
                } else {
                    keyFeedOn = false; // переподключение = новый manager, listener регистрируем заново
                    tvNet.setText("Car API: ошибка, повтор через 5с…");
                    log("connect failed: " + (err == null || err.isEmpty() ? "unknown" : err));
                    if (dumpF != null) {
                        apiDumped = true;
                        for (String line : dumpF.split("\n")) log(line);
                    }
                    handler.postDelayed(MainActivity.this::connectWithRetry, 5000);
                }
            });
          } finally { connectBusy = false; }
        }, "car-connect").start();
    }

    private static final String[] CAR_PERMS = {
            "android.car.permission.CAR_INFO",
            "android.car.permission.CAR_ENERGY",
            "android.car.permission.CAR_SPEED",
            "android.car.permission.CAR_MILEAGE",
            "android.car.permission.CAR_DYNAMICS_STATE",
            "android.car.permission.CAR_INSTRUMENT_CLUSTER_CONTROL",
            "android.car.permission.CAR_DISPLAY_IN_CLUSTER",
    };

    // ================= сервисные действия =================

    void dumpProps() {
        log("--- DUMP PROPS: собираю getPropertyList… ---");
        new Thread(() -> {
            String dump = car.dumpAllProps() + car.dumpHiddenProps();
            String path = "n/a";
            try {
                String ts = new SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(new Date());
                File f = new File(getExternalFilesDir(null), "snap_" + ts + ".txt");
                FileWriter w = new FileWriter(f, false);
                w.write("# iJoyDash " + appVersion + "\n");
                w.write(dump);
                w.close();
                path = f.getAbsolutePath();
            } catch (Throwable t) {
                log("dump write err: " + t.getMessage());
            }
            log("DUMP PROPS готов -> " + path);
            for (String line : dump.split("\n")) {
                if (line.contains("UNAVAIL") || line.contains("ERROR") || line.startsWith("property")) continue;
                if (line.length() > 4) log(line);
            }
        }).start();
    }

    void probeAll() {
        log("--- PROBE ALL (verbose) ---");
        new Thread(() -> {
            for (String line : car.dumpServices().split("\n")) log(line);
            for (CarProps.PropDef p : CarProps.PROBE_LIST) {
                log(String.format(Locale.US, "%-24s 0x%08X: %s", p.name, p.id, car.probeVerbose(p.id)));
            }
            log("--- INSTRUMENT INT32 0x21403120..4F ---");
            for (int id = 0x21403120; id <= 0x2140314F; id++) {
                String r = car.probeVerbose(id);
                if (!r.startsWith("null") && !r.startsWith("IllegalArgument"))
                    log(String.format(Locale.US, "%-24s 0x%08X: %s", PropNames.propName(id), id, r));
            }
            // контент (трек/телефон/навигация) не умещается в INT32 — проверяем банки типов
            int[][] ranges = {
                {0x21103120, 0x2110314F},  // STRING
                {0x21703120, 0x2170314F},  // BYTES
                {0x21413120, 0x2141314F},  // INT32_VEC
            };
            for (int[] rg : ranges) {
                int live = 0, denied = 0, absent = 0, unavail = 0;
                StringBuilder hits = new StringBuilder();
                for (int id = rg[0]; id <= rg[1]; id++) {
                    String r = car.probeVerbose(id);
                    if (r.startsWith("null") || r.startsWith("IllegalArgument")) { absent++; continue; }
                    if (r.startsWith("SecurityException")) { denied++; continue; }
                    if (r.startsWith("UNAVAILABLE")) { unavail++; continue; }
                    live++;
                    hits.append(String.format(Locale.US, "  0x%08X: %s\n", id, r));
                }
                log(String.format(Locale.US, "BANK 0x%08X..%08X: живых %d, молчит %d, нет права %d, нет в конфиге %d",
                        rg[0], rg[1], live, unavail, denied, absent));
                if (hits.length() > 0) for (String h : hits.toString().split("\n")) log(h);
            }
            // точечная проба известного контента приборки (cluster_api.tsv)
            log("--- CLUSTER контент (известные ID) ---");
            int[] content = {
                0x217001A0, 0x214001A2, 0x214001A3, 0x214001A4, 0x214001A5, 0x214001A6,
                0x214001A7, 0x214001A8, 0x214001A9, 0x214001AA, 0x214101A1, 0x214000E4,
                0x214068C1, 0x214068C2, 0x214068C3, 0x214068C4, 0x214068C5, 0x214068C6,
                0x214068C7, 0x214168C0, 0x214168C8, 0x217068C9, 0x217068CA,
                0x2170FFFB, 0x2140FFFA,
            };
            for (int id : content) {
                log(String.format(Locale.US, "%-28s 0x%08X: %s", PropNames.propName(id), id, car.probeVerbose(id)));
            }
            log("--- PROBE END ---");
        }).start();
    }

    private void uniWrite(String propText, String valueText, String areaText, boolean remote) {
        final String ps = propText == null ? "" : propText.trim();
        final String vs = valueText == null ? "" : valueText.trim();
        final String as = areaText == null ? "" : areaText.trim();
        new Thread(() -> {
            try {
                int propId = (int) Long.parseLong(ps.replace("0x", "").replace("0X", ""), 16);
                if (remote && !isRemotePropAllowed(propId)) {
                    log(String.format("REMOTE ЗАПИСЬ ОТКЛОНЕНА: 0x%08X (%s) вне белого списка",
                            propId, PropNames.propName(propId)));
                    return;
                }
                Integer area = as.isEmpty() ? null
                        : (int) Long.parseLong(as.replace("0x", "").replace("0X", ""), 16);
                int writeArea = area != null ? area : 0;
                int readArea = car.readAreaForWrite(propId, writeArea);
                String lower = vs.toLowerCase(Locale.ROOT);

                log(String.format("  было @0x%x: %s | status=%d",
                        readArea, fmtAny(car.getRaw(propId, readArea)), car.getStatus(propId, readArea)));

                if (lower.startsWith("bytes:")) {
                    byte[] value = parseHexBytes(vs.substring(6));
                    log(String.format("--- ЗАПИСЬ BYTES 0x%08X (%s) = %s @0x%x ---",
                            propId, PropNames.propName(propId), bytesHex(value), writeArea));
                    String r = area != null ? car.setBytesArea(propId, writeArea, value)
                            : car.setBytes(propId, value);
                    log("  setBytes -> " + r);
                } else if (lower.startsWith("float:") || vs.contains(".")) {
                    String fs = lower.startsWith("float:") ? vs.substring(6) : vs;
                    float value = Float.parseFloat(fs);
                    log(String.format(Locale.US, "--- ЗАПИСЬ FLOAT 0x%08X (%s) = %.2f @0x%x ---",
                            propId, PropNames.propName(propId), value, writeArea));
                    String r = area != null ? car.setFloatArea(propId, writeArea, value)
                            : car.setFloat(propId, value);
                    log("  setFloat -> " + r);
                } else if (vs.contains(",")) {  // массив: "5,1" -> int[]{5,1}
                    String[] parts = vs.split(",");
                    int[] arr = new int[parts.length];
                    for (int i = 0; i < parts.length; i++) arr[i] = Integer.parseInt(parts[i].trim());
                    log(String.format("--- ЗАПИСЬ[] 0x%08X (%s) = %s @0x%x ---",
                            propId, PropNames.propName(propId), vs, writeArea));
                    String r = car.setIntArray(propId, writeArea, arr);
                    log("  setIntArray -> " + r);
                } else {
                    int value = vs.startsWith("0x") || vs.startsWith("0X")
                            ? (int) Long.parseLong(vs.substring(2), 16)
                            : Integer.parseInt(vs);
                    log(String.format("--- ЗАПИСЬ INT 0x%08X (%s) = %d @0x%x ---",
                            propId, PropNames.propName(propId), value, writeArea));
                    String r = (area != null) ? car.setIntArea(propId, writeArea, value)
                            : car.setInt(propId, value);
                    log("  setInt -> " + r);
                }
                Thread.sleep(800);
                // CTRL_VOICE (0x8005/0x8031 и т.п.) только для записи; читаем физическую зону.
                log(String.format("  readback @0x%x: %s | status=%d",
                        readArea, fmtAny(car.getRaw(propId, readArea)), car.getStatus(propId, readArea)));
            } catch (Throwable t) {
                log("ЗАПИСЬ fail: " + t.getClass().getSimpleName() + ": " + t.getMessage());
            }
        }).start();
    }

    private static byte[] parseHexBytes(String hex) {
        String h = hex.replace("0x", "").replace("0X", "").replace(" ", "");
        if ((h.length() & 1) != 0) throw new IllegalArgumentException("BYTES hex должен иметь чётную длину");
        byte[] out = new byte[h.length() / 2];
        for (int i = 0; i < out.length; i++) out[i] = (byte) Integer.parseInt(h.substring(i * 2, i * 2 + 2), 16);
        return out;
    }

    private static String bytesHex(byte[] value) {
        StringBuilder sb = new StringBuilder("0x");
        for (byte b : value) sb.append(String.format(Locale.US, "%02X", b));
        return sb.toString();
    }


    // ================= сниффер событий =================
    private final Object sniffLock = new Object();
    private java.io.BufferedWriter sniffW;
    private String sniffPath;
    private volatile int sniffCount;
    volatile boolean sniffing;
    volatile boolean sniffToggling;
    private final java.util.HashSet<String> errSeen = new java.util.HashSet<>();

    /** Регистрация ~300 слушателей = сотни синхронных binder-вызовов — только в фоне (ревью D3). */
    void toggleSniff() {
        if (sniffToggling) { log("SNIFF: переключение уже идёт, подожди"); return; }
        sniffToggling = true;
        if (bSniff != null) {
            showSwitchState(bSniff, sniffing);
            bSniff.setEnabled(false);
        }
        log(sniffing ? "SNIFF: останавливаю…" : "SNIFF: запускаю в фоне (~1-2 с)…");
        new Thread(() -> toggleSniffBg(), "sniff-toggle").start();
    }

    private void toggleSniffBg() {
        try {
        if (!sniffing) {
            try {
                String ts = new SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(new Date());
                File f = new File(getExternalFilesDir(null), "sniff_" + ts + ".csv");
                sniffW = new java.io.BufferedWriter(new FileWriter(f));
                sniffW.write("ts_ms;prop;area;status;value\n");
                sniffPath = f.getAbsolutePath();
                sniffCount = 0;
                String r = car.startSniff(new CarProps.SniffCallback() {
                    @Override public void onEvent(int propId, String value, int status, int areaId) {
                        synchronized (sniffLock) {
                            if (sniffW == null) return;
                            try {
                                // v44_26: sniff в тех же часах даша, что rec/поездка (файлы сводятся по ts)
                                sniffW.write(DashClock.now() + ";0x"
                                        + String.format("%08X", propId) + ";0x"
                                        + Integer.toHexString(areaId) + ";" + status + ";" + value + "\n");
                            } catch (Throwable ignored) {}
                        }
                        sniffCount++;
                        if (sniffCount % 50 == 0) {
                            synchronized (sniffLock) {
                                try { if (sniffW != null) sniffW.flush(); } catch (Throwable ignored) {}
                            }
                        }
                        final String v = value;
                        final int id = propId;
                        handler.post(() -> logEvent(id, v));
                    }
                    @Override public void onError(int propId, int area) {
                        final String k = Integer.toHexString(propId) + " area " + area;
                        synchronized (errSeen) {
                            if (errSeen.contains(k)) return;
                            if (errSeen.size() > 512) errSeen.clear();
                            errSeen.add(k);
                        }
                        handler.post(() -> log("SNIFF onError: 0x" + k + " — подписка отвергнута"));
                    }
                });
                log("SNIFF: " + r);
                log("файл: " + sniffPath);
                if (!r.startsWith("OK")) {
                    synchronized (sniffLock) {
                        try { if (sniffW != null) { sniffW.flush(); sniffW.close(); } } catch (Throwable ignored) {}
                        sniffW = null;
                    }
                }
                sniffing = r.startsWith("OK");
            } catch (Throwable t) {
                log("sniff err: " + t.getMessage());
                // v44_8: writer мог открыться до броска — закрыть и обнулить, иначе утечка fd
                synchronized (sniffLock) {
                    try { if (sniffW != null) sniffW.close(); } catch (Throwable ignored) {}
                    sniffW = null;
                }
            }
        } else {
            car.stopSniff();
            synchronized (sniffLock) {
                try { if (sniffW != null) { sniffW.flush(); sniffW.close(); } } catch (Throwable ignored) {}
                sniffW = null;
            }
            sniffing = false;
            log("SNIFF stop. Событий: " + sniffCount + " -> " + sniffPath);
        }
        } finally {
            sniffToggling = false;
            handler.post(() -> {
                if (bSniff != null) {
                    showSwitchState(bSniff, sniffing);
                    bSniff.setEnabled(!sniffToggling);
                }
            });
        }
    }

    // ================= рекордер изменений (поллинг 200 мс) =================
    private static final long REC_MS = 200;
    /** v46_8: отдельный лок REC — раньше rec-поток держал общий sniffLock на все ~30
     *  binder-чтений каждые 200 мс, блокируя пишет sniff-событий. */
    private final Object recLock = new Object();
    private static final int[] REC_PROPS = {
            CarProps.PERF_VEHICLE_SPEED, CarProps.PERF_ODOMETER,
            CarProps.BW_MAINTAIN_CUSTOM, CarProps.BW_STEERING_ANGLE,
            CarProps.BW_UNIXTIME, CarProps.EV_BATTERY_LEVEL,
            CarProps.RANGE_REMAINING,
            // приборка: данные HudManager + команды + ответы — иначе тест приборки слепой (ревью C1)
            0x217001A0, 0x214001A2, 0x214001A3, 0x214101A1,
            0x21403120, 0x21403121, 0x21403122, 0x21403123,
            0x21403124, 0x21403125, 0x21403126,
            0x21403140, 0x21403141, 0x21403142, 0x21403144,
            0x21403146, 0x21403147, 0x21403148, 0x21403149,
            // v36: режимы и энергия MyCar + стёкла (первой зоной; остальные зоны — в сниффере)
            0x21405916, 0x214059A3, 0x214059A4, 0x214058F7, 0x214058F8, 0x13400BC0,
    };
    private java.io.BufferedWriter recW;
    private String recPath;
    private volatile int recRows;
    private volatile int lastFlushRows;
    volatile boolean recording;
    private final HashMap<Integer, String> recLast = new HashMap<>();

    private Thread recThread;

    /** REC-опрос в фоновом потоке: 7 binder-чтений каждые 200 мс — не место на UI. */
    private void startRecThread() {
        recThread = new Thread(() -> {
            while (recording && !Thread.currentThread().isInterrupted()) {
                long ts = DashClock.now();   // v44_25: ts записи в часах даша (как поездка)
                synchronized (recLock) {
                    if (recW != null) {
                        try {
                            for (int id : REC_PROPS) {
                                Object v = car.getRaw(id);
                                String s = v == null ? "null" : String.valueOf(v);
                                String prev = recLast.get(id);
                                if (!s.equals(prev)) {
                                    recLast.put(id, s);
                                    recW.write(ts + ";0x" + String.format("%08X", id) + ";" + s + "\n");
                                    recRows++;
                                }
                            }
                        } catch (Throwable ignored) {}
                    }
                }
                if (recRows - lastFlushRows >= 100) {
                    lastFlushRows = recRows;
                    synchronized (recLock) {
                        try { if (recW != null) recW.flush(); } catch (Throwable ignored) {}
                    }
                }
                try { Thread.sleep(REC_MS); } catch (InterruptedException e) { return; }
            }
        }, "rec-poll");
        recThread.setDaemon(true);
        recThread.start();
    }

    /** v46_8: marshaling на UI-поток — зовётся и из кнопки, и из REMOTE-команды (read-поток линка);
     *  внутри трогаем bRec/dotRec и стартуем поток. */
    void toggleRec() {
        if (android.os.Looper.myLooper() != android.os.Looper.getMainLooper()) { handler.post(this::toggleRec); return; }
        if (!recording) {
            try {
                String ts = new SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(new Date());
                File f = new File(getExternalFilesDir(null), "rec_" + ts + ".csv");
                recW = new java.io.BufferedWriter(new FileWriter(f));
                recW.write("ts_ms;prop;value\n");
                recPath = f.getAbsolutePath();
                recRows = 0;
                lastFlushRows = 0;
                recLast.clear();
                recording = true;
                recStartTs = SystemClock.elapsedRealtime();
                if (bRec != null) bRec.setText("Запись · 0:00");
                setDot(dotRec, C_RED, true);
                startRecThread();
                log("REC start (200мс, по изменению) -> " + recPath);
            } catch (Throwable t) {
                log("rec err: " + t.getMessage());
            }
        } else {
            recording = false;
            if (recThread != null) recThread.interrupt();
            synchronized (recLock) {
                try { if (recW != null) { recW.flush(); recW.close(); } } catch (Throwable ignored) {}
                recW = null;
            }
            if (bRec != null) bRec.setText("Запись изменений");
            setDot(dotRec, C_FAINT, false);
            log("REC stop. Строк: " + recRows + " -> " + recPath);
        }
        showSwitchState(bRec, recording);
    }

    // ================= CSV-лог (как в v13) =================

    private void writeCsv(Float socWh, Float rangeM, Float odoM, Float speedKmh, Float chargeKw, Boolean charging) {
        try {
            File f = new File(getExternalFilesDir(null), "ijoy_log.csv");
            boolean needHeader = !f.exists();
            FileWriter w = new FileWriter(f, true);
            if (needHeader) w.write("ts;soc_wh;range_m;odo_m;speed_kmh;charge_kw;charging\n");
            String ts;
            synchronized (fmt) { ts = fmt.format(new Date()); }
            w.write(String.format(Locale.US, "%s;%s;%s;%s;%s;%s;%s\n",
                    ts, n0(socWh), n(rangeM), n(odoM), n(speedKmh), n(chargeKw),
                    Boolean.TRUE.equals(charging) ? 1 : 0));
            w.close();
        } catch (Throwable t) {
            log("csv error: " + t.getMessage());
        }
    }

    private String n(Float v) { return v == null ? "" : String.format(Locale.US, "%.2f", v); }

    /** v40: целочисленное поле — null тоже «нет данных». */
    private static String n0(Float v) { return v == null ? "" : String.format(Locale.US, "%.0f", v); }

    /** v40: мёртвый EV-проп отдаёт 0.0 — на ходу это «нет данных», а не нулевая батарея. */
    private static Float nz(Float v) { return v != null && v > 0f ? v : null; }

    @Override
    protected void onResume() {
        super.onResume();
        activityResumed = true;   // v45_22: приложение на экране — MODE не прыгает на вкладку
        DashUpdate.get(this).setScreen(msg -> android.widget.Toast.makeText(this, msg,
                android.widget.Toast.LENGTH_LONG).show());
    }

    @Override
    protected void onPause() {
        super.onPause();
        activityResumed = false;   // v45_22: свернулись — MODE поднимает приложение
        DashUpdate.get(this).setScreen(null);
    }

    @Override protected void onDestroy() {
        destroyed = true;
        if (pollThread != null) pollThread.interrupt();
        if (recThread != null) recThread.interrupt();
        handler.removeCallbacksAndMessages(null);
        recording = false;
        if (trip != null) trip.shutdown();   // v45_5: исполнитель внутри TripSession
        tickExec.shutdownNow();   // v44_26: гасим событийные тики (иначе утечка потока на экземпляр)
        if (media != null) media.destroy();   // v45_1: слушатель сессий + callback контроллера
        car.stateListener = null;   // v44_27: binder-события после destroy не зовут tickNow
        // v44_8: binder-зачистка в фоне (не ANR-им UI на destroy); слушатели иначе живут до смерти binder'а
        final CarProps c = car;
        new Thread(() -> {
            c.stopSniff();
            c.stopKeyListener();
            c.stopWheelKeys();
            c.stopCallKeys();   // v45_36: кнопки звонка
            c.stopFmAmKeys();   // v45_41 (п.6): FM/AM
            c.disconnect();
        }, "shutdown-binder").start();
        if (LinkService.uiHost == this) LinkService.uiHost = null;
        setStockMediaUi(true);   // v45_18: при выходе возвращаем штатный media-UI
        if (car != null) { car.stopDispLaunch(); }   // v46_8: DISP-прокси unregisterAll не трогал
        if (gps != null) gps.stop();                  // v46_8: LocationManager держал listener → утечка Activity
        if (phoneCenter != null) phoneCenter.close(); // v46_8: BT profile-прокси
        if (btSettings != null) btSettings.close();   // v46_8: диалог BT (receiver + A2DP-прокси)
        synchronized (sniffLock) {
            try { if (sniffW != null) { sniffW.flush(); sniffW.close(); } } catch (Throwable ignored) {}
            sniffW = null;
        }
        synchronized (recLock) {
            try { if (recW != null) { recW.flush(); recW.close(); } } catch (Throwable ignored) {}
            recW = null;
        }
        super.onDestroy();
    }
}
