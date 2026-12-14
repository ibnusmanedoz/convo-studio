package com.kashmoni.convo;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * The convo-tts pipeline (convogen.py) in pure Java: synthesize every line with the free Edge
 * voice, decode -> trim silence -> level, lay out on one timeline with strict turn taking,
 * master each speaker stem, mix. No ffmpeg, no server: the MP3 decode is the only platform
 * specific bit and is passed in as a {@link Decoder} (MediaCodec on the phone, ffmpeg in tests).
 */
public final class ConvoEngine {

    public static final int SR = 24000;

    /** MP3 bytes -> mono float PCM at SR (24 kHz). */
    public interface Decoder { float[] decodeMp3(byte[] mp3) throws Exception; }

    /** text, voice, rate, pitch -> MP3 bytes. */
    public interface Synth { byte[] synthesize(String text, String voice, String rate, String pitch) throws Exception; }

    public interface Progress { void update(String msg); }

    public static class Options {
        public String voiceA, voiceB, rateA, rateB, pitchA, pitchB;
        public String gap, lead, tail, master;
        public int jobs = 4;
        public File cacheDir;
        public java.util.function.BooleanSupplier cancel;   // checked between lines and chunks
    }

    /** Thrown when Options.cancel said stop; nothing has been written to the output files yet. */
    public static class Cancelled extends Exception {
        public Cancelled() { super("Cancelled"); }
    }

    public static class Cue {
        public int index;
        public String spk, text, voice;
        public float start, end, dur, pauseAfter;
    }

    public static class Result {
        public int sr = SR;
        public float[] stemA, stemB, mix;
        public List<Cue> cues = new ArrayList<>();
        public float total;
        public String report, transcript;
        public int countA, countB;
        public boolean streamed;      // true when generateToFiles wrote the audio itself (stems/mix are null)
    }

    private ConvoEngine() {}

    public static byte[] synthDefault(String text, String voice, String rate, String pitch) throws Exception {
        return EdgeTts.synthesize(text, voice, rate, pitch, EdgeTts.FORMAT_MP3, 45);
    }

    /** The phone's MediaCodec decoder, fetched by name so the pure-Java core also compiles on a desktop JVM. */
    public static float[] decoderDefault(byte[] mp3) throws Exception {
        Class<?> c = Class.forName("com.kashmoni.convo.Mp3Decoder");
        return (float[]) c.getMethod("decode", byte[].class).invoke(null, new Object[]{mp3});
    }

    public static Result generate(String script, Options opt, Decoder dec, Progress progress) throws Exception {
        return generate(script, opt, dec, progress, ConvoEngine::synthDefault);
    }

