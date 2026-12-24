package dev.wicolian.boxdecktv;

import android.content.Context;
import android.media.MediaCodec;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import android.os.Process;
import android.view.Surface;
import android.view.SurfaceHolder;
import android.view.SurfaceView;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.ArrayDeque;
import java.util.concurrent.atomic.AtomicInteger;

/** One decoder, one surface and one presentation clock across every cut and loop. */
final class FilmPlayer extends SurfaceView implements SurfaceHolder.Callback {
    interface Listener {
        void started(int shot);
        void failed(Films set);
    }
    private final Listener listener;
    private Films set;
    private boolean ready, foreground;
    private int shot;
    private Playback playback;
    private long firstFrame;
    private int visible = -1;

    FilmPlayer(Context context, Listener listener) {
        super(context);
        this.listener = listener;
        getHolder().addCallback(this);
        getHolder().setFixedSize(1920,1080);
    }

    void setFilms(Films films) {
        if (films == set) return;
        stop();
        set = films;
        start();
    }
    void resume() { foreground = true; start(); }
    void pause() { foreground = false; stop(); }
    @Override public void surfaceCreated(SurfaceHolder holder) { ready = true; start(); }
    @Override public void surfaceDestroyed(SurfaceHolder holder) { ready = false; stop(); }
    @Override public void surfaceChanged(SurfaceHolder holder, int format, int width, int height) {}

    private void start() {
        if (playback != null || !foreground || !ready || set == null) return;
        playback = new Playback(set,getHolder().getSurface(),shot);
        playback.start();
    }

    boolean showing() { return playback != null && visible >= 0; }

    void play(int next) {
        shot = next;
        if (playback != null) playback.requested.set(next);
    }

    int position() {
        if (visible < 0 || set == null) return 0;
        long elapsed = Math.max(0,System.nanoTime()-firstFrame);
        int duration = set.clips[visible].frames * 1000 / 60;
        int ms = (int)(elapsed / 1000000);
        return (visible == Films.HOME || visible == Films.AGENTS) ? ms % duration : Math.min(ms,duration-1);
    }

    float[] positions(String version) {
        if (visible < 0 || set == null || !set.version.equals(version)) return null;
        float[][] rows = set.clips[visible].places;
        return rows.length == 1 ? rows[0] : rows[Math.min(rows.length-1,position()*60/1000)];
    }

    private void stop() {
        Playback old = playback;
        visible = -1;
        playback = null;
        if (old != null) {
            old.running = false;
            try { old.join(300); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
        }
    }

    private static final class Cut {
        final int shot;
        final long frame;
        Cut(int shot, long frame) { this.shot=shot; this.frame=frame; }
    }

    private final class Playback extends Thread {
        final Films films;
        final Surface surface;
        final AtomicInteger requested;
        volatile boolean running = true;

        Playback(Films films,Surface surface,int initial) {
            super("display-film");
            this.films=films;
            this.surface=surface;
            requested=new AtomicInteger(initial);
        }

        @Override public void run() {
            Process.setThreadPriority(Process.THREAD_PRIORITY_DISPLAY);
            MediaExtractor[] sources = new MediaExtractor[4];
            MediaCodec codec = null;
            try {
                MediaFormat format = null;
                for(int i=0; i<sources.length; i++) {
                    MediaExtractor src = sources[i] = new MediaExtractor();
                    src.setDataSource(films.source(i).getAbsolutePath());
                    src.selectTrack(0);
                    MediaFormat next = src.getTrackFormat(0);
                    if (format == null) format=next;
                    for (String key : new String[]{"csd-0","csd-1"}) {
                        if (!java.util.Objects.equals(format.getByteBuffer(key),next.getByteBuffer(key)))
                            throw new IOException("Incompatible video headers");
                    }
                }
                if (!running) return;
                codec = MediaCodec.createDecoderByType("video/avc");
                codec.configure(format,surface,null,0);
                codec.start();
                decode(codec,sources);
            } catch (Exception badFilm) {
                post(() -> {
                    if (playback!=this) return;
                    set=null;
                    playback=null;
                    visible=-1;
                    listener.failed(films);
                });
            } finally {
                if(codec!=null) codec.release();
                for(MediaExtractor src:sources) if(src!=null) src.release();
            }
        }

        private void decode(MediaCodec codec,MediaExtractor[] sources) throws IOException {
            MediaCodec.BufferInfo out = new MediaCodec.BufferInfo();
            ArrayDeque<Cut> cuts = new ArrayDeque<>();
            long origin = 0, submitted = 0, sectionStart = 0, released = 0, lastOutput = 0;
            int clip=-1;
            boolean boundary=true;
            while (running) {
                // Keep decode reorder headroom but avoid queuing a whole remote press worth of video.
                boolean full = submitted - released >= 6 && System.nanoTime()-lastOutput < 25000000L;
                int index = full ? -1 : codec.dequeueInputBuffer(0);
                if (index>=0) {
                    int want = requested.getAndSet(-1);
                    if (want!=-1 || boundary) {
                        if (want!=-1) clip=want;
                        else if (clip==Films.IN) clip=Films.AGENTS;
                        else if (clip==Films.BACK) clip=Films.HOME;
                        MediaExtractor source=sources[clip];
                        source.seekTo(0,MediaExtractor.SEEK_TO_CLOSEST_SYNC);
                        if ((source.getSampleFlags() & MediaExtractor.SAMPLE_FLAG_SYNC)==0) throw new IOException();
                        sectionStart=submitted;
                        cuts.addLast(new Cut(clip,sectionStart));
                    }
                    MediaExtractor src=sources[clip];
                    ByteBuffer buf=codec.getInputBuffer(index);
                    if(buf==null) throw new IOException();
                    buf.clear();
                    int size=src.readSampleData(buf,0);
                    if(size<=0) throw new IOException();
                    // Compressed samples arrive in decode order. Preserve B-frame presentation times.
                    long pts=sectionStart*1000000L/60 + src.getSampleTime();
                    codec.queueInputBuffer(index,0,size,pts,0);
                    submitted++;
                    boundary=!src.advance();
                }
                int output=codec.dequeueOutputBuffer(out,index<0 ? 2500 : 0);
                if (output<0) continue;
                long frame=(out.presentationTimeUs*60+500000)/1000000;
                long now=System.nanoTime();
                if (origin==0) origin=now+50000000L-frame*1000000000L/60;
                long when=origin+frame*1000000000L/60;
                if (now-when>80000000L) {
                    origin+=now-when;
                    when=now;
                }
                // Bound input latency without polling the decoder or filling a second surface.
                while(running && when-System.nanoTime()>50000000L)
                    java.util.concurrent.locks.LockSupport.parkNanos(when-System.nanoTime()-40000000L);
                if(!running) break;
                codec.releaseOutputBuffer(output,when);
                lastOutput=System.nanoTime();
                released++;
                while (!cuts.isEmpty() && cuts.getFirst().frame<=frame) {
                    Cut cut=cuts.removeFirst();
                    long start=origin+cut.frame*1000000000L/60;
                    postDelayed(() -> {
                        if(playback!=this) return;
                        firstFrame=start;
                        if (visible == cut.shot) return;
                        visible=cut.shot;
                        FilmPlayer.this.shot=cut.shot;
                        listener.started(cut.shot);
                    },Math.max(0,(start-System.nanoTime())/1000000));
                }
            }
        }
    }
}
