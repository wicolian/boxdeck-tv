package dev.wicolian.boxdecktv;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;

/** Only the shell / system can change the display origin. Home intents are public. */
public final class Configure extends BroadcastReceiver {
    @Override public void onReceive(Context context, Intent intent) {
        SharedPreferences p = context.getSharedPreferences(Deck.PREFS, 0);
        String origin = intent.getStringExtra("origin");
        if (origin == null || (!origin.equals("none") && !Deck.validOrigin(origin))) return;
        String address = intent.getStringExtra("address");
        if (address != null && Deck.tailnetAddress(address) == null) return;
        SharedPreferences.Editor e = p.edit();
        if (!origin.equals(p.getString(Deck.ORIGIN, ""))) {
            e.remove(Deck.COOKIE).remove(Deck.ORIGIN).remove("film_current").remove("film_previous");
            if (!origin.equals("none")) e.putString(Deck.ORIGIN, origin);
        }
        if (address != null && !origin.equals("none")) e.putString(Deck.ADDRESS, address);
        else e.remove(Deck.ADDRESS);
        e.apply();
        setResultCode(-1);
    }
}
