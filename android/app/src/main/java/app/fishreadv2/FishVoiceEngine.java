package app.fishreadv2;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.speech.tts.TextToSpeech;
import android.speech.tts.UtteranceProgressListener;
import android.speech.tts.Voice;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;

public class FishVoiceEngine {
    private static final String PREFS_NAME = "fish_reader_prefs";
    private static final String KEY_VOICE_ID = "selected_voice_id";
    private static final String KEY_SPEED_MULT = "speed_multiplier";

    static final class VoiceSpec {
        final String id, label;
        final Voice voice;
        VoiceSpec(String model) {
            voice = null;
            id = "piper-" + model;
            label = model.equals("siwis") ? "Siwis" : model.equals("miro") ? "Miro" : "Tom";
        }
        boolean neural() { return id.startsWith("piper-"); }
        VoiceSpec(Voice v, String label) {
            voice = v;
            id = v == null ? "" : v.getName();
            this.label = label;
        }
    }

    private final List<VoiceSpec> available = new ArrayList<>();
    private final LocalNarrator narrator;
    private void builtins() {
        available.clear();
        available.add(new VoiceSpec("siwis"));
        available.add(new VoiceSpec("miro"));
        available.add(new VoiceSpec("tom"));
    }
    private final SpeechQueue queue = new SpeechQueue();
    private Runnable catalogListener;
    private boolean closed;
    private final VoiceSpec unavailable = new VoiceSpec(null, "Voix");
    private VoiceSpec selectedVoice = unavailable;

    List<VoiceSpec> voices() { return new ArrayList<>(available); }
    boolean ready() { return systemTtsReady; }
    void onCatalogChanged(Runnable action) { catalogListener = action; }

    void refreshVoices() {
        if (!systemTtsReady || closed) return;
        List<Voice> local = new ArrayList<>();
        try {
            Set<Voice> voices = systemTts.getVoices();
            if (voices != null) for (Voice v : voices) {
                if (v == null || v.getLocale() == null || !"fr".equals(v.getLocale().getLanguage())
                        || v.getName() == null || v.isNetworkConnectionRequired()
                        || v.getName().toLowerCase(Locale.ROOT).contains("network")
                        || (v.getFeatures() != null && v.getFeatures().contains(TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED))) continue;
                local.add(v);
            }
        } catch (RuntimeException ignored) {
            local.clear();
        }
        local.sort(Comparator.comparingInt(Voice::getQuality).reversed()
                .thenComparingInt(v -> "CA".equals(v.getLocale().getCountry()) ? 0 : 1)
                .thenComparing(Voice::getName));
        builtins();
        Map<String,Integer> counts = new HashMap<>();
        for (Voice v : local) {
            String country = v.getLocale().getCountry();
            String region = "CA".equals(country) ? "Canada" : "FR".equals(country) ? "France"
                    : country.isEmpty() ? "Français" : country;
            int n = counts.getOrDefault(region, 0) + 1;
            counts.put(region, n);
            available.add(new VoiceSpec(v, region + " " + n));
        }
        syncLockedVoiceFromPrefs();
        if (catalogListener != null) catalogListener.run();
        notifyState();
    }

    private VoiceSpec syncLockedVoiceFromPrefs() {
        String id = prefs.getString(KEY_VOICE_ID, "");
        selectedVoice = available.isEmpty() ? unavailable : available.get(0);
        for (VoiceSpec spec : available) if (spec.id.equals(id)) selectedVoice = spec;
        return selectedVoice;
    }

    private float syncSpeedFromPrefs() {
        speedMultiplier = prefs.getFloat(KEY_SPEED_MULT, 1f);
        return speedMultiplier;
    }

    private void initSystemTts() {
        systemTts = new TextToSpeech(context, status -> mainHandler.post(() -> {
            if (closed) return;
            systemTtsReady = status == TextToSpeech.SUCCESS;
            if (systemTtsReady) {
                attachUtteranceListener();
                refreshVoices();
            } else {
                if (catalogListener != null) catalogListener.run();
                notifyState();
            }
        }));
    }

