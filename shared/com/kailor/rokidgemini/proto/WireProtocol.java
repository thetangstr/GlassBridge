package com.kailor.rokidgemini.proto;

import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.UUID;

/**
 * Compact length-prefixed binary protocol shared between the Rokid Glasses APK
 * and the Pixel Companion APK over Bluetooth SPP (RFCOMM) or Wi-Fi TCP.
 *
 * Wire format:
 *   [1 byte: frame type] [4 bytes: big-endian payload length] [payload bytes]
 */
public final class WireProtocol {
    public static final UUID SPP_UUID = UUID.fromString("7a3f5e20-9c4b-4a8e-b5d1-6f2c8e1a4b90");
    public static final String SPP_NAME = "RokidGeminiLive";
    public static final int TCP_PORT = 19876;

    public static final int MAX_FRAME_BYTES = 2 * 1024 * 1024; // 2 MB safety cap
    public static final int CAPTURE_ID_BYTES = Long.BYTES;
    public static final int MAX_CAPTURE_JPEG_BYTES = MAX_FRAME_BYTES - CAPTURE_ID_BYTES;

    // Glasses -> Phone
    public static final byte TYPE_PCM_IN_16K = 0x01;
    public static final byte TYPE_JPEG_FRAME = 0x02;
    public static final byte TYPE_CONTROL_JSON = 0x03;
    public static final byte TYPE_CAPTURE_JPEG_FRAME = 0x04;

    // Phone -> Glasses
    public static final byte TYPE_PCM_OUT_24K = 0x11;
    public static final byte TYPE_HUD_STATE_JSON = 0x12;
    public static final byte TYPE_BARGE_IN_FLUSH = 0x13;

    // Bidirectional keepalive & low-latency frame pacing
    public static final byte TYPE_PING = 0x20;
    public static final byte TYPE_PONG = 0x21;
    public static final byte TYPE_FRAME_ACK = 0x22;

    /** A camera frame correlated to one immutable capture request. */
    public static final class CapturedJpeg {
        public final long captureId;
        public final byte[] jpeg;

        private CapturedJpeg(long captureId, byte[] encodedPayload) {
            this.captureId = captureId;
            this.jpeg = Arrays.copyOfRange(encodedPayload, CAPTURE_ID_BYTES, encodedPayload.length);
        }
    }

    /**
     * Encode a positive Java long ID as eight big-endian bytes followed
     * by a nonempty JPEG. The complete payload, including the ID, fits one frame.
     * The returned payload is independent of the caller's JPEG array.
     */
    public static byte[] encodeCapturedJpeg(long captureId, byte[] jpeg) {
        if (captureId <= 0) throw new IllegalArgumentException("Capture ID must be positive");
        if (jpeg == null || jpeg.length == 0) throw new IllegalArgumentException("JPEG must be nonempty");
        if (jpeg.length > MAX_CAPTURE_JPEG_BYTES)
            throw new IllegalArgumentException("Captured JPEG exceeds frame payload limit");
        byte[] encoded = new byte[CAPTURE_ID_BYTES + jpeg.length];
        ByteBuffer.wrap(encoded).order(ByteOrder.BIG_ENDIAN).putLong(captureId);
        System.arraycopy(jpeg, 0, encoded, CAPTURE_ID_BYTES, jpeg.length);
        return encoded;
    }

    /** Decode a capture payload, making a fresh copy of its JPEG bytes. */
    public static CapturedJpeg decodeCapturedJpeg(byte[] encoded) throws IOException {
        if (encoded == null || encoded.length <= CAPTURE_ID_BYTES)
            throw new IOException("Truncated captured JPEG payload");
        if (encoded.length > MAX_FRAME_BYTES)
            throw new IOException("Captured JPEG exceeds frame payload limit");
        long captureId = ByteBuffer.wrap(encoded).order(ByteOrder.BIG_ENDIAN).getLong();
        if (captureId <= 0) throw new IOException("Capture ID must be positive");
        return new CapturedJpeg(captureId, encoded);
    }

    public static final class Frame {
        public final byte type;
        public final byte[] payload;

        public Frame(byte type, byte[] payload) {
            this.type = type;
            this.payload = payload != null ? payload : new byte[0];
        }

        public String payloadAsUtf8() {
            return new String(payload, StandardCharsets.UTF_8);
        }
    }

    public static void writeFrame(OutputStream rawOut, byte type, byte[] payload) throws IOException {
        DataOutputStream out = (rawOut instanceof DataOutputStream)
                ? (DataOutputStream) rawOut
                : new DataOutputStream(rawOut);
        int len = payload == null ? 0 : payload.length;
        out.writeByte(type);
        out.writeInt(len);
        if (len > 0) {
            out.write(payload, 0, len);
        }
        out.flush();
    }

    public static void writeJson(OutputStream rawOut, byte type, String json) throws IOException {
        writeFrame(rawOut, type, json.getBytes(StandardCharsets.UTF_8));
    }

    public static Frame readFrame(InputStream rawIn) throws IOException {
        DataInputStream in = (rawIn instanceof DataInputStream)
                ? (DataInputStream) rawIn
                : new DataInputStream(rawIn);
        int typeInt = in.read();
        if (typeInt < 0) {
            throw new EOFException("Stream closed");
        }
        int len = in.readInt();
        if (len < 0 || len > MAX_FRAME_BYTES) {
            throw new IOException("Invalid frame length: " + len);
        }
        byte[] buf = new byte[len];
        if (len > 0) {
            in.readFully(buf);
        }
        return new Frame((byte) typeInt, buf);
    }

    private WireProtocol() {}
}
