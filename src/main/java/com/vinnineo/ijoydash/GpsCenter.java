package com.vinnineo.ijoydash;

import android.content.Context;
import android.location.GnssStatus;
import android.location.Location;
import android.location.LocationListener;
import android.location.LocationManager;
import android.os.Bundle;
import android.os.SystemClock;

import org.json.JSONObject;

/** v46_2: двухканальный GPS (ГУ + телефон) с корреляцией.
 *  Выбор источника: ГУ / ТЕЛЕФОН / ОБА (оба → приоритет ГУ, телефон для коррекции).
 *  Решение = качество канала + расхождение + фильтр аномальных скачков + сверка с CAN-скоростью/рулём. */
public class GpsCenter {
    public interface Listener { void onGps(); }
    public interface CarMotion { float speedKmh(); float steerDeg(); }

    // пороги (подстроятся в поле)
    private static final float ACC_GOOD = 50f;      // м
    private static final int SATS_MIN = 4;
    private static final long AGE_MAX = 10;         // с
    private static final double DIVERGE_M = 50;     // расхождение ГУ/телефон
    private static final double JUMP_M = 300;       // скачок за короткое время
    private static final double JUMP_DT = 3;        // с
    private static final float SPEED_TOL = 25;      // км/ч vs CAN

    public static final int SRC_HU = 0, SRC_PHONE = 1, SRC_BOTH = 2;

    public static class Channel {
        public boolean hasFix;
        public double lat, lon;
        public float speedKmh, alt, acc, bearing;
        public int sats, satsTotal;
        public long ageSec = -1;
        public String provider = "—";
        boolean fresh() { return hasFix && ageSec >= 0 && ageSec <= AGE_MAX; }
        boolean good() { return fresh() && acc > 0 && acc <= ACC_GOOD && sats >= SATS_MIN; }
    }

    private final Context ctx;
    private LocationManager lm;
    private LocationListener ll;            // v46_8: поля для stop() (иначе утечка на каждый recreate)
    private GnssStatus.Callback gnssCb;
    private final Channel hu = new Channel();
    private final Channel phone = new Channel();
    private long huFixAt = -1, phoneFixAt = -1;   // v46_8: elapsedRealtime фикса — ageSec живёт
    private Channel fused;
    private String sourceLabel = "—", status = "нет фикса";
    private double accLat, accLon; private long accTime; private boolean hasAcc;
    private CarMotion carMotion;
    private Listener listener;
    private int source = SRC_BOTH;
    private boolean started;

    public GpsCenter(Context ctx) { this.ctx = ctx.getApplicationContext(); }
    public void setListener(Listener l) { listener = l; }
    public void setCarMotion(CarMotion m) { carMotion = m; }
    public void setSource(int s) { source = s; hasAcc = false; fuse(); fire(); }
    public int getSource() { return source; }

    public void start() {
        if (started) return;
        started = true;
        lm = (LocationManager) ctx.getSystemService(Context.LOCATION_SERVICE);
        if (lm == null) return;
        ll = new LocationListener() {
            @Override public void onLocationChanged(Location l) { if (l != null) { setHu(l); fuse(); fire(); } }
            @Override public void onStatusChanged(String p, int s, Bundle e) {}
            @Override public void onProviderEnabled(String p) {}
            @Override public void onProviderDisabled(String p) {}
        };
        try { lm.requestLocationUpdates(LocationManager.GPS_PROVIDER, 1000, 0, ll); } catch (SecurityException | IllegalArgumentException ignored) {}
        try { lm.requestLocationUpdates(LocationManager.NETWORK_PROVIDER, 5000, 0, ll); } catch (SecurityException | IllegalArgumentException ignored) {}
        gnssCb = new GnssStatus.Callback() {
            @Override public void onSatelliteStatusChanged(GnssStatus s) {
                hu.satsTotal = s.getSatelliteCount(); hu.sats = 0;
                for (int i = 0; i < hu.satsTotal; i++) if (s.usedInFix(i)) hu.sats++;
            }
        };
        try { lm.registerGnssStatusCallback(gnssCb); } catch (SecurityException | IllegalArgumentException ignored) {}
        Location best = freshest(lastKnown(LocationManager.GPS_PROVIDER),
                lastKnown(LocationManager.NETWORK_PROVIDER), SystemClock.elapsedRealtimeNanos());
        if (best != null) setHu(best);
        fuse();
    }

