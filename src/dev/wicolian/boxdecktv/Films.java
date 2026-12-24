package dev.wicolian.boxdecktv;

import android.content.Context;
import android.content.SharedPreferences;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import android.util.JsonReader;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HashMap;
import java.util.Map;
import java.util.regex.Pattern;

/** Immutable generations in app-private storage. A failed fetch never displaces a playable set. */
final class Films {
    static final String[] NAMES = {"home", "in", "agents", "back"};
    static final int HOME = 0, IN = 1, AGENTS = 2, BACK = 3;
    static final String CURRENT = "film_current", PREVIOUS = "film_previous";
    static final int MIB = 1024 * 1024;
    static final Pattern VERSION = Pattern.compile("[a-zA-Z0-9_-]{1,64}");
    final String version;
    final Clip[] clips = new Clip[4];
    final File directory;
    interface Idle { boolean now(); }

    static final class Clip {
        String sha;
        int size, frames;
        float[][] places;
        Clip(JsonReader json) throws IOException {
            json.beginObject();
            while (json.hasNext()) {
                switch (json.nextName()) {
                    case "sha256": sha = json.nextString(); break;
                    case "bytes": size = json.nextInt(); break;
                    case "frames": frames = json.nextInt(); break;
                    case "places": places = positions(json); break;
                    default: json.skipValue();
                }
            }
            json.endObject();
            check(size > 0 && size <= 96 * MIB && sha != null && sha.matches("[0-9a-f]{64}"));
            check(frames > 0 && frames <= 3600 && places != null && (places.length == 1 || places.length == frames));
        }

        private static float[][] positions(JsonReader j) throws IOException {
            java.util.ArrayList<float[]> rows = new java.util.ArrayList<>();
            int columns = -1;
            j.beginArray();
            while (j.hasNext()) {
                check(rows.size() < 3600);
                j.beginArray();
                float[] row = new float[64 * 3];
                int used = 0;
                while (j.hasNext()) {
                    check(used < row.length);
                    j.beginArray();
                    float x = (float) j.nextDouble(), y = (float) j.nextDouble(), z = (float) j.nextDouble();
                    check(Math.abs(x) < 100000 && Math.abs(y) < 100000 && z >= 0 && z <= 1);
                    row[used++] = x;
                    row[used++] = y;
                    row[used++] = z;
                    j.endArray();
                }
                j.endArray();
                check(used > 0 && (columns < 0 || used == columns));
                columns = used;
                rows.add(java.util.Arrays.copyOf(row, used));
            }
            j.endArray();
            return rows.toArray(new float[rows.size()][]);
        }
    }

    private static void check(boolean ok) throws IOException {
        if (!ok) throw new IOException("Invalid or interrupted film set");
    }

    private Films(File root, byte[] raw) throws Exception {
        String name = null;
        int schema = 0, width = 0, height = 0, fps = 0;
        Map<String, Clip> parsed = new HashMap<>();
        try (JsonReader j = new JsonReader(new InputStreamReader(new ByteArrayInputStream(raw), StandardCharsets.UTF_8))) {
            j.beginObject();
            while (j.hasNext()) {
                switch (j.nextName()) {
                    case "schema": schema = j.nextInt(); break;
                    case "version": name = j.nextString(); break;
                    case "width": width = j.nextInt(); break;
                    case "height": height = j.nextInt(); break;
                    case "fps": fps = j.nextInt(); break;
                    case "clips":
                        j.beginObject();
                        while (j.hasNext()) {
                            String k = j.nextName();
                            check(parsed.size() < 4 && !parsed.containsKey(k));
                            parsed.put(k, new Clip(j));
                        }
                        j.endObject();
                        break;
                    default: j.skipValue();
                }
            }
            j.endObject();
            check(j.peek() == android.util.JsonToken.END_DOCUMENT);
        }
        check(schema == 1 && width == 1920 && height == 1080 && fps == 60 && name != null && VERSION.matcher(name).matches());
        version = name;
        directory = new File(root, version);
        int total = 0;
        for (int i = 0; i < clips.length; i++) {
            Clip c = clips[i] = parsed.get(NAMES[i]);
            check(c != null && c.places[0].length == clips[0].places[0].length);
            if (i == IN || i == BACK) check(c.frames == 114);
            total += c.size;
        }
        check(total <= 256 * MIB);
    }

