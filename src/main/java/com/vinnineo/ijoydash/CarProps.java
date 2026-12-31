package com.vinnineo.ijoydash;

import android.content.Context;
import android.util.Log;

import java.lang.reflect.Method;
import java.util.Locale;

/**
 * Тонкая reflection-обёртка над car-стеками головного устройства.
 *
 * Путь 1 (живой):  bw.car.Car -> com.bw.car.CarService ("bw.car.ICar")
 *                  -> Vehicle HAL V2_0 -> /dev/lcdtsp_mcu -> MCU -> CAN
 * Путь 2 (запасной): android.car.Car -> AOSP CarService ("android.car.ICar")
 */
public class CarProps {

    private static final String TAG = "CarProps";

    // Vehicle Property IDs
    public static final int INFO_VIN                          = 286261504;
    public static final int INFO_MAKE                         = 286261505;
    public static final int INFO_MODEL                        = 286261506;
    public static final int EV_BATTERY_LEVEL                  = 291504905; // float, Вт·ч
    public static final int RANGE_REMAINING                   = 291504904; // float, метры
    public static final int PERF_ODOMETER                     = 291504644; // float, метры
    public static final int PERF_VEHICLE_SPEED                = 291504647; // float, по факту км/ч (MCU шлёт u16 км/ч, HAL не конвертирует)
    public static final int EV_CHARGE_PORT_CONNECTED          = 287310603; // bool
    public static final int EV_CHARGE_PORT_OPEN               = 287310602; // bool
    public static final int EV_BATTERY_INSTANTANEOUS_CHARGE_RATE = 291504908; // float, кВт
    public static final int IGNITION_STATE                    = 289408009; // int
    public static final int GEAR_SELECTION                    = 289408000; // int (0x11400400, вендорский SENSOR_TYPE_GEAR)
    public static final int PARKING_BRAKE_ON                  = 287310850; // bool
    // вендорские (BW/Autochips)
    public static final int SYSTEM_BATTERY_STATUS             = 557842519;
    // кастомные BW (module 2 BodyInfo по UART-протоколу MCU)
    public static final int BW_STEERING_ANGLE                 = 0x21405841; // sub 0x06, s16
    public static final int BW_MAINTAIN_CUSTOM                = 0x21405842; // sub 0x12, остаток до ТО (SENSOR_MAINTENANCE_MILEAGE_REMAINING), НЕ одометр; MCU не шлёт
    public static final int BW_UNIXTIME                       = 0x21400021; // часы MCU, unixtime

    public static class PropDef {
        public final int id; public final String name;
        public PropDef(int id, String name) { this.id = id; this.name = name; }
    }

    public static final PropDef[] PROBE_LIST = {
            new PropDef(INFO_VIN, "INFO_VIN"),
            new PropDef(INFO_MAKE, "INFO_MAKE"),
            new PropDef(INFO_MODEL, "INFO_MODEL"),
            new PropDef(EV_BATTERY_LEVEL, "EV_BATTERY_LEVEL"),
            new PropDef(RANGE_REMAINING, "RANGE_REMAINING"),
            new PropDef(PERF_ODOMETER, "PERF_ODOMETER"),
            new PropDef(PERF_VEHICLE_SPEED, "PERF_VEHICLE_SPEED"),
            new PropDef(EV_CHARGE_PORT_CONNECTED, "EV_CHARGE_PORT_CONNECTED"),
            new PropDef(EV_CHARGE_PORT_OPEN, "EV_CHARGE_PORT_OPEN"),
            new PropDef(EV_BATTERY_INSTANTANEOUS_CHARGE_RATE, "EV_CHARGE_RATE"),
            new PropDef(IGNITION_STATE, "IGNITION_STATE"),
            new PropDef(GEAR_SELECTION, "GEAR_SELECTION"),
            new PropDef(PARKING_BRAKE_ON, "PARKING_BRAKE_ON"),
            new PropDef(SYSTEM_BATTERY_STATUS, "SYSTEM_BATTERY_STATUS"),
            new PropDef(BW_STEERING_ANGLE, "BW_STEERING_ANGLE"),
            new PropDef(BW_MAINTAIN_CUSTOM, "BW_MAINTAIN_CUSTOM"),
            new PropDef(BW_UNIXTIME, "BW_UNIXTIME"),
    };

    private Object car;
    private Object propManager;
    private Object instrumentMgr;  // bw.car.hardware.cluster.CarInstrumentManager ("car_instrument")
    private Object inputMgr;       // bw.car.input.CarInputManager ("car_input") — кнопки руля/панели
    // v44_21: bw.car.hardware.vehicle.CarVehicleSettingManager ("vehicle_setting") — ЭУР/ДРАЙВ.
    // Штатный MyCar пишет их через него; generic CarPropertyManager.setInt MCU игнорирует.
    private Object vehicleMgr;
    private Method mVehSetInt, mVehGetInt;
    /** Первый реальный areaId каждого свойства из getPropertyList (зональные свойства не читаются с area=0). */
    private final java.util.HashMap<Integer, Integer> areaMap = new java.util.HashMap<>();
    private Method mGetProperty;
    private Method mSetInt;
    private Method mSetFloat;
    private Method mSetGeneric;
    private Method mSetBytes;
    // v46_8: кэш reflection-методов CarPropertyValue — recThread делает ~30 getRaw за 200 мс,
    // getMethod на каждый вызов жёг CPU на AC8257
    private Method mValGetValue, mValGetStatus, mValGetAreaId;
    private boolean setBytesViaClass; // mSetBytes = setProperty(Class,int,int,Object)
    private boolean setViaClass;   // mSetInt = setProperty(Class,int,int,Object)
    private boolean setFloatViaClass;
    private volatile boolean connected;

    /** Какой стек подключён: "bw" / "aosp" / "" */
    public String activeApi = "";
    /** Подробное описание последней ошибки подключения. */
    public String lastError = "";

    private static String chain(Throwable t) {
        StringBuilder sb = new StringBuilder();
        while (t != null) {
            if (sb.length() > 0) sb.append(" <- ");
            sb.append(t.getClass().getSimpleName());
            if (t.getMessage() != null) sb.append(": ").append(t.getMessage());
            t = t.getCause();
        }
        return sb.toString();
    }

    /** Дамп публичного API произвольного класса. */
    public static String dumpClass(String className) {
        StringBuilder sb = new StringBuilder();
        try {
            Class<?> cls = Class.forName(className);
            sb.append("## ").append(className)
              .append(" loader: ").append(String.valueOf(cls.getClassLoader())).append('\n');
            for (java.lang.reflect.Constructor<?> c : cls.getDeclaredConstructors()) {
                sb.append("ctor(").append(params(c.getParameterTypes())).append(")\n");
            }
            java.util.TreeSet<String> ms = new java.util.TreeSet<>();
            for (Method m : cls.getDeclaredMethods()) {
                ms.add((java.lang.reflect.Modifier.isStatic(m.getModifiers()) ? "static " : "")
                        + m.getReturnType().getSimpleName() + " " + m.getName()
                        + "(" + params(m.getParameterTypes()) + ")");
            }
            for (String s : ms) sb.append(s).append('\n');
        } catch (Throwable t) {
            sb.append("## ").append(className).append(": ").append(chain(t));
        }
        return sb.toString();
    }

    public static String dumpCarApi() { return dumpClass("android.car.Car"); }

    public static String dumpBwApi() {
        return dumpClass("bw.car.Car")
                + dumpClass("bw.car.hardware.property.CarPropertyManager")
                + dumpClass("bw.car.hardware.property.ICarProperty");
    }

