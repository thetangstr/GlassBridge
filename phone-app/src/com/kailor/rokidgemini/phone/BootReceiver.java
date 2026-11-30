package com.kailor.rokidgemini.phone;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.util.Log;

/**
 * Automatically starts GeminiBridgeService on Pixel boot or app update
 * so the Rokid Glasses AI trigger works permanently without opening the app.
 */
public final class BootReceiver extends BroadcastReceiver {
    private static final String TAG = "PixelBootReceiver";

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
        Log.i(TAG, "Received " + (intent != null ? intent.getAction() : "null") + " -> starting GeminiBridgeService");
        try {
            context.startForegroundService(new Intent(context, GeminiBridgeService.class));
        } catch (Throwable t) {
            Log.w(TAG, "Could not auto-start GeminiBridgeService: " + t.getMessage());
        }
    }
}