    private void attachUtteranceListener() {
        systemTts.setOnUtteranceProgressListener(new UtteranceProgressListener() {
            @Override public void onStart(String id) {
                mainHandler.post(() -> {
                    if (!isPlaying || !queue.accepts(id)) return;
                    isLoading = false;
                    notifyState();
                });
            }
            @Override public void onRangeStart(String id, int start, int end, int frame) {
                mainHandler.post(() -> {
                    if (isPlaying && queue.accepts(id)) queue.range(id, start, spoken(currentIndex).length());
                });
            }
            @Override public void onDone(String id) {
                mainHandler.post(() -> {
                    completed(id);
                });
            }
            @Override public void onError(String id) {
                mainHandler.post(() -> {
                    if (isPlaying && (queue.accepts(id) || queue.id(currentIndex + 1).equals(id)))
                        failPlayback("Lecture impossible avec cette voix. Essayez une autre voix hors ligne.");
                });
            }
        });
    }

    public interface PlaybackListener {
        default void onPlaybackError(String message) {}
        default void onSentenceCompleted(String sentence) {}
        void onStateChanged(boolean isPlaying, boolean isLoading, int currentSentenceIndex, int totalSentences, String currentSentence, String activeVoiceLabel, float speedMultiplier, int activeParagraphIndex);
    }

