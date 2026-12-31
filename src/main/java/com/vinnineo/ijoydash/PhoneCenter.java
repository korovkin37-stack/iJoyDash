package com.vinnineo.ijoydash;

import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothProfile;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.net.Uri;
import android.os.Bundle;
import android.provider.ContactsContract;
import android.telecom.TelecomManager;
import android.util.Log;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;

/** v45_35: замена штатной звонилки (com.bw.phone / BwBtPhone) штатными механизмами:
 *  HFP = BluetoothHeadsetClient (аудио), книга = PBAP-connect → ContactsContract.Data,
 *  звонок = TelecomManager.placeCall, управление = наш telecom InCallService.
 *  Компаньон не участвует. Всё скрытое — reflection (платформенная подпись). */
public class PhoneCenter {
    public interface Log { void log(String s); }

    private static final String TAG = "iJoyDash";
    private static final String STOCK_DIALER_PKG = "com.bw.phone";
    private static final ComponentName STOCK_DIALER_UI = new ComponentName(STOCK_DIALER_PKG,
            "com.bw.phone.sokon.MainActivity");
    private static final ComponentName STOCK_IN_CALL_UI = new ComponentName(STOCK_DIALER_PKG,
            "com.bw.phone.bluetooth.server.InCallServiceImpl");

    private final Context ctx;
    private final Log logger;
    private Object headsetClient;   // BluetoothHeadsetClient proxy
    private Object pbapClient;      // BluetoothPbapClient proxy
    private int hfpId = 16, pbapId = 17;   // v46_8: поля для closeProfileProxy

    /** v46_8: app-context (раньше Activity — BT-сервис держал ServiceListener → PhoneCenter → Activity). */
    public PhoneCenter(Context ctx, Log logger) { this.ctx = ctx.getApplicationContext(); this.logger = logger; }

    /** Профиль-прокси HFP/PBAP через getProfileProxy (скрытые id читаем reflection).
     *  v46_8: getProfileProxy диспатчит колбэк по запрошенному профилю — на каждый прокси
     *  свой листнер; мёртвая ветка pbapId в HFP-листнере убрана. */
    public void init(Runnable onHfpReady) {
        BluetoothAdapter ad = BluetoothAdapter.getDefaultAdapter();
        if (ad == null) { logger.log("ТЕЛЕФОН: BT недоступен"); return; }
        hfpId = profileId("HEADSET_CLIENT", 16);
        pbapId = profileId("PBAP_CLIENT", 17);
        ad.getProfileProxy(ctx, new BluetoothProfile.ServiceListener() {
            @Override public void onServiceConnected(int profile, BluetoothProfile proxy) {
                if (profile == hfpId) {
                    headsetClient = proxy;
                    logger.log("ТЕЛЕФОН: HFP client готов");
                    if (onHfpReady != null) onHfpReady.run();
                }
            }
            @Override public void onServiceDisconnected(int profile) {
                if (profile == hfpId) headsetClient = null;
            }
        }, hfpId);
        ad.getProfileProxy(ctx, new BluetoothProfile.ServiceListener() {
            @Override public void onServiceConnected(int profile, BluetoothProfile proxy) {
                if (profile == pbapId) { pbapClient = proxy; logger.log("ТЕЛЕФОН: PBAP client готов"); }
            }
            @Override public void onServiceDisconnected(int profile) { if (profile == pbapId) pbapClient = null; }
        }, pbapId);
    }

    /** v46_8: закрыть прокси (иначе AdapterService держит listener вечно). */
    public void close() {
        BluetoothAdapter ad = BluetoothAdapter.getDefaultAdapter();
        if (ad == null) return;
        try { if (headsetClient != null) ad.closeProfileProxy(hfpId, (BluetoothProfile) headsetClient); } catch (Throwable ignored) {}
        try { if (pbapClient != null) ad.closeProfileProxy(pbapId, (BluetoothProfile) pbapClient); } catch (Throwable ignored) {}
        headsetClient = null; pbapClient = null;
    }

    private static int profileId(String name, int fallback) {
        try { return BluetoothProfile.class.getField(name).getInt(null); }
        catch (Throwable t) { return fallback; }
    }

