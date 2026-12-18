package app.fishreadv2;

import android.accessibilityservice.AccessibilityService;
import android.graphics.Rect;
import android.text.TextUtils;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityWindowInfo;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class FishAccessibilityService extends AccessibilityService {
    private static FishAccessibilityService instance;
    public interface ScreenListener {
        void onScreenChanged(String packageName, boolean scrolled);
    }
    private static ScreenListener screenListener;
    public static void setScreenListener(ScreenListener listener) {
        screenListener = listener;
    }
    public interface CaptureCallback {
        void onCaptured(List<ScreenBlock> blocks);
        void onFailure(String message);
    }
    private ScreenOcrScanner ocrScanner;
    private String lastForegroundPackage = "";
    private static final Pattern SOCIAL_HEADER_PREFIX_PATTERN = Pattern.compile(
            "^(?:.{1,55}?\\b(?:Suivre|Follow|Sponsorisé|Suggested for you)\\b.{0,45}?(?:Public|Amis|Friends|\\b\\d+\\s*(?:h|min|j|sem|m|s|d)\\b)[\\s·•:\\-–—]*)+",
            Pattern.CASE_INSENSITIVE
    );
    private static final Pattern PURE_TIMESTAMP_OR_COUNTER_PATTERN = Pattern.compile(
            "^(?:\\d+\\s*(?:h|min|s|j|sem|an|ans|d|w|y)|\\d+[.,]?\\d*\\s*[kKmM]?\\s*(?:J'aime|commentaires?|partages?|vues?)|[·•\\s\\d:+\\-/]+)$",
            Pattern.CASE_INSENSITIVE
    );

    public static class ScreenBlock {
        public final String text;
        public final Rect bounds;
        public final List<String> sentences;
        boolean measured;
        /** Words of OCR lines already covered by this native block, hence removed from OCR. */
        int seenWords;
        /** N native, O OCR, G grid, M merged from both. Shown in the scan report. */
        char source='N';
        final List<SentenceMap.Box> cells=new ArrayList<>();
        final List<SentenceMap.Box> words = new ArrayList<>();

        public ScreenBlock(String text, Rect bounds, List<String> sentences) {
            this.text = text;
            this.bounds = new Rect(bounds);
            this.sentences = new ArrayList<>();
            if (sentences != null) for (String sentence : sentences) {
                String clean = SpokenText.clean(sentence);
                if (!clean.isEmpty()) this.sentences.add(clean);
            }
        }
    }

    public static FishAccessibilityService getInstance() {
        return instance;
    }

    @Override
    protected void onServiceConnected() {
        super.onServiceConnected();
        instance = this;
    }

    boolean systemPanelVisible() {
        List<AccessibilityWindowInfo> windows = getWindows();
        if (windows != null) for (AccessibilityWindowInfo w : windows) {
            if (!w.isActive() && !w.isFocused()) continue;
            if (w.getType() == AccessibilityWindowInfo.TYPE_INPUT_METHOD) return true;
            if (w.getType() == AccessibilityWindowInfo.TYPE_SYSTEM) {
                AccessibilityNodeInfo root = w.getRoot();
                if (root == null) return true;
                try {
                    if (!getPackageName().equals(String.valueOf(root.getPackageName()))) return true;
                } finally { root.recycle(); }
            }
        }
        AccessibilityNodeInfo active = getRootInActiveWindow();
        if (active == null) return false;
        try { return ReaderNavigation.systemPanel(String.valueOf(active.getPackageName())); }
        finally { active.recycle(); }
    }

    @Override
    public void onAccessibilityEvent(AccessibilityEvent event) {
        instance = this;
        if (event == null) {
            return;
        }
        CharSequence pkgChar = event.getPackageName();
        String pkg = pkgChar != null ? pkgChar.toString() : "";
        int eventType = event.getEventType();
        if (systemPanelVisible()) {
            if (screenListener != null) screenListener.onScreenChanged("com.android.systemui", false);
            return;
        }
        // System notifications alone do not imply that the shade covers the document.
        if (ReaderNavigation.systemPanel(pkg)) return;
        if (eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED
                && (!getPackageName().equals(pkg) || (MainActivity.visible || BookActivity.visible))) lastForegroundPackage = pkg;
        if (eventType==AccessibilityEvent.TYPE_VIEW_SCROLLED && !documentScroll(event)) return;
        if (screenListener != null && (eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED
                || eventType == AccessibilityEvent.TYPE_VIEW_SCROLLED)) {
            screenListener.onScreenChanged(pkg, eventType == AccessibilityEvent.TYPE_VIEW_SCROLLED);
        }
    }

    // Never reuse a past selection, an entire long-pressed node or the clipboard.
    String selectedNow(String scope) {
        if(scope.isEmpty() || systemPanelVisible() || !scope.equals(getDocumentScope())) return "";
        AccessibilityNodeInfo root=findApplicationRoot();
        if(root==null)return "";
        try{
            if(!scope.startsWith(root.getPackageName()+"|"+root.getWindowId()+"|"))return "";
            List<String> found=new ArrayList<>();
            selectedIn(root,root.getWindowId(),found,new int[]{650});
            if(found.size()==1 && !systemPanelVisible() && scope.equals(getDocumentScope()))
                return found.get(0);
        } catch(RuntimeException stale){return "";}
        finally{root.recycle();}
        return "";
    }

    private void selectedIn(AccessibilityNodeInfo node,int window,List<String> found,int[] budget){
        if(--budget[0]<0 || node.getWindowId()!=window || node.isPassword() || found.size()>1)return;
        if(node.isVisibleToUser()){
            String selected=WordSelection.nativeRange(node.getText(),node.getTextSelectionStart(),node.getTextSelectionEnd());
            if(!selected.isEmpty() && !found.contains(selected)) found.add(selected);
        }
        for(int i=0;i<node.getChildCount() && budget[0]>0 && found.size()<2;i++){
            AccessibilityNodeInfo child=node.getChild(i);
            if(child!=null)try{selectedIn(child,window,found,budget);}finally{child.recycle();}
        }
    }

    private void measureWords(AccessibilityNodeInfo node,String raw,RawNodeBlock block){
        if(raw.isEmpty() || raw.length()>4096) return;
        String key=AccessibilityNodeInfo.EXTRA_DATA_TEXT_CHARACTER_LOCATION_KEY;
        try{
            if(!node.getAvailableExtraData().contains(key))return;
            android.os.Bundle args=new android.os.Bundle();
            args.putInt(AccessibilityNodeInfo.EXTRA_DATA_TEXT_CHARACTER_LOCATION_ARG_START_INDEX,0);
            args.putInt(AccessibilityNodeInfo.EXTRA_DATA_TEXT_CHARACTER_LOCATION_ARG_LENGTH,raw.length());
            if(!node.refreshWithExtraData(key,args) || !TextUtils.equals(raw,node.getText()))return;
            android.os.Parcelable[] data=node.getExtras().getParcelableArray(key);
            if(data==null || data.length!=raw.length())return;
            List<SentenceMap.Box> chars=new ArrayList<>();
            for(android.os.Parcelable item:data){
                Rect bounds=new Rect();
                if(item instanceof android.graphics.RectF)((android.graphics.RectF)item).roundOut(bounds);
                chars.add(bounds.intersect(block.bounds)?
                        new SentenceMap.Box("",bounds.left,bounds.top,bounds.right,bounds.bottom):null);
            }
            WordSelection.fromCharacters(raw,chars,block.words);
        } catch(RuntimeException unsupported){block.words.clear();}
    }

    @Override
    public void onInterrupt() {
    }

    @Override
    public void onDestroy() {
        if (instance == this) {
            instance = null;
        }
        if (ocrScanner != null) ocrScanner.close();
        super.onDestroy();
    }

    private boolean documentScroll(AccessibilityEvent event){
        if(android.os.Build.VERSION.SDK_INT>=28 && event.getScrollDeltaY()==0 && event.getScrollDeltaX()!=0)return false;
        AccessibilityNodeInfo node=event.getSource();
        if(node==null)return true;
        try{
            Rect r=new Rect();
            node.getBoundsInScreen(r);
            android.util.DisplayMetrics dm=getResources().getDisplayMetrics();
            return !node.isPassword() && (r.isEmpty() || r.width()>=dm.widthPixels/3 && r.height()>=dm.heightPixels/4);
        }finally{ node.recycle(); }
    }

    public List<ScreenBlock> captureStructuredScreenBlocks() {
        List<ScreenBlock> blocks = new ArrayList<>();
        AccessibilityNodeInfo root = null;
        try {
            root = findApplicationRoot();
            if (root != null) {
                CharSequence rootPkg = root.getPackageName();
                if (rootPkg == null || !BuildConfig.APPLICATION_ID.equals(rootPkg.toString())) {
                    List<RawNodeBlock> rawNodes = new ArrayList<>();
                    // In a browser, read the page only: never its tabs, address bar or menus.
                    AccessibilityNodeInfo page = pageSurface(root);
                    try { collectRawNodes(page != null ? page : root, rawNodes); }
                    finally { if (page != null) page.recycle(); }
                    blocks = processAndSubdivideNodes(rawNodes);
                }
            }
        } catch (Throwable ignored) {
        } finally {
            if (root != null) {
                try {
                    root.recycle();
                } catch (Throwable ignored) {
                }
            }
        }
        return blocks;
    }

    private AccessibilityNodeInfo findApplicationRoot() {
        AccessibilityNodeInfo fallback = null;
        List<AccessibilityWindowInfo> windows = getWindows();
        if (windows != null) {
            for (AccessibilityWindowInfo window : windows) {
                if (window.getType() != AccessibilityWindowInfo.TYPE_APPLICATION) continue;
                AccessibilityNodeInfo root = window.getRoot();
                if (root == null) continue;
                boolean own = getPackageName().contentEquals(root.getPackageName() == null ? "" : root.getPackageName());
                // Our popup menus may take focus; they are not a navigation to MainActivity.
                if (own && !(MainActivity.visible || BookActivity.visible)) { root.recycle(); continue; }
                if (window.isActive() || window.isFocused()) {
                    if (fallback != null) fallback.recycle();
                    return root;
                }
                if (fallback == null && root.isVisibleToUser()) fallback = root;
                else root.recycle();
            }
        }
        if (fallback != null) return fallback;
        AccessibilityNodeInfo root = getRootInActiveWindow();
        if (root != null && !(MainActivity.visible || BookActivity.visible)
                && getPackageName().contentEquals(root.getPackageName() == null ? "" : root.getPackageName())) {
            root.recycle(); return null;
        }
        return root;
    }

    public String getForegroundPackage() {
        AccessibilityNodeInfo root = findApplicationRoot();
        if (root == null) return lastForegroundPackage;
        try {
            return root.getPackageName() == null ? lastForegroundPackage : root.getPackageName().toString();
        } finally { root.recycle(); }
    }

    public String getDocumentScope() {
        AccessibilityNodeInfo root = findApplicationRoot();
        if (root == null) return "";
        try {
            String pkg = root.getPackageName() == null ? "" : root.getPackageName().toString();
            if (pkg.isEmpty() || getPackageName().equals(pkg)) return "";
            int id = root.getWindowId();
            String title = "";
            List<AccessibilityWindowInfo> windows = getWindows();
            if (windows != null) for (AccessibilityWindowInfo window : windows) {
                if (window.getId() == id && window.getTitle() != null) title = window.getTitle().toString();
            }
            return pkg + "|" + id + "|" + title;
        } finally { root.recycle(); }
    }

    private boolean offers(AccessibilityNodeInfo n,AccessibilityNodeInfo.AccessibilityAction action){
        return n.getActionList().contains(action);
    }

    private void collectScrollableNodes(AccessibilityNodeInfo node,List<AccessibilityNodeInfo> out,
            AccessibilityNodeInfo.AccessibilityAction direction,AccessibilityNodeInfo.AccessibilityAction generic){
        if(node.isPassword()) return;
        if(node.isVisibleToUser() && !node.isEditable() &&
                (node.isScrollable() || offers(node,direction) || offers(node,generic)))
            out.add(AccessibilityNodeInfo.obtain(node));
        for(int i=0;i<node.getChildCount();i++){
            AccessibilityNodeInfo child=node.getChild(i);
            if(child==null) continue;
            try { collectScrollableNodes(child,out,direction,generic); }
            finally { child.recycle(); }
        }
    }

    enum Request { REFUSED, NATIVE, GESTURE }

    Request scrollContent(Rect anchor,String scope,boolean forward,boolean explicit,boolean gestureOnly) {
        if (scope.isEmpty() || systemPanelVisible() || !scope.equals(getDocumentScope())) return Request.REFUSED;
        AccessibilityNodeInfo root=findApplicationRoot();
        if(root==null) return Request.REFUSED;
        List<AccessibilityNodeInfo> candidates=new ArrayList<>();
        try {
            if(root.isPassword() || !scope.startsWith(root.getPackageName()+"|"+root.getWindowId()+"|")) return Request.REFUSED;
            AccessibilityNodeInfo.AccessibilityAction direction=forward?
                    AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_DOWN:
                    AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_UP;
            AccessibilityNodeInfo.AccessibilityAction generic=forward?
                    AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_FORWARD:
                    AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_BACKWARD;
            collectScrollableNodes(root,candidates,direction,generic);
            android.util.DisplayMetrics dm=getResources().getDisplayMetrics();
            Rect r=new Rect(),window=new Rect();
            root.getBoundsInScreen(window);
            if(!window.intersect(0,0,dm.widthPixels,dm.heightPixels)) return Request.REFUSED;
            AccessibilityNodeInfo best=null;
            long largest=0;
            for(AccessibilityNodeInfo node:candidates) {
                node.getBoundsInScreen(r);
                if(!r.intersect(window)) continue;
                long score=ScreenPolicy.scrollScore(r.width(),r.height(),window.width(),window.height(),
                        anchor!=null && r.contains(anchor.centerX(),anchor.centerY()),
                        r.contains(window.centerX(),window.centerY()),explicit);
                if(score>largest) { largest=score; best=node; }
            }
            if(systemPanelVisible() || !scope.equals(getDocumentScope())) return Request.REFUSED;
            if(best!=null){
                // Public API 35 key, kept literal for the API 34 compile target.
                // Older renderers can ignore this hint. Always verify the result.
                android.os.Bundle amount=new android.os.Bundle();
                if(android.os.Build.VERSION.SDK_INT>=35)
                    amount.putFloat("android.view.accessibility.action.ARGUMENT_SCROLL_AMOUNT_FLOAT",.60f);
                if(!gestureOnly && offers(best,direction) && best.performAction(direction.getId(),amount)) return Request.NATIVE;
                if(!gestureOnly && (offers(best,generic) || best.isScrollable()) && best.performAction(generic.getId(),amount)) return Request.NATIVE;
                best.getBoundsInScreen(r);
                if(!r.intersect(window)) return Request.REFUSED;
            } else {
                // Some PDF and web renderers expose only a single drawing surface.
                if(!explicit || root.isEditable()) return Request.REFUSED;
                r.set(window);
            }
            if(!getSharedPreferences("fish_reader_prefs",MODE_PRIVATE).getBoolean("swipe_fallback",false)
                    || systemPanelVisible() || !scope.equals(getDocumentScope())) return Request.REFUSED;
            if(root.isEditable()) return Request.REFUSED;
            int margin=Math.round(48*dm.density);
            if(!r.intersect(margin,margin,dm.widthPixels-margin,dm.heightPixels-margin)
                    || r.height()<margin*3 || r.width()<margin*2) return Request.REFUSED;
            android.graphics.Path path=new android.graphics.Path();
            path.moveTo(r.centerX(),r.top+(forward?.8f:.2f)*r.height());
            path.lineTo(r.centerX(),r.top+(forward?.2f:.8f)*r.height());
            android.accessibilityservice.GestureDescription gesture=new android.accessibilityservice.GestureDescription.Builder()
                    .addStroke(new android.accessibilityservice.GestureDescription.StrokeDescription(path,0,450)).build();
            if(!dispatchGesture(gesture,null,null)) return Request.REFUSED;
            ReaderMetrics.record(ReaderMetrics.Event.SWIPE);
            return Request.GESTURE;
        } catch(RuntimeException stale) { return Request.REFUSED; }
        finally {
            for(AccessibilityNodeInfo n:candidates) n.recycle();
            root.recycle();
        }
    }

    /**
     * Moves the document by exactly the distance of the reader's swipe, then holds
     * still so the page does not fling past the text being chosen.
     */
    Request replaySwipe(String scope,int x,int fromY,int toY,long duration){
        if(scope.isEmpty() || systemPanelVisible() || !scope.equals(getDocumentScope())) return Request.REFUSED;
        Rect area=visibleArea();
        int margin=Math.round(24*getResources().getDisplayMetrics().density);
        if(!area.isEmpty()) area.inset(Math.min(margin,area.width()/4),Math.min(margin,area.height()/4));
        if(area.isEmpty()) return Request.REFUSED;
        int px=Math.max(area.left,Math.min(area.right,x));
        int a=Math.max(area.top,Math.min(area.bottom,fromY));
        int b=Math.max(area.top,Math.min(area.bottom,toY));
        if(Math.abs(b-a)<margin) return Request.REFUSED;
        try {
            android.graphics.Path move=new android.graphics.Path();
            move.moveTo(px,a);
            move.lineTo(px,b);
            android.accessibilityservice.GestureDescription.StrokeDescription swipe=
                    new android.accessibilityservice.GestureDescription.StrokeDescription(move,0,
                            Math.max(180L,Math.min(900L,duration)),true);
            android.graphics.Path still=new android.graphics.Path();
            still.moveTo(px,b);
            still.lineTo(px,b+(b>a?1:-1));
            android.accessibilityservice.GestureDescription.StrokeDescription hold=swipe.continueStroke(still,0,140L,false);
            if(!dispatchGesture(new android.accessibilityservice.GestureDescription.Builder().addStroke(swipe).build(),
                    new GestureResultCallback(){
                        @Override public void onCompleted(android.accessibilityservice.GestureDescription done){
                            dispatchGesture(new android.accessibilityservice.GestureDescription.Builder().addStroke(hold).build(),null,null);
                        }
                    },null)) return Request.REFUSED;
            ReaderMetrics.record(ReaderMetrics.Event.SWIPE);
            return Request.GESTURE;
        } catch(RuntimeException refused) { return Request.REFUSED; }
    }

    // Collect semantic end markers before UI controls are removed from the spoken text.
    int endMarkerBelow(int y) {
        AccessibilityNodeInfo root=findApplicationRoot();
        if(root==null) return Integer.MAX_VALUE;
        try { return marker(root,y,new int[]{600}); }
        catch(RuntimeException stale) { return Integer.MAX_VALUE; }
        finally { root.recycle(); }
    }

    private int marker(AccessibilityNodeInfo n,int y,int[] budget) {
        int end=Integer.MAX_VALUE;
        if(--budget[0]<0 || !n.isVisibleToUser() || n.isPassword()) return end;
        Rect r=new Rect();
        n.getBoundsInScreen(r);
        if(r.top>y && !r.isEmpty() && (ContinuousReading.boundary(String.valueOf(n.getText()))
                || ContinuousReading.boundary(String.valueOf(n.getContentDescription())))) end=r.top;
        for(int i=0;i<n.getChildCount() && budget[0]>0;i++) {
            AccessibilityNodeInfo child=n.getChild(i);
            if(child==null) continue;
            try { end=Math.min(end,marker(child,y,budget)); }
            finally { child.recycle(); }
        }
        return end;
    }

    // Some readers expose the complete response as one text node despite clipping it.
    // Only use a node intersecting the selected block and whose text contains its tail.
    List<String> accessibleRemainder(Rect anchor,List<String> spoken) {
        AccessibilityNodeInfo root=findApplicationRoot();
        if(root==null) return null;
        try { return remainder(root,anchor,spoken,new int[]{500}); }
        catch(RuntimeException stale) { return null; }
        finally { root.recycle(); }
    }

    private List<String> remainder(AccessibilityNodeInfo n,Rect anchor,List<String> spoken,int[] budget) {
        if(--budget[0]<0 || !n.isVisibleToUser() || n.isPassword() || isUiControl(n)) return null;
        Rect r=new Rect();
        n.getBoundsInScreen(r);
        if(!Rect.intersects(r,anchor)) return null;
        for(int i=0;i<n.getChildCount() && budget[0]>0;i++) {
            AccessibilityNodeInfo child=n.getChild(i);
            if(child==null) continue;
            try {
                List<String> found=remainder(child,anchor,spoken,budget);
                if(found!=null) return found;
            } finally { child.recycle(); }
        }
        CharSequence raw=n.getText();
        if(raw==null || raw.length()<150 || raw.length()>100000 || n.getChildCount()>0) return null;
        List<String> all=SpeechText.split(cleanSocialHeaderPrefix(raw.toString()));
        ContinuousReading.Cut cut=ContinuousReading.continuation(spoken,all);
        if(cut==null) return null;
        List<String> rest=new ArrayList<>(all.subList(cut.sentence,all.size()));
        rest.set(0,rest.get(0).substring(cut.offset));
        return rest;
    }

    // Reassemble nearby, aligned line fragments before selection and scroll deduplication.
    static List<ScreenBlock> reflow(List<ScreenBlock> blocks, float density) {
        List<ScreenBlock> result = new ArrayList<>();
        for (ScreenBlock block : blocks) {
            int index = result.size()-1;
            if (index >= 0) {
                ScreenBlock previous = result.get(index);
                Rect a = previous.bounds, b = block.bounds;
                int gap = b.top-a.bottom;
                if (previous.cells.isEmpty() && block.cells.isEmpty() && gap >= -2*density && gap <= 7*density && Math.abs(a.left-b.left) <= 10*density
                        && b.right > a.left && a.right > b.left
                        && SpeechText.continues(previous.text, block.text)) {
                    String combined = SpeechText.join(previous.text, block.text);
                    Rect bounds = new Rect(a);
                    bounds.union(b);
                    ScreenBlock merged = new ScreenBlock(combined,bounds,SpeechText.split(combined));
                    merged.source = previous.source==block.source ? previous.source : 'M';
                    merged.words.addAll(previous.words);
                    merged.words.addAll(block.words);
                    result.set(index,merged);
                    continue;
                }
            }
            result.add(block);
        }
        return result;
    }

    /** Called only after Vespr Vox's own windows have been hidden. */
    static void applyGrid(List<ScreenBlock> blocks,List<SentenceMap.Box> lines,float density) {
        List<ReadingGrid.Row> rows=ReadingGrid.detect(lines,density);
        if (rows.isEmpty()) return;
        // Never remove a paragraph extending outside the detected grid.
        Rect grid=new Rect();
        for (ReadingGrid.Row row:rows) grid.union(row.left,row.headerTop,row.right,row.bottom);
        grid.inset(-Math.round(4*density),-Math.round(4*density));
        for (ScreenBlock b:blocks) if (Rect.intersects(grid,b.bounds) && !grid.contains(b.bounds)) return;
        for (ReadingGrid.Row row:rows) {
            Rect bounds=new Rect(row.left,row.headerTop,row.right,row.bottom);
            blocks.removeIf(b->Rect.intersects(bounds,b.bounds));
        }
        for (ReadingGrid.Row row:rows) {
            ScreenBlock data=new ScreenBlock(row.text,new Rect(row.left,row.top,row.right,row.bottom),
                    java.util.Collections.singletonList(row.text));
            data.source='G';
            data.cells.addAll(row.cells);
            blocks.add(data);
        }
    }

    // Reuse exact native spelling inside the visible OCR span of a large editor node.
    // Two unique context anchors keep off-screen content out of the selection.
    private static void recoverNative(List<ScreenBlock> visual,List<ScreenBlock> nativeBlocks) {
        for (int i=0;i<visual.size();i++) {
            ScreenBlock v=visual.get(i);
            String chosen=null;
            for (ScreenBlock b:nativeBlocks) {
                if (!Rect.intersects(v.bounds,b.bounds)) continue;
                String match=SpeechText.nativeSpan(b.text,v.text);
                if (match==null) continue;
                if (chosen!=null && !chosen.equals(match)) { chosen=null; break; }
                chosen=match;
            }
            if (chosen!=null) {
                ScreenBlock fixed=new ScreenBlock(chosen,v.bounds,SpeechText.split(chosen));
                fixed.words.addAll(v.words);
                visual.set(i,fixed);
            }
        }
    }

    private static volatile String lastScan="Aucun scan.";

    /** Blocks of the last scan, in reading order: source, top edge and opening words. */
    static String lastScanReport(){ return lastScan; }

    private static String report(List<ScreenBlock> blocks){
        StringBuilder out=new StringBuilder("Scan : "+blocks.size()+" blocs (N natif, O OCR, M mixte, G grille)");
        for(int i=0;i<blocks.size() && i<40;i++){
            ScreenBlock b=blocks.get(i);
            String text=b.text.replaceAll("\\s+"," ").trim();
            if(text.length()>70) text=text.substring(0,70)+"…";
            out.append('\n').append(i+1).append(' ').append(b.source).append(" y").append(b.bounds.top)
                    .append(' ').append(b.sentences.size()).append("ph ").append(text);
        }
        return out.toString();
    }

    public void captureScreen(boolean picking,CaptureCallback target) {
        long start=ReaderMetrics.now();
        captureContent(picking,new CaptureCallback(){
            public void onCaptured(List<ScreenBlock> blocks){
                ReaderMetrics.record(ReaderMetrics.Event.SCAN,ReaderMetrics.now()-start);
                lastScan=report(blocks);
                target.onCaptured(blocks);
            }
            public void onFailure(String error){
                ReaderMetrics.record(ReaderMetrics.Event.FAILED);
                target.onFailure(error);
            }
        });
    }

    private void captureContent(boolean picking,CaptureCallback callback) {
        if (systemPanelVisible() || ReaderNavigation.systemPanel(getForegroundPackage())) {
            callback.onFailure("Ferme le volet système avant de scanner.");
            return;
        }
        if (getPackageName().equals(getForegroundPackage())) {
            callback.onFailure("Ouvrez le document à lire dans une autre application avant de scanner.");
            return;
        }
        List<ScreenBlock> blocks = captureStructuredScreenBlocks();
        android.util.DisplayMetrics dm=getResources().getDisplayMetrics();
        List<ScreenBlock> precise=new ArrayList<>();
        for(ScreenBlock block:blocks){
            // A document-sized node may include many pages of invisible text.
            if(!block.words.isEmpty() || block.bounds.height()<=dm.heightPixels/3) precise.add(block);
        }
        List<ScreenBlock> nativeBlocks=reflow(precise,dm.density);
        if(android.os.Build.VERSION.SDK_INT<30 && !nativeBlocks.isEmpty()){
            callback.onCaptured(nativeBlocks);
            return;
        }
        // A PDF surface can expose just its toolbar. Check uncovered lines even
        // when Android has already supplied some text for this window.
        // A cold recognizer must not strand a complete accessibility page. Only
        // use this fallback if the text spans the viewport, never for a lone toolbar.
        Rect span=new Rect();
        for(ScreenBlock b:nativeBlocks) span.union(b.bounds);
        ScanSession result=new ScanSession();
        long token=result.begin();
        boolean dense=ScreenPolicy.densePage(nativeBlocks.size(),span.height(),dm.heightPixels);
        boolean measured=!nativeBlocks.isEmpty() && precise.size()==blocks.size();
        for(ScreenBlock b:nativeBlocks){
            if(b.words.isEmpty() || SentenceMap.align(b.sentences,b.words)==null){
                b.words.clear();
                measured=false;
            }
        }
        if(measured && dense){
            ReaderMetrics.record(ReaderMetrics.Event.CHARACTERS);
            callback.onCaptured(nativeBlocks);
            return;
        }
        ReaderMetrics.record(ReaderMetrics.Event.OCR);
        if(dense && !picking){
            new android.os.Handler(getMainLooper()).postDelayed(()->{
                if(!result.isCurrent(token) || systemPanelVisible()) return;
                List<ScreenBlock> copy=new ArrayList<>();
                for(ScreenBlock b:nativeBlocks){
                    ScreenBlock fresh=new ScreenBlock(b.text,b.bounds,b.sentences);
                    fresh.cells.addAll(b.cells);
                    fresh.words.addAll(b.words);
                    copy.add(fresh);
                }
                if(result.complete(token)){
                    ReaderMetrics.record(ReaderMetrics.Event.NATIVE);
                    callback.onCaptured(copy);
                }
            },1700L);
        }
        for(ScreenBlock b:nativeBlocks) b.measured=!b.words.isEmpty();
        if(ocrScanner==null)ocrScanner=new ScreenOcrScanner(this);
        ocrScanner.capture(nativeBlocks,new CaptureCallback(){
            public void onCaptured(List<ScreenBlock> visual){
                if(!result.complete(token)) return;
                recoverNative(visual,blocks);
                // A native hyperlink and an OCR paragraph can describe the same words.
                for(ScreenBlock nativeBlock:nativeBlocks){
                    // OCR often cuts a paragraph at the screen edge or into lines while
                    // Android supplies the whole paragraph: keep one copy, never both.
                    boolean included=false;
                    List<ScreenBlock> echoes=new ArrayList<>();
                    int echoed=0;
                    for(ScreenBlock v:visual){
                        if(!Rect.intersects(nativeBlock.bounds,v.bounds)) continue;
                        String key=SentenceMap.key(nativeBlock.text);
                        if(key.length()>=6 && SentenceMap.key(v.text).contains(key)
                                || ScreenPolicy.wordShare(nativeBlock.text,v.text)>=.8){included=true;break;}
                        if(ScreenPolicy.wordShare(v.text,nativeBlock.text)>=.7){
                            echoes.add(v);
                            echoed+=ScreenPolicy.words(v.text);
                        }
                    }
                    if(included) continue;
                    if(echoes.isEmpty()){ visual.add(nativeBlock); continue; }
                    // A container holding far more than what is visible stays out, but only
                    // when OCR kept none of its lines: owned lines are no longer in visual.
                    if(ScreenPolicy.hiddenContainer(ScreenPolicy.words(nativeBlock.text),echoed,nativeBlock.seenWords)) continue;
                    visual.removeAll(echoes);
                    visual.add(nativeBlock);
                }
                sortForReading(visual);
                callback.onCaptured(reflow(visual,dm.density));
            }
            public void onFailure(String message){
                if(!result.complete(token))return;
                if(nativeBlocks.isEmpty() || systemPanelVisible()) callback.onFailure(message);
                else callback.onCaptured(nativeBlocks);
            }
        });
    }

    private static class RawNodeBlock {
        final String text;
        final Rect bounds;
        final List<SentenceMap.Box> words=new ArrayList<>();

        RawNodeBlock(String text, Rect bounds) {
            this.text = text;
            this.bounds = bounds;
        }
    }

    private boolean isUiControl(AccessibilityNodeInfo node) {
        String role = node.getClassName() == null ? "" : node.getClassName().toString();
        String text = node.getText() == null ? "" : node.getText().toString();
        Rect bounds = new Rect(); node.getBoundsInScreen(bounds);
        boolean shortControl = bounds.height() < getResources().getDisplayMetrics().heightPixels / 3;
        if (role.endsWith("ImageView") && text.isEmpty() && node.getChildCount() == 0
                && Math.max(bounds.width(),bounds.height()) <= 56 * getResources().getDisplayMetrics().density) return true;
        if (role.endsWith("Button") && node.getChildCount()==0 && text.length() < 80 && shortControl) return true;
        String id = node.getViewIdResourceName() == null ? "" : node.getViewIdResourceName().toLowerCase(java.util.Locale.ROOT);
        if(ScreenPolicy.toolbar(role,id,bounds.height(),getResources().getDisplayMetrics().heightPixels)) return true;
        // Modern toolkits report a composer placeholder as text while it shows its hint.
        if (node.isShowingHintText() && shortControl) return true;
        boolean inputHint = node.getHintText() != null && node.getHintText().length() > 0;
        return node.isEditable() && shortControl && (inputHint || id.matches(".*(composer|message_input|chat_input|search|prompt).*"));
    }

    Rect visibleArea(){
        android.util.DisplayMetrics dm=getResources().getDisplayMetrics();
        Rect area=new Rect(0,0,dm.widthPixels,dm.heightPixels);
        AccessibilityNodeInfo root=findApplicationRoot();
        if(root!=null){
            AccessibilityNodeInfo page=null;
            try {
                Rect bounds=new Rect();
                root.getBoundsInScreen(bounds);
                area.intersect(bounds);
                // OCR must not read the browser toolbar drawn around the page.
                page=pageSurface(root);
                if(page!=null){
                    page.getBoundsInScreen(bounds);
                    Rect inner=new Rect(area);
                    if(inner.intersect(bounds)) area.set(inner);
                }
            } catch(RuntimeException stale) {
            } finally {
                if(page!=null) page.recycle();
                root.recycle();
            }
        }
        return area;
    }

    /** The large web surface of a browser window, or null. The caller recycles it. */
    private AccessibilityNodeInfo pageSurface(AccessibilityNodeInfo root){
        android.util.DisplayMetrics dm=getResources().getDisplayMetrics();
        return pageSurface(root,new Rect(0,0,dm.widthPixels,dm.heightPixels),new int[]{400});
    }

    private AccessibilityNodeInfo pageSurface(AccessibilityNodeInfo node,Rect screen,int[] budget){
        if(node==null || --budget[0]<0 || !node.isVisibleToUser()) return null;
        CharSequence role=node.getClassName();
        if(role!=null && "android.webkit.WebView".contentEquals(role)){
            Rect r=new Rect();
            node.getBoundsInScreen(r);
            if(r.intersect(screen) && ScreenPolicy.pageSurface(r.width(),r.height(),screen.width(),screen.height()))
                return AccessibilityNodeInfo.obtain(node);
            return null;
        }
        for(int i=0;i<node.getChildCount() && budget[0]>0;i++){
            AccessibilityNodeInfo child=node.getChild(i);
            if(child==null) continue;
            try {
                AccessibilityNodeInfo found=pageSurface(child,screen,budget);
                if(found!=null) return found;
            } finally { child.recycle(); }
        }
        return null;
    }

    public List<Rect> getNonContentBounds() {
        List<Rect> excluded = new ArrayList<>();
        AccessibilityNodeInfo root = findApplicationRoot();
        if (root == null) return excluded;
        try { collectNonContentBounds(root, excluded); }
        finally { root.recycle(); }
        return excluded;
    }

    private void collectNonContentBounds(AccessibilityNodeInfo node, List<Rect> excluded) {
        if (node.isPassword() || node.isVisibleToUser() && isUiControl(node)) {
            Rect bounds = new Rect(); node.getBoundsInScreen(bounds); excluded.add(bounds); return;
        }
        for (int i = 0; i < node.getChildCount(); i++) {
            AccessibilityNodeInfo child = node.getChild(i);
            if (child != null) { collectNonContentBounds(child, excluded); child.recycle(); }
        }
    }

    private void collectRawNodes(AccessibilityNodeInfo node, List<RawNodeBlock> out) {
        if (node == null) {
            return;
        }
        try {
            if (node.isPassword()) {
                return;
            }
            // Keep document editors such as Word; exclude only identifiable input controls.
            if (isUiControl(node)) return;
            CharSequence pkg = node.getPackageName();
            if (pkg != null && BuildConfig.APPLICATION_ID.equals(pkg.toString())) {
                return;
            }
            Rect bounds = new Rect();
            node.getBoundsInScreen(bounds);
            Rect screen = new Rect(0, 0, getResources().getDisplayMetrics().widthPixels,
                    getResources().getDisplayMetrics().heightPixels);
            boolean validBounds = bounds.intersect(screen) && bounds.width() > 0 && bounds.height() > 0;
            String candidate = null;
            CharSequence text = node.getText();
            CharSequence desc = node.getContentDescription();
            String role = node.getClassName() == null ? "" : node.getClassName().toString();
            // Image alt text and labels of icon buttons are not part of the document.
            boolean picture = ScreenPolicy.picture(role);
            if (!picture && text != null && text.toString().trim().length() > 0) {
                candidate = text.toString().trim();
            } else if (!picture && desc != null && desc.toString().trim().length() > 28
                    && (desc.length() > 120 || !node.isClickable() && !node.isLongClickable())) {
                candidate = desc.toString().trim();
            }
            if (candidate != null && node.isVisibleToUser() && validBounds) {
                String cleaned = cleanSocialHeaderPrefix(candidate);
                if (!cleaned.isEmpty()) {
                    RawNodeBlock block=new RawNodeBlock(cleaned,bounds);
                    if(text!=null && out.size()<96) measureWords(node,text.toString(),block);
                    out.add(block);
                }
            }
            int childCount = node.getChildCount();
            for (int i = 0; i < childCount; i++) {
                AccessibilityNodeInfo child = node.getChild(i);
                if (child != null) {
                    collectRawNodes(child, out);
                    child.recycle();
                }
            }
        } catch (Throwable ignored) {
        }
    }

    private List<ScreenBlock> processAndSubdivideNodes(List<RawNodeBlock> rawNodes) {
        Collections.sort(rawNodes, new Comparator<RawNodeBlock>() {
            @Override
            public int compare(RawNodeBlock a, RawNodeBlock b) {
                int dy = Integer.compare(a.bounds.top, b.bounds.top);
                return dy != 0 ? dy : Integer.compare(a.bounds.left, b.bounds.left);
            }
        });

        List<RawNodeBlock> deduped = new ArrayList<>();
        for (int i = 0; i < rawNodes.size(); i++) {
            RawNodeBlock candidate = rawNodes.get(i);
            String normCand = normalizeForDedup(candidate.text);
            if (isUiNoiseBlock(candidate.text)) {
                continue;
            }
            boolean handled = false;
            for (int j = 0; j < deduped.size(); j++) {
                String normExist = normalizeForDedup(deduped.get(j).text);
                if (!Rect.intersects(candidate.bounds, deduped.get(j).bounds)) continue;
                if(normExist.equals(normCand) && candidate.words.size()>deduped.get(j).words.size()){
                    deduped.set(j,candidate);
                    handled=true;
                    break;
                }
                if (normExist.equals(normCand) || normExist.contains(normCand)) {
                    handled = true;
                    break;
                }
                if (normCand.contains(normExist) && normCand.length() > normExist.length()) {
                    deduped.set(j, candidate);
                    handled = true;
                    break;
                }
            }
            if (!handled) {
                deduped.add(candidate);
            }
        }

        List<ScreenBlock> result = new ArrayList<>();
        Set<String> seenParagraphNorms = new LinkedHashSet<>();

        for (int i = 0; i < deduped.size(); i++) {
            RawNodeBlock block = deduped.get(i);
            String text = block.text.trim();
            String norm = normalizeForDedup(text);
            if (seenParagraphNorms.add(norm + "@" + block.bounds.flattenToString())) {
                List<String> sentences = splitIntoSentences(text);
                if (!sentences.isEmpty()){
                    ScreenBlock entry=new ScreenBlock(text,block.bounds,sentences);
                    if(SentenceMap.align(entry.sentences,block.words)!=null)entry.words.addAll(block.words);
                    result.add(entry);
                }
            }
        }
        List<SentenceMap.Box> lines=new ArrayList<>();
        for (RawNodeBlock cell:rawNodes) {
            Rect r=cell.bounds;
            if (cell.text.length()<=44 && !cell.text.contains("\n"))
                lines.add(new SentenceMap.Box(cell.text,r.left,r.top,r.right,r.bottom));
        }
        applyGrid(result,lines,getResources().getDisplayMetrics().density);
        sortForReading(result);
        return result;
    }

    /** Top to bottom; cells sharing a visual row left to right (table headers, columns). */
    static void sortForReading(List<ScreenBlock> blocks) {
        int n=blocks.size();
        int[] top=new int[n],bottom=new int[n],left=new int[n];
        for(int i=0;i<n;i++){
            Rect r=blocks.get(i).bounds;
            top[i]=r.top; bottom[i]=r.bottom; left[i]=r.left;
        }
        int[] order=ScreenPolicy.readingOrder(top,bottom,left);
        List<ScreenBlock> sorted=new ArrayList<>(n);
        for(int i:order) sorted.add(blocks.get(i));
        blocks.clear();
        blocks.addAll(sorted);
    }

    public static String normalizeForDedup(String s) {
        if (s == null) {
            return "";
        }
        return s.toLowerCase().replaceAll("[^\\p{L}\\p{N}]+", " ").trim();
    }

    public static String cleanSocialHeaderPrefix(String raw) {
        if (raw == null) {
            return "";
        }
        String text = SpokenText.clean(raw).replace('\u00A0', ' ').trim();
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
        if (ScreenPolicy.promotion(t) || ScreenPolicy.composerPrompt(t)) return true;
        if (FrenchPronunciation.standalone(t)) return false;
        if (t.length() < 6) {
            return true;
        }
        if (PURE_TIMESTAMP_OR_COUNTER_PATTERN.matcher(t).matches()) {
            return true;
        }
        String lower = t.toLowerCase(java.util.Locale.ROOT);
        if (t.length() < 120 && (lower.startsWith("message dans ") || lower.startsWith("demander à ")
                || lower.startsWith("faire défiler jusqu") || lower.startsWith("écrire un message"))) return true;
        String[] exactNoise = new String[]{
                "j'aime", "commenter", "partager", "envoyer", "suivre", "s'abonner",
                "rechercher", "accueil", "notifications", "menu", "profil", "amis",
                "reels", "watch", "marketplace", "écrire un commentaire…",
                "écrire un commentaire...", "voir plus", "voir la traduction",
                "afficher l'original", "partagé avec public", "sponsorisé",
                "vespr vox", "lire", "pause", "stop", "texte copié",
                "basculer ou fermer les onglets", "ouvrir la page", "nouvel onglet",
                "rechercher ou saisir une adresse web", "plus d'options", "plus d’options",
                "ouvrir le menu", "fermer l'onglet", "fermer l’onglet"
        };
        for (String noise : exactNoise) {
            if (lower.equals(noise)) {
                return true;
            }
        }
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
        return letters < 4;
    }

    public static List<String> splitIntoSentences(String paragraph) {
        return SpeechText.split(paragraph);
    }
}
