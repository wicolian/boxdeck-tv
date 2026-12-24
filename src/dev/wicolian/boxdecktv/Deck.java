package dev.wicolian.boxdecktv;

import android.content.SharedPreferences;
import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.Collections;
import java.util.concurrent.TimeUnit;
import okhttp3.Dns;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;
import java.net.URI;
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

    static final String ADDRESS = "display_address";

    // A numeric address supplied by the device owner may only name a tailnet peer.
    // Do not change the URL, TLS server name, certificate policy or Host header.
    static byte[] tailnetAddress(String address) {
        if (address == null) return null;
        String[] parts = address.split("[.]", -1);
        if (parts.length != 4) return null;
        byte[] value = new byte[4];
        for (int i = 0; i < parts.length; i++) {
            if (!parts[i].matches("0|[1-9][0-9]{0,2}")) return null;
            int octet = Integer.parseInt(parts[i]);
            if (octet > 255) return null;
            value[i] = (byte) octet;
        }
        return value[0] == 100 && (value[1] & 0xc0) == 0x40 ? value : null;
    }

    private static final OkHttpClient HTTP = new OkHttpClient.Builder()
            .connectTimeout(6, TimeUnit.SECONDS).readTimeout(10, TimeUnit.SECONDS)
            .followRedirects(false).followSslRedirects(false).build();

    private final SharedPreferences prefs;
    final String origin;
    private final String cookie, address;
    private final OkHttpClient client;
    Deck(SharedPreferences p) {
        prefs = p;
        origin = p.getString(ORIGIN, "");
        cookie = p.getString(COOKIE, "");
        address = p.getString(ADDRESS, "");
        byte[] ip = tailnetAddress(address);
        if (ip == null || !validOrigin(origin)) {
            client = HTTP;
        } else {
            String host = URI.create(origin).getHost();
            client = HTTP.newBuilder().dns(name -> {
                try {
                    return Dns.SYSTEM.lookup(name);
                } catch (UnknownHostException missing) {
                    if (!name.equalsIgnoreCase(host)) throw missing;
                    return Collections.singletonList(InetAddress.getByAddress(name, ip));
                }
            }).build();
        }
    }
    boolean current() {
        return origin.equals(prefs.getString(ORIGIN, "")) && cookie.equals(prefs.getString(COOKIE, ""))
                && address.equals(prefs.getString(ADDRESS, ""));
    }

    Response open(String path, String body) throws IOException {
        if (!validOrigin(origin) || !current() || !path.startsWith("/tv/") || path.contains(".."))
            throw new IOException("Display address changed");
        Request.Builder request = new Request.Builder().url(origin + path).header("Origin", origin);
        if (body == null) {
            if (cookie.isEmpty()) throw new IOException("Pair this display");
            request.header("Cookie", "boxdeck_display=" + cookie);
        } else {
            if (!path.equals("/tv/start") && !path.equals("/tv/poll")) throw new IOException();
            request.post(RequestBody.create(body, MediaType.get("application/json")));
        }
        Response response = client.newCall(request.build()).execute();
        if (response.code() == 200 && response.body() != null) return response;
        response.close();
        if (response.code() == 401 && path.equals("/tv/state") && current()) {
            prefs.edit().remove(COOKIE).remove(Films.CURRENT).remove(Films.PREVIOUS).apply();
        }
        throw new IOException("HTTP " + response.code());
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
        try (Response c = open(path, body); InputStream in = c.body().byteStream()) {
            JSONObject result = new JSONObject(new String(read(in, 1024 * 1024), StandardCharsets.UTF_8));
            if (path.equals("/tv/poll") && "paired".equals(result.optString("state"))) {
                String h = c.header("Set-Cookie");
                String pair = h == null ? "" : h.split(";", 2)[0];
                if (!pair.matches("boxdeck_display=[A-Za-z0-9_-]{16,128}") || !current()) throw new IOException();
                prefs.edit().putString(COOKIE, pair.substring(pair.indexOf('=') + 1)).apply();
            }
            return result;
        }
    }
    JSONObject begin() throws Exception { return json("/tv/start", "{}"); }
    String poll(String ticket) throws Exception {
        return json("/tv/poll", new JSONObject().put("ticket", ticket).toString()).getString("state");
    }
    Snapshot state() throws Exception { return new Snapshot(json("/tv/state", null)); }
}
