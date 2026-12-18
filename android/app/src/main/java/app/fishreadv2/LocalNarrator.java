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
    private long written, lastHead, lastProgress, emptySince;
    // Inference worker only. A single speculative first sentence for the next screen.
    private String warmKey;
    private GeneratedAudio warm;
    private volatile long warmRevision;

    void discardWarm() {
        warmRevision++;
        WORK.execute(() -> { warmKey=null; warm=null; });
    }

    LocalNarrator(Context context) { this.context = context; }

    private static volatile LocalNarrator pocketOwner;
    private float playbackSpeed=1f;

    // Copy each verified asset once, only when its engine is selected.
    private File install(boolean pocket) throws IOException {
        File root=VoicePacks.dir(context);
        if (!VoicePacks.ready(context,pocket)) throw new IOException("Voix manquante");
        if (pocket && !new File(root,"french.yaml").isFile()) {
            String name="french.yaml";
            File dest=new File(root,name);
            File tmp=new File(root,name+".tmp");
            try (java.io.InputStream in=context.getAssets().open(name);
                    FileOutputStream out=new FileOutputStream(tmp)) {
                byte[] buf=new byte[131072];
                int n;
                while ((n=in.read(buf))!=-1) out.write(buf,0,n);
            }
            if (!tmp.renameTo(dest)) throw new IOException("Voice extraction failed");
        }
        return root;
    }

    private GeneratedAudio synthesize(String voice,String text,long token) throws IOException {
        boolean pocket=voice.startsWith("pocket-");
        String engine=pocket?"pocket":"super";
        if (!engine.equals(loaded)) releaseModel();
        File dir=install(pocket);
        if (token!=generation) throw new IOException("Cancelled");
        String base=dir.getAbsolutePath()+"/";
        if (pocket) {
            loaded=engine;
            pocketOwner=this;
            try {
                float[] pcm=Pocket.say(dir.getAbsolutePath(),voice.substring(7),text);
                if (pcm==null) throw new IOException("Pocket synthesis failed");
                return new GeneratedAudio(pcm,24000);
            } finally { pocketOwner=null; }
        }
        if (model==null) {
            OfflineTtsConfig config=new OfflineTtsConfig();
            config.getModel().setNumThreads(3);
            com.k2fsa.sherpa.onnx.OfflineTtsSupertonicModelConfig st=config.getModel().getSupertonic();
            st.setDurationPredictor(base+"duration_predictor.int8.onnx");
            st.setTextEncoder(base+"text_encoder.int8.onnx");
            st.setVectorEstimator(base+"vector_estimator.int8.onnx");
            st.setVocoder(base+"vocoder.int8.onnx");
            st.setTtsJson(base+"tts.json");
            st.setUnicodeIndexer(base+"unicode_indexer.bin");
            st.setVoiceStyle(base+"voice.bin");
            model=new OfflineTts(null,config);
            loaded=engine;
        }
        com.k2fsa.sherpa.onnx.GenerationConfig options=new com.k2fsa.sherpa.onnx.GenerationConfig();
        options.setSid(Integer.parseInt(voice.substring(6)));
        options.setNumSteps(6);
        options.setExtra(java.util.Collections.singletonMap("lang","fr"));
        return model.generateWithConfig(text,options);
    }

    void submit(String voice, String text, float speed, boolean paragraph, boolean lastSentence, Runnable start, Runnable done, Runnable error) {
        long token = generation;
        long revision = warmRevision;
        boolean speculative = start == null;
        WORK.execute(() -> {
            if (generation != token || (speculative && revision != warmRevision)) return;
            try {
                String key = voice+"/"+speed+"/"+paragraph+"/"+lastSentence+"/"+text;
                GeneratedAudio audio = key.equals(warmKey) ? warm : null;
                if (audio == null) {
                    long started=android.os.SystemClock.elapsedRealtime();
                    GeneratedAudio raw = synthesize(voice,text,token);
                    ReaderMetrics.record(ReaderMetrics.Event.SYNTH,ReaderMetrics.now()-started);
                    if(BuildConfig.DEBUG) android.util.Log.d("VesprAudio","synthesisMs="
                            +(android.os.SystemClock.elapsedRealtime()-started)+" audioMs="
                            +1000L*raw.getSamples().length/raw.getSampleRate());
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
                    playbackSpeed=speed;
                    append(result,start,done,error);
                });
            } catch (RuntimeException | IOException | LinkageError failure) {
                if (speculative) return;
                MAIN.post(() -> {
                    if (generation != token) return;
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
                if (playbackSpeed!=1f) track.setPlaybackParams(new android.media.PlaybackParams()
                        .allowDefaults().setPitch(1f).setSpeed(playbackSpeed));
                track.play();
            }
            if (audio.getSamples().length==0 || track.getSampleRate()!=hz) throw new IllegalStateException();
            if (clips.isEmpty()) {
                lastProgress=android.os.SystemClock.uptimeMillis();
                if(emptySince!=0) ReaderMetrics.record(ReaderMetrics.Event.GAP,lastProgress-emptySince);
                if (BuildConfig.DEBUG && emptySince!=0) android.util.Log.d("VesprAudio","bufferGapMs="+(lastProgress-emptySince));
                emptySince=0;
            }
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
            if (clips.isEmpty()) { emptySince=now; return; }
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
        emptySince=0;
        generation++;
        if (pocketOwner==this) Pocket.cancel();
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
        if ("pocket".equals(loaded)) Pocket.clear();
        if (model != null) model.release();
        model = null;
        loaded = null;
    }
    static void close() { WORK.execute(LocalNarrator::releaseModel); }
}
