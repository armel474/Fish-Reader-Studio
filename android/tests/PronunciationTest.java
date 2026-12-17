package app.fishreadv2;

public class PronunciationTest {
    private static int checks;
    static void expect(String raw,String expected) {
        String actual=FrenchPronunciation.speak(raw,true);
        if(!expected.equals(actual)) throw new AssertionError(raw+" -> "+actual);
        checks++;
    }
    public static void main(String[] args) {
        expect("Qu'est-ce qu'une agence tout inclus ?", "Kèsse qu'une agence tout inclus ?");
        expect("« Qu’est-ce qu’une PME ? »","« Kèsse qu’une pé aime heu ? »");
        expect("Qu ’ est ‑ ce que ChatGPT ?","Kèsse que tchate gé pé té ?");
        expect("Est-ce qu’une agence existe ?", "Est-ce qu’une agence existe ?");
        expect("Le SEO local et les assistants IA.", "Le èsse hé eau local et les assistants i ah.");
        expect("Une IA, du S.E.O. et un PIANO", "Une i ah, du èsse hé eau. et un PIANO");
        expect("PME","pé aime heu");
        expect("Une PME.","Une pé aime heu.");
        expect("P.M.E. et TPE", "pé aime heu. et té pé heu");
        expect("Les P M E et les PMEs", "Les pé aime heu et les pé aime heu");
        expect("Chat GPT et GPT-4","tchate gé pé té et gé pé té-quatre");
        expect("ChatGPT, PME !","tchate gé pé té, pé aime heu !");
        expect("ChatGpt et chatgpt", "tchate gé pé té et tchate gé pé té");
        expect("Le chat dort. PMEplus, PM, TV, GPTs, équipement.", "Le chat dort. PMEplus, PM, TV, GPTs, équipement.");
        expect("https://chatgpt.com/PME", "lien web");
        expect("nom@PME.fr", "nom@PME.fr");
        if(!FrenchPronunciation.standalone("PME") || !FrenchPronunciation.standalone("ChatGPT") || !FrenchPronunciation.standalone("P.M.E.") || FrenchPronunciation.standalone("PM")) throw new AssertionError();
        if(!FrenchPronunciation.speak("Qu’est-ce ?",false).equals("Qu’est-ce ?")) throw new AssertionError();
        System.out.println((checks+2)+" French pronunciation checks passed");
    }
}
