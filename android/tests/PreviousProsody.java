package app.fishreadv2;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Frozen 1.7 reference used only by the listening comparison. */
final class PreviousProsody {
    private static final Pattern BREAK = Pattern.compile("[,;:](?=\\s+\\S)");
    private static final Pattern CLOSE = Pattern.compile("[\\s»”’\"\\])]+$");
    private static final Pattern OPEN_QUESTION = Pattern.compile(
            "(?iu)^[«“\"\\s]*(qui|quoi|quand|où|pourquoi|comment|combien|quel(?:le)?s?)\\b");

    static List<String> clauses(String text) {
        List<String> parts = new ArrayList<>();
        Matcher m = BREAK.matcher(text);
        int from = 0;
        while (m.find()) {
            String part = text.substring(from, m.end()).trim();
            String rest = text.substring(m.end()).trim();
            if (part.length() < 3 || rest.length() < 3) continue;
            if (text.charAt(m.start()) == ',' && (part.length() < 12 || rest.length() < 9)) continue;
            if (text.charAt(m.start()) == ':' && part.matches(".*\\d\\s*:$") && Character.isDigit(rest.charAt(0))) continue;
            if (parts.size() == 5) break;
            parts.add(part);
            from = m.end();
        }
        parts.add(text.substring(from).trim());
        return parts;
    }

    static int pauseMs(String text, boolean paragraph, float speed) {
        String end = CLOSE.matcher(text).replaceFirst("");
        int ms = end.endsWith("…") || end.endsWith("...") ? 490
                : end.endsWith("?") ? 380 : end.endsWith("!") ? 340
                : end.endsWith(".") ? 300 : end.endsWith(";") ? 230
                : end.endsWith(":") ? 260 : end.endsWith(",") ? 145 : 65;
        if (paragraph) ms = Math.max(ms, 440);
        return Math.round(ms / (float)Math.sqrt(Math.max(.75f, speed)));
    }

    static float rate(String text, float speed) {
        String end = CLOSE.matcher(text).replaceFirst("");
        float factor = end.endsWith("?") ? .97f : end.endsWith("…") || end.endsWith("...") ? .94f : 1f;
        return speed * factor;
    }

    // Ease the pitch over the final voiced syllable, without shifting the entire voice.
    static float[] shape(float[] pcm, int hz, String text, int pause) {
        int last = pcm.length;
        while (last > 0 && Math.abs(pcm[last - 1]) < .003f) last--;
        if (last == 0) return pcm;
        String end = CLOSE.matcher(text).replaceFirst("");
        double slope = end.endsWith("?") && !OPEN_QUESTION.matcher(text).find() ? .048
                : end.endsWith(".") || end.endsWith("!") ? -.024 : 0;
        int span = Math.min(last / 3, hz * 24 / 100);
        int start = last - span;
        int tail = Math.max(0, pcm.length - last);
        int extra = Math.max(0, hz * pause / 1000 - tail);
        if (span < 2 || slope == 0) return Arrays.copyOf(pcm, pcm.length + extra);
        float[] out = Arrays.copyOf(pcm, pcm.length + extra + span / 10 + 4);
        int write = start;
        for (double pos = start; pos < last;) {
            int i = (int)pos;
            double t = (pos - start) / span;
            out[write++] = (float)(pcm[i] + (pcm[Math.min(i+1, pcm.length-1)] - pcm[i]) * (pos-i));
            pos += 1 + slope * t * t * (3 - 2*t);
        }
        System.arraycopy(pcm, last, out, write, tail);
        Arrays.fill(out, write + tail, write + tail + extra, 0f);
        return Arrays.copyOf(out, write + tail + extra);
    }
}
