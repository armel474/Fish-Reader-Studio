package app.fishreadv2;

import static java.util.Arrays.asList;

public class PageFollowTest {
    static int n;
    static void check(boolean value){if(!value)throw new AssertionError("page "+(n+1)); n++;}
    public static void main(String[] args) {
        PageFollow f=new PageFollow();
        f.start("original");
        int old=f.moved();
        int latest=f.moved();
        check(!f.accept(old,"stale"));
        check(f.pending() && !f.waiting());
        check(!f.accept(latest,"original"));
        check(f.accept(latest,"next"));
        check(!f.accept(latest,"duplicate"));
        int slow=f.moved();
        f.endOfAudio();
        check(f.waiting());
        int stable=f.moved();
        check(!f.accept(slow,"old") && f.waiting());
        check(f.accept(stable,"after") && !f.pending());
        int beforePause=f.moved();
        f.cancel();
        check(!f.accept(beforePause,"old"));
        check(!f.unseen("next"));
        f.start("fresh");
        check(f.unseen("next"));
        check(ContinuousReading.continuation(asList("La première étape est terminée"),asList("La premiere etape est terminee.","Suite."))!=null);
        check(ContinuousReading.continuation(asList("Les phrases de ce texte restent faciles à lire"),asList("Les phrases de ce texle restent faciles à lire.","Suite."))!=null);
        check(ContinuousReading.continuation(asList("Les pages de ce texte coûtent 1500 dollars"),asList("Les pages de ce texte coûtent 1600 dollars.","Suite."))==null);
        check(ContinuousReading.continuation(asList("La suite est ici"),asList("La suite est ici. La suite est ici."))==null);
        check(ContinuousReading.continuation(asList("La suite est ici"),asList("Autre document."))==null);
        for(int i=0;i<100;i++) check(f.accept(f.moved(),"page"+i));
        check(!f.unseen("page100"));
        System.out.println(n+" viewport and scroll checks passed");
    }
}
