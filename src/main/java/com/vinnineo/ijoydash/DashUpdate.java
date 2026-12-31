package com.vinnineo.ijoydash;

import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInstaller;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.Signature;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Base64;
import android.util.Log;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.math.BigInteger;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.HashSet;
import java.util.function.Consumer;

/** Приём, проверка и установка одного APK из текущего BT-соединения. */
final class DashUpdate {
    private static final int MAX_CHUNK = 8192;
    private static final long MAX_SIZE = 32L * 1024 * 1024;
    private static final long RECEIVE_TIMEOUT = 90000;
    private static final long DIALOG_TIMEOUT = 180000;
    private static DashUpdate instance;

    static synchronized DashUpdate get(Context ctx) {
        if (instance == null) instance = new DashUpdate(ctx.getApplicationContext());
        return instance;
    }

    private final Context ctx;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private Session session;
    // Эти три поля используются только в главном потоке.
    private Consumer<String> screen;
    private long deliveredStatus;
    private volatile Status lastStatus;
    private long nextStatus;

    private DashUpdate(Context ctx) {
        this.ctx = ctx;
        // Процесс мог завершиться в момент замены APK. В каталоге только файлы обновлений.
        File[] leftovers = directory().listFiles((dir, name) -> name.startsWith("incoming-") && name.endsWith(".apk"));
        if (leftovers != null) for (File file : leftovers) file.delete();
    }

    private File directory() { return new File(ctx.getFilesDir(), "dash_updates"); }

    private enum Phase { RECEIVING, VERIFYING, INSTALLING, DIALOG }

    private static final class Session {
        final BtLinkServer.Client peer;
        final String id;
        final long size;
        final String sha;
        final int proposedVersion;
        final File file;
        final MessageDigest digest;
        FileOutputStream out;
        Phase phase = Phase.RECEIVING;
        int nextChunk;
        long bytes;
        long lastChunkAt = SystemClock.elapsedRealtime();
        int vc;
        String vn = "";
        int installId = -1;
        PendingIntent installResult;
        Runnable timeout;

        Session(BtLinkServer.Client peer, String id, long size, String sha, int proposedVersion,
                File file, MessageDigest digest, FileOutputStream out) {
            this.peer = peer;
            this.id = id;
            this.size = size;
            this.sha = sha;
            this.proposedVersion = proposedVersion;
            this.file = file;
            this.digest = digest;
            this.out = out;
        }
    }

    private static final class Status {
        final long sequence;
        final String message;

        Status(long sequence, String message) { this.sequence = sequence; this.message = message; }
    }

    void setScreen(Consumer<String> listener) {
        screen = listener;
        showStatus();
    }

    private void showStatus() {
        Status status = lastStatus;
        if (screen != null && status != null && deliveredStatus != status.sequence) {
            deliveredStatus = status.sequence;
            screen.accept(status.message);
        }
    }

    private void status(String message) {
        lastStatus = new Status(++nextStatus, message);
        ui.post(this::showStatus);
    }

    synchronized void feed(BtLinkServer.Client peer, String type, JSONObject msg) {
        String id = msg.optString("sid", "");
        if ("begin".equals(type)) {
            begin(peer, id, msg);
            return;
        }
        Session s = session;
        if (s == null || s.peer != peer || !s.id.equals(id) || s.phase != Phase.RECEIVING) return;
        try {
            if ("chunk".equals(type)) {
                chunk(s, msg);
            } else if ("end".equals(type)) {
                s.out.close();
                s.out = null;
                s.phase = Phase.VERIFYING;
                ui.removeCallbacks(s.timeout);
                new Thread(() -> verifyAndInstall(s), "dash-install").start();
            } else if ("cancel".equals(type)) {
                reply(s, "dash_update_result", "ok", false, "sha_ok", false, "size", s.bytes,
                        "err", "Передача отменена");
                release(s);
                status("Передача обновления отменена");
            }
        } catch (Exception e) {
            Log.w("iJoyDash", "Обновление: ошибка приёма", e);
            failReceive(s, "Ошибка приёма APK");
        }
    }

