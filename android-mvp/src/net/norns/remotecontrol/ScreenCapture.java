package net.norns.remotecontrol;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.PixelFormat;
import android.hardware.display.DisplayManager;
import android.hardware.display.VirtualDisplay;
import android.media.Image;
import android.media.ImageReader;
import android.media.projection.MediaProjection;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.SystemClock;
import android.util.DisplayMetrics;
import android.util.Log;
import android.view.Display;

import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.util.function.Consumer;

final class ScreenCapture implements AutoCloseable, DisplayManager.DisplayListener {
    private static final int MAX_SIDE = 880;
    private final MediaProjection projection;
    private final DisplayManager displays;
    private final Handler main;
    private final Consumer<Protocol.Frame> sink;
    private final HandlerThread encoderThread = new HandlerThread("screen-image-encoder");
    private final MediaProjection.Callback callback;
    private ImageReader reader;
    private VirtualDisplay virtualDisplay;
    private volatile int revision;
    private long lastFrame;
    private int lastFrameRevision;
    private int scheduledRevision;
    int width, height;
    private int rotation = -1;
    private boolean closed;

    ScreenCapture(Context context, MediaProjection projection, Handler main,
                  Consumer<Protocol.Frame> sink, Runnable onStop) {
        this.projection = projection;
        this.main = main;
        this.sink = sink;
        displays = context.getSystemService(DisplayManager.class);
        callback = new MediaProjection.Callback() {
            @Override public void onStop() { onStop.run(); }
            @Override public void onCapturedContentResize(int w, int h) { updateDisplay(); }
        };
    }

    void start() {
        encoderThread.start();
        projection.registerCallback(callback, main);
        displays.registerDisplayListener(this, main);
        updateDisplay();
    }

    int revision() { return revision; }

    @Override public void onDisplayAdded(int id) {}
    @Override public void onDisplayRemoved(int id) {}
    @Override public void onDisplayChanged(int id) {
        if (!closed && id == Display.DEFAULT_DISPLAY) updateDisplay();
    }

    @SuppressWarnings("deprecation")
    private void updateDisplay() {
        if (closed) return;
        Display display = displays.getDisplay(Display.DEFAULT_DISPLAY);
        if (display == null) return;
        DisplayMetrics metrics = new DisplayMetrics();
        display.getRealMetrics(metrics);
        int newRotation = display.getRotation();
        if (width == metrics.widthPixels && height == metrics.heightPixels && rotation == newRotation) return;
        rotation = newRotation;
        width = metrics.widthPixels;
        height = metrics.heightPixels;
        if (width < 1 || height < 1) return;
        double scale = Math.min(1.0, (double) MAX_SIDE / Math.max(width, height));
        int outWidth = Math.max(1, (int) Math.round(width * scale));
        int outHeight = Math.max(1, (int) Math.round(height * scale));
        ImageReader old = reader;
        ImageReader next = ImageReader.newInstance(outWidth, outHeight, PixelFormat.RGBA_8888, 3);
        int version = ++revision;
        Handler background = new Handler(encoderThread.getLooper());
        next.setOnImageAvailableListener(images -> frameAvailable(images, version, background), background);
        reader = next;
        if (virtualDisplay == null) {
            virtualDisplay = projection.createVirtualDisplay("Shared control", outWidth, outHeight,
                    metrics.densityDpi, DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, next.getSurface(), null, main);
            if (virtualDisplay == null) throw new IllegalStateException("Unable to create shared display");
        } else {
            virtualDisplay.setSurface(null);
            virtualDisplay.resize(outWidth, outHeight, metrics.densityDpi);
            virtualDisplay.setSurface(next.getSurface());
        }
        if (old != null) releaseReader(old, background);
    }

    private void frameAvailable(ImageReader images, int version, Handler background) {
        if (revision != version || scheduledRevision == version) return;
        long delay = lastFrame + 110 - SystemClock.elapsedRealtime();
        if (lastFrameRevision == version && delay > 0) {
            // Keep the latest buffer until the next encoding slot, even on a now-static screen.
            scheduledRevision = version;
            background.postDelayed(() -> {
                if (scheduledRevision != version) return;
                scheduledRevision = 0;
                encode(images, version);
            }, delay);
        } else {
            encode(images, version);
        }
    }

    private void encode(ImageReader images, int version) {
        if (revision != version) return;
        try (Image image = images.acquireLatestImage()) {
            if (image == null || revision != version) return;
            lastFrame = SystemClock.elapsedRealtime();
            lastFrameRevision = version;
            Image.Plane plane = image.getPlanes()[0];
            int w = image.getWidth();
            int h = image.getHeight();
            int rowWidth = plane.getRowStride() / plane.getPixelStride();
            Bitmap padded = Bitmap.createBitmap(rowWidth, h, Bitmap.Config.ARGB_8888);
            Bitmap cropped = padded;
            try {
                ByteBuffer pixels = plane.getBuffer();
                if (pixels.remaining() < padded.getByteCount()) {
                    ByteBuffer fullRows = ByteBuffer.allocate(padded.getByteCount());
                    fullRows.put(pixels);
                    fullRows.rewind();
                    pixels = fullRows;
                }
                padded.copyPixelsFromBuffer(pixels);
                cropped = Bitmap.createBitmap(padded, 0, 0, w, h);
                ByteArrayOutputStream bytes = new ByteArrayOutputStream();
                if (cropped.compress(Bitmap.CompressFormat.JPEG, 68, bytes)
                        && revision == version && bytes.size() <= Protocol.MAX_FRAME) {
                    sink.accept(new Protocol.Frame(version, bytes.toByteArray()));
                }
            } finally {
                if (cropped != padded) cropped.recycle();
                padded.recycle();
            }
        } catch (IllegalStateException | IllegalArgumentException error) {
            if (revision == version) Log.w("SharedControl", "Screen image unavailable", error);
        }
    }

    private void releaseReader(ImageReader old, Handler background) {
        old.setOnImageAvailableListener(null, null);
        background.post(old::close);
    }

    @Override public void close() {
        if (closed) return;
        closed = true;
        revision++;
        displays.unregisterDisplayListener(this);
        projection.unregisterCallback(callback);
        if (virtualDisplay != null) virtualDisplay.release();
        if (reader != null) releaseReader(reader, new Handler(encoderThread.getLooper()));
        encoderThread.quitSafely();
        projection.stop();
    }
}
