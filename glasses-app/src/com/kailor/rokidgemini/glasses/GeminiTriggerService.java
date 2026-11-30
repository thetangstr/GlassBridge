package com.kailor.rokidgemini.glasses;

import android.app.Notification;
import android.Manifest;
import android.content.pm.PackageManager;
import android.annotation.SuppressLint;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.ServiceInfo;
import android.database.ContentObserver;
import android.provider.Settings;
import android.os.Build;
import android.net.wifi.WifiManager;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.util.Log;

/**
 * Always-running foreground service on the Rokid Glasses that intercepts
 * YodaOS hardware AI trigger broadcasts (ACTION_AI_START + backup gestures),
 * dismisses the stock Rokid AI overlay, and launches Gemini Live immediately.
 */
public final class GeminiTriggerService extends Service {
    private static final String TAG = "GeminiTriggerService";
    private static final String CHANNEL_ID = "rokid_gemini_trigger";
    private static final int NOTIF_ID = 7001;
    private static final long DEBOUNCE_MS = 1200L;

    public static final String ACTION_AI_START = "com.android.action.ACTION_AI_START";
    public static final String ACTION_TWO_FINGER_DOUBLE_TAP = "com.android.action.ACTION_TWO_FINGER_DOUBLE_TAP";
    public static final String ACTION_SPRITE_BUTTON_DOUBLE_CLICK = "com.android.action.ACTION_SPRITE_BUTTON_DOUBLE_CLICK";
    public static final String ACTION_SPRITE_BUTTON_CLICK = "com.android.action.ACTION_SPRITE_BUTTON_CLICK";
    public static final String ACTION_SPRITE_BUTTON_LONG_PRESS = "com.android.action.ACTION_SPRITE_BUTTON_LONG_PRESS";

    public static volatile String lastObservedBroadcast = "Listening...";
    private static volatile PhoneTransportClient sharedTransport = null;

    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private AssistDismissBridge assistBridge;
    private long lastTriggerMs = 0L;
    private boolean receiverRegistered = false;
    private static final String DEBUG_WIFI_SETTING = "glassbridge_keep_debug_wifi";
    private WifiManager.WifiLock debugWifiLock;
    private ContentObserver debugWifiObserver;
    private boolean observingDebugWifi;
    private boolean initialized;

    static boolean hasBluetoothPermission(Context ctx) {
        return ctx.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED;
    }

    public static synchronized PhoneTransportClient getSharedTransport(Context ctx) {
        if (!hasBluetoothPermission(ctx)) return null;
        if (sharedTransport == null) {
            sharedTransport = new PhoneTransportClient(ctx.getApplicationContext(), null);
            sharedTransport.start();
        }
        return sharedTransport;
    }

    public static void ensureStarted(Context ctx) {
        if (!hasBluetoothPermission(ctx)) {
            Log.i(TAG, "Nearby devices permission required before trigger service startup");
            return;
        }
        Intent i = new Intent(ctx, GeminiTriggerService.class);
        try {
            ctx.startForegroundService(i);
        } catch (Throwable t) {
            Log.w(TAG, "startForegroundService failed, trying startService: " + t.getMessage());
            try {
                ctx.startService(i);
            } catch (Throwable ignored) {}
        }
    }

    private final BroadcastReceiver triggerReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            if (intent == null || intent.getAction() == null) return;
            String action = intent.getAction();
            lastObservedBroadcast = action.substring(action.lastIndexOf('.') + 1);
            Log.i(TAG, "Hardware broadcast received: " + action);