    private static String params(Class<?>[] types) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < types.length; i++) {
            if (i > 0) sb.append(",");
            sb.append(types[i].getSimpleName());
        }
        return sb.toString();
    }

    /** Перебор известных способов получить экземпляр Car (любого стека). */
    private Object tryCreateCar(Class<?> carCls, Context ctx) {
        try { return carCls.getMethod("createCar", Context.class).invoke(null, ctx); }
        catch (Throwable ignored) {}
        try {
            Object c = carCls.getMethod("createCar", Context.class, android.content.ServiceConnection.class)
                    .invoke(null, ctx, new android.content.ServiceConnection() {
                        public void onServiceConnected(android.content.ComponentName n, android.os.IBinder b) {}
                        public void onServiceDisconnected(android.content.ComponentName n) {}
                    });
            if (c != null) return c;
        } catch (Throwable ignored) {}
        try { return carCls.getMethod("getCar", Context.class).invoke(null, ctx); }
        catch (Throwable ignored) {}
        try { return carCls.getMethod("getInstance", Context.class).invoke(null, ctx); }
        catch (Throwable ignored) {}
        try { return carCls.getMethod("getInstance").invoke(null); }
        catch (Throwable ignored) {}
        try { return carCls.getConstructor(Context.class).newInstance(ctx); }
        catch (Throwable ignored) {}
        try {
            java.lang.reflect.Constructor<?> c = carCls.getDeclaredConstructor(Context.class);
            c.setAccessible(true);
            return c.newInstance(ctx);
        } catch (Throwable ignored) {}
        return null;
    }

    /**
     * Прямое подключение к BW-стеку без bindService и без проверки фичи
     * bw.hardware.type.automotive (createCar() глухо возвращает null, если
     * фича не объявлена). Берём binder из ServiceManager ("bw_car_service")
     * и используем публичный ctor Car(Context, ICar, Handler) — сразу connected.
     */
    private Object tryCreateBwDirect(Class<?> carCls, Context ctx) {
        try {
            Class<?> sm = Class.forName("android.os.ServiceManager");
            Object binder = sm.getMethod("getService", String.class).invoke(null, "bw_car_service");
            if (binder == null) { lastError = "ServiceManager: bw_car_service = null"; return null; }
            Class<?> stub = Class.forName("bw.car.ICar$Stub");
            Object iCar = stub.getMethod("asInterface", android.os.IBinder.class).invoke(null, binder);
            return carCls
                    .getConstructor(Context.class, Class.forName("bw.car.ICar"), android.os.Handler.class)
                    .newInstance(ctx, iCar, null);
        } catch (Throwable t) {
            lastError = "direct: " + chain(t);
            return null;
        }
    }

    /** Попытка подключения к одному стеку (bw.car.Car или android.car.Car). */
    private boolean tryStack(String carClassName, Context ctx) throws Exception {
        return tryStack(carClassName, ctx, false);
    }

    private boolean tryStack(String carClassName, Context ctx, boolean directFirst) throws Exception {
        Class<?> carCls = Class.forName(carClassName);
        car = directFirst ? tryCreateBwDirect(carCls, ctx) : null;
        if (car == null) {
            String directErr = lastError;
            car = tryCreateCar(carCls, ctx);
            if (car == null) {
                lastError = (directErr == null || directErr.isEmpty() ? "" : directErr + " | ")
                        + "не удалось создать " + carClassName;
                return false;
            }
        }

        // connect() может отсутствовать или кидать IllegalStateException — норма
        try { carCls.getMethod("connect").invoke(car); } catch (Throwable ignored) {}

        // ждём фактического подключения до 4 сек, если есть isConnected()
        try {
            Method mIsConn = carCls.getMethod("isConnected");
            for (int i = 0; i < 8; i++) {
                if (Boolean.TRUE.equals(mIsConn.invoke(car))) break;
                Thread.sleep(500);
            }
            if (!Boolean.TRUE.equals(mIsConn.invoke(car))) {
                lastError = carClassName + ": сервис не поднялся (isConnected=false)";
                return false;
            }
        } catch (NoSuchMethodException ignored) {}

        // property manager
        try {
            propManager = carCls.getMethod("getCarManager", String.class).invoke(car, "property");
        } catch (NoSuchMethodException e) {
            propManager = carCls.getMethod("getCarService", String.class).invoke(car, "property");
        }
        if (propManager == null) { lastError = carClassName + ": property manager = null"; return false; }

        Class<?> pmCls = propManager.getClass();
        mGetProperty = pmCls.getMethod("getProperty", int.class, int.class);

        // карта areaId: свойство -> его первый areaId из конфига
        areaMap.clear();
        try {
            java.util.List<?> cfgs = (java.util.List<?>) pmCls.getMethod("getPropertyList").invoke(propManager);
            if (cfgs != null) for (Object cfg : cfgs) {
                try {
                    Class<?> cc = cfg.getClass();
                    int id = (Integer) cc.getMethod("getPropertyId").invoke(cfg);
                    int[] areas = (int[]) cc.getMethod("getAreaIds").invoke(cfg);
                    if (areas != null && areas.length > 0) areaMap.put(id, areas[0]);
                } catch (Throwable ignored) {}
            }
            Log.i(TAG, "areaMap: " + areaMap.size() + " props");
        } catch (Throwable t) {
            Log.w(TAG, "areaMap: " + chain(t));
        }

        // запись: быстрые типизированные методы + универсальный setProperty(Class,int,int,Object)
        mSetInt = null; mSetFloat = null; mSetGeneric = null;
        mSetBytes = null; setBytesViaClass = false;
        setViaClass = false; setFloatViaClass = false;
        try {
            mSetGeneric = pmCls.getMethod("setProperty", Class.class, int.class, int.class, Object.class);
        } catch (NoSuchMethodException ignored) {}
        // BYTES: generic setProperty → запасные типизированные варианты (ревью A3)
        if (mSetGeneric != null) { mSetBytes = mSetGeneric; setBytesViaClass = true; }
        if (mSetBytes == null) try {
            mSetBytes = pmCls.getMethod("setBytesProperty", int.class, int.class, byte[].class);
        } catch (NoSuchMethodException ignored) {}
        if (mSetBytes == null) try {
            mSetBytes = pmCls.getMethod("setProperty", int.class, int.class, byte[].class);
        } catch (NoSuchMethodException ignored) {}
        try {
            mSetInt = pmCls.getMethod("setIntProperty", int.class, int.class, int.class);
        } catch (NoSuchMethodException e) {
            if (mSetGeneric != null) { mSetInt = mSetGeneric; setViaClass = true; }
        }
        try {
            mSetFloat = pmCls.getMethod("setFloatProperty", int.class, int.class, float.class);
        } catch (NoSuchMethodException e) {
            if (mSetGeneric != null) { mSetFloat = mSetGeneric; setFloatViaClass = true; }
        }
        Log.i(TAG, "connected via " + carClassName + ", pm=" + pmCls.getName()
                + ", setters int=" + (mSetInt != null) + " float=" + (mSetFloat != null)
                + " generic=" + (mSetGeneric != null)
                + " bytes=" + (mSetBytes == null ? "НЕТ" : (setBytesViaClass ? "generic" : mSetBytes.getName())));
        return true;
    }

    /** v44_8: отрегистрировать ВСЁ перед реконнектом/shutdown, иначе листенеры дублируются
     *  в BwCarService. v46_8: + все 4 input-прокси (раньше трогал только 1 из 5).
     *  Порядок: sniff → keys → states; каждый метод сам в try/catch и пропускает null-proxy. */
    public void unregisterAll() {
        stopSniff();
        stopKeyListener();
        stopDispLaunch();
        stopWheelKeys();
        stopCallKeys();
        stopFmAmKeys();
        unsubscribe();
    }

    public boolean connect(Context ctx) {
        unregisterAll();
        stateCache.clear();
        stateProxy = null;
        lastError = "";
        connected = false;
        activeApi = "";
        instrumentMgr = null;
        inputMgr = null;
        vehicleMgr = null;
        mVehSetInt = null;
        mVehGetInt = null;

        String bwErr;
        try {
            if (tryStack("bw.car.Car", ctx, true)) {
                activeApi = "bw"; connected = true;
                try {
                    instrumentMgr = car.getClass().getMethod("getCarManager", String.class)
                            .invoke(car, "car_instrument");
                    Log.i(TAG, "car_instrument manager: " + (instrumentMgr != null ? instrumentMgr.getClass().getName() : "null"));
                } catch (Throwable t) {
                    Log.w(TAG, "car_instrument: " + chain(t));
                }
                try {
                    inputMgr = car.getClass().getMethod("getCarManager", String.class)
                            .invoke(car, "car_input");
                    Log.i(TAG, "car_input manager: " + (inputMgr != null ? inputMgr.getClass().getName() : "null"));
                } catch (Throwable t) {
                    Log.w(TAG, "car_input: " + chain(t));
                }
                try {
                    vehicleMgr = car.getClass().getMethod("getCarManager", String.class)
                            .invoke(car, "vehicle_setting");
                    if (vehicleMgr != null) {
                        mVehSetInt = vehicleMgr.getClass().getMethod("setIntProperty", int.class, int.class, int.class);
                        mVehGetInt = vehicleMgr.getClass().getMethod("getIntProperty", int.class, int.class);
                    }
                    Log.i(TAG, "vehicle_setting manager: " + (vehicleMgr != null ? vehicleMgr.getClass().getName() : "null"));
                } catch (Throwable t) {
                    Log.w(TAG, "vehicle_setting: " + chain(t));
                }
                return true;
            }
            bwErr = lastError;
        } catch (ClassNotFoundException e) {
            bwErr = "bw.car.Car not found";
        } catch (Throwable t) {
            bwErr = chain(t);
        }

        String aospErr;
        try {
            if (tryStack("android.car.Car", ctx)) { activeApi = "aosp"; connected = true; return true; }
            aospErr = lastError;
        } catch (ClassNotFoundException e) {
            aospErr = "android.car.Car not found";
        } catch (Throwable t) {
            aospErr = chain(t);
        }

        lastError = "bw: " + bwErr + " | aosp: " + aospErr;
        return false;
    }

    public boolean isConnected() { return connected; }

    /** v43.3: менеджер тюнера bw.car.radio.CarRadioManager ("car_radio").
     *  Штатное радио тюнит через него; MCU получает radio-кадры и приборка рисует частоту.
     *  HUD-проп 0x214101A1 — другой канал, эта приборка его для радио не рендерит. */
    public Object radioManager() {
        if (!connected) return null;
        try {
            return car.getClass().getMethod("getCarManager", String.class).invoke(car, "car_radio");
        } catch (Throwable t) {
            Log.w(TAG, "car_radio: " + chain(t));
            return null;
        }
    }

    /** v45_1: bw.car.audio.CarAudioManager ("car_audio") — канал источника (getSourceChannel),
     *  mute/баланс/эквалайзер. Переключения канала НЕТ: источник меняют сервисы com.bw.source
     *  через аудио-фокус с меткой bw.audio.source.NAME. */
    public Object audioManager() {
        if (!connected) return null;
        try {
            // v45_9: имя сервиса "audio", НЕ "car_audio" (карта bw.car.Car.createCarManager).
            // С "car_audio" менеджер всегда null → канал не читался → фолбэк мелькал штатным UI.
            return car.getClass().getMethod("getCarManager", String.class).invoke(car, "audio");
        } catch (Throwable t) {
            Log.w(TAG, "audio: " + chain(t));
            return null;
        }
    }

    /** v44_21: запись режима через CarVehicleSettingManager ("vehicle_setting") — штатный канал
     *  MyCar.setESPMode/setDriveMode (area=0). Generic setInt в 0x214058F7/F8 MCU не применяет. */
    public String setIntVehicle(int propId, int areaId, int value) {
        if (!connected) return "not connected";
        if (vehicleMgr == null || mVehSetInt == null) return "FAIL: vehicle_setting manager = null";
        try {
            mVehSetInt.invoke(vehicleMgr, propId, areaId, value);
            return "OK vehicle_setting area=0x" + Integer.toHexString(areaId);
        } catch (Throwable t) {
            Throwable c = t.getCause() != null ? t.getCause() : t;
            return "FAIL: " + c.getClass().getSimpleName() + " " + c.getMessage();
        }
    }

    /** v44_21: чтение через vehicle_setting (штатный getIntProperty); -1 при ошибке/отсутствии. */
    public int getIntVehicle(int propId, int areaId) {
        if (!connected || vehicleMgr == null || mVehGetInt == null) return -1;
        try {
            return (Integer) mVehGetInt.invoke(vehicleMgr, propId, areaId);
        } catch (Throwable t) {
            return -1;
        }
    }

    /** Сырое значение свойства или null, если не поддерживается/нет доступа. */
    public Object getRaw(int propId) {
        return getRaw(propId, 0);
    }

    public Object getRaw(int propId, int areaId) {
        if (!connected) return null;
        if (areaId == 0) { Integer a = areaMap.get(propId); if (a != null) areaId = a; }
        try {
            Object v = mGetProperty.invoke(propManager, propId, areaId);
            if (v == null) return null;
            if (mValGetValue == null) mValGetValue = v.getClass().getMethod("getValue");
            return mValGetValue.invoke(v);
        } catch (Throwable t) {
            return null;
        }
    }

    /** Статус CarPropertyValue (0=AVAILABLE) или -1 при ошибке. */
    public int getStatus(int propId, int areaId) {
        if (!connected) return -1;
        if (areaId == 0) { Integer a = areaMap.get(propId); if (a != null) areaId = a; }
        try {
            Object v = mGetProperty.invoke(propManager, propId, areaId);
            if (v == null) return -1;
            if (mValGetStatus == null) mValGetStatus = v.getClass().getMethod("getStatus");
            Object s = mValGetStatus.invoke(v);
            return s instanceof Integer ? (Integer) s : -1;
        } catch (Throwable t) {
            return -1;
        }
    }

    /**
     * Командные зоны CTRL не предназначены для чтения. Для readback сначала берём
     * физическую зону из конфига; иначе снимаем известный бит CTRL_VOICE.
     */
    public int readAreaForWrite(int propId, int commandArea) {
        Integer mapped = areaMap.get(propId);
        if (mapped != null && mapped != 0) return mapped;
        int a = commandArea;
        if (a == 0) return 0;
        if ((a & 0x8000) != 0) return a & ~0x8000;       // Seat/HVAC
        if ((a & 0x80) != 0) return a & ~0x80;           // Mirror
        if ((a & 0x800000) != 0) return a & ~0x800000;   // Window
        if ((a & 0x8000000) != 0) return a & ~0x8000000; // Door
        return a;
    }

    /**
     * Полный дамп HAL: getPropertyList() + текущее значение каждого свойства.
     * Текст сортируется по ID — удобно искать вендорские свойства (0x214xxxxx).
     */
    public String dumpAllProps() {
        StringBuilder out = new StringBuilder();
        if (!connected) return "not connected\n";
        java.util.List<?> list;
        try {
            list = (java.util.List<?>) propManager.getClass()
                    .getMethod("getPropertyList").invoke(propManager);
        } catch (Throwable t) {
            return "getPropertyList failed: " + chain(t) + "\n";
        }
        if (list == null) return "getPropertyList = null\n";
        out.append("property count: ").append(list.size()).append('\n');

        java.util.TreeMap<Integer, String> lines = new java.util.TreeMap<>();
        for (Object cfg : list) {
            try {
                Class<?> cc = cfg.getClass();
                int id = (Integer) cc.getMethod("getPropertyId").invoke(cfg);
                Object typeObj = cc.getMethod("getPropertyType").invoke(cfg);
                String type = typeObj == null ? "?" : typeObj.toString().replace("class java.lang.", "");
                int access = (Integer) cc.getMethod("getAccess").invoke(cfg);
                int mode = (Integer) cc.getMethod("getChangeMode").invoke(cfg);
                int[] areas = (int[]) cc.getMethod("getAreaIds").invoke(cfg);
                String accessS = access == 3 ? "RW" : access == 1 ? "R-" : access == 2 ? "-W" : "--";
                String modeS = mode == 0 ? "STATIC" : mode == 1 ? "ON_CHANGE" : mode == 2 ? "CONTINUOUS" : "?";

                StringBuilder vals = new StringBuilder();
                if (areas == null || areas.length == 0) {
                    vals.append("v=").append(fmtVal(getRaw(id, 0), getStatus(id, 0)));
                } else {
                    for (int a : areas) {
                        if (vals.length() > 0) vals.append(" | ");
                        vals.append("area0x").append(Integer.toHexString(a)).append("=")
                            .append(fmtVal(getRaw(id, a), getStatus(id, a)));
                    }
                }
                lines.put(id, String.format(Locale.US, "0x%08X %-14s %-3s %-10s %s",
                        id, type, accessS, modeS, vals));
            } catch (Throwable t) {
                out.append("cfg error: ").append(chain(t)).append('\n');
            }
        }
        for (String s : lines.values()) out.append(s).append('\n');
        return out.toString();
    }

    private String fmtVal(Object v, int status) {
        if (v == null) return status == 1 ? "UNAVAIL" : status == 2 ? "ERROR" : "null";
        if (v instanceof byte[]) {
            byte[] b = (byte[]) v;
            StringBuilder h = new StringBuilder("0x");
            for (byte x : b) h.append(String.format(Locale.US, "%02X", x));
            return h.toString();
        }
        if (v instanceof float[]) return java.util.Arrays.toString((float[]) v);
        if (v instanceof int[]) return java.util.Arrays.toString((int[]) v);
        if (v instanceof long[]) return java.util.Arrays.toString((long[]) v);
        if (v instanceof Object[]) return java.util.Arrays.deepToString((Object[]) v);
        return String.valueOf(v);
    }

    /** Свойства, которые шлют события, но не входят в getPropertyList(). */
    private static final int[] HIDDEN_PROPS = {
            0x21400047, 0x2140012B, 0x214010E1, 0x21410160, 0x2140FFEB,
            0x21701140, 0x21700180, 0x2170395A,
            BW_STEERING_ANGLE, BW_MAINTAIN_CUSTOM, BW_UNIXTIME,
            // контент приборки (BYTES, приходят событием при смене трека/навигации) + FCT-канал MCU
            0x217001A0, 0x217068C9, 0x217068CA, 0x2170FFFB, 0x2140FFFA,
            // кандидаты из сверки PROP_NAMES (ревью v33, F): одометр/расход, кнопки руля
            0x21405843, // SENSOR_FUEL_ODOMETER — MCU, возможно, не шлёт, но проба стоит копейки
            0x21405844, // SENSOR_AVERAGE_FUEL_CONSUMED
            0x216058FF, // VEHICLE_CURRENT_FUEL_CONSUMED (для EV — consumption)
            0x21405840, // SENSOR_KEY_STATE — кандидат кнопок руля рядом с STEERING_ANGLE
    };

    // ---------- сниффер событий ----------

    public interface SniffCallback {
        void onEvent(int propId, String value, int status, int areaId);
        void onError(int propId, int area);
    }

    private Object sniffProxy;

    /**
     * Подписка на ВСЕ свойства (getPropertyList + скрытые) через registerListener.
     * События приходят и по свойствам, которые не читаются через getProperty.
     */
    public String startSniff(final SniffCallback cb) {
        if (!connected) return "FAIL: not connected";
        try {
            final Class<?> itf = Class.forName(
                    "bw.car.hardware.property.CarPropertyManager$CarPropertyEventListener");
            Object proxy = java.lang.reflect.Proxy.newProxyInstance(
                    itf.getClassLoader(), new Class<?>[]{itf},
                    (p, method, args) -> {
                        String mn = method.getName();
                        try {
                            // Object-методы: bw кладёт listener в HashMap -> без hashCode() всё падает с NPE
                            if ("hashCode".equals(mn)) return System.identityHashCode(p);
                            if ("equals".equals(mn)) return p == (args != null && args.length > 0 ? args[0] : null);
                            if ("toString".equals(mn)) return "iJoySniffProxy";
                            if ("onChangeEvent".equals(mn) && args != null && args.length == 1 && args[0] != null) {
                                Object v = args[0];
                                Class<?> vc = v.getClass();
                                if (mValGetValue == null) mValGetValue = vc.getMethod("getValue");
                                if (mValGetStatus == null) mValGetStatus = vc.getMethod("getStatus");
                                if (mValGetAreaId == null) mValGetAreaId = vc.getMethod("getAreaId");
                                int id = (Integer) vc.getMethod("getPropertyId").invoke(v);
                                Object val = mValGetValue.invoke(v);
                                int st = (Integer) mValGetStatus.invoke(v);
                                int area = 0;
                                try { area = (Integer) mValGetAreaId.invoke(v); } catch (Throwable ignored) {}
                                cb.onEvent(id, fmtVal(val, st), st, area);
                            } else if ("onErrorEvent".equals(mn) && args != null && args.length == 2) {
                                cb.onError((Integer) args[0], (Integer) args[1]);
                            }
                        } catch (Throwable ignored) {}
                        // безопасный дефолт для примитивных возвращаемых типов
                        Class<?> rt = method.getReturnType();
                        if (rt == boolean.class) return false;
                        if (rt == int.class) return 0;
                        if (rt == long.class) return 0L;
                        if (rt == float.class) return 0f;
                        if (rt == double.class) return 0d;
                        if (rt == short.class) return (short) 0;
                        if (rt == byte.class) return (byte) 0;
                        if (rt == char.class) return (char) 0;
                        return null;
                    });
            Method mReg = propManager.getClass()
                    .getMethod("registerListener", itf, int.class, float.class);
            int ok = 0, fail = 0;
            String firstErr = "";
            java.util.List<?> list = (java.util.List<?>) propManager.getClass()
                    .getMethod("getPropertyList").invoke(propManager);
            if (list != null) {
                for (Object cfg : list) {
                    try {
                        int id = (Integer) cfg.getClass().getMethod("getPropertyId").invoke(cfg);
                        int mode = (Integer) cfg.getClass().getMethod("getChangeMode").invoke(cfg);
                        float rate = mode == 2 ? 1.0f : 0f; // CONTINUOUS -> 1 Гц
                        Object r = mReg.invoke(propManager, proxy, id, rate);
                        if (Boolean.FALSE.equals(r)) {
                            fail++;
                            if (firstErr.isEmpty()) firstErr = "registerListener=false (0x" + Integer.toHexString(id) + ")";
                        } else ok++;
                    } catch (Throwable t) {
                        fail++;
                        if (firstErr.isEmpty()) firstErr = chain(t);
                    }
                }
            }
            for (int id : HIDDEN_PROPS) {
                try {
                    Object r = mReg.invoke(propManager, proxy, id, 0f);
                    if (Boolean.FALSE.equals(r)) fail++; else ok++;
                }
                catch (Throwable t) {
                    fail++;
                    if (firstErr.isEmpty()) firstErr = chain(t);
                }
            }
            sniffProxy = proxy;
            return "OK: подписок " + ok + ", отказов " + fail
                    + (firstErr.isEmpty() ? "" : " | первый отказ: " + firstErr);
        } catch (Throwable t) {
            return "FAIL: " + chain(t);
        }
    }

    public void stopSniff() {
        if (sniffProxy != null) {
            try {
                Class<?> itf = Class.forName(
                        "bw.car.hardware.property.CarPropertyManager$CarPropertyEventListener");
                propManager.getClass().getMethod("unregisterListener", itf)
                        .invoke(propManager, sniffProxy);
            } catch (Throwable ignored) {}
            sniffProxy = null;
        }
    }

    // ================= v41: кэш состояний (лёгкая подписка) =================
    // getProperty на этом ГУ отдаёт протухшее значение (лог 01.12 17:30: readback
    // после записи возвращает прошлое), а onChangeEvent приходит сразу и от машины,
    // и от наших записей. Подписываемся на нужные пропы и держим свежие значения.

    private final java.util.Map<Long, Object> stateCache =
            new java.util.concurrent.ConcurrentHashMap<>();
    private Object stateProxy;
    /** v44_23: колбэк на каждое onChangeEvent (binder-поток) — для мгновенной индикации. */
    public Runnable stateListener;

    /** v41: подписка на выбранные пропы — события обновляют кэш состояний. */
    public void unsubscribe() {
        if (stateProxy != null && propManager != null) {
            try {
                Class<?> itf = Class.forName("bw.car.hardware.property.CarPropertyManager$CarPropertyEventListener");
                propManager.getClass().getMethod("unregisterListener", itf).invoke(propManager, stateProxy);
            } catch (Throwable ignored) {}
            stateProxy = null;
            stateCache.clear();
        }
    }

    public String subscribe(final int... propIds) {
        if (!connected) return "FAIL: not connected";
        try {
            final Class<?> itf = Class.forName(
                    "bw.car.hardware.property.CarPropertyManager$CarPropertyEventListener");
            if (stateProxy == null) {
                stateProxy = java.lang.reflect.Proxy.newProxyInstance(
                        itf.getClassLoader(), new Class<?>[]{itf},
                        (p, method, args) -> {
                            String mn = method.getName();
                            try {
                                if ("hashCode".equals(mn)) return System.identityHashCode(p);
                                if ("equals".equals(mn)) return p == (args != null && args.length > 0 ? args[0] : null);
                                if ("toString".equals(mn)) return "iJoyStateProxy";
                                if ("onChangeEvent".equals(mn) && args != null && args.length == 1 && args[0] != null) {
                                    Object v = args[0];
                                    Class<?> vc = v.getClass();
                                    if (mValGetValue == null) mValGetValue = vc.getMethod("getValue");
                                    if (mValGetAreaId == null) mValGetAreaId = vc.getMethod("getAreaId");
                                    int id = (Integer) vc.getMethod("getPropertyId").invoke(v);
                                    Object val = mValGetValue.invoke(v);
                                    int area = 0;
                                    try { area = (Integer) mValGetAreaId.invoke(v); } catch (Throwable ignored) {}
                                    stateCache.put(((long) id << 32) | (area & 0xFFFFFFFFL), val);
                                    // v44_23: уведомляем UI-слой о событии (мгновенная индикация)
                                    if (stateListener != null) {
                                        try { stateListener.run(); } catch (Throwable ignored) {}
                                    }
                                }
                            } catch (Throwable ignored) {}
                            Class<?> rt = method.getReturnType();
                            if (rt == boolean.class) return false;
                            if (rt == int.class) return 0;
                            if (rt == long.class) return 0L;
                            if (rt == float.class) return 0f;
                            if (rt == double.class) return 0d;
                            if (rt == short.class) return (short) 0;
                            if (rt == byte.class) return (byte) 0;
                            if (rt == char.class) return (char) 0;
                            return null;
                        });
            }
            java.lang.reflect.Method mReg = propManager.getClass()
                    .getMethod("registerListener", itf, int.class, float.class);
            int ok = 0, fail = 0;
            for (int id : propIds) {
                try {
                    Object r = mReg.invoke(propManager, stateProxy, id, 0f);
                    if (Boolean.FALSE.equals(r)) fail++; else ok++;
                } catch (Throwable t) { fail++; }
            }
            return "OK " + ok + " подписок" + (fail > 0 ? ", отказов " + fail : "");
        } catch (Throwable t) {
            return "FAIL: " + chain(t);
        }
    }

    /** v41: свежее значение из кэша подписки; null — события ещё не было. */
    public Object getCached(int propId, int areaId) {
        return stateCache.get(((long) propId << 32) | (areaId & 0xFFFFFFFFL));
    }

    // ---------- кнопки руля: CarInputManager ("car_input") ----------
    // Проп 0x21410160 вне конфига подписок (st=-1), а registerInputListener —
    // штатный канал: диспетчер рассылает onKeyEvent ВСЕМ подписчикам ключа
    // (CopyOnWriteArrayList, без consume), поэтому Carlinkit/система не страдают.

    public interface KeyCallback {
        void onKey(int keyCode, int action); // action: KeyEvent.ACTION_DOWN=0 / UP=1
    }

    private Object inputProxy;

    /** Ключи из mKeyActionMap BwCarService (bw_dump): руль + панель.
     *  v42: добавлены стандартные Android media-коды (VOL±/PLAY/STOP/NEXT/PREV/MUTE) —
     *  если руль шлёт их как стандартные, поймаем; кастомные 10xx/12xx размечаем по факту. */
    public static final int[] BW_KEYS = {
            1006, 1010, 1011, 1012, 1033, 1035, 1044, 1046, 1053, 1055, 1100, 1205, 1206, 1207,
            24, 25, 85, 86, 87, 88, 91, 126, 127,
    };

    /** v42: объединение списка сервиса и нашего (без дублей) — не теряем клавиши,
     *  если getAllHandleKeys() отдал урезанный список. */
    private static int[] unionKeys(int[] a, int[] b) {
        java.util.LinkedHashSet<Integer> s = new java.util.LinkedHashSet<>();
        if (a != null) for (int x : a) s.add(x);
        if (b != null) for (int x : b) s.add(x);
        int[] r = new int[s.size()]; int i = 0;
        for (int x : s) r[i++] = x;
        return r;
    }

    /** Подписка на аппаратные кнопки. Вызывать после connect(), поток любой. */
    public String startKeyListener(final KeyCallback cb) {
        if (!connected) return "FAIL: not connected";
        if (inputMgr == null) return "FAIL: car_input manager = null";
        try {
            final Class<?> itf = Class.forName("bw.car.input.CarInputManager$CarInputListener");
            Object proxy = java.lang.reflect.Proxy.newProxyInstance(
                    itf.getClassLoader(), new Class<?>[]{itf},
                    (p, method, args) -> {
                        String mn = method.getName();
                        try {
                            // Object-методы: как в sniff-прокси (v13), иначе NPE в HashMap
                            if ("hashCode".equals(mn)) return System.identityHashCode(p);
                            if ("equals".equals(mn)) return p == (args != null && args.length > 0 ? args[0] : null);
                            if ("toString".equals(mn)) return "iJoyKeyProxy";
                            if ("onKeyEvent".equals(mn) && args != null && args.length == 1 && args[0] != null) {
                                Object ev = args[0];
                                Class<?> ec = ev.getClass();
                                int code = (Integer) ec.getMethod("getKeyCode").invoke(ev);
                                int action = (Integer) ec.getMethod("getAction").invoke(ev);
                                cb.onKey(code, action);
                            }
                        } catch (Throwable ignored) {}
                        Class<?> rt = method.getReturnType();
                        if (rt == boolean.class) return false;
                        if (rt == int.class) return 0;
                        if (rt == long.class) return 0L;
                        if (rt == float.class) return 0f;
                        if (rt == double.class) return 0d;
                        return null;
                    });
            // v42: список сервиса + наш (BW_KEYS со стандартными media-кодами) — объединяем,
            // чтобы не потерять клавиши при урезанном getAllHandleKeys()
            int[] srv = null;
            try {
                Object all = inputMgr.getClass().getMethod("getAllHandleKeys").invoke(inputMgr);
                if (all instanceof int[] && ((int[]) all).length > 0) srv = (int[]) all;
            } catch (Throwable ignored) {}
            int[] keys = unionKeys(srv, BW_KEYS);
            String src = srv != null ? "getAllHandleKeys+BW_KEYS" : "BW_KEYS";
            String via;
            try {
                inputMgr.getClass()
                        .getMethod("registerInputListener", itf, int[].class)
                        .invoke(inputMgr, proxy, keys);
                via = "register(l,keys)";
            } catch (NoSuchMethodException e) {
                // запасной вариант с явным приоритетом (DEFAULT=0..4, берём минимальный —
                // v42: если VOL±/NEXT/PREV не приходят, пробуем поднять приоритет по логу)
                inputMgr.getClass()
                        .getMethod("registerInputListener", itf, int[].class, int.class)
                        .invoke(inputMgr, proxy, keys, 0);
                via = "register(l,keys,prio=0)";
            }
            inputProxy = proxy;
            StringBuilder ks = new StringBuilder();
            for (int i = 0; i < keys.length; i++) { if (i > 0) ks.append(','); ks.append(keys[i]); }
            return "OK: " + src + " " + via + " [" + keys.length + " клавиш: " + ks + "]";
        } catch (Throwable t) {
            Throwable c = t.getCause() != null ? t.getCause() : t;
            return "FAIL: " + c.getClass().getSimpleName() + " " + c.getMessage();
        }
    }

    public void stopKeyListener() {
        if (inputProxy != null && inputMgr != null) {
            try {
                Class<?> itf = Class.forName("bw.car.input.CarInputManager$CarInputListener");
                inputMgr.getClass().getMethod("unregisterInputListener", itf)
                        .invoke(inputMgr, inputProxy);
            } catch (Throwable ignored) {}
            inputProxy = null;
        }
    }

    // ---------- DISP-кнопка панели (коды 1010/1011): запуск дашборда ----------
    // Подписка ТОЛЬКО на DISP — медиа-клавиши не регистрируем, штатный звук/треки живы.
    private Object dispProxy;
    public static final int[] DISP_KEYS = {1010, 1011};

    /** Вызывать после connect(), поток любой. */
    public String startDispLaunch(final KeyCallback cb) {
        if (!connected) return "FAIL: not connected";
        if (inputMgr == null) return "FAIL: car_input manager = null";
        stopDispLaunch();   // v46_8: перерегистрация без дублей (как в startWheelKeys)
        try {
            final Class<?> itf = Class.forName("bw.car.input.CarInputManager$CarInputListener");
            Object proxy = java.lang.reflect.Proxy.newProxyInstance(
                    itf.getClassLoader(), new Class<?>[]{itf},
                    (p, method, args) -> {
                        String mn = method.getName();
                        try {
                            if ("hashCode".equals(mn)) return System.identityHashCode(p);
                            if ("equals".equals(mn)) return p == (args != null && args.length > 0 ? args[0] : null);
                            if ("toString".equals(mn)) return "iJoyDispProxy";
                            if ("onKeyEvent".equals(mn) && args != null && args.length == 1 && args[0] != null) {
                                Object ev = args[0];
                                Class<?> ec = ev.getClass();
                                int code = (Integer) ec.getMethod("getKeyCode").invoke(ev);
                                int action = (Integer) ec.getMethod("getAction").invoke(ev);
                                cb.onKey(code, action);
                            }
                        } catch (Throwable ignored) {}
                        Class<?> rt = method.getReturnType();
                        if (rt == boolean.class) return false;
                        if (rt == int.class) return 0;
                        if (rt == long.class) return 0L;
                        if (rt == float.class) return 0f;
                        if (rt == double.class) return 0d;
                        return null;
                    });
            // v44_17: priority 4 (максимум) — сервисный callbackKeyEvent отдаёт клавишу
            // только высшему приоритету, штатный обработчик часов DISP не получает событие.
            try {
                inputMgr.getClass().getMethod("registerInputListener", itf, int[].class, int.class)
                        .invoke(inputMgr, proxy, DISP_KEYS, 4);
            } catch (NoSuchMethodException e) {
                int[] prio = new int[DISP_KEYS.length];
                java.util.Arrays.fill(prio, 4);
                inputMgr.getClass().getMethod("registerInputListener", itf, int[].class, int[].class)
                        .invoke(inputMgr, proxy, DISP_KEYS, prio);
            }
            dispProxy = proxy;
            return "OK: DISP keys [1010,1011] priority=4";
        } catch (Throwable t) {
            Throwable c = t.getCause() != null ? t.getCause() : t;
            return "FAIL: " + c.getClass().getSimpleName() + " " + c.getMessage();
        }
    }

    public void stopDispLaunch() {
        if (dispProxy != null && inputMgr != null) {
            try {
                Class<?> itf = Class.forName("bw.car.input.CarInputManager$CarInputListener");
                inputMgr.getClass().getMethod("unregisterInputListener", itf)
                        .invoke(inputMgr, dispProxy);
            } catch (Throwable ignored) {}
            dispProxy = null;
        }
    }

    // ---------- v45_14: перехват кнопки MODE → наше МЕДИА ----------
    // В ходу только 2 кнопки: DISP (запуск дашборда, отдельный тумблер) и MODE (1043,
    // подтверждено полем). Перехватываем ТОЛЬКО MODE priority 4 → открываем наше МЕДИА.
    public static final int[] WHEEL_KEYS = {1043};
    private Object wheelKeysProxy;

    public String startWheelKeys(final KeyCallback cb) {
        if (!connected) return "FAIL: not connected";
        if (inputMgr == null) return "FAIL: car_input manager = null";
        stopWheelKeys();
        try {
            final Class<?> itf = Class.forName("bw.car.input.CarInputManager$CarInputListener");
            // v45_24 (Б1): MODE — КОРОТКОЕ нажатие. Удержание с автоповторами не листает
            // источники: DOWN repeat=0 планирует действие на 1,2 с (страховка, если ГУ не шлёт
            // UP для 1043), isLongPress снимает план и ставит метку, UP без метки выполняет
            // сразу. fired-метка исключает двойное срабатывание (план + поздний UP).
            final android.os.Handler wh = new android.os.Handler(android.os.Looper.getMainLooper());
            final boolean[] longMark = {false};
            final boolean[] fired = {false};
            final Runnable[] pending = {null};
            Object proxy = java.lang.reflect.Proxy.newProxyInstance(
                    itf.getClassLoader(), new Class<?>[]{itf},
                    (p, method, args) -> {
                        String mn = method.getName();
                        try {
                            if ("hashCode".equals(mn)) return System.identityHashCode(p);
                            if ("equals".equals(mn)) return p == (args != null && args.length > 0 ? args[0] : null);
                            if ("toString".equals(mn)) return "iJoyWheelKeysProxy";
                            if ("onKeyEvent".equals(mn) && args != null && args.length == 1 && args[0] != null) {
                                Object ev = args[0];
                                Class<?> ec = ev.getClass();
                                int code = (Integer) ec.getMethod("getKeyCode").invoke(ev);
                                int action = (Integer) ec.getMethod("getAction").invoke(ev);
                                int repeat = 0;
                                boolean lp = false;
                                try { repeat = (Integer) ec.getMethod("getRepeatCount").invoke(ev); } catch (Throwable ignored) {}
                                try { lp = (Boolean) ec.getMethod("isLongPress").invoke(ev); } catch (Throwable ignored) {}
                                // каждый DOWN/UP в лог — после поездки видно, приходит ли UP для 1043
                                android.util.Log.i("iJoyDash", "MODE KEY " + code + " action=" + action
                                        + " repeat=" + repeat + " long=" + lp);
                                if (lp) {
                                    longMark[0] = true;
                                    if (pending[0] != null) { wh.removeCallbacks(pending[0]); pending[0] = null; }
                                } else if (action == android.view.KeyEvent.ACTION_DOWN && repeat == 0) {
                                    longMark[0] = false;
                                    fired[0] = false;
                                    final int fcode = code;
                                    Runnable r = () -> { pending[0] = null; fired[0] = true; cb.onKey(fcode, 0); };
                                    pending[0] = r;
                                    wh.postDelayed(r, 1200);
                                } else if (action == android.view.KeyEvent.ACTION_UP) {
                                    if (pending[0] != null) { wh.removeCallbacks(pending[0]); pending[0] = null; }
                                    if (!longMark[0] && !fired[0]) cb.onKey(code, 0);
                                    longMark[0] = false;
                                    fired[0] = false;
                                }
                            }
                        } catch (Throwable ignored) {}
                        Class<?> rt = method.getReturnType();
                        if (rt == boolean.class) return false;
                        if (rt == int.class) return 0;
                        if (rt == long.class) return 0L;
                        if (rt == float.class) return 0f;
                        if (rt == double.class) return 0d;
                        return null;
                    });
            try {
                inputMgr.getClass().getMethod("registerInputListener", itf, int[].class, int.class)
                        .invoke(inputMgr, proxy, WHEEL_KEYS, 4);
            } catch (NoSuchMethodException e) {
                int[] prio = new int[WHEEL_KEYS.length];
                java.util.Arrays.fill(prio, 4);
                inputMgr.getClass().getMethod("registerInputListener", itf, int[].class, int[].class)
                        .invoke(inputMgr, proxy, WHEEL_KEYS, prio);
            }
            wheelKeysProxy = proxy;
            return "OK: MODE key [1043] priority=4";
        } catch (Throwable t) {
            Throwable c = t.getCause() != null ? t.getCause() : t;
            return "FAIL: " + c.getClass().getSimpleName() + " " + c.getMessage();
        }
    }

    public void stopWheelKeys() {
        if (wheelKeysProxy != null && inputMgr != null) {
            try {
                Class<?> itf = Class.forName("bw.car.input.CarInputManager$CarInputListener");
                inputMgr.getClass().getMethod("unregisterInputListener", itf)
                        .invoke(inputMgr, wheelKeysProxy);
            } catch (Throwable ignored) {}
            wheelKeysProxy = null;
        }
    }

    // ---------- v45_36: кнопки звонка на руле (1053 телефон, 1054 вторая) ----------
    // По прошивке: CarInputService.handleKeyEvent во время звонка подменяет 1054→1053
    // (isInCallSource = TelecomManager.isRinging()/isInCall()); штатная InCallServiceImpl
    // обрабатывает 1053: короткое = поднять (входящий) / положить (разговор), длинное =
    // отклонить. Подписываем оба кода priority 4 ТОЛЬКО при нашей звонилке (opt-in).
    public interface CallKeyCallback {
        void onCallKey(int keyCode, int action, int repeat, boolean isLong);
    }
    public static final int[] CALL_KEYS = {1053, 1054};
    private Object callKeysProxy;

    public String startCallKeys(final CallKeyCallback cb) {
        if (!connected) return "FAIL: not connected";
        if (inputMgr == null) return "FAIL: car_input manager = null";
        stopCallKeys();
        try {
            final Class<?> itf = Class.forName("bw.car.input.CarInputManager$CarInputListener");
            Object proxy = java.lang.reflect.Proxy.newProxyInstance(
                    itf.getClassLoader(), new Class<?>[]{itf},
                    (p, method, args) -> {
                        String mn = method.getName();
                        try {
                            if ("hashCode".equals(mn)) return System.identityHashCode(p);
                            if ("equals".equals(mn)) return p == (args != null && args.length > 0 ? args[0] : null);
                            if ("toString".equals(mn)) return "iJoyCallKeysProxy";
                            if ("onKeyEvent".equals(mn) && args != null && args.length == 1 && args[0] != null) {
                                Object ev = args[0];
                                Class<?> ec = ev.getClass();
                                int code = (Integer) ec.getMethod("getKeyCode").invoke(ev);
                                int action = (Integer) ec.getMethod("getAction").invoke(ev);
                                int repeat = 0; boolean lp = false;
                                try { repeat = (Integer) ec.getMethod("getRepeatCount").invoke(ev); } catch (Throwable ignored) {}
                                try { lp = (Boolean) ec.getMethod("isLongPress").invoke(ev); } catch (Throwable ignored) {}
                                android.util.Log.i("iJoyDash", "CALL KEY " + code + " action=" + action
                                        + " repeat=" + repeat + " long=" + lp);
                                cb.onCallKey(code, action, repeat, lp);
                            }
                        } catch (Throwable ignored) {}
                        Class<?> rt = method.getReturnType();
                        if (rt == boolean.class) return false;
                        if (rt == int.class) return 0;
                        if (rt == long.class) return 0L;
                        if (rt == float.class) return 0f;
                        if (rt == double.class) return 0d;
                        return null;
                    });
            try {
                inputMgr.getClass().getMethod("registerInputListener", itf, int[].class, int.class)
                        .invoke(inputMgr, proxy, CALL_KEYS, 4);
            } catch (NoSuchMethodException e) {
                int[] prio = new int[CALL_KEYS.length];
                java.util.Arrays.fill(prio, 4);
                inputMgr.getClass().getMethod("registerInputListener", itf, int[].class, int[].class)
                        .invoke(inputMgr, proxy, CALL_KEYS, prio);
            }
            callKeysProxy = proxy;
            return "OK: call keys [1053,1054] priority=4";
        } catch (Throwable t) {
            Throwable c = t.getCause() != null ? t.getCause() : t;
            return "FAIL: " + c.getClass().getSimpleName() + " " + c.getMessage();
        }
    }

    public void stopCallKeys() {
        if (callKeysProxy != null && inputMgr != null) {
            try {
                Class<?> itf = Class.forName("bw.car.input.CarInputManager$CarInputListener");
                inputMgr.getClass().getMethod("unregisterInputListener", itf)
                        .invoke(inputMgr, callKeysProxy);
            } catch (Throwable ignored) {}
            callKeysProxy = null;
        }
    }

    // ---------- v45_41 (п.6): панельная FM/AM → наше радио (вместо internet-радио) ----------
    // Коды-кандидаты 1033/1034 (radio); точный сверяется по логу FMAM KEY в поле.
    public static final int[] FMAM_KEYS = {1033, 1034};
    private Object fmamKeysProxy;

    public String startFmAmKeys(final KeyCallback cb) {
        if (!connected) return "FAIL: not connected";
        if (inputMgr == null) return "FAIL: car_input manager = null";
        stopFmAmKeys();
        try {
            final Class<?> itf = Class.forName("bw.car.input.CarInputManager$CarInputListener");
            Object proxy = java.lang.reflect.Proxy.newProxyInstance(
                    itf.getClassLoader(), new Class<?>[]{itf},
                    (p, method, args) -> {
                        String mn = method.getName();
                        try {
                            if ("hashCode".equals(mn)) return System.identityHashCode(p);
                            if ("equals".equals(mn)) return p == (args != null && args.length > 0 ? args[0] : null);
                            if ("toString".equals(mn)) return "iJoyFmAmKeysProxy";
                            if ("onKeyEvent".equals(mn) && args != null && args.length == 1 && args[0] != null) {
                                Object ev = args[0];
                                Class<?> ec = ev.getClass();
                                int code = (Integer) ec.getMethod("getKeyCode").invoke(ev);
                                int action = (Integer) ec.getMethod("getAction").invoke(ev);
                                int repeat = 0;
                                try { repeat = (Integer) ec.getMethod("getRepeatCount").invoke(ev); } catch (Throwable ignored) {}
                                android.util.Log.i("iJoyDash", "FMAM KEY " + code + " action=" + action + " repeat=" + repeat);
                                if (action == android.view.KeyEvent.ACTION_DOWN && repeat == 0) cb.onKey(code, 0);
                            }
                        } catch (Throwable ignored) {}
                        Class<?> rt = method.getReturnType();
                        if (rt == boolean.class) return false;
                        if (rt == int.class) return 0;
                        if (rt == long.class) return 0L;
                        if (rt == float.class) return 0f;
                        if (rt == double.class) return 0d;
                        return null;
                    });
            try {
                inputMgr.getClass().getMethod("registerInputListener", itf, int[].class, int.class)
                        .invoke(inputMgr, proxy, FMAM_KEYS, 4);
            } catch (NoSuchMethodException e) {
                int[] prio = new int[FMAM_KEYS.length];
                java.util.Arrays.fill(prio, 4);
                inputMgr.getClass().getMethod("registerInputListener", itf, int[].class, int[].class)
                        .invoke(inputMgr, proxy, FMAM_KEYS, prio);
            }
            fmamKeysProxy = proxy;
            return "OK: FM/AM keys [1033,1034] priority=4";
        } catch (Throwable t) {
            Throwable c = t.getCause() != null ? t.getCause() : t;
            return "FAIL: " + c.getClass().getSimpleName() + " " + c.getMessage();
        }
    }

    public void stopFmAmKeys() {
        if (fmamKeysProxy != null && inputMgr != null) {
            try {
                Class<?> itf = Class.forName("bw.car.input.CarInputManager$CarInputListener");
                inputMgr.getClass().getMethod("unregisterInputListener", itf)
                        .invoke(inputMgr, fmamKeysProxy);
            } catch (Throwable ignored) {}
            fmamKeysProxy = null;
        }
    }

    /** Дочитать скрытые свойства, которых нет в getPropertyList(). */
    public String dumpHiddenProps() {
        StringBuilder out = new StringBuilder("--- hidden (event-only) ---\n");
        for (int id : HIDDEN_PROPS) {
            int st = getStatus(id, 0); // один binder-вызов, не два
            out.append(String.format(Locale.US, "0x%08X v=%s (st=%d)\n", id, fmtVal(getRaw(id, 0), st), st));
        }
        return out.toString();
    }

    public Float getFloat(int propId) {
        Object v = getRaw(propId);
        if (v instanceof Float) return (Float) v;
        if (v instanceof Integer) return ((Integer) v).floatValue();
        return null;
    }

    public Boolean getBool(int propId) {
        Object v = getRaw(propId);
        if (v instanceof Boolean) return (Boolean) v;
        if (v instanceof Integer) return ((Integer) v) != 0;
        return null;
    }

    /** Запись int-свойства. Пропсы приборки (банк 0x214031xx) идут через CarInstrumentManager.
     *  v37: данные модулей (btState 0x214001A2, playState 0x214001A3) тоже пробуем через
     *  car_instrument — приборка читает их, не generic-банк; при отказе падаем в generic. */
    public String setInt(int propId, int value) {
        if (!connected) return "not connected";
        boolean isCluster = (propId & 0xFFFFFF00) == 0x21403100;
        // v37: btState/playState — тот же канал, что рендерит приборку (ревью B).
        boolean isClusterData = propId == 0x214001A2 || propId == 0x214001A3;
        if ((isCluster || isClusterData) && instrumentMgr != null) {
            try {
                instrumentMgr.getClass().getMethod("setIntProperty", int.class, int.class, int.class)
                        .invoke(instrumentMgr, propId, 0, value);  // приборка: GLOBAL=0 — правильно
                return "OK (via car_instrument)";
            } catch (Throwable t) {
                Throwable c = t.getCause() != null ? t.getCause() : t;
                // банк 0x214031xx обязан идти через car_instrument — отказ = FAIL;
                // данные модулей — fallback в generic (узнаём из Log.w, что канал не принял).
                if (isCluster) return "FAIL car_instrument: " + c.getClass().getSimpleName() + " " + c.getMessage();
                Log.w(TAG, "car_instrument int 0x" + Integer.toHexString(propId)
                        + " rejected: " + c.getClass().getSimpleName() + " " + c.getMessage() + " -> generic");
            }
        }
        if (mSetInt == null) return "FAIL: set-метод не найден у менеджера";
        int areaId = 0;
        { Integer a = areaMap.get(propId); if (a != null) areaId = a; }
        try {
            if (setViaClass) mSetInt.invoke(propManager, Integer.class, propId, areaId, value);
            else mSetInt.invoke(propManager, propId, areaId, value);
            return "OK area=0x" + Integer.toHexString(areaId);
        } catch (Throwable t) {
            Throwable cause = t.getCause() != null ? t.getCause() : t;
            return "FAIL: " + cause.getClass().getSimpleName() + " " + cause.getMessage();
        }
    }


    /** Запись int-свойства с явным areaId (эксперименты по зонам: 0x5/0x70/0x75/0x8005). */
    public String setIntArea(int propId, int areaId, int value) {
        if (!connected) return "not connected";
        // банк приборки с area=0 должен идти тем же путём, что и сценарии (ревью B3)
        if ((propId & 0xFFFFFF00) == 0x21403100 && areaId == 0) return setInt(propId, value);
        if (mSetInt == null) return "FAIL: set-метод не найден";
        try {
            if (setViaClass) mSetInt.invoke(propManager, Integer.class, propId, areaId, value);
            else mSetInt.invoke(propManager, propId, areaId, value);
            return "OK area=0x" + Integer.toHexString(areaId);
        } catch (Throwable t) {
            Throwable c = t.getCause() != null ? t.getCause() : t;
            return "FAIL: " + c.getClass().getSimpleName() + " " + c.getMessage();
        }
    }

    /** Запись float-свойства с автовыбором areaId. */
    public String setFloat(int propId, float value) {
        int areaId = 0;
        { Integer a = areaMap.get(propId); if (a != null) areaId = a; }
        return setFloatArea(propId, areaId, value);
    }

    /** Запись float-свойства с явным areaId (например, уставка температуры @0x8031). */
    public String setFloatArea(int propId, int areaId, float value) {
        if (!connected) return "not connected";
        if (mSetFloat == null) return "FAIL: setFloat/setProperty не найден";
        try {
            if (setFloatViaClass) mSetFloat.invoke(propManager, Float.class, propId, areaId, value);
            else mSetFloat.invoke(propManager, propId, areaId, value);
            return "OK area=0x" + Integer.toHexString(areaId) + " float=" + value;
        } catch (Throwable t) {
            Throwable c = t.getCause() != null ? t.getCause() : t;
            return "FAIL: " + c.getClass().getSimpleName() + " " + c.getMessage();
        }
    }

    /** Запись BYTES-свойства с автовыбором areaId. */
    public String setBytes(int propId, byte[] value) {
        int areaId = 0;
        { Integer a = areaMap.get(propId); if (a != null) areaId = a; }
        return setBytesArea(propId, areaId, value);
    }

    /** Запись BYTES-свойства (MEDIA_INFO 0x217001A0, NAVI_SET_DESCRIBUTE 0x217068C9 и др.). */
    public String setBytesArea(int propId, int areaId, byte[] value) {
        if (!connected) return "not connected";
        // v43.1 (из 41.2): штатный HudManager шлёт bytes тем же binder ICarProperty.setProperty,
        // что и generic-путь (CarInstrumentManager делегирует в CarPropertyManager);
        // отдельного setBytesProperty у instrument-менеджера нет — не пробуем.
        if (mSetBytes == null) return "FAIL: ни setProperty(Class,..), ни setBytesProperty не найдены";
        try {
            if (setBytesViaClass) mSetBytes.invoke(propManager, byte[].class, propId, areaId, value);
            else mSetBytes.invoke(propManager, propId, areaId, value);
            return "OK area=0x" + Integer.toHexString(areaId) + " bytes=" + value.length
                    + " via " + (setBytesViaClass ? "generic" : mSetBytes.getName());
        } catch (Throwable t) {
            Throwable c = t.getCause() != null ? t.getCause() : t;
            return "FAIL: " + c.getClass().getSimpleName() + " " + c.getMessage();
        }
    }

    /** Запись int[]-свойства (0x2141051E ID_HVAC_KEYEVENT_INPUT: {key, action}). */
    public String setIntArray(int propId, int areaId, int[] values) {
        if (!connected) return "not connected";
        if (mSetInt == null) return "FAIL: set-метод не найден";
        try {
            Integer[] boxed = new Integer[values.length];
            for (int i = 0; i < values.length; i++) boxed[i] = values[i];
            if (setViaClass) {
                mSetInt.invoke(propManager, Integer[].class, propId, areaId, boxed);
            } else {
                Method m = propManager.getClass().getMethod("setProperty", Class.class, int.class, int.class, Object.class);
                m.invoke(propManager, Integer[].class, propId, areaId, boxed);
            }
            StringBuilder sb = new StringBuilder("OK area=0x").append(Integer.toHexString(areaId)).append(" [");
            for (int i = 0; i < values.length; i++) { if (i > 0) sb.append(','); sb.append(values[i]); }
            return sb.append(']').toString();
        } catch (Throwable t) {
            Throwable c = t.getCause() != null ? t.getCause() : t;
            return "FAIL: " + c.getClass().getSimpleName() + " " + c.getMessage();
        }
    }

    /**
     * Подробный прогон одного свойства. Различает три диагноза:
     * SecurityException (нет права), IllegalArgumentException (нет в конфиге HAL),
     * status=UNAVAILABLE (заведено, но источник молчит).
     */
    public String probeVerbose(int propId) {
        if (!connected) return "not connected";
        int areaId = 0;
        { Integer a = areaMap.get(propId); if (a != null) areaId = a; }
        try {
            Object v = mGetProperty.invoke(propManager, propId, areaId);
            if (v == null) return "null (нет в конфиге HAL)";
            int st = getStatus(propId, areaId);
            Object val = v.getClass().getMethod("getValue").invoke(v);
            String stS = st == 0 ? "AVAILABLE"
                    : st == 1 ? "UNAVAILABLE(в конфиге есть, источник молчит)"
                    : st == 2 ? "ERROR" : "status=" + st;
            return stS + " area=0x" + Integer.toHexString(areaId) + " value=" + fmtVal(val, st);
        } catch (Throwable t) {
            Throwable c = t.getCause() != null ? t.getCause() : t;
            if (c instanceof SecurityException)
                return "SecurityException(нет права): " + c.getMessage();
            if (c instanceof IllegalArgumentException)
                return "IllegalArgumentException(нет в конфиге HAL): " + c.getMessage();
            return c.getClass().getSimpleName() + ": " + c.getMessage();
        }
    }

    /** Статические *_SERVICE поля bw.car.Car + что реально создаётся через getCarManager(). */
    public String dumpServices() {
        StringBuilder out = new StringBuilder("--- BW SERVICES ---\n");
        try {
            Class<?> carCls = Class.forName("bw.car.Car");
            java.util.TreeMap<String, String> svcs = new java.util.TreeMap<>();
            for (java.lang.reflect.Field f : carCls.getDeclaredFields()) {
                if (!f.getName().endsWith("_SERVICE") || f.getType() != String.class) continue;
                svcs.put((String) f.get(null), f.getName());
            }
            for (java.util.Map.Entry<String, String> e : svcs.entrySet()) {
                String res;
                try {
                    Object mgr = car.getClass().getMethod("getCarManager", String.class)
                            .invoke(car, e.getKey());
                    res = mgr != null ? "OK -> " + mgr.getClass().getSimpleName() : "null";
                } catch (Throwable t) {
                    Throwable c = t.getCause() != null ? t.getCause() : t;
                    res = "FAIL: " + c.getClass().getSimpleName() + " " + c.getMessage();
                }
                out.append(String.format(Locale.US, "%-16s %-24s %s\n",
                        e.getKey(), e.getValue(), res));
            }
        } catch (Throwable t) {
            out.append("FAIL: ").append(chain(t));
        }
        return out.toString();
    }

    public void disconnect() {
        unregisterAll();   // v44_8: та же зачистка при shutdown
        stateListener = null;   // v44_27: событие после destroy не должно звать tickNow
        if (car != null) {
            try { car.getClass().getMethod("disconnect").invoke(car); } catch (Throwable ignored) {}
        }
        connected = false;
    }
}
