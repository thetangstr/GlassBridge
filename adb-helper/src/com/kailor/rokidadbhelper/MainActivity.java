package com.kailor.rokidadbhelper;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.StateListDrawable;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.util.Collections;

public final class MainActivity extends Activity {
    private static final int GREEN = 0xFF00FF66;
    private static final int DIM_GREEN = 0xFF00AA44;
    private static final int BLACK = 0xFF000000;

    private TextView infoView;
    private TextView statusView;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);

        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(BLACK);
        scroll.setFillViewport(true);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(BLACK);
        int pad = dp(18);
        root.setPadding(pad, dp(22), pad, dp(22));
        scroll.addView(root);

        TextView header = new TextView(this);
        header.setText("ROKID ADB HELPER");
        header.setTextColor(GREEN);
        header.setTextSize(TypedValue.COMPLEX_UNIT_SP, 20);
        header.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
        header.setGravity(Gravity.CENTER_HORIZONTAL);
        root.addView(header);

        infoView = new TextView(this);
        infoView.setTextColor(GREEN);
        infoView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        infoView.setTypeface(Typeface.MONOSPACE);
        infoView.setPadding(0, dp(10), 0, dp(8));
        root.addView(infoView);

        statusView = new TextView(this);
        statusView.setTextColor(DIM_GREEN);
        statusView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        statusView.setTypeface(Typeface.MONOSPACE);
        statusView.setPadding(0, 0, 0, dp(12));
        statusView.setText("Swipe temple to select, tap to open.");
        root.addView(statusView);

        Button devBtn = addActionButton(root, "1. Developer Options",
                () -> openSettings(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS, "Developer Options"));
        addActionButton(root, "2. Device Info (Build # x7)",
                () -> openSettings(Settings.ACTION_DEVICE_INFO_SETTINGS, "Device Info"));
        addActionButton(root, "3. Wi-Fi Settings",
                () -> openSettings(Settings.ACTION_WIFI_SETTINGS, "Wi-Fi Settings"));
        addActionButton(root, "4. Android Settings",
                () -> openSettings(Settings.ACTION_SETTINGS, "Android Settings"));
        addActionButton(root, "5. Refresh IP / Status", this::refreshInfo);

        setContentView(scroll);
        refreshInfo();
        devBtn.requestFocus();
    }

    @Override
    protected void onResume() {
        super.onResume();
        refreshInfo();
    }

    private Button addActionButton(LinearLayout parent, String label, Runnable action) {
        Button btn = new Button(this);
        btn.setText(label);
        btn.setAllCaps(false);
        btn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        btn.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
        btn.setFocusable(true);
        btn.setFocusableInTouchMode(true);
        btn.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        btn.setPadding(dp(14), dp(12), dp(14), dp(12));

        // High-contrast monochrome focus indicator (solid green fill when focused)
        GradientDrawable normal = new GradientDrawable();
        normal.setColor(BLACK);
        normal.setStroke(dp(2), DIM_GREEN);
        normal.setCornerRadius(dp(6));

        GradientDrawable focused = new GradientDrawable();
        focused.setColor(GREEN);
        focused.setStroke(dp(3), GREEN);
        focused.setCornerRadius(dp(6));

        StateListDrawable bg = new StateListDrawable();
        bg.addState(new int[]{android.R.attr.state_focused}, focused);
        bg.addState(new int[]{android.R.attr.state_pressed}, focused);
        bg.addState(new int[]{}, normal);
        btn.setBackground(bg);

        ColorStateList textColors = new ColorStateList(
                new int[][]{
                        new int[]{android.R.attr.state_focused},
                        new int[]{android.R.attr.state_pressed},
                        new int[]{}
                },
                new int[]{BLACK, BLACK, GREEN}
        );
        btn.setTextColor(textColors);

        btn.setOnClickListener(v -> action.run());
        btn.setOnKeyListener((v, keyCode, event) -> {
            if (event.getAction() == KeyEvent.ACTION_UP &&
                    (keyCode == KeyEvent.KEYCODE_ENTER || keyCode == KeyEvent.KEYCODE_DPAD_CENTER)) {
                action.run();
                return true;
            }
            return false;
        });

        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(8);
        parent.addView(btn, lp);
        return btn;
    }

    private void openSettings(String action, String name) {
        try {
            Intent intent = new Intent(action);
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(intent);
            statusView.setText("Opened: " + name);
        } catch (ActivityNotFoundException e) {
            statusView.setText("Not found: " + name + " (try Device Info -> Build # 7x first)");
        } catch (SecurityException e) {
            statusView.setText("Denied: " + name + " (" + e.getMessage() + ")");
        } catch (Exception e) {
            statusView.setText("Error opening " + name + ": " + e.getMessage());
        }
    }

    private void refreshInfo() {
        String ip = getWlanIp();
        int adbEnabled = 0;
        int devEnabled = 0;
        try {
            adbEnabled = Settings.Global.getInt(getContentResolver(), Settings.Global.ADB_ENABLED, 0);
            devEnabled = Settings.Global.getInt(getContentResolver(), Settings.Global.DEVELOPMENT_SETTINGS_ENABLED, 0);
        } catch (Exception ignored) {
        }
        infoView.setText(
                "Model: " + Build.MODEL + " (API " + Build.VERSION.SDK_INT + ")\n" +
                "Wi-Fi IP: " + ip + "\n" +
                "DevOpts: " + (devEnabled == 1 ? "ON" : "OFF") +
                " | ADB: " + (adbEnabled == 1 ? "ON" : "OFF")
        );
    }

    private String getWlanIp() {
        try {
            for (NetworkInterface nif : Collections.list(NetworkInterface.getNetworkInterfaces())) {
                if (!nif.isUp() || nif.isLoopback()) continue;
                for (InetAddress addr : Collections.list(nif.getInetAddresses())) {
                    if (addr instanceof Inet4Address && !addr.isLoopbackAddress()) {
                        return addr.getHostAddress() + " (" + nif.getName() + ")";
                    }
                }
            }
        } catch (Exception ignored) {
        }
        return "Not connected";
    }

    private int dp(int v) {
        return (int) TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_DIP, v, getResources().getDisplayMetrics());
    }
}
