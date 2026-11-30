package com.kailor.rokidgemini.glasses;

import android.annotation.SuppressLint;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothSocket;
import android.content.Context;
import android.content.SharedPreferences;
import android.net.DhcpInfo;
import android.net.wifi.WifiManager;
import android.util.Log;

import com.kailor.rokidgemini.proto.WireProtocol;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.Closeable;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Hardened single-instance transport client from Rokid Glasses to Pixel 9 Pro XL.
 * Guarantees at most ONE active BT SPP / TCP connection thread across the entire process
 * (eliminating RFCOMM collisions / reconnect storms) and immediately aborts any in-flight
 * connect() socket when stop() is called.
 */
public final class PhoneTransportClient {
    private static final String TAG = "PhoneTransport";
    private static final String PREFS = "rokid_gemini_glasses";
    private static final String KEY_LAST_BT_MAC = "last_bt_mac";
    private static final String KEY_PHONE_IP = "phone_ip";
    private static final long DEAD_DEVICE_COOLDOWN_MS = 45000L;

    private static final Object GLOBAL_LOCK = new Object();
    private static PhoneTransportClient globalActiveInstance = null;

    public interface Listener {
        void onConnected(String transportDesc);
        void onDisconnected(String reason);
        void onFrameReceived(WireProtocol.Frame frame);
    }

    private final Context context;
    private volatile Listener listener;
    private final AtomicBoolean running = new AtomicBoolean(false);
    private final AtomicBoolean connected = new AtomicBoolean(false);
    private final Object txLock = new Object();
    private final ArrayList<WireProtocol.Frame> controlQueue = new ArrayList<>();
    private WireProtocol.Frame pendingLatestJpeg = null;
    private volatile long connectionGeneration;
    private boolean jpegInFlight = false;
    private long lastJpegSentMs = 0L;
    private int lastJpegBytes = 0;
    private int ackedFramesCount = 0;
    private final Map<String, Long> failedMacUntilMs = new HashMap<>();

    private volatile Closeable activeSocket;
    private volatile Closeable pendingConnectSocket;
    private volatile String activeTransportDesc = "";
    private Thread ioThread;
    private Thread writerThread;
    private Thread keepaliveThread;

    public PhoneTransportClient(Context context, Listener listener) {
        this.context = context.getApplicationContext();
        this.listener = listener;
    }

    public void setListener(Listener newListener) {
        this.listener = newListener;
    }

    public String getTransportDesc() {
        return activeTransportDesc;
    }

    public long getConnectionGeneration() { return connectionGeneration; }

    public boolean isConnected() {
        return connected.get() && running.get();
    }

    public void wakeAndReconnectNow() {
        if (!running.get()) {
            start();
            return;
        }
        if (!connected.get()) {
            failedMacUntilMs.clear();
            Thread t = ioThread;
            if (t != null) t.interrupt();
        }
    }

    public void start() {
        synchronized (GLOBAL_LOCK) {
            if (globalActiveInstance != null && globalActiveInstance != this) {
                Log.i(TAG, "Stopping previous PhoneTransportClient before starting new one");
                globalActiveInstance.stop();
            }
            globalActiveInstance = this;
        }
        if (!running.compareAndSet(false, true)) return;
        ioThread = new Thread(this::connectionLoop, "PhoneTransportIO");
        ioThread.start();
    }

    public void stop() {
        running.set(false);
        connected.set(false);
        synchronized (txLock) {
            controlQueue.clear();
            pendingLatestJpeg = null;
            jpegInFlight = false;
            txLock.notifyAll();
        }
        closeQuietly(pendingConnectSocket);
        pendingConnectSocket = null;
        closeQuietly(activeSocket);
        activeSocket = null;
        if (ioThread != null) {
            ioThread.interrupt();
            ioThread = null;
        }
        if (writerThread != null) {
            writerThread.interrupt();
            writerThread = null;
        }
        if (keepaliveThread != null) {
            keepaliveThread.interrupt();
            keepaliveThread = null;
        }
        synchronized (GLOBAL_LOCK) {
            if (globalActiveInstance == this) {
                globalActiveInstance = null;
            }
        }
    }