            if (ACTION_AI_START.equals(action)
                    || ACTION_TWO_FINGER_DOUBLE_TAP.equals(action)
                    || ACTION_SPRITE_BUTTON_DOUBLE_CLICK.equals(action)) {
                long now = System.currentTimeMillis();
                if (now - lastTriggerMs < DEBOUNCE_MS) {
                    Log.d(TAG, "Debounced trigger: " + action);
                    return;
                }
                lastTriggerMs = now;
                launchGeminiLive(action);
            }
        }
    };

    private void launchGeminiLive(String triggerAction) {
        Log.i(TAG, "Launching Gemini Live from trigger: " + triggerAction);
        // 1. Immediately dismiss stock Rokid AI if ACTION_AI_START fired
        if (assistBridge != null) {
            assistBridge.dismissStockAi();
        }
        // 2. Launch our Gemini Live Activity right to foreground
        startLiveActivity(triggerAction, false);
        // 3. Re-assert foreground & dismiss stock AI 350ms later without re-triggering Pixel
        mainHandler.postDelayed(() -> {
            if (assistBridge != null) {
                assistBridge.dismissStockAi();
            }
            startLiveActivity(triggerAction, true);
        }, 350L);
    }

    private void startLiveActivity(String triggerAction, boolean reassertOnly) {
        Intent i = new Intent(this, LiveSessionActivity.class);
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK
                | Intent.FLAG_ACTIVITY_SINGLE_TOP
                | Intent.FLAG_ACTIVITY_REORDER_TO_FRONT);
        i.putExtra("trigger", triggerAction);
        i.putExtra("reassert", reassertOnly);
        startActivity(i);
    }

    @Override
    public void onCreate() {
        super.onCreate();
        if (!hasBluetoothPermission(this)) {
            Log.i(TAG, "Trigger service stopped: Nearby devices permission unavailable");
            stopSelf();
            return;
        }
        try {
            startInForeground();
        } catch (RuntimeException error) {
            // Permission can be revoked between the caller's check and service creation.
            Log.w(TAG, "Trigger foreground startup unavailable: " + error.getClass().getSimpleName());
            stopSelf();
            return;
        }
        initialized = true;
        assistBridge = new AssistDismissBridge(this);
        assistBridge.bind();
        registerHardwareTriggers();
        observeDebugWifiPreference();
        // Keep a quiet idle BT SPP control channel warm so AI taps connect in <50ms!
        getSharedTransport(this);
        Log.i(TAG, "GeminiTriggerService active — listening for ACTION_AI_START + warm BT SPP");
    }

    /** Debugging is opt-in; ordinary Bluetooth sessions do not hold a Wi-Fi lock. */
    private void observeDebugWifiPreference() {
        observingDebugWifi = true;
        debugWifiObserver = new ContentObserver(mainHandler) {
            @Override public void onChange(boolean selfChange) { updateDebugWifiLock(); }
        };
        try {
            getContentResolver().registerContentObserver(
                    Settings.Global.getUriFor(DEBUG_WIFI_SETTING), false, debugWifiObserver);
        } catch (Throwable t) {
            Log.w(TAG, "Could not observe debug Wi-Fi preference: " + t.getMessage());
        }
        updateDebugWifiLock();
    }

    private void updateDebugWifiLock() {
        if (!observingDebugWifi) return;
        try {
            boolean enabled = Settings.Global.getInt(getContentResolver(), DEBUG_WIFI_SETTING, 0) == 1;
            if (!enabled) {
                if (debugWifiLock != null && debugWifiLock.isHeld()) {
                    debugWifiLock.release();
                    Log.i(TAG, "Debug Wi-Fi lock released");
                }
                return;
            }
            if (debugWifiLock == null) {
                WifiManager wifi = (WifiManager) getApplicationContext().getSystemService(WIFI_SERVICE);
                if (wifi == null) return;
                debugWifiLock = wifi.createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "GlassBridgeDebugWifi");
                debugWifiLock.setReferenceCounted(false);
            }
            if (!debugWifiLock.isHeld()) {
                debugWifiLock.acquire();
                Log.i(TAG, "Opt-in debug Wi-Fi lock acquired");
            }
        } catch (Throwable t) {
            Log.w(TAG, "Debug Wi-Fi lock unavailable: " + t.getMessage());
        }
    }

    private void startInForeground() {
        NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        if (nm != null) {
            NotificationChannel ch = new NotificationChannel(
                    CHANNEL_ID, "Gemini Live AI Trigger", NotificationManager.IMPORTANCE_LOW);
            nm.createNotificationChannel(ch);
        }
        Notification notif = new Notification.Builder(this, CHANNEL_ID)
                .setContentTitle("Gemini Live Ready")
                .setContentText("Tap/hold for AI to talk with Gemini")
                .setSmallIcon(android.R.drawable.ic_btn_speak_now)
                .setOngoing(true)
                .build();
        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(NOTIF_ID, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE);
        } else {
            startForeground(NOTIF_ID, notif);
        }
    }

    // API 33+ explicitly exports the system hardware-trigger receiver. The guarded
    // API 31-32 branch predates those export flags and must use the legacy overload.
    @SuppressLint("UnspecifiedRegisterReceiverFlag")
    private void registerHardwareTriggers() {
        if (receiverRegistered) return;
        IntentFilter filter = new IntentFilter();
        filter.addAction(ACTION_AI_START);
        filter.addAction(ACTION_TWO_FINGER_DOUBLE_TAP);
        filter.addAction(ACTION_SPRITE_BUTTON_DOUBLE_CLICK);
        filter.addAction(ACTION_SPRITE_BUTTON_CLICK);
        filter.addAction(ACTION_SPRITE_BUTTON_LONG_PRESS);
        filter.setPriority(IntentFilter.SYSTEM_HIGH_PRIORITY);
        if (Build.VERSION.SDK_INT >= 33) {
            registerReceiver(triggerReceiver, filter, Context.RECEIVER_EXPORTED);
        } else {
            registerReceiver(triggerReceiver, filter);
        }
        receiverRegistered = true;
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (!initialized || !hasBluetoothPermission(this)) {
            stopSelf();
            return START_NOT_STICKY;
        }
        return START_STICKY;
    }

    @Override
    public void onDestroy() {
        super.onDestroy();
        observingDebugWifi = false;
        if (debugWifiObserver != null) {
            try { getContentResolver().unregisterContentObserver(debugWifiObserver); } catch (Throwable ignored) {}
            debugWifiObserver = null;
        }
        if (debugWifiLock != null && debugWifiLock.isHeld()) debugWifiLock.release();
        if (receiverRegistered) {
            try { unregisterReceiver(triggerReceiver); } catch (Throwable ignored) {}
            receiverRegistered = false;
        }
        if (assistBridge != null) {
            assistBridge.unbind();
        }
        synchronized (GeminiTriggerService.class) {
            if (sharedTransport != null) {
                sharedTransport.stop();
                sharedTransport = null;
            }
        }
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
