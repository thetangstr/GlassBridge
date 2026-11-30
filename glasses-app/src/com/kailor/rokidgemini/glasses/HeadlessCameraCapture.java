package com.kailor.rokidgemini.glasses;

import android.annotation.SuppressLint;
import android.content.Context;
import android.graphics.ImageFormat;
import android.graphics.Rect;
import android.graphics.YuvImage;
import android.hardware.camera2.CameraCaptureSession;
import android.hardware.camera2.CameraCharacteristics;
import android.hardware.camera2.CameraDevice;
import android.hardware.camera2.CameraManager;
import android.hardware.camera2.CaptureRequest;
import android.hardware.camera2.params.StreamConfigurationMap;
import android.media.Image;
import android.media.ImageReader;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.SystemClock;
import android.util.Log;
import android.util.Range;
import android.util.Size;

import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.util.Collections;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Headless continuous Camera2 capture for Rokid Glasses.
 * Binds ONLY an ImageReader (no Preview surface — zero camera preview rendered on the HUD).
 * Captures YUV_420_888 frames, throttles to ~1 fps, rotates upright using sensor orientation,
 * and emits compact JPEG bytes for Gemini Live vision.
 */
public final class HeadlessCameraCapture {
    private static final String TAG = "HeadlessCamera";

    public interface FrameListener {
        void onJpegFrame(byte[] jpegBytes, int width, int height, long acquiredAtNs);
        void onCameraState(String state);
    }

    private final Context context;
    private final FrameListener listener;
    private final AtomicBoolean running = new AtomicBoolean(false);
    private final AtomicBoolean paused = new AtomicBoolean(false);

    private HandlerThread camThread;
    private Handler camHandler;
    private CameraDevice cameraDevice;
    private CameraCaptureSession captureSession;
    private ImageReader imageReader;

    private volatile long frameIntervalMs = 180L; // ~5 fps max, self-paced by BT ACK
    private volatile int jpegQuality = 52;
    private volatile int rotationOverrideDeg = -1; // -1 = use sensor orientation
    private int sensorOrientationDeg = 270;
    private long lastEmitMs = 0L;
    private volatile boolean failed;

    public HeadlessCameraCapture(Context context, FrameListener listener) {
        this.context = context.getApplicationContext();
        this.listener = listener;
    }

    public void setPaused(boolean isPaused) {
        paused.set(isPaused);
        listener.onCameraState(isPaused ? "CAM PAUSED" : "CAM LIVE");
    }

    public boolean isPaused() {
        return paused.get();
    }

    public void setRotationOverride(int degrees) {
        this.rotationOverrideDeg = degrees;
    }

    public void setFrameIntervalMs(long intervalMs) {
        this.frameIntervalMs = Math.max(120L, intervalMs);
    }

