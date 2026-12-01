package com.kailor.rokidgemini.glasses;

import android.Manifest;
import android.annotation.SuppressLint;
import android.app.Activity;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageManager;
import android.graphics.Typeface;
import android.media.AudioManager;
import android.media.ToneGenerator;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.WindowManager;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.kailor.rokidgemini.proto.WireProtocol;

import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/**
 * Ultra-subtle peripheral monochrome HUD for Rokid Glasses (480x640).
 * - Almost all of the lens is pure #000000 black (transparent on the waveguide),
 *   so nothing blocks your eyes.
 * - Upper-right service identity and the latest 3 bottom caption lines
 *   which auto-fade back to transparent black 7 seconds after the last caption update.
 * - On-demand headless Camera2 captures are transferred over Bluetooth to the Pixel
 *   with ZERO camera preview on the glasses.
 */
public final class LiveSessionActivity extends Activity {
    private static final String TAG = "LiveSessionActivity";
    private static final int CAPTION_GREEN = 0xFF00CC52; // Crisp but comfortable green
    private static final int SUBTLE_GREEN = 0xFF005C24;  // Very subtle status dot/line
    private static final int BLACK = 0xFF000000;         // Transparent on waveguide
    private static final int REQ_PERMS = 101;
    private static final long CAPTION_FADE_MS = 7000L;
    private static final String ACTION_WEAR_CHANGED = "com.rokid.sprite.ACTION_TAKE_STATUS_CHANGED";
    private static final String WEAR_STATE_EXTRA = "glasses_take_state";
    private static final String WEAR_EVENT_SENDER_PERMISSION = "android.permission.DEVICE_POWER";

    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private TextView captionView;
    private TextView tinyStatusView;

    private final Runnable fadeCaptionTask = () -> {
        if (captionView != null) {
            captionView.setText("");
            captionView.setVisibility(View.INVISIBLE);
        }
    };