    private static Object call(Object o, String name, Object... args) throws Exception {
        for (Method m : o.getClass().getMethods()) {
            if (!m.getName().equals(name)) continue;
            Class<?>[] pt = m.getParameterTypes();
            if (pt.length != args.length) continue;
            boolean ok = true;
            for (int i = 0; i < args.length; i++) {
                if (args[i] == null) continue;
                Class<?> want = pt[i].isPrimitive() ? wrapper(pt[i]) : pt[i];
                if (!want.isAssignableFrom(args[i].getClass())) { ok = false; break; }
            }
            if (ok) return m.invoke(o, args);
        }
        throw new NoSuchMethodException(name);
    }

    private static Class<?> wrapper(Class<?> p) {
        if (p == boolean.class) return Boolean.class;
        if (p == int.class) return Integer.class;
        if (p == long.class) return Long.class;
        return p;
    }

    /** Подключённый телефон (HFP). */
    public BluetoothDevice connectedPhone() {
        if (headsetClient == null) return null;
        try {
            Object list = call(headsetClient, "getConnectedDevices");
            if (list instanceof List && !((List<?>) list).isEmpty())
                return (BluetoothDevice) ((List<?>) list).get(0);
        } catch (Throwable t) { logger.log("ТЕЛЕФОН: getConnectedDevices FAIL " + t); }
        return null;
    }

    /** PBAP-connect запускает штатную выгрузку книги в ContactsContract. */
    public void pullPhonebook() {
        BluetoothDevice d = connectedPhone();
        if (d == null) { logger.log("ТЕЛЕФОН: книга — нет подключённого телефона (HFP)"); return; }
        if (pbapClient == null) { logger.log("ТЕЛЕФОН: PBAP client не готов"); return; }
        try {
            Object r = call(pbapClient, "connect", d);
            logger.log("ТЕЛЕФОН: PBAP connect " + d.getAddress() + " = " + r);
        } catch (Throwable t) { logger.log("ТЕЛЕФОН: PBAP connect FAIL " + t); }
    }

    public static class Contact { public String name, number; }

    /** Книга из ContactsContract.Data (account_name = MAC, mimetype = phone_v2). */
    public List<Contact> contacts(String query) {
        ArrayList<Contact> out = new ArrayList<>();
        BluetoothDevice d = connectedPhone();
        String mac = d != null ? d.getAddress() : null;
        Uri uri = ContactsContract.Data.CONTENT_URI;
        String sel = "mimetype=?";
        String[] args = new String[]{"vnd.android.cursor.item/phone_v2"};
        if (mac != null) { sel = "account_name=? and mimetype=?"; args = new String[]{mac, "vnd.android.cursor.item/phone_v2"}; }
        Cursor c = null;
        try {
            c = ctx.getContentResolver().query(uri,
                    new String[]{"display_name", "data1"}, sel, args, "display_name asc");
            if (c != null) while (c.moveToNext()) {
                Contact ct = new Contact();
                ct.name = c.getString(0);
                ct.number = c.getString(1);
                if (ct.number == null || ct.number.trim().isEmpty()) continue;
                if (query != null && !query.isEmpty()) {
                    String q = query.toLowerCase();
                    boolean hit = (ct.name != null && ct.name.toLowerCase().contains(q))
                            || ct.number.replace(" ", "").contains(q);
                    if (!hit) continue;
                }
                out.add(ct);
            }
        } catch (Throwable t) {
            logger.log("ТЕЛЕФОН: книга query FAIL " + t);
        } finally { if (c != null) c.close(); }
        return out;
    }

    public static class RecentCall {
        public String name, number;
        public long date;        // epoch ms
        public int duration;     // секунды
        public int type;         // CallLog.Calls.*_TYPE
    }

    /** Последние звонки из системного CallLog.Calls (наполняется штатным PBAP-download).
     *  Колонки/сортировка как в штатной CallRecordModel: number/date/duration/type, date DESC. */
    public List<RecentCall> recentCalls() {
        ArrayList<RecentCall> out = new ArrayList<>();
        Cursor c = null;
        try {
            c = ctx.getContentResolver().query(android.provider.CallLog.Calls.CONTENT_URI,
                    new String[]{"number", "date", "duration", "type"}, null, null, "date DESC limit 100");
            if (c != null) while (c.moveToNext()) {
                RecentCall r = new RecentCall();
                r.number = c.getString(0);
                r.date = c.getLong(1);
                r.duration = c.getInt(2);
                r.type = c.getInt(3);
                if (r.number == null || r.number.trim().isEmpty()) continue;
                r.name = contactNameByNumber(r.number);
                out.add(r);
            }
        } catch (Throwable t) {
            logger.log("ТЕЛЕФОН: CallLog query FAIL " + t);
        } finally { if (c != null) c.close(); }
        return out;
    }

