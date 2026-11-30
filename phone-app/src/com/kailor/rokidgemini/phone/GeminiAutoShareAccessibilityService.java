package com.kailor.rokidgemini.phone;

import android.accessibilityservice.AccessibilityService;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityWindowInfo;
import java.util.List;

/** Operates only on a freshly attached glasses snapshot in Gemini. Never shares a screen. */
public final class GeminiAutoShareAccessibilityService extends AccessibilityService {
    public static volatile boolean isConnected;
    public static volatile boolean tappedForCurrentSession;
    private static volatile GeminiAutoShareAccessibilityService instance;
    private static final String PREFIX = "com.google.android.googlequicksearchbox:id/";
    private static final String QUESTION = "Describe this photo from my glasses in at most 15 English words.";
    private final Handler handler = new Handler(Looper.getMainLooper());
    private static int seq = -1;
    private long captureId;
    private static int stage;
    private static long deadline;
    private static long sentAt;
    private static String lastCaption = "";
    private static String lastUserCaption = "";
    private static long userCaptionChangedAt;
    private static boolean pendingVisualRequest;
    private static int liveTurn;
    private static long playbackStartedAt;
    private static boolean sawPlayback;
    private static int quietPlaybackSweeps;
    private long lastVisibleLiveUiAt;
    private BackgroundVisualTrigger backgroundTrigger;
    private boolean reportedUiVisible = true;

    static GeminiAutoShareAccessibilityService currentInstance() { return instance; }
    BackgroundVisualTrigger backgroundTriggerForTest() { return backgroundTrigger; }
    int stageForTest() { return stage; }
    int sessionForTest() { return seq; }


    private final Runnable sweep = new Runnable() {
        @Override public void run() {
            if (seq < 0) return;
            if (!GeminiBridgeService.isCurrentCapture(seq, captureId) || (stage != 4 && System.currentTimeMillis() > deadline)) {
                if ((stage != 4 && System.currentTimeMillis() > deadline)) {
                    GeminiBridgeService.addLog("Gemini snapshot helper timed out at stage " + stage);
                    hudStatus("CHECK", "Check Gemini on Pixel");
                }
                cancel(); return;
            }
            scan();
            if (seq >= 0) handler.postDelayed(this, stage == 4 ? 1000L : 350L);
        }
    };

