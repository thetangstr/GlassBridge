package com.kailor.rokidgemini.proto;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;

/** Host-side framing checks: no Android runtime or external test framework required. */
public final class ProtocolChecks {
    private static int passed;
    private interface Check { void run() throws Exception; }
    public static void main(String[] args) throws Exception {
        run("empty payload", () -> roundTrip((byte) 0x20, new byte[0]));
        run("null payload", () -> roundTrip((byte) 0x21, null));
        run("binary bytes preserved", () -> roundTrip((byte) 0x02, new byte[] {0, 1, -1, 127, -128, 0}));
        run("UTF-8 JSON", () -> {
            String json = "{\"caption\":\"Hello, 世界 👓\"}";
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            WireProtocol.writeJson(out, WireProtocol.TYPE_HUD_STATE_JSON, json);
            require(json.equals(WireProtocol.readFrame(new ByteArrayInputStream(out.toByteArray())).payloadAsUtf8()), "UTF-8 changed");
        });
        run("concatenated frames retain boundaries", () -> {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            WireProtocol.writeFrame(out, (byte) 3, new byte[] {7, 8});
            WireProtocol.writeFrame(out, (byte) 32, null);
            WireProtocol.writeFrame(out, (byte) 2, new byte[] {9});
            ByteArrayInputStream in = new ByteArrayInputStream(out.toByteArray());
            require(Arrays.equals(new byte[] {7, 8}, WireProtocol.readFrame(in).payload), "first boundary");
            require(WireProtocol.readFrame(in).payload.length == 0, "empty boundary");
            require(WireProtocol.readFrame(in).payload[0] == 9 && in.available() == 0, "last boundary");
        });
        run("fragmented reads", () -> {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            WireProtocol.writeFrame(out, (byte) 2, new byte[] {1, 2, 3, 4});
            InputStream fragmented = new ByteArrayInputStream(out.toByteArray()) {
                @Override public synchronized int read(byte[] bytes, int offset, int length) {
                    return super.read(bytes, offset, Math.min(length, 1));
                }
            };
            require(WireProtocol.readFrame(fragmented).payload.length == 4, "fragmented payload incomplete");
        });
        run("maximum accepted payload", () -> roundTrip((byte) 2, new byte[WireProtocol.MAX_FRAME_BYTES]));
        run("negative length rejected", () -> rejects(header(-1), IOException.class));
        run("oversize length rejected before allocation", () -> rejects(header(WireProtocol.MAX_FRAME_BYTES + 1), IOException.class));
        run("empty stream is EOF", () -> rejects(new byte[0], EOFException.class));
        run("truncated header is EOF", () -> rejects(new byte[] {2, 0, 0}, EOFException.class));
        run("truncated payload is EOF", () -> rejects(header(4), EOFException.class));
        run("capture ID and JPEG round-trip", () -> {
            byte[] jpeg = {(byte) 0xff, (byte) 0xd8, 0, 1, -1, (byte) 0xff, (byte) 0xd9};
            WireProtocol.CapturedJpeg capture = WireProtocol.decodeCapturedJpeg(WireProtocol.encodeCapturedJpeg(42L, jpeg));
            require(capture.captureId == 42L, "capture ID changed");
            require(Arrays.equals(capture.jpeg, jpeg), "capture JPEG changed");
        });
        run("capture ID is eight-byte big-endian", () -> {
            byte[] encoded = WireProtocol.encodeCapturedJpeg(0x0102030405060708L, new byte[] {99});
            require(Arrays.equals(Arrays.copyOf(encoded, 8), new byte[] {1, 2, 3, 4, 5, 6, 7, 8}), "wrong capture ID byte order");
            require(encoded.length == 9 && encoded[8] == 99, "wrong capture payload offset");
            require(WireProtocol.decodeCapturedJpeg(encoded).captureId == 0x0102030405060708L, "big-endian decode changed ID");
        });
        run("positive capture ID boundaries", () -> {
            for (long id : new long[] {1L, Long.MAX_VALUE})
                require(WireProtocol.decodeCapturedJpeg(WireProtocol.encodeCapturedJpeg(id, new byte[] {7})).captureId == id, "positive boundary rejected");
        });
        run("capture encoder copies caller input and output", () -> {
            byte[] jpeg = {1, 2, 3};
            byte[] encoded = WireProtocol.encodeCapturedJpeg(7L, jpeg);
            jpeg[0] = 90;
            require(encoded[8] == 1, "encoder retained caller's JPEG array");
            encoded[9] = 91;
            require(jpeg[1] == 2, "encoded output aliases caller JPEG");
        });
        run("capture decoder copies input and creates independent outputs", () -> {
            byte[] encoded = WireProtocol.encodeCapturedJpeg(7L, new byte[] {1, 2, 3});
            WireProtocol.CapturedJpeg first = WireProtocol.decodeCapturedJpeg(encoded);
            WireProtocol.CapturedJpeg second = WireProtocol.decodeCapturedJpeg(encoded);
            encoded[8] = 90;
            require(first.jpeg[0] == 1 && second.jpeg[0] == 1, "decoder retained encoded input");
            first.jpeg[1] = 91;
            require(encoded[9] == 2 && second.jpeg[1] == 2, "decoded outputs alias each other or input");
        });
        run("nonpositive capture IDs rejected by encoder", () -> {
            for (long id : new long[] {0L, -1L, Long.MIN_VALUE})
                expects(IllegalArgumentException.class, () -> WireProtocol.encodeCapturedJpeg(id, new byte[] {1}));
        });
        run("null and empty capture JPEG rejected by encoder", () -> {
            expects(IllegalArgumentException.class, () -> WireProtocol.encodeCapturedJpeg(1L, null));
            expects(IllegalArgumentException.class, () -> WireProtocol.encodeCapturedJpeg(1L, new byte[0]));
        });
        run("capture JPEG maximum includes ID header overhead", () -> {
            byte[] jpeg = new byte[WireProtocol.MAX_CAPTURE_JPEG_BYTES];
            jpeg[0] = 1; jpeg[jpeg.length - 1] = 99;
            byte[] encoded = WireProtocol.encodeCapturedJpeg(Long.MAX_VALUE, jpeg);
            require(encoded.length == WireProtocol.MAX_FRAME_BYTES, "capture cap does not include ID bytes");
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            WireProtocol.writeFrame(out, WireProtocol.TYPE_CAPTURE_JPEG_FRAME, encoded);
            WireProtocol.Frame frame = WireProtocol.readFrame(new ByteArrayInputStream(out.toByteArray()));
            require(frame.type == 0x04, "capture frame type changed");
            WireProtocol.CapturedJpeg capture = WireProtocol.decodeCapturedJpeg(frame.payload);
            require(capture.captureId == Long.MAX_VALUE && Arrays.equals(jpeg, capture.jpeg), "maximum capture frame did not survive framing");
        });
        run("capture encoder rejects one byte beyond cap", () -> {
            byte[] tooLarge = new byte[WireProtocol.MAX_CAPTURE_JPEG_BYTES + 1];
            expects(IllegalArgumentException.class, () -> WireProtocol.encodeCapturedJpeg(1L, tooLarge));
        });
        run("capture decoder rejects null and truncated payloads", () -> {
            expects(IOException.class, () -> WireProtocol.decodeCapturedJpeg(null));
            for (int length = 0; length <= 8; length++) {
                byte[] truncated = new byte[length];
                if (length == 8) truncated[7] = 1; // Valid ID but missing the JPEG still fails.
                expects(IOException.class, () -> WireProtocol.decodeCapturedJpeg(truncated));
            }
        });
        run("capture decoder rejects nonpositive encoded IDs", () -> {
            for (long id : new long[] {0L, -1L, Long.MIN_VALUE}) {
                ByteArrayOutputStream out = new ByteArrayOutputStream();
                DataOutputStream data = new DataOutputStream(out); data.writeLong(id); data.writeByte(1);
                expects(IOException.class, () -> WireProtocol.decodeCapturedJpeg(out.toByteArray()));
            }
        });
        run("capture decoder rejects one byte beyond payload cap", () -> {
            byte[] tooLarge = new byte[WireProtocol.MAX_FRAME_BYTES + 1]; tooLarge[7] = 1;
            expects(IOException.class, () -> WireProtocol.decodeCapturedJpeg(tooLarge));
        });
        run("capture and legacy JPEG frames retain separate boundaries", () -> {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            WireProtocol.writeFrame(out, WireProtocol.TYPE_CAPTURE_JPEG_FRAME, WireProtocol.encodeCapturedJpeg(123L, new byte[] {8, 9}));
            WireProtocol.writeFrame(out, WireProtocol.TYPE_JPEG_FRAME, new byte[] {10, 11});
            ByteArrayInputStream in = new ByteArrayInputStream(out.toByteArray());
            WireProtocol.Frame tagged = WireProtocol.readFrame(in);
            require(tagged.type == WireProtocol.TYPE_CAPTURE_JPEG_FRAME && WireProtocol.decodeCapturedJpeg(tagged.payload).captureId == 123L, "tagged frame lost capture ID");
            WireProtocol.Frame legacy = WireProtocol.readFrame(in);
            require(legacy.type == WireProtocol.TYPE_JPEG_FRAME && Arrays.equals(legacy.payload, new byte[] {10, 11}) && in.available() == 0, "legacy boundary changed");
        });
        System.out.println("ProtocolChecks: " + passed + " cases passed");
    }
    private static void run(String name, Check check) throws Exception {
        try { check.run(); passed++; }
        catch (Exception | AssertionError failure) { throw new AssertionError(name, failure); }
    }
    private static void roundTrip(byte type, byte[] payload) throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        WireProtocol.writeFrame(out, type, payload);
        WireProtocol.Frame frame = WireProtocol.readFrame(new ByteArrayInputStream(out.toByteArray()));
        require(frame.type == type, "frame type changed");
        require(Arrays.equals(payload == null ? new byte[0] : payload, frame.payload), "payload changed");
    }
    private static byte[] header(int length) throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        DataOutputStream data = new DataOutputStream(out); data.writeByte(2); data.writeInt(length); return out.toByteArray();
    }
    private static void rejects(byte[] bytes, Class<? extends Exception> kind) throws Exception {
        try { WireProtocol.readFrame(new ByteArrayInputStream(bytes)); }
        catch (Exception actual) { require(kind.isInstance(actual), "wrong error: " + actual); return; }
        throw new AssertionError("malformed frame accepted");
    }
    private static void expects(Class<? extends Exception> kind, Check action) throws Exception {
        try { action.run(); }
        catch (Exception actual) { require(kind.isInstance(actual), "wrong error: " + actual); return; }
        throw new AssertionError("invalid capture payload accepted");
    }
    private static void require(boolean condition, String message) { if (!condition) throw new AssertionError(message); }
}