    private void begin(BtLinkServer.Client peer, String id, JSONObject msg) {
        if (id.length() > 64) return;
        if (session != null && session.phase != Phase.RECEIVING) {
            reply(peer, id, "dash_update_err", "msg", "ГУ уже обрабатывает обновление");
            return;
        }
        long size = msg.optLong("size", -1);
        String sha = msg.optString("sha256", "");
        int proposedVersion = msg.optInt("vc", 0);
        if (size <= 0 || size > MAX_SIZE || !sha.matches("[0-9a-fA-F]{64}")) {
            reply(peer, id, "dash_update_err", "msg", "Некорректный размер или контрольная сумма APK");
            return;
        }
        if (proposedVersion > 0 && proposedVersion <= LinkService.versionCode(ctx)) {
            reply(peer, id, "dash_update_err", "msg", "Выберите более новую версию iJoyDash");
            return;
        }
        File file = null;
        try {
            if (session != null) release(session);
            File dir = directory();
            if ((!dir.isDirectory() && !dir.mkdirs()) || dir.getUsableSpace() < size) {
                throw new IOException("Недостаточно места");
            }
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            file = File.createTempFile("incoming-", ".apk", dir);
            Session s = new Session(peer, id, size, sha, proposedVersion, file, digest, new FileOutputStream(file));
            session = s;
            s.timeout = () -> checkReceiveTimeout(s);
            ui.postDelayed(s.timeout, RECEIVE_TIMEOUT);
            status("Обновление дашборда: приём APK…");
            reply(s, "dash_update_ready", "max_chunk", MAX_CHUNK, "free_kb", dir.getUsableSpace() / 1024);
        } catch (Exception e) {
            if (file != null) file.delete();
            reply(peer, id, "dash_update_err", "msg", "Не удалось открыть файл обновления на ГУ");
            status("Не удалось начать приём APK");
            Log.w("iJoyDash", "Обновление: начало приёма", e);
        }
    }

    private synchronized void checkReceiveTimeout(Session s) {
        if (s != session || s.phase != Phase.RECEIVING) return;
        long remaining = RECEIVE_TIMEOUT - (SystemClock.elapsedRealtime() - s.lastChunkAt);
        if (remaining > 0) ui.postDelayed(s.timeout, remaining);
        else failReceive(s, "Истекло время приёма APK");
    }

    private void chunk(Session s, JSONObject msg) throws IOException {
        String encoded = msg.optString("b64", "");
        if (msg.optInt("seq", -1) != s.nextChunk || encoded.isEmpty()
                || encoded.length() > (MAX_CHUNK + 2) / 3 * 4) {
            throw new IOException("Порядок или размер чанка");
        }
        byte[] bytes = Base64.decode(encoded, Base64.NO_WRAP);
        if (bytes.length == 0 || bytes.length > MAX_CHUNK || s.bytes + bytes.length > s.size) {
            throw new IOException("Размер чанка не совпадает с объявленным");
        }
        s.out.write(bytes);
        s.digest.update(bytes);
        s.bytes += bytes.length;
        s.nextChunk++;
        s.lastChunkAt = SystemClock.elapsedRealtime();
    }

    synchronized void linkDown(BtLinkServer.Client peer) {
        Session s = session;
        if (s != null && s.peer == peer && s.phase == Phase.RECEIVING) {
            release(s);
            status("Обновление не принято: связь с телефоном потеряна");
        }
    }

    private void failReceive(Session s, String message) {
        reply(s, "dash_update_err", "msg", message);
        release(s);
        status(message);
    }