    public static Result generate(String script, Options opt, Decoder dec, Progress progress, Synth synth)
            throws Exception {
        if (opt == null) opt = new Options();
        ConvoScript.Parsed parsed = ConvoScript.parse(script);

        Map<String, String> cfg = new HashMap<>(ConvoScript.DEFAULTS);
        cfg.putAll(parsed.meta);
        putIf(cfg, "voiceA", opt.voiceA);
        putIf(cfg, "voiceB", opt.voiceB);
        putIf(cfg, "rateA", opt.rateA);
        putIf(cfg, "rateB", opt.rateB);
        putIf(cfg, "pitchA", opt.pitchA);
        putIf(cfg, "pitchB", opt.pitchB);
        putIf(cfg, "gap", opt.gap);
        putIf(cfg, "lead", opt.lead);
        putIf(cfg, "tail", opt.tail);
        putIf(cfg, "master", opt.master);
        if (!cfg.containsKey("master") || null == cfg.get("master")) cfg.put("master", "warm");

        float gapDefault = parseFloat(cfg.get("gap"), 0.4f, "gap");
        float lead = parseFloat(cfg.get("lead"), 1.0f, "lead");
        float tail = parseFloat(cfg.get("tail"), 1.0f, "tail");
        String masterMode = cfg.get("master").trim().toLowerCase(Locale.US);
        if (!masterMode.equals("warm") && !masterMode.equals("phone") && !masterMode.equals("none")) {
            throw new IllegalArgumentException("Unknown master mode \"" + masterMode + "\" (use warm, phone or none)");
        }

        final List<ConvoScript.Line> lines = parsed.lines;
        final int n = lines.size();

        // ---- 1. synthesize + clean, in parallel
        final File cacheDir = opt.cacheDir;
        final Synth engine = synth;
        ExecutorService pool = Executors.newFixedThreadPool(Math.max(1, opt.jobs));
        List<Future<float[]>> futures = new ArrayList<>();
        final AtomicInteger doneCount = new AtomicInteger();
        if (progress != null) progress.update("Starting… 0/" + n + " lines");
        for (final ConvoScript.Line ln : lines) {
            final String voice = paramOr(ln, "voice", cfg.get("voice" + ln.spk));
            final String rate = paramOr(ln, "rate", cfg.get("rate" + ln.spk));
            final String pitch = paramOr(ln, "pitch", cfg.get("pitch" + ln.spk));
            futures.add(pool.submit(new Callable<float[]>() {
                @Override public float[] call() throws Exception {
                    byte[] mp3 = synthCached(ln.text, voice, rate, pitch, cacheDir, engine);
                    float[] pcm = dec.decodeMp3(mp3);
                    pcm = Dsp.trimSilence(pcm, SR);
                    pcm = Dsp.level(pcm);
                    int d = doneCount.incrementAndGet();
                    if (progress != null) progress.update("Synthesized " + d + "/" + n + " lines");
                    return pcm;
                }
            }));
        }
        pool.shutdown();

        float[][] clips = new float[n][];
        try {
            for (int i = 0; i < n; i++) clips[i] = futures.get(i).get();
        } catch (ExecutionException e) {
            Throwable c = e.getCause();
            if (c instanceof Exception) throw (Exception) c;
            throw new IOException(String.valueOf(c));
        } finally {
            pool.shutdownNow();
        }

        // ---- 2. lay out on a single timeline: strict turn taking, no overlap
        if (progress != null) progress.update("Laying out timeline…");
        float t = lead;
        List<Cue> cues = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            ConvoScript.Line ln = lines.get(i);
            Cue c = new Cue();
            c.index = i + 1;
            c.spk = ln.spk;
            c.text = ln.text;
            c.voice = paramOr(ln, "voice", cfg.get("voice" + ln.spk));
            c.dur = clips[i].length / (float) SR;
            c.start = t;
            c.end = t + c.dur;
            String pause = ln.params.get("pause");
            c.pauseAfter = pause != null ? parseFloat(pause, gapDefault, "pause") : gapDefault;
            t = c.end + c.pauseAfter;
            cues.add(c);
        }
        float total = t + tail;
        int len = Math.round(total * SR) + 1;
        float[] stemA = new float[len], stemB = new float[len];
        for (int i = 0; i < n; i++) {
            Cue c = cues.get(i);
            int s = Math.round(c.start * SR);
            float[] target = "A".equals(c.spk) ? stemA : stemB;
            int count = Math.min(clips[i].length, Math.max(0, len - s));
            if (count > 0) System.arraycopy(clips[i], 0, target, s, count);
        }

        // ---- 3. master each stem, mix, keep the mix under 0.98
        if (progress != null) progress.update("Mastering (" + masterMode + ")…");
        stemA = Dsp.master(stemA, SR, masterMode);
        stemB = Dsp.master(stemB, SR, masterMode);
        float[] mix = new float[len];
        float pk = 0;
        for (int i = 0; i < len; i++) {
            float v = stemA[i] + stemB[i];
            mix[i] = v;
            pk = Math.max(pk, Math.abs(v));
        }
        if (pk > 0.98f) {
            float g = 0.98f / pk;
            for (int i = 0; i < len; i++) { stemA[i] *= g; stemB[i] *= g; mix[i] *= g; }
        }

