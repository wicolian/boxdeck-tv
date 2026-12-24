package dev.wicolian.boxdecktv;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.*;
import android.graphics.drawable.Drawable;
import android.os.Build;
import android.os.SystemClock;
import android.view.View;
import android.view.animation.PathInterpolator;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

final class HomeView extends View {
    private static final int INK = 0xffeaf4ff, AMBER = 0xffffb45e, MUTED = 0xff8fa6c2;
    private static final String[] NUMBERS = {"No","One","Two","Three","Four","Five","Six","Seven","Eight","Nine","Ten","Eleven","Twelve"};
    private static final PathInterpolator MOVE = new PathInterpolator(.2f, 0, 0, 1);
    private static final PathInterpolator FLY = new PathInterpolator(.62f, 0, .16f, 1);
    private static final Shader.TileMode CLAMP = Shader.TileMode.CLAMP;

    static final class App {
        final String key, label;
        final Bitmap icon;
        final Shader light;
        Bitmap open, closed;
        App(String key, String label, Drawable image) {
            this.key = key;
            this.label = label;
            icon = Bitmap.createBitmap(96, 96, Bitmap.Config.ARGB_8888);
            float w = Math.max(1, image.getIntrinsicWidth()), h = Math.max(1, image.getIntrinsicHeight());
            float fit = 96 / Math.max(w,h);
            int dx = Math.round((96 - fit*w)/2), dy = Math.round((96 - fit*h)/2);
            image.setBounds(dx,dy,96-dx,96-dy);
            image.draw(new Canvas(icon));
            int color = tint(icon);
            light = new RadialGradient(150,372,460,new int[]{color, (color&0xffffff)|0x88000000,color&0xffffff},
                    new float[]{0,.45f,1},CLAMP);
        }

        // A saturated foreground glyph wins over a white badge or black icon background.
        private static int tint(Bitmap bitmap) {
            int[] scores = new int[24];
            float[] hsv = new float[3];
            int best = 0;
            for (int y=2; y<96; y+=4) for (int x=2; x<96; x+=4) {
                int c = bitmap.getPixel(x,y);
                if (Color.alpha(c) < 120) continue;
                Color.colorToHSV(c,hsv);
                int bin = Math.round(hsv[0]/15)%24;
                scores[bin] += (int)(100*hsv[1]*hsv[1]*hsv[2]);
                if (scores[bin]>scores[best]) best = bin;
            }
            if (scores[best]<200) return 0xff7f8b99;
            return Color.HSVToColor(new float[]{best*15,.97f,.88f});
        }
    }

    private final FilmPlayer film;
    private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final Typeface medium, bold;
    private final RectF area = new RectF();
    private final Path clip = new Path();
    private final Matrix projection = new Matrix();
    private final float[] from = new float[8], to = new float[8];
    private final Bitmap homeStill, agentsStill;
    private boolean texturesReady;
    private final ColorMatrixFilterCache filters = new ColorMatrixFilterCache();
    private final Paint raster = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final Bitmap shadow = Bitmap.createBitmap(2,360,Bitmap.Config.ARGB_8888);
    private final Shader glass = new LinearGradient(50,0,165,372,new int[]{0xc91a263a,0xd3080e1a,0xc20c182c},new float[]{0,.55f,1},CLAMP);
    private final Shader shine = new LinearGradient(0,0,0,156,0x1ac8e4ff,0x00c8e4ff,CLAMP);
    private final Shader edge = new LinearGradient(180,0,45,372,new int[]{0xb3cde8ff,0x1aaacdff,0x0daacdff,0x38aaccff},new float[]{0,.38f,.7f,1},CLAMP);
    private final Shader shade = new LinearGradient(0,720,0,1004,0x00000208,0xdc000208,CLAMP);
    private final Shader glow = new RadialGradient(0,0,1,0x61c7eaff,0x00c7eaff,CLAMP);
    private final Shader warm = new RadialGradient(0,0,1,0x98ff9734,0x00ff9734,CLAMP);
    private final Shader[] bars = {
        new LinearGradient(0,0,1,0,0xff5f9fd0,0xffe8f6ff,CLAMP),
        new LinearGradient(0,0,1,0,0xff0f3fd0,0xff4f8dff,CLAMP)
    };
    private final List<App> apps = new ArrayList<>();
    private Deck.Snapshot state;
    private int target;
    private float origin, focus, flight;
    private long moveStart, flightStart;
    private boolean agents, visible, animate, timedByFilm;
    private String time="", activity="", need="", pairing="";
    private final String[] labels = new String[2], resets = new String[2];
    private float sentenceSize = 34;
    private final Runnable clock = new Runnable() {
        @Override public void run() {
            if (!visible) return;
            time = android.text.format.DateFormat.getTimeFormat(getContext()).format(new Date());
            invalidate();
            postDelayed(this,60000-System.currentTimeMillis()%60000);
        }
    };

