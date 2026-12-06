package com.tvlink.tv;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.GestureDescription;
import android.graphics.*;
import android.os.Handler;
import android.os.Looper;
import android.view.*;
import android.view.accessibility.AccessibilityEvent;
import java.io.*;
import java.net.*;
import java.util.UUID;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;

/** Pointer control is available only while the user enables this service on the TV. */
public final class CursorService extends AccessibilityService {
    private static volatile CursorService instance;
    private final Handler main = new Handler(Looper.getMainLooper());
    private volatile boolean stopped;
    private volatile boolean listening;
    private volatile ServerSocket server;
    private volatile Socket client;
    private WindowManager windows;
    private View pointer;
    private WindowManager.LayoutParams position;
    private float x = .5f;
    private float y = .5f;
    private boolean gestureBusy;

    static boolean connected() { return instance != null; }

    static boolean enabled() { return instance != null && instance.listening; }

    @Override public void onCreate() {
        super.onCreate();
        CursorDiagnostics.record(this, "Service created");
    }

    @Override public boolean onUnbind(android.content.Intent intent) {
        CursorDiagnostics.record(this, "System unbound service");
        return super.onUnbind(intent);
    }

    @Override protected void onServiceConnected() {
        super.onServiceConnected();
        if (instance == this) return;
        instance = this;
        stopped = false;
        CursorDiagnostics.record(this, "Accessibility connected");
        try {
            windows = (WindowManager) getSystemService(WINDOW_SERVICE);
            if (windows == null) throw new IllegalStateException("Window manager unavailable");
            new Thread(this::serve, "TVLink cursor receiver").start();
        } catch (RuntimeException error) {
            CursorDiagnostics.record(this, "Startup failed: " + error);
        }
    }

    private void serve() {
        try (ServerSocket listener = new ServerSocket()) {
            server = listener;
            if (stopped) return;
            listener.setReuseAddress(true);
            listener.bind(new InetSocketAddress(47834));
            javax.net.ssl.SSLContext tls = TransferTls.server(getNoBackupFilesDir());
            listening = true;
            CursorDiagnostics.record(this, "Receiver ready on port 47834");
            while (!stopped) {
                try (Socket raw = listener.accept()) {
                    client = raw;
                    if (stopped) break;
                    try (javax.net.ssl.SSLSocket encrypted = TransferTls.wrap(tls, raw, false)) {
                        client = encrypted;
                        encrypted.setSoTimeout(5000);
                        session(encrypted);
                    }
                } catch (IOException | RuntimeException error) {
                    if (!stopped) CursorDiagnostics.record(this, "Cursor connection ended: " + error);
                    // A disconnected or unpaired device cannot stop the listener.
                } finally {
                    client = null;
                    main.post(this::hidePointer);
                }
            }
        } catch (IOException | RuntimeException error) {
            CursorDiagnostics.record(this, "Receiver failed: " + error);
            android.util.Log.w("TVLink", "Cursor receiver stopped", error);
        } finally {
            listening = false;
            server = null;
        }
    }

    private void session(javax.net.ssl.SSLSocket socket) throws IOException {
        DataInputStream in = new DataInputStream(new BufferedInputStream(socket.getInputStream()));
        DataOutputStream out = new DataOutputStream(new BufferedOutputStream(socket.getOutputStream()));
        String token = TvSettings.prefs(this).getString("link_token", "");
        if (token.isEmpty()) return;
        String nonce = in.readUTF();
        if (nonce.length() > 80) return;
        String binding = TransferTls.binding(socket, false);
        String challenge = UUID.randomUUID().toString();
        out.writeUTF(LinkNetwork.sign(token, "cursor-server", binding + ":" + nonce));
        out.writeUTF(challenge);
        out.flush();
        if (!LinkNetwork.matches(LinkNetwork.sign(token, "cursor-client", binding + ":" + challenge), in.readUTF())) return;
        if (!"OK".equals(onMain("SHOW", 0, 0))) return;
        out.writeUTF("OK");
        out.flush();
        while (!stopped) {
            String command = in.readUTF();
            float dx = in.readFloat();
            float dy = in.readFloat();
            if (!LinkNetwork.matches(token, TvSettings.prefs(this).getString("link_token", ""))) return;
            if (!Float.isFinite(dx) || !Float.isFinite(dy) || Math.abs(dx) > 1 || Math.abs(dy) > 1) return;
            String result = onMain(command, dx, dy);
            out.writeUTF(result);
            out.flush();
            if (!"OK".equals(result) && !"BUSY".equals(result)) return;
        }
    }

