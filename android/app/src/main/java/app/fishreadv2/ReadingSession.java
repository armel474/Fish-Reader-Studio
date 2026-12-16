package app.fishreadv2;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Reading intent belongs to one explicitly selected application window/document. */
final class ReadingSession {
    private boolean loaded;
    private boolean following;
    private String scope = "";
    private final List<String> recent = new ArrayList<>();
    private static final Pattern WORD = Pattern.compile("[\\p{L}\\p{M}\\p{N}]+");

    void load(String documentScope) {
        clear();
        loaded = true;
        scope = documentScope == null ? "" : documentScope;
    }

    boolean hasDocument() { return loaded; }
    boolean matches(String candidate) { return loaded && !scope.isEmpty() && scope.equals(candidate); }
    boolean hasScreenSource() { return loaded && !scope.isEmpty(); }
    void play() { if (loaded) following = true; }
    void chooseStart() { if (loaded) { recent.clear(); following = true; } }
    void pause() { following = false; }
    boolean follows(String candidate, boolean enabled) { return enabled && following && matches(candidate); }

    void clear() {
        loaded = false;
        following = false;
        scope = "";
        recent.clear();
    }

    void sentenceCompleted(String sentence) {
        if (!loaded) return;
        String key = normalize(sentence);
        if (!key.isEmpty()) recent.add(key);
        if (recent.size() > 64) recent.remove(0);
    }

    ContinuousReading.Cut afterCurrent(List<String> visible,String inFlight) {
        List<String> history=new ArrayList<>(recent);
        if (!inFlight.isEmpty()) history.add(inFlight);
        return ContinuousReading.continuation(history,visible);
    }

    /** Only skip a contiguous overlap ending at the latest completed sentence. */
    int firstUnread(List<String> visible) {
        int n = recent.size();
        if (n == 0) return 0;
        List<String> keys = new ArrayList<>();
        for (String s : visible) keys.add(normalize(s));
        for (int end = 0; end < keys.size(); end++) {
            String key = keys.get(end);
            String last = recent.get(n-1);
            boolean clipped = key.length() >= 20 && last.endsWith(" " + key);
            if (!key.equals(last) && !clipped) continue;
            int matched = 1;
            while (matched <= end && matched < n &&
                    keys.get(end-matched).equals(recent.get(n-1-matched))) matched++;
            if (matched == end+1 || matched >= 2 || key.length() >= 28) return end+1;
        }
        return 0;
    }

    /** Match a clear word overlap when OCR completes a sentence cut by the screen edge. */
    int prefixLength(String sentence) {
        if (recent.isEmpty()) return 0;
        String last = recent.get(recent.size()-1);
        Matcher m = WORD.matcher(sentence);
        int words = 0, cut = 0;
        while (m.find() && ++words <= 80) {
            if (words < 5) continue;
            String prefix = normalize(sentence.substring(0,m.end()));
            if (prefix.length() >= 22 && (prefix.equals(last) || last.endsWith(" " + prefix))) cut = m.end();
        }
        if (cut == 0) return 0;
        Matcher rest = WORD.matcher(sentence);
        return rest.find(cut) ? rest.start() : sentence.length();
    }

    private static String normalize(String value) {
        return Normalizer.normalize(value == null ? "" : value, Normalizer.Form.NFC)
                .toLowerCase(Locale.ROOT).replaceAll("[^\\p{L}\\p{M}\\p{N}]+"," ").trim();
    }
}
