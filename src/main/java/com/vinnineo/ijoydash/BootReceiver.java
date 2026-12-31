package com.vinnineo.ijoydash;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/** Автостарт при загрузке ГУ. */
public class BootReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context context, Intent intent) {
        String action = intent.getAction();
        if (Intent.ACTION_BOOT_COMPLETED.equals(action) || Intent.ACTION_MY_PACKAGE_REPLACED.equals(action)) {
            // v45_42 (п.1): SPP-слушатель стартует сразу при boot (даже если UI не откроют)
            try { context.startForegroundService(new Intent(context, LinkService.class)); }
            catch (Throwable t) { context.startService(new Intent(context, LinkService.class)); }
            if (Intent.ACTION_BOOT_COMPLETED.equals(action)) {
                Intent i = new Intent(context, MainActivity.class);
                i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                context.startActivity(i);
            }
        }
    }
}
