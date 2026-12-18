package app.fishreadv2;

/** JNI model state belongs to LocalNarrator's single inference thread. */
final class Pocket {
    static { System.loadLibrary("fishpocket"); }
    static native float[] say(String root, String voice, String text);
    static native void clear();
    static native void cancel();
}
