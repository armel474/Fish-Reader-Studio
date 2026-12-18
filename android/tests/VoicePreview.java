package app.fishreadv2;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.List;

/** Run the Android phrasing and waveform code against the Linux voice samples. */
public class VoicePreview {
    public static void main(String[] args) throws Exception {
        String voice = args[0];
        if (args.length == 1) {
            List<String> sentences = SpeechText.split("Le meilleur choix si vous savez exactement ce que vous voulez et que vous écrivez vos textes vous-même. Le prix est souvent le plus bas. Chez DigiHunt, une PME paie 4 500 $ ou 9 500 $ avant taxes. Qu’est-ce que ChatGPT ?");
            for (float speed : new float[]{1f,1.25f}) {
                for (int i=0; i<sentences.size(); i++) {
                    String s = FrenchPronunciation.speak(sentences.get(i),voice.equals("siwis"));
                    System.out.println((speed==1f?"1x":"125x")+"|" + FrenchProsody.rate(voice,s,speed) + "|" +
                            (i==sentences.size()-1 ? 0 : FrenchProsody.pauseMs(s,false,speed)) + "|" + s);
                }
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