    /** Имя из книги по номеру (штатный PhoneLookup, без привязки к аккаунту PBAP). */
    public String contactNameByNumber(String number) {
        Cursor c = null;
        try {
            Uri uri = Uri.withAppendedPath(ContactsContract.PhoneLookup.CONTENT_FILTER_URI, Uri.encode(number));
            c = ctx.getContentResolver().query(uri,
                    new String[]{ContactsContract.PhoneLookup.DISPLAY_NAME}, null, null, null);
            if (c != null && c.moveToFirst()) {
                String n = c.getString(0);
                if (n != null && !n.isEmpty()) return n;
            }
        } catch (Throwable ignored) {
        } finally { if (c != null) c.close(); }
        return "";
    }

    /** Относительное время как штатный getRecentDateStr: только что / N мин / N ч / N дн, иначе дата. */
    public static String relativeDate(long dateMs) {
        long diff = System.currentTimeMillis() - dateMs;
        if (diff >= 0 && diff <= 259200000L) {   // 3 суток
            if (diff < 60000) return "только что";
            if (diff < 3600000) return (diff / 60000) + " мин назад";
            if (diff < 86400000) return (diff / 3600000) + " ч назад";
            return (diff / 86400000) + " дн назад";
        }
        return new java.text.SimpleDateFormat("yyyy-MM-dd HH:mm", java.util.Locale.US).format(new java.util.Date(dateMs));
    }

    /** Исходящий звонок штатным telecom (HFP-маршрут сам). */
    public boolean dial(String number) {
        try {
            TelecomManager tm = (TelecomManager) ctx.getSystemService(Context.TELECOM_SERVICE);
            Uri uri = Uri.fromParts("tel", number, null);
            Bundle b = new Bundle();
            tm.placeCall(uri, b);
            logger.log("ТЕЛЕФОН: placeCall " + number);
            return true;
        } catch (Throwable t) {
            logger.log("ТЕЛЕФОН: placeCall FAIL " + t);
            return false;
        }
    }

    /** Аудио HFP на время звонка (штатный приём InCallServiceImpl.handleAudio). */
    public boolean routeAudio(boolean connect) {
        BluetoothDevice d = connectedPhone();
        if (headsetClient == null || d == null) return false;
        try {
            return Boolean.TRUE.equals(call(headsetClient, connect ? "connectAudio" : "disconnectAudio", d));
        } catch (Exception e) {
            logger.log("ТЕЛЕФОН: audio FAIL " + e);
            return false;
        }
    }

    // v45_44: управление HFP-звонком напрямую через профиль (telecom Call.* не доходит до AG).
    private boolean hfp(String method) {
        BluetoothDevice d = connectedPhone();
        if (headsetClient == null || d == null) { logger.log("ТЕЛЕФОН: HFP " + method + " — нет телефона"); return false; }
        try {
            Object r = call(headsetClient, method, d);
            logger.log("ТЕЛЕФОН: HFP " + method + " = " + r);
            return Boolean.TRUE.equals(r) || r == null;
        } catch (Throwable t) { logger.log("ТЕЛЕФОН: HFP " + method + " FAIL " + t); return false; }
    }

    public boolean hfpAccept() { return hfp("acceptCall"); }
    public boolean hfpReject() { return hfp("rejectCall"); }
    public boolean hfpTerminate() { return hfp("terminateCall"); }

    /** Сначала подтверждаем назначение нашей звонилки, только затем выключаем штатный UI. */
    public boolean setOurDialer(boolean on) {
        if (!on) return restoreStockDialer();
        if (isInCallUiReady() && selectDialer(ctx.getPackageName())
                && setComponentEnabled(STOCK_IN_CALL_UI, false) && setComponentEnabled(STOCK_DIALER_UI, false)) {
            return true;
        }
        if (!restoreStockDialer()) logger.log("ТЕЛЕФОН: не удалось полностью восстановить штатную звонилку");
        return false;
    }

