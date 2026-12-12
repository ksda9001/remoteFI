package net.norns.remotecontrol;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.GestureDescription;
import android.graphics.Path;
import android.view.accessibility.AccessibilityEvent;

public final class TouchService extends AccessibilityService {
    static TouchService current;

    @Override protected void onServiceConnected() {
        android.util.Log.i("SharedControl", "Accessibility gesture service ready");
        current = this;
        ShareService.refreshUi();
    }

    @Override public void onDestroy() {
        if (current == this) {
            current = null;
            if (ShareService.current != null) ShareService.current.stopSharing("手势服务已关闭");
            ShareService.refreshUi();
        }
        super.onDestroy();
    }

    @Override public void onAccessibilityEvent(AccessibilityEvent event) {}
    @Override public void onInterrupt() {}

    boolean dispatch(Protocol.Touch touch, int width, int height, GestureResultCallback callback) {
        Path path = new Path();
        path.moveTo(touch.points[0] * (width - 1), touch.points[1] * (height - 1));
        for (int i = 2; i < touch.points.length; i += 2) {
            path.lineTo(touch.points[i] * (width - 1), touch.points[i + 1] * (height - 1));
        }
        GestureDescription stroke = new GestureDescription.Builder()
                .addStroke(new GestureDescription.StrokeDescription(path, 0, touch.millis))
                .build();
        return dispatchGesture(stroke, callback, null);
    }
}