    private PackageInfo validateArchive(Session s) throws IOException, PackageManager.NameNotFoundException {
        PackageManager pm = ctx.getPackageManager();
        // Android 9 собирает сертификаты архива только при GET_SIGNATURES.
        // GET_SIGNING_CERTIFICATES возвращает именно текущих подписантов APK.
        int flags = PackageManager.GET_SIGNATURES | PackageManager.GET_SIGNING_CERTIFICATES;
        PackageInfo apk = pm.getPackageArchiveInfo(s.file.getAbsolutePath(), flags);
        PackageInfo installed = pm.getPackageInfo(ctx.getPackageName(), flags);
        if (apk == null) throw new IOException("Не удалось прочитать APK или проверить его подпись");
        if (!ctx.getPackageName().equals(apk.packageName)) throw new IOException("Это не APK iJoyDash");
        if (apk.getLongVersionCode() != apk.versionCode || apk.versionCode <= installed.getLongVersionCode()
                || (s.proposedVersion > 0 && apk.versionCode != s.proposedVersion)) {
            throw new IOException("Выберите более новую версию iJoyDash");
        }
        Signature[] candidate = apk.signingInfo != null ? apk.signingInfo.getApkContentsSigners() : null;
        Signature[] current = installed.signingInfo != null ? installed.signingInfo.getApkContentsSigners() : null;
        if (candidate == null || candidate.length == 0 || current == null || current.length == 0) {
            throw new IOException("ГУ не смогло прочитать сертификаты APK или установленного iJoyDash");
        }
        if (!new HashSet<>(Arrays.asList(candidate)).equals(new HashSet<>(Arrays.asList(current)))) {
            throw new IOException("Подпись APK не совпадает с установленным iJoyDash");
        }
        return apk;
    }

    private void verifyAndInstall(Session s) {
        String hash = String.format(java.util.Locale.US, "%064x", new BigInteger(1, s.digest.digest()));
        boolean shaOk = hash.equalsIgnoreCase(s.sha);
        try {
            if (s.bytes != s.size || !shaOk) throw new IOException("Размер или SHA-256 APK не совпадает");
            PackageInfo apk = validateArchive(s);
            synchronized (this) {
                s.vc = apk.versionCode;
                s.vn = apk.versionName == null ? "" : apk.versionName;
                s.phase = Phase.INSTALLING;
                reply(s, "dash_update_result", "ok", true, "sha_ok", true, "size", s.bytes, "vc", s.vc, "vn", s.vn);
                status("APK проверен — установка iJoyDash…");
            }
        } catch (Exception e) {
            synchronized (this) {
                String message = e instanceof IOException ? e.getMessage() : "Не удалось проверить APK";
                reply(s, "dash_update_result", "ok", false, "sha_ok", shaOk, "size", s.bytes, "err", message);
                release(s);
                status(message);
            }
            return;
        }
        install(s);
    }

    private void install(Session s) {
        int id = -1;
        try {
            PackageInstaller installer = ctx.getPackageManager().getPackageInstaller();
            PackageInstaller.SessionParams params = new PackageInstaller.SessionParams(
                    PackageInstaller.SessionParams.MODE_FULL_INSTALL);
            params.setAppPackageName(ctx.getPackageName());
            params.setSize(s.bytes);
            id = installer.createSession(params);
            try (PackageInstaller.Session target = installer.openSession(id)) {
                try (InputStream in = new FileInputStream(s.file);
                     OutputStream out = target.openWrite("base.apk", 0, s.bytes)) {
                    byte[] buffer = new byte[32768];
                    long written = 0;
                    int count;
                    while ((count = in.read(buffer)) != -1) {
                        out.write(buffer, 0, count);
                        written += count;
                    }
                    if (written != s.bytes) throw new IOException("Размер APK в сессии установки не совпал");
                    target.fsync(out);
                }
                synchronized (this) {
                    s.installId = id;
                    Intent result = new Intent(ctx, DashInstallResultReceiver.class)
                            .putExtra("incoming", s.file.getName());
                    // Android 9: PackageInstaller заполняет поля результата в явном PendingIntent.
                    s.installResult = PendingIntent.getBroadcast(ctx, id, result, PendingIntent.FLAG_CANCEL_CURRENT);
                    s.timeout = () -> installTimeout(s);
                    ui.postDelayed(s.timeout, 90_000);
                    target.commit(s.installResult.getIntentSender());
                }
            }
        } catch (Exception e) {
            Log.w("iJoyDash", "Обновление: ошибка открытия или записи сессии установки", e);
            if (id >= 0) abandonInstall(id);
            synchronized (this) {
                if (session == s) finish(s, installed(s), "Не удалось передать APK системному установщику");
            }
        }
    }

