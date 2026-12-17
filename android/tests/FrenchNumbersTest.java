package app.fishreadv2;

public final class FrenchNumbersTest {
    static int checks;
    static void check(String text,String expected) {
        for (boolean pocket:new boolean[]{true,false}) {
            String got=FrenchPronunciation.prepare(text,pocket);
            if (!got.equals(expected)) throw new AssertionError(text+" -> "+got);
            checks++;
        }
    }
    public static void main(String[] args) {
        check("De 4 500 $ à 9 500 $.","De quatre mille cinq cents dollars à neuf mille cinq cents dollars.");
        check("4500 dollars","quatre mille cinq cents dollars");
        check("1 250,75 $","mille deux cent cinquante dollars et soixante-quinze cents");
        check("1,05 €","un euro et cinq centimes");
        check("14 h 30 et 01:00","quatorze heures trente et une heure");
        check("15 % et 3,5 km","quinze pour cent et trois virgule cinq kilomètres");
        check("2026-12-16","seize décembre deux mille vingt-six");
        check("1er janvier","premier janvier");
        check("le 1er avril 2025","le premier avril deux mille vingt-cinq");
        check("1 er avril, 1ᵉʳ mai, 01 juin et 1 juillet","premier avril, premier mai, premier juin et premier juillet");
        check("21 avril et 11 mars","vingt et un avril et onze mars");
        check("1re page, 2e place, 4e et 90e","première page, deuxième place, quatrième et quatre-vingt-dixième");
        check("1ʳᵉ, 2ᵉ, 5ème, 9e, 80e","première, deuxième, cinquième, neuvième, quatre-vingtième");
        check("1h et 2 h","une heure et deux heures");
        check("Selon Québec.ca, le 1er avril.","Selon Québec point cé a, le premier avril.");
        check("Quebec.ca et https://www.quebec.ca","Québec point cé a et Québec point cé a");
        check("exemple.ca, nom@exemple.ca","exemple point cé a, nom@exemple.ca");
        check("• Vo us voyez un be au site.","Vous voyez un beau site.");
        check("V ous, vou s, bea u, b eau","Vous, vous, beau, beau");
        check("Vous avez un beau site.","Vous avez un beau site.");
        check("80 000","quatre-vingt mille");
        check("200 000","deux cent mille");
        check("1 000 000 $","un million de dollars");
        check("199,99 CAD","cent quatre-vingt-dix-neuf dollars canadiens et quatre-vingt-dix-neuf cents");
        check("00123","zéro zéro un deux trois");
        check("21, 71, 81, 91","vingt et un, soixante et onze, quatre-vingt-un, quatre-vingt-onze");
        check("12.50 $","douze dollars et cinquante cents");
        check("7 kg","sept kilogrammes");
        check("Qu’est-ce qu’une agence tout inclus ?","Qu’est-ce qu’une agence tout inclus ?");
        System.out.println(checks+" French numeric and question checks passed");
        for (boolean pocket:new boolean[]{true,false}) {
            for(String sentence:SpeechText.split("Qu’est-ce qu’une agence tout inclus ? Une PME utilise ChatGPT pour améliorer son SEO. Le budget varie de 4 500 $ à 9 500 $."))
                System.out.println((pocket?"pocket":"super")+"|"+FrenchPronunciation.prepare(sentence,pocket));
        }
    }
}