    public void sendJpegFrame(byte[] jpeg) {
        if (!isConnected() || jpeg == null || jpeg.length == 0) return;
        synchronized (txLock) {
            // Strictly overwrite with newest frame — zero queue backlog!
            pendingLatestJpeg = new WireProtocol.Frame(WireProtocol.TYPE_JPEG_FRAME, jpeg.clone());
            txLock.notifyAll();
        }
    }

    public void sendCaptureJpegFrame(long captureId, byte[] jpeg) {
        if (!isConnected()) return;
        byte[] tagged = WireProtocol.encodeCapturedJpeg(captureId, jpeg);
        synchronized (txLock) {
            if (!isConnected()) return;
            pendingLatestJpeg = new WireProtocol.Frame(WireProtocol.TYPE_CAPTURE_JPEG_FRAME, tagged);
            txLock.notifyAll();
        }
    }

    public void sendControlJson(String json) {
        if (!isConnected()) return;
        enqueueControl(new WireProtocol.Frame(
                WireProtocol.TYPE_CONTROL_JSON, json.getBytes(StandardCharsets.UTF_8)));
    }

    private void enqueueControl(WireProtocol.Frame frame) {
        synchronized (txLock) {
            if (controlQueue.size() > 16) controlQueue.remove(0);
            controlQueue.add(frame);
            txLock.notifyAll();
        }
    }

    private void connectionLoop() {
        while (running.get()) {
            Closeable sock = null;
            InputStream in = null;
            OutputStream out = null;
            String desc = null;

            try {
                BluetoothSocket bt = tryConnectBluetooth();
                if (!running.get()) {
                    closeQuietly(bt);
                    break;
                }
                if (bt != null) {
                    sock = bt;
                    in = new BufferedInputStream(bt.getInputStream(), 8192);
                    out = new BufferedOutputStream(bt.getOutputStream(), 8192);
                    desc = "BT: " + safeName(bt.getRemoteDevice());
                } else {
                    Socket tcp = tryConnectTcp();
                    if (!running.get()) {
                        closeQuietly(tcp);
                        break;
                    }
                    if (tcp != null) {
                        sock = tcp;
                        in = new BufferedInputStream(tcp.getInputStream(), 16384);
                        out = new BufferedOutputStream(tcp.getOutputStream(), 16384);
                        desc = "WiFi: " + tcp.getInetAddress().getHostAddress();
                    }
                }

                if (sock == null) {
                    Listener l = listener;
                    if (running.get() && l != null) l.onDisconnected("Waiting for Pixel Bridge...");
                    try {
                        Thread.sleep(2000);
                    } catch (InterruptedException ie) {
                        // Interrupted by wakeAndReconnectNow() -> retry immediately if still running!
                        if (!running.get()) break;
                    }
                    continue;
                }

                if (!running.get()) {
                    closeQuietly(sock);
                    break;
                }

                activeSocket = sock;
                activeTransportDesc = desc;
                synchronized (txLock) {
                    controlQueue.clear();
                    pendingLatestJpeg = null;
                    jpegInFlight = false;
                    ackedFramesCount = 0;
                    connectionGeneration++;
                    connected.set(true);
                }
                Listener lConn = listener;
                if (lConn != null) lConn.onConnected(desc);

                final OutputStream finalOut = out;
                final long generation = connectionGeneration;
                final Closeable connectionSocket = sock;
                writerThread = new Thread(() -> writerLoop(finalOut, generation, connectionSocket), "PhoneTransportOut");
                writerThread.start();

                keepaliveThread = new Thread(() -> keepaliveLoop(generation), "PhoneTransportPing");
                keepaliveThread.start();

                while (running.get() && connected.get()) {
                    WireProtocol.Frame frame = WireProtocol.readFrame(in);
                    if (!running.get()) break;
                    if (frame.type == WireProtocol.TYPE_FRAME_ACK) {
                        synchronized (txLock) {
                            long rtt = System.currentTimeMillis() - lastJpegSentMs;
                            jpegInFlight = false;
                            ackedFramesCount++;
                            if (ackedFramesCount <= 3 || (ackedFramesCount % 15 == 0)) {
                                Log.i(TAG, "Frame #" + ackedFramesCount + " ACK rtt=" + rtt + "ms size=" + lastJpegBytes + "B");
                            }
                            txLock.notifyAll();
                        }
                    } else if (frame.type == WireProtocol.TYPE_PING) {
                        enqueueControl(new WireProtocol.Frame(WireProtocol.TYPE_PONG, new byte[0]));
                    } else if (frame.type != WireProtocol.TYPE_PONG) {
                        Listener lFrame = listener;
                        if (lFrame != null) lFrame.onFrameReceived(frame);
                    }
                }
            } catch (Throwable t) {
                if (running.get()) {
                    Log.w(TAG, "Transport disconnected: " + t.getMessage());
                    Listener lDisc = listener;
                    if (lDisc != null) lDisc.onDisconnected("Reconnecting...");
                }
            } finally {
                connected.set(false);
                activeTransportDesc = "";
                Thread wt = writerThread;
                writerThread = null;
                if (wt != null) wt.interrupt();
                Thread kt = keepaliveThread;
                keepaliveThread = null;
                if (kt != null) kt.interrupt();
                closeQuietly(sock);
                if (activeSocket == sock) activeSocket = null;
            }

            if (running.get()) {
                try {
                    Thread.sleep(1200);
                } catch (InterruptedException e) {
                    if (!running.get()) break;
                }
            }
        }
        Log.i(TAG, "PhoneTransportIO exited cleanly");
    }

