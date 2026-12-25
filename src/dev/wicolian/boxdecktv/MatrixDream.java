package dev.wicolian.boxdecktv;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.os.SystemClock;
import android.service.dreams.DreamService;
import android.view.View;

import java.util.Date;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/** Keep the registered component name so an upgrade preserves the chosen screensaver. */
public final class MatrixDream extends DreamService {
    private Rest rest;
    private ScheduledExecutorService task;
    @Override public void onAttachedToWindow() {
        super.onAttachedToWindow();
        setInteractive(false);
        setFullscreen(true);
        setScreenBright(false);
        rest=new Rest(this);
        setContentView(rest);
    }
    @Override public void onDreamingStarted() {
        super.onDreamingStarted();
        rest.active=true;
        rest.invalidate();
        SharedPreferences prefs=getSharedPreferences(Deck.PREFS,0);
        if (!Deck.paired(prefs)) return;
        task=Executors.newSingleThreadScheduledExecutor();
        task.scheduleWithFixedDelay(()->{
            try {
                Deck d=new Deck(prefs);
                Deck.Snapshot s=d.state();
                rest.status=s.stale || !d.current() ? "" : s.working+" working"+(s.waiting>0?"    "+s.waiting+" waiting":"");
            } catch (Exception offline) { rest.status=""; }
        },0,30,TimeUnit.SECONDS);
    }
    @Override public void onDreamingStopped() {
        if (task!=null) task.shutdownNow();
        rest.active=false;
        super.onDreamingStopped();
    }

    static final class Rest extends View {
        final Bitmap still;
        final Paint paint=new Paint(Paint.FILTER_BITMAP_FLAG|Paint.ANTI_ALIAS_FLAG);
        final RectF crop=new RectF();
        boolean active;
        volatile String status="";
        long minute=-1;
        String time="";
        Rest(Context context) {
            super(context);
            still=Still.read(context,"agents");
            paint.setTypeface(Typeface.createFromAsset(context.getAssets(),"fonts/Geist-Medium.ttf"));
        }
        @Override protected void onDraw(Canvas canvas) {
            long now=System.currentTimeMillis();
            if(now/60000!=minute) {
                time=android.text.format.DateFormat.getTimeFormat(getContext()).format(new Date(now));
                minute=now/60000;
            }
            drawScene(canvas,SystemClock.elapsedRealtime()/1000d);
            if(active) postInvalidateDelayed(120);
        }
        void drawScene(Canvas c,double seconds) {
            c.save();
            c.scale(getWidth()/1920f,getHeight()/1080f);
            float x=(float)Math.sin(seconds/39),y=(float)Math.cos(seconds/47);
            float zoom=1.13f+.025f*(float)Math.sin(seconds/53);
            float dx=960+80*x,dy=540+47*y;
            c.drawColor(0xff02040a);
            if(still!=null) {
                paint.setAlpha(125);
                crop.set(dx-960*zoom,dy-540*zoom,dx+960*zoom,dy+540*zoom);
                c.drawBitmap(still,null,crop,paint);
            }
            float left=118+360*(1+(float)Math.sin(seconds/31));
            float base=846+83*(float)Math.cos(seconds/19);
            paint.setColor(0x829fc4ed);
            paint.setTextSize(68);
            c.drawText(time,left,base,paint);
            paint.setTextSize(30);
            paint.setColor(0x719fc4ed);
            c.drawText(status,left,base+46,paint);
            c.restore();
        }
    }
}
