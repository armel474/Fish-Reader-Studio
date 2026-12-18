package app.fishreadv2;

import java.time.LocalDate;
import java.time.DateTimeException;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Speech-only normalization. Keep the source intact for OCR alignment and scroll anchors. */
final class FrenchNumbers {
    private static final String[] SMALL={"zéro","un","deux","trois","quatre","cinq","six","sept","huit",
        "neuf","dix","onze","douze","treize","quatorze","quinze","seize"};
    private static final String[] TENS={"","","vingt","trente","quarante","cinquante","soixante"};
    private static final String[] MONTHS={"","janvier","février","mars","avril","mai","juin","juillet",
        "août","septembre","octobre","novembre","décembre"};
    private static final Pattern FIRST_DAY=Pattern.compile(
        "(?iu)(?<![\\p{L}\\p{N}])0?1(?: *(?:er|ᵉʳ))? +(?=(?:"+String.join("|",java.util.Arrays.copyOfRange(MONTHS,1,13))+")\\b)");
    private static final Pattern ORDINAL=Pattern.compile(
        "(?iu)(?<![\\p{L}\\p{N}])([1-9][0-9]{0,2})(er|ᵉʳ|re|ʳᵉ|ère|e|ᵉ|ème|eme)(s?)(?![\\p{L}\\p{N}])");
    private static String ordinals(String text) {
        Matcher m=ORDINAL.matcher(text);
        StringBuffer out=new StringBuffer();
        while(m.find()){
            int n=Integer.parseInt(m.group(1));
            String suffix=m.group(2).toLowerCase(java.util.Locale.ROOT);
            String name;
            if(n==1 || suffix.contains("r") || suffix.contains("ʳ")){
                if(n!=1) continue;
                name=suffix.equals("re") || suffix.equals("ʳᵉ") || suffix.equals("ère")?"première":"premier";
            } else {
                String base=words(n,false);
                if(base.endsWith("e")) base=base.substring(0,base.length()-1);
                if(base.endsWith("q")) base+="u";
                if(base.endsWith("f")) base=base.substring(0,base.length()-1)+"v";
                name=base+"ième";
            }
            m.appendReplacement(out,name+m.group(3));
        }
        return m.appendTail(out).toString();
    }
    private static final Pattern VALUE=Pattern.compile(
        "(?<!\\d)(?:(\\d{4})-(\\d{2})-(\\d{2})|([01]?\\d|2[0-3]) *(?:h *|:)([0-5]\\d)(?!\\d)"
        +"|(1er)\\b|(?:([$€]) *)?(\\d{1,3}(?: \\d{3})+(?!\\d)|\\d+)(?:[,.](\\d+))?(?: *([$€%]|km\\b|kg\\b|CAD\\b|USD\\b))?)");

    private static String digits(String s) {
        StringBuilder b=new StringBuilder();
        for (char c:s.toCharArray()) {
            if (b.length()>0) b.append(' ');
            b.append(SMALL[c-'0']);
        }
        return b.toString();
    }
    private static String read(String n) {
        return n.length()>12 || (n.length()>1 && n.startsWith("0")) ? digits(n) : words(Long.parseLong(n),true);
    }
    private static String words(long n,boolean terminal) {
        if (n<17) return SMALL[(int)n];
        if (n<20) return "dix-"+SMALL[(int)n-10];
        if (n<100) {
            int t=(int)n/10;
            if (t==7 || t==9) t--;
            int rest=(int)n-t*10;
            String base=t==8 ? "quatre-vingt" : TENS[t];
            if (rest==0) return base+(t==8 && terminal?"s":"");
            return base+(t!=8 && (rest==1 || rest==11)?" et ":"-")+words(rest,true);
        }
        long factor=n>=1000000000?1000000000:n>=1000000?1000000:n>=1000?1000:100;
        long q=n/factor, r=n%factor;
        String unit=factor==100?"cent":factor==1000?"mille":factor==1000000?"million":"milliard";
        String base=(q==1 && factor<=1000?"":words(q,factor!=1000)+" ")+unit;
        if (q>1 && (factor>1000 || factor==100 && terminal && r==0)) base+="s";
        return base+(r==0?"":" "+words(r,terminal));
    }
    private static String say(Matcher m) {
        if (m.group(1)!=null) {
            try {
                LocalDate d=LocalDate.parse(m.group());
                return (d.getDayOfMonth()==1?"premier":words(d.getDayOfMonth(),true))+" "+
                    MONTHS[d.getMonthValue()]+" "+read(m.group(1));
            } catch (DateTimeException bad) {
                return read(m.group(1))+" "+read(m.group(2))+" "+read(m.group(3));
            }
        }
        if (m.group(4)!=null) {
            int hour=Integer.parseInt(m.group(4)), min=Integer.parseInt(m.group(5));
            return (hour==1?"une heure":words(hour,true)+" heures")+(min==0?"":" "+words(min,true));
        }
        if (m.group(6)!=null) return "premier";
        String n=m.group(8).replace(" ",""), frac=m.group(9), unit=m.group(10);
        if (unit==null) unit=m.group(7);
        String value=read(n);
        boolean plural=!n.equals("1")&&!n.equals("0");
        boolean cash=unit!=null && !unit.equals("%") && !unit.equals("km") && !unit.equals("kg");
        if (frac!=null && (!cash || frac.length()>2)) value+=" virgule "+read(frac);
        if (unit==null) return value;
        if (unit.equals("%")) return value+" pour cent";
        if (!cash) return value+(unit.equals("km")?" kilomètre":" kilogramme")+(plural?"s":"");
        boolean euro=unit.equals("€");
        String sep=n.endsWith("000000") && plural && frac==null ? " de ":" ";
        value+=sep+(euro?"euro":"dollar")+(plural?"s":"");
        if (unit.equals("CAD")||unit.equals("USD"))
            value+=(unit.equals("CAD")?" canadien":" américain")+(plural?"s":"");
        if (frac!=null && frac.length()<=2) {
            int cents=Integer.parseInt(frac)*(frac.length()==1?10:1);
            if (cents!=0) value+=" et "+words(cents,true)+(euro?" centime":" cent")+(cents>1?"s":"");
        }
        return value;
    }
    static String expand(String text) {
        text=text.replace(' ',' ').replace(' ',' ');
        text=ordinals(FIRST_DAY.matcher(text).replaceAll("premier "));
        text=text.replaceAll("(?<![\\p{L}0-9])([01]?[0-9]|2[0-3]) *h\\b(?! *[0-9])","$1h00");
        Matcher m=VALUE.matcher(text);
        StringBuffer out=new StringBuffer();
        while (m.find()) {
            String value=say(m);
            if (m.start()>0 && Character.isLetterOrDigit(text.charAt(m.start()-1))) value=" "+value;
            if (m.end()<text.length() && Character.isLetter(text.charAt(m.end()))) value+=" ";
            m.appendReplacement(out,Matcher.quoteReplacement(value));
        }
        return m.appendTail(out).toString().trim();
    }
}
