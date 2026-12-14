package app.fishreadv2;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** French sentence boundaries and bounded chunks for Android speech engines. */
final class SpeechText {
    private static final Pattern END = Pattern.compile("[.!?…]+[»”\"’)]*(?=\\s|$)");
    private static final Pattern SHORT = Pattern.compile(
            "(?iu)(?:^|\\s)(?:m|mme|mlle|dr|pr|me|st|ste|p|fig|ex|av|env|[a-z])\\.$");
    static final int LIMIT = 3000;

    static List<String> split(String raw) {
        List<String> result = new ArrayList<>();
        if (raw == null) return result;
        String text = raw.replace('\u00a0', ' ').replace('\u202f', ' ')
                .replaceAll("\\s+", " ").trim();
        Matcher m = END.matcher(text);
        int from = 0;
        while (m.find()) {
            int end = m.end();
            if (end < text.length() && SHORT.matcher(text.substring(Math.max(from, end - 10), end)).find()) continue;
            add(result, text.substring(from, end).trim());
            from = end;
        }
        add(result, text.substring(from).trim());
        return result;
    }

    private static void add(List<String> out, String part) {
        int start = 0;
        while (part.length() - start > LIMIT) {
            int end = part.lastIndexOf(' ', start + LIMIT);
            if (end <= start + LIMIT / 2) end = start + LIMIT;
            if (Character.isLowSurrogate(part.charAt(end))) end--;
            out.add(part.substring(start, end).trim());
            start = end;
        }
        String rest = part.substring(start).trim();
        if (!rest.isEmpty()) out.add(rest);
    }
}
