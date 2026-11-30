package com.kailor.rokidgemini.phone;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.Outline;
import android.graphics.PixelFormat;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.util.DisplayMetrics;
import android.util.Log;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewOutlineProvider;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * Draggable, resizable floating Rokid Glasses camera overlay (TYPE_APPLICATION_OVERLAY).
 * Automatically appears when the user minimizes FullscreenCameraActivity during an active
 * Gemini Live session so Google Gemini Live continues seeing the glasses camera feed
 * even while you switch to Home, WeChat, Chrome, or other apps.
 *
 * Interactions:
 *   - Drag anywhere on screen (remembers position)
 *   - Tap video to cycle size: Standard (195x260dp) -> Large (270x360dp) -> Compact (150x200dp)
 *   - Tap expand button (top-right) to return to FullscreenCameraActivity
 *   - Tap X button to dismiss floating preview
 */
public final class FloatingCameraOverlay {
    private static final String TAG = "FloatingCamOverlay";

    public interface Callbacks {
        void onExpandFullscreen();
        void onDismissedByUser();
    }

    // 3:4 portrait sizes matching the upright 480x640 Rokid Glasses feed
    private static final int[] WIDTH_DP = {195, 270, 150};
    private static final int[] HEIGHT_DP = {260, 360, 200};

    private final Context context;
    private final WindowManager windowManager;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final Callbacks callbacks;

    private FrameLayout rootView;
    private ImageView imageView;
    private WindowManager.LayoutParams layoutParams;
    private volatile boolean showing = false;

    private int sizeIndex = 0;
    private int savedX = Integer.MIN_VALUE;
    private int savedY = Integer.MIN_VALUE;

    private volatile byte[] pendingJpeg = null;
    private final Runnable renderLatestRunnable = () -> {
        byte[] jpg = pendingJpeg;
        pendingJpeg = null;
        if (jpg != null && showing && imageView != null) {
            Bitmap bm = BitmapFactory.decodeByteArray(jpg, 0, jpg.length);
            if (bm != null) {
                imageView.setImageBitmap(bm);
            }
        }
    };

    public FloatingCameraOverlay(Context context, Callbacks callbacks) {
        this.context = context.getApplicationContext();
        this.windowManager = (WindowManager) this.context.getSystemService(Context.WINDOW_SERVICE);
        this.callbacks = callbacks;
    }

    public boolean isShowing() {
        return showing;
    }

    public void show() {
        mainHandler.post(this::showOnMain);
    }

    public void hide() {
        mainHandler.post(this::hideOnMain);
    }

    public void onNewJpegFrame(byte[] jpeg) {
        if (!showing || jpeg == null || jpeg.length == 0) return;
        pendingJpeg = jpeg;
        mainHandler.removeCallbacks(renderLatestRunnable);
        mainHandler.post(renderLatestRunnable);
    }

    private void showOnMain() {
        if (showing) return;
        if (windowManager == null || !Settings.canDrawOverlays(context)) {
            Log.w(TAG, "Cannot show floating overlay (no SYSTEM_ALERT_WINDOW permission)");
            return;
        }
        try {
            DisplayMetrics dm = context.getResources().getDisplayMetrics();
            int wPx = dp(WIDTH_DP[sizeIndex]);
            int hPx = dp(HEIGHT_DP[sizeIndex]);

            if (savedX == Integer.MIN_VALUE) {
                savedX = Math.max(dp(10), dm.widthPixels - wPx - dp(12));
                savedY = dp(82);
            } else {
                savedX = clamp(savedX, 0, Math.max(0, dm.widthPixels - wPx));
                savedY = clamp(savedY, dp(24), Math.max(dp(24), dm.heightPixels - hPx - dp(24)));
            }

            layoutParams = new WindowManager.LayoutParams(
                    wPx,
                    hPx,
                    WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                            | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                            | WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
                    PixelFormat.TRANSLUCENT);
            layoutParams.gravity = Gravity.TOP | Gravity.START;
            layoutParams.x = savedX;
            layoutParams.y = savedY;

            rootView = buildOverlayView();
            windowManager.addView(rootView, layoutParams);
            showing = true;

            byte[] latest = GeminiBridgeService.latestJpeg;
            if (latest != null && latest.length > 0) {
                onNewJpegFrame(latest);
            }
            GeminiBridgeService.addLog("Floating glasses camera overlay shown (" + WIDTH_DP[sizeIndex] + "x" + HEIGHT_DP[sizeIndex] + "dp)");
        } catch (Throwable t) {
            Log.e(TAG, "Failed to show floating overlay", t);
            showing = false;
            rootView = null;
        }
    }

    private void hideOnMain() {
        mainHandler.removeCallbacks(renderLatestRunnable);
        pendingJpeg = null;
        if (!showing || rootView == null) {
            showing = false;
            rootView = null;
            return;
        }
        try {
            windowManager.removeView(rootView);
        } catch (Throwable ignored) {}
        showing = false;
        rootView = null;
        imageView = null;
    }

    private FrameLayout buildOverlayView() {
        final int radiusPx = dp(14);
        FrameLayout container = new FrameLayout(context);
        container.setBackgroundColor(0xFF0A0E12);
        container.setElevation(dp(10));
        container.setOutlineProvider(new ViewOutlineProvider() {
            @Override
            public void getOutline(View view, Outline outline) {
                outline.setRoundRect(0, 0, view.getWidth(), view.getHeight(), radiusPx);
            }
        });
        container.setClipToOutline(true);

        imageView = new ImageView(context);
        imageView.setScaleType(ImageView.ScaleType.CENTER_CROP);
        imageView.setBackgroundColor(Color.BLACK);
        container.addView(imageView, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));

