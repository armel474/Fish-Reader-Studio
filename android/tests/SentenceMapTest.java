package app.fishreadv2;

import java.util.Arrays;
import java.util.List;
import static app.fishreadv2.SentenceMap.Box;

public final class SentenceMapTest {
    private static int checks;
    private static void check(boolean ok) {
        if (!ok) throw new AssertionError("check "+(checks+1));
        checks++;
    }
    public static void main(String[] args) {
        List<String> sentences=Arrays.asList("Bonjour !","Tu viens ?", "En route.");
        SentenceMap m=SentenceMap.align(sentences,Arrays.asList(
            new Box("Titre",0,0,60,12),new Box("Bonjour!",0,15,80,30),
            new Box("Tu",88,15,115,30),new Box("viens?",0,34,58,50),
            new Box("En",65,34,84,50),new Box("route.",90,34,150,50)));
        check(m.hit(20,20,4)==0);
        check(m.hit(90,20,4)==1);
        check(m.hit(20,40,4)==1);
        check(m.hit(88,40,4)==2);
        check(m.hit(200,40,4)==-1);
        check(m.rows.get(1).size()==2);
        check(SentenceMap.align(sentences,Arrays.asList(new Box("Autre",0,0,10,10)))==null);
        SentenceMap.Bookmark b=new SentenceMap.Bookmark();
        check(b.find("Word",sentences,50)==-1);
        b.save("Word",sentences,2,100);
        check(b.find("Word",sentences,105)==2);
        check(b.find("Mail",sentences,105)==-1);
        check(b.find("Word",sentences.subList(1,3),105)==1);
        check(b.find("Word",Arrays.asList("Autre", "En route."),105)==-1);
        check(b.find("Word",Arrays.asList("Tu viens ?", "En route.","Tu viens ?", "En route."),105)==-1);
        check(b.find("Word",sentences,1800101)==-1);
        b.save("Word",sentences,1,1800102);
        b.clear();
        check(b.find("Word",sentences,1800103)==-1);
        System.out.println(checks+" sentence selection and resume checks passed");
    }
}
