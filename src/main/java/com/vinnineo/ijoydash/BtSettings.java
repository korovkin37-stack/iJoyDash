package com.vinnineo.ijoydash;

import android.app.Dialog;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothProfile;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.Window;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Set;

/** v45_6: настройки Bluetooth внутри приложения — адаптер, поиск, сопряжение,
 *  подключение A2DP-приёмника (reflection: BluetoothA2dpSink скрыт), «забыть».
 *  Права BLUETOOTH/ADMIN/PRIVILEGED уже в манифесте (platform-подпись). */
public class BtSettings {

    public interface Log { void log(String s); }

    private final int C_PANEL2 = Palette.get().panel2;
    private final int C_LINE = Palette.get().line;
    private final int C_CYAN = Palette.get().cyan;
    private final int C_TEXT = Palette.get().text;
    private final int C_DIM = Palette.get().dim;
    private final int C_FAINT = Palette.get().faint;
    private final int C_MINT = Palette.get().mint;
    private final int C_AMBER = Palette.get().amber;
    private final int C_RED = Palette.get().red;

    private static final String ACTION_A2DP_CONN =
            "android.bluetooth.a2dp-sink.profile.action.CONNECTION_STATE_CHANGED";

    private final Context ctx;
    private final Log logger;
    // v45_25: статус линка компаньона — показываем в окне и подсвечиваем устройство
    private final boolean linkConnected;
    private final String linkName, linkMac;
    private BluetoothAdapter adapter;
    private Object a2dpSink;
    private Dialog dialog;
    private LinearLayout devRows;
    private TextView tvScan;
    private Button bScan;
    private android.widget.Switch adapterSwitch;
    private boolean renderingAdapter;
    private final LinkedHashMap<String, BluetoothDevice> devices = new LinkedHashMap<>();
    private BroadcastReceiver receiver;
    private boolean scanning;
    private boolean closed;   // v46_8: после cleanup ничего больше не рендерим/не держим

    public BtSettings(Context ctx, Log logger, boolean linkConnected, String linkName, String linkMac) {
        this.ctx = ctx; this.logger = logger;
        this.linkConnected = linkConnected; this.linkName = linkName; this.linkMac = linkMac;
    }

