import com.kashmoni.convo.ConvoEngine;
import com.kashmoni.convo.ConvoScript;
import com.kashmoni.convo.ScriptWriter;
import com.kashmoni.convo.WavWriter;

import java.io.File;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.List;

/**
 * Offline check of the streaming (long-script) renderer:
 * - output must be byte-for-byte what generate() produces for a short script (all 3 master modes);
 * - a script too long for the old in-memory path must render with a tiny heap (run with -Xmx48m);
 * - cancel stops before any output file is written.
 */
public class StreamTest {
    static int fails = 0;
    static final int SR = ConvoEngine.SR;

    static void ok(boolean c, String what) {
        System.out.println((c ? "PASS " : "FAIL ") + what);
        if (!c) fails++;
    }

    static int clipSamples = SR * 2 / 5;   // 0.4 s per line

    static ConvoEngine.Synth synth = (text, voice, rate, pitch) -> {
        ByteBuffer b = ByteBuffer.allocate(420);   // synthCached ignores tiny clips (<400 B)
        b.putInt(clipSamples);
        b.putInt((voice + "|" + rate + "|" + pitch + "|" + text).hashCode());
        return b.array();
    };

    static ConvoEngine.Decoder dec = mp3 -> {
        ByteBuffer b = ByteBuffer.wrap(mp3);
        int n = b.getInt(), h = b.getInt();
        float amp = 0.12f + (Math.abs(h) % 5) * 0.08f;
        double f = 170 + Math.abs(h) % 300;
        float[] pcm = new float[n];
        for (int i = 0; i < n; i++) pcm[i] = (float) (amp * Math.sin(2 * Math.PI * f * i / SR));
        return pcm;
    };

    static String script(int lines) {
        StringBuilder s = new StringBuilder("# title: Stream test\n# voiceA: en-US-AvaMultilingualNeural\n# voiceB: en-US-AndrewMultilingualNeural\n");
        for (int i = 0; i < lines; i++) {
            String who = (i % 2 == 0) ? "A" : "B";
            s.append(who).append(i % 5 == 3 ? " (pause=0.15)" : "").append(": line number ").append(i + 1).append(" spoken here.\n");
        }
        return s.toString();
    }

    static float[] readWav(File f, int[] outSr) throws IOException {
        try (RandomAccessFile r = new RandomAccessFile(f, "r")) {
            byte[] h = new byte[44];
            r.readFully(h);
            ByteBuffer hb = ByteBuffer.wrap(h).order(ByteOrder.LITTLE_ENDIAN);
            int dataLen = hb.getInt(40);
            outSr[0] = hb.getInt(24);
            byte[] d = new byte[dataLen];
            r.readFully(d);
            float[] x = new float[dataLen / 2];
            ByteBuffer db = ByteBuffer.wrap(d).order(ByteOrder.LITTLE_ENDIAN);
            for (int i = 0; i < x.length; i++) x[i] = db.getShort() / 32767f;
            return x;
        }
    }

    static boolean sameShorts(File f, float[] expect) throws IOException {
        int[] sr = new int[1];
        float[] got = readWav(f, sr);
        if (got.length != expect.length) {
            System.out.println("  length " + got.length + " vs " + expect.length);
            return false;
        }
        for (int i = 0; i < got.length; i++) {
            float v = expect[i];
            if (v > 1f) v = 1f; else if (v < -1f) v = -1f;
            int e = Math.round(v * 32767f);
            int g = Math.round(got[i] * 32767f);
            if (e != g) {
                System.out.println("  sample " + i + ": " + g + " vs " + e);
                return false;
            }
        }
        return true;
    }

