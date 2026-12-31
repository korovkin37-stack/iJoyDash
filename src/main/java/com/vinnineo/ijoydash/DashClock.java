package com.vinnineo.ijoydash;

import android.os.SystemClock;

/** v44_24: монотонные часы даша. На этом ГУ системное время ставится по GPS, который глушат/спамят —
 *  System.currentTimeMillis() прыгает. Отсчёт ведём от elapsedRealtime (не прыгает, идёт во сне ГУ)
 *  плюс смещение к системному времени.
 *
 *  v45_38 (п.4): смещение ФИКСИРУЕТСЯ на время активной поездки (tripOffset). Глобальный reanchor()
 *  (синхронизация времени с телефона среди поездки) меняет только offset, но now() внутри поездки
 *  берёт замороженный tripOffset → timeline поездки и живой график НЕ улетают при коррекции времени.
 *  Прежний баг: reanchor среди поездки двигал offset и now() → график слетал. */
public final class DashClock {

    // v44_26: volatile — пишет UI-поток (reanchor), читают фоновые (rec/tiles)
    private static volatile long offset = System.currentTimeMillis() - SystemClock.elapsedRealtime();
    // v45_38: замороженное смещение активной поездки (null = поездки нет)
    private static volatile Long tripOffset = null;

    private DashClock() {}

    /** Глобальная привязка к системному времени (синхронизация с телефона). Активную поездку не двигает. */
    public static void reanchor() {
        offset = System.currentTimeMillis() - SystemClock.elapsedRealtime();
    }

    /** Старт поездки: привязка к текущему системному времени + заморозка смещения на всю поездку. */
    public static void beginTrip() {
        offset = System.currentTimeMillis() - SystemClock.elapsedRealtime();
        tripOffset = offset;
    }

    /** Конец поездки: снять заморозку (now() снова следует глобальному offset). */
    public static void endTrip() {
        tripOffset = null;
    }

    /** Монотонное «время даша» для графика/поездки; внутри активной поездки не прыгает. */
    public static long now() {
        Long to = tripOffset;
        return to != null ? SystemClock.elapsedRealtime() + to : calendarNow();
    }

    /** Календарь UI, включая «Сегодня», не замораживается на время поездки. */
    public static long calendarNow() { return SystemClock.elapsedRealtime() + offset; }
}
