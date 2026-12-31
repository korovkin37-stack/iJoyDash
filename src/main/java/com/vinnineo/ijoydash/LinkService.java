package com.vinnineo.ijoydash;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.os.IBinder;

import org.json.JSONArray;
import org.json.JSONObject;

/** SPP-сервер живёт независимо от экрана дашборда. */
public class LinkService extends Service {
    private static final String CH = "ijoylink";
    private static BtLinkServer server;
    private static volatile Context appCtx;
    public static volatile BtLinkServer.Host uiHost;
    private final android.content.BroadcastReceiver timeChanged = new android.content.BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) {
            DashClock.reanchor(); // Не меняет замороженный tripOffset.
        }
    };

    public static synchronized BtLinkServer server(Context ctx) {
        if (ctx != null) appCtx = ctx.getApplicationContext();
        if (server == null) {
            server = new BtLinkServer(dispatcher(), appCtx);
            server.start();
        }
        return server;
    }

    private static BtLinkServer.Host dispatcher() {
        return (BtLinkServer.Host) java.lang.reflect.Proxy.newProxyInstance(
                BtLinkServer.Host.class.getClassLoader(), new Class<?>[]{BtLinkServer.Host.class},
                (p, method, args) -> {
                    if ("onLinkHello".equals(method.getName())) return helloJson(appCtx);
                    BtLinkServer.Host host = uiHost;
                    if (host != null) return method.invoke(host, args);
                    if ("onPhoneLink".equals(method.getName()) && Boolean.TRUE.equals(args[0])) launchUi();
                    return null;
                });
    }

    static JSONObject helloJson(Context ctx) {
        try {
            return new JSONObject().put("t", "hello").put("name", "iJoyDash")
                    .put("ver", versionLabel(ctx)).put("vc", versionCode(ctx)).put("proto", 2)
                    .put("caps", new JSONArray(new String[]{
                            "cfg", "clim", "notif_cancel", "art_key", "src", "time", "bat", "dash_update",
                            "dash_update_session"}));
        } catch (Exception e) { return new JSONObject(); }
    }

    static String versionLabel(Context ctx) {
        try {
            android.content.pm.PackageInfo pi = ctx.getPackageManager().getPackageInfo(ctx.getPackageName(), 0);
            return "v" + pi.versionCode + " · " + pi.versionName;
        } catch (Exception e) { return "unknown"; }
    }

    static int versionCode(Context ctx) {
        try { return ctx.getPackageManager().getPackageInfo(ctx.getPackageName(), 0).versionCode; }
        catch (Exception e) { return 0; }
    }

    private static void launchUi() {
        try {
            Intent i = new Intent(appCtx, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            appCtx.startActivity(i);
        } catch (Exception ignored) {}
    }

    @Override public void onCreate() {
        super.onCreate();
        registerReceiver(timeChanged, new android.content.IntentFilter(Intent.ACTION_TIME_CHANGED));
        DashClock.reanchor();
        NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        nm.createNotificationChannel(new NotificationChannel(CH, "iJoyLink", NotificationManager.IMPORTANCE_LOW));
        Notification n = new Notification.Builder(this, CH)
                .setContentTitle("iJoyDash").setContentText("BT-линк активен")
                .setSmallIcon(R.drawable.ic_media_note).setOngoing(true).build();
        startForeground(2, n);
        server(this);
    }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        server(this);
        return START_STICKY;
    }

    @Override public IBinder onBind(Intent intent) { return null; }

    @Override public void onDestroy() {
        unregisterReceiver(timeChanged);
        super.onDestroy();
    }
}
