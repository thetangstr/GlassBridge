package com.kailor.rokidgemini.qa;

import android.app.Activity;
import android.app.Instrumentation;
import android.app.KeyguardManager;
import android.app.UiAutomation;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.graphics.Bitmap;
import android.os.Bundle;
import android.os.IBinder;
import android.os.Parcel;
import android.os.ParcelFileDescriptor;
import android.os.SystemClock;
import android.provider.Settings;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/** Independent driver: never restarts the accessibility app and never writes device settings. */
public final class FlowScenarioInstrumentation extends Instrumentation {
    private final JSONArray results = new JSONArray();
    private Bundle arguments;
    private UiAutomation ui;
    private volatile IBinder bridge;
    private final CountDownLatch bound = new CountDownLatch(1);
    private int failed;
    private int blocked;
    private File reportDir;
    private String baselineAccessibility;
    private boolean boundService;
    private final ServiceConnection connection = new ServiceConnection() {
        @Override public void onServiceConnected(ComponentName name, IBinder service) { bridge = service; bound.countDown(); }
        @Override public void onServiceDisconnected(ComponentName name) { bridge = null; }
    };
    @Override public void onCreate(Bundle args) { arguments = args == null ? new Bundle() : args; start(); }
    @Override public void onStart() {
        String mode = arguments.getString("mode", "probe");
        reportDir = new File(getContext().getExternalFilesDir(null), "scenario-tests/" + System.currentTimeMillis());
        reportDir.mkdirs();
        try {
            ui = getUiAutomation(UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES);
            baselineAccessibility = accessibility();
            runCase("preflight_same_signature_test_bridge", () -> {
                final RuntimeException[] bindError = new RuntimeException[1];
                runOnMainSync(() -> {
                    try { boundService = getContext().bindService(new Intent().setComponent(
                            new ComponentName(ScenarioWire.TARGET, ScenarioWire.SERVICE)), connection, Context.BIND_AUTO_CREATE); }
                    catch (RuntimeException error) { bindError[0] = error; }
                });
                if (bindError[0] != null) throw new Prerequisite("Same-signed scenario target is unavailable: " + bindError[0]);
                if (!boundService || !bound.await(10, TimeUnit.SECONDS))
                    throw new Prerequisite("Install same-signed scenarioDebug target flavor; production intentionally has no test bridge.");
                JSONObject state = state();
                if (state.optInt("protocol_version") != ScenarioWire.VERSION) throw new Prerequisite("Scenario protocol mismatch");
            });
            if ("recognizer".equals(mode) || "suite".equals(mode)) {
                try {
                accepted(operation(ScenarioWire.ACQUIRE_PROBE_LEASE, 0, null));
                runCase("isolated_engine_nonvisual_fixture_decodes_without_matching", () -> probeSpeech("nonvisual.pcm", false));
                runCase("isolated_engine_negated_fixture_decodes_without_matching", () -> probeSpeech("negated.pcm", false));
                runCase("isolated_engine_visual_fixture_matches_without_camera_side_effect", () -> probeSpeech("visual.pcm", true));
                } finally {
                    operation(ScenarioWire.CANCEL_PROBE, 0, null);
                    SystemClock.sleep(ENGINE_TEARDOWN_GRACE_MS);
                }
            }
            if (!"recognizer".equals(mode)) {
            runCase("hardware_account_and_helper_preconditions", () -> {
                JSONObject state = state();
                if (!baselineAccessibility.contains(ScenarioWire.TARGET + "/") || !state.optBoolean("helper_bound"))
                    throw new Prerequisite("Accessibility helper is not bound. Enable it manually; no automated rebind is attempted.");
                shell("am start -W -n " + ScenarioWire.TARGET + "/.MainActivity --ez from_user_tap true");
                try {
                    await("connected glasses session", s -> s.optBoolean("session_active"), 20000L);
                } catch (AssertionError noSession) {
                    throw new Prerequisite("No active glasses session. Wear the glasses and hold AI, then rerun; no hardware trigger is assumed after an APK update.");
                }
                // The bridge uses the actual glasses connection and production handoff state machine.
                // Respect the hardware gesture debounce after a connection starts a capture.
                int next = stableSequence(2000L, 15000L) + 1; requestPhoto(); awaitLive(next, 65000L);
            });
            runCase("foreground_live_is_confirmed_not_just_bluetooth", () -> {
                requireReady();
                require(currentLive(state()), "helper did not verify actual Gemini Live controls for the current sequence");
            });
            runCase("home_concurrent_bluetooth_microphone_health", () -> {
                requireReady(); shell("input keyevent KEYCODE_HOME");
                await("on-device listener", s -> "listening".equals(s.optString("voice_status")), 20000L);
                await("Bluetooth microphone route", s -> s.optInt("voice_device_type") == 7 || s.optInt("voice_device_type") == 26, 10000L);
                require(!state().optBoolean("voice_silenced", true), "companion microphone was silenced");
                String audio = shell("dumpsys audio");
                String active = between(audio, "## RecordActivityMonitor", "### Recording Activity");
                require(active.contains("pack:" + ScenarioWire.TARGET), "no active companion recording configuration");
                require(active.contains("pack:com.google.android.googlequicksearchbox"),
                        "native Gemini recording absent: an idle/ended Live session does not prove concurrent capture");
                require(!active.contains("silenced:true"), "an active recording client was silenced");
            });
            if ("suite".equals(mode)) {
                runCase("home_nonvisual_speech_decodes_without_photo", () -> negativeSpeech("nonvisual.pcm"));
                runCase("home_negated_photo_request_does_not_capture", () -> negativeSpeech("negated.pcm"));
                runCase("home_visual_speech_captures_new_photo_and_returns_live", () -> {
                    requireReady(); shell("input keyevent KEYCODE_HOME"); SystemClock.sleep(2200L);
                    int before = sequence(); long matches = state().optLong("injected_matches"); inject("visual.pcm", before);
                    await("new session from injected speech", s -> s.optInt("sequence") > before && s.optLong("injected_matches") > matches, 18000L);
                    awaitLive(before + 1, 65000L);
                });
                runCase("other_app_visual_request", () -> {
                    requireReady(); shell("am start -W -a android.settings.SETTINGS"); SystemClock.sleep(2200L);
                    int before = sequence(); inject("visual.pcm", before);
                    await("new photo while Settings foreground", s -> s.optInt("sequence") > before, 18000L);
                    awaitLive(before + 1, 65000L);
                });
                runCase("notification_shade_does_not_block_photo_handoff", () -> {
                    requireReady();
                    shell("cmd statusbar expand-notifications"); SystemClock.sleep(500L);
                    int before = sequence(); requestPhoto();
                    awaitLive(before + 1, 65000L);
                });
                runCase("cancelled_recognition_cannot_deliver_late_photo", () -> {
                    requireReady(); shell("input keyevent KEYCODE_HOME"); SystemClock.sleep(2200L);
                    int before = sequence(); inject("visual.pcm", before); SystemClock.sleep(100L);
                    accepted(operation(ScenarioWire.CANCEL_RECOGNITION, before, null));
                    SystemClock.sleep(5000L);
                    require(sequence() == before, "cancelled audio produced a late snapshot");
                });
                runCase("trusted_screen_off_request", () -> {
                    requireReady();
                    KeyguardManager keyguard = getContext().getSystemService(KeyguardManager.class);
                    if (keyguard.isDeviceLocked()) throw new Prerequisite("User authentication required; runner does not bypass or change screen security");
                    shell("input keyevent KEYCODE_SLEEP"); SystemClock.sleep(2200L);
                    if (keyguard.isDeviceLocked()) throw new Prerequisite("Pixel became securely locked; user must authenticate manually");
                    int before = sequence(); inject("visual.pcm", before);
                    await("new session while screen off", s -> s.optInt("sequence") > before, 18000L);
                    awaitLive(before + 1, 65000L);
                });
                runCase("new_request_supersedes_photo_readout", () -> {
                    requireReady(); int before = sequence(); requestPhoto();
                    await("replacement begins", s -> s.optInt("sequence") > before, 15000L);
                    await("photo readout phase", s -> s.optInt("stage") == 6, 30000L);
                    int interrupted = sequence(); requestPhoto();
                    await("newer request wins", s -> s.optInt("sequence") > interrupted, 15000L);
                    awaitLive(interrupted + 1, 65000L);
                });
                runCase("duplicate_requests_produce_single_new_session", () -> {
                    requireReady(); int before = sequence();
                    accepted(operation(ScenarioWire.REQUEST_PHOTO, before, null));
                    // Later requests may be rejected as stale once the first session begins. Both are safe.
                    operation(ScenarioWire.REQUEST_PHOTO, before, null); operation(ScenarioWire.REQUEST_PHOTO, before, null);
                    awaitLive(before + 1, 65000L);
                    require(sequence() == before + 1, "duplicate requests created multiple sessions");
                });
                runCase("stale_test_command_is_rejected", () -> {
                    requireReady(); int before = sequence();
                    JSONObject stale = operation(ScenarioWire.REQUEST_PHOTO, before - 1, null);
                    require(!stale.optBoolean("accepted") && "stale_sequence".equals(stale.optString("reason")), "stale command accepted");
                    SystemClock.sleep(1000L); require(sequence() == before, "stale command changed session");
                });
                runCase("transport_disconnect_recovers_without_process_restart", () -> {
                    requireReady(); int before = sequence();
                    accepted(operation(ScenarioWire.DISCONNECT_TRANSPORT, before, null));
                    await("transport reconnect and new session", s -> s.optInt("sequence") > before && s.optBoolean("session_active"), 30000L);
                    awaitLive(before + 1, 65000L);
                });
            }
            }
            runCase("no_screen_projection", () -> require(shell("dumpsys media_projection").contains("null"), "screen projection is active"));
        } catch (Throwable fatal) {
            record("driver_fatal", "FAIL", 0, fatal.toString());
        } finally {
            // Read-only postcondition. Never try to repair global settings inside a test.
            try { record("all_accessibility_services_preserved", baselineAccessibility != null && baselineAccessibility.equals(accessibility()) ? "PASS" : "FAIL", 0,
                    baselineAccessibility != null && baselineAccessibility.equals(accessibility()) ? null : "enabled accessibility services changed during run; no automated write/repair attempted"); }
            catch (Throwable error) { record("all_accessibility_services_preserved", "FAIL", 0, error.toString()); }
            if (boundService) try { getContext().unbindService(connection); } catch (Throwable ignored) {}
            writeReport(mode);
        }
    }
    private static final long ENGINE_TEARDOWN_GRACE_MS = 750L;
    private static final class InjectedStream {
        final CountDownLatch eof = new CountDownLatch(1);
        final long nominalDurationMs;
        volatile Exception writeFailure;
        InjectedStream(int bytes) { nominalDurationMs = bytes * 1000L / 32000L; }
    }
    private void probeSpeech(String asset, boolean shouldMatch) throws Exception {
        // Package replacement can independently bootstrap the real glasses session.
        // Wait for that sequence to settle instead of blaming the isolated decoder.
        int before = stableSequence(1500L, 10000L);
        JSONObject prior = state(); JSONObject probe = prior.optJSONObject("recognizer_probe");
        if (probe != null && probe.optBoolean("injected_audio_active"))
            throw new Prerequisite("Previous isolated recognizer stream is still active");
        long decoded = probe == null ? 0 : probe.optLong("injected_recognized_segments", -1L);
        long matches = probe == null ? 0 : probe.optLong("injected_matches", -1L);
        if (decoded < 0 || matches < 0) throw new Prerequisite("Target lacks synthetic recognition diagnostics");
        try {
            InjectedStream input = inject(asset, before, ScenarioWire.PROBE_AUDIO);
            awaitEof(input, true);
            await("isolated recognizer normal completion after EOF", s -> {
                JSONObject current = s.optJSONObject("recognizer_probe");
                return current != null && !current.optBoolean("injected_audio_active", true);
            }, 12000L);
            JSONObject completed = state().getJSONObject("recognizer_probe");
            requireNormalRecognitionEnd(completed, "isolated");
            require(completed.optLong("injected_recognized_segments", -1L) > decoded,
                    "fixture ended without actual decoded speech");
            long count = completed.optLong("injected_matches", -1L);
            require(shouldMatch ? count == matches + 1 : count == matches,
                    shouldMatch ? "visual fixture did not match exactly once" : "nonvisual/negated fixture matched");
            if (sequence() != before)
                throw new Prerequisite("Real session changed concurrently during isolated recognition; rerun after bootstrap settles. Probe consumer performs no capture.");
        } finally {
            // No automatic retry: errors remain failures. Explicit cleanup prevents a failed
            // fixture from overlapping the next case or leaving an old decoder callback alive.
            operation(ScenarioWire.STOP_PROBE, 0, null);
            SystemClock.sleep(ENGINE_TEARDOWN_GRACE_MS);
        }
    }
    private void negativeSpeech(String fixture) throws Exception {
        requireReady(); shell("input keyevent KEYCODE_HOME"); SystemClock.sleep(2200L);
        JSONObject prior = state(); int before = prior.optInt("sequence");
        long decoded = prior.optLong("injected_recognized_segments", -1L);
        if (decoded < 0) throw new Prerequisite("Target lacks injected-recognition diagnostics; cannot prove a negative recognition test");
        long matches = prior.optLong("matches");
        try {
            InjectedStream input = inject(fixture, before);
            awaitEof(input, false);
            await("negative recognizer completion after EOF", s -> !s.optBoolean("injected_audio_active", true), 12000L);
            JSONObject after = state();
            requireNormalRecognitionEnd(new JSONObject().put("status", after.optString("voice_status")), "background");
            require(after.optLong("injected_recognized_segments", -1L) > decoded,
                    "negative fixture ended without actual decoded speech");
            require(after.optInt("sequence") == before && after.optLong("matches") == matches,
                    "nonvisual/negated fixture triggered a photo");
        } finally {
            operation(ScenarioWire.CANCEL_RECOGNITION, sequence(), null);
            SystemClock.sleep(ENGINE_TEARDOWN_GRACE_MS);
        }
    }
    private void requireNormalRecognitionEnd(JSONObject recognition, String name) {
        String status = recognition.optString("status");
        require(!status.startsWith("recognizer error") && !status.contains("failed")
                && !status.contains("unavailable"), name + " recognition did not end normally: " + status);
    }
    private void awaitEof(InjectedStream input, boolean isolated) throws Exception {
        long deadline = SystemClock.elapsedRealtime() + input.nominalDurationMs + 5000L;
        while (SystemClock.elapsedRealtime() < deadline) {
            JSONObject snapshot = state();
            JSONObject recognition = isolated ? snapshot.optJSONObject("recognizer_probe")
                    : new JSONObject().put("status", snapshot.optString("voice_status"));
            if (recognition != null) requireNormalRecognitionEnd(recognition, isolated ? "isolated" : "background");
            if (input.eof.await(150L, TimeUnit.MILLISECONDS)) {
                // Read once more so a decoder error which closed the pipe wins over generic EOF diagnostics.
                snapshot = state();
                recognition = isolated ? snapshot.optJSONObject("recognizer_probe")
                        : new JSONObject().put("status", snapshot.optString("voice_status"));
                if (recognition != null) requireNormalRecognitionEnd(recognition, isolated ? "isolated" : "background");
                require(input.writeFailure == null, "synthetic fixture pipe closed before EOF: " + input.writeFailure);
                return;
            }
        }
        throw new AssertionError("synthetic fixture writer did not close at EOF");
    }
    private int stableSequence(long quietMs, long timeoutMs) throws Exception {
        long until = SystemClock.elapsedRealtime() + timeoutMs;
        int last = sequence(); long changedAt = SystemClock.elapsedRealtime();
        while (SystemClock.elapsedRealtime() < until) {
            int current = sequence(); long now = SystemClock.elapsedRealtime();
            if (current != last) { last = current; changedAt = now; }
            if (now - changedAt >= quietMs) return current;
            SystemClock.sleep(150L);
        }
        throw new Prerequisite("Real session bootstrap did not settle before isolated recognition");
    }
    private InjectedStream inject(String asset, int expected) throws Exception { return inject(asset, expected, ScenarioWire.INJECT_AUDIO); }
    private InjectedStream inject(String asset, int expected, int operation) throws Exception {
        byte[] samples;
        try (InputStream in = getContext().getAssets().open(asset); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            byte[] b = new byte[8192]; int n; while ((n = in.read(b)) > 0) out.write(b, 0, n); samples = out.toByteArray();
        } catch (Exception missing) { throw new Prerequisite("Local speech fixture missing: run tests/generate-fixtures.py; generated audio is not distributed"); }
        require(samples.length > 3200 && samples.length % 2 == 0, "fixture must be nonempty 16kHz mono signed PCM16LE");
        ParcelFileDescriptor[] pipe = ParcelFileDescriptor.createPipe();
        JSONObject accepted;
        try { accepted = operation(operation, expected, pipe[0]); }
        finally { pipe[0].close(); }
        if (!accepted.optBoolean("accepted")) {
            pipe[1].close();
            if ("stale_sequence".equals(accepted.optString("reason")))
                throw new Prerequisite("Real session changed before synthetic injection began");
            accepted(accepted);
        }
        InjectedStream input = new InjectedStream(samples.length);
        new Thread(() -> {
            try (OutputStream out = new ParcelFileDescriptor.AutoCloseOutputStream(pipe[1])) {
                for (int offset = 0; offset < samples.length; offset += 640) {
                    out.write(samples, offset, Math.min(640, samples.length - offset)); SystemClock.sleep(20L);
                }
            } catch (Exception closed) { input.writeFailure = closed; }
            finally { input.eof.countDown(); }
        }, "SyntheticSpeechFixture").start();
        return input;
    }
    private void requestPhoto() throws Exception { accepted(operation(ScenarioWire.REQUEST_PHOTO, sequence(), null)); }
    private JSONObject state() throws Exception { return operation(ScenarioWire.STATE, 0, null); }
    private int sequence() throws Exception { return state().getInt("sequence"); }
    private JSONObject operation(int code, int expected, ParcelFileDescriptor audio) throws Exception {
        IBinder target = bridge; if (target == null) throw new Prerequisite("Scenario target bridge disconnected");
        Parcel request = Parcel.obtain(), response = Parcel.obtain();
        try {
            request.writeInterfaceToken(ScenarioWire.DESCRIPTOR);
            if (code != ScenarioWire.STATE) request.writeInt(expected);
            if (code == ScenarioWire.INJECT_AUDIO || code == ScenarioWire.PROBE_AUDIO) request.writeTypedObject(audio, 0);
            require(target.transact(code, request, response, 0), "unhandled scenario transaction");
            response.readException(); return new JSONObject(response.readString());
        } finally { request.recycle(); response.recycle(); }
    }
    private void accepted(JSONObject answer) throws Exception { require(answer.optBoolean("accepted"), "scenario operation rejected: " + answer.optString("reason")); }
    private void requireReady() throws Exception {
        JSONObject state = state();
        if (!state.optBoolean("helper_bound") || !currentLive(state))
            throw new Prerequisite("A connected glasses session in actual Live mode is required; preceding failure or missing hardware/account may block this case");
    }
    private void awaitLive(int expected, long timeout) throws Exception {
        await("actual Live controls for session " + expected, s -> ScenarioReadiness.isExpectedLive(expected,
                s.optInt("sequence", -1), s.optInt("helper_sequence", -1), s.optInt("stage", -1),
                s.optBoolean("session_active")), timeout);
    }
    private boolean currentLive(JSONObject state) {
        return ScenarioReadiness.isCurrentLive(state.optInt("sequence", -1), state.optInt("helper_sequence", -1),
                state.optInt("stage", -1), state.optBoolean("session_active"));
    }
    private interface StateCondition { boolean matches(JSONObject state) throws Exception; }
    private void await(String reason, StateCondition condition, long timeout) throws Exception {
        long until = SystemClock.elapsedRealtime() + timeout; JSONObject last = null;
        while (SystemClock.elapsedRealtime() < until) {
            last = state(); if (condition.matches(last)) return; SystemClock.sleep(200L);
        }
        throw new AssertionError("Timed out: " + reason + "; last stage=" + (last == null ? "none" : last.optInt("stage"))
                + "; helper_sequence=" + (last == null ? "none" : last.optInt("helper_sequence", -1))
                + "; voice=" + (last == null ? "none" : last.optString("voice_status"))
                + "; isolated=" + (last == null ? "none" : last.optJSONObject("recognizer_probe")));
    }
    private String accessibility() { String s = Settings.Secure.getString(getContext().getContentResolver(), "enabled_accessibility_services"); return s == null ? "" : s; }
    private String shell(String command) throws Exception {
        // Callers supply only fixed commands. No shell quoting, user values, or settings writes.
        try (InputStream in = new ParcelFileDescriptor.AutoCloseInputStream(ui.executeShellCommand(command)); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            byte[] b = new byte[8192]; int n; while ((n = in.read(b)) > 0) out.write(b, 0, n); return out.toString("UTF-8");
        }
    }
    private static String between(String value, String start, String end) {
        int from = value.indexOf(start); if (from < 0) return ""; int to = value.indexOf(end, from + start.length()); return value.substring(from, to < 0 ? value.length() : to);
    }
    private void require(boolean ok, String message) { if (!ok) throw new AssertionError(message); }
    private interface Scenario { void run() throws Exception; }
    private static final class Prerequisite extends Exception { Prerequisite(String reason) { super(reason); } }
    private void runCase(String name, Scenario action) {
        long start = SystemClock.elapsedRealtime(); String status = "PASS", error = null;
        try { action.run(); } catch (Prerequisite unavailable) { status = "BLOCKED"; error = unavailable.getMessage(); }
        catch (Throwable failure) { status = "FAIL"; error = failure.toString(); }
        record(name, status, SystemClock.elapsedRealtime() - start, error);
    }
    private void record(String name, String status, long duration, String detail) {
        if ("FAIL".equals(status)) failed++; if ("BLOCKED".equals(status)) blocked++;
        try {
            JSONObject item = new JSONObject().put("name", name).put("status", status).put("duration_ms", duration);
            if (detail != null) item.put("detail", detail);
            if (name.startsWith("isolated_engine") && bridge != null) {
                try { item.put("decoder_evidence", state().optJSONObject("recognizer_probe")); }
                catch (Exception unavailable) { item.put("evidence_error", unavailable.toString()); }
            }
            if ("FAIL".equals(status) && arguments.getBoolean("captureScreenshots", false) && ui != null) {
                Bitmap screenshot = ui.takeScreenshot(); if (screenshot != null) try (OutputStream out = new FileOutputStream(new File(reportDir, name + ".png"))) { screenshot.compress(Bitmap.CompressFormat.PNG, 100, out); }
            }
            results.put(item); Bundle progress = new Bundle(); progress.putString("stream", "\n" + status + " " + name + (detail == null ? "" : ": " + detail) + "\n"); sendStatus("PASS".equals(status) ? 1 : -1, progress);
        } catch (Throwable ignored) {}
    }
    private void writeReport(String mode) {
        JSONObject report = new JSONObject();
        try {
            report.put("mode", mode).put("cases", results).put("failed", failed).put("blocked", blocked)
                    .put("status", failed > 0 ? "FAILED" : blocked > 0 ? "INCOMPLETE" : "PASSED")
                    .put("scope", "Synthetic PCM traverses the actual local speech engine and real camera/Gemini handoff. Physical microphone acoustics and native conversational barge-in are separate real-speech checks.")
                    .put("not_automated", new JSONArray().put("Physical fit/wear comfort and acoustic microphone quality").put("Native Gemini conversational barge-in").put("Secure credential entry / strong-auth unlock").put("Placing external phone calls"));
            if (bridge != null) {
                try { report.put("last_target_state", state()); }
                catch (Exception unavailable) { report.put("target_state_error", unavailable.toString()); }
            }
            try (OutputStream out = new FileOutputStream(new File(reportDir, "report.json"))) { out.write(report.toString(2).getBytes(java.nio.charset.StandardCharsets.UTF_8)); }
        } catch (Throwable error) { failed++; }
        Bundle summary = new Bundle(); summary.putString("stream", "\nGlassBridge scenarios: " + failed + " failed, " + blocked + " blocked. Report: " + reportDir + "/report.json\n");
        finish(failed == 0 && blocked == 0 ? Activity.RESULT_OK : Activity.RESULT_CANCELED, summary);
    }
}
