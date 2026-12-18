package app.fishreadv2;

import android.content.Context;
import android.content.SharedPreferences;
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
        VoiceSpec(String id,String label) { this.id=id; this.label=label; }
        boolean pocket() { return id.startsWith("pocket-"); }
    }

    private final List<VoiceSpec> available = java.util.Arrays.asList(
        new VoiceSpec("super-0","Féminine 1"),
        new VoiceSpec("super-5","Masculine 1"),
        new VoiceSpec("super-2","Féminine 2"),
        new VoiceSpec("super-7","Masculine 2"),
        new VoiceSpec("pocket-estelle","Estelle"),
        new VoiceSpec("pocket-paul","Paul"));
    private final LocalNarrator narrator;
    private final SpeechQueue queue = new SpeechQueue();
    private VoiceSpec selectedVoice = available.get(0);

    List<VoiceSpec> voices() { return new ArrayList<>(available); }

    private VoiceSpec syncLockedVoiceFromPrefs() {
        String id = prefs.getString(KEY_VOICE_ID, "");
        selectedVoice = available.get(VoicePacks.ready(context,true)?4:0);
        for (VoiceSpec spec : available) if (spec.id.equals(id)) selectedVoice = spec;
        if (!VoicePacks.ready(context,selectedVoice.pocket())) {
            selectedVoice=available.get(0);
            if (!VoicePacks.ready(context,false) && VoicePacks.ready(context,true))
                selectedVoice=available.get(4);
        }
        return selectedVoice;
    }

    private float syncSpeedFromPrefs() {
        speedMultiplier = prefs.getFloat(KEY_SPEED_MULT, 1f);
        return speedMultiplier;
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
    private float speedMultiplier = 1.0f;
    private String[] sentences = new String[0];
    private int[] sentenceParagraphIndices = new int[0];
    private int currentIndex = 0;
    private volatile boolean isPlaying = false;
    private volatile boolean isLoading = false;

    public FishVoiceEngine(Context context) {
        this.context = context.getApplicationContext();
        this.prefs = this.context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
        narrator = new LocalNarrator(this.context);
        syncLockedVoiceFromPrefs();
        syncSpeedFromPrefs();
        sActiveInstances.add(this);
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
            if (!spec.id.equals(voiceId) || !VoicePacks.ready(context,spec.pocket())) continue;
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

    String phraseAt(int index) { return index<0 || index>=sentences.length ? "" : sentences[index]; }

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

    void readBook(Book book,int at){
        stopOtherInstances();
        syncSpeedFromPrefs();
        sentences=book.lines.toArray(new String[0]);
        sentenceParagraphIndices=new int[sentences.length];
        for(int i=0;i<sentences.length;i++) sentenceParagraphIndices[i]=book.paragraphs.get(i);
        currentIndex=Math.max(0,Math.min(at,sentences.length-1));
        isPlaying=true;
        restart(false);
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
        if (narrator.pauseTrack()) {
            isPlaying = false;
            isLoading = false;
            notifyState();
            return;
        }
        queue.invalidate();
        narrator.cancel();
        this.isPlaying = false;
        this.isLoading = false;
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
        if (narrator.resumeTrack()) {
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
        queue.start(currentIndex, resume);
        isLoading = true;
        notifyState();
        syncLockedVoiceFromPrefs();
        if (!VoicePacks.ready(context,selectedVoice.pocket())) {
            failPlayback("Ouvre Vespr Vox → Voix pour télécharger une voix.");
            return;
        }
        submitted=currentIndex;
        fillQueue();
    }

    private int submitted;
    private void fillQueue(){
        while(isPlaying && submitted<sentences.length && submitted<=currentIndex+3) enqueue(submitted++);
    }

    // Append only the confirmed unseen suffix. Never cancel a track because the screen moved.
    void appendBlocks(List<FishAccessibilityService.ScreenBlock> tail) {
        if (!isPlaying || sentences.length==0 || tail.isEmpty()) return;
        int count=0;
        for(FishAccessibilityService.ScreenBlock b:tail) count+=b.sentences.size();
        int index=sentences.length, paragraph=sentenceParagraphIndices[index-1];
        sentences=java.util.Arrays.copyOf(sentences,index+count);
        sentenceParagraphIndices=java.util.Arrays.copyOf(sentenceParagraphIndices,index+count);
        for(FishAccessibilityService.ScreenBlock b:tail){
            paragraph++;
            for(String sentence:b.sentences){
                sentences[index]=sentence;
                sentenceParagraphIndices[index++]=paragraph;
            }
        }
        fillQueue();
        notifyState();
    }

    void prepareNext(List<FishAccessibilityService.ScreenBlock> blocks) {
        if (!isPlaying || blocks.isEmpty()) return;
        List<String> first=blocks.get(0).sentences;
        if (first.isEmpty()) return;
        String text=FrenchPronunciation.prepare(SpokenText.clean(first.get(0)), selectedVoice.pocket());
        narrator.submit(selectedVoice.id,text,speedMultiplier,first.size()==1 && blocks.size()>1,
                first.size()==1 && blocks.size()==1,null,null,null);
    }

    void discardPrepared() { narrator.discardWarm(); }

    private String spoken(int index) {
        return FrenchPronunciation.prepare(sentences[index],selectedVoice.pocket());
    }

    private void completed(String id) {
        if (!isPlaying || !queue.accepts(id)) return;
        if (listener != null) listener.onSentenceCompleted(sentences[currentIndex]);
        // A completed sentence may have triggered a hand-off to a new screen.
        if (!isPlaying || !queue.accepts(id)) return;
        queue.advance();
        if (++currentIndex == sentences.length) { stopAndClear(); return; }
        isLoading=true;
        notifyState();
        fillQueue();
    }

    private void enqueue(int index) {
        if (!isPlaying || index >= sentences.length) return;
        String id = queue.id(index);
        boolean last = index + 1 == sentences.length;
        boolean paragraph = !last && sentenceParagraphIndices[index] != sentenceParagraphIndices[index + 1];
        narrator.submit(selectedVoice.id, spoken(index), speedMultiplier, paragraph, last, () -> {
            if (isPlaying && queue.accepts(id)) { isLoading = false; notifyState(); }
        }, () -> completed(id), () -> {
            if (isPlaying && queue.id(index).equals(id) && index>=currentIndex)
                failPlayback("Synthèse indisponible. Vérifie l’espace libre ou essaie l’autre moteur.");
        });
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
        stopAndClear();
        listener = null;
        sActiveInstances.remove(this);
        if (sActiveInstances.isEmpty()) LocalNarrator.close();
    }
}


