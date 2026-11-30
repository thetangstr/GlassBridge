package com.kailor.rokidgemini.phone;

import android.app.Service;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Binder;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.Parcel;
import android.os.ParcelFileDescriptor;
import android.os.RemoteException;
import com.kailor.rokidgemini.qa.ScenarioWire;
import org.json.JSONObject;
import java.io.Closeable;
import java.lang.reflect.Field;
import java.util.concurrent.Callable;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;

/** Test-only, signature-protected adapter. Not in the production APK or manifest. */
public final class DeviceTestBridgeService extends Service {
    private BackgroundVisualTrigger recognitionProbe;
    private boolean probeLease;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Binder control = new Binder() {
        @Override protected boolean onTransact(int code, Parcel data, Parcel reply, int flags)
                throws RemoteException {
            if (code == INTERFACE_TRANSACTION) { reply.writeString(ScenarioWire.DESCRIPTOR); return true; }
            if (checkCallingOrSelfPermission(ScenarioWire.PERMISSION) != PackageManager.PERMISSION_GRANTED)
                throw new SecurityException("Scenario signing permission required");
            data.enforceInterface(ScenarioWire.DESCRIPTOR);
            ParcelFileDescriptor audio = null;
            try {
                if (code == ScenarioWire.STATE) {
                    JSONObject state = onMain(DeviceTestBridgeService.this::state);
                    reply.writeNoException(); reply.writeString(state.toString()); return true;
                }
                int expectedSequence = data.readInt();
                if (code == ScenarioWire.INJECT_AUDIO || code == ScenarioWire.PROBE_AUDIO) audio = data.readTypedObject(ParcelFileDescriptor.CREATOR);
                final ParcelFileDescriptor input = audio;
                JSONObject result = onMain(() -> {
                    JSONObject answer = new JSONObject();
                    int current = GeminiBridgeService.currentSessionSeq();
                    // This cancels only the isolated no-op probe, never a real session.
                    if (code == ScenarioWire.CANCEL_PROBE) {
                        releaseProbe();
                        return answer.put("accepted", true);
                    }
                    if (code == ScenarioWire.STOP_PROBE) {
                        if (recognitionProbe != null) recognitionProbe.stop();
                        return answer.put("accepted", true);
                    }
                    if (code == ScenarioWire.ACQUIRE_PROBE_LEASE)
                        return answer.put("accepted", acquireProbeLease());
                    if (expectedSequence != current) return answer.put("accepted", false)
                            .put("reason", "stale_sequence").put("sequence", current);
                    GeminiAutoShareAccessibilityService helper = GeminiAutoShareAccessibilityService.currentInstance();
                    BackgroundVisualTrigger trigger = helper == null ? null : helper.backgroundTriggerForTest();
                    switch (code) {
                        case ScenarioWire.PROBE_AUDIO:
                            if (input == null) return answer.put("accepted", false).put("reason", "audio_missing");
                            if (!acquireProbeLease()) return answer.put("accepted", false).put("reason", "recognizer_lease_busy");
                            if (recognitionProbe == null) recognitionProbe = new BackgroundVisualTrigger(DeviceTestBridgeService.this, ignored -> {});
                            recognitionProbe.startInjectedAudioForTest(input);
                            return answer.put("accepted", true);
                        case ScenarioWire.REQUEST_PHOTO:
                            return answer.put("accepted", GeminiBridgeService.requestVoiceSnapshot());
                        case ScenarioWire.INJECT_AUDIO:
                            if (trigger == null || helper.stageForTest() != 4 || input == null)
                                return answer.put("accepted", false).put("reason", "live_listener_unavailable");
                            trigger.startInjectedAudioForTest(input);
                            return answer.put("accepted", true);
                        case ScenarioWire.CANCEL_RECOGNITION:
                            if (trigger != null) trigger.stopForTest();
                            return answer.put("accepted", trigger != null);
                        case ScenarioWire.DISCONNECT_TRANSPORT:
                            Field serviceField = GeminiBridgeService.class.getDeclaredField("activeService");
                            serviceField.setAccessible(true); Object service = serviceField.get(null);
                            if (service == null) return answer.put("accepted", false).put("reason", "bridge_unavailable");
                            Field socketField = GeminiBridgeService.class.getDeclaredField("activeClientSocket");
                            socketField.setAccessible(true); Closeable socket = (Closeable) socketField.get(service);
                            if (socket == null) return answer.put("accepted", false).put("reason", "transport_unavailable");
                            socket.close(); return answer.put("accepted", true);
                        default: throw new IllegalArgumentException("Unknown scenario operation");
                    }
                });
                boolean transferred = (code == ScenarioWire.INJECT_AUDIO || code == ScenarioWire.PROBE_AUDIO) && result.optBoolean("accepted");
                if (audio != null && !transferred) audio.close();
                reply.writeNoException(); reply.writeString(result.toString()); return true;
            } catch (Exception error) {
                if (audio != null) try { audio.close(); } catch (Exception ignored) {}
                reply.writeException(new IllegalStateException("Scenario adapter: " + error, error)); return true;
            }
        }
    };
    @Override public IBinder onBind(Intent intent) { return control; }
    @Override public boolean onUnbind(Intent intent) { releaseProbe(); return false; }
    @Override public void onDestroy() { releaseProbe(); super.onDestroy(); }
    private boolean acquireProbeLease() {
        if (probeLease) return true;
        if (!BackgroundVisualTrigger.acquireTestSuspension(this)) return false;
        probeLease = true;
        GeminiAutoShareAccessibilityService helper = GeminiAutoShareAccessibilityService.currentInstance();
        BackgroundVisualTrigger real = helper == null ? null : helper.backgroundTriggerForTest();
        if (real != null) real.stopForTest();
        return true;
    }
    private void releaseProbe() {
        if (recognitionProbe != null) recognitionProbe.stop();
        BackgroundVisualTrigger.releaseTestSuspension(this);
        probeLease = false;
    }
    private <T> T onMain(Callable<T> action) throws Exception {
        if (Looper.myLooper() == Looper.getMainLooper()) return action.call();
        FutureTask<T> task = new FutureTask<>(action); main.post(task);
        return task.get(5, TimeUnit.SECONDS);
    }
    private JSONObject state() throws Exception {
        JSONObject state = new JSONObject().put("protocol_version", ScenarioWire.VERSION)
                .put("sequence", GeminiBridgeService.currentSessionSeq())
                .put("capture_id", GeminiBridgeService.currentCaptureId())
                .put("probe_lease_active", probeLease)
                .put("bridge_running", GeminiBridgeService.isServiceRunning)
                .put("session_active", GeminiBridgeService.isGlassesSessionActive)
                .put("link", GeminiBridgeService.glassesLinkStatus)
                .put("frame_count", GeminiBridgeService.rxFramesCount)
                .put("frame_timestamp_ms", GeminiBridgeService.latestJpegTimestampMs);
        GeminiAutoShareAccessibilityService helper = GeminiAutoShareAccessibilityService.currentInstance();
        state.put("helper_bound", helper != null).put("helper_sequence", helper == null ? -1 : helper.sessionForTest())
                .put("stage", helper == null ? -1 : helper.stageForTest());
        BackgroundVisualTrigger trigger = helper == null ? null : helper.backgroundTriggerForTest();
        if (trigger != null) {
            state.put("voice_status", trigger.status).put("voice_silenced", trigger.silenced)
                    .put("recognizer_error", trigger.lastRecognizerError)
                    .put("voice_device_type", trigger.routedDeviceType).put("matches", trigger.matches)
                    .put("recognized_segments", optionalLong(trigger, "recognizedSegments"))
                    .put("injected_recognized_segments", optionalLong(trigger, "injectedRecognizedSegments"))
                    .put("injected_matches", optionalLong(trigger, "injectedMatches"))
                    .put("injected_audio_active", trigger.injectedAudioActive);
        }
        if (recognitionProbe != null) state.put("recognizer_probe", new JSONObject()
                .put("status", recognitionProbe.status)
                .put("recognizer_error", recognitionProbe.lastRecognizerError)
                .put("injected_recognized_segments", optionalLong(recognitionProbe, "injectedRecognizedSegments"))
                .put("injected_matches", optionalLong(recognitionProbe, "injectedMatches"))
                .put("injected_audio_active", recognitionProbe.injectedAudioActive));
        // Includes only application diagnostics; microphone PCM is never persisted here.
        state.put("log", GeminiBridgeService.getLogText());
        return state;
    }
    private static long optionalLong(Object instance, String name) {
        try { Field field = instance.getClass().getDeclaredField(name); field.setAccessible(true); return field.getLong(instance); }
        catch (Exception absent) { return -1L; }
    }
}
