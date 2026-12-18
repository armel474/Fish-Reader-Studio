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
        System.out.println(checks+" screen recognition and scrolling checks passed");
    }
}