        Result res = new Result();
        res.stemA = stemA;
        res.stemB = stemB;
        res.mix = mix;
        res.cues = cues;
        res.total = total;
        StringBuilder tr = new StringBuilder();
        int countA = 0, countB = 0;
        for (Cue c : cues) {
            if ("A".equals(c.spk)) countA++; else countB++;
            tr.append(String.format(Locale.US, "[%6.2f - %6.2f] %s: %s\n", c.start, c.end, c.spk, c.text));
        }
        res.countA = countA;
        res.countB = countB;
        res.transcript = tr.toString();
        res.report = String.format(Locale.US,
                "%d lines (%d A / %d B), %.1f s\nA: %s\nB: %s\ngap %.2f s · lead %.1f s · tail %.1f s · master %s",
                n, countA, countB, total,
                cfg.get("voiceA"), cfg.get("voiceB"), gapDefault, lead, tail, masterMode);
        if (progress != null) progress.update("Done — " + String.format(Locale.US, "%.1f s", total));
        return res;
    }


    /**
     * Long-script renderer: never holds the whole timeline in memory.
     * 1. synthesize every line in parallel, each cleaned clip saved as raw float PCM in a temp dir (length only kept in RAM)
     * 2. lay out the timeline from those lengths
     * 3. stream the timeline in ~10 s chunks through the master EQ twice: pass 1 finds the mix peak,
     *    pass 2 scales (if needed) and writes mix, stem A and stem B straight to WAV files.
     * Same numbers as generate(); only the memory use differs.
     */
    public static Result generateToFiles(String script, Options opt, Decoder dec, Progress progress,
                                         File mixOut, File aOut, File bOut) throws Exception {
        return generateToFiles(script, opt, dec, progress, ConvoEngine::synthDefault, mixOut, aOut, bOut);
    }

    public static Result generateToFiles(String script, Options opt, Decoder dec, Progress progress, Synth synth,
                                         File mixOut, File aOut, File bOut) throws Exception {
        if (opt == null) opt = new Options();
        ConvoScript.Parsed parsed = ConvoScript.parse(script);

        Map<String, String> cfg = new HashMap<>(ConvoScript.DEFAULTS);
        cfg.putAll(parsed.meta);
        putIf(cfg, "voiceA", opt.voiceA);
        putIf(cfg, "voiceB", opt.voiceB);
        putIf(cfg, "rateA", opt.rateA);
        putIf(cfg, "rateB", opt.rateB);
        putIf(cfg, "pitchA", opt.pitchA);
        putIf(cfg, "pitchB", opt.pitchB);
        putIf(cfg, "gap", opt.gap);
        putIf(cfg, "lead", opt.lead);
        putIf(cfg, "tail", opt.tail);
        putIf(cfg, "master", opt.master);
        if (cfg.get("master") == null) cfg.put("master", "warm");

        float gapDefault = parseFloat(cfg.get("gap"), 0.4f, "gap");
        float lead = parseFloat(cfg.get("lead"), 1.0f, "lead");
        float tail = parseFloat(cfg.get("tail"), 1.0f, "tail");
        String masterMode = cfg.get("master").trim().toLowerCase(Locale.US);
        if (!masterMode.equals("warm") && !masterMode.equals("phone") && !masterMode.equals("none")) {
            throw new IllegalArgumentException("Unknown master mode \"" + masterMode + "\" (use warm, phone or none)");
        }

        final List<ConvoScript.Line> lines = parsed.lines;
        final int n = lines.size();
        final File pcmDir = new File(opt.cacheDir != null ? opt.cacheDir : new File(System.getProperty("java.io.tmpdir", ".")), "pcm-stream");
        deleteTree(pcmDir);
        if (!pcmDir.mkdirs() && !pcmDir.isDirectory()) throw new IOException("Cannot create temp dir " + pcmDir);

        final File[] pcm = new File[n];
        final int[] clipLen = new int[n];
        try {
            // ---- 1. synthesize + clean, in parallel, straight to disk
            final File cacheDirTmp = opt.cacheDir;
            final Synth engine = synth != null ? synth : ConvoEngine::synthDefault;
            final java.util.function.BooleanSupplier cancel = opt.cancel;
            ExecutorService pool = Executors.newFixedThreadPool(Math.max(1, opt.jobs));
            List<Future<Integer>> futures = new ArrayList<>();
            final AtomicInteger doneCount = new AtomicInteger();
            if (progress != null) progress.update("Starting… 0/" + n + " lines");
            for (int i = 0; i < n; i++) {
                final int idx = i;
                final ConvoScript.Line ln = lines.get(i);
                final String voice = paramOr(ln, "voice", cfg.get("voice" + ln.spk));
                final String rate = paramOr(ln, "rate", cfg.get("rate" + ln.spk));
                final String pitch = paramOr(ln, "pitch", cfg.get("pitch" + ln.spk));
                pcm[idx] = new File(pcmDir, String.format(Locale.US, "%05d.f32", idx));
                futures.add(pool.submit(new Callable<Integer>() {
                    @Override public Integer call() throws Exception {
                        if (cancel != null && cancel.getAsBoolean()) throw new Cancelled();
                        byte[] mp3 = synthCached(ln.text, voice, rate, pitch, cacheDirTmp, engine);
                        float[] clip = dec.decodeMp3(mp3);
                        clip = Dsp.trimSilence(clip, SR);
                        clip = Dsp.level(clip);
                        java.nio.ByteBuffer bb = java.nio.ByteBuffer.allocate(clip.length * 4).order(java.nio.ByteOrder.LITTLE_ENDIAN);
                        bb.asFloatBuffer().put(clip);
                        try (java.io.FileOutputStream fo = new java.io.FileOutputStream(pcm[idx])) { fo.write(bb.array()); }
                        int d = doneCount.incrementAndGet();
                        if (progress != null) progress.update("Synthesized " + d + "/" + n + " lines");
                        return clip.length;
                    }
                }));
            }
            pool.shutdown();
            try {
                for (int i = 0; i < n; i++) clipLen[i] = futures.get(i).get();
            } catch (ExecutionException e) {
                Throwable c = e.getCause();
                if (c instanceof Exception) throw (Exception) c;
                throw new IOException(String.valueOf(c));
            } finally {
                pool.shutdownNow();
            }

            // ---- 2. lay out on a single timeline: strict turn taking, no overlap
            if (progress != null) progress.update("Laying out timeline…");
            float t = lead;
            List<Cue> cues = new ArrayList<>();
            for (int i = 0; i < n; i++) {
                ConvoScript.Line ln = lines.get(i);
                Cue c = new Cue();
                c.index = i + 1;
                c.spk = ln.spk;
                c.text = ln.text;
                c.voice = paramOr(ln, "voice", cfg.get("voice" + ln.spk));
                c.dur = clipLen[i] / (float) SR;
                c.start = t;
                c.end = t + c.dur;
                String pause = ln.params.get("pause");
                c.pauseAfter = pause != null ? parseFloat(pause, gapDefault, "pause") : gapDefault;
                t = c.end + c.pauseAfter;
                cues.add(c);
            }
            float total = t + tail;
            int len = Math.round(total * SR) + 1;

            // ---- 3. master + mix in chunks: pass 1 peak, pass 2 scale + write
            final int CH = 10 * SR;
            final float[] xa = new float[CH], xb = new float[CH], xm = new float[CH];
            if (progress != null) progress.update("Mastering (" + masterMode + ")…");
            if (cancel != null && cancel.getAsBoolean()) throw new Cancelled();
            float pk = runChunks(cues, pcm, clipLen, len, CH, SR, masterMode, xa, xb, xm, null, null);
            float g = pk > 0.98f ? 0.98f / pk : 1f;

            if (cancel != null && cancel.getAsBoolean()) throw new Cancelled();
            WavWriter.Stream mixW = new WavWriter.Stream(mixOut, SR);
            WavWriter.Stream aW = new WavWriter.Stream(aOut, SR);
            WavWriter.Stream bW = new WavWriter.Stream(bOut, SR);
            try {
                runChunks(cues, pcm, clipLen, len, CH, SR, masterMode, xa, xb, xm, g, new WavWriter.Stream[]{mixW, aW, bW});
            } finally {
                closeQuietly(mixW); closeQuietly(aW); closeQuietly(bW);
            }
            // drop the temp PCM right away: long scripts take a lot of disk
            deleteTree(pcmDir);

            Result res = new Result();
            res.streamed = true;
            res.cues = cues;
            res.total = total;
            StringBuilder tr = new StringBuilder();
            int countA = 0, countB = 0;
            for (Cue c : cues) {
                if ("A".equals(c.spk)) countA++; else countB++;
                tr.append(String.format(Locale.US, "[%6.2f - %6.2f] %s: %s\n", c.start, c.end, c.spk, c.text));
            }
            res.countA = countA;
            res.countB = countB;
            res.transcript = tr.toString();
            res.report = String.format(Locale.US,
                    "%d lines (%d A / %d B), %.1f s\nA: %s\nB: %s\ngap %.2f s · lead %.1f s · tail %.1f s · master %s",
                    n, countA, countB, total,
                    cfg.get("voiceA"), cfg.get("voiceB"), gapDefault, lead, tail, masterMode);
            if (progress != null) progress.update("Done — " + String.format(Locale.US, "%.1f s", total));
            return res;
        } finally {
            deleteTree(pcmDir);
        }
    }

    /** One chunked pass over the timeline. streams != null -> write the scaled chunks; returns the mix peak. */
    private static float runChunks(List<Cue> cues, File[] pcm, int[] clipLen, int len, int CH, int SR, String masterMode,
                                   float[] a, float[] b, float[] m, Float gain, WavWriter.Stream[] streams) throws Exception {
        Dsp.Masterer ma = Dsp.masterer(SR, masterMode), mb = Dsp.masterer(SR, masterMode);
        int n = cues.size();
        float pk = 0;
        byte[] io = new byte[CH * 4];
        int ci = 0;
        for (int cs = 0; cs < len; cs += CH) {
            int cn = Math.min(CH, len - cs);
            int ce = cs + cn;
            java.util.Arrays.fill(a, 0f); java.util.Arrays.fill(b, 0f);
            while (ci < n && Math.round(cues.get(ci).start * SR) + clipLen[ci] <= cs) ci++;
            for (int j = ci; j < n; j++) {
                Cue c = cues.get(j);
                int s = Math.round(c.start * SR);
                if (s >= ce) break;
                int e = s + clipLen[j];
                int from = Math.max(cs, s), to = Math.min(ce, e);
                if (to <= from) continue;
                float[] tgt = "A".equals(c.spk) ? a : b;
                readPcm(pcm[j], from - s, tgt, from - cs, to - from, io);
            }
            float[] fa = java.util.Arrays.copyOfRange(a, 0, cn), fb = java.util.Arrays.copyOfRange(b, 0, cn);
            ma.run(fa); mb.run(fb);
            float[] fm = new float[cn];
            for (int i = 0; i < cn; i++) {
                float v = fa[i] + fb[i];
                fm[i] = v;
                pk = Math.max(pk, Math.abs(v));
            }
            if (streams != null) {
                float g = gain == null ? 1f : gain;
                if (g != 1f) for (int i = 0; i < cn; i++) { fa[i] *= g; fb[i] *= g; fm[i] *= g; }
                streams[0].write(fm, 0, cn);
                streams[1].write(fa, 0, cn);
                streams[2].write(fb, 0, cn);
            }
        }
        return pk;
    }

    private static void readPcm(File f, int sampleOffset, float[] dst, int dstOff, int count, byte[] io) throws IOException {
        try (java.io.RandomAccessFile raf = new java.io.RandomAccessFile(f, "r")) {
            raf.seek((long) sampleOffset * 4);
            int bytes = count * 4;
            if (io.length < bytes) io = new byte[bytes];  // grows for oversized chunks only
            raf.readFully(io, 0, bytes);
            java.nio.FloatBuffer fb = java.nio.ByteBuffer.wrap(io, 0, bytes).order(java.nio.ByteOrder.LITTLE_ENDIAN).asFloatBuffer();
            fb.get(dst, dstOff, count);
        }
    }

    private static void closeQuietly(WavWriter.Stream s) {
        try { s.close(); } catch (IOException ignore) { }
    }

    private static void deleteTree(File f) {
        if (f == null) return;
        File[] kids = f.listFiles();
        if (kids != null) for (File k : kids) deleteTree(k);
        f.delete();
    }

    // ------------------------------------------------------------------ helpers

    private static void putIf(Map<String, String> cfg, String key, String v) {
        if (v != null && !v.trim().isEmpty()) cfg.put(key, v.trim());
    }

    private static String paramOr(ConvoScript.Line ln, String key, String fallback) {
        String v = ln.params.get(key);
        return (v != null && !v.isEmpty()) ? v : fallback;
    }

    private static float parseFloat(String s, float fallback, String name) {
        if (s == null || s.trim().isEmpty()) return fallback;
        try {
            float v = Float.parseFloat(s.trim());
            if (Float.isNaN(v) || v < 0 || v > 60) throw new NumberFormatException();
            return v;
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("\"" + name + "\" must be a number of seconds, not \"" + s.trim() + "\"");
        }
    }

    /** One line through the service: 3 tries, then per-sentence fallback (same as convogen). */
    static byte[] synthCached(String text, String voice, String rate, String pitch, File cacheDir, Synth synth)
            throws Exception {
        File cache = null;
        if (cacheDir != null) {
            String key = sha1Hex(voice + "|" + rate + "|" + pitch + "|" + text).substring(0, 24);
            cache = new File(cacheDir, key + ".mp3");
            if (cache.isFile() && cache.length() > 400) {
                return java.nio.file.Files.readAllBytes(cache.toPath());
            }
        }
        byte[] data;
        try {
            data = withRetries(text, voice, rate, pitch, synth, 3);
        } catch (Exception whole) {
            String[] parts = text.trim().split("(?<=[.!?])\\s+");
            if (parts.length < 2) {
                throw new IOException(voice + " could not speak: \"" + shorten(text) + "\". Try another voice.", whole);
            }
            java.io.ByteArrayOutputStream blob = new java.io.ByteArrayOutputStream();
            for (String part : parts) {
                if (part.trim().isEmpty()) continue;
                byte[] b;
                try {
                    b = withRetries(part.trim(), voice, rate, pitch, synth, 3);
                } catch (Exception e) {
                    throw new IOException(voice + " could not speak: \"" + shorten(part) + "\". Try another voice.", e);
                }
                blob.write(b);
            }
            data = blob.toByteArray();
        }
        if (cache != null) {
            try {
                File tmp = new File(cache.getParentFile(), cache.getName() + "." + Thread.currentThread().getId() + ".part");
                WavWriter.writeBytes(tmp, data);
                if (!tmp.renameTo(cache)) { cache.delete(); tmp.renameTo(cache); }
            } catch (Exception ignore) { }
        }
        return data;
    }

    private static byte[] withRetries(String text, String voice, String rate, String pitch, Synth synth, int tries)
            throws Exception {
        Exception last = null;
        for (int i = 0; i < tries; i++) {
            try {
                byte[] b = synth.synthesize(text, voice, rate, pitch);
                if (b != null && b.length > 400) return b;
                last = new IOException("empty audio");
            } catch (Exception e) {
                last = e;
            }
            Thread.sleep(600L * (i + 1));
        }
        throw last != null ? last : new IOException("synthesis failed");
    }

    private static String shorten(String s) {
        return s.length() <= 40 ? s : s.substring(0, 40) + "…";
    }

    public static String sha1Hex(String s) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-1");
            byte[] d = md.digest(s.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder();
            for (byte b : d) sb.append(String.format("%02x", b & 0xff));
            return sb.toString();
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }
}