    private Location lastKnown(String provider) {
        try { return lm.getLastKnownLocation(provider); }
        catch (SecurityException | IllegalArgumentException ignored) { return null; }
    }

    static Location freshest(Location gps, Location network, long now) {
        if (!validCachedFix(gps, now)) gps = null;
        if (!validCachedFix(network, now)) network = null;
        if (gps == null) return network;
        if (network == null) return gps;
        long delta = gps.getElapsedRealtimeNanos() - network.getElapsedRealtimeNanos();
        if (Math.abs(delta) > 2_000_000_000L) return delta > 0 ? gps : network;
        return accuracy(gps) <= accuracy(network) ? gps : network;
    }

    private static boolean validCachedFix(Location location, long now) {
        if (location == null) return false;
        long timestamp = location.getElapsedRealtimeNanos();
        double lat = location.getLatitude(), lon = location.getLongitude();
        return timestamp > 0 && timestamp <= now && now - timestamp < ((AGE_MAX + 1) * 1_000_000_000L)
                && Math.abs(lat) <= 90 && Math.abs(lon) <= 180 && (lat != 0 || lon != 0);
    }

    private static float accuracy(Location location) {
        float meters = location.getAccuracy();
        return location.hasAccuracy() && meters > 0 && Float.isFinite(meters) ? meters : Float.POSITIVE_INFINITY;
    }

    /** v46_8: снять подписки (иначе LocationManager держит listener → Activity вечно). */
    public void stop() {
        started = false;
        if (lm != null) {
            try { if (ll != null) lm.removeUpdates(ll); } catch (Throwable ignored) {}
            try { if (gnssCb != null) lm.unregisterGnssStatusCallback(gnssCb); } catch (Throwable ignored) {}
        }
        ll = null; gnssCb = null;
        listener = null;
    }

    private void setHu(Location l) {
        long fixedAt = l.getElapsedRealtimeNanos() / 1000000L;
        if (fixedAt <= 0 || fixedAt < huFixAt) return;
        hu.hasFix = true; hu.lat = l.getLatitude(); hu.lon = l.getLongitude();
        hu.speedKmh = l.getSpeed() * 3.6f; hu.alt = (float) l.getAltitude();
        hu.acc = l.getAccuracy(); hu.bearing = l.getBearing(); hu.provider = l.getProvider();
        huFixAt = fixedAt;
    }

    /** Телефонный канал из BT-сообщения gps. v46_8: sanity-проверка — битый gps-месседж
     *  давал lat=lon=0 → «Null Island» с acc=0, вечно проходил good() и по правилу
     *  расхождения перехватывал выбор у здорового ГУ. */
    public void setPhone(JSONObject j) {
        if (j == null || !j.has("lat") || !j.has("lon")) return;
        double lat = j.optDouble("lat"), lon = j.optDouble("lon");
        long age = j.optLong("age", 0);
        if (!Double.isFinite(lat) || !Double.isFinite(lon) || Math.abs(lat) > 90 || Math.abs(lon) > 180
                || (lat == 0 && lon == 0) || age < 0 || age > AGE_MAX) return;
        long fixedAt = SystemClock.elapsedRealtime() - age * 1000;
        if (fixedAt < 0 || fixedAt < phoneFixAt) return;
        phone.hasFix = true;
        phone.lat = lat; phone.lon = lon;
        phone.speedKmh = (float) j.optDouble("speed", 0); phone.alt = (float) j.optDouble("alt", 0);
        phone.acc = (float) j.optDouble("acc", 0); phone.bearing = (float) j.optDouble("bearing", 0);
        phone.sats = j.optInt("sats"); phone.satsTotal = j.optInt("satsTotal");
        phone.provider = "тел:" + j.optString("provider");
        phoneFixAt = fixedAt;
        fuse(); fire();
    }

    void clearPhone() {
        if (fused == phone) hasAcc = false;
        phone.hasFix = false;
        phoneFixAt = -1;
        phone.ageSec = -1;
        fuse();
        fire();
    }

