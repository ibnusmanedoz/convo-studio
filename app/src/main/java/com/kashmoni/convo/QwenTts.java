package com.kashmoni.convo;

import org.json.JSONObject;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.concurrent.TimeUnit;

import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;

/**
 * Paid text-to-speech through OpenRouter's OpenAI-compatible /api/v1/audio/speech endpoint,
 * using Alibaba's Qwen Audio 3.1 TTS Flash model. Needs an OpenRouter API key (the same key the
 * AI script writer uses). Pure Java + OkHttp so it runs on the phone and in jvmtest/.
 *
 * Checked 2026-12-15: the flash model publishes 15 English voices (the *_v3.1 names below) plus
 * Chinese and ~60 other single-language voices; it accepts response_format mp3|pcm, speed 0.5-2
 * and a free-text "instructions" style prompt. Billing for the flash model works out to roughly
 * $0.17 per hour of speech, about the cheapest English TTS on OpenRouter.
 */
public final class QwenTts {

    public static final String MODEL = "qwen/qwen-audio-3.1-tts-flash";
    public static final String ENDPOINT = "https://openrouter.ai/api/v1/audio/speech";
    /** Voice ids are stored in the script as "qwen:<voice>" so they never clash with Edge or phone ids. */
    public static final String PREFIX = "qwen:";

    /** The English voices of the flash model (10 female-sounding, 5 male-sounding). */
    public static final String[] VOICES = {
            PREFIX + "Emily_v3.1", PREFIX + "Luna_v3.1",
            PREFIX + "Eric_v3.1", PREFIX + "Luca_v3.1",
            PREFIX + "Abby_v3.1", PREFIX + "Annie_v3.1",
            PREFIX + "Ava_v3.1", PREFIX + "Beth_v3.1",
            PREFIX + "Andy_v3.1", PREFIX + "Brian_v3.1",
            PREFIX + "Betty_v3.1", PREFIX + "Cally_v3.1",
            PREFIX + "Cindy_v3.1", PREFIX + "David_v3.1",
            PREFIX + "Donna_v3.1",
    };

    private static final OkHttpClient CLIENT = new OkHttpClient.Builder()
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(60, TimeUnit.SECONDS)
            .writeTimeout(30, TimeUnit.SECONDS)
            .build();

    public static boolean DEBUG = false;
    private static void dbg(String s) { if (DEBUG) System.err.println("[qwen] " + s); }

    private QwenTts() {}

    /** "qwen:Emily_v3.1" -> "Emily_v3.1" (the id the API expects). */
    public static String apiVoice(String voice) {
        if (voice == null) return VOICES[0].substring(PREFIX.length());
        return voice.startsWith(PREFIX) ? voice.substring(PREFIX.length()) : voice;
    }

    /** True if the voice id belongs to this engine. */
    public static boolean isQwenVoice(String voice) {
        return voice != null && voice.startsWith(PREFIX);
    }

    /**
     * Synthesize one line. Returns raw MP3 bytes.
     * rate is the script's Edge-style percentage ("+0%" = normal); it is turned into the API's
     * 0.5-2.0 speed multiplier. pitch is ignored (the API has no pitch control).
     */
    public static byte[] synthesize(String text, String voice, String rate, String pitch,
                                    String apiKey, int timeoutSec) throws IOException {
        if (apiKey == null || apiKey.trim().isEmpty()) {
            throw new IOException("Add your OpenRouter key (in the Write a script with AI section) to use Qwen paid voices");
        }
        if (text == null || text.trim().isEmpty()) throw new IOException("empty line");
        double speed = speedFromRate(rate);
        String json;
        try {
            JSONObject body = new JSONObject();
            body.put("model", MODEL);
            body.put("input", text);
            body.put("voice", apiVoice(voice));
            body.put("response_format", "mp3");
            if (Math.abs(speed - 1.0) > 0.001) body.put("speed", speed);
            json = body.toString();
        } catch (Exception e) {
            throw new IOException("could not build request: " + e.getMessage());
        }
        dbg("say " + apiVoice(voice) + " speed=" + speed + " chars=" + text.length());
        Request req = new Request.Builder()
                .url(ENDPOINT)
                .header("Authorization", "Bearer " + apiKey.trim())
                .header("X-Title", "Kash Moni Voices")
                .post(RequestBody.create(json.getBytes(StandardCharsets.UTF_8),
                        MediaType.parse("application/json; charset=utf-8")))
                .build();
        OkHttpClient client = timeoutSec > 0
                ? CLIENT.newBuilder().readTimeout(timeoutSec, TimeUnit.SECONDS).build()
                : CLIENT;
        try (Response r = client.newCall(req).execute()) {
            byte[] bytes = r.body() != null ? r.body().bytes() : new byte[0];
            String ct = r.header("Content-Type", (String) null);
            String ctl = ct == null ? "" : ct.toLowerCase(Locale.US);
            dbg("HTTP " + r.code() + " " + ctl + " " + bytes.length + " bytes");
            if (!r.isSuccessful()) throw new IOException(explain(r.code(), bytes));
            if (bytes.length < 400 || ctl.contains("json") || ctl.startsWith("text/")) {
                throw new IOException(explain(r.code(), bytes));
            }
            return bytes;
        }
    }

    /** "+10%" -> 1.1, "-15%" -> 0.85, clamped to the API's 0.5-2.0 range. */
    public static double speedFromRate(String rate) {
        double pct = 0;
        if (rate != null) {
            try {
                String s = rate.trim();
                if (s.endsWith("%")) s = s.substring(0, s.length() - 1);
                if (s.startsWith("+")) s = s.substring(1);
                pct = Double.parseDouble(s);
            } catch (NumberFormatException e) {
                pct = 0;
            }
        }
        double v = 1.0 + pct / 100.0;
        return Math.max(0.5, Math.min(2.0, Math.round(v * 100.0) / 100.0));
    }

    /** Pull the human-readable message out of an OpenRouter error body. */
    static String explain(int code, byte[] bytes) {
        String raw = bytes == null ? "" : new String(bytes, StandardCharsets.UTF_8).trim();
        try {
            JSONObject o = new JSONObject(raw);
            JSONObject err = o.optJSONObject("error");
            String m = err != null ? err.optString("message") : o.optString("message");
            if (m != null && !m.isEmpty()) {
                if (code == 401 || code == 403) return "OpenRouter key refused (" + code + "): " + shorten(m);
                if (code == 402) return "OpenRouter balance is too low: " + shorten(m);
                return "Qwen TTS error " + code + ": " + shorten(m);
            }
        } catch (Exception ignore) { }
        if (code == 401 || code == 403) return "OpenRouter key refused (" + code + ")";
        if (code == 402) return "OpenRouter balance is too low (402)";
        return "Qwen TTS error " + code + (raw.isEmpty() ? "" : ": " + shorten(raw));
    }

    private static String shorten(String s) {
        if (s == null) return "";
        s = s.replace('\n', ' ').trim();
        return s.length() > 200 ? s.substring(0, 200) + "…" : s;
    }
}
