package app.fishreadv2;

import android.content.Context;
import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioTrack;
import android.os.Handler;
import android.os.Looper;
import com.k2fsa.sherpa.onnx.GeneratedAudio;
import com.k2fsa.sherpa.onnx.OfflineTts;
import com.k2fsa.sherpa.onnx.OfflineTtsConfig;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/** Shared serial inference. Only the active reader can own audio output. */
final class LocalNarrator {
    private static final ExecutorService WORK = Executors.newSingleThreadExecutor();
    private static OfflineTts model;
    private static String loaded;
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private final Context context;
    private volatile long generation;
    private AudioTrack track;
    private boolean paused;
    private static final class Clip {
        final float[] pcm;
        final Runnable start, done, error;
        int sent;
        boolean started;
        long end;
        Clip(float[] pcm, Runnable start, Runnable done, Runnable error) {
            this.pcm=pcm; this.start=start; this.done=done; this.error=error;
        }
    }
    private final java.util.ArrayDeque<Clip> clips = new java.util.ArrayDeque<>();
    private final Runnable tick = this::pump;
    private long written, lastHead, lastProgress;
    // Inference worker only. A single speculative first sentence for the next screen.
    private String warmKey;
    private GeneratedAudio warm;
    private volatile long warmRevision;

    void discardWarm() {
        warmRevision++;
        WORK.execute(() -> { warmKey=null; warm=null; });
    }

    LocalNarrator(Context context) { this.context = context; }

    private static String voiceData(File root, String voice) {
        return new File(root, voice+".shared").isFile() ? "siwis" : voice;
    }

    // Only WORK accesses the model and the extracted files.
    private File install() throws IOException {
        File root = new File(context.getNoBackupFilesDir(), "piper-v1");
        File ready = new File(root, ".ready-miro-int8");
        if (ready.exists()) return root;
        byte[] buffer = new byte[65536];
        try (ZipInputStream in = new ZipInputStream(context.getAssets().open("piper.zip"))) {
            ZipEntry entry;
            while ((entry = in.getNextEntry()) != null) {
                File file = new File(root, entry.getName());
                if (!file.getCanonicalPath().startsWith(root.getCanonicalPath()+File.separator))
                    throw new IOException("Invalid path");
                File parent = file.getParentFile();
                if (parent == null || (!parent.isDirectory() && !parent.mkdirs())) throw new IOException("No storage");
                try (FileOutputStream out = new FileOutputStream(file)) {
                    int n;
                    while ((n = in.read(buffer)) != -1) out.write(buffer,0,n);
                }
            }
        }
        if (!ready.createNewFile()) throw new IOException("Incomplete installation");
        return root;
    }

    void submit(String voice, String text, float speed, boolean paragraph, boolean lastSentence, Runnable start, Runnable done, Runnable error) {
        long token = generation;
        long revision = warmRevision;
        boolean speculative = start == null;
        WORK.execute(() -> {
            if (generation != token || (speculative && revision != warmRevision)) return;
            try {
                if (model == null || !voice.equals(loaded)) {
                    File dir = install();
                    if (generation != token || (speculative && revision != warmRevision)) return;
                    releaseModel();
                    OfflineTtsConfig config = new OfflineTtsConfig();
                    config.getModel().setNumThreads(3);
                    if ("tom".equals(voice)) {
                        config.getModel().getVits().setNoiseScaleW(.48f);
                        config.setSilenceScale(.55f);
                    }
                    config.getModel().getVits().setModel(new File(dir, voice+".onnx").getPath());
                    config.getModel().getVits().setTokens(new File(dir, voice+".txt").getPath());
                    config.getModel().getVits().setDataDir(new File(dir, voiceData(dir, voice)+"/espeak-ng-data").getPath());
                    model = new OfflineTts(null, config);
                    loaded = voice;
                }
                if (generation != token || (speculative && revision != warmRevision)) return;
                String key = voice+"/"+speed+"/"+paragraph+"/"+lastSentence+"/"+text;
                GeneratedAudio audio = key.equals(warmKey) ? warm : null;
                if (audio == null) {
                    GeneratedAudio raw = model.generate(text, 0, FrenchProsody.rate(voice, text, speed));
                    if (generation != token || (speculative && revision != warmRevision)) return;
                    if (raw.getSamples().length == 0) throw new IllegalStateException();
                    int hz = raw.getSampleRate();
                    int pause = lastSentence ? 0 : FrenchProsody.pauseMs(text, paragraph, speed);
                    audio = new GeneratedAudio(FrenchProsody.render(voice,raw.getSamples(),hz,text,pause),hz);
                }
                if (speculative) { warmKey=key; warm=audio; return; }
                if (key.equals(warmKey)) { warm=null; warmKey=null; }
                GeneratedAudio result=audio;
                MAIN.post(() -> {
                    if (generation != token) return;
                    append(result,start,done,error);
                });
            } catch (RuntimeException | IOException | LinkageError failure) {
                if (speculative) return;
                MAIN.post(() -> {
                    if (generation != token || (speculative && revision != warmRevision)) return;
                    // A failed prefetch must not strand the queue on resume.
                    if (paused) cancel();
                    else error.run();
                });
            }
        });
    }

