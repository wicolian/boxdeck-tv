package dev.wicolian.boxdecktv;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;
import android.content.BroadcastReceiver;
import android.content.ContentResolver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.pm.ServiceInfo;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;
import android.provider.Settings;
import android.widget.Toast;

// The first sample establishes a baseline. Never toast individual work or a stale count.
public class WatchService extends Service {
    private static final int POLL_MS = 30000;
    private static final String CHANNEL = "watch";
    private final Handler main = new Handler(Looper.getMainLooper());

    private int previous = -1;
    private volatile boolean screenOn = true;
    private volatile boolean running;
    private Thread worker;
    private final BroadcastReceiver screen = new BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) {
            screenOn = Intent.ACTION_SCREEN_ON.equals(intent.getAction());
            if (screenOn && worker != null) worker.interrupt();
        }
    };

    static void start(Context c) {
        try { c.startForegroundService(new Intent(c, WatchService.class)); } catch (Exception ignored) {}
    }

    // Turns wireless debugging back on if it was turned off. Safe to call often.
    static void keepAdbOn(Context c) {
        if (c.checkSelfPermission("android.permission.WRITE_SECURE_SETTINGS") != PackageManager.PERMISSION_GRANTED) return;
        ContentResolver cr = c.getContentResolver();
        try {
            if (Settings.Global.getInt(cr, "adb_wifi_enabled", 0) != 1) Settings.Global.putInt(cr, "adb_wifi_enabled", 1);
        } catch (Exception ignored) {}
    }

    @Override
    public void onCreate() {
        super.onCreate();
        NotificationManager nm = getSystemService(NotificationManager.class);
        nm.createNotificationChannel(new NotificationChannel(CHANNEL, "Agent watch", NotificationManager.IMPORTANCE_MIN));
        Notification n = new Notification.Builder(this, CHANNEL)
                .setContentTitle("Watching your agents")
                .setSmallIcon(android.R.drawable.stat_notify_sync_noanim)
                .build();
        if (android.os.Build.VERSION.SDK_INT >= 34) startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE);
        else startForeground(1, n);
        PowerManager pm = getSystemService(PowerManager.class);
        screenOn = pm == null || pm.isInteractive();
        IntentFilter f = new IntentFilter(Intent.ACTION_SCREEN_OFF);
        f.addAction(Intent.ACTION_SCREEN_ON);
        registerReceiver(screen, f);
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (running) return START_STICKY;
        running = true;
        worker = new Thread(() -> {
            while (running) {
                keepAdbOn(this);
                try { poll(); } catch (Exception ignored) {}
                try { Thread.sleep(POLL_MS); } catch (InterruptedException e) { /* screen on: poll now */ }
            }
        }, "boxdeck-watch");
        worker.setDaemon(true);
        worker.start();
        return START_STICKY;
    }

    // Tailscale does not reconnect by itself after a restart, and Android's always-on VPN setting is
    // not honoured when set from adb. Tailscale's own automation broadcast does work, so it is sent
    // at start and whenever boxdeck can't be reached, at most every two minutes.
    private long lastConnect;
    private void connectTailscale() {
        long now = System.currentTimeMillis();
        if (now - lastConnect < 120000) return;
        lastConnect = now;
        try {
            sendBroadcast(new Intent("com.tailscale.ipn.CONNECT_VPN")
                    .setClassName("com.tailscale.ipn", "com.tailscale.ipn.IPNReceiver")
                    .addFlags(Intent.FLAG_INCLUDE_STOPPED_PACKAGES));
        } catch (Exception ignored) {}
    }

    private void poll() {
        SharedPreferences p = getSharedPreferences(Deck.PREFS, 0);
        if (!Deck.configured(p)) return;
        if (lastConnect == 0) connectTailscale();
        if (!Deck.paired(p)) { previous = -1; return; }
        Deck.Snapshot s;
        try { s = new Deck(p).state(); }
        catch (Exception e) { connectTailscale(); return; }
        if (s.stale) return;
        int before = previous;
        previous = s.waiting;
        if (screenOn && before >= 0 && previous > before && "on".equals(p.getString("alerts", "off"))) {
            String text = previous == 1 ? "1 agent needs you" : previous + " agents need you";
            main.post(() -> {
                if (screenOn && Deck.paired(p)) Toast.makeText(this, text, Toast.LENGTH_SHORT).show();
            });
        }
    }

    @Override
    public void onDestroy() {
        running = false;
        if (worker != null) worker.interrupt();
        try { unregisterReceiver(screen); } catch (Exception ignored) {}
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) { return null; }
}