    public static void armAutoShare() { /* Screen sharing deliberately disabled. */ }
    public static void disarmAutoShare() {
        GeminiAutoShareAccessibilityService s = instance;
        if (s == null) return;
        if (Looper.myLooper() == Looper.getMainLooper()) s.cancel();
        else s.handler.post(s::cancel);
    }
    public static void prepareSnapshot(int preparingSeq, long preparingCaptureId, Runnable ready) {
        if (!GeminiBridgeService.isCurrentCapture(preparingSeq, preparingCaptureId)) return;
        GeminiAutoShareAccessibilityService s = instance;
        if (s == null) {
            GeminiBridgeService.sendHudStatusForCapture(preparingCaptureId, "CHECK", "Enable GlassBridge helper on Pixel");
            return;
        }
        s.handler.post(() -> {
            if (!GeminiBridgeService.isCurrentCapture(preparingSeq, preparingCaptureId)) return;
            s.cancel();
            s.captureId = preparingCaptureId;
            // Launching an Activity from a service does not always close an expanded
            // notification shade. Dismiss that overlay for this requested handoff;
            // this does not dismiss notifications or an authentication requirement.
            s.performGlobalAction(GLOBAL_ACTION_DISMISS_NOTIFICATION_SHADE);
            s.handler.postDelayed(new Runnable() {
                int attempts;
                boolean ended;
                boolean pausedPlayback;
                int absentCount;
                @Override public void run() {
                    if (!GeminiBridgeService.isCurrentCapture(preparingSeq, preparingCaptureId)) return;
                    if (instance != s || ++attempts > 20) {
                        GeminiBridgeService.addLog("Could not prepare Gemini for a fresh photo");
                        GeminiBridgeService.sendHudStatusForCapture(preparingCaptureId,
                                "CHECK", "End Live on Pixel, then hold AI again");
                        return;
                    }
                    boolean googleVisible = false;
                    boolean liveVisible = false;
                    List<AccessibilityWindowInfo> windows = s.getWindows();
                    if (windows != null) for (AccessibilityWindowInfo w : windows) {
                        AccessibilityNodeInfo root = w.getRoot();
                        if (root == null) continue;
                        try {
                            if (!"com.google.android.googlequicksearchbox".contentEquals(root.getPackageName() == null ? "" : root.getPackageName())) continue;
                            googleVisible = true;
                            AccessibilityNodeInfo end = s.desc(root, "End Live mode");
                            if (end != null) {
                                liveVisible = true;
                                try {
                                    if (!ended && s.click(end)) {
                                        ended = true;
                                        GeminiBridgeService.addLog("Ended previous Live session before photo refresh");
                                    }
                                } finally { end.recycle(); }
                            } else if (!pausedPlayback) {
                                AccessibilityNodeInfo pause = s.desc(root, "Pause");
                                if (pause != null) {
                                    try {
                                        if (s.click(pause)) {
                                            pausedPlayback = true;
                                            GeminiBridgeService.addLog("Paused superseded photo answer playback");
                                        }
                                    } finally { pause.recycle(); }
                                }
                            }
                        } finally { root.recycle(); }
                    }
                    absentCount = googleVisible && !liveVisible ? absentCount + 1 : 0;
                    if (absentCount >= 2) { ready.run(); return; }
                    s.handler.postDelayed(this, 350L);
                }
            }, 500L);
        });
    }

    public static void armSnapshot(int sessionSeq, long captureId) {
        if (!GeminiBridgeService.isCurrentCapture(sessionSeq, captureId)) return;
        GeminiAutoShareAccessibilityService s = instance;
        if (s == null) {
            GeminiBridgeService.sendHudStatusForCapture(captureId, "CHECK", "Tap Send in Gemini on Pixel");
            return;
        }
        s.handler.post(() -> {
            if (!GeminiBridgeService.isCurrentCapture(sessionSeq, captureId)) return;
            s.cancel(); s.seq = sessionSeq; s.captureId = captureId; s.stage = 0;
            s.deadline = System.currentTimeMillis() + 90000L;
            s.lastCaption = "";
            s.lastUserCaption = ""; s.pendingVisualRequest = false; s.liveTurn = 0;
            s.handler.postDelayed(s.sweep, 450L);
        });
    }

    private void hudStatus(String status, String info) {
        if (GeminiBridgeService.isCurrentCapture(seq, captureId))
            GeminiBridgeService.sendHudStatusForCapture(captureId, status, info);
    }

    private void hudCaption(String status, String caption) {
        if (GeminiBridgeService.isCurrentCapture(seq, captureId))
            GeminiBridgeService.sendHudCaptionForCapture(captureId, status, caption);
    }

    private void clearCaption() {
        if (GeminiBridgeService.isCurrentCapture(seq, captureId))
            GeminiBridgeService.clearHudCaptionForCapture(captureId);
    }

