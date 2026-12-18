package app.fishreadv2;

public class ScreenPolicyTest {
    private static int checks;
    private static void check(boolean value){
        if(!value) throw new AssertionError("ScreenPolicy "+(checks+1));
        checks++;
    }
    public static void main(String[] args){
        check(ScreenPolicy.promotion("« Vous manquez de temps ? Essayez le résumé génératif. »"));
        check(!ScreenPolicy.promotion("Le résumé de votre article."));
        check(ScreenPolicy.toolbar("android.widget.Toolbar","",90,1800));
        check(ScreenPolicy.toolbar("android.view.View","pkg:id/toolbar_title",100,1800));
        check(!ScreenPolicy.toolbar("android.widget.TextView","pkg:id/title",100,1800));
        check(!ScreenPolicy.toolbar("android.widget.Toolbar","",1200,1800));
        check(ScreenPolicy.overlaps(200,24,150,23));
        check(!ScreenPolicy.overlaps(200,24,200,2));
        check(!ScreenPolicy.overlaps(200,24,-100,-30));
        check(ScreenPolicy.scrollScore(900,1200,900,1600,false,true,false)==0);
        check(ScreenPolicy.scrollScore(900,1200,900,1600,false,true,true)>0);
        check(ScreenPolicy.scrollScore(900,120,900,1600,true,true,true)==0);
        check(ScreenPolicy.scrollScore(150,1200,900,1600,true,true,true)==0);
        check(ScreenPolicy.scrollScore(800,900,900,1600,true,false,false)>
                ScreenPolicy.scrollScore(900,1600,900,1600,false,true,true));
        check(ScreenPolicy.densePage(10,1250,1560));
        check(!ScreenPolicy.densePage(2,1530,1560));
        check(!ScreenPolicy.densePage(5,230,1560));
        check(ScreenPolicy.scrollScore(640,1250,720,1560,true,true,true)>
                ScreenPolicy.scrollScore(720,1450,720,1560,true,true,true));
        // 1.18.1: an OCR line cut at the screen edge belongs to the native paragraph.
        String paragraph="Il repère ce qui marche dans ta niche et écrit tes textes pour toi, chaque semaine.";
        check(ScreenPolicy.wordShare("Il repère ce qui marche dans ta niche et écrit tes",paragraph)>=.7);
        check(ScreenPolicy.wordShare(paragraph,"Il repère ce qui marche dans ta niche et écrit tes")<.8);
        check(ScreenPolicy.wordShare("Il repere ce qui marche dans ta niche et ecrit tes",paragraph)>=.7);
        check(ScreenPolicy.wordShare("Basculer ou fermer les onglets",paragraph)<.3);
        check(ScreenPolicy.wordShare("",paragraph)==0);
        check(ScreenPolicy.words("Chez DigiHunt, le forfait")==4);
        check(ScreenPolicy.pageSurface(1080,1900,1080,2340));
        check(!ScreenPolicy.pageSurface(1080,160,1080,2340));
        check(ScreenPolicy.picture("android.widget.Image"));
        check(ScreenPolicy.picture("android.widget.ImageButton"));
        check(!ScreenPolicy.picture("android.widget.TextView"));
        // 1.18.2: a 60-word paragraph whose other lines OCR already handed over is kept.
        check(!ScreenPolicy.hiddenContainer(60,10,50));
        check(ScreenPolicy.hiddenContainer(400,10,0));
        check(!ScreenPolicy.hiddenContainer(40,10,0));
        // 1.18.3: table header "Priorité" (left) is read before "Entreprise" (right, 4 px higher).
        int[] order=ScreenPolicy.readingOrder(new int[]{500,504,560,564},new int[]{540,544,600,604},new int[]{600,40,600,40});
        check(order[0]==1 && order[1]==0 && order[2]==3 && order[3]==2);
        // A link inside a tall paragraph is not pulled into a row.
        check(!ScreenPolicy.sameRow(100,400,200,240));
        // Stacked paragraphs keep their vertical order.
        order=ScreenPolicy.readingOrder(new int[]{100,300},new int[]{280,480},new int[]{60,40});
        check(order[0]==0 && order[1]==1);
        check(ScreenPolicy.composerPrompt("Envoyer un message à Manus"));
        check(ScreenPolicy.composerPrompt("Ask anything"));
        check(!ScreenPolicy.composerPrompt("Envoyer un message clair à vos clients demande de la préparation et du temps."));
        check(!ScreenPolicy.composerPrompt("Demandez à votre comptable"));
        System.out.println(checks+" screen recognition and scrolling checks passed");
    }
}
