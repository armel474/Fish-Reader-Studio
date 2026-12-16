package app.fishreadv2;

final class BubbleSize {
    static final String KEY = "bubble_diameter_dp";
    static final int DEFAULT = 40;
    static final int MIN = 28;
    static final int MAX = 56;
    static int clamp(int value) { return Math.min(MAX, Math.max(MIN, value)); }
    static int touch(int value) { return Math.max(48, clamp(value)); }
    static int glyph(int value) { return Math.round(clamp(value) * 24f / 56f); }
}