    public void show() {
        adapter = BluetoothAdapter.getDefaultAdapter();
        if (adapter == null) {
            logger.log("BT: адаптер недоступен на этом ГУ");
            return;
        }
        // v45_7: своя панель в стиле приложения вместо AlertDialog.
        // Старый диалог не влезал в 720p (список 300dp + заголовок + ряды + кнопка
        // ≈ 560dp > 480dp экрана) → низ обрезало; кнопки 10sp minHeight=0 — пальцем не попасть.
        // Здесь: высота ограничена экраном, список на вес (скролл), кнопки ≥40dp.
        LinearLayout root = new LinearLayout(ctx);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundDrawable(roundRect(Palette.get().panel, C_LINE, dp(12)));
        root.setPadding(0, 0, 0, 0);

        // v45_26 (п.4): выраженный верхний бар — полоса panel2 с линией снизу
        LinearLayout hdr = new LinearLayout(ctx);
        hdr.setOrientation(LinearLayout.HORIZONTAL);
        hdr.setGravity(Gravity.CENTER_VERTICAL);
        hdr.setBackgroundDrawable(topBarBg());
        hdr.setPadding(dp(16), dp(10), dp(16), dp(10));
        TextView title = new TextView(ctx);
        title.setText("Bluetooth · настройки");
        title.setTextColor(C_TEXT);
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 17);
        title.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        hdr.addView(title, lpW(1f));
        Button close = mkBtn("Закрыть");
        close.setOnClickListener(v -> { if (dialog != null) dialog.dismiss(); });
        hdr.addView(close, new LinearLayout.LayoutParams(dp(120), dp(44)));
        root.addView(hdr);
        View hdrLine = new View(ctx);
        hdrLine.setBackgroundColor(C_LINE);
        root.addView(hdrLine, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(1)));
        LinearLayout content = new LinearLayout(ctx);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(dp(16), 0, dp(16), dp(16));
        root.addView(content, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));

        LinearLayout r1 = new LinearLayout(ctx);
        r1.setOrientation(LinearLayout.HORIZONTAL);
        r1.setGravity(Gravity.CENTER_VERTICAL);
        r1.setPadding(0, dp(12), 0, 0);
        adapterSwitch = new android.widget.Switch(ctx);
        adapterSwitch.setText("Адаптер Bluetooth");
        adapterSwitch.setTextSize(15);
        adapterSwitch.setTextColor(C_TEXT);
        adapterSwitch.setOnCheckedChangeListener((view, checked) -> {
            if (renderingAdapter || !view.isEnabled()) return;
            boolean accepted = checked ? adapter.enable() : adapter.disable();
            logger.log("BT: " + (checked ? "включение" : "выключение") + " → " + accepted);
            renderState();
            if (accepted && adapter.isEnabled() != checked) view.setEnabled(false);
        });
        r1.addView(adapterSwitch, new LinearLayout.LayoutParams(0, dp(44), 1f));
        content.addView(r1);

        // v45_25: линк телефон-компаньона (дашборд) — отдельной строкой
        TextView tvLink = new TextView(ctx);
        tvLink.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        tvLink.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        tvLink.setText(linkConnected
                ? "Компаньон: подключён" + (linkName != null ? " · " + linkName : "")
                : "Компаньон: нет связи");
        tvLink.setTextColor(linkConnected ? C_MINT : C_FAINT);
        tvLink.setPadding(0, dp(6), 0, 0);
        content.addView(tvLink);

        LinearLayout r2 = new LinearLayout(ctx);
        r2.setOrientation(LinearLayout.HORIZONTAL);
        r2.setGravity(Gravity.CENTER_VERTICAL);
        r2.setPadding(0, dp(8), 0, dp(8));
        bScan = mkBtn("Поиск устройств");
        bScan.setOnClickListener(v -> toggleScan());
        r2.addView(bScan, lpW(1f));
        tvScan = new TextView(ctx);
        tvScan.setText("");
        tvScan.setTextColor(C_DIM);
        tvScan.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        tvScan.setPadding(dp(8), 0, 0, 0);
        r2.addView(tvScan);
        content.addView(r2);

        ScrollView sv = new ScrollView(ctx);
        sv.setVerticalScrollBarEnabled(true);   // v45_28: переполнение видно
        devRows = new LinearLayout(ctx);
        devRows.setOrientation(LinearLayout.VERTICAL);
        sv.addView(devRows);
        content.addView(sv, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));

        dialog = new Dialog(ctx, android.R.style.Theme_Material_NoActionBar);
        dialog.setContentView(root);
        dialog.setOnDismissListener(d -> cleanup());
        Window w = dialog.getWindow();
        if (w != null) {
            w.setBackgroundDrawable(new ColorDrawable(0x00000000));
            android.util.DisplayMetrics dm = ctx.getResources().getDisplayMetrics();
            int width = Math.min(dm.widthPixels - dp(32), dp(680));
            int height = Math.min(dm.heightPixels - dp(24), dp(460));
            w.setLayout(width, height);
        }
        dialog.show();

        receiver = new BroadcastReceiver() {
            @Override public void onReceive(Context c, Intent i) {
                if (closed) return;   // v46_8: broadcast уже в очереди после close
                String a = i.getAction();
                if (BluetoothDevice.ACTION_FOUND.equals(a)) {
                    BluetoothDevice dev = i.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE);
                    if (dev != null) devices.put(dev.getAddress(), dev);
                    renderDevices();
                } else if (BluetoothAdapter.ACTION_DISCOVERY_FINISHED.equals(a)) {
                    scanning = false;
                    tvScan.setText("поиск завершён");
                    bScan.setText("Поиск устройств");
                    renderDevices();
                } else {
                    renderState();
                    renderDevices();
                }
            }
        };
        IntentFilter f = new IntentFilter();
        f.addAction(BluetoothAdapter.ACTION_STATE_CHANGED);
        f.addAction(BluetoothDevice.ACTION_FOUND);
        f.addAction(BluetoothDevice.ACTION_BOND_STATE_CHANGED);
        f.addAction(BluetoothAdapter.ACTION_DISCOVERY_STARTED);
        f.addAction(BluetoothAdapter.ACTION_DISCOVERY_FINISHED);
        f.addAction(BluetoothAdapter.ACTION_CONNECTION_STATE_CHANGED);
        f.addAction(ACTION_A2DP_CONN);
        ctx.registerReceiver(receiver, f);

        int profile = 11;   // BluetoothProfile.A2DP_SINK (скрытая константа)
        try { profile = BluetoothProfile.class.getField("A2DP_SINK").getInt(null); } catch (Throwable ignored) {}
        adapter.getProfileProxy(ctx, new BluetoothProfile.ServiceListener() {
            @Override public void onServiceConnected(int p, BluetoothProfile proxy) {
                if (closed) {   // v46_8: окно закрыто до ответа — сразу отдаём прокси
                    try { adapter.closeProfileProxy(p, proxy); } catch (Throwable ignored) {}
                    return;
                }
                a2dpSink = proxy;
                logger.log("BT: A2DP-sink прокси подключён (profile=" + p + ")");
                renderDevices();
            }
            @Override public void onServiceDisconnected(int p) { a2dpSink = null; }
        }, profile);

        renderState();
        refreshDevices();
    }

    /** v46_8: закрыть окно из onDestroy активности (диалог держал Activity-контекст
        + receiver + profile-прокси). safe-call: можно и после dismiss. */
    public void close() {
        if (closed) return;
        if (dialog != null) { dialog.dismiss(); return; }   // dismiss → cleanup → closed
        closed = true;
        cleanup();
    }

    private void cleanup() {
        closed = true;
        try { if (receiver != null) ctx.unregisterReceiver(receiver); } catch (Throwable ignored) {}
        receiver = null;
        if (adapter != null && adapter.isDiscovering()) adapter.cancelDiscovery();
        if (a2dpSink != null && adapter != null) {
            try { adapter.closeProfileProxy(11, (BluetoothProfile) a2dpSink); } catch (Throwable ignored) {}
            a2dpSink = null;
        }
    }

    private void toggleScan() {
        if (!adapter.isEnabled()) { logger.log("BT: поиск — адаптер выключен"); return; }
        if (scanning) {
            adapter.cancelDiscovery();
            scanning = false;
            bScan.setText("Поиск устройств");
            tvScan.setText("поиск остановлен");
        } else {
            devices.clear();
            refreshDevices();
            boolean ok = adapter.startDiscovery();
            scanning = ok;
            bScan.setText(ok ? "Остановить поиск" : "Поиск устройств");
            tvScan.setText(ok ? "поиск ~12 с…" : "поиск не запустился");
            logger.log("BT: startDiscovery=" + ok);
        }
    }

    private void renderState() {
        if (adapter == null || adapterSwitch == null) return;
        int state = adapter.getState();
        renderingAdapter = true;
        try {
            if (state == BluetoothAdapter.STATE_ON || state == BluetoothAdapter.STATE_OFF) {
                adapterSwitch.setChecked(state == BluetoothAdapter.STATE_ON);
                adapterSwitch.setEnabled(true);
            } else {
                adapterSwitch.setEnabled(false);
            }
        } finally {
            renderingAdapter = false;
        }
    }

    private void refreshDevices() {
        devices.clear();
        try {
            Set<BluetoothDevice> bonded = adapter.getBondedDevices();
            if (bonded != null) for (BluetoothDevice d : bonded) devices.put(d.getAddress(), d);
        } catch (Throwable t) { logger.log("BT: bonded FAIL " + t); }
        renderDevices();
    }

    private void renderDevices() {
        if (devRows == null) return;
        devRows.removeAllViews();
        // v45_29: счётчик устройств виден, когда поиск не идёт
        if (!scanning && tvScan != null) tvScan.setText(devices.size() + " устр.");
        if (devices.isEmpty()) {
            TextView empty = new TextView(ctx);
            empty.setText("Устройств нет — нажмите «Поиск устройств»");
            empty.setTextColor(C_DIM);
            empty.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
            empty.setPadding(0, dp(8), 0, 0);
            devRows.addView(empty);
            return;
        }
        List<BluetoothDevice> connected = connectedDevices();
        for (BluetoothDevice d : devices.values()) {
            devRows.addView(deviceRow(d, connected));
        }
    }

    private List<BluetoothDevice> connectedDevices() {
        List<BluetoothDevice> out = new ArrayList<>();
        if (a2dpSink == null) return out;
        try {
            Object list = a2dpSink.getClass().getMethod("getConnectedDevices").invoke(a2dpSink);
            if (list instanceof List) for (Object o : (List<?>) list) if (o instanceof BluetoothDevice) out.add((BluetoothDevice) o);
        } catch (Throwable t) { logger.log("BT: getConnectedDevices FAIL " + t); }
        return out;
    }

    private View deviceRow(final BluetoothDevice d, List<BluetoothDevice> connected) {
        LinearLayout row = new LinearLayout(ctx);
        row.setOrientation(LinearLayout.VERTICAL);
        // v45_25: устройство с линком дашборда подсвечиваем цианом
        boolean isLink = linkMac != null && linkMac.equals(d.getAddress());
        row.setBackgroundDrawable(roundRect(C_PANEL2, isLink ? C_CYAN : C_LINE, dp(6)));
        row.setPadding(dp(10), dp(8), dp(10), dp(8));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.setMargins(0, 0, 0, dp(6));
        row.setLayoutParams(lp);

        int bond = d.getBondState();
        boolean conn0 = false;
        for (BluetoothDevice c : connected) if (c.getAddress().equals(d.getAddress())) { conn0 = true; break; }
        final boolean isConn = conn0;

        TextView name = new TextView(ctx);
        String n = d.getName();
        name.setText(n != null ? n : d.getAddress());
        name.setTextColor(C_TEXT);
        name.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        name.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        name.setMaxLines(1);
        row.addView(name);

        TextView st = new TextView(ctx);
        String status = bond == BluetoothDevice.BOND_BONDED ? "сопряжён" :
                bond == BluetoothDevice.BOND_BONDING ? "сопряжение…" : "не сопряжён";
        if (isConn) status += " · подключён";
        if (isLink) status += " · линк дашборда";
        // v45_25: тип устройства (телефон/аудио/…) по BluetoothClass
        String type = deviceType(d);
        st.setText(status + (type.isEmpty() ? "" : " · " + type) + " · " + d.getAddress());
        st.setTextColor(isConn || isLink ? C_MINT : C_DIM);
        st.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        row.addView(st);

        LinearLayout btns = new LinearLayout(ctx);
        btns.setOrientation(LinearLayout.HORIZONTAL);
        btns.setPadding(0, dp(6), 0, 0);
        if (bond != BluetoothDevice.BOND_BONDED) {
            Button pair = mkBtn("Сопряжение");
            pair.setOnClickListener(v -> {
                boolean ok = d.createBond();
                logger.log("BT: createBond " + d.getAddress() + " = " + ok);
            });
            btns.addView(pair, lpW(1f));
        } else {
            Button conn = mkBtn(isConn ? "Отключить" : "Подключить");
            conn.setTextColor(isConn ? C_AMBER : C_CYAN);
            conn.setOnClickListener(v -> a2dpAction(isConn ? "disconnect" : "connect", d));
            btns.addView(conn, lpW(1f));
            Button forget = mkBtn("Забыть");
            forget.setTextColor(C_RED);
            forget.setOnClickListener(v -> {
                try {
                    Method m = d.getClass().getMethod("removeBond");
                    Object r = m.invoke(d);
                    logger.log("BT: removeBond " + d.getAddress() + " = " + r);
                } catch (Throwable t) { logger.log("BT: removeBond FAIL " + t); }
            });
            LinearLayout.LayoutParams flp = lpW(1f);
            flp.setMargins(dp(6), 0, 0, 0);
            btns.addView(forget, flp);
        }
        row.addView(btns);
        return row;
    }

    private void a2dpAction(String op, BluetoothDevice d) {
        if (a2dpSink == null) { logger.log("BT: A2DP-sink прокси ещё не готов"); return; }
        try {
            Method m = a2dpSink.getClass().getMethod(op, BluetoothDevice.class);
            Object r = m.invoke(a2dpSink, d);
            logger.log("BT: " + op + " " + d.getAddress() + " = " + r);
        } catch (Throwable t) {
            Throwable c = t.getCause() != null ? t.getCause() : t;
            logger.log("BT: " + op + " FAIL " + c);
        }
    }

    // ================= мелочи =================

    /** v45_27: полоса шапки со скруглённым верхом по контуру окна. */
    private android.graphics.drawable.GradientDrawable topBarBg() {
        android.graphics.drawable.GradientDrawable gd = new android.graphics.drawable.GradientDrawable();
        gd.setColor(C_PANEL2);
        float r = dp(12);
        gd.setCornerRadii(new float[]{r, r, r, r, 0, 0, 0, 0});
        return gd;
    }

    /** v45_25: тип устройства по major-классу BluetoothClass. */
    private static String deviceType(BluetoothDevice d) {
        try {
            android.bluetooth.BluetoothClass c = d.getBluetoothClass();
            if (c == null) return "";
            switch (c.getMajorDeviceClass()) {
                case 0x200: return "телефон";
                case 0x100: return "компьютер";
                case 0x400: return "аудио/видео";
                case 0x700: return "носимое";
                case 0x600: return "изображение";
                default: return "";
            }
        } catch (Throwable t) { return ""; }
    }

    private Button mkBtn(String text) {
        Button b = new Button(ctx);
        b.setText(text);
        b.setAllCaps(false);
        b.setTextColor(C_TEXT);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        b.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        b.setBackgroundDrawable(roundRect(C_PANEL2, C_LINE, dp(6)));
        b.setBackgroundTintList(null);   // v46_3
        b.setMinHeight(dp(40));
        b.setMinimumHeight(dp(40));
        b.setPadding(dp(8), dp(6), dp(8), dp(6));
        return b;
    }

    private LinearLayout.LayoutParams lpW(float weight) {
        return new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, weight);
    }

    private android.graphics.drawable.GradientDrawable roundRect(int fill, int stroke, int radiusPx) {
        android.graphics.drawable.GradientDrawable gd = new android.graphics.drawable.GradientDrawable();
        gd.setColor(fill);
        gd.setCornerRadius(radiusPx);
        if (stroke != 0) gd.setStroke(1, stroke);
        return gd;
    }

    private int dp(int v) { return (int) (v * ctx.getResources().getDisplayMetrics().density + 0.5f); }
}
