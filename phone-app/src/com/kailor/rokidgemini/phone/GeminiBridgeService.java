package com.kailor.rokidgemini.phone;

import android.annotation.SuppressLint;
import android.app.KeyguardManager;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothServerSocket;
import android.bluetooth.BluetoothSocket;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.ClipData;
import android.net.Uri;
import java.io.File;
import java.io.FileOutputStream;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.content.pm.ServiceInfo;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.util.Log;

import com.kailor.rokidgemini.proto.WireProtocol;

import org.json.JSONObject;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.Closeable;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayDeque;
import java.util.Date;
import java.util.Locale;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Always-on Pixel 9 Pro foreground service bridging Rokid Glasses headless camera
 * directly into your phone's official Google Gemini Live subscription (NO API keys!).
 *
 * Accepts connections simultaneously over Classic Bluetooth SPP (works anywhere on 5G/LTE)
 * and Wi-Fi TCP port 19876.
 */
public final class GeminiBridgeService extends Service {
    private static final String TAG = "GeminiBridgeService";
    private static final String CHANNEL_ID = "rokid_gemini_bridge";
    private static final int NOTIF_ID = 8001;

    public static final String PREFS = "rokid_gemini_phone_sub";
    public static final String KEY_ALLOW_TCP_FALLBACK = "debug_allow_tcp_fallback";
    public static final String KEY_AUTO_LAUNCH = "auto_launch_gemini";
    public static final String KEY_CAM_ROT = "cam_rot"; // -1 auto, or 0/90/180/270
    public static final String KEY_DIM_SCREEN = "dim_screen";
    public static final String KEY_START_MINIMIZED = "start_minimized";
    public static final String KEY_AUTO_FLOAT = "auto_float_on_minimize";

    public static final String ACTION_STOP_BRIDGE = "com.kailor.rokidgemini.phone.STOP_BRIDGE";
    public static final String ACTION_OPEN_LIVE = "com.kailor.rokidgemini.phone.OPEN_LIVE";

    public interface UiObserver {
        void onStatusUpdated();
    }

    public interface FrameObserver {
        void onNewJpegFrame(byte[] jpeg);
    }

    public static volatile boolean isServiceRunning = false;
    public static volatile boolean isGlassesSessionActive = false;
    private static volatile boolean glassesSupportsVoiceCapture = false;
    private static volatile long currentCaptureId;

    public static long currentCaptureId() { return currentCaptureId; }

    static boolean isCurrentCapture(int seq, long captureId) {
        return isServiceRunning && isGlassesSessionActive
                && seq == currentSessionSeq() && captureId == currentCaptureId;
    }
    public static volatile String glassesLinkStatus = "Waiting for glasses (Bluetooth)";
    public static volatile String modeStatus = "Glasses snapshots → Gemini (No API Key)";
    public static volatile byte[] latestJpeg = null;
    public static volatile long latestJpegTimestampMs = 0L;
    public static volatile int rxFramesCount = 0;
    public static volatile float currentFps = 0f;
    public static volatile UiObserver uiObserver = null;
    public static volatile FrameObserver frameObserver = null;
    private static volatile GeminiBridgeService activeService = null;
    private static final AtomicInteger sessionSeqCounter = new AtomicInteger(0);

    public static int currentSessionSeq() {
        return sessionSeqCounter.get();
    }

    private static volatile LinkedBlockingQueue<WireProtocol.Frame> globalOutQueue = null;
    private static final ArrayDeque<String> logRing = new ArrayDeque<>();
    private static long fpsWindowStartMs = 0L;
    private static int fpsWindowFrames = 0;

    public static synchronized void addLog(String msg) {
        String ts = new SimpleDateFormat("HH:mm:ss", Locale.US).format(new Date());
        String line = "[" + ts + "] " + msg;
        Log.i(TAG, line);
        logRing.addLast(line);
        while (logRing.size() > 60) logRing.removeFirst();
        notifyUi();
    }

    public static synchronized String getLogText() {
        StringBuilder sb = new StringBuilder();
        for (String l : logRing) sb.append(l).append('\n');
        return sb.toString();
    }

    private static void notifyUi() {
        UiObserver obs = uiObserver;
        if (obs != null) obs.onStatusUpdated();
    }

