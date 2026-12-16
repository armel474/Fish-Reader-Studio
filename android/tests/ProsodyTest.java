package app.fishreadv2;

public class ProsodyTest {
    static void check(boolean ok) { if (!ok) throw new AssertionError(); }
    public static void main(String[] args) {
        check(FrenchProsody.rate("tom", "Suite.", 1f) < 1f);
        check(FrenchProsody.rate("siwis", "Suite.", 1f) == 1f);
        check(FrenchProsody.pauseMs("Le matin,",true,1f) < FrenchProsody.pauseMs("Fin.",false,1f));
        check(FrenchProsody.pauseMs("Voyons :",true,1f) == 260);
        check(FrenchProsody.pauseMs("« On y va ? »", false, 1) == 380);
        check(FrenchProsody.pauseMs("Suite.", true, 1) > FrenchProsody.pauseMs("Suite.", false, 1));
        check(FrenchProsody.pauseMs("Suite…", false, 2) < FrenchProsody.pauseMs("Suite…", false, 1));
        float[] wave = new float[1200];
        java.util.Arrays.fill(wave,0,1000,.25f);
        check(FrenchProsody.shape(wave, 1000, "Encore,",145).length == 1200);
        check(FrenchProsody.shape(wave, 1000, "Encore,",260).length == 1260);
        check(FrenchProsody.shape(wave, 1000, "Tu viens ?",0).length < 1200);
        check(FrenchProsody.shape(wave, 1000, "Pourquoi ?",0).length == 1200);
        check(FrenchProsody.shape(wave, 1000, "Fin.",0).length > 1200);
        check(FrenchProsody.render("tom",wave,1000,"Tu viens ?",0).length == wave.length);
        float[] lead = new float[1200];
        java.util.Arrays.fill(lead,180,1100,.2f);
        check(FrenchProsody.render("tom",lead,1000,"Salut.",0).length == 1070);
        System.out.println("14 prosody checks passed");
    }
}
