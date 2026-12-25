package dev.wicolian.boxdecktv;

import android.accessibilityservice.AccessibilityService;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.view.InputDevice;
import android.view.KeyEvent;
import android.view.accessibility.AccessibilityEvent;

/** No window access, accessibility events, logging or synthetic key events. */
public final class RemoteButtons extends AccessibilityService {
    static final String APPS = "dev.wicolian.boxdecktv.APPS";
    static final String AGENTS = "dev.wicolian.boxdecktv.AGENTS";
    static final String TUNER = "dev.wicolian.boxdecktv.TUNER";
    private int captured = -1;

    @Override protected boolean onKeyEvent(KeyEvent key) {
        // The three streaming keys share a scan code. Other keyboards use these codes for games.
        String target;
        switch (key.getKeyCode()) {
            case KeyEvent.KEYCODE_BUTTON_3: target = "com.google.android.youtube.tv"; break;
            case KeyEvent.KEYCODE_BUTTON_4: target = "com.netflix.ninja"; break;
            case KeyEvent.KEYCODE_BUTTON_8: target = "com.amazon.amazonvideo.livingroom"; break;
            case KeyEvent.KEYCODE_BUTTON_11: target = "org.videolan.vlc"; break;
            case KeyEvent.KEYCODE_ALL_APPS: target = APPS; break;
            case KeyEvent.KEYCODE_PROFILE_SWITCH: target = AGENTS; break;
            case KeyEvent.KEYCODE_FEATURED_APP_1: target = TUNER; break;
            default: return false;
        }
        InputDevice device = key.getDevice();
        if (device == null || !"RC-625G Keyboard".equals(device.getName())) return false;
        if (key.getAction() == KeyEvent.ACTION_UP) {
            if (captured != key.getKeyCode()) return false;
            captured = -1;
            return true;
        }
        if (key.getAction() != KeyEvent.ACTION_DOWN) return false;
        if (key.getRepeatCount() > 0) return captured == key.getKeyCode();
        captured = -1;
        try {
            Intent intent;
            if (target.equals(APPS) || target.equals(AGENTS) || target.equals(TUNER)) {
                intent = new Intent(this, MainActivity.class).setAction(target);
            } else {
                PackageManager pm = getPackageManager();
                intent = pm.getLeanbackLaunchIntentForPackage(target);
                if (intent == null) intent = pm.getLaunchIntentForPackage(target);
                if (intent == null) return false;
            }
            startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            captured = key.getKeyCode();
            return true;
        } catch (RuntimeException unavailable) {
            return false;
        }
    }

    @Override public void onInterrupt() { captured = -1; }
    @Override public void onAccessibilityEvent(AccessibilityEvent ignored) {}
}