    public static void sendHudStatusToGlasses(String status, String info) {
        sendHudStatusForCapture(currentCaptureId, status, info);
    }

    public static void sendHudCaptionToGlasses(String status, String caption) {
        sendHudCaptionForCapture(currentCaptureId, status, caption);
    }

    static void sendHudStatusForCapture(long captureId, String status, String info) {
        sendHudJson(globalOutQueue, captureId, status, info, "", -1);
    }

    static void sendHudCaptionForCapture(long captureId, String status, String caption) {
        sendHudJson(globalOutQueue, captureId, status, "", caption, -1);
    }

    public static void clearHudCaptionForUserTurn() {
        clearHudCaptionForCapture(currentCaptureId);
    }

    static void clearHudCaptionForCapture(long captureId) {
        try {
            JSONObject obj = new JSONObject();
            obj.put("capture_id", captureId);
            obj.put("clear_caption", true);
            obj.put("caption", "\u200B");
            enqueueToGlasses(globalOutQueue, new WireProtocol.Frame(WireProtocol.TYPE_HUD_STATE_JSON,
                    obj.toString().getBytes(StandardCharsets.UTF_8)));
        } catch (Throwable ignored) {}
    }

    public static boolean requestVoiceSnapshot() {
        if (activeService == null || !isGlassesSessionActive || globalOutQueue == null) return false;
        if (!glassesSupportsVoiceCapture) {
            if (System.currentTimeMillis() - latestJpegTimestampMs > 3000L) {
                sendHudStatusToGlasses("CHECK", "Hold AI once to start camera for voice photos");
                addLog("Voice photo needs a live local camera stream from older glasses build");
                return false;
            }
            activeService.mainHandler.post(() -> activeService.requestSnapshot(true));
            addLog("VOICE SNAPSHOT: refreshing from compatible glasses camera stream");
            return true;
        }
        try {
            JSONObject obj = new JSONObject();
            obj.put("capture_id", currentCaptureId);
            obj.put("capture_request", true);
            obj.put("clear_caption", true);
            obj.put("status", "SNAP");
            obj.put("info", "Refreshing photo — wait for two beeps…");
            enqueueToGlasses(globalOutQueue, new WireProtocol.Frame(WireProtocol.TYPE_HUD_STATE_JSON,
                    obj.toString().getBytes(StandardCharsets.UTF_8)));
            addLog("VOICE SNAPSHOT: requested fresh glasses camera capture");
            return true;
        } catch (Throwable t) { return false; }
    }

    public static void pushRotationToGlasses(int rotDeg) {
        sendHudJson(globalOutQueue, currentCaptureId, "", "", "", rotDeg);
    }

    private final AtomicBoolean running = new AtomicBoolean(false);
    private final Object sessionLock = new Object();
    private final Handler mainHandler = new Handler(Looper.getMainLooper());

    private volatile int pendingSnapshotSeq = -1;
    private long snapshotRequestedAtMs;
    private boolean microphoneForeground;
    private FloatingCameraOverlay floatingOverlay;
    private BluetoothServerSocket btServerSecure;
    private ServerSocket tcpServer;
    private Thread btAcceptThread;
    private Thread tcpAcceptThread;
    private volatile Closeable activeClientSocket;

    public static void showFloatingOverlayIfEnabled() {
        // Snapshot mode never mirrors the phone screen or creates a floating preview.
    }

    public static void hideFloatingOverlay() {
        GeminiBridgeService svc = activeService;
        if (svc != null && svc.floatingOverlay != null) {
            svc.floatingOverlay.hide();
        }
    }

    @Override
    public void onCreate() {
        super.onCreate();
        activeService = this;
        floatingOverlay = new FloatingCameraOverlay(this, new FloatingCameraOverlay.Callbacks() {
            @Override
            public void onExpandFullscreen() {
                openFullscreenGlassesCamera(false);
            }

            @Override
            public void onDismissedByUser() {
                addLog("Floating glasses camera dismissed by user");
            }
        });
        startForegroundNotif();
        running.set(true);
        isServiceRunning = true;
        addLog("Bridge service started (glasses snapshots, no screen sharing)");

        btAcceptThread = new Thread(this::btAcceptLoop, "RokidBtAccept");
        btAcceptThread.start();
        if (getSharedPreferences(PREFS, MODE_PRIVATE).getBoolean(KEY_ALLOW_TCP_FALLBACK, false)) {
            tcpAcceptThread = new Thread(this::tcpAcceptLoop, "RokidTcpAccept");
            tcpAcceptThread.start();
        } else {
            addLog("LAN camera transport disabled; using authenticated Bluetooth pairing");
        }
    }

