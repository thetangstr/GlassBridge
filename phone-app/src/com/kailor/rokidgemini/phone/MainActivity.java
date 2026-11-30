package com.kailor.rokidgemini.phone;

import android.Manifest;
import android.app.Activity;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/** Setup and connection screen for the independent Rokid/Gemini companion. */
public final class MainActivity extends Activity implements GeminiBridgeService.UiObserver {
    private static final int BG = 0xFF0B1117;
    private static final int CARD = 0xFF141D26;
    private static final int ACCENT = 0xFF75B6FF;
    private static final int GREEN = 0xFF65DBB2;
    private static final int AMBER = 0xFFF4C773;
    private static final int TEXT = 0xFFF1F5FA;
    private static final int MUTED = 0xFFACBAC9;
    private static final int BORDER = 0xFF2B3948;

    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private TextView statusView;
    private TextView statusDetailView;
    private TextView connectionView;
    private TextView a11yStatusView;
    private TextView microphoneStatusView;
    private TextView photoTimeView;
    private TextView photoEmptyView;
    private TextView countersView;
    private TextView logView;
    private Button captureBtn;
    private Button serviceBtn;
    private Button permissionsBtn;
    private Button a11yBtn;
    private CheckBox autoLaunchCheck;
    private CheckBox startMinimizedCheck;
    private Spinner rotSpinner;
    private ImageView camPreview;
    private byte[] displayedJpeg;
    private boolean previewVisible;
    private boolean loadingPrefs;
    private boolean initialStartWasRunning;

    private static final String[] ROTS = {"Automatic", "0°", "90°", "180°", "270°"};
    private static final int[] ROT_VALS = {-1, 0, 90, 180, 270};

