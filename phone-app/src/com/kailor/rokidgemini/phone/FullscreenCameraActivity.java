package com.kailor.rokidgemini.phone;

import android.app.Activity;
import android.app.KeyguardManager;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.view.Gravity;
import android.view.View;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.TextView;

/**
 * Fullscreen zero-clutter canvas displaying the live headless camera feed from
 * Rokid Glasses so official Google Gemini Live sees the wearer's first-person POV.
 *
 * Supports discreet "dimmed backlight" mode (dims physical OLED backlight while keeping
 * the digital framebuffer at 100% brightness for Gemini Live!) and starts minimized/backgrounded
 * when opened without an active glasses camera trigger.
 */
public final class FullscreenCameraActivity extends Activity implements GeminiBridgeService.FrameObserver {
    private static final String TAG = "FullscreenCamera";
    public static volatile FullscreenCameraActivity currentInstance = null;
    public static volatile int assistTriggeredSeq = -1;

    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private ImageView cameraView;
    private TextView waitingLabel;
    private long lastGeminiTriggerMs = 0L;
    private long resumedAtMs = 0L;
    private int lastSessionSeq = -1;
    private boolean pendingAutoGemini = false;
    private boolean waitingForFirstFrame = false;
    private boolean isResumed = false;
    private boolean keyguardDismissRequested = false;
    private final Runnable autoTriggerRunnable = () -> {
        waitingForFirstFrame = false;
        if (!isFinishing() && isResumed) {
            triggerOfficialGeminiOverlay();
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        currentInstance = this;
        setShowWhenLocked(true);
        setTurnScreenOn(true);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);

        // Apply ultra-dim physical screen brightness if enabled (Gemini Live still gets full digital brightness!)
        SharedPreferences sp = getSharedPreferences(GeminiBridgeService.PREFS, Context.MODE_PRIVATE);
        if (sp.getBoolean(GeminiBridgeService.KEY_DIM_SCREEN, true)) {
            WindowManager.LayoutParams wlp = getWindow().getAttributes();
            wlp.screenBrightness = 0.02f;
            getWindow().setAttributes(wlp);
        }

        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(Color.BLACK);

        cameraView = new ImageView(this);
        cameraView.setScaleType(ImageView.ScaleType.FIT_CENTER);
        cameraView.setBackgroundColor(Color.BLACK);
        root.addView(cameraView, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));

