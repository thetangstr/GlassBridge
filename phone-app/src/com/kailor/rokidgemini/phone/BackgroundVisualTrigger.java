package com.kailor.rokidgemini.phone;

import android.content.Context;
import android.content.Intent;
import android.media.AudioDeviceInfo;
import android.media.AudioFormat;
import android.media.AudioManager;
import android.media.AudioRecord;
import android.media.AudioRecordingConfiguration;
import android.media.MediaRecorder;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.ParcelFileDescriptor;
import android.os.SystemClock;
import android.speech.RecognitionListener;
import android.speech.RecognizerIntent;
import android.speech.SpeechRecognizer;
import java.io.Closeable;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.function.Consumer;

/** On-device command recognition. PCM is streamed through a pipe, never saved. */
final class BackgroundVisualTrigger {
    private final Context context;
    private final Consumer<String> onCommand;
    private final Handler handler = new Handler(Looper.getMainLooper());
    // Main-looper only; used solely by the same-signature scenario flavor adapter.
    private static Object testSuspensionOwner;
    private static long testResumeAt;
    private ParcelFileDescriptor pendingInjectedAudio;
    static boolean acquireTestSuspension(Object owner) {
        if (testSuspensionOwner != null && testSuspensionOwner != owner) return false;
        testSuspensionOwner = owner;
        return true;
    }
    static void releaseTestSuspension(Object owner) {
        if (testSuspensionOwner != owner) return;
        testSuspensionOwner = null;
        testResumeAt = SystemClock.elapsedRealtime() + 750L;
    }
    private SpeechRecognizer recognizer;
    private AudioRecord recorder;
    private ParcelFileDescriptor readPipe;
    private OutputStream writePipe;
    private volatile boolean active;
    private volatile int generation;
    private long retryAt;
    private String partial = "";
    private boolean delivered;
    private boolean ownsCommunicationRoute;
    private AudioManager routeManager;
    volatile String status = "idle";
    volatile boolean silenced;
    volatile int routedDeviceType;
    volatile long matches;
    volatile long injectedMatches;
    volatile long recognizedSegments;
    volatile long injectedRecognizedSegments;
    volatile boolean injectedAudioActive;
    volatile long lastMatchedAt;
    volatile int lastRecognizerError;

    BackgroundVisualTrigger(Context context, Consumer<String> onCommand) {
        this.context = context;
        this.onCommand = onCommand;
    }

    void ensureRunning() {
        if (testSuspensionOwner != null || pendingInjectedAudio != null || active
                || SystemClock.elapsedRealtime() < Math.max(retryAt, testResumeAt)) return;
        if (android.os.Build.VERSION.SDK_INT < 33) {
            status = "background voice requires Android 13 or later";
            retryAt = SystemClock.elapsedRealtime() + 60000L;
            return;
        }
        if (!GeminiBridgeService.enableMicrophoneForSession()) {
            status = "microphone permission unavailable";
            retryAt = SystemClock.elapsedRealtime() + 15000L;
            return;
        }
        start(null);
    }

    // Only same-UID instrumentation can call this; there is no exported test endpoint.
    void startInjectedAudioForTest(ParcelFileDescriptor input) {
        stop();
        if (input == null) return;
        pendingInjectedAudio = input;
        injectedAudioActive = true;
        status = "injected recognition teardown grace";
        int token = generation;
        handler.postDelayed(() -> {
            if (generation != token || pendingInjectedAudio != input) return;
            pendingInjectedAudio = null;
            start(input);
        }, 750L);
    }