    @Override protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        getWindow().setStatusBarColor(BG);
        getWindow().setNavigationBarColor(BG);
        buildUi();
        loadPrefs();
        GeminiBridgeService.uiObserver = this;
        initialStartWasRunning = GeminiBridgeService.isServiceRunning;
        requestPermissionsIfNeeded();
        if (hasBluetoothPermissions() && !initialStartWasRunning) startBridge();
        refreshUi();
        maybeMinimizeAfterSetup();
    }

    @Override protected void onResume() {
        super.onResume();
        GeminiBridgeService.uiObserver = this;
        refreshUi();
    }

    @Override protected void onPause() {
        super.onPause();
        if (GeminiBridgeService.uiObserver == this) GeminiBridgeService.uiObserver = null;
    }

    @Override protected void onDestroy() {
        if (GeminiBridgeService.uiObserver == this) GeminiBridgeService.uiObserver = null;
        mainHandler.removeCallbacksAndMessages(null);
        super.onDestroy();
    }

    private boolean hasBluetoothPermissions() {
        return checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED
                && checkSelfPermission(Manifest.permission.BLUETOOTH_SCAN) == PackageManager.PERMISSION_GRANTED;
    }

    private boolean hasMicrophonePermission() {
        return checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED;
    }

    private void requestPermissionsIfNeeded() {
        List<String> missing = new ArrayList<>();
        if (!hasMicrophonePermission()) missing.add(Manifest.permission.RECORD_AUDIO);
        if (checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED)
            missing.add(Manifest.permission.BLUETOOTH_CONNECT);
        if (checkSelfPermission(Manifest.permission.BLUETOOTH_SCAN) != PackageManager.PERMISSION_GRANTED)
            missing.add(Manifest.permission.BLUETOOTH_SCAN);
        if (Build.VERSION.SDK_INT >= 33
                && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED)
            missing.add(Manifest.permission.POST_NOTIFICATIONS);
        if (!missing.isEmpty()) requestPermissions(missing.toArray(new String[0]), 201);
    }

    @Override public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grants) {
        super.onRequestPermissionsResult(requestCode, permissions, grants);
        if (requestCode != 201) return;
        if (hasBluetoothPermissions() && !GeminiBridgeService.isServiceRunning) startBridge();
        refreshUi();
        maybeMinimizeAfterSetup();
    }

    private void maybeMinimizeAfterSetup() {
        SharedPreferences sp = getSharedPreferences(GeminiBridgeService.PREFS, MODE_PRIVATE);
        boolean explicitOpen = getIntent() != null && getIntent().getBooleanExtra("from_user_tap", false);
        if (!initialStartWasRunning && !explicitOpen && hasBluetoothPermissions()
                && hasMicrophonePermission() && GeminiAutoShareAccessibilityService.isConnected
                && sp.getBoolean(GeminiBridgeService.KEY_START_MINIMIZED, false)) {
            mainHandler.postDelayed(() -> moveTaskToBack(true), 600L);
        }
    }

    private void buildUi() {
        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(BG);
        scroll.setFillViewport(true);
        LinearLayout root = column();
        root.setPadding(dp(20), dp(24), dp(20), dp(28));
        scroll.addView(root);

        TextView eyebrow = label("COMMUNITY COMPANION", ACCENT, 11);
        eyebrow.setLetterSpacing(0.12f);
        root.addView(eyebrow);
        TextView title = label("GlassBridge", TEXT, 29);
        title.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        title.setPadding(0, dp(6), 0, dp(8));
        root.addView(title);
        addText(root, "Gemini Live, through your Rokid glasses.", MUTED, 15, 0, 20);

        LinearLayout status = card(root);
        statusView = label("Checking connection…", TEXT, 21);
        statusView.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        status.addView(statusView);
        statusDetailView = addText(status, "", MUTED, 14, 7, 14);
        connectionView = addText(status, "", MUTED, 13, 0, 4);
        a11yStatusView = addText(status, "", MUTED, 13, 0, 4);
        microphoneStatusView = addText(status, "", MUTED, 13, 0, 8);
        permissionsBtn = button(status, "Review app permissions", CARD, ACCENT);
        permissionsBtn.setOnClickListener(v -> startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                Uri.parse("package:" + getPackageName()))));
        a11yBtn = button(status, "Enable snapshot helper", CARD, ACCENT);
        a11yBtn.setOnClickListener(v -> startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)));

        captureBtn = button(root, "Refresh glasses photo", ACCENT, 0xFF081522);
        captureBtn.setOnClickListener(v -> {
            if (!GeminiBridgeService.requestVoiceSnapshot()) {
                Toast.makeText(this, "Hold the glasses’ AI temple gesture to start a session first.", Toast.LENGTH_LONG).show();
            }
        });
        addText(root, "Start on the glasses: hold the AI temple gesture.", MUTED, 13, 6, 18);

        LinearLayout how = card(root);
        sectionTitle(how, "Your photo conversation");
        instruction(how, "1", "Hold the AI temple gesture", "The glasses take a fresh photo. No camera preview covers your view.");
        instruction(how, "2", "Wait for the answer and two beeps", "A photo handoff usually takes 15–25 seconds. The beeps signal that Live is ready.");
        instruction(how, "3", "Ask about what you see", "During Live, “what do you see?” requests another photo. Live pauses briefly for the handoff.");
        addText(how, "Photos are taken on request. This is not a continuous video feed.", MUTED, 13, 8, 0);

        LinearLayout photo = card(root);
        sectionTitle(photo, "Latest glasses photo");
        photoTimeView = addText(photo, "No photo captured yet", MUTED, 13, 5, 0);
        photoEmptyView = addText(photo, "Your next capture will appear here. The phone screen is never shared.", MUTED, 13, 6, 0);
        camPreview = new ImageView(this);
        camPreview.setContentDescription("Most recent still photo from the glasses camera");
        camPreview.setScaleType(ImageView.ScaleType.FIT_CENTER);
        camPreview.setBackgroundColor(BG);
        camPreview.setVisibility(View.GONE);
        LinearLayout.LayoutParams imageParams = new LinearLayout.LayoutParams(-1, dp(210));
        imageParams.topMargin = dp(10);
        photo.addView(camPreview, imageParams);
        Button photoToggle = button(photo, "Show photo", CARD, ACCENT);
        photoToggle.setOnClickListener(v -> {
            previewVisible = !previewVisible;
            camPreview.setVisibility(previewVisible ? View.VISIBLE : View.GONE);
            photoToggle.setText(previewVisible ? "Hide photo" : "Show photo");
            refreshPreview();
        });

        LinearLayout optionsCard = card(root);
        LinearLayout options = column();
        options.setVisibility(View.GONE);
        Button optionsToggle = button(optionsCard, "Preferences  +", CARD, TEXT);
        optionsToggle.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        optionsToggle.setOnClickListener(v -> toggleSection(options, optionsToggle, "Preferences"));
        optionsCard.addView(options);
        autoLaunchCheck = checkBox(options, "Open Gemini after a temple-triggered photo");
        startMinimizedCheck = checkBox(options, "Hide this companion screen after startup");
        addText(options, "This does not change whether Gemini itself is minimized.", MUTED, 12, 0, 14);
        addText(options, "Photo orientation", TEXT, 14, 0, 5);
        rotSpinner = new Spinner(this);
        rotSpinner.setContentDescription("Photo orientation");
        rotSpinner.setMinimumHeight(dp(48));
        ArrayAdapter<String> adapter = new ArrayAdapter<>(this, android.R.layout.simple_spinner_item, ROTS);
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        rotSpinner.setAdapter(adapter);
        rotSpinner.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override public void onItemSelected(AdapterView<?> parent, View view, int position, long id) {
                if (view instanceof TextView) ((TextView) view).setTextColor(TEXT);
                if (loadingPrefs) return;
                savePrefs();
                if (ROT_VALS[position] >= 0) GeminiBridgeService.pushRotationToGlasses(ROT_VALS[position]);
            }
            @Override public void onNothingSelected(AdapterView<?> parent) {}
        });
        options.addView(rotSpinner);
        addText(options, "Leave Automatic selected unless your photos appear rotated.", MUTED, 12, 4, 8);

        LinearLayout diagnosticsCard = card(root);
        LinearLayout diagnostics = column();
        diagnostics.setVisibility(View.GONE);
        Button diagnosticsToggle = button(diagnosticsCard, "Diagnostics  +", CARD, TEXT);
        diagnosticsToggle.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        diagnosticsToggle.setOnClickListener(v -> toggleSection(diagnostics, diagnosticsToggle, "Diagnostics"));
        diagnosticsCard.addView(diagnostics);
        addText(diagnostics, "Local device details for troubleshooting. Remove private details before sharing logs.", MUTED, 12, 8, 8);
        countersView = addText(diagnostics, "", MUTED, 12, 0, 8);
        countersView.setTypeface(Typeface.MONOSPACE);
        logView = addText(diagnostics, "", MUTED, 11, 0, 0);
        logView.setTypeface(Typeface.MONOSPACE);
        logView.setTextIsSelectable(true);

        serviceBtn = button(root, "Pause bridge", CARD, TEXT);
        serviceBtn.setOnClickListener(v -> {
            if (GeminiBridgeService.isServiceRunning) {
                stopService(new Intent(this, GeminiBridgeService.class));
                mainHandler.postDelayed(this::refreshUi, 400L);
            } else if (hasBluetoothPermissions()) {
                startBridge();
            } else {
                requestPermissionsIfNeeded();
            }
        });
        addText(root, "The signed-in Gemini app handles your photos and conversation. Extend Unlock can dismiss an already-trusted lock screen; Android still requires authentication when needed.", MUTED, 12, 12, 14);
        addText(root, "Independent community project. Not affiliated with Google or Rokid.", MUTED, 12, 0, 0);
        setContentView(scroll);
    }

    private void startBridge() {
        if (!hasBluetoothPermissions()) return;
        startForegroundService(new Intent(this, GeminiBridgeService.class));
        mainHandler.postDelayed(this::refreshUi, 400L);
    }

    private void loadPrefs() {
        loadingPrefs = true;
        try {
            SharedPreferences prefs = getSharedPreferences(GeminiBridgeService.PREFS, MODE_PRIVATE);
            if (!prefs.getBoolean("prefs_defaults_v2", false)) {
                prefs.edit().putBoolean(GeminiBridgeService.KEY_AUTO_LAUNCH, true)
                        .putBoolean(GeminiBridgeService.KEY_DIM_SCREEN, true)
                        .putBoolean(GeminiBridgeService.KEY_START_MINIMIZED, false)
                        .putBoolean("prefs_defaults_v2", true).apply();
            }
            autoLaunchCheck.setChecked(prefs.getBoolean(GeminiBridgeService.KEY_AUTO_LAUNCH, true));
            startMinimizedCheck.setChecked(prefs.getBoolean(GeminiBridgeService.KEY_START_MINIMIZED, false));
            int rotation = prefs.getInt(GeminiBridgeService.KEY_CAM_ROT, -1);
            for (int i = 0; i < ROT_VALS.length; i++) if (ROT_VALS[i] == rotation) rotSpinner.setSelection(i, false);
        } finally { loadingPrefs = false; }
    }

    private void savePrefs() {
        if (loadingPrefs) return;
        getSharedPreferences(GeminiBridgeService.PREFS, MODE_PRIVATE).edit()
                .putBoolean(GeminiBridgeService.KEY_AUTO_LAUNCH, autoLaunchCheck.isChecked())
                .putBoolean(GeminiBridgeService.KEY_START_MINIMIZED, startMinimizedCheck.isChecked())
                .putInt(GeminiBridgeService.KEY_CAM_ROT, ROT_VALS[rotSpinner.getSelectedItemPosition()]).apply();
    }

    @Override public void onStatusUpdated() { mainHandler.post(this::refreshUi); }

    private void refreshUi() {
        if (statusView == null) return;
        String link = GeminiBridgeService.glassesLinkStatus;
        boolean linked = link != null && link.startsWith("Connected:");
        boolean running = GeminiBridgeService.isServiceRunning;
        boolean helper = GeminiAutoShareAccessibilityService.isConnected;
        boolean bluetooth = hasBluetoothPermissions();
        int color = GREEN;
        if (!bluetooth) {
            statusView.setText("Allow Bluetooth access");
            statusDetailView.setText("The companion needs Bluetooth access to receive photos from your glasses.");
            color = AMBER;
        } else if (!running) {
            statusView.setText("Bridge is paused");
            statusDetailView.setText("Start the bridge below, then use the AI temple gesture on your glasses.");
            color = MUTED;
        } else if (!helper) {
            statusView.setText("Enable the snapshot helper");
            statusDetailView.setText("Enable Rokid Gemini Live Helper in Accessibility Settings so the photo handoff can finish.");
            color = AMBER;
        } else if (!linked) {
            statusView.setText("Waiting for your glasses");
            statusDetailView.setText("Wear the paired glasses, keep Bluetooth on, and hold the AI temple gesture.");
            color = AMBER;
        } else {
            statusView.setText("Glasses connected");
            statusDetailView.setText("Hold the glasses’ AI temple gesture to begin a photo conversation.");
        }
        statusView.setTextColor(color);
        connectionView.setText(linked ? "✓  Glasses link connected" : "○  Glasses link not connected");
        connectionView.setTextColor(linked ? GREEN : MUTED);
        a11yStatusView.setText(helper ? "✓  Snapshot helper enabled" : "○  Snapshot helper needs setup");
        a11yStatusView.setTextColor(helper ? GREEN : AMBER);
        microphoneStatusView.setText(hasMicrophonePermission() ? "✓  Voice-request permission granted" : "○  Microphone permission needed for background voice requests");
        microphoneStatusView.setTextColor(hasMicrophonePermission() ? GREEN : AMBER);
        permissionsBtn.setVisibility(bluetooth && hasMicrophonePermission() ? View.GONE : View.VISIBLE);
        a11yBtn.setText(helper ? "Manage snapshot helper" : "Enable snapshot helper");
        captureBtn.setEnabled(running && linked && helper && GeminiBridgeService.isGlassesSessionActive);
        captureBtn.setAlpha(captureBtn.isEnabled() ? 1f : 0.45f);
        serviceBtn.setText(running ? "Pause bridge" : "Start bridge");
        countersView.setText(String.format(Locale.US, "Local frames received: %d\nCapture rate: %.1f frames/s\n%s", GeminiBridgeService.rxFramesCount, GeminiBridgeService.currentFps, link));
        logView.setText(GeminiBridgeService.getLogText());
        long capturedAt = GeminiBridgeService.latestJpegTimestampMs;
        photoTimeView.setText(capturedAt > 0 ? "Captured at " + android.text.format.DateFormat.getTimeFormat(this).format(new Date(capturedAt)) : "No photo captured yet");
        photoEmptyView.setVisibility(capturedAt > 0 ? View.GONE : View.VISIBLE);
        refreshPreview();
    }

    private void refreshPreview() {
        if (!previewVisible) return;
        byte[] jpeg = GeminiBridgeService.latestJpeg;
        if (jpeg == null || jpeg.length == 0 || jpeg == displayedJpeg) return;
        BitmapFactory.Options options = new BitmapFactory.Options();
        options.inSampleSize = 2;
        Bitmap image = BitmapFactory.decodeByteArray(jpeg, 0, jpeg.length, options);
        if (image != null) { camPreview.setImageBitmap(image); displayedJpeg = jpeg; }
    }

    private LinearLayout column() {
        LinearLayout view = new LinearLayout(this);
        view.setOrientation(LinearLayout.VERTICAL);
        return view;
    }

    private LinearLayout card(LinearLayout parent) {
        LinearLayout view = column();
        GradientDrawable background = new GradientDrawable();
        background.setColor(CARD); background.setCornerRadius(dp(16)); background.setStroke(dp(1), BORDER);
        view.setBackground(background); view.setPadding(dp(16), dp(16), dp(16), dp(16));
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, -2);
        params.bottomMargin = dp(14); parent.addView(view, params);
        return view;
    }

    private TextView label(String text, int color, int size) {
        TextView view = new TextView(this);
        view.setText(text); view.setTextColor(color); view.setTextSize(TypedValue.COMPLEX_UNIT_SP, size);
        return view;
    }

    private TextView addText(LinearLayout parent, String text, int color, int size, int top, int bottom) {
        TextView view = label(text, color, size);
        view.setLineSpacing(dp(2), 1f); view.setPadding(0, dp(top), 0, dp(bottom));
        parent.addView(view); return view;
    }

    private void sectionTitle(LinearLayout parent, String text) {
        TextView view = addText(parent, text, TEXT, 17, 0, 4);
        view.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
    }

    private void instruction(LinearLayout parent, String number, String title, String detail) {
        LinearLayout row = new LinearLayout(this); row.setOrientation(LinearLayout.HORIZONTAL);
        row.setPadding(0, dp(12), 0, 0);
        TextView index = label(number, ACCENT, 15);
        index.setTypeface(Typeface.DEFAULT_BOLD); index.setGravity(Gravity.CENTER);
        row.addView(index, new LinearLayout.LayoutParams(dp(30), dp(28)));
        LinearLayout words = column();
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(0, -2, 1f); params.leftMargin = dp(6);
        row.addView(words, params);
        TextView heading = addText(words, title, TEXT, 14, 0, 3); heading.setTypeface(Typeface.DEFAULT_BOLD);
        addText(words, detail, MUTED, 13, 0, 0); parent.addView(row);
    }

    private Button button(LinearLayout parent, String text, int backgroundColor, int color) {
        Button view = new Button(this); view.setText(text); view.setAllCaps(false); view.setTextColor(color);
        view.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14); view.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        view.setMinimumHeight(dp(48)); view.setPadding(dp(14), dp(8), dp(14), dp(8));
        GradientDrawable background = new GradientDrawable(); background.setColor(backgroundColor);
        background.setCornerRadius(dp(12));
        if (backgroundColor == CARD) background.setStroke(dp(1), BORDER);
        view.setBackground(background);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, -2); params.topMargin = dp(8); params.bottomMargin = dp(4);
        parent.addView(view, params); return view;
    }

    private CheckBox checkBox(LinearLayout parent, String text) {
        CheckBox view = new CheckBox(this); view.setText(text); view.setTextColor(TEXT);
        view.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14); view.setMinHeight(dp(48));
        view.setPadding(0, dp(6), 0, dp(6)); view.setOnCheckedChangeListener((button, checked) -> savePrefs());
        parent.addView(view); return view;
    }

    private void toggleSection(LinearLayout content, Button toggle, String title) {
        boolean expanded = content.getVisibility() != View.VISIBLE;
        content.setVisibility(expanded ? View.VISIBLE : View.GONE);
        toggle.setText(title + (expanded ? "  −" : "  +"));
        toggle.setContentDescription(title + (expanded ? ", expanded" : ", collapsed"));
    }

    private int dp(int value) {
        return (int) TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, value, getResources().getDisplayMetrics());
    }
}