    /** v46_8: age обоих каналов от текущего времени (раньше ageSec писался один раз и не старел). */
    private void tickAge() {
        long now = SystemClock.elapsedRealtime();
        hu.ageSec = huFixAt < 0 ? -1 : (now - huFixAt) / 1000;
        phone.ageSec = phoneFixAt < 0 ? -1 : (now - phoneFixAt) / 1000;
    }

    private static double dist(double la1, double lo1, double la2, double lo2) {
        double dLa = Math.toRadians(la2 - la1), dLo = Math.toRadians(lo2 - lo1);
        double a = Math.sin(dLa / 2) * Math.sin(dLa / 2)
                + Math.cos(Math.toRadians(la1)) * Math.cos(Math.toRadians(la2)) * Math.sin(dLo / 2) * Math.sin(dLo / 2);
        return 6371000 * 2 * Math.atan2(Math.sqrt(a), Math.sqrt(1 - a));
    }

    private long fixTime(Channel channel) { return channel == hu ? huFixAt : phoneFixAt; }

    private boolean isJump(Channel c) {
        if (!hasAcc) return false;
        double dt = Math.max(0.5, (fixTime(c) - accTime) / 1000.0);
        double d = dist(accLat, accLon, c.lat, c.lon);
        double implied = d / dt * 3.6;
        float can = carMotion != null ? carMotion.speedKmh() : -1;
        float maxPlaus = Math.max(can >= 0 ? can : 0, c.speedKmh) * 2 + 40;
        return (d > JUMP_M && dt < JUMP_DT) || implied > maxPlaus * 2;
    }

    void fuse() {
        tickAge();
        long now = SystemClock.elapsedRealtime();
        if (hasAcc && now - accTime >= (AGE_MAX + 1) * 1000) hasAcc = false;
        float can = carMotion != null ? carMotion.speedKmh() : -1;
        Channel pick = null; String st = "нет свежего фикса";
        if (source == SRC_HU) {
            if (hu.fresh()) { pick = hu; st = hu.good() ? "ГУ" : "ГУ (слаб)"; }
        }
        else if (source == SRC_PHONE) {
            if (phone.fresh()) { pick = phone; st = phone.good() ? "ТЕЛЕФОН" : "телефон (слаб)"; }
        }
        else {
            if (hu.good()) { pick = hu; st = "ГУ"; }
            else if (phone.good()) { pick = phone; st = "телефон (ГУ слаб)"; }
            else if (hu.fresh()) { pick = hu; st = "ГУ (слаб)"; }
            else if (phone.fresh()) { pick = phone; st = "телефон (слаб)"; }
            // v46_8: расхождение → телефон, только если телефонный канал реально годен
            // (протухший фикс с последней стоянки больше не перетягивает выбор)
            if (hu.good() && phone.good() && dist(hu.lat, hu.lon, phone.lat, phone.lon) > DIVERGE_M) {
                pick = phone; st = "расхождение→телефон";
            }
        }
        if (pick != null && isJump(pick)) {
            Channel other = (pick == hu) ? phone : hu;
            if (source == SRC_BOTH && other.fresh() && !isJump(other)) { pick = other; st = "аномалия→другой канал"; }
            else { pick = null; st = "аномалия — нет надёжного фикса"; }
        }
        if (pick != null && can >= 0 && Math.abs(pick.speedKmh - can) > SPEED_TOL * 2) st += " · скорость≠CAN";
        fused = pick;
        sourceLabel = st;
        if (pick != null) {
            accLat = pick.lat; accLon = pick.lon; accTime = fixTime(pick); hasAcc = true;
        }
        status = st;
    }

    private void fire() { if (listener != null) listener.onGps(); }

    public boolean hasFix() { return fused != null; }
    public double lat() { return fused.lat; }
    public double lon() { return fused.lon; }
    public float speedKmh() { return fused.speedKmh; }
    public float altitude() { return fused.alt; }
    public float accuracy() { return fused.acc; }
    public float bearing() { return fused.bearing; }
    public int satsUsed() { return fused.sats; }
    public int satsTotal() { return fused.satsTotal; }
    public String provider() { return fused.provider; }
    public String sourceLabel() { return sourceLabel; }
    public String status() { return status; }
    public Channel hu() { return hu; }
    public Channel phone() { return phone; }
}
