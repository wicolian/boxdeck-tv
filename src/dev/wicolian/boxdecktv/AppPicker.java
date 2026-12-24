package dev.wicolian.boxdecktv;

import android.content.Context;
import android.graphics.*;
import android.view.KeyEvent;
import android.view.View;

import java.util.List;

final class AppPicker extends View {
    interface Choice { void open(String key); }
    private final List<HomeView.App> apps;
    private final Paint p=new Paint(Paint.ANTI_ALIAS_FLAG|Paint.FILTER_BITMAP_FLAG);
    private final RectF area=new RectF();
    private final Path mask=new Path();
    private final Typeface medium,bold;
    private final Choice choice;
    private final Bitmap backdrop;
    private int selected;
    private boolean down;

    AppPicker(Context c,List<HomeView.App> list,Choice choice) {
        super(c);
        this.apps=list;
        this.choice=choice;
        backdrop=Still.read(c,"home");
        medium=Typeface.createFromAsset(c.getAssets(),"fonts/Geist-Medium.ttf");
        bold=Typeface.createFromAsset(c.getAssets(),"fonts/Geist-SemiBold.ttf");
        setFocusable(true);
        setFocusableInTouchMode(true);
        describe();
    }
    private void describe() {
        setContentDescription(apps.isEmpty()?"All apps":apps.get(selected).label);
    }
    @Override public boolean onKeyDown(int code,KeyEvent key) {
        if(apps.isEmpty()) return false;
        int next=selected;
        switch(code) {
            case KeyEvent.KEYCODE_DPAD_LEFT: next--; break;
            case KeyEvent.KEYCODE_DPAD_RIGHT: next++; break;
            case KeyEvent.KEYCODE_DPAD_UP: next-=5; break;
            case KeyEvent.KEYCODE_DPAD_DOWN:
                if((selected/5+1)*5<apps.size()) next=Math.min(selected+5,apps.size()-1);
                break;
            case KeyEvent.KEYCODE_DPAD_CENTER: case KeyEvent.KEYCODE_ENTER:
                down=true; return true;
            default: return super.onKeyDown(code,key);
        }
        if(next>=0 && next<apps.size()) { selected=next; describe(); invalidate(); }
        return true;
    }
    @Override public boolean onKeyUp(int code,KeyEvent key) {
        if (down && (code==KeyEvent.KEYCODE_ENTER || code==KeyEvent.KEYCODE_DPAD_CENTER)) {
            down=false;
            if(!key.isCanceled()) choice.open(apps.get(selected).key);
            return true;
        }
        return super.onKeyUp(code,key);
    }
    @Override protected void onDraw(Canvas c) {
        c.save();
        c.scale(getWidth()/1920f,getHeight()/1080f);
        area.set(0,0,1920,1080);
        if(backdrop!=null)c.drawBitmap(backdrop,null,area,p);
        c.drawColor(0x9901030a);
        p.setTypeface(bold);p.setTextSize(58);p.setLetterSpacing(-.025f);p.setColor(0xffeaf4ff);
        c.drawText("All apps",96,150,p);
        int first=Math.max(0,selected/5-2)*5;
        p.setTypeface(medium);p.setTextSize(28);p.setColor(0xffa8bcd5);
        String pos=(selected+1)+" / "+apps.size();
        c.drawText(pos,1824-p.measureText(pos),147,p);
        for(int i=first;i<Math.min(first+20,apps.size());i++) {
            int x=96+(i%5)*349,y=219+(i-first)/5*197;
            boolean on=i==selected;
            HomeView.App app=apps.get(i);
            area.set(x,y,x+332,y+180);
            p.setColor(on?0xff293956:0xda121d30);
            c.drawRoundRect(area,25,25,p);
            if(on) {
                c.save();c.translate(x,y);c.scale(.5f,.5f);
                p.setShader(app.light);
                c.drawRoundRect(0,0,664,360,50,50,p);
                p.setShader(null);
                c.restore();
            }
            p.setStyle(Paint.Style.STROKE);p.setStrokeWidth(1.5f);p.setColor(on?0x77c1ddff:0x22a3caff);
            c.drawRoundRect(area,25,25,p);
            p.setStyle(Paint.Style.FILL);p.setColor(0xffeaf4ff);
            area.set(x+24,y+20,x+102,y+98);
            mask.rewind();
            mask.addRoundRect(area,19,19,Path.Direction.CW);
            c.save();
            c.clipPath(mask);
            c.drawBitmap(app.icon,null,area,p);
            c.restore();
            p.setTypeface(on?bold:medium);
            p.setTextSize(31);
            p.setTextScaleX(Math.min(1,284/Math.max(1,p.measureText(app.label))));
            c.drawText(app.label,x+24,y+149,p);
            p.setTextScaleX(1);
        }
        c.restore();
    }
}