    HomeView(Context context, FilmPlayer film) {
        super(context);
        this.film = film;
        homeStill=Still.read(context,"home");
        agentsStill=Still.read(context,"agents");
        medium = Typeface.createFromAsset(context.getAssets(),"fonts/Geist-Medium.ttf");
        bold = Typeface.createFromAsset(context.getAssets(),"fonts/Geist-SemiBold.ttf");
        setFocusable(true);
        Canvas floor=new Canvas(shadow);
        floor.translate(0,-720);
        fill(shade,255);
        floor.drawRect(0,720,2,1080,p);
    }
    void shown(boolean show) {
        visible = show;
        removeCallbacks(clock);
        if (show) {
            animate = Build.VERSION.SDK_INT < 26 || ValueAnimator.areAnimatorsEnabled();
            clock.run();
        }
    }
    void setApps(List<App> list) {
        String old = selected();
        apps.clear();
        apps.addAll(list);
        texturesReady=false;
        for(App app : list) {
            if(app.closed==null) app.closed=layer(app,132,0);
            if(app.open==null && apps.indexOf(app)<10) app.open=layer(app,684,1);
        }
        target = Math.min(target, Math.max(0, apps.size()-1));
        for (int i=0; i<apps.size(); i++) if (apps.get(i).key.equals(old)) target = i;
        focus = origin = target;
        describe();
        invalidate();
    }
    private void describe() {
        setContentDescription(agents ? "Agents" : apps.isEmpty() ? "All apps" : apps.get(target).label);
    }
    boolean inAgents() { return agents; }
    String selected() { return apps.isEmpty() ? null : apps.get(target).key; }
    boolean move(int step) {
        if (agents) return false;
        int next = Math.max(0, target+step);
        if (next>=apps.size()) return false;
        origin=focus;
        target=next;
        moveStart=SystemClock.uptimeMillis();
        describe();
        invalidate();
        return true;
    }
    void navigate(boolean toAgents, boolean immediate) {
        agents=toAgents;
        describe();
        if (!animate || immediate) {
            flight=agents?1:0;
            flightStart=0;
            film.play(agents ? Films.AGENTS : Films.HOME);
        } else {
            timedByFilm=false;
            flightStart=film.showing()?0:SystemClock.uptimeMillis();
            film.play(agents ? Films.IN : Films.BACK);
        }
        invalidate();
    }
    void onFilm(int shot) {
        if (shot==Films.IN || shot==Films.BACK) {
            timedByFilm=true;
            flightStart=SystemClock.uptimeMillis();
        } else {
            flight=shot==Films.AGENTS?1:0;
            flightStart=0;
        }
        invalidate();
    }

    void update(Deck.Snapshot snapshot, String status, String code) {
        state=snapshot;
        pairing=code;
        activity=status;
        need="";
        if (state!=null && !state.stale) {
            int n=state.working, w=state.waiting;
            activity=number(n)+(n==1?" agent working.":" agents working.");
            if(w>0) need=" "+number(w)+(w==1?" needs you.":" need you.");
            for(int i=0;i<2;i++) {
                labels[i]=(i==0?"Claude  ":"Codex  ")+state.left[i]+"%";
                long reset=state.reset[i], delta=reset-System.currentTimeMillis();
                resets[i]= delta<=0?"":"resets "+new SimpleDateFormat(delta<86400000?"HH:mm":"EEE",Locale.getDefault()).format(new Date(reset));
            }
        }
        text(34,INK,false);
        sentenceSize=Math.min(34,34*966/Math.max(1,p.measureText(activity+need)*1.75f));
        invalidate();
    }
    private static String number(int n) { return n<NUMBERS.length?NUMBERS[n]:Integer.toString(n); }
    private static float unit(float v) { return Math.max(0,Math.min(1,v)); }