    public static void main(String[] args) throws Exception {
        File tmp = new File(System.getProperty("java.io.tmpdir", "."), "convo-stream-test-" + System.nanoTime());
        tmp.mkdirs();
        String small = script(7);

        // 1. streaming output == in-memory output, sample for sample, all master modes
        for (String mode : new String[]{"warm", "phone", "none"}) {
            ConvoEngine.Options opt = new ConvoEngine.Options();
            opt.master = mode;
            opt.cacheDir = new File(tmp, "cache-" + mode);
            ConvoEngine.Result ref = ConvoEngine.generate(small, opt, dec, null, synth);
            File m = new File(tmp, mode + "-mix.wav"), a = new File(tmp, mode + "-a.wav"), b = new File(tmp, mode + "-b.wav");
            ConvoEngine.Result st = ConvoEngine.generateToFiles(small, opt, dec, null, synth, m, a, b);
            ok(st.streamed && st.mix == null, mode + ": streamed result has no big arrays");
            ok(Math.abs(st.total - ref.total) < 1e-4f, mode + ": same total duration");
            ok(sameShorts(m, ref.mix), mode + ": mix WAV identical to generate().mix");
            ok(sameShorts(a, ref.stemA), mode + ": stem A WAV identical");
            ok(sameShorts(b, ref.stemB), mode + ": stem B WAV identical");
            ok(st.report.equals(ref.report), mode + ": same report");
        }

        // 2. cancel: no output files appear
        ConvoEngine.Options co = new ConvoEngine.Options();
        co.cacheDir = new File(tmp, "cache-cancel");
        co.cancel = () -> true;
        File cm = new File(tmp, "c-mix.wav"), ca = new File(tmp, "c-a.wav"), cb = new File(tmp, "c-b.wav");
        boolean threw = false;
        try {
            ConvoEngine.generateToFiles(small, co, dec, null, synth, cm, ca, cb);
        } catch (ConvoEngine.Cancelled e) {
            threw = true;
        }
        ok(threw && !cm.exists() && !ca.exists(), "cancel -> Cancelled, no files");

        // 3. long script under a tiny heap: 0.4 s * 460 lines = 184 s of audio (17.6 M samples per stem)
        long t0 = System.currentTimeMillis();
        String big = script(460);
        ConvoEngine.Options bo = new ConvoEngine.Options();
        bo.cacheDir = new File(tmp, "cache-big");
        File bm = new File(tmp, "big-mix.wav"), ba = new File(tmp, "big-a.wav"), bb = new File(tmp, "big-b.wav");
        int[] ticks = new int[1];
        ConvoEngine.Result br = ConvoEngine.generateToFiles(big, bo, dec, msg -> {
            if (msg.startsWith("Mastering") && ticks[0] == 0) ticks[0] = 1;
        }, synth, bm, ba, bb);
        long secs = (System.currentTimeMillis() - t0) / 1000;
        float expectTotal = 1.0f;   // lead
        for (int i = 0; i < 460; i++) expectTotal += 0.4f + (i % 5 == 3 ? 0.15f : 0.4f);
        expectTotal += 1.0f;        // tail
        ok(br.cues.size() == 460 && Math.abs(br.total - expectTotal) < 0.05f, "460 lines -> " + String.format("%.1f", br.total) + " s");
        ok(bm.length() > 44 + (long) br.total * SR * 2 * 0.9, "mix WAV has the full data");
        ok(bm.length() == 44 + (long) Math.round(br.total * SR + 1) * 2, "mix WAV size exact");
        ok(ba.length() == bm.length() && bb.length() == bm.length(), "stems same length as mix");
        ok(!new File(tmp, "cache-big/pcm-stream").exists(), "temp PCM cleaned up");
        System.out.println("  long render: " + secs + " s, heap max " + (Runtime.getRuntime().maxMemory() >> 20) + " MB");

        // 4. parts for minutes (long-form script sizing)
        ok(ScriptWriter.partsForMinutes(30) == 8, "30 min -> 8 parts");
        ok(ScriptWriter.partsForMinutes(60) == 12, "60 min -> capped at 12 parts");

        // 5. user message carries only the last lines, system stays identical
        List<String> last = new ArrayList<>();
        last.add("A: one");
        last.add("B: two");
        String u = ScriptWriter.userMessage("sea voyage", "calm", null, 4, 8, last);
        ok(u.contains("part 4 of 8") && u.contains("B: two") && !u.contains("# title"), "part 4 message");

        System.out.println(fails == 0 ? "ALL PASSED" : fails + " FAILED");
        if (fails > 0) System.exit(1);
    }
}
