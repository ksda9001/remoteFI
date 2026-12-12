package net.norns.controlfixture;

import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.os.Bundle;
import android.util.Log;
import android.view.MotionEvent;
import android.view.View;
import android.widget.TextView;

public final class TouchFixture extends Activity {
    private static final int[] COLORS = {0xff247491, 0xffa26228, 0xff4b8957, 0xff794c93};
    private boolean readInvitation;

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        readInvitation = getIntent().getBooleanExtra("readInvitation", false);
        TextView screen = new TextView(this);
        screen.setGravity(android.view.Gravity.CENTER);
        screen.setTextColor(0xffffffff);
        screen.setTextSize(26);
        screen.setText("Gesture fixture");
        screen.setBackgroundColor(COLORS[0]);
        setContentView(screen);
        screen.setOnTouchListener(new View.OnTouchListener() {
            int gestures;

            @Override public boolean onTouch(View view, MotionEvent event) {
                switch (event.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        gestures++;
                        screen.setBackgroundColor(COLORS[gestures % COLORS.length]);
                        log("DOWN", event);
                        break;
                    case MotionEvent.ACTION_UP:
                        log("UP", event);
                        break;
                    case MotionEvent.ACTION_CANCEL:
                        log("CANCEL", event);
                        break;
                    default:
                }
                return true;
            }

            private void log(String kind, MotionEvent event) {
                Log.i("TouchFixture", kind + " " + gestures + " " + event.getX() + " " + event.getY());
                screen.setText(kind + " " + gestures);
            }
        });
    }

    @Override public void onWindowFocusChanged(boolean focus) {
        super.onWindowFocusChanged(focus);
        if (!focus || !readInvitation) return;
        readInvitation = false;
        ClipData clip = getSystemService(ClipboardManager.class).getPrimaryClip();
        if (clip != null) {
            CharSequence data = clip.getItemAt(0).getText();
            if (data != null && data.toString().startsWith("rca1/")) Log.i("RcaTestInvitation", data.toString());
        }
    }
}
