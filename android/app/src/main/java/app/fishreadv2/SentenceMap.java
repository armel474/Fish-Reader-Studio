package app.fishreadv2;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** Screen coordinates. A sentence may span rows or share a row with its neighbours. */
final class SentenceMap {
    static class Box {
        final String text;
        final int left, top, right, bottom;
        Box(String text, int l, int t, int r, int b) {
            this.text=text; left=l; top=t; right=r; bottom=b;
        }
        boolean contains(int x,int y) {
            return x>=left && x<right && y>=top && y<bottom;
        }
    }
    final List<List<Box>> rows = new ArrayList<>();

    static String key(String text) {
        return text.toLowerCase(Locale.ROOT).replaceAll("[^\\p{L}\\p{N}]+","");
    }

    // Align cleaned text to visible words, skipping decorative glyphs and removed headers.
    static SentenceMap align(List<String> sentences, List<Box> words) {
        StringBuilder raw = new StringBuilder();
        List<Integer> owners = new ArrayList<>();
        for(int i=0;i<words.size();i++) {
            raw.append(key(words.get(i).text));
            while(owners.size()<raw.length()) owners.add(i);
        }
        SentenceMap map = new SentenceMap();
        int cursor=0;
        for(String sentence:sentences) {
            String wanted=key(sentence);
            int start=raw.indexOf(wanted,cursor);
            if(start<0 || wanted.isEmpty()) return null;
            cursor=start+wanted.length();
            List<Box> lines=new ArrayList<>();
            map.rows.add(lines);
            for(int i=owners.get(start); i<=owners.get(cursor-1); i++) {
                Box w=words.get(i);
                if(!lines.isEmpty()) {
                    Box a=lines.get(lines.size()-1);
                    int overlap=Math.min(a.bottom,w.bottom)-Math.max(a.top,w.top);
                    if(overlap*2>Math.min(a.bottom-a.top,w.bottom-w.top)) {
                        lines.set(lines.size()-1,new Box("",Math.min(a.left,w.left),Math.min(a.top,w.top),
                                Math.max(a.right,w.right),Math.max(a.bottom,w.bottom)));
                        continue;
                    }
                }
                lines.add(w);
            }
        }
        return map;
    }

    int hit(int x,int y,int tolerance) {
        int best=-1, distance=tolerance+1;
        for(int i=0;i<rows.size();i++) for(Box r:rows.get(i)) {
            if(r.contains(x,y)) return i;
            int d=Math.max(0,Math.max(r.left-x,x-r.right))+Math.max(0,Math.max(r.top-y,y-r.bottom));
            if(d<distance) { best=i; distance=d; }
        }
        return best;
    }

    /** One temporary position. Only hashes survive a re-scan, never persisted. */
    static final class Bookmark {
        private String scope="";
        private String target="", before="", after="";
        private long saved;
        void clear() { scope=target=before=after=""; }
        static String digest(String text) {
            try {
                byte[] value=java.security.MessageDigest.getInstance("SHA-256")
                    .digest(text.getBytes(java.nio.charset.StandardCharsets.UTF_8));
                return java.util.Arrays.toString(value);
            } catch(java.security.NoSuchAlgorithmException e) { throw new AssertionError(e); }
        }
        private String at(List<String> keys,int i) { return i<0||i>=keys.size()?"":keys.get(i); }
        void save(String document,List<String> keys,int index,long now) {
            scope=digest(document);
            target=at(keys,index);
            before=at(keys,index-1);
            after=at(keys,index+1);
            saved=now;
        }
        int find(String document,List<String> keys,long now) {
            if(now-saved>30*60_000L) clear();
            if(document.isEmpty() || target.isEmpty() || !scope.equals(digest(document))) return -1;
            int match=-1;
            for(int i=0;i<keys.size();i++) {
                if(!target.equals(keys.get(i))) continue;
                if(!(before.isEmpty() && after.isEmpty() && keys.size()==1)
                    && (before.isEmpty() || !before.equals(at(keys,i-1)))
                    && (after.isEmpty() || !after.equals(at(keys,i+1)))) continue;
                if(match!=-1) return -1;
                match=i;
            }
            return match;
        }
    }
}
