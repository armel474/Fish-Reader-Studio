package app.fishreadv2;

import android.content.Context;
import java.io.File;
import java.io.IOException;
import java.util.concurrent.Executors;
import java.util.concurrent.ExecutorService;

/** One explicit download at a time, independent of Activity recreation. */
final class VoicePacks {
    private static final ExecutorService IO=Executors.newSingleThreadExecutor();
    private static volatile int running=-1;
    private static volatile boolean cancel;
    private static volatile String progress;
    private static final String[] errors=new String[2];

    static File dir(Context c){ return new File(c.getNoBackupFilesDir(),"voices-113"); }
    static boolean ready(Context c,boolean pocket){return VoiceFiles.ready(dir(c),pocket);}
    static boolean busy(){return running!=-1;}
    static boolean active(boolean pocket){return running==(pocket?1:0);}
    static String status(boolean pocket){return active(pocket)?progress:errors[pocket?1:0];}
    static void cancel(){cancel=true; progress="Pause en cours…";}

    static void start(Context c,boolean pocket) {
        if(busy()) return;
        File root=dir(c);
        int id=pocket?1:0;
        cancel=false;
        progress="Vérification…";
        errors[id]=null;
        running=id;
        IO.execute(()->{
            try {
                VoiceFiles.ensure(root,pocket,(phase,percent)->{
                    if(cancel)throw new IOException("En pause");
                    progress=phase+" · "+percent+" %";
                });
            } catch(IOException|RuntimeException ex) {
                errors[id]=cancel?"En pause":ex.getMessage()!=null && !ex.getMessage().contains("/")
                        && ex.getMessage().length()<75 ? ex.getMessage() : "Vérifie la connexion et l’espace libre.";
            } finally { running=-1; }
        });
    }
}