    private String onMain(String command, float dx, float dy) throws IOException {
        FutureTask<String> task = new FutureTask<>(() -> apply(command, dx, dy));
        main.post(task);
        try {
            return task.get(2, TimeUnit.SECONDS);
        } catch (Exception error) {
            task.cancel(false);
            CursorDiagnostics.record(this, "Command " + command + " failed: " + error + " / " + error.getCause());
            throw new IOException("TV cursor did not respond", error);
        }
    }

    private String apply(String command, float dx, float dy) {
        if (stopped) return "Cursor disabled.";
        android.util.DisplayMetrics metrics = new android.util.DisplayMetrics();
        windows.getDefaultDisplay().getRealMetrics(metrics);
        if ("SHOW".equals(command)) {
            hidePointer();
            pointer = new PointerView();
            int size = Math.round(32 * metrics.density);
            position = new WindowManager.LayoutParams(size, size,
                    WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                            | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                    PixelFormat.TRANSLUCENT);
            position.gravity = Gravity.TOP | Gravity.LEFT;
            windows.addView(pointer, position);
        } else if ("MOVE".equals(command)) {
            x = Math.max(0, Math.min(1, x + dx));
            y = Math.max(0, Math.min(1, y + dy));
        } else if ("CLICK".equals(command) || "SCROLL".equals(command)) {
            if (gestureBusy) return "BUSY";
            float px = Math.max(1, Math.min(metrics.widthPixels - 2, x * (metrics.widthPixels - 1)));
            float py = Math.max(1, Math.min(metrics.heightPixels - 2, y * (metrics.heightPixels - 1)));
            Path path = new Path();
            path.moveTo(px, py);
            boolean scroll = "SCROLL".equals(command);
            if (scroll) path.lineTo(
                    Math.max(1, Math.min(metrics.widthPixels - 2, px + dx * metrics.widthPixels)),
                    Math.max(1, Math.min(metrics.heightPixels - 2, py + dy * metrics.heightPixels)));
            GestureDescription gesture = new GestureDescription.Builder()
                    .addStroke(new GestureDescription.StrokeDescription(path, 0, scroll ? 120 : 50)).build();
            gestureBusy = true;
            boolean accepted = dispatchGesture(gesture, new GestureResultCallback() {
                @Override public void onCompleted(GestureDescription value) { gestureBusy = false; }
                @Override public void onCancelled(GestureDescription value) { gestureBusy = false; }
            }, main);
            if (!accepted) {
                gestureBusy = false;
                return "TV cannot perform this gesture.";
            }
        } else if (!"PING".equals(command)) {
            return "Unsupported cursor command.";
        }
        if (pointer != null) {
            position.x = Math.round(x * (metrics.widthPixels - 1));
            position.y = Math.round(y * (metrics.heightPixels - 1));
            windows.updateViewLayout(pointer, position);
        }
        return "OK";
    }

    private void hidePointer() {
        if (pointer != null) {
            try { windows.removeView(pointer); } catch (IllegalArgumentException ignored) {}
            pointer = null;
        }
    }

    @Override public void onAccessibilityEvent(AccessibilityEvent event) {}
    @Override public void onInterrupt() {
        CursorDiagnostics.record(this, "Service interrupted");
        hidePointer();
    }

    @Override public void onDestroy() {
        CursorDiagnostics.record(this, "Service destroyed");
        listening = false;
        stopped = true;
        if (instance == this) instance = null;
        try { if (client != null) client.close(); } catch (IOException ignored) {}
        try { if (server != null) server.close(); } catch (IOException ignored) {}
        main.removeCallbacksAndMessages(null);
        hidePointer();
        super.onDestroy();
    }

    private final class PointerView extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path arrow = new Path();
        PointerView() { super(CursorService.this); }
        @Override protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            canvas.save();
            canvas.scale(getWidth() / 32f, getHeight() / 32f);
            arrow.reset();
            arrow.moveTo(1, 1);
            arrow.lineTo(1, 25);
            arrow.lineTo(8, 19);
            arrow.lineTo(13, 30);
            arrow.lineTo(18, 28);
            arrow.lineTo(13, 17);
            arrow.lineTo(23, 17);
            arrow.close();
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(Color.WHITE);
            canvas.drawPath(arrow, paint);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(1.5f);
            paint.setColor(0xff101624);
            canvas.drawPath(arrow, paint);
            canvas.restore();
        }
    }
}