    File source(int index) { return new File(directory, NAMES[index] + ".mp4"); }

    private static File root(Context context) { return new File(context.getFilesDir(), "films"); }

    static Films load(Context context, String version) {
        if (!VERSION.matcher(version).matches()) return null;
        File dir = new File(root(context), version);
        try (InputStream in = new java.io.FileInputStream(new File(dir, "film.json"))) {
            Films f = new Films(root(context), Deck.read(in, 4 * MIB));
            check(version.equals(f.version));
            for (int i = 0; i < f.clips.length; i++) check(f.source(i).length() == f.clips[i].size);
            return f;
        } catch (Exception broken) { return null; }
    }

    private static void write(InputStream in, File file, Clip clip, Idle idle) throws Exception {
        MessageDigest hash = MessageDigest.getInstance("SHA-256");
        byte[] data = new byte[65536];
        long size = 0;
        try (FileOutputStream out = new FileOutputStream(file)) {
            for (int n; (n = in.read(data)) != -1;) {
                size += n;
                check(size <= clip.size && idle.now());
                hash.update(data, 0, n);
                out.write(data, 0, n);
            }
            out.getFD().sync();
        }
        StringBuilder hex = new StringBuilder();
        for (byte b : hash.digest()) hex.append(Integer.toHexString((b & 255) | 256).substring(1));
        check(size == clip.size && clip.sha.contentEquals(hex));
        MediaExtractor probe = new MediaExtractor();
        try {
            probe.setDataSource(file.getAbsolutePath());
            check(probe.getTrackCount() == 1);
            MediaFormat format = probe.getTrackFormat(0);
            check("video/avc".equals(format.getString(MediaFormat.KEY_MIME)));
            check(format.getInteger(MediaFormat.KEY_WIDTH) == 1920 && format.getInteger(MediaFormat.KEY_HEIGHT) == 1080);
            check(Math.abs(format.getLong(MediaFormat.KEY_DURATION) - clip.frames * 1000000L / 60) < 20000);
            probe.selectTrack(0);
            check((probe.getSampleFlags() & MediaExtractor.SAMPLE_FLAG_SYNC) != 0);
        } finally { probe.release(); }
    }

    private static void discard(File dir) {
        for (String name : NAMES) new File(dir, name + ".mp4").delete();
        new File(dir, "film.json").delete();
        dir.delete();
    }

    static synchronized Films update(Context context, SharedPreferences p, Deck deck, String expected, Idle idle) throws Exception {
        check(idle.now() && VERSION.matcher(expected).matches() && !expected.equals(p.getString(CURRENT, "")));
        File root = root(context);
        check(root.isDirectory() || root.mkdirs());
        HttpURLConnection request = deck.open("/tv/film.json", null);
        byte[] raw;
        try (InputStream in = request.getInputStream()) { raw = Deck.read(in, 4 * MIB); }
        finally { request.disconnect(); }
        Films f = new Films(root, raw);
        check(expected.equals(f.version));
        String old = p.getString(CURRENT, ""), backup = p.getString(PREVIOUS, "");
        check(!f.version.equals(backup));
        File stage = new File(root, ".staging");
        discard(stage);
        check(stage.mkdir());
        try {
            for (int i = 0; i < NAMES.length; i++) {
                check(idle.now() && deck.current());
                String name = NAMES[i] + ".mp4";
                HttpURLConnection r = deck.open("/tv/film/" + f.version + "/" + name, null);
                try (InputStream in = r.getInputStream()) { write(in, new File(stage, name), f.clips[i], idle); }
                finally { r.disconnect(); }
            }
            try (FileOutputStream out = new FileOutputStream(new File(stage, "film.json"))) {
                out.write(raw);
                out.getFD().sync();
            }
            check(idle.now() && deck.current() && old.equals(p.getString(CURRENT, "")));
            if (f.directory.exists()) discard(f.directory);
            check(stage.renameTo(f.directory));
            check(p.edit().putString(PREVIOUS, old).putString(CURRENT, f.version).commit());
            if (VERSION.matcher(backup).matches() && !backup.equals(old)) discard(new File(root, backup));
            return f;
        } finally { discard(stage); }
    }
}