        // Subtle crisp border ring on top so the floating feed is clearly framed
        View border = new View(context);
        GradientDrawable borderBg = new GradientDrawable();
        borderBg.setColor(Color.TRANSPARENT);
        borderBg.setCornerRadius(radiusPx);
        borderBg.setStroke(dp(2), 0xAA34D399);
        border.setBackground(borderBg);
        container.addView(border, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));

        // Tiny top-left LIVE badge
        TextView badge = new TextView(context);
        badge.setText("● GLASSES");
        badge.setTextColor(0xFF34D399);
        badge.setTextSize(TypedValue.COMPLEX_UNIT_SP, 9);
        badge.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
        badge.setPadding(dp(6), dp(2), dp(6), dp(2));
        GradientDrawable badgeBg = new GradientDrawable();
        badgeBg.setColor(0x99000000);
        badgeBg.setCornerRadius(dp(6));
        badge.setBackground(badgeBg);
        FrameLayout.LayoutParams badgeLp = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.TOP | Gravity.START);
        badgeLp.setMargins(dp(7), dp(7), 0, 0);
        container.addView(badge, badgeLp);

        // Compact top-right controls (Expand + Close)
        LinearLayout controls = new LinearLayout(context);
        controls.setOrientation(LinearLayout.HORIZONTAL);
        FrameLayout.LayoutParams ctrlLp = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.TOP | Gravity.END);
        ctrlLp.setMargins(0, dp(5), dp(5), 0);

        TextView expandBtn = makeMiniBtn("⤢", 0xFFE8F1FA);
        expandBtn.setOnClickListener(v -> {
            hideOnMain();
            if (callbacks != null) callbacks.onExpandFullscreen();
        });
        controls.addView(expandBtn);

        TextView closeBtn = makeMiniBtn("✕", 0xFFFCA5A5);
        LinearLayout.LayoutParams closeLp = (LinearLayout.LayoutParams) closeBtn.getLayoutParams();
        closeLp.leftMargin = dp(4);
        closeBtn.setOnClickListener(v -> {
            hideOnMain();
            if (callbacks != null) callbacks.onDismissedByUser();
        });
        controls.addView(closeBtn);

        container.addView(controls, ctrlLp);

        // Drag anywhere on the video, or tap to cycle size (Standard -> Large -> Compact)
        final int touchSlop = dp(8);
        container.setOnTouchListener(new View.OnTouchListener() {
            private float downRawX, downRawY;
            private int startX, startY;
            private boolean dragged;

            @Override
            public boolean onTouch(View v, MotionEvent ev) {
                if (!showing || layoutParams == null) return false;
                switch (ev.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        downRawX = ev.getRawX();
                        downRawY = ev.getRawY();
                        startX = layoutParams.x;
                        startY = layoutParams.y;
                        dragged = false;
                        return true;
                    case MotionEvent.ACTION_MOVE:
                        float dx = ev.getRawX() - downRawX;
                        float dy = ev.getRawY() - downRawY;
                        if (!dragged && (Math.abs(dx) > touchSlop || Math.abs(dy) > touchSlop)) {
                            dragged = true;
                        }
                        if (dragged) {
                            DisplayMetrics dm = context.getResources().getDisplayMetrics();
                            layoutParams.x = clamp((int) (startX + dx), 0, Math.max(0, dm.widthPixels - layoutParams.width));
                            layoutParams.y = clamp((int) (startY + dy), dp(24), Math.max(dp(24), dm.heightPixels - layoutParams.height - dp(24)));
                            savedX = layoutParams.x;
                            savedY = layoutParams.y;
                            try {
                                windowManager.updateViewLayout(rootView, layoutParams);
                            } catch (Throwable ignored) {}
                        }
                        return true;
                    case MotionEvent.ACTION_UP:
                        if (!dragged) {
                            cycleSize();
                        }
                        return true;
                    default:
                        return false;
                }
            }
        });

        return container;
    }

    private void cycleSize() {
        if (!showing || rootView == null || layoutParams == null) return;
        sizeIndex = (sizeIndex + 1) % WIDTH_DP.length;
        DisplayMetrics dm = context.getResources().getDisplayMetrics();
        int newW = dp(WIDTH_DP[sizeIndex]);
        int newH = dp(HEIGHT_DP[sizeIndex]);
        layoutParams.width = newW;
        layoutParams.height = newH;
        layoutParams.x = clamp(layoutParams.x, 0, Math.max(0, dm.widthPixels - newW));
        layoutParams.y = clamp(layoutParams.y, dp(24), Math.max(dp(24), dm.heightPixels - newH - dp(24)));
        savedX = layoutParams.x;
        savedY = layoutParams.y;
        try {
            windowManager.updateViewLayout(rootView, layoutParams);
        } catch (Throwable ignored) {}
    }

    private TextView makeMiniBtn(String symbol, int textColor) {
        TextView tv = new TextView(context);
        tv.setText(symbol);
        tv.setTextColor(textColor);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        tv.setTypeface(Typeface.DEFAULT_BOLD);
        tv.setGravity(Gravity.CENTER);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(0xAA000000);
        bg.setCornerRadius(dp(14));
        tv.setBackground(bg);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(28), dp(28));
        tv.setLayoutParams(lp);
        return tv;
    }

    private int dp(int v) {
        return (int) TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_DIP, v, context.getResources().getDisplayMetrics());
    }

    private static int clamp(int val, int min, int max) {
        return Math.max(min, Math.min(max, val));
    }
}
