package app.fishreadv2;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** French sentence boundaries and bounded chunks for Android speech engines. */
final class SpeechText {
    private static final Pattern END = Pattern.compile(
            "[.!?…]+(?:[\\s]*[»”\"’)\\]])*(?=\\s|$)|[!?…]+(?=\\p{Lu})|(?<=[\\p{Ll}\\p{Sc}%])\\.(?=\\p{Lu}\\p{Ll})");
    private static final Pattern SHORT = Pattern.compile(
            "(?iu)(?:^|\\s)(?:m|mme|mlle|dr|pr|me|st|ste|p|fig|ex|av|env|[a-z])\\.$");
    private static final Pattern LIST = Pattern.compile("^(?:[•▪◦–—-]|\\d+[.)])\\s+");
    private static final Pattern SOFT_BREAK = Pattern.compile("[,;:](?=\\s)");
    static final int LIMIT = 320;

    static String nativeSpan(String source,String visual) {
        String full=source.replaceAll("\\s+"," ").trim();
        String sample=visual.replaceAll("\\s+"," ").trim();
        if (sample.length()<32 || full.length()<24 || full.length()>100000) return null;
        StringBuilder compact=new StringBuilder();
        int[] positions=new int[full.length()];
        for (int i=0;i<full.length();i++) {
            char c=full.charAt(i);
            if (Character.isSpaceChar(c)) continue;
            positions[compact.length()]=i;
            compact.append(Character.toLowerCase(c));
        }
        String seen=sample.replaceAll("[\\s\\p{Z}]+","").toLowerCase(java.util.Locale.ROOT);
        if (seen.length()<24) return null;
        int a=compact.indexOf(seen);
        if (a<0 || a!=compact.lastIndexOf(seen)) return null;
        return full.substring(positions[a],positions[a+seen.length()-1]+1);
    }

    private static final Pattern LINK_WORD=Pattern.compile(
            "(?iu)\\b(?:sur|du|des|les|dans|avec|au|aux|selon|le|la|entre|vers|par|en|auprès de)$");
    private static final Pattern QUEBEC_DOT=Pattern.compile("(?iu)\\bqu[eé]bec *\\.$");
    private static final Pattern CA_START=Pattern.compile("(?iu)^ *ca(?![\\p{L}\\p{N}])");
    private static final Pattern PROFILE=Pattern.compile("(?iu)\\bprofil$");
    private static final Pattern GOOGLE=Pattern.compile("(?iu)^google\\b");

    static boolean continues(String left, String right) {
        left = left.trim();
        right = right.trim();
        if (left.isEmpty() || right.isEmpty() || LIST.matcher(right).find()) return false;
        if (LINK_WORD.matcher(left).find()
                || (QUEBEC_DOT.matcher(left).find() && CA_START.matcher(right).lookingAt())
                || (PROFILE.matcher(left).find() && GOOGLE.matcher(right).lookingAt())) return true;
        if (left.endsWith(",") || left.endsWith(";")) return true;
        if (left.endsWith(" ou") || left.endsWith(" et") || left.endsWith(" chez")
                || left.endsWith(" de") || left.endsWith(" une") || left.endsWith(" un")
                || left.endsWith(" à") || left.endsWith(" pour") || left.endsWith("Chez")) return true;
        if (!Character.isLowerCase(right.codePointAt(0))) return false;
        int last = left.codePointBefore(left.length());
        return Character.isLetterOrDigit(last) || last == '’' || last == '\'' || last == '-';
    }

    static String join(String a, String b) {
        return a + (a.endsWith("-") || a.endsWith("’") || a.endsWith("'") ? "" : " ") + b;
    }

    static List<String> paragraphs(String raw) {
        List<String> result = new ArrayList<>();
        boolean blank = true;
        for (String line : raw.replaceAll("\u00ad[ \\t]*\\r?\\n[ \\t]*", "").replace("\u00ad","").split("\\r?\\n")) {
            String text = line.trim();
            if (text.isEmpty()) { blank = true; continue; }
            int i = result.size()-1;
            if (!blank && continues(result.get(i), text)) result.set(i, join(result.get(i), text));
            else result.add(text);
            blank = false;
        }
        return result;
    }

    static List<String> split(String raw) {
        List<String> result = new ArrayList<>();
        if (raw == null) return result;
        for (String paragraph : paragraphs(raw)) {
            String text = paragraph.replace('\u00a0', ' ').replace('\u202f', ' ')
                    .replaceAll("\\s+", " ").replaceAll("\\s+([,.])", "$1").trim();
            Matcher m = END.matcher(text);
            int from = 0;
            while (m.find()) {
                int end = m.end();
                if (end < text.length()) {
                    if (text.charAt(m.start())=='.' && CA_START.matcher(text).region(end,text.length()).lookingAt()
                            && (text.charAt(end)!=' ' || QUEBEC_DOT.matcher(text).region(from,end).find())) continue;
                    if (SHORT.matcher(text.substring(Math.max(from, end - 10), end)).find()) continue;
                    if (m.start() == 1 && text.charAt(1) == '.' && Character.isDigit(text.charAt(0))) continue;
                    if ((m.group().startsWith("…") || m.group().startsWith("..."))
                            && Character.isLowerCase(text.codePointAt(end + (text.charAt(end)==' ' ? 1 : 0)))) continue;
                    if (text.charAt(end) != ' ' && text.charAt(m.start()) == '.') {
                        String token = text.substring(text.lastIndexOf(' ', m.start())+1,end);
                        if (token.contains("/") || token.contains("@") || token.indexOf('.') < token.length()-1) continue;
                    }
                }
                add(result, text.substring(from, end).trim());
                from = end;
            }
            add(result, text.substring(from).trim());
        }
        return result;
    }

    private static void add(List<String> out, String part) {
        int start = 0;
        while (part.length() - start > LIMIT) {
            int end = part.lastIndexOf(' ', start + LIMIT);
            Matcher breakAt = SOFT_BREAK.matcher(part).region(start + LIMIT / 2, start + LIMIT);
            while (breakAt.find()) end = breakAt.end();
            if (end <= start + LIMIT / 2) end = start + LIMIT;
            if (Character.isLowSurrogate(part.charAt(end))) end--;
            out.add(part.substring(start, end).trim());
            start = end;
        }
        String rest = part.substring(start).trim();
        if (!rest.isEmpty()) out.add(rest);
    }
}
