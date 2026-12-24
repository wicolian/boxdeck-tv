package dev.wicolian.boxdecktv;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.media.tv.TvInputInfo;
import android.os.Bundle;
import android.os.Handler;
import android.os.SystemClock;
import android.provider.Settings;
import android.view.KeyEvent;
import android.widget.FrameLayout;
import android.widget.Toast;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.TreeMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public final class MainActivity extends Activity implements FilmPlayer.Listener {
    private static final String ALL = "all-apps";
    private SharedPreferences prefs;
    private FilmPlayer player;
    private HomeView home;
    private FrameLayout page;
    private AppPicker picker;
    private AlertDialog menu;
    private final Handler main = new Handler();
    private final ExecutorService feed = Executors.newSingleThreadExecutor();
    private final ExecutorService loader = Executors.newSingleThreadExecutor();
    private volatile boolean visible, interactive;
    private volatile long lastInput;
    private volatile int generation;
    private boolean downloading, reading, opened, held;
    private long checkAfter;
    private String pending, pairingTicket, pairingCode = "", lastOrigin;
    private int keyboardDown;
    private Films films;
    private Deck.Snapshot snapshot;

    @Override protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        prefs = getSharedPreferences(Deck.PREFS, 0);
        WatchService.keepAdbOn(this);
        WatchService.start(this);
        page = new FrameLayout(this);
        page.setBackgroundColor(0xff030712);
        player = new FilmPlayer(this, this);
        home = new HomeView(this, player);
        page.addView(player, -1, -1);
        page.addView(home, -1, -1);
        setContentView(page);
        home.requestFocus();
        pending = getIntent().getAction();
    }

    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        if (menu != null) menu.dismiss();
        closePicker();
        lastInput=SystemClock.elapsedRealtime();
        if (intent.hasCategory(Intent.CATEGORY_HOME)) {
            if (hasWindowFocus() && visible) navigate(!home.inAgents(), false);
            else navigate(false, true);
        } else {
            pending = intent.getAction();
            if (visible) handleShortcut();
        }
    }

    private void handleShortcut() {
        String action = pending;
        pending = null;
        if (RemoteButtons.AGENTS.equals(action)) navigate(true, false);
        if (RemoteButtons.APPS.equals(action)) allApps();
        if (RemoteButtons.TUNER.equals(action)) {
            for (String pkg : new String[]{"com.cltv.hybrid", "com.android.tv", "com.realtek.dtv", "com.realtek.tv", "com.droidlogic.android.tv"}) {
                Intent tv = LibraryActivity.launchIntent(getPackageManager(),pkg);
                if (tv != null && launch(tv)) return;
            }
            inputs();
        }
    }

    @Override protected void onStart() {
        super.onStart();
        visible = true;
        lastInput = SystemClock.elapsedRealtime();
        int epoch = ++generation;
        player.resume();
        home.shown(true);
        if (opened) navigate(false, true);
        opened = true;
        if (!prefs.getString(Deck.ORIGIN, "").equals(lastOrigin)) clearDisplay();
        home.setApps(apps());
        loadStored(epoch, true);
        refresh();
        home.post(this::handleShortcut);
    }
    @Override protected void onStop() {
        visible = interactive = false;
        generation++;
        main.removeCallbacksAndMessages(null);
        reading = downloading = false;
        keyboardDown = 0;
        pairingTicket = null;
        pairingCode = "";
        closePicker();
        home.shown(false);
        player.pause();
        super.onStop();
    }
    @Override protected void onDestroy() {
        feed.shutdownNow();
        loader.shutdownNow();
        if (menu != null) menu.dismiss();
        super.onDestroy();
    }
    @Override public void onWindowFocusChanged(boolean focus) {
        super.onWindowFocusChanged(focus);
        interactive = focus;
        if (!focus) keyboardDown=0;
    }

    private void clearDisplay() {
        lastOrigin = prefs.getString(Deck.ORIGIN, "");
        pairingTicket = null;
        pairingCode = "";
        snapshot = null;
        films = null;
        checkAfter = 0;
        player.setFilms(null);
        home.update(null,"","");
    }

    private void loadStored(int epoch, boolean fallback) {
        String version = prefs.getString(Films.CURRENT,"");
        if (version.isEmpty() || films!=null && films.version.equals(version) || !Deck.paired(prefs)) return;
        loader.execute(() -> {
            Films set = Films.load(this,version);
            main.post(() -> {
                if (generation!=epoch || !Deck.paired(prefs) || !version.equals(prefs.getString(Films.CURRENT,""))) return;
                if (set==null) {
                    if (fallback) rollback(version);
                    return;
                }
                films=set;
                player.setFilms(set);
            });
        });
    }
    @Override public void started(int shot) { home.onFilm(shot); }
    @Override public void failed(Films set) {
        if (set==null) return;
        rollback(set.version);
        home.navigate(home.inAgents(), true);
    }
    private void rollback(String bad) {
        if (!bad.equals(prefs.getString(Films.CURRENT,""))) return;
        String previous = prefs.getString(Films.PREVIOUS,"");
        prefs.edit().remove(Films.PREVIOUS).putString(Films.CURRENT,previous).apply();
        checkAfter = SystemClock.elapsedRealtime()+3600000;
        films=null;
        loadStored(generation, false);
    }

    private boolean idle(int epoch) {
        return visible && interactive && epoch==generation && SystemClock.elapsedRealtime()-lastInput>=30000;
    }
    private void updateFilms(Deck d, int epoch, String version) {
        long now = SystemClock.elapsedRealtime();
        if (downloading || now<checkAfter || !idle(epoch) || !Films.VERSION.matcher(version).matches()
                || version.equals(prefs.getString(Films.CURRENT,""))) return;
        downloading = true;
        loader.execute(() -> {
            Films update = null;
            try { update=Films.update(this,prefs,d,version,()->idle(epoch)); }
            catch (Exception unavailable) { /* Keep the last complete generation. */ }
            final Films result=update;
            main.post(() -> {
                if (epoch!=generation) return;
                downloading=false;
                if (!d.current()) return;
                if (result==null) { checkAfter=SystemClock.elapsedRealtime()+60000; return; }
                films=result;
                player.setFilms(result);
            });
        });
    }

    private final Runnable refreshTask=this::refresh;
    private void refresh() {
        main.removeCallbacks(refreshTask);
        if (!visible || reading) return;
        if (!prefs.getString(Deck.ORIGIN, "").equals(lastOrigin)) clearDisplay();
        if (!Deck.paired(prefs) && (films!=null || snapshot!=null)) clearDisplay();
        if (!Deck.configured(prefs) || !Deck.paired(prefs) && !home.inAgents()) {
            home.update(null,home.inAgents()?"Set the display address to connect.":"","");
            main.postDelayed(refreshTask,5000);
            return;
        }
        reading=true;
        final Deck d=new Deck(prefs);
        final int epoch=generation;
        final String ticket=pairingTicket;
        final boolean paired=Deck.paired(prefs);
        feed.execute(() -> {
            try {
                if (paired) {
                    Deck.Snapshot state=d.state();
                    main.post(() -> {
                        if (generation!=epoch || !d.current()) return;
                        pairingTicket=null;
                        pairingCode="";
                        if (films!=null) player.setFilms(films);
                        snapshot=state;
                        home.update(state,state.stale?"Waiting for a fresh update.":"","");
                        updateFilms(d,epoch,state.version);
                    });
                } else if (ticket==null) {
                    JSONObject pair=d.begin();
                    String next=pair.getString("ticket"), code=pair.getString("code");
                    if (!code.matches("[A-Z0-9]{6}")) throw new java.io.IOException();
                    main.post(() -> {
                        if (generation!=epoch || !d.current() || !home.inAgents()) return;
                        pairingTicket=next;
                        pairingCode=code;
                        home.update(null,"",code);
                    });
                } else {
                    String result=d.poll(ticket);
                    main.post(() -> {
                        if (generation!=epoch || !home.inAgents()) return;
                        if (!result.equals("pending")) {
                            pairingTicket=null;
                            pairingCode="";
                            home.update(null,result.equals("paired")?"Connected.":"Getting a new code.","");
                        }
                    });
                }
            } catch (Exception unavailable) {
                main.post(() -> {
                    if (generation!=epoch) return;
                    if(!Deck.paired(prefs)) clearDisplay();
                    snapshot=null;
                    player.setFilms(null);
                    home.update(null,"Waiting for boxdeck.","");
                });
            } finally {
                main.post(() -> {
                    if (generation!=epoch) return;
                    reading=false;
                    if (visible) main.postDelayed(refreshTask,
                            ticket!=null && pairingTicket==null ? 0 : pairingTicket==null ? 5000 : 3000);
                });
            }
        });
    }
    private void navigate(boolean agents,boolean immediate) {
        if (home.inAgents()==agents && !immediate) return;
        lastInput=SystemClock.elapsedRealtime();
        home.navigate(agents,immediate);
        if (!agents && !pairingCode.isEmpty()) home.update(snapshot,"","");
        if (agents && !pairingCode.isEmpty()) home.update(null,"",pairingCode);
        refresh();
    }

    private List<HomeView.App> apps() {
        PackageManager pm=getPackageManager();
        List<HomeView.App> list=new ArrayList<>();
        for (String pkg:LibraryActivity.appList(this,pm)) {
            try {
                String label=pm.getApplicationLabel(pm.getApplicationInfo(pkg,0)).toString();
                list.add(new HomeView.App(pkg,label,pm.getApplicationIcon(pkg)));
            } catch (PackageManager.NameNotFoundException removed) { /* Rebuilt on return. */ }
        }
        if (list.isEmpty()) list.add(new HomeView.App(ALL,"All apps",getDrawable(android.R.drawable.ic_dialog_dialer)));
        return list;
    }

    @Override public boolean dispatchKeyEvent(KeyEvent key) {
        lastInput=SystemClock.elapsedRealtime();
        if (picker!=null) return super.dispatchKeyEvent(key);
        int code=key.getKeyCode();
        boolean ok=code==KeyEvent.KEYCODE_DPAD_CENTER || code==KeyEvent.KEYCODE_ENTER || code==KeyEvent.KEYCODE_NUMPAD_ENTER;
        if (ok) {
            if (key.getAction()==KeyEvent.ACTION_DOWN) {
                if (key.getRepeatCount()==0) { keyboardDown=code; held=false; }
                else if (!held && keyboardDown==code && key.isLongPress()) { held=true; showMenu(); }
            } else if (key.getAction()==KeyEvent.ACTION_UP && keyboardDown==code) {
                keyboardDown=0;
                if (!held && !key.isCanceled()) {
                    if (home.inAgents()) navigate(false,false);
                    else openApp(home.selected());
                }
            }
            return true;
        }
        if (key.getAction()!=KeyEvent.ACTION_DOWN) return super.dispatchKeyEvent(key);
        switch(code) {
            case KeyEvent.KEYCODE_DPAD_RIGHT:
                if(!home.inAgents() && !home.move(1) && key.getRepeatCount()==0) navigate(true,false);
                return true;
            case KeyEvent.KEYCODE_DPAD_LEFT:
                if (home.inAgents()) navigate(false,false); else home.move(-1);
                return true;
            case KeyEvent.KEYCODE_DPAD_UP:
            case KeyEvent.KEYCODE_MENU:
                if (key.getRepeatCount()==0) showMenu();
                return true;
            case KeyEvent.KEYCODE_DPAD_DOWN:
                if (key.getRepeatCount()==0) inputs();
                return true;
            default: return super.dispatchKeyEvent(key);
        }
    }

    @Override public void onBackPressed() {
        if (picker!=null) closePicker();
        else if (home.inAgents()) navigate(false,false);
    }
    private void closePicker() {
        if (picker==null) return;
        page.removeView(picker);
        picker=null;
        home.setVisibility(android.view.View.VISIBLE);
        home.requestFocus();
    }
    private void showMenu() {
        choose("boxdeck",Arrays.asList("All apps","Inputs","Manage apps","TV settings",home.inAgents()?"TV":"Agents"),i->{
            if (i==0) allApps();
            else if (i==1) inputs();
            else if (i==2) launch(new Intent(this,LibraryActivity.class));
            else if (i==3) launch(new Intent(Settings.ACTION_SETTINGS));
            else navigate(!home.inAgents(),false);
        });
    }
    private void inputs() {
        List<TvInputInfo> inputs=LibraryActivity.hdmiInputs(this);
        if (inputs.isEmpty()) { launch(new Intent(Settings.ACTION_SETTINGS)); return; }
        List<String> names=new ArrayList<>();
        for (TvInputInfo input:inputs) names.add(LibraryActivity.inputLabel(this,input));
        choose("Inputs",names,i->LibraryActivity.openInput(this,inputs.get(i).getId()));
    }
    private void allApps() {
        PackageManager pm=getPackageManager();
        TreeMap<String,String> apps=new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        for (String category:new String[]{Intent.CATEGORY_LEANBACK_LAUNCHER,Intent.CATEGORY_LAUNCHER}) {
            for (ResolveInfo ri:pm.queryIntentActivities(new Intent(Intent.ACTION_MAIN).addCategory(category),0)) {
                String pkg=ri.activityInfo.packageName;
                if (!pkg.equals(getPackageName()) && !apps.containsValue(pkg)) apps.put(ri.loadLabel(pm).toString(),pkg);
            }
        }
        List<HomeView.App> choices=new ArrayList<>();
        for (String label:apps.keySet()) {
            String pkg=apps.get(label);
            try { choices.add(new HomeView.App(pkg,label,pm.getApplicationIcon(pkg))); }
            catch (PackageManager.NameNotFoundException removed) { /* Gone since the query. */ }
        }
        if (choices.isEmpty()) { launch(new Intent(Settings.ACTION_SETTINGS)); return; }
        closePicker();
        picker=new AppPicker(this,choices,pkg->{closePicker();openApp(pkg);});
        home.setVisibility(android.view.View.INVISIBLE);
        page.addView(picker,-1,-1);
        picker.requestFocus();
    }
    private interface Pick { void choose(int index); }
    private void choose(String title,List<String> labels,Pick pick) {
        if (menu!=null) menu.dismiss();
        menu=new AlertDialog.Builder(this).setTitle(title).setItems(labels.toArray(new String[0]),
                (dialog,index)->pick.choose(index)).create();
        menu.setOnDismissListener(dialog->{if(menu==dialog) menu=null;});
        menu.show();
    }
    private void openApp(String pkg) {
        if (pkg==null || ALL.equals(pkg)) { allApps(); return; }
        if (!launch(LibraryActivity.launchIntent(getPackageManager(),pkg)))
            Toast.makeText(this,"This app is unavailable.",Toast.LENGTH_SHORT).show();
    }
    private boolean launch(Intent intent) {
        if (intent==null) return false;
        try { startActivity(intent); return true; }
        catch (RuntimeException unavailable) { return false; }
    }
}