    private void cancel() {
        seq = -1; stage = -1; handler.removeCallbacks(sweep);
        if (backgroundTrigger != null) backgroundTrigger.stop();
    }
    @Override protected void onServiceConnected() {
        instance = this; isConnected = true;
        backgroundTrigger = new BackgroundVisualTrigger(this, spoken -> {
            if (stage != 4 || !GeminiBridgeService.isCurrentCapture(seq, captureId)) return;
            clearCaption();
            GeminiBridgeService.addLog("BACKGROUND VOICE: matched visual request with Gemini minimized");
            if (GeminiBridgeService.requestVoiceSnapshot()) cancel();
        });
        if (seq >= 0) handler.postDelayed(sweep, 450L);
        GeminiBridgeService.addLog("Snapshot helper ACTIVE (no screen sharing)");
    }
    @Override public void onAccessibilityEvent(AccessibilityEvent e) { /* Bounded polling avoids event storms. */ }
    @Override public void onInterrupt() { cancel(); }
    @Override public void onDestroy() {
        handler.removeCallbacks(sweep);
        if (backgroundTrigger != null) backgroundTrigger.stop();
        if (instance == this) instance = null; isConnected = false; super.onDestroy();
    }
    private void scan() {
        List<AccessibilityWindowInfo> windows = getWindows();
        if (windows == null) windows = java.util.Collections.emptyList();
        boolean liveUiVisible = false;
        for (AccessibilityWindowInfo w : windows) {
            AccessibilityNodeInfo root = w.getRoot();
            if (root == null) continue;
            try {
                if (!"com.google.android.googlequicksearchbox".contentEquals(root.getPackageName() == null ? "" : root.getPackageName())) continue;
                if (stage == 3) {
                    AccessibilityNodeInfo endLive = desc(root, "End Live mode");
                    if (endLive != null) {
                        endLive.recycle(); stage = 4;
                        lastVisibleLiveUiAt = android.os.SystemClock.elapsedRealtime();
                        lastUserCaption = nodeText(lastId(root, "assistant_robin_conversation_mode_captions_text"));
                        lastCaption = nodeText(lastId(root, "assistant_conv_mode_visual_output_captions_text_small"));
                        pendingVisualRequest = false;
                        tappedForCurrentSession = true;
                        GeminiBridgeService.addLog("LIVE READY: verified End Live mode control in photo conversation");
                        hudStatus("LIVE", "Live ready — speak now");
                    }
                    continue;
                }
                if (stage == 6) {
                    AccessibilityNodeInfo pause = desc(root, "Pause");
                    if (pause != null) {
                        sawPlayback = true; quietPlaybackSweeps = 0; pause.recycle();
                    } else {
                        quietPlaybackSweeps++;
                    }
                    long elapsed = android.os.SystemClock.elapsedRealtime() - playbackStartedAt;
                    if ((sawPlayback && quietPlaybackSweeps >= 3 && elapsed > 1500L)
                            || (!sawPlayback && elapsed > 8000L) || elapsed > 45000L) {
                        GeminiBridgeService.addLog("Snapshot answer playback finished; resuming Gemini Live");
                        openLive(root);
                    }
                    continue;
                }
                if (stage == 4) {
                    AccessibilityNodeInfo end = desc(root, "End Live mode");
                    android.os.PowerManager power = getSystemService(android.os.PowerManager.class);
                    boolean visible = end != null && end.isVisibleToUser()
                            && w.getType() == AccessibilityWindowInfo.TYPE_APPLICATION
                            && w.isFocused() && w.isActive()
                            && (power == null || power.isInteractive());
                    if (end != null) end.recycle();
                    if (visible) {
                        liveUiVisible = true;
                        lastVisibleLiveUiAt = android.os.SystemClock.elapsedRealtime();
                        relayLiveTurn(root);
                    }
                    continue;
                }
                if (stage == 0) {
                    AccessibilityNodeInfo attachment = desc(root, "1 picture attached");
                    if (attachment == null) attachment = desc(root, "List of attachments");
                    if (attachment == null) continue;
                    attachment.recycle();
                    AccessibilityNodeInfo input = id(root, "assistant_robin_input_collapsed_text_half_sheet");
                    if (input != null) {
                        try {
                            Bundle args = new Bundle();
                            args.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, QUESTION);
                            if (input.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)) {
                                stage = 1;
                                GeminiBridgeService.addLog("Snapshot question entered in Gemini");
                            }
                        } finally { input.recycle(); }
                    }
                } else if (stage == 1) {
                    AccessibilityNodeInfo input = id(root, "assistant_robin_input_collapsed_text_half_sheet");
                    boolean ours = input != null && QUESTION.contentEquals(input.getText() == null ? "" : input.getText());
                    if (input != null) input.recycle();
                    if (!ours) continue;
                    AccessibilityNodeInfo send = desc(root, "Send");
                    if (send != null) {
                        try {
                            if (click(send)) {
                                stage = 2; sentAt = System.currentTimeMillis();
                                GeminiBridgeService.addLog("Submitted glasses snapshot question");
                                hudStatus("THINKING", "Gemini is looking at your photo…");
                            }
                        } finally { send.recycle(); }
                    }
                } else {
                    if (stage == 2) {
                        AccessibilityNodeInfo pending = desc(root, "List of attachments");
                        if (pending != null) {
                            pending.recycle();
                            if (System.currentTimeMillis() - sentAt > 2000L) stage = 0;
                            continue;
                        }
                        AccessibilityNodeInfo question = lastId(root, "assistant_robin_user_message_text");
                        boolean ours = question != null && QUESTION.contentEquals(question.getText() == null ? "" : question.getText());
                        if (question != null) question.recycle();
                        if (!ours) continue;
                    }
                    AccessibilityNodeInfo response = lastId(root, "assistant_robin_text");
                    AccessibilityNodeInfo complete = desc(root, "Response complete");
                    String text = response == null || response.getText() == null ? "" : response.getText().toString().trim();
                    if (response != null) response.recycle();
                    if (!text.isEmpty() && !text.equals(lastCaption)) {
                        lastCaption = text;
                        hudCaption(stage == 4 ? "LIVE" : "THINKING", text);
                    }
                    if (stage == 4) {
                        if (complete != null) complete.recycle();
                        continue;
                    }
                    if (complete != null) {
                        complete.recycle();
                        if (text.isEmpty() || System.currentTimeMillis() - sentAt < 1500L) continue;
                        AccessibilityNodeInfo listen = lastId(root, "assistant_robin_action_menu_tts_button");
                        boolean playing = false;
                        if (listen != null) {
                            try { playing = click(listen); }
                            finally { listen.recycle(); }
                        }
                        if (playing) {
                            stage = 6;
                            playbackStartedAt = android.os.SystemClock.elapsedRealtime();
                            sawPlayback = false; quietPlaybackSweeps = 0;
                            GeminiBridgeService.addLog("SNAPSHOT ANSWER: started Gemini Listen playback");
                            hudCaption("ANSWER", text);
                        } else {
                            GeminiBridgeService.addLog("Gemini Listen unavailable; opening Live directly");
                            openLive(root);
                        }
                    }
                }
            } catch (Throwable t) {
                GeminiBridgeService.addLog("Snapshot helper: " + t.getClass().getSimpleName());
            } finally { root.recycle(); }
        }
        if (stage == 4 && reportedUiVisible != liveUiVisible) {
            reportedUiVisible = liveUiVisible;
            GeminiBridgeService.addLog("Gemini Live UI " + (liveUiVisible ? "foreground" : "minimized/hidden"));
        }
        if (backgroundTrigger != null) {
            if (stage == 4 && seq >= 0 && GeminiBridgeService.isGlassesSessionActive && !liveUiVisible
                    && android.os.SystemClock.elapsedRealtime() - lastVisibleLiveUiAt > 300L) {
                backgroundTrigger.ensureRunning();
            } else {
                backgroundTrigger.stop();
            }
        }
    }
    private void openLive(AccessibilityNodeInfo root) {
        AccessibilityNodeInfo live = desc(root, "Open Gemini Live");
        if (live != null) {
            try {
                if (click(live)) {
                    stage = 3;
                    GeminiBridgeService.addLog("Opened Gemini Live with glasses-photo conversation");
                    hudStatus("STARTING", "Waiting for Gemini Live…");
                }
            } finally { live.recycle(); }
        }
    }

    private void relayLiveTurn(AccessibilityNodeInfo root) {
        String user = nodeText(lastId(root, "assistant_robin_conversation_mode_captions_text"));
        long now = android.os.SystemClock.elapsedRealtime();
        if (!user.isEmpty() && !user.equals(lastUserCaption)) {
            lastUserCaption = user;
            userCaptionChangedAt = now;
            pendingVisualRequest = isVisualRequest(user);
            liveTurn++;
            clearCaption();
            GeminiBridgeService.addLog("Live user caption changed, turn " + liveTurn
                    + ", visualRequest=" + pendingVisualRequest);
        }
        if (pendingVisualRequest && now - userCaptionChangedAt >= 1000L) {
            pendingVisualRequest = false;
            if (GeminiBridgeService.requestVoiceSnapshot()) { cancel(); return; }
        }
        // Live output is separate from assistant_robin_text, which contains the previous text turn.
        String output = nodeText(lastId(root, "assistant_conv_mode_visual_output_captions_text_small"));
        if (!output.isEmpty() && !output.equals(lastCaption)) {
            lastCaption = output;
            if (!pendingVisualRequest) {
                hudCaption("LIVE", output);
                GeminiBridgeService.addLog("Live HUD caption turn=" + liveTurn
                        + " chars=" + output.length() + " hash=" + output.hashCode());
            }
        }
    }

    static boolean isVisualRequest(String text) {
        String normalized = text.toLowerCase(java.util.Locale.US).replaceAll("[^a-z0-9 ]", " ")
                .replaceAll(" +", " ").trim();
        if (normalized.contains("don t ") || normalized.contains("do not ")
                || normalized.contains("stop taking")) return false;
        return normalized.contains("what do you see") || normalized.contains("what can you see")
                || normalized.contains("what about now") || normalized.contains("take a photo")
                || normalized.contains("take a picture") || normalized.contains("look again")
                || normalized.contains("look at this") || normalized.contains("refresh photo")
                || normalized.contains("new photo") || normalized.contains("what am i looking at");
    }

    private static String nodeText(AccessibilityNodeInfo node) {
        if (node == null) return "";
        try { return node.getText() == null ? "" : node.getText().toString().trim(); }
        finally { node.recycle(); }
    }

    private AccessibilityNodeInfo id(AccessibilityNodeInfo root, String name) {
        return byId(root, name, false);
    }
    private AccessibilityNodeInfo lastId(AccessibilityNodeInfo root, String name) {
        return byId(root, name, true);
    }
    private AccessibilityNodeInfo byId(AccessibilityNodeInfo root, String name, boolean last) {
        List<AccessibilityNodeInfo> nodes = root.findAccessibilityNodeInfosByViewId(PREFIX + name);
        if (nodes == null || nodes.isEmpty()) return null;
        AccessibilityNodeInfo result = AccessibilityNodeInfo.obtain(nodes.get(last ? nodes.size()-1 : 0));
        for (AccessibilityNodeInfo n : nodes) n.recycle();
        return result;
    }
    private AccessibilityNodeInfo desc(AccessibilityNodeInfo n, String label) {
        if (label.contentEquals(n.getContentDescription() == null ? "" : n.getContentDescription())) return AccessibilityNodeInfo.obtain(n);
        for (int i=0;i<n.getChildCount();i++) {
            AccessibilityNodeInfo c = n.getChild(i);
            if (c == null) continue;
            AccessibilityNodeInfo found;
            try { found = desc(c, label); } finally { c.recycle(); }
            if (found != null) return found;
        }
        return null;
    }
    private boolean click(AccessibilityNodeInfo n) {
        AccessibilityNodeInfo cur = AccessibilityNodeInfo.obtain(n);
        try {
            for (int i=0;cur != null && i<6;i++) {
                if (cur.isEnabled() && cur.isClickable() && cur.performAction(AccessibilityNodeInfo.ACTION_CLICK)) return true;
                AccessibilityNodeInfo parent = cur.getParent(); cur.recycle(); cur = parent;
            }
            return false;
        } finally { if (cur != null) cur.recycle(); }
    }
}
