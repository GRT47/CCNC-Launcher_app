package com.btbridge.headunit;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.util.Log;

/**
 * Starts AutoConnectService on boot when auto-reconnect is enabled.
 */
public class BootReceiver extends BroadcastReceiver {
    private static final String TAG = "BtHeadunitBoot";

    @Override
    public void onReceive(Context context, Intent intent) {
        if (intent == null) return;
        if (Intent.ACTION_BOOT_COMPLETED.equals(intent.getAction())) {
            if (AutoConnectService.isAutoEnabled(context)) {
                Log.i(TAG, "BOOT_COMPLETED -> starting AutoConnectService");
                AutoConnectService.ensureStarted(context);
            }
            if (HeadunitPrefs.isExternalDockEnabled(context)) {
                OverlayDockService.ensureRunning(context);
            }
        }
    }
}
