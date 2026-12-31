package com.vinnineo.ijoydash;

import android.util.SparseArray;
import android.util.SparseLongArray;
import android.view.KeyEvent;

/** DOWN и UP могут попасть в разные Activity, если ответ на звонок открыл оверлей. */
final class TelecomKeyPress {
    private static final SparseArray<SparseLongArray> handled = new SparseArray<>();

    static void rememberDown(KeyEvent event) {
        int key = event.getKeyCode();
        SparseLongArray devices = handled.get(key);
        if (devices == null) {
            devices = new SparseLongArray();
            handled.put(key, devices);
        }
        devices.put(event.getDeviceId(), event.getDownTime());
    }

    static boolean consumeUp(KeyEvent event) {
        int key = event.getKeyCode();
        SparseLongArray devices = handled.get(key);
        int device = event.getDeviceId();
        if (devices == null || devices.get(device, Long.MIN_VALUE) != event.getDownTime()) return false;
        devices.delete(device);
        if (devices.size() == 0) handled.remove(key);
        return true;
    }
}
