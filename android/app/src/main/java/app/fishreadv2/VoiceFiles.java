package app.fishreadv2;

import java.io.*;
import java.net.URL;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import javax.net.ssl.HttpsURLConnection;
import org.apache.commons.compress.archivers.tar.TarArchiveEntry;
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream;
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorInputStream;

/** No document data, credentials or user-provided URLs enter this downloader. */
final class VoiceFiles {
    static final String HF="https://huggingface.co/kyutai/pocket-tts-without-voice-cloning/resolve/0fc18535ef60b43603130f82832a2b6dbbe6b04b/languages/french/";
    static final String BASE="sherpa-onnx-supertonic-3-tts-int8-2026-05-11";
    static final String GITHUB="https://github.com/k2-fsa/sherpa-onnx/releases/download/tts-models/"+BASE+".tar.bz2";
    static final class Part {
        final String name, hash;
        final long size;
        Part(String name,long size,String hash){ this.name=name; this.size=size; this.hash=hash; }
        boolean present(File dir) {
            File f=new File(dir,name);
            return f.isFile() && f.length()==size;
        }
        boolean valid(File file) throws IOException {
            if (file.length()!=size) return false;
            MessageDigest md;
            try { md=MessageDigest.getInstance("SHA-256"); }
            catch(NoSuchAlgorithmException e){ throw new AssertionError(e); }
            try(InputStream in=new FileInputStream(file)){
                byte[] buf=new byte[131072];
                int n;
                while((n=in.read(buf))!=-1) md.update(buf,0,n);
            }
            StringBuilder hex=new StringBuilder();
            for(byte b:md.digest()) hex.append(Integer.toHexString(256+(b&255)).substring(1));
            return hash.contentEquals(hex);
        }
    }
    static final Part ARCHIVE=new Part("super.tar.bz2",128774318,"82fa96f91c4ef8abaae3a14a3f4153facf88bed821d1f7331cec2700f432c427");
    static final Part[] SUPER={
        new Part("duration_predictor.int8.onnx",3700147,"c3eb91414d5ff8a7a239b7fe9e34e7e2bf8a8140d8375ffb14718b1c639325db"),
        new Part("text_encoder.int8.onnx",36416150,"c7befd5ea8c3119769e8a6c1486c4edc6a3bc8365c67621c881bbb774b9902ff"),
        new Part("tts.json",8253,"42078d3aef1cd43ab43021f3c54f47d2d75ceb4e75f627f118890128b06a0d09"),
        new Part("unicode_indexer.bin",262144,"8402ca48e5189a8950138580b0fff64db6f072f24ac07cd54ba8b2fbb9883b30"),
        new Part("vector_estimator.int8.onnx",78400833,"20cd86fa5c6effedfda0e7cffe5b0569ca401c440a0c3a1d72bf39286c0db3fd"),
        new Part("vocoder.int8.onnx",25991073,"e923d60f53f95eb1ce235f1dc33ec56d9c057823c96fa6f8acf98f32b0da6152"),
        new Part("voice.bin",517168,"67d5209b0ee8ce6c74105ffbe12fe6a7628aea3b4ba2fcb308a4a67938a93ce8"),
    };
    static final Part[] POCKET={
        new Part("estelle.safetensors",7571256,"d9efd55657f74ba9483caec23f9fd1d155e121b058feef86af3760d54ea8aa15"),
        new Part("model.safetensors",219029196,"56366cfed6c25bfcd3bf4c61e66e06efaf52e78a5d06e1dcade1c588495bc699"),
        new Part("paul.safetensors",6833976,"85d2f623d5de93dbc33b56f7cbdb90bfaf100c1a7a0958848326223bc7cda5ed"),
        new Part("tokenizer.json",246403,"6211acffe9cb95172f71f0051f18e26ea305b2b32ea00b331ee976551c70887f"),
    };
    interface Progress { void update(String phase,int percent) throws IOException; }

    static boolean ready(File dir,boolean pocket){
        for(Part p:pocket?POCKET:SUPER) if(!p.present(dir)) return false;
        return true;
    }

