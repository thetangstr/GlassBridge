package com.kailor.rokidgemini.phone;

import android.app.Activity;
import android.app.KeyguardManager;
import android.content.ClipData;
import android.content.ComponentName;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;

/** Lets Android dismiss an already-trusted keyguard; never bypasses authentication. */
public final class SnapshotHandoffActivity extends Activity {
    private int seq;
    private long captureId;
    private Uri uri;
    private boolean launched;
    @Override public void onCreate(Bundle saved) {
        super.onCreate(saved);
        setShowWhenLocked(true);
        setTurnScreenOn(true);
        seq = getIntent().getIntExtra("session_seq", -1);
        captureId = getIntent().getLongExtra("capture_id", 0L);
        String raw = getIntent().getStringExtra("snapshot_uri");
        if (raw == null || !current()) { finish(); return; }
        uri = Uri.parse(raw);
        if (!SnapshotProvider.AUTHORITY.equals(uri.getAuthority()) || !"content".equals(uri.getScheme())) {
            finish(); return;
        }
        KeyguardManager km = getSystemService(KeyguardManager.class);
        if (km == null || !km.isKeyguardLocked()) { launchGemini(); return; }
        boolean credentialRequired = km.isDeviceLocked();
        GeminiBridgeService.addLog("Snapshot keyguard handoff: credentialRequired=" + credentialRequired);
        if (credentialRequired) {
            GeminiBridgeService.sendHudStatusForCapture(captureId, "UNLOCK", "Unlock Pixel once; photo will open automatically");
        }
        km.requestDismissKeyguard(this, new KeyguardManager.KeyguardDismissCallback() {
            @Override public void onDismissSucceeded() {
                GeminiBridgeService.addLog("Android dismissed keyguard for snapshot handoff");
                launchGemini();
            }
            @Override public void onDismissCancelled() { cancelled(); }
            @Override public void onDismissError() { cancelled(); }
        });
    }
    private boolean current() {
        return GeminiBridgeService.isCurrentCapture(seq, captureId);
    }
    private void cancelled() {
        if (current()) GeminiBridgeService.sendHudStatusForCapture(captureId, "UNLOCK", "Unlock Pixel, then hold AI again");
        GeminiBridgeService.addLog("Snapshot keyguard dismissal cancelled or unavailable");
        finish();
    }
    private void launchGemini() {
        if (launched || isFinishing() || !current()) { finish(); return; }
        launched = true;
        GeminiBridgeService.enableMicrophoneForSession();
        try {
            Intent open = new Intent(Intent.ACTION_MAIN);
            open.setComponent(new ComponentName("com.google.android.apps.bard",
                    "com.google.android.apps.bard.shellapp.BardEntryPointActivity"));
            startActivity(open);
            GeminiAutoShareAccessibilityService.prepareSnapshot(seq, captureId, this::sendSnapshot);
        } catch (Throwable t) {
            GeminiBridgeService.addLog("Could not prepare Gemini: " + t);
            finish();
        }
    }

    private void sendSnapshot() {
        if (!current()) { finish(); return; }
        try {
            Intent share = new Intent(Intent.ACTION_SEND);
            share.setType("image/jpeg");
            share.setComponent(new ComponentName("com.google.android.apps.bard",
                    "com.google.android.apps.bard.shellapp.BardEntryPointActivity"));
            share.putExtra(Intent.EXTRA_STREAM, uri);
            share.setClipData(ClipData.newUri(getContentResolver(), "Glasses snapshot", uri));
            share.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            GeminiAutoShareAccessibilityService.armSnapshot(seq, captureId);
            startActivity(share);
            GeminiBridgeService.sendHudStatusForCapture(captureId, "GEMINI", "Photo sent; starting Gemini Live…");
            GeminiBridgeService.addLog("Shared glasses snapshot from handoff activity, session " + seq);
        } catch (Throwable t) {
            GeminiBridgeService.addLog("Snapshot handoff failed: " + t);
            GeminiBridgeService.sendHudStatusForCapture(captureId, "ERROR", "Could not open Gemini on Pixel");
        }
        finish();
    }
}
