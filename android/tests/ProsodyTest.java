package app.fishreadv2;

public class ProsodyTest {
    static void check(boolean ok) { if (!ok) throw new AssertionError(); }
    public static void main(String[] args) {
        check(FrenchProsody.clauses("Au bord du fleuve, le vent se lève.").size() == 2);
        check(FrenchProsody.clauses("Prix : 3,14 euros à 10:30.").size() == 2);
        check(FrenchProsody.clauses("Il arrive à 12 : 30 demain.").size() == 1);
        check(FrenchProsody.clauses("Paris, Lyon, Nice.").size() == 1);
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
        System.out.println("12 prosody checks passed");
    }
}
