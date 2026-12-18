package app.fishreadv2;

import java.util.Arrays;

public class FollowTest {
    static void check(boolean condition, String label) {
        if (!condition) throw new AssertionError(label);
    }
    public static void main(String[] args) {
        check(SpokenText.clean("Écouter avant ↗️").equals("Écouter avant"),"external arrow");
        check(SpokenText.clean("🔊 Écouter après ↗.").equals("Écouter après."),"two icons");
        check(SpokenText.clean("Lire\uE89E").equals("Lire"),"font glyph");
        check(SpokenText.clean("📲 ↗ ✅").isEmpty(),"icons only");
        check(SpokenText.clean("A🔗️B").equals("A B"),"separation");
        check(SpokenText.clean("12,50 € + 3 % = 12,875 €").equals("12,50 € + 3 % = 12,875 €"),"numbers");
        check(SpokenText.clean("Écouter avant open_in_new").equals("Écouter avant"),"accessibility label");
        check(SpokenText.clean("Un lien externe est utile.").equals("Un lien externe est utile."),"ordinary text");
        ScrollHandoff h = new ScrollHandoff();
        h.moved(true);
        check(!h.settled() && h.needsBoundary(),"wait for speech");
        check(h.finished() && !h.finished(),"one scan");
        h.moved(true);
        check(!h.finished() && h.settled(),"wait for screen");
        h.moved(true);
        h.settled();
        h.moved(true);
        check(!h.finished(),"another gesture resets timer");
        h.cancel();
        check(!h.settled() && !h.finished(),"pause cancels");
        h.moved(false);
        check(h.settled(),"end of page");
        ReadingSession r = new ReadingSession();
        r.load("document");
        r.sentenceCompleted("On arrive au bord du fleuve, en fin de journée.");
        check(r.firstUnread(Arrays.asList("au bord du fleuve en fin de journée", "Suite"))==1,"clipped start");
        String longer = "Au bord du fleuve, en fin de journée, le soleil brille.";
        check(longer.substring(r.prefixLength(longer)).equals("le soleil brille."),"clipped ending");
        r.sentenceCompleted("Autre phrase.");
        check(r.firstUnread(Arrays.asList("On arrive au bord du fleuve en fin de journée."))==0,"older phrase");
        check(r.firstUnread(Arrays.asList("Autre phrase !","Autre phrase."))==1,"keep intentional repetition");
        check(r.prefixLength("Autre phrase plus longue.")==0,"short match");
        r.clear();
        check(r.prefixLength(longer)==0,"clear");
        System.out.println("20 icon and scroll checks passed");
    }
}
