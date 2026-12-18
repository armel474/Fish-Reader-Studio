package app.fishreadv2;

import java.util.*;
import static java.util.Arrays.asList;

class WordSelectionTest {
    static int n;
    static void check(boolean value){if(!value)throw new AssertionError("word "+(n+1)); n++;}
    static SentenceMap.Box box(String t,int x,int y){return new SentenceMap.Box(t,x,y,x+42,y+20);}
    public static void main(String[] args){
        check(WordSelection.nativeRange("Un texte",3,8).equals("texte"));
        check(WordSelection.nativeRange("Un texte",8,3).equals("texte"));
        check(WordSelection.nativeRange("Un texte",3,3).isEmpty());
        check(WordSelection.nativeRange("Un texte",-1,3).isEmpty());
        check(WordSelection.nativeRange("Un texte",3,9).isEmpty());
        WordSelection w=new WordSelection();
        w.add(asList("Votre site est clair.","Est-ce qu’il fonctionne ?"),asList(
            box("Votre",0,0),box("site",50,0),box("est",100,0),box("clair.",150,0),
            box("Est-ce",0,40),box("qu'il",50,40),box("fonctionne",100,40)));
        w.add(asList("Oui, très bien."),asList(box("Oui,",0,100),box("très",50,100),box("bien.",100,100)));
        check(w.hit(60,10,3)==1);
        check(w.hit(45,30,3)==-1);
        check(w.part(0,1,-1).equals("site est clair."));
        check(w.part(1,1,-1).equals("Est-ce qu’il fonctionne ?"));
        check(w.part(0,5,6).isEmpty());
        check(w.part(1,5,6).equals("qu’il fonctionne ?"));
        check(w.part(2,5,6).isEmpty());
        check(w.part(2,1,8).equals("Oui, très"));
        check(w.part(2,8,8).equals("très"));
        List<SentenceMap.Box> chars=new ArrayList<>(), boxes=new ArrayList<>();
        String raw="abc def";
        for(int i=0;i<raw.length();i++) chars.add(i==2?null:box("",10*i,0));
        WordSelection.fromCharacters(raw,chars,boxes);
        check(boxes.size()==1 && boxes.get(0).text.equals("def") && boxes.get(0).left==40);
        WordSelection x=new WordSelection();
        x.add(asList("bon bon"),asList(box("bon",0,0),box("bon",50,0)));
        check(x.part(0,1,-1).equals("bon"));
        x.add(asList("Texte mal aligné."),asList(box("Autre",0,85)));
        check(x.hit(20,85,2)==-1);
        check(x.text.size()==2);
        System.out.println(n+" native and word selection checks passed");
    }
}