    public static int clearSnapshotCache() {
        GeminiBridgeService svc = activeService;
        if (svc == null || isGlassesSessionActive) return -1;
        int deleted = 0;
        File[] files = svc.getCacheDir().listFiles();
        if (files != null) for (File f : files) {
            if (!f.getName().matches("snapshot-[0-9]+\\.jpg")) continue;
            Uri uri = Uri.parse("content://" + SnapshotProvider.AUTHORITY + "/" + f.getName());
            svc.revokeUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION);
            if (f.delete()) deleted++;
        }
        addLog("Cleared " + deleted + " cached snapshots");
        return deleted;
    }

    public static boolean enableMicrophoneForSession() {
        GeminiBridgeService svc = activeService;
        if (svc == null || svc.checkSelfPermission(android.Manifest.permission.RECORD_AUDIO)
                != android.content.pm.PackageManager.PERMISSION_GRANTED) return false;
        if (svc.microphoneForeground) return true;
        try {
            svc.microphoneForeground = true;
            svc.startForegroundNotif();
            addLog("Background voice microphone foreground service enabled");
            return true;
        } catch (Throwable t) {
            svc.microphoneForeground = false;
            addLog("Background voice foreground permission: " + t.getClass().getSimpleName());
            return false;
        }
    }

    private void startForegroundNotif() {
        NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        if (nm != null) {
            NotificationChannel ch = new NotificationChannel(
                    CHANNEL_ID, "Rokid Gemini Live Bridge", NotificationManager.IMPORTANCE_LOW);
            nm.createNotificationChannel(ch);
        }

        Intent openUi = new Intent(this, MainActivity.class);
        openUi.putExtra("from_user_tap", true);
        PendingIntent piMain = PendingIntent.getActivity(
                this, 0, openUi, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        Intent openLive = new Intent(this, GeminiBridgeService.class).setAction(ACTION_OPEN_LIVE);
        PendingIntent piLive = PendingIntent.getService(
                this, 1, openLive, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        Intent stopSvc = new Intent(this, GeminiBridgeService.class).setAction(ACTION_STOP_BRIDGE);
        PendingIntent piStop = PendingIntent.getService(
                this, 2, stopSvc, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        Notification notif = new Notification.Builder(this, CHANNEL_ID)
                .setContentTitle("GlassBridge")
                .setContentText("Glasses bridge running — hold temple AI to start")
                .setSmallIcon(android.R.drawable.stat_sys_data_bluetooth)
                .setContentIntent(piMain)
                .addAction(new Notification.Action.Builder(null, "Send Snapshot", piLive).build())
                .addAction(new Notification.Action.Builder(null, "Stop", piStop).build())
                .setOngoing(true)
                .build();
        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(NOTIF_ID, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE
                    | (microphoneForeground ? ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE : 0));
        } else {
            startForeground(NOTIF_ID, notif);
        }
    }

    @SuppressLint("MissingPermission")
    private void btAcceptLoop() {
        while (running.get()) {
            try {
                BluetoothAdapter adapter = BluetoothAdapter.getDefaultAdapter();
                if (adapter == null || !adapter.isEnabled()) {
                    addLog("Bluetooth disabled — waiting...");
                    Thread.sleep(3000);
                    continue;
                }
                btServerSecure = adapter.listenUsingRfcommWithServiceRecord(
                        WireProtocol.SPP_NAME, WireProtocol.SPP_UUID);
                addLog("BT SPP listening (" + WireProtocol.SPP_NAME + ")");
                while (running.get()) {
                    BluetoothSocket client = btServerSecure.accept();
                    String name = "Rokid Glasses";
                    try {
                        if (client.getRemoteDevice().getName() != null) {
                            name = client.getRemoteDevice().getName();
                        }
                    } catch (Throwable ignored) {}
                    addLog("BT SPP connected: " + name);
                    handleGlassesClient(client,
                            new BufferedInputStream(client.getInputStream(), 8192),
                            new BufferedOutputStream(client.getOutputStream(), 8192),
                            "BT SPP (" + name + ")");
                }
            } catch (InterruptedException e) {
                break;
            } catch (Throwable t) {
                if (running.get()) {
                    addLog("BT accept error: " + t.getMessage());
                    try { Thread.sleep(2500); } catch (InterruptedException ie) { break; }
                }
            } finally {
                closeQuietly(btServerSecure);
                btServerSecure = null;
            }
        }
    }

    private void tcpAcceptLoop() {
        while (running.get()) {
            try {
                tcpServer = new ServerSocket(WireProtocol.TCP_PORT);
                addLog("Wi-Fi TCP listening on :" + WireProtocol.TCP_PORT);
                while (running.get()) {
                    Socket client = tcpServer.accept();
                    client.setTcpNoDelay(true);
                    String ip = client.getInetAddress().getHostAddress();
                    addLog("Wi-Fi TCP connected: " + ip);
                    handleGlassesClient(client,
                            new BufferedInputStream(client.getInputStream(), 65536),
                            new BufferedOutputStream(client.getOutputStream(), 16384),
                            "Wi-Fi TCP (" + ip + ")");
                }
            } catch (Throwable t) {
                if (running.get()) {
                    addLog("TCP accept error: " + t.getMessage());
                    try { Thread.sleep(2500); } catch (InterruptedException ie) { break; }
                }
            } finally {
                closeQuietly(tcpServer);
                tcpServer = null;
            }
        }
    }

    private void handleGlassesClient(Closeable sock, InputStream in, OutputStream out, String linkDesc) {
        LinkedBlockingQueue<WireProtocol.Frame> myOutQueue = new LinkedBlockingQueue<>(32);
        synchronized (sessionLock) {
            closeQuietly(activeClientSocket);
            activeClientSocket = sock;
            globalOutQueue = myOutQueue;
        }

        glassesLinkStatus = "Connected: " + linkDesc;
        rxFramesCount = 0;
        fpsWindowFrames = 0;
        fpsWindowStartMs = System.currentTimeMillis();
        currentFps = 0f;
        notifyUi();

        Thread writer = new Thread(() -> {
            try {
                while (running.get() && activeClientSocket == sock) {
                    WireProtocol.Frame f = myOutQueue.take();
                    WireProtocol.writeFrame(out, f.type, f.payload);
                }
            } catch (InterruptedException ignored) {
            } catch (Throwable t) {
                closeQuietly(sock);
            }
        }, "GlassesOutWriter");
        writer.start();

        try {
            while (running.get() && activeClientSocket == sock) {
                WireProtocol.Frame frame = WireProtocol.readFrame(in);
                switch (frame.type) {
                    case WireProtocol.TYPE_CONTROL_JSON:
                        mainHandler.post(() -> {
                            if (globalOutQueue == myOutQueue) handleControl(frame.payloadAsUtf8(), myOutQueue);
                        });
                        break;
                    case WireProtocol.TYPE_JPEG_FRAME:
                    case WireProtocol.TYPE_CAPTURE_JPEG_FRAME:
                        // ACK even stale frames so a superseded transfer cannot stall the sender.
                        enqueueToGlasses(myOutQueue, new WireProtocol.Frame(WireProtocol.TYPE_FRAME_ACK, new byte[0]));
                        final long captureId;
                        final byte[] jpeg;
                        if (frame.type == WireProtocol.TYPE_CAPTURE_JPEG_FRAME) {
                            WireProtocol.CapturedJpeg captured = WireProtocol.decodeCapturedJpeg(frame.payload);
                            captureId = captured.captureId;
                            jpeg = captured.jpeg;
                        } else {
                            captureId = 0L;
                            jpeg = frame.payload;
                        }
                        mainHandler.post(() -> {
                            if (globalOutQueue == myOutQueue) acceptJpeg(captureId, jpeg);
                        });
                        break;
                    case WireProtocol.TYPE_PING:
                        enqueueToGlasses(myOutQueue, new WireProtocol.Frame(WireProtocol.TYPE_PONG, new byte[0]));
                        break;
                    default:
                        break;
                }
            }
        } catch (Throwable t) {
            addLog("Glasses disconnected (" + linkDesc + "): " + t.getMessage());
        } finally {
            writer.interrupt();
            synchronized (sessionLock) {
                if (activeClientSocket == sock) {
                    activeClientSocket = null;
                    globalOutQueue = null;
                    isGlassesSessionActive = false;
                    glassesLinkStatus = "Waiting for glasses (Bluetooth)";
                    currentFps = 0f;
                    if (floatingOverlay != null) floatingOverlay.hide();
                }
            }
            closeQuietly(sock);
            notifyUi();
        }
    }

    /** Main-thread serialized with start/stop controls: never select a frame from another capture. */
    private void acceptJpeg(long captureId, byte[] jpeg) {
        if (!isGlassesSessionActive || captureId != currentCaptureId) return;
        rxFramesCount++;
        fpsWindowFrames++;
        long now = System.currentTimeMillis();
        long elapsed = now - fpsWindowStartMs;
        if (elapsed >= 2000L) {
            currentFps = (fpsWindowFrames * 1000f) / elapsed;
            fpsWindowStartMs = now;
            fpsWindowFrames = 0;
        }
        latestJpeg = jpeg;
        latestJpegTimestampMs = now;
        int snapshotSeq = pendingSnapshotSeq;
        if (snapshotSeq >= 0 && now >= snapshotRequestedAtMs) {
            pendingSnapshotSeq = -1;
            mainHandler.postDelayed(() -> shareSnapshot(jpeg, snapshotSeq, captureId), 650L);
        }
        FrameObserver observer = frameObserver;
        if (observer != null) observer.onNewJpegFrame(jpeg);
        FloatingCameraOverlay overlay = floatingOverlay;
        if (overlay != null && overlay.isShowing()) overlay.onNewJpegFrame(jpeg);
        notifyUi();
    }

    private void handleControl(String jsonStr, LinkedBlockingQueue<WireProtocol.Frame> outQ) {
        try {
            JSONObject obj = new JSONObject(jsonStr);
            String cmd = obj.optString("cmd", "");
            addLog("Glasses cmd: " + cmd);
            SharedPreferences sp = getSharedPreferences(PREFS, Context.MODE_PRIVATE);
            int camRot = sp.getInt(KEY_CAM_ROT, -1);

            long captureId = obj.optLong("capture_id", 0L);
            if (captureId < 0L) return;
            if ("start_session".equals(cmd)) {
                // Replayed starts for the same active capture must not invalidate its handoff.
                if (captureId != 0L && isGlassesSessionActive && captureId == currentCaptureId) return;
                currentCaptureId = captureId;
                glassesSupportsVoiceCapture = obj.optBoolean("voice_capture", false);
                addLog("Glasses voice-capture capability: " + glassesSupportsVoiceCapture);
                isGlassesSessionActive = true;
                if (floatingOverlay != null) floatingOverlay.hide();
                boolean autoLaunch = sp.getBoolean(KEY_AUTO_LAUNCH, true);
                if (camRot >= 0) {
                    sendHudJson(outQ, captureId, "", "", "", camRot);
                }
                requestSnapshot(autoLaunch);
            } else if ("stop_session".equals(cmd)) {
                if (captureId != currentCaptureId) return;
                isGlassesSessionActive = false;
                pendingSnapshotSeq = -1;
                sessionSeqCounter.incrementAndGet();
                if (floatingOverlay != null) floatingOverlay.hide();
                int stopSeq = sessionSeqCounter.get();
                GeminiAutoShareAccessibilityService.disarmAutoShare();
                FullscreenCameraActivity.finishIfOpen(stopSeq);
                addLog("Session stopped from glasses");
            }
        } catch (Throwable t) {
            addLog("Control JSON err: " + t.getMessage());
        }
    }

    public void openFullscreenGlassesCamera(boolean autoGemini) {
        if (autoGemini && glassesSupportsVoiceCapture) requestVoiceSnapshot();
        else mainHandler.post(() -> requestSnapshot(autoGemini));
    }

    private void requestSnapshot(boolean autoGemini) {
        int seq = sessionSeqCounter.incrementAndGet();
        final long captureId = currentCaptureId;
        GeminiAutoShareAccessibilityService.disarmAutoShare();
        snapshotRequestedAtMs = System.currentTimeMillis() + 1200L;
        pendingSnapshotSeq = autoGemini ? seq : -1;
        sendHudStatusForCapture(captureId, "SNAP", "Capturing glasses photo…");
        addLog("Snapshot requested, session " + seq + ", capture " + captureId);
        mainHandler.postDelayed(() -> {
            if (pendingSnapshotSeq == seq && isCurrentCapture(seq, captureId)) {
                pendingSnapshotSeq = -1;
                sendHudStatusForCapture(captureId, "ERROR", "No camera frame. Hold AI again.");
                addLog("Snapshot timed out waiting for a fresh glasses frame");
            }
        }, 10000L);
    }

    private void shareSnapshot(byte[] jpeg, int seq, long captureId) {
        if (!running.get() || !isCurrentCapture(seq, captureId)) return;
        try {
            File[] old = getCacheDir().listFiles();
            if (old != null) for (File f : old) {
                if (f.getName().startsWith("snapshot-") && System.currentTimeMillis()-f.lastModified()>3600000L) f.delete();
            }
            File photo = new File(getCacheDir(), "snapshot-" + System.currentTimeMillis() + ".jpg");
            try (FileOutputStream out = new FileOutputStream(photo)) { out.write(jpeg); }
            Uri uri = Uri.parse("content://" + SnapshotProvider.AUTHORITY + "/" + photo.getName());
            Intent handoff = new Intent(this, SnapshotHandoffActivity.class);
            handoff.putExtra("snapshot_uri", uri.toString());
            handoff.putExtra("session_seq", seq);
            handoff.putExtra("capture_id", captureId);
            handoff.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_NO_ANIMATION);
            sendHudStatusForCapture(captureId, glassesSupportsVoiceCapture ? "PHOTO" : "CAPTURED", "Photo captured — starting Gemini Live…");
            startActivity(handoff);
            addLog("Prepared fresh glasses snapshot (" + jpeg.length + " bytes), session " + seq);
        } catch (Throwable t) {
            addLog("Snapshot share failed: " + t);
            sendHudStatusForCapture(captureId, "ERROR", "Could not open Gemini on Pixel");
        }
    }

    private static void sendHudJson(LinkedBlockingQueue<WireProtocol.Frame> outQ, long captureId,
                                    String status, String info, String caption, int camRot) {
        if (outQ == null) return;
        try {
            JSONObject obj = new JSONObject();
            obj.put("capture_id", captureId);
            if (!status.isEmpty()) obj.put("status", status);
            if (!info.isEmpty()) obj.put("info", info);
            if (!caption.isEmpty()) obj.put("caption", caption);
            if (camRot >= 0) obj.put("cam_rot", camRot);
            enqueueToGlasses(outQ, new WireProtocol.Frame(
                    WireProtocol.TYPE_HUD_STATE_JSON, obj.toString().getBytes(StandardCharsets.UTF_8)));
        } catch (Throwable ignored) {}
    }

    private static void enqueueToGlasses(LinkedBlockingQueue<WireProtocol.Frame> q, WireProtocol.Frame f) {
        if (q == null) return;
        if (!q.offer(f)) {
            q.poll();
            q.offer(f);
        }
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null) {
            String act = intent.getAction();
            if (ACTION_STOP_BRIDGE.equals(act)) {
                stopSelf();
                return START_NOT_STICKY;
            } else if (ACTION_OPEN_LIVE.equals(act)) {
                openFullscreenGlassesCamera(true);
            }
        }
        return START_STICKY;
    }

    @Override
    public void onDestroy() {
        super.onDestroy();
        running.set(false);
        GeminiAutoShareAccessibilityService.disarmAutoShare();
        isServiceRunning = false;
        isGlassesSessionActive = false;
        if (floatingOverlay != null) {
            floatingOverlay.hide();
            floatingOverlay = null;
        }
        if (activeService == this) activeService = null;
        closeQuietly(btServerSecure);
        closeQuietly(tcpServer);
        closeQuietly(activeClientSocket);
        addLog("Bridge service stopped");
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    private static void closeQuietly(Closeable c) {
        if (c == null) return;
        try { c.close(); } catch (Throwable ignored) {}
    }
}
