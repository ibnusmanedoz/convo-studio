package com.kashmoni.convo;

import android.content.Context;
import android.os.Bundle;
import android.speech.tts.TextToSpeech;
import android.speech.tts.UtteranceProgressListener;
import android.speech.tts.Voice;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Offline engine: the phone's own TextToSpeech voices (Google / Samsung / etc.).
 * No internet, no API, no downloads. Quality is lower than the Edge voices, but it works
 * in airplane mode as long as the phone has offline English voice data installed.
 *
 * Voice ids are "phone:" + the TextToSpeech voice name, so they never clash with Edge ids.
 */
public final class AndroidTts {

    public static final String PREFIX = "phone:";

    private final TextToSpeech tts;
    private final Map<String, Voice> voices = new LinkedHashMap<>();
    private final List<String> ids = new ArrayList<>();
    private final File tmpDir;
    private final AtomicInteger seq = new AtomicInteger();
    private final Object lock = new Object();

    private volatile CountDownLatch latch;
    private volatile String pendingUid;
    private volatile String error;

    public AndroidTts(Context ctx) throws Exception {
        Context app = ctx.getApplicationContext();
        tmpDir = new File(app.getCacheDir(), "tts-tmp");
        if (!tmpDir.exists() && !tmpDir.mkdirs()) throw new IOException("cannot create " + tmpDir);

        final CountDownLatch init = new CountDownLatch(1);
        final int[] status = {-1};
        tts = new TextToSpeech(app, s -> {
            status[0] = s;
            init.countDown();
        });
        if (!init.await(15, TimeUnit.SECONDS)) throw new IOException("Phone TTS did not start");
        if (status[0] != TextToSpeech.SUCCESS) {
            try { tts.shutdown(); } catch (Throwable ignored) { }
            throw new IOException("Phone TTS engine not available on this device");
        }
        tts.setLanguage(Locale.US);

        tts.setOnUtteranceProgressListener(new UtteranceProgressListener() {
            @Override public void onStart(String utteranceId) { }
            @Override public void onDone(String utteranceId) {
                if (utteranceId != null && utteranceId.equals(pendingUid)) {
                    CountDownLatch l = latch;
                    if (l != null) l.countDown();
                }
            }
            @Override @SuppressWarnings("deprecation")
            public void onError(String utteranceId) { onError(utteranceId, -1); }
            @Override public void onError(String utteranceId, int code) {
                if (utteranceId != null && utteranceId.equals(pendingUid)) {
                    error = "engine error " + code;
                    CountDownLatch l = latch;
                    if (l != null) l.countDown();
                }
            }
        });

        // Collect installed English voices that do not need a network connection.
        List<Voice> all = null;
        for (int attempt = 0; attempt < 3 && (all == null || all.isEmpty()); attempt++) {
            try { all = tts.getVoices(); } catch (Throwable ignored) { }
            if (all == null || all.isEmpty()) Thread.sleep(300);
        }
        if (all != null) {
            List<Voice> list = new ArrayList<>();
            for (Voice v : all) {
                if (v == null || v.getLocale() == null) continue;
                if (!"en".equals(v.getLocale().getLanguage())) continue;
                if (v.isNetworkConnectionRequired()) continue;
                list.add(v);
            }
            Collections.sort(list, (a, b) -> a.getName().compareTo(b.getName()));
            for (Voice v : list) {
                String id = PREFIX + v.getName();
                voices.put(id, v);
                ids.add(id);
            }
        }
        if (ids.isEmpty()) {
            try { tts.shutdown(); } catch (Throwable ignored) { }
            throw new IOException("No offline English voices on this phone. Open Settings > Text-to-speech output (or Google Speech Services) and install offline voice data, then try again.");
        }
    }

    public List<String> voiceIds() {
        return new ArrayList<>(ids);
    }

    /** Synthesizes one line to WAV bytes (the phone TTS writes a RIFF PCM file). */
    public byte[] synthesize(String text, String voiceId, String rate, String pitch) throws Exception {
        Voice v = voices.get(voiceId);
        if (v == null) v = voices.get(ids.get(0));
        if (v == null) throw new IOException("No phone voice available");

        Bundle params = new Bundle();
        params.putFloat(TextToSpeech.Engine.KEY_PARAM_VOLUME, 1.0f);
        params.putFloat(TextToSpeech.Engine.KEY_PARAM_RATE, clampRate(rate));
        params.putFloat(TextToSpeech.Engine.KEY_PARAM_PITCH, 1.0f);

        synchronized (lock) {
            tts.setVoice(v);
            String uid = "kmv" + seq.incrementAndGet();
            File f = new File(tmpDir, uid + ".wav");
            if (f.exists()) f.delete();
            CountDownLatch done = new CountDownLatch(1);
            error = null;
            pendingUid = uid;
            latch = done;
            int r;
            try {
                r = tts.synthesizeToFile(text == null ? "" : text, params, f, uid);
            } catch (Throwable t) {
                throw new IOException("Phone TTS failed: " + t.getMessage());
            }
            if (r != TextToSpeech.SUCCESS) {
                throw new IOException("Phone TTS refused the line (code " + r + ")");
            }
            if (!done.await(90, TimeUnit.SECONDS)) throw new IOException("Phone TTS timed out");
            if (error != null) throw new IOException("Phone TTS: " + error);
            if (!f.exists() || f.length() < 44) throw new IOException("Phone TTS produced no audio");
            byte[] out = readAll(f);
            f.delete();
            return out;
        }
    }

