package app.fishreadv2;

import java.util.Arrays;
import java.util.List;
public final class ReaderNavigationTest {
    private static void check(boolean value) { if (!value) throw new AssertionError(); }
    public static void main(String[] args) {
        check(ReaderNavigation.systemPanel("com.android.systemui"));
        check(ReaderNavigation.systemPanel("com.samsung.android.systemui"));
        check(!ReaderNavigation.systemPanel("com.facebook.katana"));
        check(!ReaderNavigation.systemPanel("com.android.systemui.fake"));
        List<Integer> map = Arrays.asList(0,0,1,1,1,2);
        check(ReaderNavigation.startIndex(map,1,2) == 4);
        check(ReaderNavigation.startIndex(map,1,0) == 2);
        check(ReaderNavigation.startIndex(map,0,1) == 1);
        check(ReaderNavigation.startIndex(map,2,0) == 5);
        check(ReaderNavigation.startIndex(map,3,0) == -1);
        check(ReaderNavigation.startIndex(map,1,9) == 4);
        System.out.println("10 system panel and sentence navigation checks passed");
    }
}
