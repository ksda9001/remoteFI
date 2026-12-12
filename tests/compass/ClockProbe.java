package lab.compass.link;
import android.app.Activity;
import android.os.Bundle;
import android.view.View;
import android.graphics.*;
import java.util.Locale;

public final class ClockProbe extends Activity {
  @Override public void onCreate(Bundle state) {
    super.onCreate(state);
    getWindow().getDecorView().setSystemUiVisibility(5894);
    getWindow().addFlags(128);
    setContentView(new View(this) {
      final Paint paint = new Paint();
      protected void onDraw(Canvas c) {
        long time=System.currentTimeMillis();
        int stamp=(int)time;
        float stride=getWidth()/36f;
        c.drawColor(Color.rgb(25,55,85));
        paint.setColor(Color.WHITE);
        paint.setTextSize(44);
        paint.setTextAlign(Paint.Align.CENTER);
        c.drawText(String.format(Locale.US,"%.3f",time%1000000/1000.),getWidth()/2,getHeight()*.32f,paint);
        for(int i=0;i<36;i++) {
          boolean bit=i==0 || i==35 || (i>=2 && i<34 && ((stamp >>> (i-2))&1)!=0);
          paint.setColor(bit? Color.WHITE : Color.BLACK);
          c.drawRect(i*stride,getHeight()*.37f,(i+1)*stride,getHeight()*.43f,paint);
          paint.setColor(bit? Color.BLACK : Color.WHITE);
          c.drawRect(i*stride,getHeight()*.57f,(i+1)*stride,getHeight()*.63f,paint);
        }
        postInvalidateDelayed(50);
      }
    });
  }
}
