package com.vinnineo.ijoydash;

import android.telecom.Call;
import android.telecom.InCallService;
import android.content.Intent;
import android.util.Log;

import java.util.ArrayList;
import java.util.List;

/** v45_35: наш telecom InCallService (default dialer) — управление звонками штатным Call. */
public class IJoyInCallService extends InCallService {
    private static final String TAG = "iJoyDash";
    public static volatile IJoyInCallService instance;
    public interface Listener { void onCallsChanged(); }
    public static volatile Listener listener;

    private final List<Call> calls = new ArrayList<>();
    private PhoneCenter phone;
    private boolean audioOn;
    private final Call.Callback cb = new Call.Callback() {
        @Override public void onStateChanged(Call call, int state) { routeAudio(); fire(); }
        @Override public void onDetailsChanged(Call call, Call.Details details) { fire(); }
    };

    @Override public void onCreate() {
        super.onCreate();
        instance = this;
        phone = new PhoneCenter(this, s -> Log.i(TAG, s));
        phone.init(() -> {
            audioOn = false;
            routeAudio();
        });
        Log.i(TAG, "ТЕЛЕФОН: InCallService создан");
    }
    @Override public void onDestroy() {
        instance = null;
        if (phone != null) phone.close();   // v46_8: снять BT profile-прокси (иначе держат listener вечно)
        super.onDestroy();
    }

    @Override public void onCallAdded(Call call) {
        super.onCallAdded(call);
        calls.add(call);
        call.registerCallback(cb);
        Log.i(TAG, "ТЕЛЕФОН: звонок добавлен state=" + call.getState());
        Intent i = new Intent(this, CallOverlayActivity.class);
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);   // v46_8: не складывать оверлей в стопку
        startActivity(i);
        routeAudio();
        fire();
    }

    @Override public void onCallRemoved(Call call) {
        super.onCallRemoved(call);
        call.unregisterCallback(cb);
        calls.remove(call);
        Log.i(TAG, "ТЕЛЕФОН: звонок убран");
        routeAudio();
        fire();
    }

    /** Штатный приём InCallServiceImpl.handleAudio: HFP-аудио на активный звонок. */
    private void routeAudio() {
        if (phone == null) return;
        boolean want = false;
        for (Call c : calls) if (c.getState() == Call.STATE_ACTIVE) want = true;
        if (want == audioOn) return;
        if (phone.routeAudio(want)) {
            audioOn = want;
            Log.i(TAG, "ТЕЛЕФОН: HFP аудио — запрос " + (want ? "подключения" : "отключения") + " принят");
        }
    }

    private void fire() {
        Listener l = listener;
        if (l != null) l.onCallsChanged();
    }

    public Call current() { return calls.isEmpty() ? null : calls.get(calls.size() - 1); }

    // v45_44: telecom Call.* + HFP-команда профиля (для HFP-звонка telecom не доходит до AG)
    public void answer() { Call c = current(); if (c != null) c.answer(android.telecom.VideoProfile.STATE_AUDIO_ONLY); if (phone != null) phone.hfpAccept(); }
    public void reject() { Call c = current(); if (c != null) c.reject(false, null); if (phone != null) phone.hfpReject(); }
    public void hangup() { Call c = current(); if (c != null) c.disconnect(); if (phone != null) phone.hfpTerminate(); }
    public void hold(boolean on) { Call c = current(); if (c != null) { if (on) c.hold(); else c.unhold(); } }
    public void dtmf(char ch) {
        Call c = current();
        if (c == null) return;
        try {
            // playDtmfChar скрыт в публичном SDK, но public в framework (платформенная подпись)
            java.lang.reflect.Method m = Call.class.getMethod("playDtmfChar", char.class);
            m.invoke(c, ch);
        } catch (Throwable t) { Log.i(TAG, "ТЕЛЕФОН: DTMF FAIL " + t); }
    }
}
