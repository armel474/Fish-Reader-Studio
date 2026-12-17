package app.fishreadv2;
import java.io.*;
import java.nio.file.*;
public class VoiceFilesTest {
    static void check(boolean result){ if(!result) throw new AssertionError(); }
    public static void main(String[] args) throws Exception {
        File dir=Files.createTempDirectory("voice-test").toFile();
        System.out.println(dir);
        VoiceFiles.Progress report=(phase,p)->{check(p>=0&&p<=100);};
        VoiceFiles.Part tiny=new VoiceFiles.Part("tiny",3,"ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad");
        File dest=new File(dir,"tiny");
        try {
            VoiceFiles.write(dir,tiny,new ByteArrayInputStream("abd".getBytes()),0,0,3,report,"test");
            throw new AssertionError();
        } catch(IOException ok){check(!dest.exists());}
        try {
            VoiceFiles.write(dir,tiny,new ByteArrayInputStream("a".getBytes()),0,0,3,report,"test");
            throw new AssertionError();
        } catch(IOException ok){check(!dest.exists());}
        VoiceFiles.write(dir,tiny,new ByteArrayInputStream("bc".getBytes()),1,0,3,report,"test");
        check(tiny.valid(dest));
        System.out.println("checksum + partial recovery OK");
        check(!VoiceFiles.ready(dir,true) && !VoiceFiles.ready(dir,false));
        if(args.length==2){
            Files.copy(Paths.get(args[0]),new File(dir,VoiceFiles.ARCHIVE.name).toPath());
            for(VoiceFiles.Part p:VoiceFiles.POCKET)
                Files.copy(Paths.get(args[1],p.name),new File(dir,p.name).toPath());
        }
        for(boolean pocket:new boolean[]{true,false}){
            VoiceFiles.ensure(dir,pocket,report);
            check(VoiceFiles.ready(dir,pocket));
            VoiceFiles.ensure(dir,pocket,(phase,p)->{throw new AssertionError("unexpected download");});
            System.out.println("verified offline "+(pocket?"Pocket":"Supertonic"));
        }
    }
}
