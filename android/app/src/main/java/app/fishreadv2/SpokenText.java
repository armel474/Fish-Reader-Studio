package app.fishreadv2;

import java.util.regex.Pattern;

/** Shared input for OCR, accessibility, clipboard, Piper and Android TTS. */
final class SpokenText {
    private static final Pattern ICON_LABEL = Pattern.compile(
            "(?iu)^(?:open_in_new|arrow_outward|external[_ -]link|lien externe|ouvrir dans un nouvel onglet|opens? in (?:a )?new tab|flèche (?:diagonale |vers le haut )?(?:vers la droite|à droite))$");
    private static final Pattern TRAILING = Pattern.compile(
            "(?iu)\\s+(?:open_in_new|arrow_outward|\\[(?:external link|lien externe)\\]|\\((?:ouvre dans un nouvel onglet|opens in a new tab)\\))$");

    private static boolean icon(int c) {
        return (c >= 0x2190 && c <= 0x21ff) || (c >= 0x27f0 && c <= 0x27ff)
                || (c >= 0x2900 && c <= 0x297f) || (c >= 0x2b00 && c <= 0x2b11)
                || (c >= 0x25a0 && c <= 0x25ff) || (c >= 0x2600 && c <= 0x27bf && c != '✕' && c != '✖')
                || (c >= 0x1f300 && c <= 0x1faff) || (c >= 0x1f1e6 && c <= 0x1f1ff)
                || (c >= 0x23e9 && c <= 0x23fa) || c == 0xfffc || c == 0x20e3
                || c == 0x2b50 || c == 0x2b55 || Character.getType(c) == Character.PRIVATE_USE;
    }

    static String clean(String raw) {
        if (raw == null || raw.isEmpty()) return "";
        StringBuilder out = new StringBuilder(raw.length());
        boolean removed = false;
        for (int i = 0; i < raw.length();) {
            int cp = raw.codePointAt(i);
            i += Character.charCount(cp);
            if (cp == 0xfe0f || cp == 0xfe0e || cp == 0x200d || (cp >= 0xe0020 && cp <= 0xe007f)) continue;
            if (icon(cp)) { removed = true; continue; }
            if (removed && out.length() > 0 && Character.isLetterOrDigit(cp)
                    && Character.isLetterOrDigit(out.codePointBefore(out.length()))) out.append(' ');
            removed = false;
            out.appendCodePoint(cp);
        }
        String value = out.toString().replaceAll("[\\t \\u00a0]+", " ")
                .replaceAll(" +([.,])", "$1").trim();
        if (ICON_LABEL.matcher(value).matches()) return "";
        return TRAILING.matcher(value).replaceFirst("").trim();
    }
}
