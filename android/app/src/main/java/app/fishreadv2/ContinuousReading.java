package app.fishreadv2;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** One explicitly started run. No automatic retry on an ambiguous or stationary page. */
final class ContinuousReading {
    static final String KEY="reading_mode";
    static final int SCREEN=0, MANUAL=1, AUTO=2, ASSISTED=3;
    private static final Pattern WORD=Pattern.compile("[\\p{L}\\p{M}\\p{N}]+");
    private static final Pattern END=Pattern.compile(
            "(?iu)^(?:(?:[0-9., ]+ )?(?:commentaires?|comments)|tous les commentaires|les plus pertinents|"
            +"articles? (?:similaires?|recommandés?|connexes?)|à lire aussi|sur le même sujet|related articles|"
            +"recommended for you|vous avez dit|you said|you asked|chatgpt a dit|chatgpt said|claude a répondu|"
            +"claude responded|regenerate response|régénérer la réponse|bonne réponse|mauvaise réponse|"
            +"good response|bad response|copier la réponse|copy response|signaler la réponse|"
            +"écrire un commentaire|write a comment|j['’]aime[ ·]+commenter.*)\\s*[:…!.]?$");
    static boolean boundary(String line) {
        return line!=null && line.length()<100 && END.matcher(line.trim()).matches();
    }

    static final class Cut {
        final int sentence, offset;
        Cut(int sentence,int offset) { this.sentence=sentence; this.offset=offset; }
    }

    private static final Pattern MARKS=Pattern.compile("\\p{M}+");
    private static String fold(String word){
        return MARKS.matcher(java.text.Normalizer.normalize(word,java.text.Normalizer.Form.NFD))
                .replaceAll("").toLowerCase(Locale.ROOT);
    }

    // A single substituted letter is acceptable only in a long, unique overlap.
    private static boolean overlaps(List<String> old,List<String> page,int pos,int n) {
        int differences=0;
        for(int j=0;j<n;j++){
            String a=old.get(old.size()-n+j), b=page.get(pos+j);
            if(a.equals(b)) continue;
            // One clipped final letter, only after five exact words. Never change a number.
            if(j==n-1 && n>=6 && differences==0 && a.length()>=4 && b.length()==a.length()+1
                    && b.startsWith(a) && b.matches("\\p{L}+")) continue;
            if(n<7 || a.length()<4 || a.length()!=b.length() || j==n-1) return false;
            for(int k=0;k<a.length();k++){
                if(a.charAt(k)==b.charAt(k)) continue;
                if(!Character.isLetter(a.charAt(k)) || !Character.isLetter(b.charAt(k)) || ++differences>1) return false;
            }
        }
        return true;
    }

    // Match a suffix even when a screenshot cuts a sentence or line in half.
    // Require a unique anchor. Offsets refer to the original, not normalized, text.
    static Cut continuation(List<String> old,List<String> page) {
        List<String> tail=new ArrayList<>(), words=new ArrayList<>();
        List<Cut> positions=new ArrayList<>();
        for(int i=Math.max(0,old.size()-12);i<old.size();i++) {
            Matcher m=WORD.matcher(old.get(i));
            while(m.find()) tail.add(fold(m.group()));
        }
        for(int i=0;i<page.size();i++) {
            Matcher m=WORD.matcher(page.get(i));
            while(m.find()) {
                positions.add(new Cut(i,m.start()));
                words.add(fold(m.group()));
            }
        }
        for(int n=Math.min(80,Math.min(tail.size(),words.size()));n>=3;n--) {
            int match=-1;
            for(int i=0;i+n<=words.size();i++) {
                if(!words.get(i).equals(tail.get(tail.size()-n))) continue;
                if(!overlaps(tail,words,i,n)) continue;
                if(match!=-1) return null;
                match=i+n;
            }
            if(match>=0) {
                if(match==words.size()) return null;
                Cut pos=positions.get(match);
                if(positions.get(match-1).sentence!=pos.sentence) return new Cut(pos.sentence,0);
                return pos;
            }
        }
        return null;
    }

    static Cut screenContinuation(List<String> loaded,List<String> page){
        if(loaded.isEmpty()) return null;
        String last=loaded.get(loaded.size()-1);
        // A separately labelled control can be attached to a line at the bottom edge.
        String body=last.replaceFirst("(?u)\\s+(?:Partager|Copier le lien|Voir plus)$","");
        if(!body.equals(last) && body.length()>=24){
            loaded=new ArrayList<>(loaded);
            loaded.set(loaded.size()-1,body);
        }
        return continuation(loaded,page);
    }

    private final Set<String> pages=new HashSet<>();
    private int epoch;
    private boolean enabled, pending, finished, ready;
    void start(boolean auto) {
        cancel();
        pages.clear();
        enabled=auto;
    }
    void cancel() {
        epoch++;
        enabled=pending=finished=ready=false;
    }
    boolean enabled() { return enabled; }
    void invalidateCapture() { ready=false; }
    boolean pending() { return pending; }
    int token() { return epoch; }
    boolean waitingForPage() { return pending && finished; }
    boolean current(int token) { return pending && epoch==token; }
    int begin(String signature) {
        if(!enabled || pending || signature.isEmpty() || pages.size()>=100 || !pages.add(signature)) return -1;
        pending=true;
        finished=ready=false;
        return ++epoch;
    }
    boolean seen(String signature) { return pages.contains(signature); }
    boolean audioEnded() { if(!pending) return false; finished=true; return consume(); }
    boolean captured(int token) { if(!current(token)) return false; ready=true; return consume(); }
    private boolean consume() {
        if(!finished || !ready) return false;
        pending=false;
        return true;
    }
}
