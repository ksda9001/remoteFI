package net.norns.remotecontrol;

import android.app.Activity;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.accessibilityservice.AccessibilityService.GestureResultCallback;
import android.accessibilityservice.GestureDescription;
import android.content.Intent;
import android.media.projection.MediaProjection;
import android.media.projection.MediaProjectionManager;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.util.Log;

import java.time.Duration;
import java.util.Collections;
import java.util.List;

public final class ShareService extends Service implements ShareServer.Host {
    static final String CONTROL_PREFS = "shared-control";
    static final String ARBITRATION = "arbitration";
    static final String START = "start";
    static final String STOP = "stop";
    static ShareService current;
    static Runnable onUiChanged;
    static String lastStop;
    private static final int NOTIFICATION = 77;

    private final Handler main = new Handler(Looper.getMainLooper());
    private ShareServer server;
    private ScreenCapture capture;
    SharedInputGate gate;
    private long gestureId;

    @Override public IBinder onBind(Intent intent) { return null; }

    @Override public int onStartCommand(Intent intent, int flags, int id) {
        if (intent == null || STOP.equals(intent.getAction())) {
            stopSharing("已停止分享");
            return START_NOT_STICKY;
        }
        if (capture != null) return START_NOT_STICKY;
        lastStop = null;
        if (TouchService.current == null) {
            stopSharing("请先启用手势辅助服务");
            return START_NOT_STICKY;
        }
        String ip = intent.getStringExtra("address");
        if (ip == null || !Protocol.localAddresses().contains(ip)) {
            stopSharing("所选私网地址已断开");
            return START_NOT_STICKY;
        }
        try {
            startForeground(NOTIFICATION, notification("正在分享屏幕 · 0 台已授权"));
            MediaProjectionManager manager = getSystemService(MediaProjectionManager.class);
            MediaProjection projection = manager.getMediaProjection(Activity.RESULT_OK, intent.getParcelableExtra("consent"));
            if (projection == null) throw new IllegalStateException("Screen consent missing");
            gate = new SharedInputGate(Duration.ofSeconds(8), System::nanoTime,
                    getSharedPreferences(CONTROL_PREFS, MODE_PRIVATE).getBoolean(ARBITRATION, true));
            server = new ShareServer(main, this, ip);
            capture = new ScreenCapture(this, projection, main, server::frame,
                    () -> stopSharing("系统已停止分享"));
            capture.start();
            current = this;
            server.start();
            refreshUi();
        } catch (RuntimeException error) {
            Log.w("SharedControl", "Could not start MediaProjection", error);
            stopSharing("无法开始分享，请重新确认录屏权限");
        }
        return START_NOT_STICKY;
    }

    String invitation() {
        return server == null ? null : server.invitation;
    }

    List<ShareServer.Peer> peers() {
        return server == null ? Collections.emptyList() : server.visiblePeers();
    }

    void approve(ShareServer.Peer peer) {
        if (current == this && peers().contains(peer) && !peer.approved && gate.approve(peer.id)) {
            peer.approved = true;
            peer.signal();
            changed();
        }
    }

    void revoke(ShareServer.Peer peer) {
        if (gate != null) gate.revoke(peer.id);
        peer.close();
        changed();
    }

    void setArbitration(boolean enabled) {
        gate.setArbitration(enabled);
        getSharedPreferences(CONTROL_PREFS, MODE_PRIVATE).edit().putBoolean(ARBITRATION, enabled).apply();
        refreshUi();
    }

