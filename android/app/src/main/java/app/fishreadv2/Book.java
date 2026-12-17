package app.fishreadv2;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.*;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import org.xml.sax.*;
import org.xml.sax.helpers.DefaultHandler;
import javax.xml.parsers.SAXParserFactory;

/** Stored as UTF-8 text, not an Intent payload. Sentence indexes refer to the original text. */
final class Book {
    static final int MAX_CHARS=2_000_000;
    static final String DOCX="application/vnd.openxmlformats-officedocument.wordprocessingml.document";
    static final String[] TYPES={"application/pdf",DOCX,"text/plain"};
    final String title;
    final List<String> lines=new ArrayList<>();
    final List<Integer> paragraphs=new ArrayList<>();
    File file;

    Book(String name, String content) throws IOException {
        title=name.replaceAll("[\\p{Cntrl}]+"," ").trim();
        if(content.length()>MAX_CHARS) throw new IOException("Document trop long");
        int para=0;
        for(String p:SpeechText.paragraphs(content)){
            if(Thread.currentThread().isInterrupted()) throw new InterruptedIOException();
            for(String s:SpeechText.split(p)){
                String clean=SpokenText.clean(s);
                if(!clean.isEmpty()){
                    lines.add(clean);
                    paragraphs.add(para);
                    if(lines.size()>50000) throw new IOException("Trop de phrases");
                }
            }
            para++;
        }
        if(lines.isEmpty()) throw new IOException("Aucun texte");
    }

    static String plain(InputStream in) throws IOException {
        StringBuilder out=new StringBuilder();
        Reader reader=new InputStreamReader(in,StandardCharsets.UTF_8);
        char[] buf=new char[8192];
        int n;
        while((n=reader.read(buf))!=-1){
            if(out.length()+n>MAX_CHARS) throw new IOException("Document trop long");
            out.append(buf,0,n);
        }
        if(out.indexOf("\0")>=0) throw new IOException("Fichier binaire");
        return out.toString().replace("\uFEFF","");
    }

    static String word(File f) throws Exception {
        try(ZipFile zip=new ZipFile(f)){
            ZipEntry xml=zip.getEntry("word/document.xml");
            if(xml==null || xml.getSize()<0 || xml.getSize()>32L*1024*1024)
                throw new IOException("Document Word invalide");
            SAXParserFactory factory=SAXParserFactory.newInstance();
            factory.setNamespaceAware(true);
            XMLReader parser=factory.newSAXParser().getXMLReader();
            parser.setEntityResolver((pub,sys)->{throw new SAXException("Entité externe");});
            StringBuilder body=new StringBuilder();
            parser.setContentHandler(new DefaultHandler(){
                boolean text;
                int cells;
                public void startElement(String uri,String tag,String q,Attributes attrs) {
                    if("t".equals(tag)) text=true;
                    if("tc".equals(tag)) cells++;
                    if("tab".equals(tag) || "br".equals(tag)) body.append(' ');
                }
                public void characters(char[] ch,int start,int count) throws SAXException{
                    if(text) body.append(ch,start,count);
                    if(body.length()>MAX_CHARS) throw new SAXException("Document trop long");
                }
                public void endElement(String uri,String tag,String q){
                    if("t".equals(tag)) text=false;
                    if("p".equals(tag)) body.append(cells==0?"\n\n":" ");
                    if("tc".equals(tag)){ cells--; body.append("· "); }
                    if("tr".equals(tag)) body.append("\n\n");
                }
            });
            // WordprocessingML is UTF-8. Reject DTDs before invoking Android's XML parser.
            try(InputStream in=zip.getInputStream(xml)){
                ByteArrayOutputStream data=new ByteArrayOutputStream();
                byte[] buf=new byte[16384];
                int n;
                while((n=in.read(buf))!=-1){
                    if(data.size()+n>32*1024*1024) throw new IOException("XML trop long");
                    data.write(buf,0,n);
                }
                String raw=data.toString("UTF-8");
                if(raw.contains("<!DOCTYPE") || raw.indexOf(0)>=0) throw new IOException("Format XML interdit");
                parser.parse(new InputSource(new StringReader(raw)));
            }
            return body.toString().replaceAll(" *· *\n","\n").replaceAll(" *· *",", ");
        }
    }

    static Book save(File root,String title,String body) throws IOException {
        if(title.trim().isEmpty()) title="Document";
        Book book=new Book(title.substring(0,Math.min(180,title.length())),body);
        if(!root.isDirectory() && !root.mkdirs()) throw new IOException("Stockage inaccessible");
        File tmp=File.createTempFile("import-",".tmp",root);
        try{
            try(BufferedWriter out=Files.newBufferedWriter(tmp.toPath(),StandardCharsets.UTF_8)){
                out.write(book.title);
                out.newLine();
                out.write(body);
            }
            if(Thread.currentThread().isInterrupted()) throw new InterruptedIOException();
            book.file=new File(root,UUID.randomUUID()+".txt");
            if(!tmp.renameTo(book.file)) throw new IOException("Enregistrement impossible");
            return book;
        } finally { Files.deleteIfExists(tmp.toPath()); }
    }

    static String title(File file) throws IOException {
        try(BufferedReader r=Files.newBufferedReader(file.toPath(),StandardCharsets.UTF_8)){
            String first=r.readLine();
            if(first==null) throw new IOException();
            return first;
        }
    }

    static Book load(File root,String name) throws IOException {
        if(!name.matches("[0-9a-f-]{36}\\.txt")) throw new IOException();
        File f=new File(root,name);
        try(BufferedReader r=Files.newBufferedReader(f.toPath(),StandardCharsets.UTF_8)){
            String title=r.readLine();
            if(title==null) throw new IOException();
            StringBuilder body=new StringBuilder();
            char[] buffer=new char[8192];
            int n;
            while((n=r.read(buffer))!=-1) body.append(buffer,0,n);
            Book book=new Book(title,body.toString());
            book.file=f;
            return book;
        }
    }
}
