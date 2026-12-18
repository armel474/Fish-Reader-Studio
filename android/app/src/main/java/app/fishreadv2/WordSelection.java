package app.fishreadv2;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** A hit is always tied to measured ink and source offsets, never to an estimated paragraph. */
final class WordSelection {
    private static final Pattern TOKEN=Pattern.compile("[^\\s\\p{Z}]+");
    static final class Word {
        final int sentence, start, end;
        final SentenceMap.Box box;
        Word(int sentence,int start,int end,SentenceMap.Box box) {
            this.sentence=sentence; this.start=start; this.end=end; this.box=box;
        }
    }
    final List<Word> words=new ArrayList<>();
    final List<String> text=new ArrayList<>();

    static String nativeRange(CharSequence text,int start,int end) {
        if(text==null || start<0 || end<0 || start==end || Math.max(start,end)>text.length()) return "";
        return text.subSequence(Math.min(start,end),Math.max(start,end)).toString().trim();
    }

    // The accessibility extra-data API indexes UTF-16, including spaces and punctuation.
    static void fromCharacters(String raw,List<SentenceMap.Box> chars,List<SentenceMap.Box> result){
        if(raw.length()!=chars.size()) return;
        Matcher m=TOKEN.matcher(raw);
        while(m.find()){
            int l=Integer.MAX_VALUE,t=l,r=Integer.MIN_VALUE,b=r;
            boolean whole=true;
            for(int i=m.start();i<m.end();i++){
                SentenceMap.Box c=chars.get(i);
                if(c==null){if(Character.isLetterOrDigit(raw.charAt(i))) whole=false; continue;}
                l=Math.min(l,c.left); t=Math.min(t,c.top); r=Math.max(r,c.right); b=Math.max(b,c.bottom);
            }
            if(whole && r>l && b>t) result.add(new SentenceMap.Box(m.group(),l,t,r,b));
        }
    }

    // Align by compact character offsets so typography, line wraps and apostrophes
    // do not change the text submitted to the speech engine.
    void add(List<String> sentences,List<SentenceMap.Box> boxes){
        StringBuilder ink=new StringBuilder();
        List<Integer> owners=new ArrayList<>();
        for(int i=0;i<boxes.size();i++){
            ink.append(SentenceMap.key(boxes.get(i).text));
            while(owners.size()<ink.length()) owners.add(i);
        }
        int cursor=0;
        for(String sentence:sentences){
            int flat=text.size();
            text.add(sentence);
            String key=SentenceMap.key(sentence);
            int at=key.isEmpty()?-1:ink.indexOf(key,cursor);
            if(at<0) continue;
            cursor=at+key.length();
            Matcher m=TOKEN.matcher(sentence);
            while(m.find()){
                String token=SentenceMap.key(m.group());
                if(token.isEmpty()) continue;
                int first=owners.get(at), last=owners.get(at+token.length()-1);
                int start=m.start(),end=m.end();
                at+=token.length();
                // A single OCR box spanning multiple words cannot identify the tapped one.
                if(first==last && !SentenceMap.key(boxes.get(first).text).equals(token))continue;
                for(int i=first;i<=last;i++){
                    SentenceMap.Box box=boxes.get(i);
                    if(box.right>box.left && box.bottom>box.top)
                        words.add(new Word(flat,start,end,box));
                }
            }
        }
    }

    int hit(int x,int y,int tolerance){
        int best=-1;
        long distance=(long)tolerance*tolerance+1;
        for(int i=0;i<words.size();i++){
            SentenceMap.Box b=words.get(i).box;
            long dx=Math.max(0,Math.max(b.left-x,x-b.right));
            long dy=Math.max(0,Math.max(b.top-y,y-b.bottom));
            long d=dx*dx+dy*dy;
            if(d<distance){ distance=d; best=i; }
        }
        return best;
    }

    String part(int sentence,int from,int to){
        Word a=words.get(from), b=to<0?null:words.get(to);
        if(sentence<a.sentence || b!=null && sentence>b.sentence)return "";
        String value=text.get(sentence);
        int start=sentence==a.sentence?a.start:0;
        int end=b!=null && sentence==b.sentence?b.end:value.length();
        // Include separate French closing punctuation, units and currency signs.
        if(end<value.length()){
            Matcher mark=Pattern.compile("^[\\s\\p{Z}]*[!?.,;:…»%€$]+").matcher(value.substring(end));
            if(mark.find())end+=mark.end();
        }
        return value.substring(start,end).trim();
    }
}
