package com.vinnineo.ijoydash;

import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.drawable.GradientDrawable;
import android.media.MediaMetadata;
import android.media.browse.MediaBrowser;
import android.media.session.MediaController;
import android.media.session.MediaSessionManager;
import android.media.session.PlaybackState;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.graphics.Typeface;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;

/** v45_1: МЕДИА — единая оболочка над штатными источниками.
 *  Звук/сервисы штатные: com.bw.source (BT/радио MediaBrowserService) и com.bw.musicservice (USB).
 *  Переключение = startService с extra bw.audio.source.PLAYBACKSTATE.ACTION=4 (play): сервис берёт
 *  аудио-фокус с меткой источника, MCU роутит канал. Текущий канал = CarAudioManager.getSourceChannel
 *  (reflection, классы bw.car.* живут в classes2.dex, на этапе компиляции недоступны).
 *  «Сейчас играет» = MediaSessionManager.getActiveSessions (MEDIA_CONTENT_CONTROL, платформенная подпись):
 *  метаданные/транспорт/прогресс любой активной сессии, включая штатные. */
public class MediaCenter {

    public interface Log { void log(String s); }

    // v45_5: палитра из colors.xml (единый источник с XML-вёрсткой)
    private int C_PANEL2, C_LINE, C_CYAN, C_TEXT, C_DIM, C_FAINT, C_MINT;
    private final int onArtPanel, onArtText, onArtDim, onArtAccent, onArtMint;

    private static final String PKG_SOURCE = "com.bw.source";
    private static final String PKG_USB    = "com.bw.musicservice";
    private static final String SVC_BT    = "com.bw.source.bluetooth.BluetoothMediaService";
    private static final String SVC_RADIO = "com.bw.source.radio.RadioService";
    private static final String SVC_USB   = "com.bw.musicservice.BwMusicService";
    private static final String EXTRA_ACTION = "bw.audio.source.PLAYBACKSTATE.ACTION";
    private static final long ACT_PLAY = 4;

    private final Context ctx;
    private final CarProps car;
    private final Log logger;
    private final Handler ui = new Handler(Looper.getMainLooper());

    private Button srcBt, srcRadio, srcUsb;
    private ImageView bPlay, usbPlay;
    private boolean showingPause;
    // v46_6 (п.перемотка): длительность трека с телефона (0 — неизвестно) для абсолютного seek ползунка
    private long phoneDurMs;
    private long phonePosMs = -1, phonePositionReceivedAt;
    private double phoneSpeed;
    private boolean phonePlaying;
    private String phoneTrackKey;
    private ImageView art;
    private TextView tvTitle, tvArtist, tvAlbum, tvTag, tvPos, tvDur, tvBtState, tvBtConn, tvBtDev;
    private SeekBar progress;
    private boolean userSeeking;   // v46_1: ползунок перемотки
    private Seek pendingSeek;
    private static final long SEEK_TIMEOUT_MS = 3500;

    private static final class Seek {
        final Object session;
        final String track;
        final long startedAt, target;
        final int slider;

        Seek(Object session, String track, long startedAt, long target, int slider) {
            this.session = session;
            this.track = track;
            this.startedAt = startedAt;
            this.target = target;
            this.slider = slider;
        }
    }

    private MediaSessionManager msm;
    private ComponentName cn;
    private final MediaSessionManager.OnActiveSessionsChangedListener sessionsListener = this::onSessionsChanged;
    private List<MediaController> controllers = new ArrayList<>();
    private MediaController primary;
    private final MediaController.Callback cb = new MediaController.Callback() {
        @Override public void onMetadataChanged(MediaMetadata metadata) { ui.post(() -> renderNowPlaying()); }
        @Override public void onPlaybackStateChanged(PlaybackState state) { ui.post(() -> renderNowPlaying()); }
        @Override public void onSessionDestroyed() { ui.post(() -> refreshSessions()); }
    };

    private Object audioMgr;
    private Method mGetSourceChannel;
    private final android.util.SparseArray<String> channelNames = new android.util.SparseArray<>();
    private int lastChannel = Integer.MIN_VALUE;
    private boolean destroyed;

    // v45_2: радио-панель (car_radio, reflection; колбэк-класс недоступен компиляции — поллинг)
    private ViewGroup nowGroup;   // v45_38: FrameLayout (обложка фоном)
    private LinearLayout radioGroup;
    private TextView tvFreq, tvUnit, tvBand, tvPs, tvRt, tvRadioStatus;
    private LinearLayout presetGrid;   // v45_21: динамические пресеты (все слоты MCU)
    private TextView presetLab;        // v45_28: счётчик станций в заголовке сетки
    private Button bRadioSave;   // v45_12 (ревью P4): гасим без настроенной станции
    private Button bScan;        // v45_22: СКАН ↔ СТОП
    private volatile boolean scanRunning;   // v45_22: свой цикл поиска с записью пресетов
    private volatile int scanFound;
    // v45_24 (А1): поколение запуска — поток старого СКАНа не гасит новый после СТОП
    private final java.util.concurrent.atomic.AtomicInteger scanGen = new java.util.concurrent.atomic.AtomicInteger();
    private String scanResultText;
    private long scanResultUntil;
    // v45_24 (А2): наличие USB-флешки (проверка раз в 2 с в tick)
    private boolean usbPresent;
    private boolean usbWarned;
    private long lastUsbCheck;
    // v45_24 (А3): страховка протухшего выбора источника
    private long selNoSessionSince;
    // v45_26 (п.6): реальное состояние линка компаньона (extras сессии протухают)
    private boolean phoneLinkOn;
    private String phoneLinkName;
    // v45_37/38: очередь + «нравится» ЯМ — в now-playing BT (п.6), не в BT-блоке
    private android.widget.ImageView bBtLike;
    private android.widget.ImageView bMainLike;   // v45_41 (п.3): сердечко на ГЛАВНОЙ
    private TextView tvBtQueueLab;
    private ScrollView svBtQueue;
    private LinearLayout btQueueRows;
    private View btQueueCol;
    private org.json.JSONArray phoneQueue;
    private int queueCurrent = -1, queueTotal = 0, queueUpcoming = 0;
    private Boolean phoneLiked;
    private String lastQueueSig = "";
    // v45_38 (п.7): карточка ТЕЛЕФОН — заряд/сеть/сигнал/модель/версия компаньона
    private TextView tvPhoneBat, tvPhoneNet, tvPhoneVer;
    private int phoneBatLevel = -1;
    private boolean phoneCharging;
    private String phoneNet = "", phoneModel = "", phoneVer = "";
    private int phoneSignal = -1;
    // v45_26 (п.11): выбранный слот + признак ручной подстройки
    private int selectedSlot = -1;
    private boolean manualTuned;
    // v45_27: прошивка НЕ выставляет isTuned (метод возвращает константу 0), а автопоиск
    // складывает станции в список программ, не в пресеты (дамп 18.12: 18/0).
    // «Настроено» = текущая частота есть в списке программ; результат скана = список программ.
    private final List<Object> programs = new ArrayList<>();
    private String lastGridSig = "";
    private boolean seekActive;
    private int seekLastCh = -1;
    private long seekStableSince;
    private String phoneLinkAddress;
    private String phoneLinkVer;   // v45_30: версия компаньона из hello
    private int lastPresetCount = -1;
    private Object radioMgr;
    private boolean radioAm;
    private double freqDiv = 1000.0;   // канал → МГц (из BandConfig: kHz или Hz)
    private final List<Object> presets = new ArrayList<>();
    private int presetPollCtr;
    private boolean presetsDirty = true;
    private String lastFreqShown = "";
    private String rdsPsKey = "android.hardware.radio.metadata.RDS_PS";
    private String rdsRtKey = "android.hardware.radio.metadata.RDS_RT";

    // v45_3: USB-браузер (MediaBrowser → BwMusicService) + компактный now-playing
    private LinearLayout usbGroup, usbRows;
    private TextView tvUsbTitle, tvUsbArtist, tvUsbPath, tvUsbCount;
    private Button usbBack;
    private MediaBrowser usbBrowser;
    private MediaBrowser.SubscriptionCallback usbSubCb;
    private final ArrayList<String> usbStack = new ArrayList<>();
    private String usbParent = "/";

    // v45_6: подтверждение переключения + последний источник + видимость вкладки
    private String pendingLabel;
    private int sourceRequest;
    private int stockUiRequest;
    private boolean sourceRequestedByPhone;
    private boolean restoredLast, tabVisible;
    // v45_9: выбранный тапом источник — панель показываем СРАЗУ (никакого молчаливого игнора);
    // сбрасывается при смене канала, чтобы снова следовать фактическому источнику.
    private String selSource;
    private boolean audioWarned;

    /** v45_6: хост для фолбэк-переключения (штатный сорс-экран) и возврата нашего МЕДИА. */
    public interface Host {
        void openStockSource(String actionOrPackage);
        void bringMediaToFront();
        // v45_24 (А6): управление штатным media-UI на время фолбэка
        void setStockMediaUi(boolean enabled);
        void restoreStockMediaUi();
        // v45_37: очередь/«нравится» — команда компаньону и проверка его caps
        void phoneSend(org.json.JSONObject msg);
        boolean phoneHasCap(String cap);
    }
    private final Host host;

    public MediaCenter(Context ctx, CarProps car, Log logger, Host host) {
        this.ctx = ctx; this.car = car; this.logger = logger; this.host = host;
        onArtPanel = ctx.getColor(R.color.on_art_panel);
        onArtText = ctx.getColor(R.color.on_art_text);
        onArtDim = ctx.getColor(R.color.on_art_dim);
        onArtAccent = ctx.getColor(R.color.on_art_accent);
        onArtMint = ctx.getColor(R.color.on_art_mint);
    }

    public void attach(View page) {
        Palette palette = Palette.get();
        C_PANEL2 = palette.panel2; C_LINE = palette.line;
        C_CYAN = palette.cyan; C_TEXT = palette.text;
        C_DIM = palette.dim; C_FAINT = palette.faint;
        C_MINT = palette.mint;
        showingPause = false;
        userSeeking = false;
        lastQueueSig = "";
        lastGridSig = "";
        lastFreqShown = "";
        presetsDirty = true;
        srcBt = (Button) page.findViewById(R.id.media_src_bt);
        srcRadio = (Button) page.findViewById(R.id.media_src_radio);
        srcUsb = (Button) page.findViewById(R.id.media_src_usb);
        bPlay = page.findViewById(R.id.media_play);
        bPlay.setColorFilter(onArtAccent);
        art = (ImageView) page.findViewById(R.id.media_art);
        tvTitle = (TextView) page.findViewById(R.id.media_title);
        tvArtist = (TextView) page.findViewById(R.id.media_artist);
        tvAlbum = (TextView) page.findViewById(R.id.media_album);
        tvTag = (TextView) page.findViewById(R.id.media_tag);
        tvPos = (TextView) page.findViewById(R.id.media_pos);
        tvDur = (TextView) page.findViewById(R.id.media_dur);
        tvBtState = (TextView) page.findViewById(R.id.media_bt_state);
        tvBtConn = (TextView) page.findViewById(R.id.media_bt_conn);
        tvBtDev = (TextView) page.findViewById(R.id.media_bt_dev);
        // v45_38 (п.7): карточка ТЕЛЕФОН
        tvPhoneBat = (TextView) page.findViewById(R.id.media_phone_bat);
        tvPhoneNet = (TextView) page.findViewById(R.id.media_phone_net);
        tvPhoneVer = (TextView) page.findViewById(R.id.media_phone_ver);
        // v45_37/38: «нравится» + очередь — в now-playing BT (п.6)
        bBtLike = (android.widget.ImageView) page.findViewById(R.id.media_bt_like);
        tvBtQueueLab = (TextView) page.findViewById(R.id.media_bt_queue_lab);
        svBtQueue = (ScrollView) page.findViewById(R.id.media_bt_queue_scroll);
        btQueueRows = (LinearLayout) page.findViewById(R.id.media_bt_queue_rows);
        btQueueCol = page.findViewById(R.id.bt_queue_col);
        bBtLike.setOnClickListener(v -> {
            try { host.phoneSend(new org.json.JSONObject().put("t", "like_toggle")); }
            catch (Throwable ignored) {}
        });
        progress = (SeekBar) page.findViewById(R.id.media_progress);
        // v46_1 (п.4): перемотка ползунком — seekTo по отпусканию
        progress.setOnSeekBarChangeListener(new android.widget.SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(android.widget.SeekBar sb, int p, boolean fromUser) {
                if (!fromUser) return;
                long duration = progressDuration(activeForSource(), usePhonePlayer());
                if (duration > 0) tvPos.setText(fmtMs(duration * p / 1000));
                if (!userSeeking) seek(p);
            }
            @Override public void onStartTrackingTouch(android.widget.SeekBar sb) { userSeeking = true; }
            @Override public void onStopTrackingTouch(android.widget.SeekBar sb) {
                userSeeking = false;
                seek(sb.getProgress());
            }
        });

