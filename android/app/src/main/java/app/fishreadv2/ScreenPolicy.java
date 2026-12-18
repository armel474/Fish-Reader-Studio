package app.fishreadv2;

import java.util.Locale;

/** Screen-space checks shared by the accessibility and visual passes. */
final class ScreenPolicy {
    static boolean toolbar(String role,String id,int height,int screenHeight){
        if(height<=0 || height>screenHeight/5) return false;
        String name=id.substring(id.lastIndexOf('/')+1).toLowerCase(Locale.ROOT);
        return role.endsWith("Toolbar") || role.endsWith("ActionBar")
                || name.equals("toolbar") || name.equals("action_bar") || name.equals("top_app_bar")
                || name.equals("bottom_navigation") || name.equals("toolbar_title");
    }

    static boolean densePage(int count,int coverage,int height){
        return count>=5 && height>0 && coverage>=height*2/3;
    }

    static boolean promotion(String value){
        String lower=value.toLowerCase(Locale.ROOT);
        return lower.length()<125 && (lower.contains("essayez le résumé génératif")
                || lower.equals("assistant ia") || lower.equals("plus d’outils"));
    }

    static boolean overlaps(int width,int height,int overlapWidth,int overlapHeight){
        return width>0 && height>0 && overlapWidth>0 && overlapHeight>0
                && 3L*overlapWidth*overlapHeight>(long)width*height;
    }

    // Automatic advances require an anchor. Only a deliberate tap can use the centre.
    static long scrollScore(int width,int height,int screenWidth,int screenHeight,
            boolean containsAnchor,boolean containsCentre,boolean explicit){
        if(width<screenWidth/3 || height<screenHeight/4) return 0;
        if(!containsAnchor && !(explicit && containsCentre)) return 0;
        long area=(long)screenWidth*screenHeight;
        // Prefer the article viewport inside a larger, also scrollable browser shell.
        long weight=containsAnchor?4:0;
        if(containsCentre) weight+=2;
        if(width>=screenWidth/2 && height>=screenHeight/2) weight++;
        return (weight+1)*area-Math.min(area,(long)width*height);
    }

    /** A web surface covering a third or more of the screen is the page of a browser. */
    static boolean pageSurface(int width,int height,int screenWidth,int screenHeight){
        return width>0 && height>0 && 3L*width*height>=(long)screenWidth*screenHeight;
    }

    static boolean picture(String role){
        return role.endsWith("Image") || role.endsWith("ImageView") || role.endsWith("ImageButton");
    }

    private static final java.util.regex.Pattern SEPARATOR=java.util.regex.Pattern.compile("[^\\p{L}\\p{N}]+");

    /**
     * A native block is dropped as an oversized container only when OCR covered none of
     * its lines: otherwise its owned lines were removed from OCR and would be lost.
     */
    static boolean hiddenContainer(int nativeWords,int echoedWords,int seenWords){
        return seenWords==0 && nativeWords>2*echoedWords+30;
    }

    /**
     * Reading order: top to bottom, but cells of one visual row (similar height, mostly
     * overlapping vertically) left to right, even when one starts a few pixels higher.
     * Returns indices into the given arrays.
     */
    static int[] readingOrder(int[] top,int[] bottom,int[] left){
        int n=top.length;
        Integer[] order=new Integer[n];
        for(int i=0;i<n;i++) order[i]=i;
        java.util.Arrays.sort(order,(a,b)->top[a]!=top[b]?Integer.compare(top[a],top[b]):Integer.compare(left[a],left[b]));
        int[] out=new int[n];
        int k=0;
        for(int i=0;i<n;){
            int first=order[i];
            java.util.List<Integer> row=new java.util.ArrayList<>();
            row.add(first);
            int j=i+1;
            while(j<n && sameRow(top[first],bottom[first],top[order[j]],bottom[order[j]])) row.add(order[j++]);
            row.sort((a,b)->Integer.compare(left[a],left[b]));
            for(int r:row) out[k++]=r;
            i=j;
        }
        return out;
    }

    static boolean sameRow(int topA,int bottomA,int topB,int bottomB){
        int ha=bottomA-topA, hb=bottomB-topB;
        int low=Math.min(ha,hb), high=Math.max(ha,hb);
        int overlap=Math.min(bottomA,bottomB)-Math.max(topA,topB);
        return low>0 && high<=3*low && 10L*overlap>=6L*low;
    }

    /** Placeholder or call to action of a message composer, never document text. */
    static boolean composerPrompt(String text){
        String lower=text.trim().toLowerCase(Locale.ROOT).replace('’','\'');
        if(lower.isEmpty() || lower.split("\\s+").length>6) return false;
        for(String prompt:new String[]{"envoyer un message","écrire un message","ecrire un message",
                "send a message","message à ","message a ","posez une question","ask anything"})
            if(lower.startsWith(prompt)) return true;
        return false;
    }

    static int words(String text){
        int n=0;
        for(String w:SEPARATOR.split(text.toLowerCase(Locale.ROOT))) if(w.length()>1) n++;
        return n;
    }

    /** Share of the words of part that also occur in whole, ignoring case and punctuation. */
    static double wordShare(String part,String whole){
        java.util.Set<String> known=new java.util.HashSet<>();
        for(String w:SEPARATOR.split(whole.toLowerCase(Locale.ROOT))) if(w.length()>1) known.add(w);
        int total=0,found=0;
        for(String w:SEPARATOR.split(part.toLowerCase(Locale.ROOT))){
            if(w.length()<2) continue;
            total++;
            if(known.contains(w)) found++;
        }
        return total==0?0:(double)found/total;
    }
}
