package dev.wicolian.boxdecktv;

import android.content.Context;
import android.media.MediaPlayer;
import android.os.SystemClock;
import android.view.SurfaceHolder;
import android.view.SurfaceView;
import java.io.IOException;

/** Keep the last decoded frame on one surface while changing camera shots. */
final class FilmPlayer extends SurfaceView implements SurfaceHolder.Callback {
    interface Listener {
        void started(int shot);
        void failed(Films set);
    }
    private final Listener listener;
    private MediaPlayer decoder;
    private Films set;
    private boolean ready, foreground, playing;
    private int shot;
    private long firstFrame;
    private int duration;

    FilmPlayer(Context context, Listener listener) {
        super(context);
        this.listener = listener;
        getHolder().addCallback(this);
        getHolder().setFixedSize(1920, 1080);
    }

    void setFilms(Films films) {
        if (films == set) return;
        stop();
        set = films;
        play(shot);
    }
    void resume() { foreground = true; play(shot); }
    void pause() { foreground = false; stop(); }
    @Override public void surfaceCreated(SurfaceHolder holder) { ready = true; play(shot); }
    @Override public void surfaceDestroyed(SurfaceHolder holder) { ready = false; stop(); }
    @Override public void surfaceChanged(SurfaceHolder holder, int format, int width, int height) {}

    void play(int next) {
        if (decoder != null && next == shot) return;
        stop();
        shot = next;
        if (!foreground || !ready || set == null) return;
        try {
            MediaPlayer p = decoder = new MediaPlayer();
            p.setDataSource(set.source(shot).getAbsolutePath());
            p.setVolume(0, 0);
            p.setDisplay(getHolder());
            p.setLooping(shot == Films.HOME || shot == Films.AGENTS);
            p.setOnPreparedListener(m -> {
                if (decoder != m) return;
                duration = m.getDuration();
                m.start();
            });
            p.setOnInfoListener((m, what, extra) -> {
                if (decoder == m && what == MediaPlayer.MEDIA_INFO_VIDEO_RENDERING_START && !playing) {
                    playing = true;
                    firstFrame = SystemClock.elapsedRealtime();
                    listener.started(shot);
                }
                return false;
            });
            p.setOnErrorListener((m, what, extra) -> { if (decoder == m) fail(); return true; });
            p.setOnCompletionListener(m -> {
                if (m == decoder) play(shot == Films.IN ? Films.AGENTS : Films.HOME);
            });
            p.prepareAsync();
        } catch (IOException | RuntimeException e) { fail(); }
    }

    int position() {
        if (!playing || decoder == null || duration <= 0) return 0;
        try {
            if (android.os.Build.VERSION.SDK_INT >= 23) {
                android.media.MediaTimestamp t = decoder.getTimestamp();
                if (t != null) {
                    long us = t.getAnchorMediaTimeUs() + (long)((System.nanoTime() - t.getAnchorSytemNanoTime()) * t.getMediaClockRate() / 1000);
                    return (int)Math.max(0, Math.min(duration - 1, us / 1000));
                }
            }
            return decoder.getCurrentPosition();
        } catch (IllegalStateException e) { return (int)((SystemClock.elapsedRealtime() - firstFrame) % duration); }
    }
    float[] positions(String version) {
        if (!playing || set == null || !set.version.equals(version)) return null;
        float[][] rows = set.clips[shot].places;
        return rows.length == 1 ? rows[0] : rows[Math.min(rows.length - 1, Math.max(0, position()) * 60 / 1000)];
    }
    private void fail() {
        Films bad = set;
        stop();
        set = null;
        listener.failed(bad);
    }
    private void stop() {
        playing = false;
        MediaPlayer p = decoder;
        decoder = null;
        if (p != null) p.release();
    }
}
