package app.fishreadv2;

import java.util.List;
import static java.util.Arrays.asList;

public class ContinuousReadingTest {
    private static int checks;
    private static void check(boolean ok) {
        if(!ok) throw new AssertionError("continuous check "+(checks+1));
        checks++;
    }
    public static void main(String[] args) {
        ContinuousReading c=new ContinuousReading();
        c.start(false);
        check(c.begin("A")==-1);
        c.start(true);
        int t=c.begin("A");
        check(t>0 && c.pending());
        check(c.begin("B")==-1);
        check(!c.captured(t));
        check(c.audioEnded() && !c.audioEnded());
        check(c.begin("A")==-1);
        int u=c.begin("B");
        check(!c.audioEnded() && c.waitingForPage());
        check(!c.captured(t));
        check(c.captured(u) && !c.captured(u));
        int v=c.begin("C");
        c.cancel();
        check(!c.captured(v) && !c.audioEnded() && !c.current(v));
        c.start(true);
        check(c.begin("A")>0);
        c.cancel();
        List<String> old=asList("Début.", "Nous passons devant le grand parc");
        List<String> next=asList("Un bandeau", "Devant le grand parc, près du fleuve.", "Voilà.");
        ContinuousReading.Cut cut=ContinuousReading.continuation(old,next);
        check(cut.sentence==1 && next.get(1).substring(cut.offset).equals("près du fleuve."));
        check(ContinuousReading.continuation(old,old)==null);
        check(ContinuousReading.continuation(old,asList("Un tout autre texte."))==null);
        check(ContinuousReading.continuation(old,asList("Le grand parc.","Le grand parc.","Une suite."))==null);
        check(ContinuousReading.continuation(old,asList("Le grand", "parc !","— Et ici ?")).sentence==2);
        check(ContinuousReading.boundary("Vous avez dit :"));
        check(ContinuousReading.boundary("Commentaires"));
        check(ContinuousReading.boundary("Copy response"));
        check(ContinuousReading.boundary("À lire aussi"));
        check(!ContinuousReading.boundary("Les commentaires sont utiles."));
        check(!ContinuousReading.boundary("Vous avez dit que le texte est long."));
        System.out.println(checks+" continuous reading checks passed");
    }
}
