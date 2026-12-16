package app.fishreadv2;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.List;

/** Run the Android phrasing and waveform code against the Linux voice samples. */
public class VoicePreview {
    public static void main(String[] args) throws Exception {
        if (args.length == 0) {
            List<String> sentences = SpeechText.split("Au bord du fleuve, le vent se lève. Tu entends les vagues ? Écoute… Le calme revient.");
            for (int i=0; i<sentences.size(); i++) {
                String s = sentences.get(i);
                System.out.println("old|1|0|" + s);
                List<String> parts = FrenchProsody.clauses(s);
                for (int k=0;k<parts.size();k++) {
                    String part = parts.get(k);
                    boolean last = i == sentences.size()-1 && k == parts.size()-1;
                    System.out.println("new|" + FrenchProsody.rate(part,1) + "|" +
                            (last ? 0 : FrenchProsody.pauseMs(part,false,1)) + "|" + part);
                }
            }
            return;
        }
        byte[] data = System.in.readAllBytes();
        float[] samples = new float[data.length / 4];
        ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer().get(samples);
        float[] result = FrenchProsody.shape(samples,Integer.parseInt(args[0]),args[1],Integer.parseInt(args[2]));
        ByteBuffer output = ByteBuffer.allocate(result.length*4).order(ByteOrder.LITTLE_ENDIAN);
        output.asFloatBuffer().put(result);
        System.out.write(output.array());
        System.out.flush();
    }
}