    @Override protected void onDraw(Canvas c) {
        if (!visible) return;
        long now=SystemClock.uptimeMillis();
        float step=animate?unit((now-moveStart)/460f):1;
        focus=origin+(target-origin)*MOVE.getInterpolation(step);
        float progress=flight;
        if (flightStart!=0) {
            float phase=unit((timedByFilm?film.position():now-flightStart)/1900f);
            progress=agents?phase:1-phase;
            flight=FLY.getInterpolation(progress);
            if (!timedByFilm && phase>=1) flightStart=0;
        }
        c.save();
        float z=Math.min(getWidth()/1920f,getHeight()/1080f);
        c.translate((getWidth()-1920*z)/2,(getHeight()-1080*z)/2);
        c.scale(z,z);
        if (!film.showing()) {
            Bitmap still=agents?agentsStill:homeStill;
            if (still!=null) {
                raster.setAlpha(255);
                area.set(0,0,1920,1080);
                c.drawBitmap(still,null,area,raster);
            } else c.drawColor(0xff08152a);
        }
        boolean lights=lights(c,now);
        area.set(0,720,1920,1080);
        raster.setAlpha(255);
        c.drawBitmap(shadow,null,area,raster);
        text(44,INK,false);
        c.drawText(time,96,116,p);
        if (!texturesReady && c.isHardwareAccelerated()) {
            // Prime the actual RenderThread textures before the first focus move.
            area.set(96,352,98,354);
            raster.setAlpha(1);
            for (App app:apps) {
                if (app.open!=null) c.drawBitmap(app.open,null,area,raster);
                c.drawBitmap(app.closed,null,area,raster);
            }
            texturesReady=true;
        }
        if (flight<1) {
            float x=96-148*Math.min(Math.max(0,apps.size()-8),Math.max(0,focus-4));
            for (int i=0;i<apps.size();i++) {
                float d=Math.abs(i-focus), on=unit(1-d), width=132+552*on;
                float go=MOVE.getInterpolation(unit(progress*2-d*.045f));
                if (go<.8f && x<1920 && x+width>0) plate(c,apps.get(i),x,width,on,go);
                x+=width+16;
            }
        }
        if (!pairing.isEmpty()) {
            text(32,INK,false);
            c.drawText("Code on TV",96,764,p);
            text(84,INK,true);
            p.setLetterSpacing(.075f);
            c.drawText(pairing,96,856,p);
            text(34,INK,false);
            c.drawText("On your phone, open Settings and choose Pair a TV.",96,930,p);
            c.drawText("Enter the code and fill in Name this TV. Choose Pair TV.",96,982,p);
        }
        text(sentenceSize*(1+flight*.75f),INK,false);
        float y=1000-7*flight;
        c.drawText(activity,96,y,p);
        p.setColor(AMBER);
        c.drawText(need,96+p.measureText(activity),y,p);
        if (state!=null && !state.stale) {
            for (int i=0;i<2;i++) if(state.left[i]>=0) drawLimit(c,i,1108+386*i);
        }
        c.restore();
        if (step<1 || flightStart!=0) postInvalidateOnAnimation();
        else if (lights && animate) postInvalidateDelayed(agents?33:66);
    }

    private void plate(Canvas c, App app, float x, float width, float on, float go) {
        float opacity=1-1.25f*go, top=352+70*go;
        double angle=Math.toRadians(-20*(1-on)-34*go);
        for (int i=0;i<4;i++) {
            float u=(i==0||i==3)?0:width, v=i<2?0:372;
            from[2*i]=u; from[2*i+1]=v;
            float depth=(float)(-(u-width/2)*Math.sin(angle))-520*go;
            float scale=2200/(2200-depth);
            to[2*i]=960+((float)((u-width/2)*Math.cos(angle))+x+width/2-120*go-960)*scale;
            to[2*i+1]=432+(top+v-432)*scale;
        }
        c.save();
        projection.setPolyToPoly(from,0,to,0,4);
        c.concat(projection);
        area.set(0,0,width,372);
        if (on < 1) {
            raster.setAlpha((int)(255*opacity*(1-on)));
            c.drawBitmap(app.closed,null,area,raster);
        }
        if (on > 0) {
            if(app.open==null) app.open=layer(app,684,1);
            area.set(0,0,width,372);
            raster.setAlpha((int)(255*opacity*on));
            c.drawBitmap(app.open,null,area,raster);
        }
        c.restore();
    }