    private boolean isInCallUiReady() {
        try {
            Intent intent = new Intent(android.telecom.InCallService.SERVICE_INTERFACE).setPackage(ctx.getPackageName());
            android.content.pm.ResolveInfo match = ctx.getPackageManager().resolveService(intent, PackageManager.GET_META_DATA);
            android.content.pm.ServiceInfo info = match != null ? match.serviceInfo : null;
            return info != null && IJoyInCallService.class.getName().equals(info.name) && info.exported
                    && "android.permission.BIND_INCALL_SERVICE".equals(info.permission)
                    && info.metaData != null && info.metaData.getBoolean("android.telecom.IN_CALL_SERVICE_UI");
        } catch (RuntimeException e) {
            logger.log("ТЕЛЕФОН: не удалось проверить регистрацию экрана звонка: " + e);
            return false;
        }
    }

    private boolean selectDialer(String pkg) {
        TelecomManager tm = (TelecomManager) ctx.getSystemService(Context.TELECOM_SERVICE);
        if (tm == null) return false;
        try {
            if (pkg.equals(tm.getDefaultDialerPackage())) return true;
            try {
                Method m = TelecomManager.class.getMethod("setDefaultDialer", String.class);
                m.invoke(tm, pkg);
            } catch (Exception e) {
                logger.log("ТЕЛЕФОН: TelecomManager.setDefaultDialer: " + e);
            }
            if (pkg.equals(tm.getDefaultDialerPackage())) return true;
            try {
                Class<?> dm = Class.forName("android.telecom.DefaultDialerManager");
                Method m = dm.getMethod("setDefaultDialerApplication", Context.class, String.class);
                m.invoke(null, ctx, pkg);
            } catch (Exception e) {
                logger.log("ТЕЛЕФОН: DefaultDialerManager.setDefaultDialerApplication: " + e);
            }
            String actual = tm.getDefaultDialerPackage();
            logger.log("ТЕЛЕФОН: звонилка Android = " + actual + "; ожидаем " + pkg);
            return pkg.equals(actual);
        } catch (RuntimeException e) {
            logger.log("ТЕЛЕФОН: не удалось проверить назначенную звонилку: " + e);
            return false;
        }
    }

    private boolean restoreStockDialer() {
        boolean screen = setComponentEnabled(STOCK_DIALER_UI, true);
        boolean service = setComponentEnabled(STOCK_IN_CALL_UI, true);
        boolean selected = selectDialer(STOCK_DIALER_PKG);
        return screen && service && selected;
    }

    /** Доделать восстановление, если процесс завершился посередине выключения. */
    public boolean restoreStockDialerIfNeeded() {
        try {
            PackageManager pm = ctx.getPackageManager();
            TelecomManager tm = (TelecomManager) ctx.getSystemService(Context.TELECOM_SERVICE);
            boolean ours = tm != null && ctx.getPackageName().equals(tm.getDefaultDialerPackage());
            boolean stockDisabled = pm.getComponentEnabledSetting(STOCK_DIALER_UI) == PackageManager.COMPONENT_ENABLED_STATE_DISABLED
                    || pm.getComponentEnabledSetting(STOCK_IN_CALL_UI) == PackageManager.COMPONENT_ENABLED_STATE_DISABLED;
            return (!ours && !stockDisabled) || restoreStockDialer();
        } catch (RuntimeException e) {
            logger.log("ТЕЛЕФОН: не удалось проверить состояние штатной звонилки: " + e);
            return false;
        }
    }

    private boolean setComponentEnabled(ComponentName component, boolean enabled) {
        PackageManager pm = ctx.getPackageManager();
        int state = enabled ? PackageManager.COMPONENT_ENABLED_STATE_ENABLED
                : PackageManager.COMPONENT_ENABLED_STATE_DISABLED;
        try {
            if (pm.getComponentEnabledSetting(component) != state) {
                pm.setComponentEnabledSetting(component, state, PackageManager.DONT_KILL_APP);
            }
            return pm.getComponentEnabledSetting(component) == state;
        } catch (RuntimeException e) {
            logger.log("ТЕЛЕФОН: не удалось переключить " + component.flattenToShortString() + ": " + e);
            return false;
        }
    }
}