        srcBt.setOnClickListener(v -> requestSource("BT"));
        srcRadio.setOnClickListener(v -> requestSource("РАДИО"));
        srcUsb.setOnClickListener(v -> requestSource("USB"));
        wireSkip(page, R.id.media_prev, "prev");
        bPlay.setOnClickListener(v -> transport("playpause"));
        wireSkip(page, R.id.media_next, "next");

        nowGroup = (ViewGroup) page.findViewById(R.id.media_now_group);
        radioGroup = (LinearLayout) page.findViewById(R.id.media_radio_group);
        tvFreq = (TextView) page.findViewById(R.id.media_radio_freq);
        tvUnit = (TextView) page.findViewById(R.id.media_radio_unit);
        tvBand = (TextView) page.findViewById(R.id.media_radio_band);
        tvPs = (TextView) page.findViewById(R.id.media_radio_ps);
        tvRt = (TextView) page.findViewById(R.id.media_radio_rt);
        tvRadioStatus = (TextView) page.findViewById(R.id.media_radio_status);
        presetGrid = (LinearLayout) page.findViewById(R.id.media_preset_grid);
        presetLab = (TextView) page.findViewById(R.id.media_preset_lab);
        page.findViewById(R.id.media_radio_step_down).setOnClickListener(v -> radioOp("stepBackward", "ШАГ −"));
        page.findViewById(R.id.media_radio_step_up).setOnClickListener(v -> radioOp("stepForward", "ШАГ +"));
        // v45_27: долгий тап ШАГ = поиск соседней станции (как штатный долгий тап ◀◀/▶▶)
        page.findViewById(R.id.media_radio_step_down).setOnLongClickListener(v -> { radioSeek(false); return true; });
        page.findViewById(R.id.media_radio_step_up).setOnLongClickListener(v -> { radioSeek(true); return true; });
        page.findViewById(R.id.media_radio_slot_down).setOnClickListener(v -> radioOp("programBackward", "СЛОТ −"));
        page.findViewById(R.id.media_radio_slot_up).setOnClickListener(v -> radioOp("programForward", "СЛОТ +"));
        bScan = (Button) page.findViewById(R.id.media_radio_scan);
        bScan.setText(scanRunning ? "Стоп" : "Скан");
        bScan.setOnClickListener(v -> scanAutoStore());
        page.findViewById(R.id.media_radio_band_switch).setOnClickListener(v -> { radioOp("switchBand", "FM/AM"); presetsDirty = true; });
        bRadioSave = (Button) page.findViewById(R.id.media_radio_save);
        bRadioSave.setOnClickListener(v -> savePresetToSlot());