    private Bitmap layer(App app,int width,float on) {
        Bitmap result=Bitmap.createBitmap(width,372,Bitmap.Config.ARGB_8888);
        Canvas c=new Canvas(result);
        float opacity=1;
        area.set(0,0,width,372);
        clip.rewind();
        clip.addRoundRect(area,30,30,Path.Direction.CW);
        c.save();
        c.clipPath(clip);
        fill(glass,(int)(255*opacity));
        c.drawRect(area,p);
        if (on>0) {
            fill(app.light,(int)(235*on*opacity));
            c.drawRect(area,p);
        }
        fill(shine,(int)(255*opacity));
        c.drawRect(area,p);
        float left=24+16*on, bottom=344-12*on;
        area.set(left,bottom-84,left+84,bottom);
        p.setShader(null);
        p.setColor(Color.WHITE);
        p.setAlpha((int)((.82f+.18f*on)*opacity*255));
        p.setColorFilter(filters.values[Math.round(20*on)]);
        clip.rewind();
        clip.addRoundRect(area,20,20,Path.Direction.CW);
        c.save();
        c.clipPath(clip);
        c.drawBitmap(app.icon,null,area,p);
        c.restore();
        p.setColorFilter(null);
        if (on>.55f) {
            text(60,INK,true);
            float factor=Math.min(1,485/Math.max(1,p.measureText(app.label)));
            p.setTextSize(60*factor);
            p.setAlpha((int)(unit(on*2.2f-1.2f)*opacity*255));
            c.drawText(app.label,158,311,p);
        }
        c.restore();
        fill(edge,(int)(255*opacity*(.62f+.38f*on)));
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(1.5f);
        area.set(.75f,.75f,width-.75f,371.25f);
        c.drawRoundRect(area,30,30,p);
        result.prepareToDraw();
        return result;
    }

    private boolean lights(Canvas c,long now) {
        if (state==null || state.stale) return false;
        float[] a=film.positions(state.version);
        if (a==null) return false;
        boolean any=false, tagged=false;
        for(int i=0;i<a.length/3;i++){
            int type=state.lights[i];
            if(type==0) continue;
            any=true;
            float x=a[3*i],y=a[3*i+1],z=a[3*i+2];
            float size=(float)((26+46*z)*(1+.08*Math.sin(now*.002+i)));
            boolean ask=type==2;
            if(ask) size*=1.65f;
            c.save();c.translate(x,y);c.scale(size,size);
            fill(ask?warm:glow,(int)(100+155*flight));
            c.drawCircle(0,0,1,p);
            c.restore();
            fill(null,255);p.setColor(ask?0xffffdc97:Color.WHITE);
            c.drawCircle(x,y,2+4*z,p);
            if (ask && !tagged && flight>.93f && x>96 && x<1770 && y>100 && y<930) {
                tagged=true;
                float tx=x>1460?x-327:x+150,ty=y<258?y+150:y-150;
                text(30,AMBER,true);
                p.setAlpha((int)(255*unit((flight-.93f)/.07f)));
                p.setStrokeWidth(1.5f);
                c.drawLine(x,y,tx>x?tx-12:tx+165,ty-7,p);
                c.drawText("Needs you",tx,ty,p);
            }
        }
        return any;
    }

    private void drawLimit(Canvas c,int i,int x) {
        int percent=state.left[i];
        text(26,INK,false);
        c.drawText(labels[i],x,980,p);
        p.setColor(MUTED);
        c.drawText(resets[i],x+330-p.measureText(resets[i]),980,p);
        p.setColor(0x2996bef0);
        area.set(x,1002,x+330,1008);
        c.drawRoundRect(area,3,3,p);
        if (percent<=0) return;
        c.save();c.translate(x,1002);
        float w=3.3f*percent;
        c.scale(w,1);
        if(percent<15) p.setColor(AMBER);
        else fill(bars[i],255);
        c.drawRoundRect(0,0,1,6,3/w,3,p);
        c.restore();
    }

    private void fill(Shader shader,int alpha) {
        p.setStyle(Paint.Style.FILL); p.setShader(shader); p.setColor(Color.WHITE); p.setAlpha(alpha);
    }
    private void text(float size,int color,boolean heavy) {
        fill(null,255);
        p.setColor(color);p.setTypeface(heavy?bold:medium);p.setTextSize(size);p.setLetterSpacing(heavy?-.035f:-.02f);
    }
    private static final class ColorMatrixFilterCache {
        final ColorMatrixColorFilter[] values = new ColorMatrixColorFilter[21];
        ColorMatrixFilterCache() {
            for(int i=0;i<values.length;i++) {
                float k=i/20f, level=.72f+.28f*k;
                ColorMatrix m=new ColorMatrix();
                m.setSaturation(k);
                ColorMatrix dim=new ColorMatrix();
                dim.setScale(level,level,level,1);
                m.postConcat(dim);
                values[i]=new ColorMatrixColorFilter(m);
            }
        }
    }
}
