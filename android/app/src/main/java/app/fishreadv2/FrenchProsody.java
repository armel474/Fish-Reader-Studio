package app.fishreadv2;

import java.util.Arrays;
import java.util.regex.Pattern;

/** Internal punctuation stays with the voice model for the entire sentence. */
final class FrenchProsody {
    private static final Pattern CLOSE = Pattern.compile("[\\s»”’\"\\])]+$");
    private static final Pattern OPEN_QUESTION = Pattern.compile(
            "(?iu)^[«“\"\\s]*(kèsse|qui|quoi|quand|où|pourquoi|comment|combien|quel(?:le)?s?)\\b");

    static float rate(String voice, String text, float speed) {
        return rate(text, speed) * ("tom".equals(voice) ? .96f : "miro".equals(voice) ? 1.04f : 1f);
    }

    static float[] render(String voice, float[] pcm, int hz, String text, int pause) {
        // Bound model padding without removing the low-energy attack of a consonant.
        int lo=0, hi=pcm.length;
        while (lo<hi && Math.abs(pcm[lo])<.0005f) lo++;
        while (hi>lo && Math.abs(pcm[hi-1])<.0005f) hi--;
        if (lo<hi) {
            int start=Math.max(0,lo-hz/20);
            int end=pause==0 ? pcm.length : Math.min(pcm.length,hi+hz*Math.max(110,pause)/1000);
            if (start>0 || end<pcm.length) pcm=Arrays.copyOfRange(pcm,start,end);
        }
        if ("siwis".equals(voice) && text.startsWith("Kèsse")) {
            // Leave a short preroll for the initial plosive on a newly opened track.
            float[] body = shape(pcm,hz,text,pause);
            int lead = hz / 16;
            float[] out = new float[lead+body.length];
            System.arraycopy(body,0,out,lead,body.length);
            return out;
        }
        if (!"tom".equals(voice)) return shape(pcm, hz, text, pause);
        return shape(pcm,hz,"",pause);
    }

    static int pauseMs(String text, boolean paragraph, float speed) {
        String end = CLOSE.matcher(text).replaceFirst("");
        int ms = end.endsWith("…") || end.endsWith("...") ? 490
                : end.endsWith("?") ? 380 : end.endsWith("!") ? 340
                : end.endsWith(".") ? 300 : end.endsWith(";") ? 230
                : end.endsWith(":") ? 260 : end.endsWith(",") ? 145 : 65;
        if (paragraph && !end.endsWith(",") && !end.endsWith(";") && !end.endsWith(":")) ms = Math.max(ms, 440);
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