    private void keepaliveLoop(long generation) {
        try {
            while (running.get() && connected.get() && connectionGeneration == generation) {
                Thread.sleep(20000L);
                if (running.get() && connected.get() && connectionGeneration == generation) {
                    enqueueControl(new WireProtocol.Frame(WireProtocol.TYPE_PING, new byte[0]));
                }
            }
        } catch (InterruptedException ignored) {}
    }

    private void writerLoop(OutputStream out, long generation, Closeable connectionSocket) {
        try {
            while (running.get() && connected.get() && connectionGeneration == generation) {
                WireProtocol.Frame ctrl = null;
                WireProtocol.Frame jpegToSend = null;
                synchronized (txLock) {
                    while (running.get() && connected.get() && connectionGeneration == generation) {
                        if (!controlQueue.isEmpty()) {
                            ctrl = controlQueue.remove(0);
                            break;
                        }
                        if (pendingLatestJpeg != null) {
                            long elapsed = System.currentTimeMillis() - lastJpegSentMs;
                            if (!jpegInFlight || elapsed >= 900L) {
                                jpegToSend = pendingLatestJpeg;
                                pendingLatestJpeg = null;
                                jpegInFlight = true;
                                lastJpegSentMs = System.currentTimeMillis();
                                lastJpegBytes = jpegToSend.payload.length;
                                break;
                            }
                            txLock.wait(Math.max(20L, 900L - elapsed));
                        } else {
                            txLock.wait();
                        }
                    }
                }
                if (!running.get() || !connected.get() || connectionGeneration != generation) break;
                if (ctrl != null) {
                    WireProtocol.writeFrame(out, ctrl.type, ctrl.payload);
                } else if (jpegToSend != null) {
                    WireProtocol.writeFrame(out, jpegToSend.type, jpegToSend.payload);
                }
            }
        } catch (InterruptedException ignored) {
        } catch (Throwable t) {
            if (running.get() && connectionGeneration == generation) {
                Log.w(TAG, "Writer error: " + t.getMessage());
                connected.set(false);
                closeQuietly(connectionSocket);
            }
        }
    }

