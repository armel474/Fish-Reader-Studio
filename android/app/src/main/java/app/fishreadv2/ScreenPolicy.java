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
}
