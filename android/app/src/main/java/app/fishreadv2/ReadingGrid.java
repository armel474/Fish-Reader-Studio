package app.fishreadv2;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/** Recognize repeated aligned short cells, including an optional empty corner. */
final class ReadingGrid {
    static final class Row {
        int top, bottom, left, right, headerTop;
        String text;
        final List<SentenceMap.Box> cells=new ArrayList<>();
        void add(SentenceMap.Box box) {
            if (cells.isEmpty()) { top=box.top; bottom=box.bottom; left=box.left; right=box.right; }
            top=Math.min(top,box.top); bottom=Math.max(bottom,box.bottom);
            left=Math.min(left,box.left); right=Math.max(right,box.right);
            cells.add(box);
        }
        boolean matches(Row other, int offset, int tolerance) {
            if (cells.size()!=other.cells.size()+offset || top-other.bottom > tolerance*3) return false;
            for (int i=0;i<other.cells.size();i++)
                if (Math.abs(cells.get(i+offset).left-other.cells.get(i).left)>tolerance) return false;
            return true;
        }
    }
    static List<Row> detect(List<SentenceMap.Box> lines, float density) {
        int tolerance=Math.max(5,Math.round(14*density));
        List<Row> bands=new ArrayList<>(), result=new ArrayList<>();
        lines.sort(Comparator.comparingInt(b->b.top));
        for (SentenceMap.Box b:lines) {
            Row r=bands.isEmpty()?null:bands.get(bands.size()-1);
            if (r==null || b.top>=r.bottom-(b.bottom-b.top)/3) { r=new Row(); bands.add(r); }
            r.add(b);
        }
        for (Row r:bands) r.cells.sort(Comparator.comparingInt(b->b.left));
        for (int i=0;i+2<bands.size();i++) {
            Row header=bands.get(i), first=bands.get(i+1);
            int n=first.cells.size(), offset=n-header.cells.size();
            if (n<2 || n>8 || (n==2 && offset!=0) || offset<0 || offset>1 || !first.matches(header,offset,tolerance)
                    || !bands.get(i+2).matches(first,0,tolerance)) continue;
            int end=i+1;
            while (end+1<bands.size() && bands.get(end+1).matches(bands.get(end),0,tolerance)) end++;
            boolean valid=true;
            for (int k=i;k<=end;k++) for (SentenceMap.Box b:bands.get(k).cells)
                if (b.text.length()>44 || b.text.isEmpty()) valid=false;
            // Two-column prose and forms must not be mistaken for a table.
            if(n==2) for(int k=i;k<=end;k++){
                Row row=bands.get(k);
                SentenceMap.Box left=row.cells.get(0),right=row.cells.get(1);
                if(left.right+tolerance/2>right.left || right.text.length()>30
                        || left.text.endsWith(".") || right.text.endsWith(".")) valid=false;
            }
            if (!valid) continue;
            for (int k=i+1;k<=end;k++) {
                Row row=bands.get(k);
                StringBuilder s=new StringBuilder(row.cells.get(0).text);
                for (int c=1;c<n;c++) s.append(c==1?" : ":" ; ").append(header.cells.get(c-offset).text)
                        .append(", ").append(row.cells.get(c).text);
                row.text=s.toString();
                row.headerTop=k==i+1?header.top:row.top;
                result.add(row);
            }
            i=end;
        }
        return result;
    }
}
