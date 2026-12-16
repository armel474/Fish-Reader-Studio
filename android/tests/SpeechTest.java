package app.fishreadv2;

import java.util.Arrays;
import java.util.List;

public class SpeechTest {
    static void check(boolean ok) {
        if (!ok) throw new AssertionError();
    }
    public static void main(String[] args) {
        check(SpeechText.split("M. Roy lit 3,14. Et toi ?").equals(Arrays.asList("M. Roy lit 3,14.", "Et toi ?")));
        check(SpeechText.split("Dr. Roy. Suite !").size() == 2);
        check(SpeechText.split("« Bonjour !» Oui.").size() == 2);
        check(SpeechText.split("  ").isEmpty());
        String raw = "a".repeat(2999) + "😀" + "b".repeat(5800);
        List<String> pieces = SpeechText.split(raw);
        check(String.join("", pieces).equals(raw));
        check(pieces.stream().allMatch(p -> p.length() <= SpeechText.LIMIT && !Character.isLowSurrogate(p.charAt(0))));
        SpeechQueue q = new SpeechQueue();
        q.start(4,false);
        String old = q.id(4);
        q.range(old, 9, 50);
        q.invalidate();
        check(!q.accepts(old));
        q.start(4,true);
        check(q.offset() == 9);
        q.range(q.id(4), 5, 50);
        check(q.offset() == 14);
        q.range(old, 7, 50);
        check(q.offset() == 14);
        String next = q.id(5);
        check(!q.accepts(next));
        q.advance();
        check(q.accepts(next) && q.offset() == 0);
        q.range(next, 16, 50);
        q.start(3, false);
        check(!q.accepts(next) && q.offset() == 0);
        System.out.println("13 speech assertions passed");
    }
}
