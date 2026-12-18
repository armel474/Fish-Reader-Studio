package app.fishreadv2;

import android.content.Context;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.graphics.pdf.PdfRenderer;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.provider.OpenableColumns;
import com.google.android.gms.tasks.Tasks;
import com.google.mlkit.vision.common.InputImage;
import com.google.mlkit.vision.text.*;
import com.google.mlkit.vision.text.latin.TextRecognizerOptions;
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader;
import com.tom_roush.pdfbox.pdmodel.PDDocument;
import com.tom_roush.pdfbox.io.MemoryUsageSetting;
import com.tom_roush.pdfbox.text.PDFTextStripper;
import java.io.*;
import java.util.Locale;
import java.nio.file.Files;
import java.util.function.Consumer;

final class ImportBook {
    static File root(Context c){return new File(c.getNoBackupFilesDir(),"library");}

    static Book read(Context c,Uri uri,Consumer<String> progress) throws Exception {
        if(!"content".equals(uri.getScheme())) throw new IOException("URI");
        String title="Document";
        try(Cursor cur=c.getContentResolver().query(uri,new String[]{OpenableColumns.DISPLAY_NAME},null,null,null)){
            if(cur!=null && cur.moveToFirst() && !cur.isNull(0)) title=cur.getString(0);
        }
        String mime=c.getContentResolver().getType(uri);
        String suffix=title.toLowerCase(Locale.ROOT);
        File file=File.createTempFile("source-",".bin",c.getCacheDir());
        try {
            try(InputStream in=c.getContentResolver().openInputStream(uri);
                    OutputStream out=new FileOutputStream(file)){
                if(in==null) throw new IOException();
                int count=0,n;
                byte[] buf=new byte[65536];
                while((n=in.read(buf))!=-1){
                    if(Thread.currentThread().isInterrupted()) throw new InterruptedIOException();
                    if((count+=n)>100*1024*1024) throw new IOException("Taille maximale de 100 Mo");
                    out.write(buf,0,n);
                }
            }
            String text;
            if("application/pdf".equals(mime) || suffix.endsWith(".pdf")) text=pdf(c,file,progress);
            else if(Book.DOCX.equals(mime) || suffix.endsWith(".docx")) text=Book.word(file);
            else if("text/plain".equals(mime) || suffix.endsWith(".txt")){
                try(InputStream in=new FileInputStream(file)){ text=Book.plain(in); }
            } else throw new IOException("Format");
            return Book.save(root(c),title,text);
        }finally {Files.deleteIfExists(file.toPath());}
    }

    private static String pdf(Context c,File file,Consumer<String> progress) throws Exception {
        PDFBoxResourceLoader.init(c.getApplicationContext());
        StringBuilder result=new StringBuilder();
        try(PDDocument doc=PDDocument.load(file,MemoryUsageSetting.setupMixed(12*1024*1024L).setTempDir(c.getCacheDir()))){
            if(doc.isEncrypted() || !doc.getCurrentAccessPermission().canExtractContent()) throw new IOException("PDF protégé");
            int count=doc.getNumberOfPages();
            if(count>1000) throw new IOException("PDF trop long");
            PDFTextStripper stripper=new PDFTextStripper();
            stripper.setSortByPosition(true);
            PdfRenderer renderer=null;
            TextRecognizer ocr=null;
            try {
                for(int i=0;i<count;i++){
                    if(Thread.currentThread().isInterrupted()) throw new InterruptedIOException();
                    progress.accept("Page "+(i+1)+" sur "+count);
                    stripper.setStartPage(i+1);
                    stripper.setEndPage(i+1);
                    String page=stripper.getText(doc).trim();
                    if(page.replaceAll("[^\\p{L}]","").length()<8){
                        if(renderer==null){
                            renderer=new PdfRenderer(ParcelFileDescriptor.open(file,ParcelFileDescriptor.MODE_READ_ONLY));
                            ocr=TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS);
                        }
                        String visual=recognize(renderer,i,ocr);
                        if(visual.length()>page.length()) page=visual;
                    }
                    result.append(page.replaceAll("(?m)^[ \t]*\\d+[ \t]*/[ \t]*"+count+"[ \t]*$","")).append("\n\n");
                    if(result.length()>Book.MAX_CHARS) throw new IOException("Document trop long");
                }
            } finally {
                if(ocr!=null) ocr.close();
                if(renderer!=null) renderer.close();
            }
        }
        return result.toString();
    }

    private static String recognize(PdfRenderer renderer,int index,TextRecognizer ocr)throws Exception {
        try(PdfRenderer.Page page=renderer.openPage(index)){
            float scale=2100f/Math.max(page.getHeight(),page.getWidth());
            Bitmap image=Bitmap.createBitmap(Math.max(1,Math.round(page.getWidth()*scale)),
                    Math.max(1,Math.round(page.getHeight()*scale)), Bitmap.Config.ARGB_8888);
            try{
                image.eraseColor(android.graphics.Color.WHITE);
                page.render(image,null,null,PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY);
                return Tasks.await(ocr.process(InputImage.fromBitmap(image,0))).getText();
            }finally{image.recycle();}
        }
    }
}
