package app.fishreadv2;

import java.util.Arrays;
import java.util.List;

public class StructureTest {
    static void expect(String raw, String... parts) {
        List<String> got = SpeechText.split(raw);
        if (!got.equals(Arrays.asList(parts))) throw new AssertionError(got.toString());
    }
    public static void main(String[] args) {
        expect("Ce matin, après la pluie,\nnous sommes sortis. Et toi ?",
                "Ce matin, après la pluie, nous sommes sortis.", "Et toi ?");
        expect("« Tu viens ? » Elle sourit.", "« Tu viens ? »", "Elle sourit.");
        expect("Bonjour.Vous allez bien ?Oui !", "Bonjour.", "Vous allez bien ?", "Oui !");
        expect("Chez Mme Roy, à 12 h 30, le repas coûte 3,14 €.", "Chez Mme Roy, à 12 h 30, le repas coûte 3,14 €.");
        expect("Il hésite… puis reprend.", "Il hésite… puis reprend.");
        expect("M. Martin arrive. Dr. Roy repart.", "M. Martin arrive.", "Dr. Roy repart.");
        expect("Premier titre\n\nun nouveau paragraphe", "Premier titre","un nouveau paragraphe");
        expect("• Pommes,\n• Poires", "• Pommes,", "• Poires");
        expect("Un texte long qui\ncontinue ici.", "Un texte long qui continue ici.");
        expect("L’\nété arrive.", "L’été arrive.");
        expect("Le prix est de 3,14 €.Merci.", "Le prix est de 3,14 €.", "Merci.");
        expect("Va sur https://Site.Exemple.fr puis lis.", "Va sur https://Site.Exemple.fr puis lis.");
        expect("1. Un point\n2. Autre point", "1. Un point","2. Autre point");
        System.out.println("13 structure checks passed");
    }
}