    @Override public void gesture(ShareServer.Peer peer, Protocol.Touch event) {
        TouchService accessibility = TouchService.current;
        if (capture == null || gate == null || accessibility == null || !peer.approved || peer.closed) return;
        if (ControlActivity.hostControlsVisible) {
            peer.result(Protocol.REJECTED);
            return;
        }
        if (event.revision != capture.revision()) {
            peer.result(Protocol.STALE_VIEW);
            return;
        }
        long token = ++gestureId;
        SharedInputGate.Decision decision = gate.begin(peer.id, token);
        if (decision != SharedInputGate.Decision.ACCEPT) {
            peer.result(decision == SharedInputGate.Decision.BUSY ? Protocol.BUSY : Protocol.REJECTED);
            if (decision == SharedInputGate.Decision.EXPIRED) stopSharing("系统没有返回手势结果，分享已停止");
            return;
        }
        SharedInputGate active = gate;
        Runnable timeout = () -> {
            if (gate == active && active.isInFlight(token)) stopSharing("系统没有返回手势结果，分享已停止");
        };
        main.postDelayed(timeout, 8000);
        GestureResultCallback callback = new GestureResultCallback() {
            @Override public void onCompleted(GestureDescription description) {
                finish(Protocol.ACCEPTED);
            }

            @Override public void onCancelled(GestureDescription description) {
                finish(Protocol.CANCELED);
            }

            private void finish(int result) {
                main.removeCallbacks(timeout);
                finishGesture(active, token, peer, result);
            }
        };
        try {
            if (accessibility.dispatch(event, capture.width, capture.height, callback)) return;
        } catch (RuntimeException error) {
            Log.w("SharedControl", "Could not send gesture to Android", error);
        }
        main.removeCallbacks(timeout);
        finishGesture(active, token, peer, Protocol.REJECTED);
    }

    private void finishGesture(SharedInputGate active, long token, ShareServer.Peer peer, int result) {
        boolean previous = active.arbitration();
        active.finish(token);
        if (gate == active) {
            peer.result(result);
            if (previous != active.arbitration()) refreshUi();
        }
    }

    @Override public void changed() {
        if (current != this) return;
        int approved = 0;
        int waiting = 0;
        for (ShareServer.Peer peer : peers()) {
            if (peer.approved) approved++;
            else waiting++;
        }
        String text = "正在分享屏幕 · " + approved + " 台已授权";
        if (waiting > 0) text += " · " + waiting + " 台待批准";
        getSystemService(NotificationManager.class).notify(NOTIFICATION, notification(text));
        refreshUi();
    }

    @Override public void disconnected(ShareServer.Peer peer) {
        if (gate != null) gate.revoke(peer.id);
        changed();
    }

    @Override public void failed(ShareServer source, String reason) {
        if (server == source) stopSharing(reason);
    }

    private Notification notification(String message) {
        NotificationManager notifications = getSystemService(NotificationManager.class);
        notifications.createNotificationChannel(new NotificationChannel("sharing", "屏幕分享",
                NotificationManager.IMPORTANCE_LOW));
        PendingIntent open = PendingIntent.getActivity(this, 1,
                new Intent(this, ControlActivity.class).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
                PendingIntent.FLAG_IMMUTABLE);
        PendingIntent stop = PendingIntent.getService(this, 2,
                new Intent(this, ShareService.class).setAction(STOP), PendingIntent.FLAG_IMMUTABLE);
        return new Notification.Builder(this, "sharing")
                .setSmallIcon(android.R.drawable.ic_menu_view)
                .setContentTitle("安卓双控")
                .setContentText(message)
                .setContentIntent(open)
                .setOngoing(true)
                .setVisibility(Notification.VISIBILITY_PRIVATE)
                .addAction(new Notification.Action.Builder(null, "停止分享", stop).build())
                .build();
    }

    void stopSharing(String reason) {
        lastStop = reason;
        tearDown();
        stopForeground(STOP_FOREGROUND_REMOVE);
        stopSelf();
        refreshUi();
    }

    @Override public void onDestroy() {
        tearDown();
        refreshUi();
        super.onDestroy();
    }

    private void tearDown() {
        if (current == this) current = null;
        if (gate != null) gate.stop();
        gate = null;
        ShareServer previousServer = server;
        server = null;
        if (previousServer != null) previousServer.close();
        ScreenCapture previousCapture = capture;
        capture = null;
        if (previousCapture != null) previousCapture.close();
    }

    static void refreshUi() {
        if (onUiChanged != null) onUiChanged.run();
    }
}
