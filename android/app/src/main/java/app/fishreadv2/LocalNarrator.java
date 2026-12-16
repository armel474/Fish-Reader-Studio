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
    private GeneratedAudio waiting;
    private Runnable waitingDone;
    private Runnable waitingStart;
    private Runnable waitingError;

    LocalNarrator(Context context) { this.context = context; }

    // Only WORK accesses the model and the extracted files.
    private File install() throws IOException {
        File root = new File(context.getNoBackupFilesDir(), "piper-v1");
        File ready = new File(root, ".ready");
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
        WORK.execute(() -> {
            if (generation != token) return;
            try {
                if (model == null || !voice.equals(loaded)) {
                    File dir = install();
                    if (generation != token) return;
                    releaseModel();
                    OfflineTtsConfig config = new OfflineTtsConfig();
                    config.getModel().setNumThreads(3);
                    config.getModel().getVits().setModel(new File(dir, voice+".onnx").getPath());
                    config.getModel().getVits().setTokens(new File(dir, voice+".txt").getPath());
                    config.getModel().getVits().setDataDir(new File(dir, voice+"/espeak-ng-data").getPath());
                    model = new OfflineTts(null, config);
                    loaded = voice;
                }
                if (generation != token) return;
                java.util.List<String> clauses = FrenchProsody.clauses(text);
                java.util.List<float[]> pieces = new java.util.ArrayList<>();
                int count = 0, hz = 0;
                for (int i = 0; i < clauses.size(); i++) {
                    if (generation != token) return;
                    String part = clauses.get(i);
                    GeneratedAudio raw = model.generate(part, 0, FrenchProsody.rate(part, speed));
                    if (raw.getSamples().length == 0) throw new IllegalStateException();
                    hz = raw.getSampleRate();
                    boolean end = i == clauses.size() - 1;
                    int pause = end && lastSentence ? 0 : FrenchProsody.pauseMs(part, end && paragraph, speed);
                    float[] shaped = FrenchProsody.shape(raw.getSamples(), hz, part, pause);
                    pieces.add(shaped);
                    count += shaped.length;
                }
                float[] samples = new float[count];
                int cursor = 0;
                for (float[] piece : pieces) {
                    System.arraycopy(piece, 0, samples, cursor, piece.length);
                    cursor += piece.length;
                }
                GeneratedAudio audio = new GeneratedAudio(samples, hz);
                MAIN.post(() -> {
                    if (generation != token) return;
                    if (track == null) play(audio, start, done, error);
                    else {
                        waiting = audio;
                        waitingStart = start;
                        waitingDone = done;
                        waitingError = error;
                    }
                });
            } catch (RuntimeException | IOException | LinkageError failure) {
                MAIN.post(() -> { if (generation == token) error.run(); });
            }
        });
    }

    private void play(GeneratedAudio audio, Runnable start, Runnable done, Runnable error) {
        try {
            float[] pcm = audio.getSamples();
            AudioTrack output = new AudioTrack.Builder()
                    .setAudioAttributes(new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
                    .setAudioFormat(new AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_FLOAT)
                            .setSampleRate(audio.getSampleRate()).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
                    .setTransferMode(AudioTrack.MODE_STATIC).setBufferSizeInBytes(pcm.length * 4).build();
            track = output;
            if (output.write(pcm, 0, pcm.length, AudioTrack.WRITE_BLOCKING) != pcm.length)
                throw new IllegalStateException();
            output.setPlaybackPositionUpdateListener(new AudioTrack.OnPlaybackPositionUpdateListener() {
                public void onPeriodicNotification(AudioTrack t) {}
                public void onMarkerReached(AudioTrack t) { finish(t, done); }
            }, MAIN);
            output.setNotificationMarkerPosition(pcm.length);
            output.play();
            start.run();
            // Some devices do not deliver the final marker on a static track.
            MAIN.postDelayed(() -> {
                if (track != output) return;
                if (output.getPlaybackHeadPosition() >= pcm.length) finish(output, done);
                else error.run();
            }, 1500L + 1000L * pcm.length / audio.getSampleRate());
        } catch (RuntimeException failure) { error.run(); }
    }

    private void finish(AudioTrack t, Runnable done) {
        if (track != t) return;
        track = null;
        t.release();
        done.run();
        if (waiting != null) {
            GeneratedAudio next = waiting;
            waiting = null;
            play(next, waitingStart, waitingDone, waitingError);
        }
    }

    void cancel() {
        generation++;
        waiting = null;
        waitingDone = waitingStart = waitingError = null;
        if (track != null) {
            track.release();
            track = null;
        }
    }

    private static void releaseModel() {
        if (model != null) model.release();
        model = null;
        loaded = null;
    }
    static void close() { WORK.execute(LocalNarrator::releaseModel); }
}
