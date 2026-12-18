package app.fishreadv2;

import java.util.ArrayList;
import java.util.List;
import static java.util.Arrays.asList;

final class Release112Test {
    private static int checks;
    private static void check(boolean ok) {
        if (!ok) throw new AssertionError("Check "+(checks+1));
        checks++;
    }
    public static void main(String[] args) {
        ReadingSession session=new ReadingSession();
        session.load("doc");
        session.play();
        session.sentenceCompleted("Il existe 4 façons de faire le site d’une PME.");
        List<String> next=asList("L’essentiel", "Il existe 4 façons de faire le site d’une PME.",
                "Pour une PME sans équipe marketing, le studio intégré offre le meilleur équilibre.");
        String current="Pour une PME sans équipe marketing, le studio intégré offre le";
        ContinuousReading.Cut pos=session.afterCurrent(next,current);
        check(pos.sentence==2 && next.get(2).substring(pos.offset).equals("meilleur équilibre."));
        session.sentenceCompleted(current);
        check(session.afterCurrent(next,"").offset==pos.offset);
        check(session.afterCurrent(asList("Écran sans aucun recouvrement"),"")==null);
        check(session.afterCurrent(asList(current,current,"Encore."),"")==null);
        session.clear();
        check(session.afterCurrent(next,"")==null && !session.hasDocument());
        session.load("doc");
        session.sentenceCompleted("Les plateformes Wix et Squarespace permettent de monter un site sans programmer.");
        next=asList("Faire soi-même avec Wix ou Squarespace",
                "Les plateformes Wix et Squarespace permettent de monter un site sans programmer.", "La suite.");
        check(session.afterCurrent(next,"").sentence==2);
        ContinuousReading flow=new ContinuousReading();
        flow.start(true);
        int t=flow.begin("first");
        check(!flow.captured(t));
        flow.invalidateCapture();
        check(!flow.audioEnded() && flow.captured(t));
        flow.cancel();
        check(!flow.captured(t));
        String phrase="Le meilleur choix si vous savez exactement ce que vous voulez et que vous écrivez.";
        String broken=phrase.replace("vous","vo us").replace("voulez","vou lez");
        check(FrenchPronunciation.repair(broken).equals(phrase));
        check(FrenchPronunciation.repair("so uvent sou vent souv ent").equals("souvent souvent souvent"));
        check(FrenchPronunciation.speak("4 500 $ ou 9 500 $",true).equals("quatre mille cinq cents dollars ou neuf mille cinq cents dollars"));
        check(FrenchPronunciation.speak("1,05 €",false).equals("un euro et cinq centimes"));
        check(SpeechText.nativeSpan("Avant. "+phrase+" Après.",broken).equals(phrase));
        check(SpeechText.nativeSpan(phrase+phrase,broken)==null);
        check(SpeechText.split("Chez\nDigiHunt, la lec\u00ad\nture.").equals(asList("Chez DigiHunt, la lecture.")));
        List<SentenceMap.Box> cells=new ArrayList<>();
        int i=0;
        for (String cell:asList("", "Studio", "Agence","Prix","Fixe","Élevé","Textes","Oui","Non")) {
            int x=100*(i%3), y=30*(i/3);
            if (!cell.isEmpty()) cells.add(new SentenceMap.Box(cell,x,y,x+70,y+20));
            i++;
        }
        List<ReadingGrid.Row> rows=ReadingGrid.detect(cells,1);
        check(rows.size()==2 && rows.get(0).text.equals("Prix : Studio, Fixe ; Agence, Élevé"));
        cells.remove(cells.size()-1);
        check(ReadingGrid.detect(cells,1).isEmpty());
        System.out.println(checks+" video and continuity checks passed");
    }
}
