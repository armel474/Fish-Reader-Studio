package app.fishreadv2;

import java.util.ArrayList;
import java.util.List;
import static java.util.Arrays.asList;

final class ViewportTest {
    static int n;
    static void check(boolean ok,String why) { if(!ok)throw new AssertionError(why); n++; }
    public static void main(String[] args){
        String a="Le territoire servi", b="Une agence établie dans votre ville";
        List<String> page=asList(a,b+" connaît votre marché local.","Les réalisations visibles");
        for(String last:asList(b,b.substring(0,b.length()-1))){
            ContinuousReading.Cut cut=ContinuousReading.continuation(asList(a,last),page);
            check(cut!=null && page.get(cut.sentence).substring(cut.offset).equals("connaît votre marché local."),"clipped word");
        }
        check(ContinuousReading.continuation(asList("Cette agence possède au total 120"),asList("Cette agence possède au total 1200 employés."))==null,"amount");
        check(ContinuousReading.continuation(asList("Une agence établie dans votre vill"),asList(b+" A.",b+" B."))==null,"ambiguous");
        List<SentenceMap.Box> cells=new ArrayList<>();
        for(int i=0;i<8;i++){
            int x=20+i%2*200,y=30+i/2*88;
            cells.add(new SentenceMap.Box(i==0?"Agence":i==1?"Site":i%2==1?"Oui":"Entreprise "+i,x,y,x+150,y+35));
        }
        List<ReadingGrid.Row> rows=ReadingGrid.detect(cells,2);
        check(rows.size()==3 && rows.get(0).text.equals("Entreprise 2 : Site, Oui"),"two columns");
        check(rows.get(0).top==118,"highlight starts on data row");
        check(ContinuousReading.screenContinuation(asList(a,b+" Partager"),page)!=null,"attached share control");
        Viewport old=new Viewport(),next=new Viewport(),back=new Viewport();
        old.add(a,400);old.add(b,500);
        next.add(a,100);next.add(b,200);
        back.add(a,404);back.add(b,504);
        check(old.movement(next,10)==300,"down");
        check(next.movement(old,10)==-300,"up");
        check(old.movement(back,10)==0,"stationary jitter");
        check(old.movement(new Viewport(),10)==Viewport.UNKNOWN,"empty scan");
        check(Viewport.retry(0,true,false),"one permitted fallback");
        check(!Viewport.retry(0,true,true) && !Viewport.retry(Viewport.UNKNOWN,true,false)
                && !Viewport.retry(300,true,false) && !Viewport.retry(0,false,false),"no extra gestures");
        List<String> keys=new ArrayList<>();
        for(String s:page)keys.add(SentenceMap.key(s));
        check(Viewport.locate(keys,b,a,"")==1,"old audio is still visible");
        check(Viewport.locate(keys,"connaît votre marché local.","","")==1,"new fragment");
        check(Viewport.locate(keys,"Texte hors écran.","","")==-1,"no ghost highlight");
        keys.add(keys.get(0));
        check(Viewport.locate(keys,a,"","")==-1,"ambiguous heading");
        check(Viewport.locate(keys,a,page.get(2),"")==3,"neighbour disambiguates");
        System.out.println(n+" article and grid checks passed");
    }
}