    public void close() {
        try { tts.shutdown(); } catch (Throwable ignored) { }
    }

    // ------------------------------------------------------------------ helpers

    /** "-2%" -> 0.98, "+5%" -> 1.05; clamped to what phone TTS engines accept. */
    private static float clampRate(String rate) {
        float mult = 1f;
        if (rate != null) {
            String s = rate.trim();
            try {
                if (s.endsWith("%")) mult = 1f + Float.parseFloat(s.substring(0, s.length() - 1).trim()) / 100f;
            } catch (NumberFormatException ignored) { }
        }
        if (mult < 0.5f) mult = 0.5f;
        if (mult > 2.0f) mult = 2.0f;
        return mult;
    }

    private static byte[] readAll(File f) throws IOException {
        long len = f.length();
        if (len > 64L * 1024 * 1024) throw new IOException("TTS file too big");
        byte[] buf = new byte[(int) len];
        int off = 0;
        try (FileInputStream in = new FileInputStream(f)) {
            while (off < buf.length) {
                int n = in.read(buf, off, buf.length - off);
                if (n < 0) break;
                off += n;
            }
        }
        if (off != buf.length) {
            byte[] cut = new byte[off];
            System.arraycopy(buf, 0, cut, 0, off);
            return cut;
        }
        return buf;
    }

    private static int i32(byte[] b, int o) {
        return (b[o] & 0xFF) | ((b[o + 1] & 0xFF) << 8) | ((b[o + 2] & 0xFF) << 16) | ((b[o + 3] & 0xFF) << 24);
    }

    private static int i16(byte[] b, int o) {
        return (short) ((b[o] & 0xFF) | ((b[o + 1] & 0xFF) << 8));
    }

    /** True when the bytes look like a RIFF/WAV file (what the phone TTS writes). */
    public static boolean isWav(byte[] b) {
        return b != null && b.length >= 12 && b[0] == 'R' && b[1] == 'I' && b[2] == 'F' && b[3] == 'F'
                && b[8] == 'W' && b[9] == 'A' && b[10] == 'V' && b[11] == 'E';
    }

    /** Decodes a 16-bit (or 8-bit) PCM WAV into mono float samples at targetSr. */
    public static float[] decodeWav(byte[] wav, int targetSr) throws IOException {
        if (!isWav(wav)) throw new IOException("not a WAV file");
        int pos = 12;
        int channels = 1, sr = targetSr, bits = 16;
        int dataOff = -1, dataLen = 0;
        while (pos + 8 <= wav.length) {
            String cid = new String(new char[]{(char) wav[pos], (char) wav[pos + 1], (char) wav[pos + 2], (char) wav[pos + 3]});
            int size = i32(wav, pos + 4);
            int body = pos + 8;
            if ("fmt ".equals(cid) && body + 16 <= wav.length) {
                channels = Math.max(1, i16(wav, body + 2));
                sr = i32(wav, body + 4);
                bits = i16(wav, body + 14);
            } else if ("data".equals(cid)) {
                dataOff = body;
                dataLen = (size <= 0 || body + size > wav.length) ? wav.length - body : size;
                break;
            }
            long next = (long) body + (size <= 0 ? 0 : size) + ((size & 1) == 1 ? 1 : 0);
            if (next <= pos || next > wav.length) break;
            pos = (int) next;
        }
        if (dataOff < 0 || sr <= 0) throw new IOException("WAV has no audio data");
        if (bits != 16 && bits != 8) throw new IOException("Unsupported WAV depth " + bits + " bit");

        int bytesPer = bits / 8;
        int frame = bytesPer * channels;
        int frames = dataLen / frame;
        float[] src = new float[frames];
        float peak = 0f;
        for (int i = 0; i < frames; i++) {
            float acc = 0f;
            for (int c = 0; c < channels; c++) {
                int o = dataOff + i * frame + c * bytesPer;
                if (bits == 16) acc += i16(wav, o) / 32768f;
                else acc += ((wav[o] & 0xFF) - 128) / 128f;
            }
            float v = acc / channels;
            src[i] = v;
            if (Math.abs(v) > peak) peak = Math.abs(v);
        }
        if (sr == targetSr) return src;
        int outN = (int) Math.round(frames * (double) targetSr / sr);
        if (outN < 1) return new float[0];
        float[] out = new float[outN];
        double step = (double) sr / targetSr;
        for (int i = 0; i < outN; i++) {
            double x = i * step;
            int i0 = (int) x;
            double fr = x - i0;
            if (i0 >= frames - 1) { out[i] = src[frames - 1]; continue; }
            out[i] = (float) (src[i0] + (src[i0 + 1] - src[i0]) * fr);
        }
        return out;
    }
}
