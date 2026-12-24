package dev.wicolian.boxdecktv;

import android.content.SharedPreferences;
import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;

/** The TV only knows a display cookie, never a user, API token, thread ID or title. */
final class Deck {
    static final String PREFS = "config";
    static final String ORIGIN = "display_origin", COOKIE = "display_cookie";
    static final class Snapshot {
        final int working, waiting;
        final String version;
        final boolean stale;
        final byte[] lights = new byte[64];
        final int[] left = {-1, -1};
        final long[] reset = new long[2];
        Snapshot(JSONObject data) throws Exception {
            version = data.optString("filmVersion", "");
            JSONObject live = data.getJSONObject("live");
            stale = live.optBoolean("stale", true);
            working = count(live.getJSONArray("agents"), (byte)1);
            waiting = count(live.getJSONArray("needsYou"), (byte)2);
            JSONArray limits = data.optJSONArray("limits");
            for (int i = 0; limits != null && i < limits.length(); i++) {
                JSONObject entry = limits.getJSONObject(i);
                int provider = Arrays.asList("Claude", "Codex").indexOf(entry.optString("provider"));
                if (provider < 0 || entry.isNull("left")) continue;
                int value = (int)Math.round(entry.getDouble("left"));
                if (value < 0 || value > 100 || left[provider] >= 0 && value >= left[provider]) continue;
                left[provider] = value;
                reset[provider] = entry.optLong("resetAt", 0);
            }
        }
        private int count(JSONArray rows, byte kind) {
            for (int i = 0; i < rows.length(); i++) {
                JSONObject row = rows.optJSONObject(i);
                int slot = row == null ? -1 : row.optInt("place", -1);
                if (slot >= 0 && slot < lights.length) lights[slot] = kind;
            }
            return rows.length();
        }
    }

    static boolean configured(SharedPreferences p) { return p.contains(ORIGIN); }
    static boolean paired(SharedPreferences p) { return configured(p) && p.contains(COOKIE); }

    static boolean validOrigin(String value) {
        try {
            URI u = new URI(value);
            return "https".equals(u.getScheme()) && u.getHost() != null && u.getUserInfo() == null
                    && u.getPort() <= 65535 && u.getPort() != 0 && value.equals("https://" + u.getRawAuthority());
        } catch (Exception malformed) { return false; }
    }

    private final SharedPreferences prefs;
    final String origin;
    private final String cookie;
    Deck(SharedPreferences p) {
        prefs = p;
        origin = p.getString(ORIGIN, "");
        cookie = p.getString(COOKIE, "");
    }
    boolean current() {
        return origin.equals(prefs.getString(ORIGIN, "")) && cookie.equals(prefs.getString(COOKIE, ""));
    }

    HttpURLConnection open(String path, String body) throws IOException {
        if (!validOrigin(origin) || !current() || !path.startsWith("/tv/") || path.contains(".."))
            throw new IOException("Display address changed");
        HttpURLConnection c = (HttpURLConnection)new URL(origin + path).openConnection();
        c.setConnectTimeout(6000);
        c.setReadTimeout(10000);
        c.setUseCaches(false);
        c.setInstanceFollowRedirects(false);
        c.setRequestProperty("Origin", origin);
        try {
            if (body == null) {
                if (cookie.isEmpty()) throw new IOException("Pair this display");
                c.setRequestProperty("Cookie", "boxdeck_display=" + cookie);
            } else {
                if (!path.equals("/tv/start") && !path.equals("/tv/poll")) throw new IOException();
                byte[] b = body.getBytes(StandardCharsets.UTF_8);
                c.setRequestMethod("POST");
                c.setRequestProperty("Content-Type", "application/json");
                c.setDoOutput(true);
                c.setFixedLengthStreamingMode(b.length);
                try (OutputStream out = c.getOutputStream()) { out.write(b); }
            }
            int status = c.getResponseCode();
            if (status == 401 && path.equals("/tv/state") && current()) {
                prefs.edit().remove(COOKIE).remove(Films.CURRENT).remove(Films.PREVIOUS).apply();
            }
            if (status != 200) throw new IOException("HTTP " + status);
            return c;
        } catch (IOException fail) { c.disconnect(); throw fail; }
    }

    static byte[] read(InputStream in, int limit) throws IOException {
        ByteArrayOutputStream buf = new ByteArrayOutputStream();
        byte[] b = new byte[8192];
        for (int n; (n = in.read(b)) != -1; ) {
            if (buf.size() + n > limit) throw new IOException("Display response too large");
            buf.write(b, 0, n);
        }
        return buf.toByteArray();
    }

    private JSONObject json(String path, String body) throws Exception {
        HttpURLConnection c = open(path, body);
        try (InputStream in = c.getInputStream()) {
            JSONObject result = new JSONObject(new String(read(in, 1024 * 1024), StandardCharsets.UTF_8));
            if (path.equals("/tv/poll") && "paired".equals(result.optString("state"))) {
                String h = c.getHeaderField("Set-Cookie");
                String pair = h == null ? "" : h.split(";", 2)[0];
                if (!pair.matches("boxdeck_display=[A-Za-z0-9_-]{16,128}") || !current()) throw new IOException();
                prefs.edit().putString(COOKIE, pair.substring(pair.indexOf('=') + 1)).apply();
            }
            return result;
        } finally { c.disconnect(); }
    }
    JSONObject begin() throws Exception { return json("/tv/start", "{}"); }
    String poll(String ticket) throws Exception {
        return json("/tv/poll", new JSONObject().put("ticket", ticket).toString()).getString("state");
    }
    Snapshot state() throws Exception { return new Snapshot(json("/tv/state", null)); }
}
