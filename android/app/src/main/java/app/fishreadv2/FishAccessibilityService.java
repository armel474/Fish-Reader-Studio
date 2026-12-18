package app.fishreadv2;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.GestureDescription;
import android.content.Context;
import android.graphics.Path;
import android.graphics.Rect;
import android.graphics.RectF;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.Parcelable;
import android.text.TextUtils;
import android.util.DisplayMetrics;
import android.view.WindowManager;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Lecture de l'écran via l'arbre d'accessibilité.
 *
 * Principes (v1.3) :
 * 1. On ne garde que le texte réellement visible (bornes coupées à l'écran, nœuds hors écran rejetés).
 * 2. Dans un navigateur ou une WebView, on ne lit que la zone de contenu (pas la barre d'URL ni les onglets).
 * 3. Un nœud qui porte du texte n'est jamais relu via ses enfants (fin des répétitions).
 * 4. Les petits nœuds en ligne (liens, gras) sont fusionnés avec leurs voisins dans l'ordre de l'arbre
 *    pour former des paragraphes complets (fin des mots sautés et des phrases coupées).
 * 5. Chaque paragraphe garde une référence à ses nœuds sources : la surbrillance suit le défilement.
 */
public class FishAccessibilityService extends AccessibilityService {
    private static final String OWN_PACKAGE = "app.fishreadv2";

    private static FishAccessibilityService instance;
    private static volatile String lastCopiedOrSelectedText = "";
    private static volatile ScreenChangeListener screenChangeListener;

    // Fin de phrase = ponctuation (+ guillemets fermants éventuels) suivie d'un espace.
    private static final Pattern SENTENCE_BOUNDARY = Pattern.compile("(?<=[.!?…]\\s?[»”\"’)]{0,2})\\s+(?![»”\"’)])");
    private static final Pattern ABBREVIATION_END = Pattern.compile(
            "(?i)(?:^|\\s)(?:M|Mme|Mmes|MM|Mlle|Dr|Me|St|Ste|p|ex|etc|av|boul|art|no|vol|chap)\\.$");
    private static final Pattern SOCIAL_HEADER_PREFIX_PATTERN = Pattern.compile(
            "^(?:.{1,55}?\\b(?:Suivre|Follow|Sponsorisé|Suggested for you)\\b.{0,45}?(?:Public|Amis|Friends|\\b\\d+\\s*(?:h|min|j|sem|m|s|d)\\b)[\\s·•:\\-–—]*)+",
            Pattern.CASE_INSENSITIVE
    );
    private static final Pattern PURE_TIMESTAMP_OR_COUNTER_PATTERN = Pattern.compile(
            "^(?:\\d+\\s*(?:h|min|s|j|sem|an|ans|d|w|y)|\\d+[.,]?\\d*\\s*[kKmM]?\\s*(?:J'aime|commentaires?|partages?|vues?)|[·•\\s\\d:+\\-/]+)$",
            Pattern.CASE_INSENSITIVE
    );
    private static final Pattern BROWSER_CHROME_ID_PATTERN = Pattern.compile(
            "(?i)(toolbar|url_bar|omnibox|location_bar|tab_switcher|tabs?_|menu_button|bottom_bar|search_box|home_button)"
    );

    public interface ScreenChangeListener {
        void onScreenScrolledOrChanged();
    }

    /** Un morceau de texte provenant d'un seul nœud d'accessibilité. */
    public static class Segment {
        public final AccessibilityNodeInfo node;
        public final String nodeText;
        public final int nodeStart;
        public final int nodeEnd;
        public int blockStart;
        public int blockEnd;
        public final Rect initialBounds;

        Segment(AccessibilityNodeInfo node, String nodeText, int nodeStart, int nodeEnd, Rect bounds) {
            this.node = node;
            this.nodeText = nodeText;
            this.nodeStart = nodeStart;
            this.nodeEnd = nodeEnd;
            this.initialBounds = new Rect(bounds);
        }
    }

    /** Un paragraphe lisible à l'écran. */
    public static class ScreenBlock {
        public final String text;
        public final Rect bounds;
        public final List<String> sentences;
        public final List<int[]> sentenceRanges;
        public final List<Segment> segments;

        public ScreenBlock(String text, Rect bounds, List<String> sentences) {
            this(text, bounds, sentences, new ArrayList<int[]>(), new ArrayList<Segment>());
        }

        ScreenBlock(String text, Rect bounds, List<String> sentences, List<int[]> ranges, List<Segment> segments) {
            this.text = text;
            this.bounds = new Rect(bounds);
            this.sentences = sentences == null ? new ArrayList<String>() : sentences;
            this.sentenceRanges = ranges == null ? new ArrayList<int[]>() : ranges;
            this.segments = segments == null ? new ArrayList<Segment>() : segments;
        }
    }

    private static class RawText {
        final AccessibilityNodeInfo node;
        final String text;
        final Rect bounds;
        final int start;
        final int end;

        RawText(AccessibilityNodeInfo node, String text, Rect bounds, int start, int end) {
            this.node = node;
            this.text = text;
            this.bounds = bounds;
            this.start = start;
            this.end = end;
        }
    }

    public static FishAccessibilityService getInstance() {
        return instance;
    }

    public static void setScreenChangeListener(ScreenChangeListener listener) {
        screenChangeListener = listener;
    }

    public static String getLastCopiedOrSelectedText() {
        return lastCopiedOrSelectedText;
    }

    public static void setLastCopiedOrSelectedText(String text) {
        if (text != null && text.trim().length() >= 2) {
            lastCopiedOrSelectedText = text.trim();
        }
    }

    @Override
    protected void onServiceConnected() {
        super.onServiceConnected();
        instance = this;
    }

    @Override
    public void onAccessibilityEvent(AccessibilityEvent event) {
        instance = this;
        if (event == null) {
            return;
        }
        CharSequence pkgChar = event.getPackageName();
        if (pkgChar != null && OWN_PACKAGE.contentEquals(pkgChar)) {
            return;
        }
        int type = event.getEventType();
        if (type == AccessibilityEvent.TYPE_VIEW_TEXT_SELECTION_CHANGED) {
            captureSelectionFromEvent(event);
        } else if (type == AccessibilityEvent.TYPE_VIEW_SCROLLED
                || type == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
            ScreenChangeListener l = screenChangeListener;
            if (l != null) {
                l.onScreenScrolledOrChanged();
            }
        }
    }

    private void captureSelectionFromEvent(AccessibilityEvent event) {
        try {
            AccessibilityNodeInfo source = event.getSource();
            if (source == null) {
                return;
            }
            CharSequence text = source.getText();
            int s = source.getTextSelectionStart();
            int e = source.getTextSelectionEnd();
            if (text != null && s >= 0 && e > s && e <= text.length()) {
                String selected = text.subSequence(s, e).toString().trim();
                if (selected.length() >= 2) {
                    lastCopiedOrSelectedText = selected;
                }
            }
        } catch (Throwable ignored) {
        }
    }

    @Override
    public void onInterrupt() {
    }

    @Override
    public void onDestroy() {
        if (instance == this) {
            instance = null;
        }
        super.onDestroy();
    }

    // ---------------------------------------------------------------------------------------------
    // Scan
    // ---------------------------------------------------------------------------------------------

    public Rect getScreenRect() {
        DisplayMetrics dm = new DisplayMetrics();
        try {
            WindowManager wm = (WindowManager) getSystemService(Context.WINDOW_SERVICE);
            wm.getDefaultDisplay().getRealMetrics(dm);
        } catch (Throwable t) {
            dm = getResources().getDisplayMetrics();
        }
        return new Rect(0, 0, dm.widthPixels, dm.heightPixels);
    }

    private float density() {
        return getResources().getDisplayMetrics().density;
    }

    /** Peut être appelé hors du fil principal. */
    public List<ScreenBlock> captureStructuredScreenBlocks() {
        List<ScreenBlock> blocks = new ArrayList<>();
        AccessibilityNodeInfo root = findContentRoot();
        if (root == null) {
            return blocks;
        }
        Rect screen = getScreenRect();
        // Zone utile : on exclut la barre d'état (le texte qui s'y trouve n'est jamais du contenu).
        int statusBar = Math.round(24 * density());
        Rect usable = new Rect(screen.left, screen.top + statusBar, screen.right, screen.bottom);

        AccessibilityNodeInfo scope = findLargestWebView(root, usable);
        List<RawText> raw = new ArrayList<>();
        collectTextNodes(scope != null ? scope : root, usable, raw, 0);
        blocks = buildParagraphs(raw, usable);
        return blocks;
    }

    private AccessibilityNodeInfo findContentRoot() {
        try {
            AccessibilityNodeInfo root = getRootInActiveWindow();
            if (root != null && root.getPackageName() != null
                    && !OWN_PACKAGE.contentEquals(root.getPackageName())) {
                return root;
            }
            // L'appli active est la nôtre (bulle touchée) : on prend la plus grande fenêtre d'application.
            List<android.view.accessibility.AccessibilityWindowInfo> windows = getWindows();
            AccessibilityNodeInfo best = null;
            long bestArea = 0;
            Rect r = new Rect();
            for (android.view.accessibility.AccessibilityWindowInfo w : windows) {
                if (w.getType() != android.view.accessibility.AccessibilityWindowInfo.TYPE_APPLICATION) {
                    continue;
                }
                AccessibilityNodeInfo wr = w.getRoot();
                if (wr == null || wr.getPackageName() == null || OWN_PACKAGE.contentEquals(wr.getPackageName())) {
                    continue;
                }
                w.getBoundsInScreen(r);
                long area = (long) r.width() * r.height();
                if (area > bestArea) {
                    bestArea = area;
                    best = wr;
                }
            }
            return best;
        } catch (Throwable t) {
            return null;
        }
    }

    /** Dans un navigateur, la WebView qui occupe l'écran contient tout le contenu utile. */
    private AccessibilityNodeInfo findLargestWebView(AccessibilityNodeInfo root, Rect usable) {
        List<AccessibilityNodeInfo> stack = new ArrayList<>();
        stack.add(root);
        AccessibilityNodeInfo best = null;
        long bestArea = 0;
        long minArea = (long) usable.width() * usable.height() * 35 / 100;
        Rect b = new Rect();
        int visited = 0;
        while (!stack.isEmpty() && visited < 4000) {
            AccessibilityNodeInfo n = stack.remove(stack.size() - 1);
            visited++;
            if (n == null) {
                continue;
            }
            CharSequence cls = n.getClassName();
            if (cls != null && cls.toString().equals("android.webkit.WebView") && n.isVisibleToUser()) {
                n.getBoundsInScreen(b);
                long area = (long) b.width() * b.height();
                if (area >= minArea && area > bestArea) {
                    bestArea = area;
                    best = n;
                }
                continue;
            }
            for (int i = n.getChildCount() - 1; i >= 0; i--) {
                AccessibilityNodeInfo c = n.getChild(i);
                if (c != null) {
                    stack.add(c);
                }
            }
        }
        return best;
    }

    private void collectTextNodes(AccessibilityNodeInfo node, Rect usable, List<RawText> out, int depth) {
        if (node == null || depth > 80 || out.size() > 600) {
            return;
        }
        try {
            if (!node.isVisibleToUser()) {
                return;
            }
            CharSequence pkg = node.getPackageName();
            if (pkg != null && OWN_PACKAGE.contentEquals(pkg)) {
                return;
            }
            if (isChromeOrControl(node)) {
                return;
            }
            Rect bounds = new Rect();
            node.getBoundsInScreen(bounds);
            Rect visible = new Rect(bounds);
            if (!visible.intersect(usable)) {
                return;
            }

            String text = null;
            CharSequence t = node.getText();
            if (t != null && t.toString().trim().length() > 0) {
                text = t.toString();
            } else if (node.getChildCount() == 0) {
                CharSequence d = node.getContentDescription();
                if (d != null && d.toString().trim().length() >= 40 && !node.isClickable()) {
                    text = d.toString();
                }
            }

            if (text != null) {
                float dens = density();
                boolean bigEnough = visible.height() >= Math.round(8 * dens) && visible.width() >= Math.round(8 * dens);
                // Un nœud dont moins de 55 % est visible est à moitié sous le bord : on l'ignore
                // sauf s'il est grand (long article dont on voit au moins quelques lignes).
                boolean mostlyVisible = bounds.height() <= 0
                        || visible.height() >= bounds.height() * 0.55f
                        || visible.height() >= Math.round(60 * dens);
                if (bigEnough && mostlyVisible) {
                    out.add(new RawText(node, text, visible, 0, text.length()));
                }
                // Un nœud qui porte son texte n'est jamais relu par ses enfants.
                return;
            }

            int n = node.getChildCount();
            for (int i = 0; i < n; i++) {
                AccessibilityNodeInfo child = node.getChild(i);
                if (child != null) {
                    collectTextNodes(child, usable, out, depth + 1);
                }
            }
        } catch (Throwable ignored) {
        }
    }

    private boolean isChromeOrControl(AccessibilityNodeInfo node) {
        if (node.isEditable()) {
            return true; // barre d'URL, champs de saisie
        }
        String id = node.getViewIdResourceName();
        if (id != null && BROWSER_CHROME_ID_PATTERN.matcher(id).find()) {
            return true;
        }
        CharSequence cls = node.getClassName();
        if (cls != null) {
            String c = cls.toString();
            if (c.endsWith("Button") || c.endsWith("ImageView") || c.endsWith("ImageButton")
                    || c.endsWith("Switch") || c.endsWith("CheckBox") || c.endsWith("SeekBar")) {
                return true;
            }
        }
        return false;
    }

    /**
     * Regroupe les nœuds (dans l'ordre de l'arbre, qui est l'ordre de lecture) en paragraphes.
     * Un nouveau paragraphe commence quand l'espace vertical dépasse ~0,6 ligne,
     * quand on remonte dans la page, ou quand un nœud contient un saut de ligne.
     */
    private List<ScreenBlock> buildParagraphs(List<RawText> raw, Rect usable) {
        // 1. Découper les nœuds multi-paragraphes (ex. publication Facebook).
        List<RawText> pieces = new ArrayList<>();
        for (RawText r : raw) {
            splitNodeOnNewlines(r, pieces);
        }
        // 2. Retirer les commandes isolées (« Voir la traduction », « 12 commentaires »…) sans
        //    toucher aux liens placés au milieu d'une ligne de texte (« Chez DigiHunt, le… »).
        List<RawText> kept = new ArrayList<>();
        for (int i = 0; i < pieces.size(); i++) {
            if (!isStandaloneControl(pieces, i)) {
                kept.add(pieces.get(i));
            }
        }
        pieces = kept;

        float dens = density();
        int typicalLine = Math.round(22 * dens);
        List<List<RawText>> groups = new ArrayList<>();
        List<RawText> current = null;
        Rect currentBounds = null;
        boolean lastEndedHard = true;

        for (RawText p : pieces) {
            boolean startNew = current == null || lastEndedHard;
            if (!startNew) {
                int lineH = Math.max(Math.round(12 * dens), Math.min(typicalLine, Math.min(p.bounds.height(), currentBounds.height())));
                int gap = p.bounds.top - currentBounds.bottom;
                boolean wentBackUp = p.bounds.bottom < currentBounds.top + lineH / 2;
                boolean farBelow = gap > lineH * 0.6f;
                boolean noHorizontalOverlap = p.bounds.right < currentBounds.left || p.bounds.left > currentBounds.right;
                startNew = wentBackUp || farBelow || (noHorizontalOverlap && gap > 0);
            }
            if (startNew) {
                current = new ArrayList<>();
                groups.add(current);
                currentBounds = new Rect(p.bounds);
            } else {
                currentBounds.union(p.bounds);
            }
            current.add(p);
            lastEndedHard = p.end < p.text.length() && p.text.charAt(p.end) == '\n';
        }

        List<ScreenBlock> result = new ArrayList<>();
        List<String> seen = new ArrayList<>();
        for (List<RawText> g : groups) {
            ScreenBlock block = assembleBlock(g, usable);
            if (block == null) {
                continue;
            }
            String norm = normalizeForDedup(block.text);
            boolean duplicate = false;
            for (int i = 0; i < result.size(); i++) {
                String other = seen.get(i);
                if ((other.equals(norm) || other.contains(norm))
                        && Rect.intersects(result.get(i).bounds, block.bounds)) {
                    duplicate = true;
                    break;
                }
            }
            if (!duplicate) {
                result.add(block);
                seen.add(norm);
            }
        }
        return result;
    }

    private boolean isStandaloneControl(List<RawText> pieces, int i) {
        RawText p = pieces.get(i);
        String t = p.text.substring(p.start, p.end).trim();
        boolean wholeNode = p.start == 0 && p.end == p.text.length();
        if (wholeNode && isExactUiLabel(t)) {
            return true;
        }
        if (!wholeNode || t.length() >= 30) {
            return false;
        }
        boolean actionable = p.node.isClickable() || p.node.isLongClickable();
        if (!actionable && !PURE_TIMESTAMP_OR_COUNTER_PATTERN.matcher(t).matches()) {
            return false;
        }
        boolean sharesLine = (i > 0 && sameLine(pieces.get(i - 1).bounds, p.bounds))
                || (i + 1 < pieces.size() && sameLine(pieces.get(i + 1).bounds, p.bounds));
        return !sharesLine;
    }

    private static boolean sameLine(Rect a, Rect b) {
        int overlap = Math.min(a.bottom, b.bottom) - Math.max(a.top, b.top);
        return overlap > Math.min(a.height(), b.height()) * 0.4f;
    }

    private void splitNodeOnNewlines(RawText r, List<RawText> out) {
        String text = r.text;
        if (text.indexOf('\n') < 0) {
            out.add(r);
            return;
        }
        int total = text.length();
        int pos = 0;
        while (pos < total) {
            int nl = text.indexOf('\n', pos);
            int end = nl < 0 ? total : nl;
            if (text.substring(pos, end).trim().length() > 0) {
                // Position estimée de la portion dans le nœud (proportionnelle au texte).
                Rect sub = estimateSubRect(r.bounds, total, pos, end);
                out.add(new RawText(r.node, text, sub, pos, end));
            }
            pos = end + 1;
        }
    }

    private static Rect estimateSubRect(Rect full, int total, int start, int end) {
        if (total <= 0) {
            return new Rect(full);
        }
        int h = full.height();
        int top = full.top + Math.round(h * (start / (float) total));
        int bottom = full.top + Math.round(h * (end / (float) total));
        if (bottom - top < 12) {
            bottom = Math.min(full.bottom, top + 12);
        }
        return new Rect(full.left, top, full.right, bottom);
    }

    private ScreenBlock assembleBlock(List<RawText> group, Rect usable) {
        StringBuilder sb = new StringBuilder();
        List<Segment> segments = new ArrayList<>();
        Rect bounds = null;
        for (RawText r : group) {
            String piece = r.text.substring(r.start, r.end);
            String trimmed = piece.trim();
            if (trimmed.isEmpty()) {
                continue;
            }
            int lead = piece.indexOf(trimmed);
            int nodeStart = r.start + Math.max(0, lead);
            int nodeEnd = nodeStart + trimmed.length();
            if (sb.length() > 0 && needsSpace(sb.charAt(sb.length() - 1), trimmed.charAt(0))) {
                sb.append(' ');
            }
            Segment seg = new Segment(r.node, r.text, nodeStart, nodeEnd, r.bounds);
            seg.blockStart = sb.length();
            sb.append(trimmed);
            seg.blockEnd = sb.length();
            segments.add(seg);
            if (bounds == null) {
                bounds = new Rect(r.bounds);
            } else {
                bounds.union(r.bounds);
            }
        }
        if (bounds == null) {
            return null;
        }
        String full = sb.toString();
        String cleaned = cleanSocialHeaderPrefix(full);
        int offset = 0;
        if (!cleaned.equals(full)) {
            int idx = full.indexOf(cleaned);
            if (idx < 0) {
                return null;
            }
            offset = idx;
        }
        if (cleaned.length() < 3 || isUiNoiseBlock(cleaned)) {
            return null;
        }
        // Une seule ligne très courte et cliquable = bouton/onglet/lien de navigation.
        if (cleaned.length() < 25 && segments.size() == 1 && segments.get(0).node.isClickable()) {
            return null;
        }
        List<String> sentences = new ArrayList<>();
        List<int[]> ranges = new ArrayList<>();
        splitIntoSentencesWithRanges(cleaned, offset, sentences, ranges);
        if (sentences.isEmpty()) {
            return null;
        }
        // Les plages de phrases se réfèrent au texte complet (avant nettoyage), comme les segments.
        bounds.intersect(usable);
        return new ScreenBlock(cleaned, bounds, sentences, ranges, segments);
    }

    private static boolean needsSpace(char prev, char next) {
        if (Character.isWhitespace(prev) || Character.isWhitespace(next)) {
            return false;
        }
        if (",.;:!?)]}…»”’%".indexOf(next) >= 0) {
            return false;
        }
        if ("([{«“‘'’-/".indexOf(prev) >= 0) {
            return false;
        }
        return true;
    }

    // ---------------------------------------------------------------------------------------------
    // Surbrillance : positions réelles des phrases à l'écran (suit le défilement)
    // ---------------------------------------------------------------------------------------------

    /**
     * Retourne les rectangles (en coordonnées écran) de la plage [start, end) du texte du bloc.
     * Utilise la position exacte des caractères quand l'application la fournit (Chrome, TextView…),
     * sinon une estimation sur les bornes actualisées du nœud. Liste vide = hors écran.
     * Peut être appelé hors du fil principal.
     */
    public List<RectF> computeRangeRects(ScreenBlock block, int start, int end, boolean exactOnly) {
        List<RectF> out = new ArrayList<>();
        if (block == null || block.segments.isEmpty()) {
            return out;
        }
        Rect screen = getScreenRect();
        for (Segment seg : block.segments) {
            int s = Math.max(start, seg.blockStart);
            int e = Math.min(end, seg.blockEnd);
            if (e <= s) {
                continue;
            }
            int ns = seg.nodeStart + (s - seg.blockStart);
            int ne = seg.nodeStart + (e - seg.blockStart);
            try {
                if (!seg.node.refresh()) {
                    continue; // nœud disparu (défilé hors écran ou recyclé)
                }
                CharSequence now = seg.node.getText();
                if (now != null && !now.toString().equals(seg.nodeText)) {
                    continue; // vue recyclée avec un autre texte
                }
                if (!seg.node.isVisibleToUser()) {
                    continue;
                }
                List<RectF> exact = exactCharacterLines(seg.node, ns, ne);
                if (exact != null) {
                    for (RectF r : exact) {
                        if (r.intersect(screen.left, screen.top, screen.right, screen.bottom)) {
                            out.add(r);
                        }
                    }
                    continue;
                }
                if (exactOnly) {
                    return null;
                }
                Rect nb = new Rect();
                seg.node.getBoundsInScreen(nb);
                Rect r = (ns == 0 && ne >= seg.nodeText.length())
                        ? nb
                        : estimateSubRect(nb, seg.nodeText.length(), ns, ne);
                if (r.intersect(screen)) {
                    out.add(new RectF(r));
                }
            } catch (Throwable ignored) {
            }
        }
        return out;
    }

    private List<RectF> exactCharacterLines(AccessibilityNodeInfo node, int start, int end) {
        if (Build.VERSION.SDK_INT < 26) {
            return null;
        }
        List<String> keys = node.getAvailableExtraData();
        if (keys == null || !keys.contains(AccessibilityNodeInfo.EXTRA_DATA_TEXT_CHARACTER_LOCATION_KEY)) {
            return null;
        }
        int length = Math.min(end - start, 2000);
        if (length <= 0) {
            return null;
        }
        Bundle args = new Bundle();
        args.putInt(AccessibilityNodeInfo.EXTRA_DATA_TEXT_CHARACTER_LOCATION_ARG_START_INDEX, start);
        args.putInt(AccessibilityNodeInfo.EXTRA_DATA_TEXT_CHARACTER_LOCATION_ARG_LENGTH, length);
        if (!node.refreshWithExtraData(AccessibilityNodeInfo.EXTRA_DATA_TEXT_CHARACTER_LOCATION_KEY, args)) {
            return null;
        }
        Bundle extras = node.getExtras();
        if (extras == null) {
            return null;
        }
        Parcelable[] arr = extras.getParcelableArray(AccessibilityNodeInfo.EXTRA_DATA_TEXT_CHARACTER_LOCATION_KEY);
        if (arr == null) {
            return null;
        }
        List<RectF> lines = new ArrayList<>();
        RectF line = null;
        for (Parcelable p : arr) {
            if (!(p instanceof RectF)) {
                continue; // caractère hors écran
            }
            RectF c = (RectF) p;
            if (c.width() <= 0 && c.height() <= 0) {
                continue;
            }
            if (line != null && Math.abs(c.centerY() - line.centerY()) < line.height() * 0.5f) {
                line.union(c);
            } else {
                line = new RectF(c);
                lines.add(line);
            }
        }
        return lines; // vide si tous les caractères sont hors écran
    }

    // ---------------------------------------------------------------------------------------------
    // Défilement pendant la sélection : on rejoue le glissement de l'utilisateur sous la superposition
    // ---------------------------------------------------------------------------------------------

    public boolean replaySwipe(float[] xs, float[] ys, int count, long durationMs, final Runnable onDone) {
        if (Build.VERSION.SDK_INT < 24 || count < 2) {
            return false;
        }
        try {
            Path path = new Path();
            path.moveTo(Math.max(0, xs[0]), Math.max(0, ys[0]));
            for (int i = 1; i < count; i++) {
                path.lineTo(Math.max(0, xs[i]), Math.max(0, ys[i]));
            }
            long d = Math.max(40L, Math.min(1500L, durationMs));
            GestureDescription gesture = new GestureDescription.Builder()
                    .addStroke(new GestureDescription.StrokeDescription(path, 0, d))
                    .build();
            final Handler h = new Handler(Looper.getMainLooper());
            return dispatchGesture(gesture, new GestureResultCallback() {
                @Override
                public void onCompleted(GestureDescription gestureDescription) {
                    if (onDone != null) {
                        h.post(onDone);
                    }
                }

                @Override
                public void onCancelled(GestureDescription gestureDescription) {
                    if (onDone != null) {
                        h.post(onDone);
                    }
                }
            }, h);
        } catch (Throwable t) {
            return false;
        }
    }

    // ---------------------------------------------------------------------------------------------
    // Utilitaires texte (aussi utilisés par le moteur vocal)
    // ---------------------------------------------------------------------------------------------

    public static String normalizeForDedup(String s) {
        if (s == null) {
            return "";
        }
        return s.toLowerCase(Locale.ROOT).replaceAll("[^\\p{L}\\p{N}]+", " ").trim();
    }

    public static String cleanSocialHeaderPrefix(String raw) {
        if (raw == null) {
            return "";
        }
        String text = raw.replace('\u00A0', ' ').trim();
        Matcher m = SOCIAL_HEADER_PREFIX_PATTERN.matcher(text);
        if (m.find()) {
            text = text.substring(m.end()).trim();
        }
        text = text.replaceAll("^(?:Suivre|Follow|Partagé avec Public|Shared with Public|Sponsorisé|Public)[\\s·•:\\-–—]+", "").trim();
        text = text.replaceAll("\\s*(?:…\\s*Voir plus|\\.\\.\\.\\s*Voir plus|Afficher la suite|See more|En savoir plus)\\s*$", "").trim();
        return text;
    }

    public static boolean isUiNoiseBlock(String text) {
        if (text == null) {
            return true;
        }
        String t = text.trim();
        if (t.length() < 3) {
            return true;
        }
        if (PURE_TIMESTAMP_OR_COUNTER_PATTERN.matcher(t).matches()) {
            return true;
        }
        if (isExactUiLabel(t)) {
            return true;
        }
        String lower = t.toLowerCase(Locale.ROOT);
        if (t.length() < 95 && ((lower.contains("suivre") && (lower.contains("public") || lower.contains(" h ") || lower.contains(" min")))
                || lower.contains("partagé avec public")
                || lower.contains("j'aime · commenter")
                || lower.contains("écrire un commentaire"))) {
            return true;
        }
        int letters = 0;
        for (int i = 0; i < t.length(); i++) {
            if (Character.isLetter(t.charAt(i))) {
                letters++;
            }
        }
        return letters < 3;
    }

    private static boolean isExactUiLabel(String text) {
        String lower = text.trim().toLowerCase(Locale.ROOT);
        String[] exactNoise = new String[]{
                "j'aime", "commenter", "partager", "envoyer", "suivre", "s'abonner",
                "rechercher", "accueil", "notifications", "menu", "profil", "amis",
                "reels", "watch", "marketplace", "écrire un commentaire…",
                "écrire un commentaire...", "voir plus", "voir la traduction",
                "afficher l'original", "partagé avec public", "sponsorisé",
                "fish reader", "lire", "pause", "stop", "texte copié",
                "basculer ou fermer les onglets", "ouvrir la page", "nouvel onglet",
                "plus d'options", "retour", "fermer", "partager…"
        };
        for (String noise : exactNoise) {
            if (lower.equals(noise)) {
                return true;
            }
        }
        return false;
    }

    /** Découpe en phrases et donne, pour chacune, sa plage [début, fin) dans le texte d'origine (+offset). */
    public static void splitIntoSentencesWithRanges(String paragraph, int offset, List<String> outSentences, List<int[]> outRanges) {
        if (TextUtils.isEmpty(paragraph)) {
            return;
        }
        Matcher m = SENTENCE_BOUNDARY.matcher(paragraph);
        int segStart = 0;
        int searchFrom = 0;
        while (true) {
            boolean found = m.find(searchFrom);
            int segEnd = found ? m.start() : paragraph.length();
            if (found && ABBREVIATION_END.matcher(paragraph.substring(segStart, segEnd)).find()) {
                searchFrom = m.end();
                continue; // « M. Tremblay » : pas une fin de phrase
            }
            addSentence(paragraph, segStart, segEnd, offset, outSentences, outRanges);
            if (!found) {
                break;
            }
            segStart = m.end();
            searchFrom = m.end();
        }
    }

    private static void addSentence(String p, int start, int end, int offset, List<String> outS, List<int[]> outR) {
        while (start < end && Character.isWhitespace(p.charAt(start))) {
            start++;
        }
        while (end > start && Character.isWhitespace(p.charAt(end - 1))) {
            end--;
        }
        if (end - start < 1) {
            return;
        }
        String sentence = p.substring(start, end).replaceAll("\\s+", " ");
        boolean hasLetterOrDigit = false;
        for (int i = 0; i < sentence.length(); i++) {
            if (Character.isLetterOrDigit(sentence.charAt(i))) {
                hasLetterOrDigit = true;
                break;
            }
        }
        if (!hasLetterOrDigit && !outS.isEmpty()) {
            int[] last = outR.get(outR.size() - 1);
            last[1] = offset + end;
            return;
        }
        outS.add(sentence);
        outR.add(new int[]{offset + start, offset + end});
    }

    public static List<String> splitIntoSentences(String paragraph) {
        List<String> out = new ArrayList<>();
        splitIntoSentencesWithRanges(paragraph, 0, out, new ArrayList<int[]>());
        return out;
    }
}