        waitingLabel = new TextView(this);
        waitingLabel.setText("Waiting for Rokid Glasses camera...");
        waitingLabel.setTextColor(0x88FFFFFF);
        waitingLabel.setTextSize(15f);
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.CENTER);
        root.addView(waitingLabel, lp);

        // Long-press to manually re-trigger Gemini overlay
        root.setOnLongClickListener(v -> {
            lastGeminiTriggerMs = 0L;
            triggerOfficialGeminiOverlay();
            return true;
        });

        setContentView(root);
        enterImmersive();

        byte[] latest = GeminiBridgeService.latestJpeg;
        if (latest != null && latest.length > 0) {
            renderJpeg(latest);
        }

        handleLaunchIntent(getIntent());
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        handleLaunchIntent(intent);
    }

    private void handleLaunchIntent(Intent intent) {
        boolean autoGemini = intent == null || intent.getBooleanExtra("auto_gemini", true);
        boolean reclaim = intent != null && intent.getBooleanExtra("reclaim", false);
        int seq = intent != null ? intent.getIntExtra("session_seq", -1) : -1;
        if (reclaim || (seq > 0 && seq != lastSessionSeq)) {
            if (seq > 0) lastSessionSeq = seq;
            keyguardDismissRequested = false;
            // Allow an explicit new session or anti-hijack reclaim to trigger promptly
            if (reclaim || (System.currentTimeMillis() - lastGeminiTriggerMs > 1500L)) {
                lastGeminiTriggerMs = 0L;
            }
        }
        if (autoGemini) {
            pendingAutoGemini = true;
            if (isResumed) {
                scheduleAutoGemini();
            }
        }
    }

    private void scheduleAutoGemini() {
        pendingAutoGemini = false;
        mainHandler.removeCallbacks(autoTriggerRunnable);
        boolean hasFreshFrame = GeminiBridgeService.latestJpeg != null
                && (System.currentTimeMillis() - GeminiBridgeService.latestJpegTimestampMs < 2500L);
        if (hasFreshFrame) {
            waitingForFirstFrame = false;
            mainHandler.postDelayed(autoTriggerRunnable, 400L);
        } else {
            // Wait up to 950ms for the first live glasses camera frame so Gemini never sees a black screen
            waitingForFirstFrame = true;
            mainHandler.postDelayed(autoTriggerRunnable, 950L);
        }
    }

    private void applyScreenBrightness() {
        SharedPreferences sp = getSharedPreferences(GeminiBridgeService.PREFS, Context.MODE_PRIVATE);
        WindowManager.LayoutParams wlp = getWindow().getAttributes();
        wlp.screenBrightness = sp.getBoolean(GeminiBridgeService.KEY_DIM_SCREEN, true)
                ? 0.02f
                : WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE;
        getWindow().setAttributes(wlp);
    }

    public void triggerOfficialGeminiOverlay() {
        if (isFinishing()) return;

        // If phone is locked, Gemini hides "Share screen with Live" on the lock screen!
        // Ask Android to dismiss keyguard and launch Gemini Live automatically the instant it unlocks.
        KeyguardManager km = (KeyguardManager) getSystemService(KEYGUARD_SERVICE);
        if (km != null && km.isKeyguardLocked()) {
            if (!keyguardDismissRequested) {
                keyguardDismissRequested = true;
                GeminiBridgeService.addLog("Pixel is locked — waiting for unlock before opening Gemini Live");
                GeminiBridgeService.sendHudStatusToGlasses("LOCKED", "Unlock Pixel to share glasses cam");
                km.requestDismissKeyguard(this, new KeyguardManager.KeyguardDismissCallback() {
                    @Override
                    public void onDismissSucceeded() {
                        keyguardDismissRequested = false;
                        lastGeminiTriggerMs = 0L;
                        mainHandler.postDelayed(() -> {
                            if (!isFinishing() && isResumed) {
                                triggerOfficialGeminiOverlay();
                            }
                        }, 450L);
                    }

                    @Override
                    public void onDismissCancelled() {
                        keyguardDismissRequested = false;
                    }

                    @Override
                    public void onDismissError() {
                        keyguardDismissRequested = false;
                    }
                });
            }
            return;
        }

        long now = System.currentTimeMillis();
        if (now - lastGeminiTriggerMs < 2000L) {
            Log.d(TAG, "Debounced duplicate Gemini overlay trigger");
            return;
        }
        lastGeminiTriggerMs = now;
        try {
            GeminiBridgeService.addLog("Launching official Google Gemini Live overlay (phone subscription)...");
            GeminiAutoShareAccessibilityService.armAutoShare();
            GeminiBridgeService.sendHudStatusToGlasses("LIVE", "");
            boolean shown = showAssist(null);
            if (shown && lastSessionSeq > 0) {
                assistTriggeredSeq = lastSessionSeq;
            }
            GeminiBridgeService.addLog("showAssist(null) -> " + shown);
            if (!shown) {
                Intent voice = new Intent(Intent.ACTION_VOICE_COMMAND);
                voice.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                startActivity(voice);
            }
        } catch (Throwable t) {
            Log.e(TAG, "Failed to trigger official Gemini overlay", t);
            GeminiBridgeService.addLog("Gemini launch error: " + t.getMessage());
        }
    }

    private void enterImmersive() {
        try {
            WindowInsetsController ctrl = getWindow().getInsetsController();
            if (ctrl != null) {
                ctrl.hide(WindowInsets.Type.statusBars() | WindowInsets.Type.navigationBars());
                ctrl.setSystemBarsBehavior(WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
            }
        } catch (Throwable ignored) {}
    }

    @Override
    protected void onStart() {
        super.onStart();
        GeminiBridgeService.hideFloatingOverlay();
    }

    @Override
    protected void onResume() {
        super.onResume();
        currentInstance = this;
        isResumed = true;
        resumedAtMs = System.currentTimeMillis();
        GeminiBridgeService.hideFloatingOverlay();
        applyScreenBrightness();
        enterImmersive();
        GeminiBridgeService.frameObserver = this;
        if (pendingAutoGemini) {
            scheduleAutoGemini();
        }
    }

    @Override
    protected void onPause() {
        super.onPause();
        isResumed = false;
        waitingForFirstFrame = false;
        mainHandler.removeCallbacks(autoTriggerRunnable);
    }

    @Override
    protected void onStop() {
        super.onStop();
        // Reset debounce whenever backgrounded so the next glasses tap always opens Gemini immediately
        lastGeminiTriggerMs = 0L;
        keyguardDismissRequested = false;
        // If user minimized FullscreenCameraActivity (swiped Home or switched to another app) while
        // the glasses session is still active, auto-show the floating glasses camera overlay!
        if (!isFinishing() && GeminiBridgeService.isGlassesSessionActive) {
            GeminiBridgeService.showFloatingOverlayIfEnabled();
        }
    }

    @Override
    protected void onDestroy() {
        if (GeminiBridgeService.frameObserver == this) {
            GeminiBridgeService.frameObserver = null;
        }
        if (currentInstance == this) {
            currentInstance = null;
        }
        super.onDestroy();
    }

    private volatile byte[] pendingRenderJpeg = null;
    private final Runnable renderLatestRunnable = () -> {
        byte[] jpg = pendingRenderJpeg;
        pendingRenderJpeg = null;
        if (jpg != null) renderJpeg(jpg);
    };

    @Override
    public void onNewJpegFrame(byte[] jpeg) {
        pendingRenderJpeg = jpeg;
        mainHandler.removeCallbacks(renderLatestRunnable);
        mainHandler.post(renderLatestRunnable);
    }

    private void renderJpeg(byte[] jpeg) {
        if (jpeg == null || jpeg.length == 0) return;
        Bitmap bm = BitmapFactory.decodeByteArray(jpeg, 0, jpeg.length);
        if (bm != null) {
            cameraView.setImageBitmap(bm);
            if (waitingLabel.getVisibility() != View.GONE) {
                waitingLabel.setVisibility(View.GONE);
            }
            if (waitingForFirstFrame && isResumed) {
                waitingForFirstFrame = false;
                mainHandler.removeCallbacks(autoTriggerRunnable);
                long sinceResume = System.currentTimeMillis() - resumedAtMs;
                long delay = Math.max(0L, 350L - sinceResume);
                mainHandler.postDelayed(autoTriggerRunnable, delay);
            }
        }
    }

    public static void finishIfOpen(int expectedSeq) {
        FullscreenCameraActivity act = currentInstance;
        if (act != null) {
            act.runOnUiThread(() -> {
                if (expectedSeq < 0 || GeminiBridgeService.currentSessionSeq() == expectedSeq) {
                    act.finish();
                }
            });
        }
    }
}