    private static final CopyOnWriteArrayList<FishVoiceEngine> sActiveInstances = new CopyOnWriteArrayList<>();
    private final Context context;
    private final SharedPreferences prefs;
    private PlaybackListener listener;
    private TextToSpeech systemTts;
    private volatile boolean systemTtsReady = false;
    private float speedMultiplier = 1.0f;
    private String[] sentences = new String[0];
    private int[] sentenceParagraphIndices = new int[0];
    private int currentIndex = 0;
    private volatile boolean isPlaying = false;
    private volatile boolean isLoading = false;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());

    public FishVoiceEngine(Context context) {
        this.context = context.getApplicationContext();
        this.prefs = this.context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
        narrator = new LocalNarrator(this.context);
        builtins();
        syncLockedVoiceFromPrefs();
        syncSpeedFromPrefs();
        sActiveInstances.add(this);
        initSystemTts();
    }

    public void setListener(PlaybackListener listener) {
        this.listener = listener;
        syncLockedVoiceFromPrefs();
        syncSpeedFromPrefs();
        notifyState();
    }

    public VoiceSpec getSelectedVoice() {
        return syncLockedVoiceFromPrefs();
    }

    public void setSelectedVoiceById(String voiceId) {
        for (VoiceSpec spec : available) {
            if (!spec.id.equals(voiceId)) continue;
            prefs.edit().putString(KEY_VOICE_ID, spec.id).apply();
            for (FishVoiceEngine engine : sActiveInstances) {
                engine.syncLockedVoiceFromPrefs();
                if (engine.isPlaying) engine.restart(true);
                else { engine.narrator.cancel(); engine.notifyState(); }
            }
            return;
        }
    }

    public float getSpeedMultiplier() {
        return syncSpeedFromPrefs();
    }

    public void setSpeedMultiplier(float multiplier) {
        float clamped = Math.max(0.75f, Math.min(2.0f, multiplier));
        this.speedMultiplier = clamped;
        prefs.edit().putFloat(KEY_SPEED_MULT, clamped).apply();
        for (FishVoiceEngine engine : sActiveInstances) {
            engine.speedMultiplier = clamped;
            if (engine.isPlaying) engine.restart(true);
            else { engine.narrator.cancel(); engine.notifyState(); }
        }
    }

    public boolean isPlaying() {
        return this.isPlaying;
    }

    String diagnostic() {
        if (currentIndex>=sentences.length) return "Aucune phrase en cours.";
        return "Phrase captée\n"+currentText()+"\n\nEnvoyé à "+selectedVoice.label+"\n"+spoken(currentIndex);
    }

    String currentText() { return currentIndex<sentences.length ? sentences[currentIndex] : ""; }

    public int getCurrentIndex() {
        return this.currentIndex;
    }

    public int getTotalSentences() {
        return this.sentences.length;
    }

    public int getCurrentParagraphIndex() {
        if (this.sentenceParagraphIndices == null || this.sentenceParagraphIndices.length == 0) {
            return -1;
        }
        if (this.currentIndex < 0 || this.currentIndex >= this.sentenceParagraphIndices.length) {
            return this.sentenceParagraphIndices[0];
        }
        return this.sentenceParagraphIndices[this.currentIndex];
    }

    public void speakBlocksFromParagraph(List<FishAccessibilityService.ScreenBlock> blocks, int startParagraphIndex, int startSentence) {
        if (blocks == null || blocks.isEmpty()) {
            return;
        }
        stopOtherInstances();
        syncLockedVoiceFromPrefs();
        syncSpeedFromPrefs();
        int safeStartPara = Math.max(0, Math.min(startParagraphIndex, blocks.size() - 1));
        List<String> flatSentences = new ArrayList<>();
        List<Integer> flatParaIndices = new ArrayList<>();


        for (int p = 0; p < blocks.size(); p++) {
            FishAccessibilityService.ScreenBlock block = blocks.get(p);
            List<String> sents = block.sentences;
            if (sents == null || sents.isEmpty()) {
                sents = FishAccessibilityService.splitIntoSentences(block.text);
            }
            for (int s = 0; s < sents.size(); s++) {
                String line = SpokenText.clean(sents.get(s));
                if (line != null && !line.trim().isEmpty()) {
                    flatSentences.add(line.trim());
                    flatParaIndices.add(p);
                }
            }
        }

        int startSentenceIdx = ReaderNavigation.startIndex(flatParaIndices, safeStartPara, startSentence);
        if (startSentenceIdx >= 0) {
            queue.invalidate();
            narrator.cancel();
            if (this.systemTts != null) {
                try {
                    this.systemTts.stop();
                } catch (Throwable ignored) {
                }
            }
            this.sentences = flatSentences.toArray(new String[0]);
            this.sentenceParagraphIndices = new int[flatParaIndices.size()];
            for (int i = 0; i < flatParaIndices.size(); i++) {
                this.sentenceParagraphIndices[i] = flatParaIndices.get(i);
            }
            this.currentIndex = Math.max(0, Math.min(startSentenceIdx, this.sentences.length - 1));
            this.isPlaying = true;
            this.isLoading = false;
            speakCurrentSentence();
        }
    }

    public void speakText(String rawText) {
        if (rawText == null || rawText.trim().isEmpty()) {
            return;
        }
        syncLockedVoiceFromPrefs();
        syncSpeedFromPrefs();
        stopOtherInstances();
        String effective = SpokenText.clean(rawText);
        List<String> paragraphs = SpeechText.paragraphs(effective);
        List<String> flatSentences = new ArrayList<>();
        List<Integer> flatParaIndices = new ArrayList<>();
        int pIdx = 0;
        for (String para : paragraphs) {
            String trimmed = para.trim();
            if (!trimmed.isEmpty()) {
                List<String> sents = FishAccessibilityService.splitIntoSentences(trimmed);
                for (int i = 0; i < sents.size(); i++) {
                    String line = SpokenText.clean(sents.get(i));
                    if (line.isEmpty()) continue;
                    flatSentences.add(line);
                    flatParaIndices.add(pIdx);
                }
                pIdx++;
            }
        }
        if (flatSentences.isEmpty()) {
            stopAndClear();
            return;
        }
        queue.invalidate();
        narrator.cancel();
        if (this.systemTts != null) {
            try {
                this.systemTts.stop();
            } catch (Throwable ignored) {
            }
        }
        this.sentences = flatSentences.toArray(new String[0]);
        this.sentenceParagraphIndices = new int[flatParaIndices.size()];
        for (int i = 0; i < flatParaIndices.size(); i++) {
            this.sentenceParagraphIndices[i] = flatParaIndices.get(i);
        }
        this.currentIndex = 0;
        this.isPlaying = true;
        this.isLoading = false;
        speakCurrentSentence();
    }

    private void stopOtherInstances() {
        for (FishVoiceEngine engine : sActiveInstances) {
            if (engine != this) engine.stopAndClear();
        }
    }

    public void togglePlayPause() {
        if (this.sentences.length == 0) {
            return;
        }
        if (this.isPlaying) {
            pause();
        } else {
            resume();
        }
    }

    public void pause() {
        if (selectedVoice.neural() && narrator.pauseTrack()) {
            isPlaying = false;
            isLoading = false;
            notifyState();
            return;
        }
        queue.invalidate();
        narrator.cancel();
        this.isPlaying = false;
        this.isLoading = false;
        if (this.systemTts != null) {
            try {
                this.systemTts.stop();
            } catch (Throwable ignored) {
            }
        }
        notifyState();
    }

    public void resume() {
        if (this.sentences.length == 0) {
            return;
        }
        syncLockedVoiceFromPrefs();
        syncSpeedFromPrefs();
        if (this.currentIndex < 0 || this.currentIndex >= this.sentences.length) {
            this.currentIndex = 0;
        }
        stopOtherInstances();
        this.isPlaying = true;
        if (selectedVoice.neural() && narrator.resumeTrack()) {
            notifyState();
            return;
        }
        restart(true);
    }

    public void stopAndClear() {
        queue.invalidate();
        narrator.cancel();
        this.isPlaying = false;
        this.isLoading = false;
        this.currentIndex = 0;
        this.sentences = new String[0];
        this.sentenceParagraphIndices = new int[0];
        if (this.systemTts != null) {
            try {
                this.systemTts.stop();
            } catch (Throwable ignored) {
            }
        }
        notifyState();
    }

    public void stop() {
        stopAndClear();
    }

    public void nextSentence() {
        if (this.sentences.length != 0 && this.currentIndex < this.sentences.length - 1) {
            if (!isPlaying) narrator.cancel();
            this.currentIndex++;
            if (this.isPlaying) {
                speakCurrentSentence();
            } else {
                notifyState();
            }
        }
    }

    public void previousSentence() {
        if (this.sentences.length != 0 && this.currentIndex > 0) {
            if (!isPlaying) narrator.cancel();
            this.currentIndex--;
            if (this.isPlaying) {
                speakCurrentSentence();
            } else {
                notifyState();
            }
        }
    }

    private void speakCurrentSentence() { restart(false); }

    private void restart(boolean resume) {
        if (!isPlaying || currentIndex >= sentences.length) return;
        narrator.cancel();
        if (systemTts != null && systemTtsReady) systemTts.stop();
        queue.start(currentIndex, resume);
        isLoading = true;
        notifyState();
        long deadline = SystemClock.uptimeMillis() + 8000;
        begin(queue.id(currentIndex), deadline);
    }

    private void begin(String id, long deadline) {
        if (!isPlaying || !queue.accepts(id)) return;
        String preferred = prefs.getString(KEY_VOICE_ID, "");
        if (syncLockedVoiceFromPrefs().neural() && (systemTtsReady || preferred.isEmpty()
                || preferred.startsWith("piper-") || SystemClock.uptimeMillis() >= deadline)) {
            enqueue(currentIndex, true);
            for (int i=1;i<=3;i++) enqueue(currentIndex+i,false);
            return;
        }
        if (!systemTtsReady) {
            if (SystemClock.uptimeMillis() > deadline) failPlayback("Moteur vocal indisponible.");
            else mainHandler.postDelayed(() -> begin(id, deadline), 200);
            return;
        }
        try {
            Voice voice = syncLockedVoiceFromPrefs().voice;
            if (voice == null || systemTts.setVoice(voice) != TextToSpeech.SUCCESS) {
                failPlayback("Installez une voix française hors ligne dans les réglages de synthèse vocale Android.");
                return;
            }
            systemTts.setPitch(1f);
            systemTts.setSpeechRate(syncSpeedFromPrefs());
            enqueue(currentIndex, true);
            enqueue(currentIndex + 1, false);
        } catch (RuntimeException failure) {
            failPlayback("Vérifiez la voix et le moteur de lecture Android.");
        }
    }

    void prepareNext(List<FishAccessibilityService.ScreenBlock> blocks) {
        if (!selectedVoice.neural() || !isPlaying || blocks.isEmpty()) return;
        List<String> first=blocks.get(0).sentences;
        if (first.isEmpty()) return;
        String text=FrenchPronunciation.speak(SpokenText.clean(first.get(0)), "piper-siwis".equals(selectedVoice.id));
        narrator.submit(selectedVoice.id.substring(6),text,speedMultiplier,first.size()==1 && blocks.size()>1,
                first.size()==1 && blocks.size()==1,null,null,null);
    }

    void discardPrepared() { narrator.discardWarm(); }

    private String spoken(int index) {
        return FrenchPronunciation.speak(sentences[index],"piper-siwis".equals(selectedVoice.id));
    }

    private void completed(String id) {
        if (!isPlaying || !queue.accepts(id)) return;
        if (listener != null) listener.onSentenceCompleted(sentences[currentIndex]);
        // A completed sentence may have triggered a hand-off to a new screen.
        if (!isPlaying || !queue.accepts(id)) return;
        queue.advance();
        if (++currentIndex == sentences.length) { stopAndClear(); return; }
        isLoading=selectedVoice.neural();
        notifyState();
        enqueue(currentIndex + (selectedVoice.neural()?3:1), false);
    }

    private void enqueue(int index, boolean first) {
        if (!isPlaying || index >= sentences.length) return;
        String text = spoken(index);
        if (first && queue.offset() < text.length()) text = text.substring(queue.offset());
        if (selectedVoice.neural()) {
            String id = queue.id(index);
            boolean last = index + 1 == sentences.length;
            boolean paragraph = !last && sentenceParagraphIndices[index] != sentenceParagraphIndices[index + 1];
            narrator.submit(selectedVoice.id.substring(6), text, speedMultiplier, paragraph, last, () -> {
                if (isPlaying && queue.accepts(id)) { isLoading = false; notifyState(); }
            }, () -> completed(id), () -> {
                if (isPlaying && queue.id(index).equals(id) && index>=currentIndex)
                    failPlayback("Voix intégrée indisponible. Vérifie le stockage ou choisis une voix Android.");
            });
            return;
        }
        try {
            Bundle params = new Bundle();
            params.putString("networkTts", "false");
            if (systemTts.speak(text, first ? TextToSpeech.QUEUE_FLUSH : TextToSpeech.QUEUE_ADD,
                    params, queue.id(index)) == TextToSpeech.SUCCESS) return;
        } catch (RuntimeException ignored) {}
        failPlayback("Le moteur vocal a refusé la lecture.");
    }

    private void failPlayback(String message) {
        narrator.cancel();
        pause();
        if (listener != null) listener.onPlaybackError(message);
        else android.widget.Toast.makeText(context, message, android.widget.Toast.LENGTH_LONG).show();
    }

    private void notifyState() {
        if (this.listener == null) {
            return;
        }
        listener.onStateChanged(isPlaying, isLoading, currentIndex, sentences.length,
                currentIndex < sentences.length ? sentences[currentIndex] : "",
                selectedVoice.label, speedMultiplier, getCurrentParagraphIndex());
    }

    public void shutdown() {
        closed = true;
        catalogListener = null;
        stopAndClear();
        mainHandler.removeCallbacksAndMessages(null);
        listener = null;
        sActiveInstances.remove(this);
        if (sActiveInstances.isEmpty()) LocalNarrator.close();
        if (this.systemTts != null) {
            try {
                this.systemTts.shutdown();
            } catch (Throwable ignored) {
            }
            this.systemTts = null;
        }
    }
}


