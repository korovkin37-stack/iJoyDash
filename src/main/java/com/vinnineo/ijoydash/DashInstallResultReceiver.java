package com.vinnineo.ijoydash;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/** Результат закрытой сессии PackageInstaller; получатель не доступен извне приложения. */
public class DashInstallResultReceiver extends BroadcastReceiver {
    @Override public void onReceive(Context context, Intent intent) {
        DashUpdate.get(context).installerResult(intent);
    }
}
