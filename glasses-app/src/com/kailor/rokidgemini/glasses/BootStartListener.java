package com.kailor.rokidgemini.glasses;

import android.service.notification.NotificationListenerService;
import android.util.Log;

/**
 * Rokid firmware drops manifest broadcasts, BOOT_COMPLETED included, to third-party apps whose
 * process is not running. Android binds an enabled notification listener by itself after boot,
 * so this service exists only to start the trigger service from that binding. It reads no
 * notifications.
 */
public final class BootStartListener extends NotificationListenerService {
    private static final String TAG = "GeminiBootListener";

    @Override
    public void onListenerConnected() {
        Log.i(TAG, "Listener bound by system, starting GeminiTriggerService");
        GeminiTriggerService.ensureStarted(this);
    }
}