    private final BroadcastReceiver wearReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            if (!ACTION_WEAR_CHANGED.equals(intent.getAction())
                    || !"0".equals(intent.getStringExtra(WEAR_STATE_EXTRA)) || isFinishing()) return;
            Log.i(TAG, "Glasses removed; closing the HUD and ending its session");
            stopSession();
            // The Rokid assistant force-stops the foreground third-party task on fold.
            // Remove our task on take-off while the temple listener can still stay running.
            finishAndRemoveTask();
        }
    };

    private PhoneTransportClient transport;
    private HeadlessCameraCapture cameraCapture;

    private volatile String phoneState = "LINKING";
    private volatile String camState = "CAM";
    private int framesSent = 0;
    private boolean sessionActive = false;
    private long lastStartCmdMs = 0L;
    private int rotationOverride = -1;
    private boolean liveReady = false;
    private volatile CaptureToken activeCapture;
    private long startedConnectionGeneration = -1;
    private Runnable captureWatchdog;
    private Runnable reconnectNotice;
    private long reconnectNoticeEpoch;
    private long reconnectNoticeConnectionGeneration = -1;
    private boolean reconnectNoticeShown;

    private static final class CaptureToken {
        final long id;
        final long earliestFrameNs;
        CaptureToken(long nowNs) { id = nowNs; earliestFrameNs = nowNs; }
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);

        buildSubtleHud();
        registerWearReceiver();
        requestMissingPermissionsIfNeeded();
        startSession();
    }

    // API 31–32 use the legacy overload. Both registrations require a privileged sender.
    @SuppressLint("UnspecifiedRegisterReceiverFlag")
    private void registerWearReceiver() {
        IntentFilter wearFilter = new IntentFilter(ACTION_WEAR_CHANGED);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(wearReceiver, wearFilter, WEAR_EVENT_SENDER_PERMISSION, null,
                    Context.RECEIVER_EXPORTED);
        } else {
            registerReceiver(wearReceiver, wearFilter, WEAR_EVENT_SENDER_PERMISSION, null);
        }
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        boolean reassertOnly = intent != null && intent.getBooleanExtra("reassert", false);
        if (!sessionActive) {
            startSession();
        } else if (!reassertOnly) {
            requestFreshSnapshot();
        }
    }

    private void requestFreshSnapshot() {
        if (transport != null && transport.isConnected()) {
            beginCapture(false);
        } else if (transport != null) {
            transport.wakeAndReconnectNow();
        }
        updateSubtleStatus();
    }

    // Main-thread only. One initial capture for each fully initialized transport generation.
    private void connectedOnMain(PhoneTransportClient client, long generation) {
        if (!sessionActive || client != transport || !client.isConnected()
                || generation != client.getConnectionGeneration()
                || generation == startedConnectionGeneration) return;
        cancelReconnectNotice();
        startedConnectionGeneration = generation;
        beginCapture(true);
    }

    private void beginCapture(boolean force) {
        if (!sessionActive || transport == null || !transport.isConnected()) return;
        long now = SystemClock.elapsedRealtime();
        if (!force && now - lastStartCmdMs <= 1500L) return;
        cancelReconnectNotice();
        lastStartCmdMs = now;
        CaptureToken token = new CaptureToken(SystemClock.elapsedRealtimeNanos());
        activeCapture = token; // Fence old acquired frames before any camera or control work.
        liveReady = false;
        phoneState = "SNAP";
        cancelCaptureWatchdog();
        transport.sendControlJson("{\"cmd\":\"start_session\",\"voice_capture\":true,\"capture_id\":"
                + token.id + "}");
        startCameraCapture();
        if (cameraCapture != null) cameraCapture.setPaused(false);
        captureWatchdog = () -> {
            if (!sessionActive || activeCapture != token) return;
            stopCameraCapture();
            liveReady = false;
            phoneState = "CAMERA";
            updateSubtleStatus();
            showCaption("No photo arrived. Wear the glasses, then hold AI to retry.", true);
        };
        mainHandler.postDelayed(captureWatchdog, 12000L);
        showCaption(force ? "Preparing photo — wait for two beeps…"
                : "Refreshing photo — wait for two beeps…", true);
        updateSubtleStatus();
        Log.i(TAG, "Capture requested id=" + token.id);
    }

    private void cancelCaptureWatchdog() {
        if (captureWatchdog != null) mainHandler.removeCallbacks(captureWatchdog);
        captureWatchdog = null;
    }

    // Main-thread only. A short transport interruption should not erase a readable answer.
    private void scheduleReconnectNotice(PhoneTransportClient client, long generation) {
        if (generation != reconnectNoticeConnectionGeneration) {
            cancelReconnectNotice();
            reconnectNoticeConnectionGeneration = generation;
        }
        if (reconnectNotice != null || reconnectNoticeShown) return;
        long epoch = reconnectNoticeEpoch;
        reconnectNotice = () -> {
            reconnectNotice = null;
            if (epoch != reconnectNoticeEpoch || !sessionActive || client != transport
                    || client.isConnected() || generation != client.getConnectionGeneration()
                    || activeCapture != null || !"OFFLINE".equals(phoneState)) return;
            reconnectNoticeShown = true;
            showCaption("Reconnecting to Pixel. Check Bluetooth and open GlassBridge if needed.", true);
        };
        mainHandler.postDelayed(reconnectNotice, 2500L);
    }

    private void cancelReconnectNotice() {
        if (reconnectNotice != null) mainHandler.removeCallbacks(reconnectNotice);
        reconnectNotice = null;
        reconnectNoticeEpoch++;
        reconnectNoticeConnectionGeneration = -1;
        reconnectNoticeShown = false;
    }

    private void buildSubtleHud() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(BLACK);
        root.setPadding(dp(16), dp(8), dp(16), dp(14));

        // Keep the center of the field of view transparent.
        View clearFovSpacer = new View(this);
        clearFovSpacer.setBackgroundColor(BLACK);
        root.addView(clearFovSpacer, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));

        // Latest captions occupy at most three lines at the bottom and fade when idle.
        captionView = new TextView(this);
        captionView.setTextColor(CAPTION_GREEN);
        captionView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        captionView.setTypeface(Typeface.SANS_SERIF);
        captionView.setMaxLines(3);
        captionView.setLineSpacing(dp(2), 1.08f);
        captionView.setGravity(Gravity.BOTTOM | Gravity.START);
        captionView.setPadding(0, 0, 0, dp(8));
        captionView.setVisibility(View.INVISIBLE);
        root.addView(captionView, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        // Service identity at the upper-right; captions remain at the bottom.
        tinyStatusView = new TextView(this);
        tinyStatusView.setTextColor(SUBTLE_GREEN);
        tinyStatusView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10);
        tinyStatusView.setTypeface(Typeface.MONOSPACE);
        tinyStatusView.setGravity(Gravity.TOP | Gravity.RIGHT);
        root.addView(tinyStatusView, 0, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        setContentView(root);
        updateSubtleStatus();
    }

    private void showCaption(String text, boolean autoFade) {
        if (text == null || text.trim().isEmpty()) return;
        String clean = text.replace("\u200B", "").trim();
        if (clean.isEmpty()) return;
        // Keep only the latest ~150 chars so newest words are always visible
        if (clean.length() > 155) {
            clean = "…" + clean.substring(clean.length() - 150).trim();
        }
        captionView.setText(clean);
        captionView.setVisibility(View.VISIBLE);
        mainHandler.removeCallbacks(fadeCaptionTask);
        if (autoFade) {
            mainHandler.postDelayed(fadeCaptionTask, CAPTION_FADE_MS);
        }
    }

    private void updateSubtleStatus() {
        boolean paused = cameraCapture != null && cameraCapture.isPaused();
        if (paused) {
            tinyStatusView.setText("○ Gemini Live · CAM OFF");
        } else if (liveReady) {
            tinyStatusView.setText("● Gemini Live");
        } else {
            String state = "OFFLINE".equals(phoneState) ? "Reconnecting" : phoneState;
            tinyStatusView.setText("○ Gemini Live · " + state);
        }
    }

    private void requestMissingPermissionsIfNeeded() {
        String[] needed = new String[]{
                Manifest.permission.CAMERA,
                Manifest.permission.BLUETOOTH_CONNECT,
                Manifest.permission.BLUETOOTH_SCAN
        };
        List<String> missing = new ArrayList<>();
        for (String p : needed) {
            if (checkSelfPermission(p) != PackageManager.PERMISSION_GRANTED) {
                missing.add(p);
            }
        }
        if (!missing.isEmpty()) {
            requestPermissions(missing.toArray(new String[0]), REQ_PERMS);
        }
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode != REQ_PERMS) return;
        if (!GeminiTriggerService.hasBluetoothPermission(this)) {
            showPermissionSetup("NEARBY DEVICES", "Allow Nearby devices in GlassBridge app permissions, then hold AI again.");
            return;
        }
        GeminiTriggerService.ensureStarted(this);
        if (checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            showPermissionSetup("CAMERA", "Allow camera access in GlassBridge app permissions, then hold AI again.");
            return;
        }
        if (!sessionActive) startSession();
        else if (transport != null && transport.isConnected()) beginCapture(true);
        else requestFreshSnapshot();
    }

    private void showPermissionSetup(String state, String message) {
        liveReady = false;
        phoneState = state;
        showCaption(message, false);
        updateSubtleStatus();
    }

    private void startSession() {
        if (!GeminiTriggerService.hasBluetoothPermission(this)) {
            showPermissionSetup("NEARBY DEVICES", "Allow Nearby devices in GlassBridge app permissions, then hold AI again.");
            return;
        }
        if (checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            showPermissionSetup("CAMERA", "Allow camera access in GlassBridge app permissions, then hold AI again.");
            return;
        }
        if (sessionActive) return;
        GeminiTriggerService.ensureStarted(this);
        cancelReconnectNotice();
        PhoneTransportClient client = GeminiTriggerService.getSharedTransport(this);
        if (client == null) {
            showPermissionSetup("NEARBY DEVICES", "Allow Nearby devices in GlassBridge app permissions, then hold AI again.");
            return;
        }
        sessionActive = true;
        framesSent = 0;
        transport = client;
        client.setListener(new PhoneTransportClient.Listener() {
            @Override
            public void onConnected(String transportDesc) {
                long generation = client.getConnectionGeneration();
                mainHandler.post(() -> connectedOnMain(client, generation));
            }

            @Override
            public void onDisconnected(String reason) {
                long generation = client.getConnectionGeneration();
                mainHandler.post(() -> {
                    if (!sessionActive || client != transport
                            || generation != client.getConnectionGeneration()) return;
                    activeCapture = null;
                    phoneState = "OFFLINE";
                    liveReady = false;
                    stopCameraCapture();
                    updateSubtleStatus();
                    scheduleReconnectNotice(client, generation);
                });
            }

            @Override
            public void onFrameReceived(WireProtocol.Frame frame) {
                if (!sessionActive || client != transport) return;
                if (frame.type == WireProtocol.TYPE_HUD_STATE_JSON) {
                    handleHudJson(frame.payloadAsUtf8());
                }
            }
        });

        // A warm link and its queued onConnected callback share the generation guard.
        if (client.isConnected()) {
            connectedOnMain(client, client.getConnectionGeneration());
        } else {
            phoneState = "LINKING";
            updateSubtleStatus();
            client.wakeAndReconnectNow();
        }
    }

    private void startCameraCapture() {
        if (cameraCapture != null) {
            if (!cameraCapture.needsRestart()) return;
            cameraCapture.stop();
            cameraCapture = null;
        }
        final HeadlessCameraCapture[] source = new HeadlessCameraCapture[1];
        cameraCapture = new HeadlessCameraCapture(this, new HeadlessCameraCapture.FrameListener() {
            @Override
            public void onJpegFrame(byte[] jpegBytes, int width, int height, long acquiredAtNs) {
                mainHandler.post(() -> {
                    CaptureToken token = activeCapture;
                    if (!sessionActive || cameraCapture != source[0] || token == null
                            || acquiredAtNs < token.earliestFrameNs) return;
                    if (transport != null && transport.isConnected()) {
                        transport.sendCaptureJpegFrame(token.id, jpegBytes);
                        framesSent++;
                    }
                });
            }

            @Override
            public void onCameraState(String state) {
                mainHandler.post(() -> {
                    if (!sessionActive || cameraCapture != source[0]) return;
                    camState = state;
                    if (state.contains("FAIL") || state.contains("ERR") || state.contains("DISC")
                            || state.contains("BLOCKED") || state.startsWith("NO ")) {
                        cancelCaptureWatchdog();
                        liveReady = false;
                        phoneState = "CAMERA";
                        showCaption("Camera unavailable. Wear the glasses, then hold AI to retry.", true);
                    }
                    updateSubtleStatus();
                });
            }
        });
        source[0] = cameraCapture;
        cameraCapture.setFrameIntervalMs(180L); // Self-paced by BT ACK -> zero bufferbloat!
        if (rotationOverride >= 0) cameraCapture.setRotationOverride(rotationOverride);
        cameraCapture.start();
    }

    private void stopCameraCapture() {
        cancelCaptureWatchdog();
        if (cameraCapture != null) {
            HeadlessCameraCapture stopped = cameraCapture;
            cameraCapture = null; // Invalidate callbacks before stop emits CAM OFF.
            stopped.stop();
            Log.i(TAG, "Snapshot captured; camera closed between requests");
        }
    }

    private void playLiveReadyCue() {
        try {
            ToneGenerator tone = new ToneGenerator(AudioManager.STREAM_NOTIFICATION, 35);
            tone.startTone(ToneGenerator.TONE_PROP_ACK, 100);
            mainHandler.postDelayed(() -> tone.startTone(ToneGenerator.TONE_PROP_ACK, 100), 220L);
            mainHandler.postDelayed(tone::release, 500L);
        } catch (Throwable t) { Log.w(TAG, "Ready cue unavailable: " + t.getMessage()); }
    }

    private void handleHudJson(String raw) {
        try {
            JSONObject obj = new JSONObject(raw);
            String status = obj.optString("status", "");
            long captureId = obj.optLong("capture_id", 0L);
            CaptureToken receivedFor = activeCapture;
            if (captureId != 0 && (receivedFor == null || captureId != receivedFor.id)) return;

            boolean clearCaption = obj.optBoolean("clear_caption", false);
            boolean captureRequested = obj.optBoolean("capture_request", false);
            String caption = obj.optString("caption", "");
            String info = obj.optString("info", "");
            int rotOverride = obj.optInt("cam_rot", -1);

            mainHandler.post(() -> {
                CaptureToken current = activeCapture;
                if (!sessionActive || (captureId != 0 && (current == null || captureId != current.id))) return;
                if (!status.isEmpty()) phoneState = status;
                if (rotOverride >= 0) rotationOverride = rotOverride;
                if (clearCaption) {
                    captionView.setText("");
                    captionView.setVisibility(View.INVISIBLE);
                    mainHandler.removeCallbacks(fadeCaptionTask);
                }
                if (captureRequested) { requestFreshSnapshot(); return; }
                if (rotOverride >= 0 && cameraCapture != null) cameraCapture.setRotationOverride(rotOverride);
                if ("PHOTO".equals(status) || "ERROR".equals(status) || "UNLOCK".equals(status)) stopCameraCapture();
                if ("LIVE".equals(status) && !liveReady) {
                    liveReady = true;
                    playLiveReadyCue();
                    Log.i(TAG, "Confirmed Gemini Live ready; played two-beep cue");
                }
                updateSubtleStatus();
                if (!caption.isEmpty()) {
                    showCaption(caption, !"ANSWER".equals(status));
                    Log.i(TAG, "HUD caption status=" + status + " chars=" + caption.length()
                            + " hash=" + caption.hashCode());
                } else if (!info.isEmpty()) {
                    boolean hasCaption = captionView.getVisibility() == View.VISIBLE
                            && captionView.getText().toString().trim().length() > 0;
                    boolean urgent = "SNAP".equals(status) || "UNLOCK".equals(status)
                            || "ERROR".equals(status) || "CHECK".equals(status);
                    if (!hasCaption || urgent) {
                        showCaption(info, true);
                    } else if ("LIVE".equals(status)) {
                        mainHandler.removeCallbacks(fadeCaptionTask);
                        mainHandler.postDelayed(fadeCaptionTask, CAPTION_FADE_MS);
                    }
                }
            });
        } catch (Throwable t) {
            Log.w(TAG, "HUD JSON err: " + t.getMessage());
        }
    }

    @Override
    public boolean onKeyUp(int keyCode, KeyEvent event) {
        if (keyCode == KeyEvent.KEYCODE_ENTER || keyCode == KeyEvent.KEYCODE_DPAD_CENTER) {
            if (cameraCapture != null) {
                boolean nextPaused = !cameraCapture.isPaused();
                cameraCapture.setPaused(nextPaused);
                updateSubtleStatus();
                showCaption(nextPaused ? "Camera paused" : "Camera resumed", true);
            }
            return true;
        }
        return super.onKeyUp(keyCode, event);
    }

    @Override
    protected void onStop() {
        super.onStop();
        if (isFinishing()) {
            stopSession();
        }
    }

    @Override
    public void onBackPressed() {
        stopSession();
        finish();
    }

    @Override
    protected void onDestroy() {
        unregisterReceiver(wearReceiver);
        mainHandler.removeCallbacks(fadeCaptionTask);
        stopSession();
        super.onDestroy();
    }

    private void stopSession() {
        cancelReconnectNotice();
        if (!sessionActive) return;
        sessionActive = false;
        liveReady = false;
        CaptureToken stoppedToken = activeCapture;
        activeCapture = null;
        stopCameraCapture();
        if (transport != null) {
            if (transport.isConnected()) {
                transport.sendControlJson("{\"cmd\":\"stop_session\",\"capture_id\":"
                        + (stoppedToken == null ? 0 : stoppedToken.id) + "}");
            }
            // Keep the shared BT SPP link quietly alive in GeminiTriggerService for instant next-tap
            transport.setListener(null);
            transport = null;
        }
    }

    private int dp(int v) {
        return (int) TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_DIP, v, getResources().getDisplayMetrics());
    }
}
