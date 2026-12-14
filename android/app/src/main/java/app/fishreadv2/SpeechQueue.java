package app.fishreadv2;

/** Only the current utterance may update progress, even after rapid seeks. */
final class SpeechQueue {
    private long generation;
    private int current;
    private int offset;
    private int base;

    void invalidate() { generation++; }
    void start(int index, boolean resume) {
        invalidate();
        if (!resume || current != index) offset = 0;
        current = index;
        base = offset;
    }
    String id(int index) { return generation + "/" + index; }
    boolean accepts(String id) { return id(current).equals(id); }
    int offset() { return offset; }
    void range(String id, int start, int length) {
        if (accepts(id) && start >= 0 && start < length - base) offset = base + start;
    }
    void advance() {
        current++;
        base = offset = 0;
    }
}