    @SuppressLint("MissingPermission")
    public void start() {
        if (!running.compareAndSet(false, true)) return;
        failed = false;
        lastEmitMs = 0L;
        camThread = new HandlerThread("RokidHeadlessCam");
        camThread.start();
        camHandler = new Handler(camThread.getLooper());

        camHandler.post(() -> {
            try {
                CameraManager cm = (CameraManager) context.getSystemService(Context.CAMERA_SERVICE);
                if (cm == null) {
                    listener.onCameraState("NO CAM MGR");
                    failed = true;
                running.set(false);
                    return;
                }
                String backId = findBackCameraId(cm);
                if (backId == null) {
                    listener.onCameraState("NO REAR CAM");
                    failed = true;
                running.set(false);
                    return;
                }

                CameraCharacteristics chars = cm.getCameraCharacteristics(backId);
                Integer orient = chars.get(CameraCharacteristics.SENSOR_ORIENTATION);
                sensorOrientationDeg = (orient != null) ? orient : 270;

                Size chosen = chooseYuvSize(chars);
                Log.i(TAG, "Opening camera " + backId + " size=" + chosen.getWidth() + "x" + chosen.getHeight()
                        + " sensorOrient=" + sensorOrientationDeg);
                listener.onCameraState("CAM OPENING");

                imageReader = ImageReader.newInstance(
                        chosen.getWidth(), chosen.getHeight(), ImageFormat.YUV_420_888, 2);
                imageReader.setOnImageAvailableListener(this::onImageAvailable, camHandler);

                cm.openCamera(backId, new CameraDevice.StateCallback() {
                    @Override
                    public void onOpened(CameraDevice camera) {
                        if (!running.get()) {
                            camera.close();
                            return;
                        }
                        cameraDevice = camera;
                        createCaptureSession(camera, chars);
                    }

                    @Override
                    public void onDisconnected(CameraDevice camera) {
                        Log.w(TAG, "Camera disconnected");
                        camera.close();
                        cameraDevice = null;
                        failed = true;
                        running.set(false);
                        listener.onCameraState("CAM DISC");
                    }

                    @Override
                    public void onError(CameraDevice camera, int error) {
                        Log.e(TAG, "Camera error: " + error);
                        camera.close();
                        cameraDevice = null;
                        failed = true;
                        running.set(false);
                        listener.onCameraState(error == CameraDevice.StateCallback.ERROR_CAMERA_DISABLED
                                ? "CAM BLOCKED" : "CAM ERR " + error);
                    }
                }, camHandler);
            } catch (Throwable t) {
                Log.e(TAG, "Failed to start camera", t);
                listener.onCameraState("CAM FAIL");
                failed = true;
                running.set(false);
            }
        });
    }

    private void createCaptureSession(CameraDevice camera, CameraCharacteristics chars) {
        try {
            CaptureRequest.Builder builder = camera.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW);
            builder.addTarget(imageReader.getSurface());
            builder.set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE);
            builder.set(CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AE_MODE_ON);

            // Pick lowest supported FPS range (15,15 on Rokid RG-glasses) to keep device cool
            Range<Integer> bestFps = chooseLowestFpsRange(chars);
            if (bestFps != null) {
                builder.set(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE, bestFps);
                Log.i(TAG, "Using AE FPS range: " + bestFps);
            }

