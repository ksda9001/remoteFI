package net.norns.remotecontrol;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.view.MotionEvent;
import android.view.View;

import java.util.Arrays;
import java.util.function.Consumer;

final class RemoteScreen extends View {
    private final Paint paint = new Paint(Paint.FILTER_BITMAP_FLAG);
    private final RectF fit = new RectF();
    private final float[] points = new float[Protocol.MAX_POINTS * 2];
    private final Consumer<Protocol.Touch> sender;
    private Bitmap bitmap;
    private int revision, startedRevision, pointCount;
    private long downAt;

    RemoteScreen(Context context, Consumer<Protocol.Touch> sender) {
        super(context);
        this.sender = sender;
        setBackgroundColor(0xff0f211d);
        setContentDescription("受控端实时画面");
        setClickable(true);
    }

    boolean frame(int revision, Bitmap image) {
        boolean first = bitmap == null;
        if (this.revision != revision) pointCount = 0;
        this.revision = revision;
        bitmap = image;
        invalidate();
        return first;
    }

    void clear() {
        pointCount = 0;
        bitmap = null;
        fit.setEmpty();
        invalidate();
    }

    @Override protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        if (bitmap == null) return;
        float scale = Math.min(getWidth() / (float) bitmap.getWidth(), getHeight() / (float) bitmap.getHeight());
        float w = bitmap.getWidth() * scale, h = bitmap.getHeight() * scale;
        float left = (getWidth() - w) / 2, top = (getHeight() - h) / 2;
        fit.set(left, top, left + w, top + h);
        canvas.drawBitmap(bitmap, null, fit, paint);
    }

    @Override public boolean onTouchEvent(MotionEvent event) {
        if (bitmap == null || fit.isEmpty()) return false;
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                pointCount = 0;
                if (!fit.contains(event.getX(), event.getY())) return false;
                downAt = event.getEventTime();
                startedRevision = revision;
                add(event.getX(), event.getY());
                return true;
            case MotionEvent.ACTION_MOVE:
                if (pointCount > 0) add(event.getX(), event.getY());
                return true;
            case MotionEvent.ACTION_UP:
                if (pointCount > 0 && startedRevision == revision) {
                    add(event.getX(), event.getY());
                    int duration = (int) Math.max(45, Math.min(Protocol.MAX_DURATION, event.getEventTime() - downAt));
                    sender.accept(new Protocol.Touch(startedRevision, duration, Arrays.copyOf(points, pointCount * 2)));
                    performClick();
                }
                pointCount = 0;
                return true;
            case MotionEvent.ACTION_CANCEL:
            case MotionEvent.ACTION_POINTER_DOWN:
                pointCount = 0;
                return true;
            default:
                return true;
        }
    }

    private void add(float x, float y) {
        x = Math.max(0, Math.min(1, (x - fit.left) / fit.width()));
        y = Math.max(0, Math.min(1, (y - fit.top) / fit.height()));
        if (pointCount > 0 && points[pointCount * 2 - 2] == x && points[pointCount * 2 - 1] == y) return;
        int slot = Math.min(pointCount, Protocol.MAX_POINTS - 1);
        points[slot * 2] = x;
        points[slot * 2 + 1] = y;
        pointCount = slot + 1;
    }

    @Override public boolean performClick() {
        super.performClick();
        return true;
    }
}
