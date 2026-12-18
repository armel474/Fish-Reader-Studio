package app.fishreadv2;

import android.content.Context;
import android.os.SystemClock;
import java.util.ArrayDeque;

/** Opt-in, bounded, process-local. Only fixed labels and integer measurements. */
final class ReaderMetrics {
    enum Event {
        SELECTION("Sélection Android"), CHARACTERS("Coordonnées Android"), OCR("Analyse visuelle"),
        WORD("Lecture depuis un mot"), RANGE("Lecture de la sélection"),
        NATIVE("Texte Android disponible avant le résultat OCR"),
        SCAN("Scan (ms)"), MOVE("Déplacement (px)"), UNKNOWN("Déplacement indéterminé"),
        STATIONARY("Page immobile"), SWIPE("Glissement de secours"),
        JOIN("Nouvelles phrases"), BACK("Retour"), UNMATCHED("Raccord incertain"),
        FAILED("Capture impossible"), SYNTH("Synthèse (ms)"), GAP("Tampon audio vide (ms)"),
        WAIT("Attente de la page (ms)"), REFUSED("Défilement refusé");
        final String label;
        Event(String label){this.label=label;}
    }
    static final String KEY="reader_metrics";
    private static final ArrayDeque<String> history=new ArrayDeque<>();
    private static boolean enabled;
    private static long start;
    static void init(Context c){
        enable(c.getSharedPreferences("fish_reader_prefs",Context.MODE_PRIVATE).getBoolean(KEY,false));
    }
    static synchronized void enable(boolean on){
        if(!on || !enabled){ history.clear(); start=now(); }
        enabled=on;
    }
    static long now(){return SystemClock.elapsedRealtime();}
    static synchronized void record(Event event,long value){
        if(!enabled)return;
        while(history.size()>=64)history.removeFirst();
        history.addFirst("+"+(now()-start)+" ms   "+event.label+(value==Long.MIN_VALUE?"":"  "+value));
    }
    static void record(Event event){record(event,Long.MIN_VALUE);}
    static synchronized String report(){
        return history.isEmpty()?"Aucune mesure en mémoire.":android.text.TextUtils.join("\n",history);
    }
}
