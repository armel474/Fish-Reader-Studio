package app.fishreadv2;

import java.util.List;

/** Temporary system surfaces are never a new reading source. */
final class ReaderNavigation {
    static boolean systemPanel(String pkg) {
        return "com.android.systemui".equals(pkg)
                || "com.samsung.android.systemui".equals(pkg)
                || "com.android.permissioncontroller".equals(pkg)
                || "com.google.android.permissioncontroller".equals(pkg);
    }

    static int startIndex(List<Integer> paragraphs, int paragraph, int sentence) {
        int last = -1;
        for (int i = 0; i < paragraphs.size(); i++) {
            if (paragraphs.get(i) != paragraph) continue;
            last = i;
            if (sentence-- <= 0) return i;
        }
        return last;
    }
}