    private boolean installed(Session s) { return LinkService.versionCode(ctx) == s.vc; }

    synchronized void installerResult(Intent result) {
        Session s = session;
        if (s == null || s.installId < 0 || !s.file.getName().equals(result.getStringExtra("incoming"))
                || s.installId != result.getIntExtra(PackageInstaller.EXTRA_SESSION_ID, s.installId)) return;
        int code = result.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE);
        if (code == PackageInstaller.STATUS_PENDING_USER_ACTION) {
            if (s.phase == Phase.DIALOG) return;
            Intent confirmation = result.getParcelableExtra(Intent.EXTRA_INTENT);
            try {
                if (confirmation == null) throw new IllegalStateException("Нет окна подтверждения");
                ctx.startActivity(confirmation.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
                s.phase = Phase.DIALOG;
                ui.removeCallbacks(s.timeout);
                ui.postDelayed(s.timeout, DIALOG_TIMEOUT);
                status("Подтвердите установку iJoyDash в системном окне");
                reply(s, "dash_update_installed", "vc", s.vc, "vn", s.vn, "result", "dialog",
                        "err", "Подтвердите установку на ГУ");
            } catch (RuntimeException e) {
                Log.w("iJoyDash", "Обновление: окно подтверждения не открылось", e);
                abandonInstall(s.installId);
                finish(s, false, "Не открылось окно подтверждения установки");
            }
            return;
        }
        String details = result.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE);
        if (code != PackageInstaller.STATUS_SUCCESS) {
            Log.w("iJoyDash", "Установщик отклонил APK: " + code + " · " + details);
        }
        String error = code == PackageInstaller.STATUS_FAILURE_ABORTED ? "Установка отменена на ГУ"
                : "Установщик отклонил APK (" + code + ")" + (details == null ? "" : ": " + details);
        finish(s, code == PackageInstaller.STATUS_SUCCESS || installed(s), error);
    }

    private synchronized void installTimeout(Session s) {
        if (s != session) return;
        boolean installed = installed(s);
        if (!installed) abandonInstall(s.installId);
        finish(s, installed, s.phase == Phase.DIALOG ? "Истекло время подтверждения на ГУ"
                : "Не удалось подтвердить установку: истекло время ожидания");
    }

    private void abandonInstall(int id) {
        try { ctx.getPackageManager().getPackageInstaller().abandonSession(id); }
        catch (RuntimeException e) { Log.i("iJoyDash", "Сессия установки уже закрыта или завершена", e); }
    }

    private void finish(Session s, boolean ok, String error) {
        reply(s, "dash_update_installed", "vc", s.vc, "vn", s.vn, "result", ok ? "ok" : "err", "err", error);
        status(ok ? "Дашборд обновлён до " + (s.vn.isEmpty() ? "v" + s.vc : s.vn) : error);
        release(s);
    }

    private void release(Session s) {
        if (s.timeout != null) ui.removeCallbacks(s.timeout);
        if (s.out != null) try { s.out.close(); } catch (IOException ignored) {}
        if (s.installResult != null) s.installResult.cancel();
        s.file.delete();
        session = null;
    }

    private static void reply(Session s, String type, Object... fields) { reply(s.peer, s.id, type, fields); }

    private static void reply(BtLinkServer.Client peer, String id, String type, Object... fields) {
        try {
            JSONObject message = new JSONObject().put("t", type);
            if (!id.isEmpty()) message.put("sid", id);
            for (int i = 0; i < fields.length; i += 2) message.put((String) fields[i], fields[i + 1]);
            peer.send(message.toString(), true);
        } catch (JSONException e) {
            Log.w("iJoyDash", "Обновление: не отправлен ответ " + type, e);
        }
    }
}
