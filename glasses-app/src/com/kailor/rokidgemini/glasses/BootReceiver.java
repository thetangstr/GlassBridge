package com.kailor.rokidgemini.glasses;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.util.Log;

public final class BootReceiver extends BroadcastReceiver {
    private static final String TAG = "GeminiBootReceiver";

    @Override
    public void onReceive(Context context, Intent intent) {
        String action = intent == null ? null : intent.getAction();
        if (!Intent.ACTION_BOOT_COMPLETED.equals(action)
                && !Intent.ACTION_MY_PACKAGE_REPLACED.equals(action)) return;
        if (context.checkSelfPermission(android.Manifest.permission.BLUETOOTH_CONNECT)
                != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            Log.i(TAG, "Open GlassBridge to complete Bluetooth setup before auto-start");
            return;
        }
        Log.i(TAG, "Boot received (" + (intent != null ? intent.getAction() : "null") + "), starting GeminiTriggerService");
        GeminiTriggerService.ensureStarted(context);
    }
}
