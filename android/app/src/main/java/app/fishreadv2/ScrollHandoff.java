package app.fishreadv2;

/** A follow scan needs both a settled screen and the end of the current sentence. */
final class ScrollHandoff {
    private boolean waiting, still, speaking;
    void moved(boolean playing) {
        waiting = true;
        still = false;
        speaking = playing;
    }
    boolean needsBoundary() { return waiting && speaking; }
    boolean settled() { still = true; return consume(); }
    boolean finished() { speaking = false; return consume(); }
    private boolean consume() {
        if (!waiting || !still || speaking) return false;
        waiting = false;
        return true;
    }
    void cancel() { waiting = still = speaking = false; }
}
