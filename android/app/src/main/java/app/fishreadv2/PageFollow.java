package app.fishreadv2;

import java.util.HashSet;
import java.util.Set;

/** One pending viewport, independent of the lifetime of the audio buffer. */
final class PageFollow {
    private final Set<String> pages=new HashSet<>();
    private int revision;
    private boolean pending, drained;

    void start(String signature) {
        cancel();
        pages.clear();
        pages.add(signature);
    }
    int moved() {
        pending=true;
        return ++revision;
    }
    boolean pending(){ return pending; }
    boolean waiting(){ return pending && drained; }
    void endOfAudio(){ drained=pending; }
    boolean current(int id){ return pending && revision==id; }
    boolean unseen(String id){ return !id.isEmpty() && !pages.contains(id) && pages.size()<=100; }
    boolean accept(int token,String id) {
        if (!current(token) || !unseen(id)) return false;
        pages.add(id);
        cancel();
        return true;
    }
    void cancel(){ pending=drained=false; ++revision; }
}
