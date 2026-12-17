package app.fishreadv2;

import java.util.regex.Pattern;
import java.util.regex.Matcher;

/** Speech-only substitutions. Never change the source text used for selection or matching. */
final class FrenchPronunciation {
    private static final String GAP = "[ \\u00a0\\u202f]*";
    private static final String SEP = GAP+"(?:\\."+GAP+")?";
    private static final Pattern CHAT = token("(?i:chat"+GAP+"g"+SEP+"p"+SEP+"t)");
    private static final Pattern GPT = token("G"+SEP+"P"+SEP+"T");
    private static final Pattern PME = token("P"+SEP+"M"+SEP+"E[s]?");
    private static final Pattern TPE = token("T"+SEP+"P"+SEP+"E[s]?");
    private static final Pattern SEO = token("S"+SEP+"E"+SEP+"O");
    private static final Pattern IA = token("I"+SEP+"A");
    private static final Pattern QUESTION = Pattern.compile(
            "(?iu)^([\\s«“\"‘(–—-]*)qu"+GAP+"['’ʼ]"+GAP+"est"+GAP+"[-‐‑–]"+GAP+"ce(?![\\p{L}\\p{N}_])");
    private static Pattern token(String value) {
        return Pattern.compile("(?<![\\p{L}\\p{N}_@/])"+value+"(?![\\p{L}\\p{N}_@])");
    }
    static boolean standalone(String text) {
        if(text.endsWith(".")) text=text.substring(0,text.length()-1);
        return SEO.matcher(text).matches() || IA.matcher(text).matches() || CHAT.matcher(text).matches() || PME.matcher(text).matches() || TPE.matcher(text).matches() || GPT.matcher(text).matches();
    }
    // Only join explicit, known OCR splits. Do not autocomplete unknown fragments.
    static String repair(String source) {
        return source.replace("\u00ad","").replace("\u200b","")
                .replaceAll("(?iu)\\b(sou) (vent)\\b|\\b(souv) (ent)\\b|\\b(so) (uvent)\\b","$1$2$3$4$5$6")
                .replaceAll("(?iu)\\b(vo) (us|ulez)\\b","$1$2")
                .replaceAll("(?iu)\\b(vou) (lez|s)\\b","$1$2");
    }

    static String prepare(String source,boolean pocket) {
        String clean=repair(source).replaceAll("https?://\\S+", "lien web").replace('•', ',');
        if (pocket) {
            clean=CHAT.matcher(clean).replaceAll("ChatGPT");
            clean=SEO.matcher(clean).replaceAll("S E O");
            clean=PME.matcher(clean).replaceAll("PME");
            clean=IA.matcher(clean).replaceAll("I A");
            return FrenchNumbers.expand(clean);
        }
        return speak(clean,false);
    }

    static String speak(String source,boolean siwis) {
        String s=repair(source).replaceAll("https?://\\S+", "lien web").replace('•', ',');
        s=token("DigiHunt").matcher(s).replaceAll("Didji Heunte");
        s=token("Squarespace").matcher(s).replaceAll("Squère spèce");
        s=token("Wix").matcher(s).replaceAll("Ouix");
        s=CHAT.matcher(s).replaceAll("tchate gé pé té");
        s=GPT.matcher(s).replaceAll("gé pé té");
        s=PME.matcher(s).replaceAll("pé aime heu");
        s=TPE.matcher(s).replaceAll("té pé heu");
        s=SEO.matcher(s).replaceAll("èsse hé eau");
        s=IA.matcher(s).replaceAll("i ah");
        if(siwis) s=QUESTION.matcher(s).replaceFirst("$1Kèsse");
        return FrenchNumbers.expand(s);
    }
}
