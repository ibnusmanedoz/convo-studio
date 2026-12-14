import com.kashmoni.convo.EdgeTts;
import java.nio.file.*;

public class JvmSynth {
    public static void main(String[] a) throws Exception {
        EdgeTts.DEBUG = true;
        String text = a.length > 0 ? a[0] : "Baby, I just left the office. I'm on my way home.";
        String voice = a.length > 1 ? a[1] : "en-US-RogerNeural";
        String rate = a.length > 2 ? a[2] : "-2%";
        String out = a.length > 3 ? a[3] : "build/test-line.wav";
        byte[] wav = EdgeTts.synthesize(text, voice, rate, "+0Hz", EdgeTts.FORMAT_WAV, 30);
        Files.write(Paths.get(out), wav);
        System.out.println("wrote " + out + " " + wav.length + " bytes, magic="
                + new String(wav, 0, 4, "US-ASCII"));
        if (a.length > 4) {
            byte[] mp3 = EdgeTts.synthesize(text, voice, rate, "+0Hz", EdgeTts.FORMAT_MP3, 30);
            Files.write(Paths.get(a[4]), mp3);
            System.out.println("wrote " + a[4] + " " + mp3.length + " bytes");
        }
    }
}
