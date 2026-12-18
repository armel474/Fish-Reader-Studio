package app.fishreadv2;

import java.util.ArrayList;
import java.util.List;

/** Geometry is scoped to one window. No content leaves this in-memory snapshot. */
final class Viewport {
    static final int UNKNOWN=Integer.MIN_VALUE;
    final List<String> keys=new ArrayList<>();
    final List<Integer> tops=new ArrayList<>();

    void add(String text,int top){
        String key=SentenceMap.key(text);
        if(key.length()<6) return;
        keys.add(key);
        tops.add(top);
    }

    // Positive means reading downwards. Ignore sticky headings when body anchors move.
    int movement(Viewport next,int tolerance){
        if(keys.isEmpty() || next.keys.isEmpty()) return UNKNOWN;
        List<Integer> changes=new ArrayList<>();
        int fixed=0;
        for(int i=0;i<keys.size();i++){
            String key=keys.get(i);
            int at=next.keys.indexOf(key);
            if(at<0 || next.keys.lastIndexOf(key)!=at || keys.indexOf(key)!=keys.lastIndexOf(key)) continue;
            int dy=tops.get(i)-next.tops.get(at);
            if(Math.abs(dy)>tolerance) changes.add(dy);
            else fixed++;
        }
        if(changes.isEmpty())
            return keys.equals(next.keys) || fixed>=2 && fixed*4>=Math.max(keys.size(),next.keys.size())*3 ? 0 : UNKNOWN;
        java.util.Collections.sort(changes);
        if(changes.get(0)<0 && changes.get(changes.size()-1)>0) return UNKNOWN;
        return changes.get(changes.size()/2);
    }

    static boolean retry(int movement,boolean nativeRequest,boolean alreadyTried){
        return movement==0 && nativeRequest && !alreadyTried;
    }

    // Audio indices and visible indices diverge when the user scrolls back, or
    // when two audio fragments correspond to one complete sentence on screen.
    static int locate(List<String> keys,String phrase,String before,String after){
        String key=SentenceMap.key(phrase);
        if(key.isEmpty()) return -1;
        int best=-1,score=0;
        String previous=SentenceMap.key(before), next=SentenceMap.key(after);
        for(int i=0;i<keys.size();i++){
            String candidate=keys.get(i);
            int match=candidate.equals(key)?4:0;
            if(match==0 && Math.min(key.length(),candidate.length())>=14 &&
                    (candidate.contains(key) || key.contains(candidate))) match=1;
            if(match==0) continue;
            if(i>0 && keys.get(i-1).equals(previous)) match++;
            if(i+1<keys.size() && keys.get(i+1).equals(next)) match++;
            if(match>score){best=i;score=match;}
            else if(match==score) best=-1;
        }
        return best;
    }
}