    private void start(ParcelFileDescriptor injected) {
        injectedAudioActive = false;
        lastRecognizerError = 0;
        int token = ++generation;
        if (context.checkSelfPermission(android.Manifest.permission.RECORD_AUDIO)
                != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            status = "microphone permission unavailable";
            close(injected); return;
        }
        try {
            if (android.os.Build.VERSION.SDK_INT < 33) {
                status = "background voice requires Android 13 or later";
                close(injected); return;
            }
            if (!SpeechRecognizer.isOnDeviceRecognitionAvailable(context)) {
                status = "on-device recognition unavailable";
                retryAt = SystemClock.elapsedRealtime() + 60000L;
                GeminiBridgeService.addLog("BACKGROUND VOICE: " + status);
                close(injected); return;
            }
            active = true; delivered = false; partial = "";
            injectedAudioActive = injected != null;
            recognizer = SpeechRecognizer.createOnDeviceSpeechRecognizer(context);
            recognizer.setRecognitionListener(new RecognitionListener() {
                @Override public void onReadyForSpeech(Bundle b) {
                    if (token != generation) return;
                    status = "listening";
                    GeminiBridgeService.addLog("BACKGROUND VOICE: on-device recognizer ready");
                }
                @Override public void onBeginningOfSpeech() {}
                @Override public void onRmsChanged(float rms) {}
                @Override public void onBufferReceived(byte[] b) {}
                @Override public void onEndOfSpeech() {}
                @Override public void onEvent(int type, Bundle b) {}
                @Override public void onPartialResults(Bundle b) { results(b, false, token); }
                @Override public void onResults(Bundle b) { results(b, true, token); }
                @Override public void onSegmentResults(Bundle b) { results(b, true, token); }
                @Override public void onEndOfSegmentedSession() {
                    if (token == generation) { stop(); retryAt = SystemClock.elapsedRealtime() + 250L; }
                }
                @Override public void onError(int code) {
                    if (token != generation) return;
                    GeminiBridgeService.addLog("BACKGROUND VOICE: recognizer error=" + code);
                    stop(); lastRecognizerError = code; status = "recognizer error " + code;
                    retryAt = SystemClock.elapsedRealtime() + (code == 6 || code == 7 ? 350L : 5000L);
                }
            });
            Intent config = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH);
            config.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM);
            config.putExtra(RecognizerIntent.EXTRA_LANGUAGE, "en-US");
            config.putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true);
            config.putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true);
            config.putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_CHANNEL_COUNT, 1);
            config.putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_ENCODING, AudioFormat.ENCODING_PCM_16BIT);
            config.putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_SAMPLING_RATE, 16000);
            config.putExtra(RecognizerIntent.EXTRA_SEGMENTED_SESSION, RecognizerIntent.EXTRA_AUDIO_SOURCE);
            if (injected != null) {
                readPipe = injected;
            } else {
                AudioManager audio = context.getSystemService(AudioManager.class);
                AudioDeviceInfo headset = null;
                for (AudioDeviceInfo d : audio.getDevices(AudioManager.GET_DEVICES_INPUTS)) {
                    if (d.getType() == AudioDeviceInfo.TYPE_BLUETOOTH_SCO
                            || d.getType() == AudioDeviceInfo.TYPE_BLE_HEADSET) { headset = d; break; }
                }
                if (headset == null) {
                    stop(); status = "waiting for glasses microphone";
                    retryAt = SystemClock.elapsedRealtime() + 3000L;
                    return;
                }
                int minimum = AudioRecord.getMinBufferSize(16000, AudioFormat.CHANNEL_IN_MONO,
                        AudioFormat.ENCODING_PCM_16BIT);
                int mode = audio.getMode();
                if (mode == AudioManager.MODE_IN_CALL || mode == AudioManager.MODE_CALL_SCREENING
                        || mode == AudioManager.MODE_IN_COMMUNICATION) {
                    stop(); status = "paused for another call";
                    retryAt = SystemClock.elapsedRealtime() + 3000L;
                    return;
                }
                if (mode == AudioManager.MODE_NORMAL) {
                    routeManager = audio;
                    ownsCommunicationRoute = true;
                    audio.setMode(AudioManager.MODE_IN_COMMUNICATION);
                    for (AudioDeviceInfo output : audio.getAvailableCommunicationDevices()) {
                        if (output.getType() == AudioDeviceInfo.TYPE_BLUETOOTH_SCO
                                || output.getType() == AudioDeviceInfo.TYPE_BLE_HEADSET) {
                            audio.setCommunicationDevice(output); break;
                        }
                    }
                }
                recorder = new AudioRecord.Builder()
                        .setAudioSource(MediaRecorder.AudioSource.VOICE_COMMUNICATION)
                        .setPrivacySensitive(false)
                        .setAudioFormat(new AudioFormat.Builder().setSampleRate(16000)
                                .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                                .setChannelMask(AudioFormat.CHANNEL_IN_MONO).build())
                        .setBufferSizeInBytes(Math.max(minimum * 2, 6400)).build();
                recorder.setPreferredDevice(headset);
                ParcelFileDescriptor[] pipe = ParcelFileDescriptor.createPipe();
                readPipe = pipe[0];
                writePipe = new ParcelFileDescriptor.AutoCloseOutputStream(pipe[1]);
            }
            config.putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE, readPipe);
            recognizer.startListening(config);
            if (recorder != null) {
                recorder.startRecording();
                AudioRecord source = recorder;
                OutputStream sink = writePipe;
                new Thread(() -> pump(source, sink, token), "GlassesVoiceCommandPCM").start();
            }
            status = injected == null ? "starting glasses microphone" : "injected recognition test";
            GeminiBridgeService.addLog("BACKGROUND VOICE: started " + (injected == null ? "shared glasses microphone" : "injected audio test"));
        } catch (Throwable t) {
            GeminiBridgeService.addLog("BACKGROUND VOICE: start failed " + t.getClass().getSimpleName() + ": " + t.getMessage());
            stop(); status = "start failed"; retryAt = SystemClock.elapsedRealtime() + 10000L;
        }
    }

    private void pump(AudioRecord source, OutputStream sink, int token) {
        byte[] pcm = new byte[3200];
        long statsAt = 0;
        long routeDeadline = SystemClock.elapsedRealtime() + 6000L;
        try {
            while (active && token == generation) {
                int count = source.read(pcm, 0, pcm.length);
                if (count <= 0) break;
                long now = SystemClock.elapsedRealtime();
                AudioDeviceInfo actualRoute = source.getRoutedDevice();
                int actualType = actualRoute == null ? -1 : actualRoute.getType();
                if (actualType != AudioDeviceInfo.TYPE_BLUETOOTH_SCO
                        && actualType != AudioDeviceInfo.TYPE_BLE_HEADSET) {
                    if (now > routeDeadline) {
                        handler.post(() -> {
                            if (token != generation) return;
                            GeminiBridgeService.addLog("BACKGROUND VOICE: refusing non-glasses input route");
                            stop(); status = "waiting for glasses audio route";
                            retryAt = SystemClock.elapsedRealtime() + 3000L;
                        });
                        break;
                    }
                    continue;
                }
                sink.write(pcm, 0, count);
                if (now - statsAt > 5000L) {
                    statsAt = now;
                    AudioRecordingConfiguration cfg = source.getActiveRecordingConfiguration();
                    silenced = cfg != null && cfg.isClientSilenced();
                    AudioDeviceInfo routed = source.getRoutedDevice();
                    routedDeviceType = routed == null ? -1 : routed.getType();
                    int peak = 0;
                    for (int i = 0; i + 1 < count; i += 2) {
                        int value = (short) ((pcm[i] & 255) | (pcm[i + 1] << 8));
                        peak = Math.max(peak, Math.abs(value));
                    }
                    GeminiBridgeService.addLog("BACKGROUND VOICE: mic silenced=" + silenced
                            + " deviceType=" + routedDeviceType + " peak=" + peak);
                    if (silenced) {
                        handler.post(() -> {
                            if (token != generation) return;
                            stop(); status = "Android silenced concurrent microphone";
                            retryAt = SystemClock.elapsedRealtime() + 15000L;
                        });
                        break;
                    }
                }
            }
        } catch (Throwable t) {
            if (active && token == generation) handler.post(() -> {
                if (token != generation) return;
                GeminiBridgeService.addLog("BACKGROUND VOICE: audio pipe closed");
                stop(); retryAt = SystemClock.elapsedRealtime() + 3000L;
            });
        }
    }

    private void results(Bundle bundle, boolean complete, int token) {
        if (!active || delivered || token != generation || bundle == null) return;
        ArrayList<String> alternatives = bundle.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION);
        if (alternatives == null || alternatives.isEmpty()) return;
        String heard = alternatives.get(0);
        if (heard == null || heard.trim().isEmpty()) return;
        recognizedSegments++;
        if (injectedAudioActive) injectedRecognizedSegments++;
        boolean visual = GeminiAutoShareAccessibilityService.isVisualRequest(heard);
        if (!heard.equals(partial)) {
            partial = heard;
            GeminiBridgeService.addLog("BACKGROUND VOICE: recognized segment chars=" + heard.length()
                    + " visualRequest=" + visual);
        }
        if (!visual) return;
        if (complete) { deliver(heard, token); return; }
        handler.postDelayed(() -> {
            if (heard.equals(partial)) deliver(heard, token);
        }, 900L);
    }

    private void deliver(String heard, int token) {
        if (!active || delivered || token != generation) return;
        delivered = true; matches++;
        if (injectedAudioActive) injectedMatches++;
        lastMatchedAt = SystemClock.elapsedRealtime();
        onCommand.accept(heard);
    }

    void stopForTest() {
        stop();
        retryAt = Math.max(retryAt, SystemClock.elapsedRealtime() + 750L);
    }

    void stop() {
        active = false; injectedAudioActive = false; generation++;
        close(pendingInjectedAudio); pendingInjectedAudio = null;
        if (recognizer != null) {
            try { recognizer.cancel(); recognizer.destroy(); } catch (Throwable ignored) {}
            recognizer = null;
        }
        if (recorder != null) {
            try { recorder.stop(); } catch (Throwable ignored) {}
            try { recorder.release(); } catch (Throwable ignored) {}
            recorder = null;
        }
        if (ownsCommunicationRoute && routeManager != null) {
            try { routeManager.clearCommunicationDevice();
                routeManager.setMode(AudioManager.MODE_NORMAL); } catch (Throwable ignored) {}
        }
        ownsCommunicationRoute = false; routeManager = null;
        close(writePipe); writePipe = null;
        close(readPipe); readPipe = null;
        status = "idle";
    }
    private static void close(Closeable c) { if (c != null) try { c.close(); } catch (Throwable ignored) {} }
}
