package app.fishreadv2;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.List;

/** Run the Android phrasing and waveform code against the Linux voice samples. */
public class VoicePreview {
    public static void main(String[] args) throws Exception {
        String voice = args[0];
        if (args.length == 1) {
            List<String> sentences = SpeechText.split("Qu’est-ce qu’une agence tout inclus ? Est-ce que ChatGPT peut recommander mon entreprise ? Une PME a besoin de quatre pièces qui travaillent ensemble. Le SEO local et les assistants IA.");
            for (int i=0; i<sentences.size(); i++) {
                String original = sentences.get(i);
                String s = FrenchPronunciation.speak(original,voice.equals("siwis"));
                boolean last = i == sentences.size()-1;
                System.out.println("before|" + FrenchProsody.rate(voice,original,1) + "|" +
                        (last ? 0 : FrenchProsody.pauseMs(original,false,1)) + "|" + original);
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
