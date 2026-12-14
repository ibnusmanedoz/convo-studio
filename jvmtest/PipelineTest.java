import com.kashmoni.convo.ConvoEngine;
import com.kashmoni.convo.WavWriter;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;

/** Full pipeline on the desktop JVM (Edge synth + ffmpeg MP3 decode + Java mastering). */
public class PipelineTest {
    public static void main(String[] a) throws Exception {
        String scriptPath = a.length > 0 ? a[0] : "scripts/lovers-call.txt";
        File out = new File(a.length > 1 ? a[1] : "build/jvm-out");
        String script = new String(Files.readAllBytes(Paths.get(scriptPath)), StandardCharsets.UTF_8);
        ConvoEngine.Options opt = new ConvoEngine.Options();
        opt.cacheDir = new File("build/cache");
        opt.voiceA = a.length > 2 ? a[2] : null;
        opt.voiceB = a.length > 3 ? a[3] : null;
        opt.gap = a.length > 4 ? a[4] : null;
        if (opt.voiceA != null) { opt.gap = opt.gap == null ? null : opt.gap; }
        long t0 = System.currentTimeMillis();
        ConvoEngine.Result r = ConvoEngine.generate(script, opt, new FfmpegDecoder(), m -> { });
        out.mkdirs();
        WavWriter.writeMono(new File(out, "mix.wav"), r.mix, ConvoEngine.SR);
        WavWriter.writeMono(new File(out, "stem_A.wav"), r.stemA, ConvoEngine.SR);
        WavWriter.writeMono(new File(out, "stem_B.wav"), r.stemB, ConvoEngine.SR);
        WavWriter.writeStereo(new File(out, "stereo.wav"), r.stemA, r.stemB, ConvoEngine.SR);
        WavWriter.writeBytes(new File(out, "transcript.txt"), r.transcript.getBytes(StandardCharsets.UTF_8));
        System.out.println(r.report);
        System.out.println("samples=" + r.mix.length + " took " + (System.currentTimeMillis() - t0) + " ms");
        // sanity: peak and rms of the mix, and the other stem must be digitally silent in each cue
        double sum = 0; float pk = 0;
        for (float v : r.mix) { sum += (double) v * v; pk = Math.max(pk, Math.abs(v)); }
        System.out.printf("mix rms=%.4f peak=%.4f%n", Math.sqrt(sum / r.mix.length), pk);
        double worst = -999;
        for (int i = 0; i < r.cues.size(); i++) {
            ConvoEngine.Cue c = r.cues.get(i);
            float[] other = "A".equals(c.spk) ? r.stemB : r.stemA;
            int s = Math.round(c.start * ConvoEngine.SR);
            int e = Math.min(other.length, s + Math.round(c.dur * ConvoEngine.SR));
            double leak = 0; int n = Math.max(0, e - s);
            for (int k = s; k < e; k++) leak += (double) other[k] * other[k];
            leak = n > 0 ? 20 * Math.log10(Math.max(1e-9, Math.sqrt(leak / n) / 0.075)) : -999;
            if (leak > worst) worst = leak;
        }
        System.out.printf("worst other-speaker leak %.1f dB (rel. target rms)%n", worst);
        for (ConvoEngine.Cue c : r.cues) System.out.printf("  %6.2f-%6.2f %s %.40s%n", c.start, c.end, c.spk, c.text);
    }
}