    @SuppressLint("MissingPermission")
    private BluetoothSocket tryConnectBluetooth() {
        try {
            BluetoothAdapter adapter = BluetoothAdapter.getDefaultAdapter();
            if (adapter == null || !adapter.isEnabled()) return null;
            Set<BluetoothDevice> bonded = adapter.getBondedDevices();
            if (bonded == null || bonded.isEmpty()) return null;

            SharedPreferences sp = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
            String lastMac = sp.getString(KEY_LAST_BT_MAC, null);
            long now = System.currentTimeMillis();

            List<BluetoothDevice> ordered = new ArrayList<>();
            for (BluetoothDevice d : bonded) {
                if (lastMac != null && lastMac.equalsIgnoreCase(d.getAddress())) {
                    ordered.add(d);
                }
            }
            for (BluetoothDevice d : bonded) {
                if (ordered.contains(d)) continue;
                Long until = failedMacUntilMs.get(d.getAddress());
                if (until != null && now < until) continue;
                String name = safeName(d).toLowerCase();
                if (name.contains("pixel") || name.contains("phone") || name.contains("galaxy")) {
                    ordered.add(d);
                }
            }
            for (BluetoothDevice d : bonded) {
                if (ordered.contains(d)) continue;
                Long until = failedMacUntilMs.get(d.getAddress());
                if (until != null && now < until) continue;
                ordered.add(d);
            }

            for (BluetoothDevice dev : ordered) {
                if (!running.get()) return null;
                BluetoothSocket sock = null;
                try {
                    Log.i(TAG, "Trying BT SPP -> " + safeName(dev) + " (" + dev.getAddress() + ")");
                    sock = dev.createRfcommSocketToServiceRecord(WireProtocol.SPP_UUID);
                    pendingConnectSocket = sock;
                    sock.connect();
                    pendingConnectSocket = null;
                    if (!running.get()) {
                        closeQuietly(sock);
                        return null;
                    }
                    sp.edit().putString(KEY_LAST_BT_MAC, dev.getAddress()).apply();
                    failedMacUntilMs.remove(dev.getAddress());
                    Log.i(TAG, "BT SPP connected to " + safeName(dev));
                    return sock;
                } catch (Throwable e) {
                    pendingConnectSocket = null;
                    closeQuietly(sock);
                    if (!running.get()) return null;
                    Log.d(TAG, "BT SPP failed for " + safeName(dev) + ": " + e.getMessage());
                    if (lastMac == null || !lastMac.equalsIgnoreCase(dev.getAddress())) {
                        failedMacUntilMs.put(dev.getAddress(), now + DEAD_DEVICE_COOLDOWN_MS);
                    }
                }
            }
        } catch (Throwable t) {
            Log.w(TAG, "BT connect scan error: " + t.getMessage());
        }
        return null;
    }

    private Socket tryConnectTcp() {
        List<String> candidates = new ArrayList<>();
        SharedPreferences sp = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        String savedIp = sp.getString(KEY_PHONE_IP, null);
        if (savedIp != null && !savedIp.isEmpty()) candidates.add(savedIp);

        try {
            WifiManager wm = (WifiManager) context.getApplicationContext().getSystemService(Context.WIFI_SERVICE);
            if (wm != null && wm.isWifiEnabled()) {
                DhcpInfo dhcp = wm.getDhcpInfo();
                if (dhcp != null && dhcp.gateway != 0) {
                    int gw = dhcp.gateway;
                    String gwIp = (gw & 0xFF) + "." + ((gw >> 8) & 0xFF) + "."
                            + ((gw >> 16) & 0xFF) + "." + ((gw >> 24) & 0xFF);
                    if (!candidates.contains(gwIp)) candidates.add(gwIp);
                }
            }
        } catch (Throwable ignored) {}

        for (String ip : candidates) {
            if (!running.get()) return null;
            Socket s = null;
            try {
                s = new Socket();
                s.setTcpNoDelay(true);
                pendingConnectSocket = s;
                s.connect(new InetSocketAddress(ip, WireProtocol.TCP_PORT), 900);
                pendingConnectSocket = null;
                if (!running.get()) {
                    closeQuietly(s);
                    return null;
                }
                Log.i(TAG, "TCP connected to " + ip + ":" + WireProtocol.TCP_PORT);
                return s;
            } catch (Throwable ignored) {
                pendingConnectSocket = null;
                closeQuietly(s);
            }
        }
        return null;
    }

    @SuppressLint("MissingPermission")
    private static String safeName(BluetoothDevice dev) {
        try {
            String n = dev.getName();
            return (n != null && !n.isEmpty()) ? n : dev.getAddress();
        } catch (Throwable t) {
            return dev.getAddress();
        }
    }

    private static void closeQuietly(Closeable c) {
        if (c == null) return;
        try { c.close(); } catch (Throwable ignored) {}
    }
}
