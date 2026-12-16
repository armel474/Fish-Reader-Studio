package app.fishreadv2;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.List;

/** Run the Android phrasing and waveform code against the Linux voice samples. */
public class VoicePreview {
    public static void main(String[] args) throws Exception {
        String voice = args[0];
        if (args.length == 1) {
            List<String> sentences = SpeechText.split("Ce matin, après la pluie, nous sommes sortis marcher. Le parc, encore humide, sentait bon. Tu viens avec nous ?");
            for (int i=0; i<sentences.size(); i++) {
                String s = sentences.get(i);
                boolean last = i == sentences.size()-1;
                List<String> parts = PreviousProsody.clauses(s);
                for (int k=0;k<parts.size();k++) {
                    String part = parts.get(k);
                    System.out.println("old|" + PreviousProsody.rate(part,1) + "|" +
                            (last && k == parts.size()-1 ? 0 : PreviousProsody.pauseMs(part,false,1)) + "|" + part);
                }
                System.out.println("new|" + FrenchProsody.rate(voice,s,1) + "|" +
                        (last ? 0 : FrenchProsody.pauseMs(s,false,1)) + "|" + s);
            }
            return;
        }
        byte[] data = System.in.readAllBytes();
        float[] samples = new float[data.length / 4];
        ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer().get(samples);
        int hz = Integer.parseInt(args[2]), pause = Integer.parseInt(args[4]);
        float[] result = args[1].equals("old") ? PreviousProsody.shape(samples,hz,args[3],pause)
                : FrenchProsody.render(voice,samples,hz,args[3],pause);
        ByteBuffer output = ByteBuffer.allocate(result.length*4).order(ByteOrder.LITTLE_ENDIAN);
        output.asFloatBuffer().put(result);
        System.out.write(output.array());
        System.out.flush();
    }
}