            camera.createCaptureSession(
                    Collections.singletonList(imageReader.getSurface()),
                    new CameraCaptureSession.StateCallback() {
                        @Override
                        public void onConfigured(CameraCaptureSession session) {
                            if (!running.get()) {
                                session.close();
                                return;
                            }
                            captureSession = session;
                            try {
                                session.setRepeatingRequest(builder.build(), null, camHandler);
                                listener.onCameraState(paused.get() ? "CAM PAUSED" : "CAM LIVE");
                            } catch (Throwable t) {
                                Log.e(TAG, "setRepeatingRequest failed", t);
                                failed = true; running.set(false);
                                listener.onCameraState("CAM REQ ERR");
                            }
                        }

                        @Override
                        public void onConfigureFailed(CameraCaptureSession session) {
                            Log.e(TAG, "Camera session configure failed");
                            failed = true; running.set(false);
                            listener.onCameraState("CAM CFG ERR");
                        }
                    },
                    camHandler);
        } catch (Throwable t) {
            Log.e(TAG, "createCaptureSession failed", t);
            failed = true; running.set(false);
            listener.onCameraState("CAM SES ERR");
        }
    }

    private void onImageAvailable(ImageReader reader) {
        final long acquiredAtNs = SystemClock.elapsedRealtimeNanos();
        Image image = null;
        try {
            image = reader.acquireLatestImage();
            if (image == null) return;
            if (!running.get() || paused.get()) return;

            long now = SystemClock.elapsedRealtime();
            if (now - lastEmitMs < frameIntervalMs) {
                return;
            }
            lastEmitMs = now;

            byte[] nv21 = yuv420888ToNv21(image);
            int w = image.getWidth();
            int h = image.getHeight();

            // Fast single-pass NV21 rotation in memory (eliminates slow double JPEG encode+decode!)
            int rot = ((rotationOverrideDeg >= 0) ? rotationOverrideDeg : sensorOrientationDeg) % 360;
            if (rot < 0) rot += 360;

            byte[] rotatedNv21;
            int outW = w;
            int outH = h;
            if (rot == 270) {
                rotatedNv21 = rotateNv21_270(nv21, w, h);
                outW = h;
                outH = w;
            } else if (rot == 90) {
                rotatedNv21 = rotateNv21_90(nv21, w, h);
                outW = h;
                outH = w;
            } else if (rot == 180) {
                rotatedNv21 = rotateNv21_180(nv21, w, h);
            } else {
                rotatedNv21 = nv21;
            }

            YuvImage yuvImage = new YuvImage(rotatedNv21, ImageFormat.NV21, outW, outH, null);
            ByteArrayOutputStream jpegOut = new ByteArrayOutputStream(20480);
            yuvImage.compressToJpeg(new Rect(0, 0, outW, outH), jpegQuality, jpegOut);
            byte[] finalJpeg = jpegOut.toByteArray();

            if (running.get() && !paused.get()) listener.onJpegFrame(finalJpeg, outW, outH, acquiredAtNs);
        } catch (Throwable t) {
            Log.w(TAG, "Frame processing error: " + t.getMessage());
        } finally {
            if (image != null) {
                image.close();
            }
        }
    }

    /** A failed/blocked capture must be recreated on the next user request. */
    public boolean needsRestart() { return failed || !running.get(); }

    public synchronized void stop() {
        running.set(false);
        if (camHandler == null && camThread == null) return;
        Handler h = camHandler;
        HandlerThread t = camThread;
        if (h != null) {
            h.post(() -> {
                try {
                    if (captureSession != null) {
                        captureSession.close();
                        captureSession = null;
                    }
                } catch (Throwable ignored) {}
                try {
                    if (cameraDevice != null) {
                        cameraDevice.close();
                        cameraDevice = null;
                    }
                } catch (Throwable ignored) {}
                try {
                    if (imageReader != null) {
                        imageReader.close();
                        imageReader = null;
                    }
                } catch (Throwable ignored) {}
                if (t != null) t.quitSafely();
            });
        }
        camHandler = null;
        camThread = null;
        listener.onCameraState("CAM OFF");
    }

    private static String findBackCameraId(CameraManager cm) throws Exception {
        String fallback = null;
        for (String id : cm.getCameraIdList()) {
            CameraCharacteristics cc = cm.getCameraCharacteristics(id);
            Integer facing = cc.get(CameraCharacteristics.LENS_FACING);
            if (facing != null && facing == CameraCharacteristics.LENS_FACING_BACK) {
                return id;
            }
            if (fallback == null) fallback = id;
        }
        return fallback;
    }

    private static Size chooseYuvSize(CameraCharacteristics chars) {
        StreamConfigurationMap map = chars.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP);
        if (map == null) return new Size(640, 480);
        Size[] sizes = map.getOutputSizes(ImageFormat.YUV_420_888);
        if (sizes == null || sizes.length == 0) return new Size(640, 480);

        // Prefer 640x480 or 1024x768 (Rokid practical floor), otherwise smallest >= 640 wide
        for (Size s : sizes) {
            if (s.getWidth() == 640 && s.getHeight() == 480) return s;
        }
        for (Size s : sizes) {
            if (s.getWidth() == 1024 && s.getHeight() == 768) return s;
        }
        Size best = sizes[0];
        int bestScore = Integer.MAX_VALUE;
        for (Size s : sizes) {
            if (s.getWidth() >= 480 && s.getWidth() <= 1280) {
                int score = Math.abs(s.getWidth() - 640) + Math.abs(s.getHeight() - 480);
                if (score < bestScore) {
                    bestScore = score;
                    best = s;
                }
            }
        }
        return best;
    }

    private static Range<Integer> chooseLowestFpsRange(CameraCharacteristics chars) {
        Range<Integer>[] ranges = chars.get(CameraCharacteristics.CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES);
        if (ranges == null || ranges.length == 0) return null;
        Range<Integer> best = null;
        for (Range<Integer> r : ranges) {
            if (r.getUpper() == 15 && r.getLower() == 15) return r;
            if (best == null || r.getUpper() < best.getUpper()) {
                best = r;
            }
        }
        return best;
    }

    private static byte[] yuv420888ToNv21(Image image) {
        int width = image.getWidth();
        int height = image.getHeight();
        int ySize = width * height;
        int uvSize = width * height / 2;
        byte[] nv21 = new byte[ySize + uvSize];

        Image.Plane yPlane = image.getPlanes()[0];
        Image.Plane uPlane = image.getPlanes()[1];
        Image.Plane vPlane = image.getPlanes()[2];

        ByteBuffer yBuf = yPlane.getBuffer();
        int yRowStride = yPlane.getRowStride();
        int yPixelStride = yPlane.getPixelStride();
        int pos = 0;
        if (yPixelStride == 1 && yRowStride == width) {
            yBuf.get(nv21, 0, ySize);
            pos = ySize;
        } else {
            byte[] row = new byte[yRowStride];
            for (int r = 0; r < height; r++) {
                yBuf.position(r * yRowStride);
                int toRead = Math.min(yRowStride, yBuf.remaining());
                yBuf.get(row, 0, toRead);
                for (int c = 0; c < width; c++) {
                    nv21[pos++] = row[c * yPixelStride];
                }
            }
        }

        ByteBuffer uBuf = uPlane.getBuffer();
        ByteBuffer vBuf = vPlane.getBuffer();
        int uvRowStride = vPlane.getRowStride();
        int uvPixelStride = vPlane.getPixelStride();
        int uRowStride = uPlane.getRowStride();
        int uPixelStride = uPlane.getPixelStride();
        int halfH = height / 2;
        int halfW = width / 2;

        for (int r = 0; r < halfH; r++) {
            for (int c = 0; c < halfW; c++) {
                int vIdx = r * uvRowStride + c * uvPixelStride;
                int uIdx = r * uRowStride + c * uPixelStride;
                nv21[pos++] = vBuf.get(vIdx);
                nv21[pos++] = uBuf.get(uIdx);
            }
        }
        return nv21;
    }

    private static byte[] rotateNv21_270(byte[] data, int w, int h) {
        byte[] out = new byte[data.length];
        int i = 0;
        for (int x = w - 1; x >= 0; x--) {
            for (int y = 0; y < h; y++) {
                out[i++] = data[y * w + x];
            }
        }
        int ySize = w * h;
        int uvPos = ySize;
        for (int x = w - 1; x > 0; x -= 2) {
            for (int y = 0; y < h / 2; y++) {
                int src = ySize + y * w + (x - 1);
                out[uvPos++] = data[src];
                out[uvPos++] = data[src + 1];
            }
        }
        return out;
    }

    private static byte[] rotateNv21_90(byte[] data, int w, int h) {
        byte[] out = new byte[data.length];
        int i = 0;
        for (int x = 0; x < w; x++) {
            for (int y = h - 1; y >= 0; y--) {
                out[i++] = data[y * w + x];
            }
        }
        int ySize = w * h;
        int uvPos = ySize;
        for (int x = 0; x < w; x += 2) {
            for (int y = h / 2 - 1; y >= 0; y--) {
                int src = ySize + y * w + x;
                out[uvPos++] = data[src];
                out[uvPos++] = data[src + 1];
            }
        }
        return out;
    }

    private static byte[] rotateNv21_180(byte[] data, int w, int h) {
        byte[] out = new byte[data.length];
        int ySize = w * h;
        int count = 0;
        for (int i = ySize - 1; i >= 0; i--) {
            out[count++] = data[i];
        }
        for (int i = data.length - 1; i >= ySize; i -= 2) {
            out[count++] = data[i - 1];
            out[count++] = data[i];
        }
        return out;
    }
}