        usbGroup = (LinearLayout) page.findViewById(R.id.media_usb_group);
        usbRows = (LinearLayout) page.findViewById(R.id.media_usb_rows);
        tvUsbTitle = (TextView) page.findViewById(R.id.media_usb_title);
        tvUsbArtist = (TextView) page.findViewById(R.id.media_usb_artist);
        tvUsbPath = (TextView) page.findViewById(R.id.media_usb_path);
        tvUsbCount = (TextView) page.findViewById(R.id.media_usb_count);
        usbPlay = page.findViewById(R.id.media_usb_play);
        usbPlay.setColorFilter(onArtAccent);
        usbBack = (Button) page.findViewById(R.id.media_usb_back);
        wireSkip(page, R.id.media_usb_prev, "prev");
        usbPlay.setOnClickListener(v -> transport("playpause"));
        wireSkip(page, R.id.media_usb_next, "next");
        usbBack.setOnClickListener(v -> usbNavigateBack());
    }

    public void init() {
        cn = new ComponentName(ctx, MainActivity.class);
        msm = (MediaSessionManager) ctx.getSystemService(Context.MEDIA_SESSION_SERVICE);
        try {
            msm.addOnActiveSessionsChangedListener(sessionsListener, cn, ui);
            refreshSessions();
        } catch (SecurityException e) {
            logger.log("МЕДИА: нет доступа к сессиям (MEDIA_CONTENT_CONTROL): " + e.getMessage());
        }
        refreshViews();
    }

    void refreshViews() {
        renderNowPlaying();
        renderBt();
        renderChannel();
    }

    /** Вызывается из тика MainActivity, когда вкладка МЕДИА активна. */
    public void tick() {
        if (destroyed) return;
        if (!car.isConnected()) {
            audioMgr = null; mGetSourceChannel = null; radioMgr = null;
            if (lastChannel != -1) { lastChannel = -1; renderChannel(); }
        } else {
            if (audioMgr == null) {
                audioMgr = car.audioManager();
                if (audioMgr != null) {
                    audioWarned = false;
                    try { mGetSourceChannel = audioMgr.getClass().getMethod("getSourceChannel"); }
                    catch (Throwable t) { logger.log("МЕДИА: getSourceChannel: " + t); }
                    loadChannelNames();
                    logger.log("МЕДИА: аудио-менеджер подключён (сервис 'audio'), карта каналов=" + channelNames.size());
                } else if (!audioWarned) {
                    audioWarned = true;
                    logger.log("МЕДИА: аудио-менеджер null — канал не читается (сервис 'audio' недоступен?)");
                }
            }
            if (mGetSourceChannel != null) {
                try {
                    int ch = (Integer) mGetSourceChannel.invoke(audioMgr);
                    if (ch != lastChannel) {
                        lastChannel = ch;
                        // v45_24 (А3): выбор не сбрасываем на транзитных каналах (звонок/нави/TTS…)
                        // и внутри MEDIA (BT и USB — один канал); сброс только при смене настоящего источника
                        String n = channelNames.get(ch);
                        if (selSource != null && !isTransientChannel(n) && !expectFor(selSource).equals(n)) {
                            selSource = null;
                        }
                        selNoSessionSince = 0;
                        renderChannel();
                    }
                } catch (Throwable ignored) {}
            }
            // v45_24 (А3): протухший выбор — на MEDIA у выбранного источника нет сессии >5 с,
            // подтверждение переключения не идёт, а другой источник играет → следуем факту
            if ("MEDIA".equals(channelNames.get(lastChannel)) && selSource != null && pendingLabel == null) {
                if (activeForSource() != null) {
                    selNoSessionSince = 0;
                } else {
                    long nowE = SystemClock.elapsedRealtime();
                    if (selNoSessionSince == 0) selNoSessionSince = nowE;
                    else if (nowE - selNoSessionSince > 5000) {
                        String other = "USB".equals(selSource) ? PKG_SOURCE : PKG_USB;
                        for (MediaController c : controllers) {
                            if (other.equals(c.getPackageName()) && isPlaying(c)) {
                                logger.log("МЕДИА: выбор " + selSource + " протух (нет сессии 5 с) — сброс");
                                selSource = null;
                                selNoSessionSince = 0;
                                renderChannel();
                                renderNowPlaying();
                                break;
                            }
                        }
                    }
                }
            }
            // v45_6: при первом подключении восстанавливаем последний источник владельца
            if (!restoredLast && channelNames.size() > 0) {
                restoredLast = true;
                String saved = ctx.getSharedPreferences("ijoydash", 0).getString("media_last_source", null);
                if ("AUX".equals(saved)) saved = "BT";   // v45_12 (ревью P4): AUX убран — не оставляем без подсветки
                // v46_8: замер USB ПРЯМО ЗДЕСЬ — раньше блок шёл выше первого замера в tick(),
                // usbPresent ещё false → сохранённый USB гасился навсегда
                if ("USB".equals(saved)) {
                    boolean now = checkUsbStorage();
                    if (now != usbPresent) { usbPresent = now; logger.log("USB: носитель " + (now ? "вставлен" : "вынут")); }
                    if (!now) saved = null;   // v45_24 (А2): без флешки USB не восстанавливаем
                }
                if (saved != null && sourceRequest == 0 && !expectFor(saved).equals(channelNames.get(lastChannel))) {
                    logger.log("МЕДИА: восстановление источника " + saved);
                    requestSource(saved);
                }
            }
            if (isRadioChannel()) {
                if (radioMgr == null) {
                    radioMgr = car.radioManager();
                    if (radioMgr != null) { loadRdsKeys(); enableRds(); }
                }
                if (radioMgr != null) pollRadio();
            }
        }
        // v45_24 (А2): наличие флешки — раз в 2 с, независимо от связи Car API
        long nowU = SystemClock.elapsedRealtime();
        if (nowU - lastUsbCheck >= 2000) {
            lastUsbCheck = nowU;
            boolean present = checkUsbStorage();
            if (present != usbPresent) {
                usbPresent = present;
                logger.log("USB: носитель " + (present ? "вставлен" : "вынут"));
                renderChannel();
            }
        }
        renderProgress();
        renderBt();
    }

    /** v45_24 (А3): транзитные каналы — не настоящие источники, выбор не сбрасываем.
     *  v46_8: + TVAV/AVOFF (ТВ-тунер/аудио-офф — те же транзитные, не источник владельца). */
    private static boolean isTransientChannel(String n) {
        return "CALL".equals(n) || "GIS".equals(n) || "TTS".equals(n) || "WARNING".equals(n)
                || "VOICE".equals(n) || "TBOX".equals(n) || "TVAV".equals(n) || "AVOFF".equals(n);
    }

    /** v45_24 (А2): флешка = том не /storage/emulated (штатный BwMusicService проверяет так же:
     *  StorageManager.getStorageVolumes, пути /storage/udisk…; system uid — reflection доступен). */
    private boolean checkUsbStorage() {
        try {
            android.os.storage.StorageManager sm =
                    (android.os.storage.StorageManager) ctx.getSystemService(Context.STORAGE_SERVICE);
            if (sm == null) return false;
            for (android.os.storage.StorageVolume v : sm.getStorageVolumes()) {
                String path;
                try { path = (String) v.getClass().getMethod("getPath").invoke(v); }
                catch (Throwable t) { path = v.toString(); }
                if (path == null) continue;
                if (path.startsWith("/storage/emulated") || path.startsWith("/storage/self")) continue;
                return true;
            }
        } catch (Throwable t) {
            if (!usbWarned) { usbWarned = true; logger.log("USB: StorageManager: " + t); }
        }
        return false;
    }

    private boolean isRadioChannel() {
        return "RADIO".equals(channelNames.get(lastChannel));
    }

    /** v45_4: ушли с вкладки МЕДИА — снимаем подписку браузера (звук играет штатный сервис). */
    public void onTabHidden() {
        tabVisible = false;
        disconnectUsb();
    }

    /** v45_4: вернулись на вкладку — переоценка источника + переподключение браузера.
     *  Одного tick() мало: renderChannel зовётся только при СМЕНЕ канала, а канал тот же. */
    public void onTabShown() {
        tabVisible = true;
        if (!destroyed) renderChannel();
    }

    public void destroy() {
        destroyed = true;
        scanRunning = false;   // v45_22: поток скана видит флаг и завершается
        scanGen.incrementAndGet();   // v45_24 (А1): посты старого потока после destroy не выполняются
        try { if (msm != null) msm.removeOnActiveSessionsChangedListener(sessionsListener); } catch (Throwable ignored) {}
        setPrimary(null);
        disconnectUsb();
        ui.removeCallbacksAndMessages(null);   // v46_8: отложенные посты (presets/scan/restore) не переживают destroy
    }

    // ================= источники =================

    /** v45_6: команда + подтверждение по каналу; если не переключился — штатный сорс-путь. */
    /** v45_11: выбор источника извне (перехват кнопки радио 1033 → наше МЕДИА + радио). */
    public void selectSource(String label) { requestSource(label); }

    public void selectPhoneSource(String label) {
        if (phoneLinkOn && "BT".equals(label)) requestSource(label, true);
    }

    // ---- v45_15: сводка медиа для ГЛАВНОЙ ----
    // v45_22: источник определяется по сессиям, а не по «первой попавшейся»:
    // USB-сессия играет → USB; иначе играющий BT-хаб → BT; иначе наличие USB-сессии.
    /** v46_6 (п.перемотка): длительность BT-трека с телефона для ползунка ГУ (0 — неизвестно). */
    private String phoneTitle, phoneArtist;

    void setPhoneMusic(String title, String artist, String key, long durMs, long posMs, double speed, boolean playing) {
        phoneTitle = cleanMetadata(title);
        phoneArtist = cleanMetadata(artist);
        phoneTrackKey = key.isEmpty() ? title + "|" + artist : key;
        phoneDurMs = durMs;
        phonePosMs = posMs;
        phoneSpeed = playing && Double.isFinite(speed) ? speed : 0;
        phonePositionReceivedAt = SystemClock.elapsedRealtime();
        phonePlaying = playing;
        renderNowPlaying();
    }

    private String currentSourceLabel() {
        if (selSource != null) return selSource;
        String n = channelNames.get(lastChannel);
        if ("RADIO".equals(n)) return "РАДИО";
        if ("MEDIA".equals(n)) {
            boolean usbPlaying = false, usbAny = false, btPlaying = false;
            for (MediaController c : controllers) {
                if (PKG_USB.equals(c.getPackageName())) { usbAny = true; if (isPlaying(c)) usbPlaying = true; }
                else if (isBluetoothSession(c) && isPlaying(c)) btPlaying = true;
            }
            if (usbPlaying) return "USB";
            if (btPlaying) return "BT";
            if (usbAny) return "USB";
        }
        return "BT";
    }

    /** v45_22: сессия ТОЛЬКО текущего источника (USB → musicservice, BT → хаб com.bw.source).
     *  Без этого после переключения на USB висели трек/обложка от BT (поле 17.12, п.2/5). */
    private MediaController activeForSource() {
        String s = currentSourceLabel();
        if ("РАДИО".equals(s)) return null;
        return mediaSession("BT".equals(s));
    }

    private MediaController mediaSession(boolean bt) {
        MediaController first = null;
        for (MediaController c : controllers)
            if (bt ? isBluetoothSession(c) : PKG_USB.equals(c.getPackageName())) {
                if (isPlaying(c)) return c;
                if (first == null) first = c;
            }
        return first;
    }

    private static boolean isBluetoothSession(MediaController c) {
        if (!PKG_SOURCE.equals(c.getPackageName())) return false;
        android.os.Bundle extras = c.getExtras();
        // Штатный BluetoothMediaService публикует этот ключ даже до подключения телефона.
        return extras != null && extras.containsKey(BluetoothAdapter.EXTRA_CONNECTION_STATE);
    }
    public int mainSourceIcon() {
        String s = currentSourceLabel();
        return "РАДИО".equals(s) ? IconView.RADIO : "USB".equals(s) ? IconView.USB : IconView.BT;
    }
    /** v45_19: MODE — переключение источников по кругу, БЕЗ перехода на вкладку. */
    public void cycleSource() {
        String cur = currentSourceLabel();
        // v45_21: обратное направление — BT → РАДИО → USB → BT (по просьбе владельца)
        String next = "РАДИО".equals(cur) ? "USB" : "USB".equals(cur) ? "BT" : "РАДИО";
        // v45_24 (А2): без флешки USB пропускаем — BT → РАДИО → BT
        if ("USB".equals(next) && !usbPresent) next = "BT";
        logger.log("MODE: источник " + cur + " → " + next);
        requestSource(next);
    }

    public String mainInfo() {
        String n = channelNames.get(lastChannel);
        if ("RADIO".equals(n) || "РАДИО".equals(currentSourceLabel())) {
            String f = lastFreqShown.isEmpty() ? "—" : lastFreqShown;
            return f + " " + (radioAm ? "кГц" : "МГц") + (tvPs != null && tvPs.length() > 0 ? " · " + tvPs.getText() : "");
        }
        MediaController c = activeForSource();
        MediaMetadata m = c != null ? c.getMetadata() : null;
        boolean bt = phoneLinkOn && "BT".equals(currentSourceLabel());
        String title = trackLabel(m, MediaMetadata.METADATA_KEY_TITLE, MediaMetadata.METADATA_KEY_DISPLAY_TITLE,
                bt ? phoneTitle : null);
        String artist = trackLabel(m, MediaMetadata.METADATA_KEY_ARTIST, MediaMetadata.METADATA_KEY_ALBUM_ARTIST,
                bt ? phoneArtist : null);
        return title != null ? title + (artist != null ? " — " + artist : "")
                : c != null ? "Нет данных о треке" : "Ничего не играет";
    }

    /** v45_22: обложка текущего источника: BT — с телефона (phoneArt), USB — из сессии, радио — нет. */
    public Bitmap mainArt() {
        String s = currentSourceLabel();
        if ("BT".equals(s)) {
            if (phoneArt != null) return phoneArt;
            MediaController c = activeForSource();
            return artBitmap(c);
        }
        if ("USB".equals(s)) return artBitmap(activeForSource());
        return null;
    }

    private static Bitmap artBitmap(MediaController c) {
        if (c == null) return null;
        MediaMetadata m = c.getMetadata();
        if (m == null) return null;
        Bitmap b = m.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART);
        if (b == null) b = m.getBitmap(MediaMetadata.METADATA_KEY_ART);
        if (b == null) b = m.getBitmap(MediaMetadata.METADATA_KEY_DISPLAY_ICON);
        return b;
    }

    /** v45_13: обложка с телефона-компаньона (AVRCP её не шлёт).
     *  v45_22: phoneArt показывается ТОЛЬКО на BT — на USB/радио обложка телефона не висит. */
    private Bitmap phoneArt;
    public void setPhoneArt(Bitmap bmp) {
        if (destroyed || bmp == null) return;
        phoneArt = bmp;
        if (art != null && "BT".equals(currentSourceLabel())) {
            art.setScaleType(ImageView.ScaleType.CENTER_CROP);
            art.setImageBitmap(bmp);
        }
    }

    /** v45_24 (А5): сменился трек / телефон отключился — старая обложка не висит. */
    public void clearPhoneArt() {
        phoneArt = null;
        if (!destroyed && art != null && "BT".equals(currentSourceLabel())) renderNowPlaying();
    }

    private void requestSource(String label) {
        requestSource(label, false);
    }

    private void requestSource(String label, boolean fromPhone) {
        if (destroyed) return;
        // v45_24 (А2): без флешки USB не переключаем (кнопка неактивна, MODE пропускает)
        if ("USB".equals(label) && !usbPresent) {
            logger.log("МЕДИА: USB — нет носителя, переключение пропускаю");
            return;
        }
        // v45_9: сразу показываем панель выбранного источника (видимый отклик, не игнор).
        selSource = label;
        sourceRequestedByPhone = fromPhone;
        int request = ++sourceRequest;
        pendingSeek = null;
        pendingLabel = label;
        selNoSessionSince = 0;
        manualTuned = false;   // v45_26 (п.11): смена источника сбрасывает ручную подстройку
        if (!"РАДИО".equals(label)) scanRunning = false;   // v45_22: ушли с радио — поиск стоп
        // v45_22: сразу пересобираем now-playing под новый источник — без хвостов старого
        pickPrimary();
        renderChannel();
        renderNowPlaying();
        switch (label) {
            case "BT": sendSource(SVC_BT, label, request, false); break;
            case "РАДИО": sendSource(SVC_RADIO, label, request, false); radioPlay(); break;
            case "USB": sendSource(SVC_USB, label, request, false); break;
            default: pendingLabel = null;
        }
    }

    private static String expectFor(String label) {
        switch (label) {
            case "РАДИО": return "RADIO";
            default: return "MEDIA";   // BT и USB — канал MEDIA
        }
    }

    private void sendSource(String service, String label, int request, boolean retry) {
        // v45_7: пакет = пакет приложения-хоста, НЕ префикс класса сервиса.
        // BT/RADIO/AUX живут в com.bw.source, USB — в com.bw.musicservice.
        // (баг с 45_1: substring до последней точки давал несуществующий пакет
        //  com.bw.source.bluetooth/.radio/.auxin → startService не находил сервис)
        String pkg = SVC_USB.equals(service) ? PKG_USB : PKG_SOURCE;
        Intent i = new Intent();
        i.setComponent(new ComponentName(pkg, service));
        i.putExtra(EXTRA_ACTION, ACT_PLAY);
        try {
            ComponentName cn = ctx.startService(i);
            logger.log("МЕДИА: " + label + " → play-команда pkg=" + pkg + " svc=" + service
                    + " startService=" + cn + " (канал до=" + channelLabel(lastChannel) + ")");
            ui.postDelayed(() -> confirmSource(request, retry), retry ? 5000 : 3500);
        } catch (Throwable t) {
            logger.log("МЕДИА: " + label + " FAIL startService: " + t);
            if ("BT".equals(label) && !retry) ui.postDelayed(() -> confirmSource(request, false), 1500);
            else {
                pendingLabel = null;
                fallbackSource(label, request);
            }
        }
    }

    private boolean sourceConfirmed(String label) {
        if (!expectFor(label).equals(channelNames.get(lastChannel))) return false;
        if (!"BT".equals(label)) return true;
        MediaController session = mediaSession(true);
        return session != null && isPlaying(session);
    }

    private void confirmSource(int request, boolean retry) {
        if (destroyed || request != sourceRequest || pendingLabel == null) return;
        String label = pendingLabel;
        String channel = channelNames.get(lastChannel);
        if (sourceConfirmed(label)) {
            rememberSource(label);
        } else if ("BT".equals(label) && !retry && !isTransientChannel(channel)) {
            logger.log("МЕДИА: BT пока не получил аудиофокус — повторяю штатный Play");
            sendSource(SVC_BT, label, request, true);
            return;
        } else {
            logger.log("МЕДИА: " + label + " не подтверждён (канал " + channel + ")");
            if (!isTransientChannel(channel) && (!"BT".equals(label) || phonePlaying || !expectFor(label).equals(channel))) {
                fallbackSource(label, request);
            }
        }
        pendingLabel = null;
    }

    private void rememberSource(String label) {
        ctx.getSharedPreferences("ijoydash", 0).edit().putString("media_last_source", label).apply();
        logger.log("МЕДИА: " + label + " подтверждён");
    }

    /** Фолбэк: штатный сорс-интент (как StandbyService.startRadioApp), затем возврат нашего МЕДИА. */
    private void fallbackSource(String label, int request) {
        if (host == null) return;
        String target;
        switch (label) {
            case "РАДИО": target = "com.bw.intent.action.RADIO"; break;
            case "BT": target = "com.bw.intent.action.BTAUDIO"; break;
            case "USB":
                // v45_9: у BwMusicService нет launcher-активности (мёртвый launch-интент).
                // Не открываем штатный экран — USB-панель уже показана с честным «нет носителя».
                logger.log("МЕДИА: USB — носителя нет, остаёмся на пустой USB-панели");
                return;
            default: logger.log("МЕДИА: " + label + " — штатного пути нет"); return;
        }
        logger.log("МЕДИА: фолбэк " + target);
        // v45_24 (А6): пока MODE ВКЛ, штатный экран отключён и интент принять некому —
        // на время фолбэка включаем компонент, после возврата нашего МЕДИА возвращаем состояние
        stockUiRequest = request;
        host.setStockMediaUi(true);
        host.openStockSource(target);
        // v45_24 (А6): media_last_source пишем ТОЛЬКО после подтверждения канала
        ui.postDelayed(() -> {
            if (!destroyed && request == sourceRequest && sourceConfirmed(label)) rememberSource(label);
        }, 2500);
        ui.postDelayed(() -> {
            if (destroyed || stockUiRequest != request) return;
            if (request == sourceRequest) host.bringMediaToFront();
            host.restoreStockMediaUi();
        }, 1500);
    }

    /** Радио: дополнительно play() тюнера (штатный CarRadioManager), если сервис сам не заиграет. */
    private void radioPlay() {
        Object rm = car.radioManager();
        if (rm == null) return;
        try {
            rm.getClass().getMethod("play").invoke(rm);
            logger.log("МЕДИА: car_radio.play() OK");
        } catch (Throwable t) {
            logger.log("МЕДИА: car_radio.play(): " + t);
        }
    }

    private void loadChannelNames() {
        if (channelNames.size() > 0) return;
        try {
            Class<?> sc = Class.forName("bw.car.audio.CarAudioSource$SourceChannel");
            Field ch = sc.getField("channel");
            Object[] consts = sc.getEnumConstants();
            if (consts != null) {
                for (Object o : consts) channelNames.put(ch.getInt(o), ((Enum<?>) o).name());
            } else {
                for (Field f : sc.getDeclaredFields()) {
                    if (f.getType() == sc) {
                        f.setAccessible(true);
                        Object o = f.get(null);
                        if (o != null) channelNames.put(ch.getInt(o), f.getName());
                    }
                }
            }
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < channelNames.size(); i++)
                sb.append(channelNames.keyAt(i)).append('=').append(channelNames.valueAt(i)).append(' ');
            logger.log("МЕДИА: карта каналов [" + sb.toString().trim() + "]");
        } catch (Throwable t) {
            logger.log("МЕДИА: SourceChannel map: " + t);
        }
    }

    /** v45_26 (п.16): служебная строка канал/сессии — для статус-строки ДЕБАГ. */
    public String channelInfo() {
        return "канал: " + channelLabel(lastChannel) + " · сессий: " + controllers.size();
    }

    private String channelLabel(int ch) {
        String n = channelNames.get(ch);
        if (n == null) return ch < 0 ? "—" : "канал " + ch;
        switch (n) {
            case "RADIO": return "РАДИО";
            case "MEDIA": return "МЕДИА (BT/USB)";
            case "AUX": return "AUX";
            case "CALL": return "ЗВОНОК";
            case "GIS": return "НАВИГАЦИЯ";
            case "TTS": return "TTS";
            case "WARNING": return "ПРЕДУПРЕЖДЕНИЕ";
            case "TBOX": return "ТЕЛЕМАТИКА";
            case "TVAV": return "TV/AV";
            case "VOICE": return "ГОЛОС";
            case "AVOFF": return "AV ВЫКЛ";
            default: return n;
        }
    }

    private void renderChannel() {
        String n = channelNames.get(lastChannel);
        boolean media = "MEDIA".equals(n);
        boolean usbSession = media && primary != null && PKG_USB.equals(primary.getPackageName());
        // v45_9: подсветка и панель по ВЫБРАННОМУ тапом источнику (сразу), иначе по каналу.
        String sel = selSource != null ? selSource
                : "RADIO".equals(n) ? "РАДИО" : usbSession ? "USB" : "BT";
        setSrc(srcRadio, "РАДИО".equals(sel));
        setSrc(srcBt, "BT".equals(sel));
        setSrc(srcUsb, "USB".equals(sel));
        // v45_24 (А2): нет флешки — кнопка USB неактивна (тусклый текст, тап не сработает)
        srcUsb.setEnabled(usbPresent);
        if (!usbPresent) srcUsb.setTextColor(onArtDim);
        boolean radio = "РАДИО".equals(sel);
        boolean usb = "USB".equals(sel);
        nowGroup.setVisibility(!radio && !usb ? View.VISIBLE : View.GONE);
        radioGroup.setVisibility(radio ? View.VISIBLE : View.GONE);
        usbGroup.setVisibility(usb ? View.VISIBLE : View.GONE);
        if (radio) { presetsDirty = true; lastFreqShown = ""; }
        if (usb) {
            // v45_24 (А2): флешку вынули при выбранном USB — панель остаётся с «нет носителя»
            if (!usbPresent) {
                disconnectUsb();
                tvUsbPath.setText("нет носителя");
                tvUsbCount.setText("вставьте флешку");
                tvUsbTitle.setText("ничего не играет");
                tvUsbArtist.setText("—");
            } else if (tabVisible) connectUsb();
        } else disconnectUsb();
    }

    private void setSrc(Button b, boolean on) {
        // v45_41 (п.2): полупрозрачные поверх обложки всего блока
        b.setBackgroundDrawable(roundRect((onArtPanel & 0x00FFFFFF) | 0x66000000,
                on ? onArtAccent : 0x8097A9B6, dp(6)));
        b.setTextColor(on ? onArtAccent : onArtText);
    }

    // ================= сессии =================

    private void onSessionsChanged(List<MediaController> list) {
        if (destroyed) return;
        controllers = list != null ? list : new ArrayList<>();
        pickPrimary();
        renderChannel();
        renderNowPlaying();
    }

    private void refreshSessions() {
        if (destroyed || msm == null) return;
        try {
            controllers = msm.getActiveSessions(cn);
        } catch (SecurityException e) {
            controllers = new ArrayList<>();
        }
        pickPrimary();
        renderChannel();
        renderNowPlaying();
    }

    /** Приоритет: сессия текущего источника → играющая сессия штатного хаба → любая играющая → первая. */
    private void pickPrimary() {
        MediaController pick = activeForSource();
        if (pick == null)
            for (MediaController c : controllers)
                if (isPlaying(c) && PKG_SOURCE.equals(c.getPackageName())) { pick = c; break; }
        if (pick == null)
            for (MediaController c : controllers)
                if (isPlaying(c)) { pick = c; break; }
        if (pick == null)
            for (MediaController c : controllers)
                if (PKG_SOURCE.equals(c.getPackageName()) || PKG_USB.equals(c.getPackageName())) { pick = c; break; }
        if (pick == null && !controllers.isEmpty()) pick = controllers.get(0);
        setPrimary(pick);
    }

    private static boolean isPlaying(MediaController c) {
        PlaybackState s = c.getPlaybackState();
        return s != null && s.getState() == PlaybackState.STATE_PLAYING;
    }

    private void setPrimary(MediaController c) {
        if (sameSession(primary, c)) return;
        if (primary != null) { try { primary.unregisterCallback(cb); } catch (Throwable ignored) {} }
        primary = c;
        if (primary != null) { try { primary.registerCallback(cb, ui); } catch (Throwable ignored) {} }
    }

    /** getActiveSessions может вернуть новые обёртки той же сессии — сравниваем binder токена
     *  (Token.asBinder скрыт из публичного API, reflection; системное приложение освобождено). */
    private static boolean sameSession(MediaController a, MediaController b) {
        if (a == b) return true;
        if (a == null || b == null) return false;
        try {
            Object ta = a.getSessionToken(), tb = b.getSessionToken();
            Method m = ta.getClass().getMethod("asBinder");
            return m.invoke(ta) == m.invoke(tb);
        } catch (Throwable t) {
            return false;
        }
    }

    private void wireSkip(View page, int id, String command) {
        ImageView button = page.findViewById(id);
        button.setColorFilter(onArtText);
        button.setOnClickListener(v -> transport(command));
    }

    private void showPlaybackAction(boolean playing) {
        if (showingPause == playing) return;
        showingPause = playing;
        int icon = playing ? R.drawable.ic_dash_pause : R.drawable.ic_dash_play;
        String label = playing ? "Пауза" : "Воспроизвести";
        bPlay.setImageResource(icon);
        bPlay.setContentDescription(label);
        usbPlay.setImageResource(icon);
        usbPlay.setContentDescription(label);
    }

    // ================= сейчас играет =================

    private void renderNowPlaying() {
        if (destroyed) return;
        // v45_22: рисуем сессию ТЕКУЩЕГО источника, а не «primary вообще» —
        // иначе на USB висят трек/обложка BT (поле 17.12).
        MediaController c = activeForSource();
        boolean bt = phoneLinkOn && "BT".equals(currentSourceLabel());
        if (c == null) {
            tvTitle.setText(bt && phoneTitle != null ? phoneTitle : "Ничего не играет");
            tvArtist.setText(bt && phoneArtist != null ? phoneArtist : "—");
            tvAlbum.setText("");
            tvTag.setText("источник: " + channelLabel(lastChannel));
            showArt(bt ? phoneArt : null);
            showPlaybackAction(bt && phonePlaying);
            tvUsbTitle.setText("ничего не играет");
            tvUsbArtist.setText("—");
            renderProgress();
            return;
        }
        MediaMetadata m = c.getMetadata();
        String title = trackLabel(m, MediaMetadata.METADATA_KEY_TITLE, MediaMetadata.METADATA_KEY_DISPLAY_TITLE,
                bt ? phoneTitle : null);
        String artist = trackLabel(m, MediaMetadata.METADATA_KEY_ARTIST, MediaMetadata.METADATA_KEY_ALBUM_ARTIST,
                bt ? phoneArtist : null);
        String album = m != null ? cleanMetadata(m.getString(MediaMetadata.METADATA_KEY_ALBUM)) : null;
        Bitmap bmp = artBitmap(c);
        if (bmp == null && phoneArt != null && "BT".equals(currentSourceLabel())) bmp = phoneArt;
        tvTitle.setText(title != null ? title : "Нет данных о треке");
        tvArtist.setText(artist != null && !artist.isEmpty() ? artist : "—");
        tvAlbum.setText(album != null ? album : "");
        showArt(bmp);
        tvTag.setText("источник: " + channelLabel(lastChannel));   // v45_12 (ревью P4): пакет — только в диагностике
        PlaybackState s = c.getPlaybackState();
        showPlaybackAction(s != null && s.getState() == PlaybackState.STATE_PLAYING);
        tvUsbTitle.setText(title != null ? title : "Нет данных о треке");
        tvUsbArtist.setText(artist != null && !artist.isEmpty() ? artist : "—");
        renderProgress();
    }

    private void showArt(Bitmap bitmap) {
        art.setScaleType(bitmap != null ? ImageView.ScaleType.CENTER_CROP : ImageView.ScaleType.CENTER_INSIDE);
        if (bitmap != null) art.setImageBitmap(bitmap);
        else art.setImageResource(R.drawable.ic_media_note);
    }

    private static String cleanMetadata(String text) {
        return text == null || text.trim().isEmpty() || "Not Provided".equalsIgnoreCase(text.trim()) ? null : text;
    }

    private static String trackLabel(MediaMetadata metadata, String primary, String secondary, String fallback) {
        if (metadata == null) return fallback;
        String label = cleanMetadata(metadata.getString(primary));
        if (label == null) label = cleanMetadata(metadata.getString(secondary));
        return label != null ? label : fallback;
    }

    private boolean usePhonePlayer() { return phoneLinkOn && "BT".equals(currentSourceLabel()); }

    private long progressDuration(MediaController c, boolean phone) {
        if (phone && phoneDurMs > 0) return phoneDurMs;
        MediaMetadata m = c != null ? c.getMetadata() : null;
        return m != null ? m.getLong(MediaMetadata.METADATA_KEY_DURATION) : 0;
    }

    private String progressTrack(MediaController c, boolean phone) {
        if (phone && phoneTrackKey != null) return phoneTrackKey;
        if (c == null) return null;
        MediaMetadata m = c.getMetadata();
        return m == null ? null : m.getString(MediaMetadata.METADATA_KEY_MEDIA_ID) + "|"
                + m.getString(MediaMetadata.METADATA_KEY_TITLE) + "|" + m.getString(MediaMetadata.METADATA_KEY_ARTIST);
    }

    private void seek(int slider) {
        MediaController c = activeForSource();
        boolean phone = usePhonePlayer();
        if (!phone && c == null) return;
        long now = SystemClock.elapsedRealtime();
        long duration = progressDuration(c, phone);
        long offset = (slider - 500L) * 30;
        PlaybackState state = c != null ? c.getPlaybackState() : null;
        long pos = position(state, phone, now);
        long target = duration > 0 ? duration * slider / 1000 : pos >= 0 ? Math.max(0, pos + offset) : -1;
        try {
            if (phone) {
                host.phoneSend(new org.json.JSONObject().put("t", duration > 0 ? "seek_to" : "seek_rel")
                        .put("pos", duration > 0 ? target : offset));
            } else if (target >= 0) {
                c.getTransportControls().seekTo(target);
            } else {
                renderProgress();
                return;
            }
            pendingSeek = new Seek(phone ? phoneLinkAddress : c.getSessionToken(), progressTrack(c, phone), now, target, slider);
        } catch (Exception e) {
            pendingSeek = null;
            logger.log("МЕДИА: не удалось отправить перемотку");
        }
        renderProgress();
    }

    private long position(PlaybackState state, boolean phone, long now) {
        if (phone && phonePosMs >= 0) {
            return Math.max(0, phonePosMs + (long) (phoneSpeed * (now - phonePositionReceivedAt)));
        }
        if (state == null || state.getPosition() < 0) return -1;
        long pos = state.getPosition();
        long updatedAt = state.getLastPositionUpdateTime();
        if (state.getState() == PlaybackState.STATE_PLAYING && updatedAt > 0) {
            pos += (long) (Math.max(0, now - updatedAt) * state.getPlaybackSpeed());
        }
        return Math.max(0, pos);
    }

    private void renderProgress() {
        if (destroyed || userSeeking) return;
        MediaController c = activeForSource();
        boolean phone = usePhonePlayer();
        PlaybackState state = c != null ? c.getPlaybackState() : null;
        long now = SystemClock.elapsedRealtime();
        long pos = position(state, phone, now);
        long duration = progressDuration(c, phone);
        if (duration > 0) pos = Math.min(duration, pos);
        progress.setEnabled(c != null || (phone && phoneTrackKey != null));
        if (pendingSeek != null) {
            Seek seek = pendingSeek;
            Object session = phone ? phoneLinkAddress : c != null ? c.getSessionToken() : null;
            long sampledAt = phone && phonePosMs >= 0 ? phonePositionReceivedAt
                    : state != null ? state.getLastPositionUpdateTime() : 0;
            // Сверяем сам сэмпл, а не позицию, достроенную от устаревшего сэмпла.
            long sampledPos = phone && phonePosMs >= 0 ? phonePosMs : state != null ? state.getPosition() : -1;
            long age = now - seek.startedAt;
            long sampleDelay = Math.max(0, sampledAt - seek.startedAt);
            double speed = phone && phonePosMs >= 0 ? phoneSpeed
                    : state != null && state.getState() == PlaybackState.STATE_PLAYING ? state.getPlaybackSpeed() : 0;
            long projected = seek.target + (long) (sampleDelay * speed);
            if (duration > 0) projected = Math.min(duration, projected);
            boolean confirmed = sampledAt >= seek.startedAt && sampledPos >= 0 && seek.target >= 0
                    && sampledPos >= Math.min(seek.target, projected) - 750
                    && sampledPos <= Math.max(seek.target, projected) + 750;
            if (!Objects.equals(seek.session, session) || !Objects.equals(seek.track, progressTrack(c, phone))
                    || age >= SEEK_TIMEOUT_MS || confirmed) {
                pendingSeek = null;
            }
        }
        progress.setProgress(pendingSeek != null ? pendingSeek.slider
                : duration > 0 ? (int) (1000 * Math.max(0, pos) / duration) : progress.isEnabled() ? 500 : 0);
        if (pendingSeek != null && pendingSeek.target >= 0) pos = pendingSeek.target;
        tvPos.setText(pos >= 0 ? fmtMs(pos) : "—");
        tvDur.setText(duration > 0 ? fmtMs(duration) : "—");
    }

    private void transport(String what) {
        // v45_22: транспорт управляет сессией ТЕКУЩЕГО источника (на USB — USB, не BT)
        MediaController c = activeForSource();
        if (c == null) { logger.log("МЕДИА: транспорт — нет сессии источника " + currentSourceLabel()); return; }
        MediaController.TransportControls t = c.getTransportControls();
        PlaybackState s = c.getPlaybackState();
        boolean playing = s != null && s.getState() == PlaybackState.STATE_PLAYING;
        switch (what) {
            case "prev": t.skipToPrevious(); logger.log("МЕДИА: prev → " + c.getPackageName()); break;
            case "next": t.skipToNext(); logger.log("МЕДИА: next → " + c.getPackageName()); break;
            default:
                if (playing) { t.pause(); logger.log("МЕДИА: pause → " + c.getPackageName()); }
                else { t.play(); logger.log("МЕДИА: play → " + c.getPackageName()); }
        }
        ui.postDelayed(this::renderNowPlaying, 300);
    }

    // ================= Bluetooth =================

    private void renderBt() {
        if (destroyed) return;
        BluetoothAdapter a = BluetoothAdapter.getDefaultAdapter();
        if (a == null) {
            tvBtState.setText("BT недоступен");
            tvBtState.setTextColor(C_FAINT);
            tvBtConn.setText("Телефон: —");
            tvBtDev.setVisibility(View.GONE);
            return;
        }
        // v45_38 (п.7): карточка ТЕЛЕФОН — состояние линка + модель, ниже заряд/сеть/версия
        tvBtState.setText(phoneLinkOn ? "На связи" : (a.isEnabled() ? "Нет связи" : "Bluetooth выключен"));
        tvBtState.setTextColor(phoneLinkOn ? C_MINT : C_DIM);
        String shown = phoneModel != null && !phoneModel.isEmpty() ? phoneModel : phoneLinkName;
        // v46_8: getBondedDevices() один раз на весь метод (было два binder-вызова)
        Set<BluetoothDevice> bonded = null;
        try {
            bonded = a.getBondedDevices();
            if (bonded != null && phoneLinkOn && phoneLinkAddress != null)
                for (BluetoothDevice d : bonded) {
                    if (phoneLinkAddress.equals(d.getAddress()) && d.getName() != null) {
                        shown = d.getName();
                        break;
                    }
                }
        } catch (Throwable ignored) {}
        tvBtConn.setText(shown != null && !shown.isEmpty() ? shown : "Телефон: —");
        tvBtConn.setTextColor(phoneLinkOn ? C_TEXT : C_DIM);
        // v45_41 (п.5): подключённый телефон уже показан выше — не дублируем его в «пары»
        StringBuilder devs = new StringBuilder();
        try {
            if (bonded != null) for (BluetoothDevice d : bonded) {
                if (phoneLinkAddress != null && phoneLinkAddress.equals(d.getAddress())) continue;
                if (devs.length() > 0) devs.append(", ");
                devs.append(d.getName() != null ? d.getName() : d.getAddress());
            }
        } catch (Throwable ignored) {}
        tvBtDev.setText(devs.length() > 0 ? "Сопряжённые устройства: " + devs : "");
        tvBtDev.setVisibility(devs.length() > 0 ? View.VISIBLE : View.GONE);
        renderPhoneInfo();
        renderBtLike();
        renderBtQueue();
    }

    // ================= v45_38 (п.7): карточка ТЕЛЕФОН =================

    /** Сводка о телефоне от компаньона (phone_info): заряд/сеть/сигнал/модель/версия. */
    public void setPhoneInfo(org.json.JSONObject j) {
        if (j == null) return;
        if (j.has("level")) { phoneBatLevel = j.optInt("level", -1); phoneCharging = j.optBoolean("charging"); }
        if (j.has("net")) phoneNet = j.optString("net", "");
        if (j.has("signal")) phoneSignal = j.optInt("signal", -1);
        if (j.has("model")) phoneModel = j.optString("model", "");
        if (j.has("ver")) phoneVer = j.optString("ver", "");
        if (!destroyed) renderBt();   // renderBt сам зовёт renderPhoneInfo — иначе двойной рендер
    }

    /** Заряд из отдельного bat-сообщения (legacy-компаньон без phone_info). */
    public void setPhoneBattery(int level, boolean charging) {
        phoneBatLevel = level;
        phoneCharging = charging;
        if (!destroyed) renderPhoneInfo();
    }

    private void renderPhoneInfo() {
        if (tvPhoneBat == null) return;
        if (phoneBatLevel >= 0) {
            tvPhoneBat.setText("Заряд " + phoneBatLevel + "%" + (phoneCharging ? " · зарядка" : ""));
            tvPhoneBat.setTextColor(phoneCharging ? C_MINT : C_TEXT);
        } else {
            tvPhoneBat.setText("Заряд: —");
            tvPhoneBat.setTextColor(C_DIM);
        }
        String net = phoneNet != null && !phoneNet.isEmpty() ? phoneNet : "—";
        String sig = phoneSignal >= 0 ? " · сигнал " + phoneSignal + "/4" : "";
        tvPhoneNet.setText("Сеть: " + net + sig);
        String ver = phoneVer != null && !phoneVer.isEmpty() ? phoneVer
                : (phoneLinkVer != null && !phoneLinkVer.isEmpty() ? phoneLinkVer : "—");
        tvPhoneVer.setText("Компаньон: " + ver);
    }

    // ================= v45_37/38: «нравится» + очередь (now-playing BT) =================

    /** Очередь играющего плейлиста от компаньона (items[id,title,artist], current/total/upcoming). */
    public void setPhoneQueue(org.json.JSONArray items, int current, int total, int upcoming) {
        lastQueueSig = "";
        phoneQueue = items;
        queueCurrent = current;
        queueTotal = total;
        queueUpcoming = upcoming;
        if (!destroyed) renderBtQueue();
    }

    /** «Нравится» текущего трека: true/false, null — приложение не сообщает. */
    public void setPhoneLikeState(Boolean liked) {
        phoneLiked = liked;
        if (!destroyed) renderBtLike();
    }

    /** v45_41 (п.3): кнопка «нравится» на ГЛАВНОЙ (MainActivity передаёт после inflation). */
    public void setMainLike(android.widget.ImageView b) {
        bMainLike = b;
        if (b != null) b.setOnClickListener(v -> {
            try { host.phoneSend(new org.json.JSONObject().put("t", "like_toggle")); }
            catch (Throwable ignored) {}
        });
        if (!destroyed) renderBtLike();
    }

    private void renderBtLike() {
        boolean avail = phoneLinkOn && host.phoneHasCap("like");
        styleLike(bBtLike, avail);
        styleLike(bMainLike, avail);
    }

    private void styleLike(android.widget.ImageView b, boolean avail) {
        if (b == null) return;
        b.setVisibility(avail ? View.VISIBLE : View.GONE);
        if (!avail) return;
        // v46_3: ImageView + centerInside — сердце ровно по центру кнопки
        int res = phoneLiked != null && phoneLiked ? R.drawable.ic_heart_filled : R.drawable.ic_heart_outline;
        int tint = b == bBtLike ? (Boolean.TRUE.equals(phoneLiked) ? onArtMint : onArtDim)
                : phoneLiked == null ? C_FAINT : (phoneLiked ? C_MINT : C_DIM);
        b.setImageResource(res);
        b.setColorFilter(tint);
    }

    private void renderBtQueue() {
        if (btQueueRows == null) return;
        boolean avail = phoneLinkOn && host.phoneHasCap("queue");
        // v45_38 (п.6): очередь — колонка справа в now-playing BT
        if (btQueueCol != null) btQueueCol.setVisibility(avail ? View.VISIBLE : View.GONE);
        if (!avail) return;
        tvBtQueueLab.setText("Очередь · " + queueTotal + (queueUpcoming > 0 ? ", дальше " + queueUpcoming : ""));
        // пересобираем только при изменении сигнатуры (не каждый тик) — тап не срывается
        String sig = queueTotal + ":" + queueCurrent + ":" + (phoneQueue != null ? phoneQueue.length() : 0);
        if (sig.equals(lastQueueSig)) return;
        lastQueueSig = sig;
        btQueueRows.removeAllViews();
        int n = phoneQueue != null ? phoneQueue.length() : 0;
        if (n == 0) {
            TextView empty = new TextView(ctx);
            empty.setText(phoneQueue == null ? "Ожидаем очередь с телефона" : "Очередь пуста");
            empty.setTextColor(onArtDim);
            empty.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 12);
            empty.setPadding(0, dp(4), 0, dp(4));
            btQueueRows.addView(empty);
            return;
        }
        final android.view.View[] curRow = {null};
        for (int i = 0; i < n; i++) {
            org.json.JSONObject it = phoneQueue.optJSONObject(i);
            if (it == null) continue;
            final long id = it.optLong("id");
            String title = it.optString("title", "?");
            String artist = it.optString("artist", "");
            boolean cur = i == queueCurrent;
            LinearLayout row = new LinearLayout(ctx);
            if (cur) curRow[0] = row;
            row.setOrientation(LinearLayout.VERTICAL);
            row.setPadding(dp(8), dp(6), dp(8), dp(6));
            android.graphics.drawable.GradientDrawable g = new android.graphics.drawable.GradientDrawable();
            // v45_43: полупрозрачные строки поверх обложки — читаемо, не «выбиваются»
            g.setColor((onArtPanel & 0x00FFFFFF) | (cur ? 0xE6000000 : 0xB3000000));
            g.setCornerRadius(dp(8));
            g.setStroke(dp(1), cur ? onArtAccent : 0x8097A9B6);
            row.setBackgroundDrawable(g);
            row.setForeground(ctx.getDrawable(R.drawable.press_overlay));
            row.setClickable(true);
            TextView t = new TextView(ctx);
            t.setText((cur ? "▶ " : "") + (i + 1) + ". " + title);
            t.setTextColor(cur ? onArtAccent : onArtText);
            t.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 13);
            t.setTypeface(android.graphics.Typeface.DEFAULT, cur ? android.graphics.Typeface.BOLD : android.graphics.Typeface.NORMAL);
            t.setSingleLine(true);
            t.setEllipsize(android.text.TextUtils.TruncateAt.END);
            row.addView(t);
            if (!artist.isEmpty()) {
                TextView a = new TextView(ctx);
                a.setText(artist);
                a.setTextColor(onArtDim);
                a.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 11);
                a.setSingleLine(true);
                a.setEllipsize(android.text.TextUtils.TruncateAt.END);
                row.addView(a);
            }
            row.setOnClickListener(v -> {
                try { host.phoneSend(new org.json.JSONObject().put("t", "skip_to").put("id", id)); }
                catch (Throwable ignored) {}
            });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.bottomMargin = dp(4);
            btQueueRows.addView(row, lp);
        }
        // v45_41 (п.1): текущий трек всегда в фокусе — скроллим к нему после раскладки
        if (curRow[0] != null && svBtQueue != null) {
            final android.view.View r = curRow[0];
            svBtQueue.post(() -> svBtQueue.smoothScrollTo(0, Math.max(0, r.getTop() - dp(8))));
        }
    }

    // ================= радио (v45_2) =================

    /** v45_26 (п.6): MainActivity сообщает реальное состояние линка компаньона. */
    public void setPhoneLink(boolean connected, String name, String address, String peerVer) {
        phoneLinkOn = connected;
        phoneLinkName = name;
        phoneLinkAddress = address;
        phoneLinkVer = peerVer;
        if (!connected) {
            if (sourceRequestedByPhone) {
                ++sourceRequest;
                pendingLabel = null;
                sourceRequestedByPhone = false;
            }
            phoneTitle = null;
            phoneArtist = null;
            phoneTrackKey = null;
            phoneDurMs = 0;
            phonePosMs = -1;
            phonePlaying = false;
            phoneBatLevel = -1;
            phoneSignal = -1;
            phoneNet = phoneModel = phoneVer = "";
            phoneQueue = null;
            phoneLiked = null;
            queueCurrent = -1;
            queueTotal = queueUpcoming = 0;
            lastQueueSig = "";
        }
        if (!destroyed) {
            renderBt();
            renderProgress();
        }
    }

    /** Reflection-вызов по имени + совместимым аргументам (bw.car.* компиляции недоступны).
     *  v46_8: кэш найденных Method — pollRadio идёт ~1 вызов/с по каждому имени. */
    private static final java.util.concurrent.ConcurrentHashMap<String, Method> callCache =
            new java.util.concurrent.ConcurrentHashMap<>();
    private static Object call(Object o, String name, Object... args) throws Exception {
        StringBuilder key = new StringBuilder(o.getClass().getName()).append('#').append(name);
        for (Object a : args) key.append('#').append(a == null ? "n" : a.getClass().getName());
        String k = key.toString();
        Method hit = callCache.get(k);
        if (hit != null) return hit.invoke(o, args);
        for (Method m : o.getClass().getMethods()) {
            if (!m.getName().equals(name)) continue;
            Class<?>[] pt = m.getParameterTypes();
            if (pt.length != args.length) continue;
            boolean ok = true;
            for (int i = 0; i < args.length; i++) {
                if (args[i] == null) continue;
                Class<?> want = pt[i].isPrimitive() ? wrapperOf(pt[i]) : pt[i];
                if (!want.isAssignableFrom(args[i].getClass())) { ok = false; break; }
            }
            if (ok) { callCache.put(k, m); return m.invoke(o, args); }
        }
        throw new NoSuchMethodException(name);
    }

    private static Class<?> wrapperOf(Class<?> p) {
        if (p == boolean.class) return Boolean.class;
        if (p == int.class) return Integer.class;
        if (p == long.class) return Long.class;
        if (p == float.class) return Float.class;
        if (p == double.class) return Double.class;
        return p;
    }

    /** v45_6: RDS-свитчи тюнера могли быть выключены — включаем (как в штатных настройках). */
    private void enableRds() {
        try {
            boolean rds = (Boolean) call(radioMgr, "getRdsSwitch");
            boolean ps = (Boolean) call(radioMgr, "getRdsPsSwitch");
            boolean rt = (Boolean) call(radioMgr, "getRdsRtSwitch");
            logger.log("РАДИО: RDS свитчи rds=" + rds + " ps=" + ps + " rt=" + rt);
            if (!rds) call(radioMgr, "setRdsSwitch", true);
            if (!ps) call(radioMgr, "setRdsPsSwitch", true);
            if (!rt) call(radioMgr, "setRdsRtSwitch", true);
        } catch (Throwable t) {
            logger.log("РАДИО: RDS свитчи FAIL " + t);
        }
    }

    private void radioOp(String op, String label) {
        if (radioMgr == null) radioMgr = car.radioManager();
        if (radioMgr == null) { logger.log("РАДИО: " + label + " — нет связи Car API"); return; }
        try {
            call(radioMgr, op);
            logger.log("РАДИО: " + label + " OK");
            if (op.startsWith("step")) manualTuned = true;   // v45_27: шаг мгновенный, это не поиск
        } catch (Throwable t) { logger.log("РАДИО: " + label + " FAIL " + t); }
    }

    /** v45_27: долгий тап ШАГ± = поиск соседней станции; конец по стабилизации частоты. */
    private void radioSeek(boolean forward) {
        if (radioMgr == null) radioMgr = car.radioManager();
        if (radioMgr == null) { logger.log("РАДИО: поиск — нет связи Car API"); return; }
        try {
            call(radioMgr, forward ? "seekForward" : "seekBackward");
            seekActive = true;
            manualTuned = false;
            seekLastCh = -1;
            seekStableSince = SystemClock.elapsedRealtime();
            logger.log("РАДИО: поиск " + (forward ? "вперёд" : "назад"));
        } catch (Throwable t) { logger.log("РАДИО: поиск FAIL " + t); }
    }

    /** v45_27: список программ — источник истины о найденных станциях. */
    private void refreshPrograms() {
        try {
            Object pl = call(radioMgr, "getProgramList");
            programs.clear();
            if (pl instanceof List) programs.addAll((List<?>) pl);
        } catch (Throwable ignored) {}
    }

    private boolean inPrograms(int ch) {
        for (Object p : programs) {
            try {
                if ((Integer) call(p, "getChannel") == ch) return true;
            } catch (Throwable ignored) {}
        }
        return false;
    }

    /** v45_25 (п.7): СКАН силами MCU. Свой seek-цикл (45_22/45_24) в поле не работал:
     *  seek-свойство, вероятно, требует фронта сигнала, а мы писали true подряд.
     *  Теперь: снос пресетов → начало диапазона (как штатный) → search(true)
     *  (TUNER_AUTO_STORE) → ждём getScanStatus()==0, пресеты поллим по ходу.
     *  Страховка: если MCU не пишет слоты — сохраняем настроенные частоты сами.
     *  Пошаговый лог: один полевой заезд показывает, где затык. Второй тап = СТОП.
     *  Поколения (А1) сохранены: старый поток не гасит новый поиск. */
    private void scanAutoStore() {
        final int gen = scanGen.incrementAndGet();
        if (scanRunning) {
            scanRunning = false;
            try { call(radioMgr, "cancel"); } catch (Throwable ignored) {}
            bScan.setText("Скан");
            scanResultText = "остановлено · записано: " + scanFound;
            scanResultUntil = SystemClock.elapsedRealtime() + 6000;
            if (tvRadioStatus != null) tvRadioStatus.setText(scanResultText);
            logger.log("РАДИО: СКАН " + scanResultText);
            return;
        }
        if (radioMgr == null) radioMgr = car.radioManager();
        if (radioMgr == null) { logger.log("РАДИО: СКАН — нет связи Car API"); return; }
        scanRunning = true;
        scanFound = 0;
        bScan.setText("Стоп");
        if (tvRadioStatus != null) tvRadioStatus.setText("сканирую…");
        logger.log("РАДИО: СКАН — снос пресетов + поиск с начала диапазона (MCU auto-store)");
        new Thread(() -> {
            String result = "done";
            try {
                call(radioMgr, "cancel");
                // 1) снос всех пресетов (задумано владельцем)
                Object list = call(radioMgr, "getPresetList");
                int old = 0;
                if (list instanceof List) {
                    old = ((List<?>) list).size();
                    for (Object pi : new ArrayList<>((List<?>) list)) {
                        try { call(radioMgr, "removePreset", pi); } catch (Throwable ignored) {}
                    }
                }
                logger.log("РАДИО: СКАН пресетов снято=" + old);
                postScan(gen, () -> presetsDirty = true);
                // 2) старт с начала диапазона — как штатный проигрыватель
                int lower = bandLowerLimit();
                if (lower > 0) {
                    call(radioMgr, "tuneChannel", lower);
                    logger.log("РАДИО: СКАН старт с частоты " + lower);
                    Thread.sleep(700);
                }
                // 3) автозапись силами MCU: search(false) = штатный ПОИСК с захватом станций.
                //    search(true) proved в поле 18.12 = preview-проход без захвата и записи.
                call(radioMgr, "search", false);
                logger.log("РАДИО: СКАН search(false) отправлен");
                // 4) ждём завершения по getScanStatus; результат скана = СПИСОК ПРОГРАММ
                //    (прошивка складывает найденное туда, пресеты не трогает — дамп 18.12)
                long t0 = SystemClock.elapsedRealtime();
                int lastCh = -1;
                int lastProgN = -1;
                int lastPresetN = 0;
                boolean mcuStores = false;
                boolean seenActive = false;
                while (scanRunning && SystemClock.elapsedRealtime() - t0 < 120000) {
                    Thread.sleep(500);
                    int st = -1;
                    try { st = (Integer) call(radioMgr, "getScanStatus"); } catch (Throwable ignored) {}
                    if (st != 0) seenActive = true;
                    Object progs = call(radioMgr, "getProgramList");
                    int gn = progs instanceof List ? ((List<?>) progs).size() : 0;
                    if (gn != lastProgN) {
                        lastProgN = gn;
                        scanFound = gn;
                        logger.log("РАДИО: СКАН список программ=" + gn);
                        postScan(gen, () -> presetsDirty = true);
                    }
                    Object pl = call(radioMgr, "getPresetList");
                    int pn = pl instanceof List ? ((List<?>) pl).size() : 0;
                    if (pn > lastPresetN) {
                        mcuStores = true;
                        lastPresetN = pn;
                        logger.log("РАДИО: СКАН MCU записал пресетов=" + pn);
                        postScan(gen, () -> presetsDirty = true);
                    }
                    Object pi = call(radioMgr, "getCurrentProgramInfo");
                    if (pi != null) {
                        int ch = (Integer) call(pi, "getChannel");
                        if (ch != lastCh) {
                            lastCh = ch;
                            logger.log("РАДИО: СКАН частота " + ch + " ps=" + psOf(pi)
                                    + " программ=" + gn + " scanStatus=" + st);
                        }
                    }
                    if (seenActive && st == 0) break;   // MCU отчитался: скан завершён
                    if (!seenActive && SystemClock.elapsedRealtime() - t0 > 20000) break;   // статус не приходит
                }
                if (!scanRunning) result = "stop";
                else if (SystemClock.elapsedRealtime() - t0 >= 120000) result = "fail";
                // v45_27: результат = список программ; логируем весь список с PS
                Object progs = call(radioMgr, "getProgramList");
                List<?> found = progs instanceof List ? (List<?>) progs : new ArrayList<>();
                scanFound = found.size();
                StringBuilder sb = new StringBuilder();
                for (Object p : found) {
                    String ps = psOf(p);
                    sb.append(presetLabel(p)).append(ps.isEmpty() ? "" : "(" + ps + ")").append(' ');
                }
                logger.log("РАДИО: СКАН список станций (" + found.size() + "): " + sb.toString().trim());
                // пресеты: если MCU не писал — сохраняем каждую найденную (без условия tuned)
                if (!mcuStores) {
                    for (Object p : found) {
                        try { call(radioMgr, "addPreset", p); } catch (Throwable ignored) {}
                    }
                    logger.log("РАДИО: СКАН пресеты заполнены из списка программ (" + found.size() + ")");
                }
                postScan(gen, () -> presetsDirty = true);
                // v46_8: при ручном СТОП не уводим частоту на первую станцию — владелец
                // мог остановить скан на своей (пресеты уже записаны циклом/блоком выше)
                if (!"stop".equals(result) && !found.isEmpty()) {
                    call(radioMgr, "tune", found.get(0));
                    logger.log("РАДИО: СКАН настроен на первую станцию");
                }
            } catch (Throwable t) {
                result = "fail";
                logger.log("РАДИО: СКАН FAIL " + t);
            } finally {
                try { call(radioMgr, "cancel"); } catch (Throwable ignored) {}
                final String r = result;
                postScan(gen, () -> finishScan(r));
            }
        }, "radio-scan").start();
    }

    /** v45_25: нижняя граница текущего диапазона из BandConfig (FM 8750 = 87.50). */
    private int bandLowerLimit() {
        try {
            Object cfg = call(radioMgr, "getConfiguration");
            if (cfg != null) return (Integer) call(cfg, "getLowerLimit");
        } catch (Throwable t) { logger.log("РАДИО: getConfiguration FAIL " + t); }
        return -1;
    }

    /** v45_24 (А1): пост из потока скана выполняется только для своего поколения. */
    private void postScan(int gen, Runnable r) {
        ui.post(() -> { if (scanGen.get() == gen && !destroyed) r.run(); });
    }

    /** v45_24 (А1): три исхода; результат держится в статусе 6 с (поллинг не затирает). */
    private void finishScan(String result) {
        scanRunning = false;
        if (bScan != null) bScan.setText("Скан");
        presetsDirty = true;
        if ("stop".equals(result)) scanResultText = "остановлено · записано: " + scanFound;
        else if ("fail".equals(result)) scanResultText = "сбой: тюнер не отвечает · записано: " + scanFound;
        else scanResultText = "готово · станций: " + scanFound;
        scanResultUntil = SystemClock.elapsedRealtime() + 6000;
        if (tvRadioStatus != null) tvRadioStatus.setText(scanResultText);
        logger.log("РАДИО: СКАН " + scanResultText);
    }

    private void loadRdsKeys() {
        try {
            Class<?> rm = Class.forName("bw.car.radio.RadioMetadata");
            rdsPsKey = (String) rm.getField("METADATA_KEY_RDS_PS").get(null);
            rdsRtKey = (String) rm.getField("METADATA_KEY_RDS_RT").get(null);
        } catch (Throwable ignored) {}
    }

    /** Поллинг вместо колбэка (CarRadioCallback — класс из classes2.dex, не наследуется компиляцией). */
    private void pollRadio() {
        try {
            Object pi = call(radioMgr, "getCurrentProgramInfo");
            if (pi != null) {
                int ch = (Integer) call(pi, "getChannel");
                // v45_10: делитель по диапазону канала, без reflection BandConfig
                // (isAmBand/getUpperLimit молчали → старый /1000 давал «8790,00 МГц»).
                // FM тюнера в 10 кГц (8750..10800 = 87.50..108.00 МГц) → /100;
                // AM в кГц (522..1620) → напрямую.
                radioAm = ch > 0 && ch < 2000;
                freqDiv = radioAm ? 1.0 : ch >= 10000000 ? 1000000.0 : ch >= 100000 ? 1000.0 : 100.0;
                tvBand.setText(radioAm ? "AM" : "FM");
                tvUnit.setText(radioAm ? "кГц" : "МГц");
                // v45_27: isTuned в этой прошивке = константа 0 (проверено по дексу);
                // «настроено» = текущая частота есть в списке программ
                refreshPrograms();
                boolean tuned = inPrograms(ch);
                // v45_27: долгий тап ШАГ = поиск; конец — частота стоит 1,5 с
                long nowE = SystemClock.elapsedRealtime();
                if (seekActive) {
                    if (ch != seekLastCh) { seekLastCh = ch; seekStableSince = nowE; }
                    else if (nowE - seekStableSince > 1500) {
                        seekActive = false;
                        manualTuned = true;
                        logger.log("РАДИО: поиск завершён на частоте " + ch);
                    }
                }
                // v45_27: кнопка сохранения = выбран слот + ручная подстройка (без опоры на tuned)
                if (bRadioSave != null) {
                    boolean show = manualTuned && selectedSlot >= 0 && !seekActive && !scanRunning;
                    bRadioSave.setVisibility(show ? View.VISIBLE : View.GONE);
                    if (show) bRadioSave.setText("Сохранить в слот " + (selectedSlot + 1));
                }
                String f = radioAm ? String.valueOf(ch)
                        : String.format(Locale.US, "%.2f", ch / freqDiv).replace('.', ',');
                if (!f.equals(lastFreqShown)) { tvFreq.setText(f); lastFreqShown = f; }
                String ps = null, rt = null;
                Object md = call(pi, "getMetadata");
                if (md != null) {
                    ps = (String) call(md, "getString", rdsPsKey);
                    rt = (String) call(md, "getString", rdsRtKey);
                }
                tvPs.setText(ps != null ? ps : "");
                tvRt.setText(rt != null ? rt : "");
                String status;
                if (scanRunning) status = "сканирую… найдено " + scanFound;
                else if (nowE < scanResultUntil) status = scanResultText;
                else if (seekActive) status = "ищу станцию…";
                else if (tuned) status = manualTuned && selectedSlot < 0 ? "настроено · выберите слот" : "настроено";
                else status = "не настроено · нажмите СКАН или ШАГ";
                tvRadioStatus.setText(status);
            }
        } catch (Throwable ignored) {}
        if (presetsDirty || ++presetPollCtr >= 10) {
            presetPollCtr = 0;
            presetsDirty = false;
            refreshPresets();
        }
    }

    /** v45_27: RDS PS станции для лога (пусто, если прошивка не отдала). */
    private String psOf(Object pi) {
        try {
            Object md = call(pi, "getMetadata");
            if (md != null) {
                String s = (String) call(md, "getString", rdsPsKey);
                if (s != null) return s;
            }
        } catch (Throwable ignored) {}
        return "";
    }

    private String presetLabel(Object pi) {
        try {
            int ch = (Integer) call(pi, "getChannel");
            // v45_20: диапазон по каналу самого пресета (AM кГц / FM 10кГц), не по текущему band
            boolean am = ch > 0 && ch < 2000;
            double div = am ? 1.0 : ch >= 10000000 ? 1000000.0 : ch >= 100000 ? 1000.0 : 100.0;
            return am ? String.valueOf(ch)
                    : String.format(Locale.US, "%.2f", ch / div).replace('.', ',');
        } catch (Throwable t) { return "?"; }
    }

    private void refreshPresets() {
        presets.clear();
        try {
            Object list = call(radioMgr, "getPresetList");
            if (list instanceof List) presets.addAll((List<?>) list);
        } catch (Throwable t) { logger.log("РАДИО: пресеты FAIL " + t); }
        refreshPrograms();
        // v45_28: сетка = пресеты + найденные станции, которых нет в пресетах.
        // Если MCU упрётся в лимит слотов — ни одна станция не теряется из UI.
        List<Object> display = new ArrayList<>(presets);
        java.util.HashSet<Integer> have = new java.util.HashSet<>();
        for (Object p : presets) {
            try { have.add((Integer) call(p, "getChannel")); } catch (Throwable ignored) {}
        }
        int extra = 0;
        for (Object p : programs) {
            try {
                int ch = (Integer) call(p, "getChannel");
                if (!have.contains(ch)) { display.add(p); extra++; }
            } catch (Throwable ignored) {}
        }
        if (presets.size() != lastPresetCount) {
            lastPresetCount = presets.size();
            logger.log("РАДИО: станций в слотах=" + presets.size() + " программ=" + programs.size());
        }
        if (presetGrid == null) return;
        // пересобираем только при реальном изменении списка/выбора (долгий тап не срывается)
        StringBuilder sig = new StringBuilder();
        for (Object p : display) sig.append(presetLabel(p)).append(',');
        sig.append('|').append(selectedSlot);
        String s = sig.toString();
        if (s.equals(lastGridSig)) return;
        lastGridSig = s;
        if (presetLab != null) {
            presetLab.setText(extra > 0
                     ? "Станции · " + display.size() + " (" + presets.size() + " в слотах)"
                     : "Станции · " + display.size());
        }
        presetGrid.removeAllViews();
        if (display.isEmpty()) {
            if (selectedSlot >= 6) selectedSlot = -1;
            TextView e = new TextView(ctx);
            e.setText("Станций нет — нажмите «Скан» или выберите слот и сохраните настроенную станцию");
            e.setTextColor(onArtDim); e.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
            e.setPadding(dp(4), dp(6), dp(4), dp(6));
            presetGrid.addView(e);
            LinearLayout row0 = null;
            for (int i = 0; i < 6; i++) {
                if (i % 3 == 0) {
                    row0 = new LinearLayout(ctx);
                    row0.setOrientation(LinearLayout.HORIZONTAL);
                    LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
                    rlp.topMargin = dp(2);
                    presetGrid.addView(row0, rlp);
                }
                final int idx = i;
                Button b = new Button(ctx);
                b.setText("Слот " + (i + 1));
                b.setTextColor(idx == selectedSlot ? C_CYAN : C_DIM);
                b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
                b.setAllCaps(false);
                b.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
                b.setBackgroundDrawable(roundRect(C_PANEL2, idx == selectedSlot ? C_CYAN : C_LINE, dp(6)));
                b.setBackgroundTintList(null);
                b.setMinHeight(0); b.setMinimumHeight(dp(40)); b.setPadding(0, 0, 0, 0);
                LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(0, dp(40), 1f);
                blp.setMargins(dp(3), 0, dp(3), 0);
                b.setLayoutParams(blp);
                b.setOnClickListener(v -> { selectedSlot = idx; presetsDirty = true; });
                row0.addView(b);
            }
            return;
        }
        if (selectedSlot >= presets.size()) selectedSlot = -1;
        LinearLayout row = null;
        for (int i = 0; i < display.size(); i++) {
            if (i % 3 == 0) {
                row = new LinearLayout(ctx);
                row.setOrientation(LinearLayout.HORIZONTAL);
                LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
                rlp.topMargin = dp(2);
                presetGrid.addView(row, rlp);
            }
            final int idx = i;
            final boolean isPresetRow = idx < presets.size();
            final Object item = display.get(idx);
            Button b = new Button(ctx);
            b.setText(presetLabel(item));
            b.setTextColor(isPresetRow ? C_CYAN : C_DIM);
            b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
            b.setAllCaps(false);
            b.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
            b.setBackgroundDrawable(roundRect(C_PANEL2, isPresetRow && idx == selectedSlot ? C_CYAN : C_LINE, dp(6)));
            b.setBackgroundTintList(null);
            b.setMinHeight(0); b.setMinimumHeight(dp(40)); b.setPadding(0, 0, 0, 0);
            LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(0, dp(40), 1f);
            blp.setMargins(dp(3), 0, dp(3), 0);
            b.setLayoutParams(blp);
            b.setOnClickListener(v -> {
                if (isPresetRow) tunePreset(idx);
                else tuneProgram(item);
            });
            b.setOnLongClickListener(v -> {
                if (isPresetRow) confirmRemovePreset(idx);
                else saveProgramToSlot(item);
                return true;
            });
            row.addView(b);
        }
        if (row != null) {
            int rem = display.size() % 3;
            if (rem != 0) for (int k = rem; k < 3; k++) {
                android.view.View sp = new android.view.View(ctx);
                LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(0, dp(40), 1f);
                slp.setMargins(dp(3), 0, dp(3), 0);
                sp.setLayoutParams(slp);
                row.addView(sp);
            }
        }
    }

    /** v45_28: тап по станции вне пресетов — слушаем её. */
    private void tuneProgram(Object pi) {
        if (radioMgr == null) return;
        manualTuned = false;
        try {
            call(radioMgr, "tune", pi);
            logger.log("РАДИО: станция → " + presetLabel(pi));
        } catch (Throwable t) { logger.log("РАДИО: tune FAIL " + t); }
    }

    private void tunePreset(int i) {
        if (i >= presets.size() || radioMgr == null) return;
        selectedSlot = i;      // v45_26 (п.11): тап = слушать + выбрать слот
        manualTuned = false;
        presetsDirty = true;
        try {
            call(radioMgr, "tune", presets.get(i));
            logger.log("РАДИО: пресет " + (i + 1) + " → " + presetLabel(presets.get(i)));
        } catch (Throwable t) { logger.log("РАДИО: пресет FAIL " + t); }
    }

    /** v45_24 (А4): подтверждение удаления пресета. */
    private void confirmRemovePreset(int i) {
        if (i >= presets.size()) return;
        final int idx = i;
        new android.app.AlertDialog.Builder(ctx)
                .setTitle("Пресеты")
                .setMessage("Убрать " + presetLabel(presets.get(i)) + " из пресетов?")
                .setPositiveButton("УБРАТЬ", (d, w) -> removePreset(idx))
                .setNegativeButton("ОТМЕНА", null)
                .show();
    }

    private void removePreset(int i) {
        if (i >= presets.size() || radioMgr == null) return;
        try {
            call(radioMgr, "removePreset", presets.get(i));
            logger.log("РАДИО: пресет " + (i + 1) + " убран");
            presetsDirty = true;
        } catch (Throwable t) { logger.log("РАДИО: removePreset FAIL " + t); }
    }

    /** v45_26 (п.11): сохранение настроенной станции ТОЛЬКО в выбранный слот.
     *  Индекс в addPreset(pi, index) прошивкой не подтверждён — логируем слоты до/после,
     *  чтобы полевой заезд показал, попал ли MCU в нужный слот. */
    private void savePresetToSlot() {
        if (destroyed) return;   // v46_8
        if (radioMgr == null) radioMgr = car.radioManager();
        if (radioMgr == null) { logger.log("РАДИО: сохранить — нет связи Car API"); return; }
        try {
            Object pi = call(radioMgr, "getCurrentProgramInfo");
            if (pi == null) { logger.log("РАДИО: сохранить — нет текущей станции"); return; }
            saveProgramToSlot(pi);
        } catch (Throwable t) { logger.log("РАДИО: сохранить FAIL " + t); }
    }

    /** v45_28: сохранение станции в выбранный слот (без опоры на tuned). */
    private void saveProgramToSlot(Object pi) {
        if (selectedSlot < 0) {
            logger.log("РАДИО: сохранить — слот не выбран");
            if (tvRadioStatus != null) tvRadioStatus.setText("выберите слот для сохранения");
            return;
        }
        if (radioMgr == null) radioMgr = car.radioManager();
        if (radioMgr == null) { logger.log("РАДИО: сохранить — нет связи Car API"); return; }
        try {
            Object before = call(radioMgr, "getPresetList");
            int nBefore = before instanceof List ? ((List<?>) before).size() : 0;
            final int slot = selectedSlot;
            call(radioMgr, "addPreset", pi, slot);
            logger.log("РАДИО: сохранение в слот " + (slot + 1) + " · " + presetLabel(pi)
                    + " · слотов до=" + nBefore);
            manualTuned = false;
            presetsDirty = true;
            ui.postDelayed(() -> {
                try {
                    Object after = call(radioMgr, "getPresetList");
                    int nAfter = after instanceof List ? ((List<?>) after).size() : 0;
                    logger.log("РАДИО: слотов после=" + nAfter);
                } catch (Throwable ignored) {}
                presetsDirty = true;
            }, 1200);
        } catch (Throwable t) { logger.log("РАДИО: addPreset FAIL " + t); }
    }

    // ================= USB-браузер (v45_3) =================

    private void connectUsb() {
        if (usbBrowser != null || destroyed) return;
        usbBrowser = new MediaBrowser(ctx, new ComponentName(PKG_USB, SVC_USB),
                new MediaBrowser.ConnectionCallback() {
                    @Override public void onConnected() {
                        if (destroyed) return;
                        usbStack.clear();
                        usbParent = usbBrowser.getRoot();
                        subscribeUsb(usbParent);
                        logger.log("USB: браузер подключён, корень=" + usbParent);
                    }
                    @Override public void onConnectionFailed() {
                        logger.log("USB: браузер не подключился (BwMusicService) — нет носителя?");
                        usbBrowser = null;
                        tvUsbPath.setText("нет носителя");
                        tvUsbCount.setText("вставьте флешку");
                    }
                    @Override public void onConnectionSuspended() {
                        logger.log("USB: связь браузера прервана");
                        // v45_4: не показываем протухший список после обрыва
                        usbRows.removeAllViews();
                        tvUsbCount.setText("нет связи");
                    }
                }, null);   // MediaBrowser(ctx, cn, cb, Bundle) — 4-й аргумент не handler
        usbBrowser.connect();
    }

    private void disconnectUsb() {
        if (usbBrowser == null) return;
        try {
            if (usbSubCb != null) usbBrowser.unsubscribe(usbParent, usbSubCb);
            usbBrowser.disconnect();
        } catch (Throwable ignored) {}
        usbBrowser = null;
        usbSubCb = null;
        usbStack.clear();
        usbRows.removeAllViews();
    }

    private void subscribeUsb(final String parentId) {
        if (usbBrowser == null || !usbBrowser.isConnected()) return;
        if (usbSubCb != null) {
            try { usbBrowser.unsubscribe(usbParent, usbSubCb); } catch (Throwable ignored) {}
        }
        usbParent = parentId;
        usbSubCb = new MediaBrowser.SubscriptionCallback() {
            @Override public void onChildrenLoaded(String pId, List<MediaBrowser.MediaItem> children) {
                if (!destroyed) renderUsbRows(children);
            }
            @Override public void onError(String pId) {
                logger.log("USB: ошибка списка " + pId);
                usbRows.removeAllViews();   // v45_4: старые строки не висят после ошибки
                tvUsbCount.setText("ошибка списка");
            }
        };
        usbBrowser.subscribe(parentId, usbSubCb);
        tvUsbPath.setText(parentId);
    }

    private void renderUsbRows(List<MediaBrowser.MediaItem> children) {
        usbRows.removeAllViews();
        usbBack.setEnabled(!usbStack.isEmpty());
        usbBack.setTextColor(usbStack.isEmpty() ? C_FAINT : C_TEXT);
        // v45_9: честное пустое состояние вместо молчаливого игнора
        if (children.isEmpty()) {
            tvUsbCount.setText("нет носителя · вставьте флешку");
            TextView empty = new TextView(ctx);
            empty.setText("USB-носитель не найден. Вставьте флешку с музыкой.");
            empty.setTextColor(onArtDim);
            empty.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
            empty.setPadding(dp(4), dp(12), dp(4), dp(4));
            usbRows.addView(empty);
            return;
        }
        tvUsbCount.setText(children.size() + " поз.");
        // v45_4: папки вперёд, внутри — по названию (сервис отдаёт вперемешку)
        List<MediaBrowser.MediaItem> sorted = new ArrayList<>(children);
        java.util.Collections.sort(sorted, (a, b) -> {
            if (a.isBrowsable() != b.isBrowsable()) return a.isBrowsable() ? -1 : 1;
            CharSequence ta = a.getDescription().getTitle(), tb = b.getDescription().getTitle();
            String sa = ta != null ? ta.toString() : a.getMediaId();
            String sb = tb != null ? tb.toString() : b.getMediaId();
            return String.CASE_INSENSITIVE_ORDER.compare(sa, sb);
        });
        for (final MediaBrowser.MediaItem item : sorted) {
            LinearLayout row = new LinearLayout(ctx);
            row.setOrientation(LinearLayout.VERTICAL);
            row.setBackgroundDrawable(roundRect(C_PANEL2, C_LINE, dp(6)));
            row.setForeground(ctx.getDrawable(R.drawable.press_overlay));   // v45_29: отклик нажатия
            row.setPadding(dp(10), dp(8), dp(10), dp(8));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            lp.setMargins(0, 0, 0, dp(6));
            row.setLayoutParams(lp);
            TextView t = new TextView(ctx);
            CharSequence title = item.getDescription().getTitle();
            t.setText(title != null ? title : item.getMediaId());
            t.setTextColor(item.isBrowsable() ? C_CYAN : C_TEXT);
            t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
            t.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
            t.setMaxLines(1);
            t.setEllipsize(TextUtils.TruncateAt.END);
            row.addView(t);
            CharSequence sub = item.getDescription().getSubtitle();
            if (sub != null && sub.length() > 0) {
                TextView s = new TextView(ctx);
                s.setText(sub);
                s.setTextColor(C_DIM);
                s.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
                s.setMaxLines(1);
                s.setEllipsize(TextUtils.TruncateAt.END);
                row.addView(s);
            }
            row.setOnClickListener(v -> {
                // v45_4: guard — строки могли остаться после обрыва/до подключения
                if (usbBrowser == null || !usbBrowser.isConnected()) return;
                if (item.isBrowsable()) {
                    usbStack.add(usbParent);
                    subscribeUsb(item.getMediaId());
                } else {
                    playUsb(item.getMediaId());
                }
            });
            usbRows.addView(row);
        }
    }

    private void usbNavigateBack() {
        if (usbStack.isEmpty()) return;
        subscribeUsb(usbStack.remove(usbStack.size() - 1));
    }

    private void playUsb(String mediaId) {
        MediaController c = primary != null && PKG_USB.equals(primary.getPackageName()) ? primary : null;
        if (c == null)
            for (MediaController k : controllers)
                if (PKG_USB.equals(k.getPackageName())) { c = k; break; }
        if (c == null) { logger.log("USB: нет USB-сессии для воспроизведения"); return; }
        c.getTransportControls().playFromMediaId(mediaId, null);
        logger.log("USB: play " + mediaId);
    }

    // ================= мелочи =================

    private static String fmtMs(long ms) {
        long s = ms / 1000;
        return String.format(Locale.US, "%d:%02d", s / 60, s % 60);
    }

    private GradientDrawable roundRect(int fill, int stroke, int radiusPx) {
        GradientDrawable gd = new GradientDrawable();
        gd.setColor(fill);
        gd.setCornerRadius(radiusPx);
        if (stroke != 0) gd.setStroke(1, stroke);
        return gd;
    }

    private int dp(int v) { return (int) (v * ctx.getResources().getDisplayMetrics().density + 0.5f); }
}