    static void ensure(File dir,boolean pocket,Progress progress) throws IOException {
        if(!dir.isDirectory() && !dir.mkdirs() && !dir.isDirectory()) throw new IOException("Stockage inaccessible");
        Part[] parts=pocket?POCKET:SUPER;
        long total=0;
        for(Part p:parts) total+=p.size;
        long done=0;
        for(Part p:parts){
            if(p.valid(new File(dir,p.name))) done+=p.size;
        }
        if(done==total) return;
        if(dir.getUsableSpace()<total-done+20000000L+(pocket?0:ARCHIVE.size))
            throw new IOException("Espace insuffisant. Libère 350 Mo puis réessaie.");
        if(pocket){
            for(Part p:parts){
                if(p.valid(new File(dir,p.name))) continue;
                String path=(p.name.startsWith("estelle")||p.name.startsWith("paul")?"embeddings/":"")+p.name;
                fetch(dir,p,HF+path,progress,done,total);
                done+=p.size;
            }
        } else {
            File archive=new File(dir,ARCHIVE.name);
            if(!ARCHIVE.valid(archive)) fetch(dir,ARCHIVE,GITHUB,progress,0,ARCHIVE.size);
            progress.update("Installation",0);
            extract(dir,archive,progress,total);
            Files.deleteIfExists(archive.toPath());
        }
        if(!ready(dir,pocket)) throw new IOException("Installation incomplète");
    }

    static void extract(File dir,File archive,Progress progress,long total) throws IOException {
        try(TarArchiveInputStream tar=new TarArchiveInputStream(new BZip2CompressorInputStream(
                 new BufferedInputStream(new FileInputStream(archive),131072)))){
            long count=0;
            TarArchiveEntry e;
            while((e=tar.getNextEntry())!=null){
                if(!e.isFile() || e.isLink() || e.isSymbolicLink()) continue;
                for(Part p:SUPER){
                    if(!e.getName().equals(BASE+"/"+p.name)) continue;
                    if(e.getSize()!=p.size) throw new IOException("Archive incorrecte");
                    write(dir,p,tar,0,count,total,progress,"Installation");
                    count+=p.size;
                }
            }
            if(count!=total) throw new IOException("Archive incomplète");
        }
    }

    private static HttpsURLConnection connect(String source,long offset) throws IOException {
        URL url=new URL(source);
        for(int i=0;i<8;i++){
            if(!"https".equals(url.getProtocol())) throw new IOException("Connexion non sécurisée");
            HttpsURLConnection c=(HttpsURLConnection)url.openConnection();
            c.setInstanceFollowRedirects(false);
            c.setConnectTimeout(20000);
            c.setReadTimeout(45000);
            c.setRequestProperty("Accept-Encoding","identity");
            c.setRequestProperty("User-Agent","FishReader/1.13 Android");
            if(offset>0)c.setRequestProperty("Range","bytes="+offset+"-");
            int status=c.getResponseCode();
            if(status==200 || status==206) return c;
            String target=c.getHeaderField("Location");
            c.disconnect();
            if(status<300 || status>=400 || target==null) throw new IOException("Serveur indisponible ("+status+")");
            url=new URL(url,target);
        }
        throw new IOException("Trop de redirections");
    }

    private static void fetch(File dir,Part p,String url,Progress progress,long done,long total) throws IOException {
        File tmp=new File(dir,p.name+".part");
        long offset=tmp.length();
        if(offset>=p.size) offset=0;
        progress.update("Téléchargement",(int)((done+offset)*100/total));
        HttpsURLConnection c=connect(url,offset);
        try(InputStream in=c.getInputStream()){
            if(c.getResponseCode()==200) offset=0;
            else {
                String range=c.getHeaderField("Content-Range");
                if(range==null || !range.startsWith("bytes "+offset+"-"))
                    throw new IOException("Reprise indisponible");
            }
            write(dir,p,in,offset,done,total,progress,"Téléchargement");
        } finally { c.disconnect(); }
    }

    static void write(File dir,Part p,InputStream in,long offset,long done,long total,Progress progress,String phase) throws IOException {
        File temp=new File(dir,p.name+".part");
        long bytes=offset;
        try(OutputStream out=new FileOutputStream(temp,offset>0)){
            byte[] buf=new byte[131072];
            int n;
            while((n=in.read(buf))!=-1){
                bytes+=n;
                if(bytes>p.size) throw new IOException("Taille inattendue");
                out.write(buf,0,n);
                progress.update(phase,(int)((done+bytes)*100/total));
            }
        }
        if(bytes!=p.size) throw new IOException("Téléchargement interrompu");
        if(!p.valid(temp)){
            Files.deleteIfExists(temp.toPath());
            throw new IOException("Fichier invalide. Réessaie.");
        }
        Files.move(temp.toPath(),new File(dir,p.name).toPath(),StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);
    }
}