    private void append(GeneratedAudio audio, Runnable start, Runnable done, Runnable error) {
        try {
            int hz=audio.getSampleRate();
            if (track == null) {
                int min=AudioTrack.getMinBufferSize(hz,AudioFormat.CHANNEL_OUT_MONO,AudioFormat.ENCODING_PCM_FLOAT);
                track=new AudioTrack.Builder()
                        .setAudioAttributes(new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
                                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
                        .setAudioFormat(new AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_FLOAT)
                                .setSampleRate(hz).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
                        .setTransferMode(AudioTrack.MODE_STREAM).setBufferSizeInBytes(Math.max(min, hz*4/5)).build();
                track.play();
            }
            if (track.getSampleRate()!=hz) throw new IllegalStateException();
            if (clips.isEmpty()) lastProgress=android.os.SystemClock.uptimeMillis();
            clips.add(new Clip(audio.getSamples(),start,done,error));
            pump();
        } catch (RuntimeException failure) { error.run(); }
    }

    // Non-blocking writes only. Advance selection when the device plays a boundary,
    // never when inference finishes or the buffer accepts samples.
    private void pump() {
        MAIN.removeCallbacks(tick);
        if (paused || track==null || clips.isEmpty()) return;
        long token=generation;
        Clip active=clips.element();
        try {
            long head=Integer.toUnsignedLong(track.getPlaybackHeadPosition());
            long now=android.os.SystemClock.uptimeMillis();
            if (head!=lastHead) { lastHead=head; lastProgress=now; }
            if (now-lastProgress>4000) { active.error.run(); return; }
            while (!clips.isEmpty()) {
                active=clips.element();
                if (active.end==0 || head<active.end) break;
                clips.remove();
                active.done.run();
                if (generation!=token || paused) return;
            }
            if (clips.isEmpty()) return;
            for (Clip part:clips) {
                if (part.end!=0) continue;
                int count=track.write(part.pcm,part.sent,part.pcm.length-part.sent,AudioTrack.WRITE_NON_BLOCKING);
                if (count<0) throw new IllegalStateException();
                part.sent+=count;
                written+=count;
                if (part.sent<part.pcm.length) break;
                part.end=written;
            }
            if (!active.started && active.sent>0) {
                active.started=true;
                active.start.run();
            }
            if (generation==token && !paused) MAIN.postDelayed(tick,20);
        } catch (RuntimeException failure) { active.error.run(); }
    }

    boolean pauseTrack() {
        if (track==null) return false;
        try {
            track.pause();
            paused=true;
            MAIN.removeCallbacks(tick);
            return true;
        } catch (RuntimeException failure) { return false; }
    }

    boolean resumeTrack() {
        if (!paused || track==null) return false;
        try {
            track.play();
            paused=false;
            lastProgress=android.os.SystemClock.uptimeMillis();
            pump();
            return true;
        } catch (RuntimeException failure) { return false; }
    }

    void cancel() {
        generation++;
        MAIN.removeCallbacks(tick);
        clips.clear();
        written=lastHead=0;
        paused=false;
        if (track!=null) {
            try { track.pause(); track.flush(); } catch (IllegalStateException ignored) {}
            track.release();
            track=null;
        }
    }

    private static void releaseModel() {
        if (model != null) model.release();
        model = null;
        loaded = null;
    }
    static void close() { WORK.execute(LocalNarrator::releaseModel); }
}
