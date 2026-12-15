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
 * using Google's Gemini 3.8 Flash TTS model. Needs an OpenRouter API key (the same key the AI
 * script writer and Qwen use). Pure Java + OkHttp so it runs on the phone and in jvmtest/.
 *
 * Checked 2026-12-15 (OpenRouter TTS docs + speech models API): Gemini TTS publishes 30 preset
 * voices (Bright, Upbeat, Firm, Informative ... below), accepts response_format pcm | wav but
 * rejects mp3 with a 400, and reads the input text verbatim (style directions go in
 * "instructions"). Audio is 24 kHz mono 16-bit. "pcm" is requested and a WAV header is added
 * here, so the rest of the app decodes it like any WAV and per-sentence fallback can simply
 * join the raw PCM. Billing: about $0.81 per finished hour of speech (audio output $9 / 1M
 * tokens, ~25 tokens per second), roughly 5x Qwen.
 */
public final class GeminiTts {

    public static final String MODEL = "google/gemini-3.8-flash-tts";
    public static final String ENDPOINT = "https://openrouter.ai/api/v1/audio/speech";
    /** Voice ids are stored in the script as "gemini:<voice>" so they never clash with other engines. */
    public static final String PREFIX = "gemini:";
    /** Gemini TTS audio is always 24 kHz mono 16-bit signed little-endian. */
    public static final int SAMPLE_RATE = 24000;

    /** The 30 preset Gemini voices, paired with their published style (see STYLES). */
    public static final String[] NAMES = {
            "Zephyr", "Puck", "Charon", "Kore", "Fenrir", "Leda", "Orus", "Aoede",
            "Callirrhoe", "Autonoe", "Enceladus", "Iapetus", "Umbriel", "Algieba", "Despina",
            "Erinome", "Algenib", "Rasalgethi", "Laomedeia", "Achernar", "Alnilam", "Schedar",
            "Gacrux", "Pulcherrima", "Achird", "Zubenelgenubi", "Vindemiatrix", "Sadachbia",
            "Sadaltager", "Sulafat",
    };
    public static final String[] STYLES = {
            "Bright", "Upbeat", "Informative", "Firm", "Excitable", "Youthful", "Firm", "Breezy",
            "Easy-going", "Bright", "Breathy", "Clear", "Easy-going", "Smooth", "Smooth",
            "Clear", "Gravelly", "Informative", "Upbeat", "Soft", "Firm", "Even",
            "Mature", "Forward", "Friendly", "Casual", "Gentle", "Lively",
            "Knowledgeable", "Warm",
    };

    /** "gemini:Zephyr" ids for the picker. */
    public static final String[] VOICES = buildVoices();

    private static String[] buildVoices() {
        String[] v = new String[NAMES.length];
        for (int i = 0; i < NAMES.length; i++) v[i] = PREFIX + NAMES[i];
        return v;
    }

    private static final OkHttpClient CLIENT = new OkHttpClient.Builder()
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(60, TimeUnit.SECONDS)
            .writeTimeout(30, TimeUnit.SECONDS)
            .build();

    public static boolean DEBUG = false;
    private static void dbg(String s) { if (DEBUG) System.err.println("[gemini] " + s); }

    private GeminiTts() {}

    /** "gemini:Zephyr" -> "Zephyr" (the id the API expects). */
    public static String apiVoice(String voice) {
        if (voice == null) return NAMES[0];
        return voice.startsWith(PREFIX) ? voice.substring(PREFIX.length()) : voice;
    }

    /** True if the voice id belongs to this engine. */
    public static boolean isGeminiVoice(String voice) {
        return voice != null && voice.startsWith(PREFIX);
    }

    /** Full "Zephyr · Bright" label for the voice picker. */
    public static String label(String voice) {
        String n = apiVoice(voice);
        for (int i = 0; i < NAMES.length; i++) {
            if (NAMES[i].equals(n)) return n + " · " + STYLES[i];
        }
        return n;
    }

    /**
     * Synthesize one line. Returns WAV bytes (24 kHz mono 16-bit), ready for AndroidTts.decodeWav.
     * rate and pitch are ignored: Gemini TTS has no speed or pitch control.
     */
    public static byte[] synthesize(String text, String voice, String rate, String pitch,
                                    String apiKey, int timeoutSec) throws IOException {
        if (apiKey == null || apiKey.trim().isEmpty()) {
            throw new IOException("Add your OpenRouter key (in the Write a script with AI section) to use Gemini paid voices");
        }
        if (text == null || text.trim().isEmpty()) throw new IOException("empty line");
        String json;
        try {
            JSONObject body = new JSONObject();
            body.put("model", MODEL);
            body.put("input", text);
            body.put("voice", apiVoice(voice));
            body.put("response_format", "pcm");
            json = body.toString();
        } catch (Exception e) {
            throw new IOException("could not build request: " + e.getMessage());
        }
        dbg("say " + apiVoice(voice) + " chars=" + text.length());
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
            // Some routes answer with a full WAV despite "pcm": use it as is.
            if (isWav(bytes)) return bytes;
            // ...or with MP3 (the decoder handles that too; wrapping it as PCM would be noise).
            if (ctl.contains("mpeg") || ctl.contains("mp3") ||
                    (bytes.length > 3 && bytes[0] == 'I' && bytes[1] == 'D' && bytes[2] == '3') ||
                    ((bytes[0] & 0xff) == 0xff && (bytes[1] & 0xe0) == 0xe0)) return bytes;
            return pcmToWav(bytes, SAMPLE_RATE);
        }
    }

    /** Raw 24 kHz mono 16-bit little-endian PCM -> WAV file bytes. */
    public static byte[] pcmToWav(byte[] pcm, int sr) {
        int dataLen = pcm.length - (pcm.length & 1);
        byte[] out = new byte[44 + dataLen];
        ascii(out, 0, "RIFF");
        le32(out, 4, 36 + dataLen);
        ascii(out, 8, "WAVE");
        ascii(out, 12, "fmt ");
        le32(out, 16, 16);
        le16(out, 20, 1);          // PCM
        le16(out, 22, 1);          // mono
        le32(out, 24, sr);
        le32(out, 28, sr * 2);     // byte rate
        le16(out, 32, 2);          // block align
        le16(out, 34, 16);         // bits per sample
        ascii(out, 36, "data");
        le32(out, 40, dataLen);
        System.arraycopy(pcm, 0, out, 44, dataLen);
        return out;
    }

    private static boolean isWav(byte[] b) {
        return b != null && b.length >= 12 && b[0] == 'R' && b[1] == 'I' && b[2] == 'F' && b[3] == 'F'
                && b[8] == 'W' && b[9] == 'A' && b[10] == 'V' && b[11] == 'E';
    }

    private static void ascii(byte[] o, int p, String s) {
        for (int i = 0; i < 4; i++) o[p + i] = (byte) s.charAt(i);
    }

    private static void le16(byte[] o, int p, int v) {
        o[p] = (byte) (v & 0xff);
        o[p + 1] = (byte) ((v >> 8) & 0xff);
    }

    private static void le32(byte[] o, int p, int v) {
        o[p] = (byte) (v & 0xff);
        o[p + 1] = (byte) ((v >> 8) & 0xff);
        o[p + 2] = (byte) ((v >> 16) & 0xff);
        o[p + 3] = (byte) ((v >> 24) & 0xff);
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
                return "Gemini TTS error " + code + ": " + shorten(m);
            }
        } catch (Exception ignore) { }
        if (code == 401 || code == 403) return "OpenRouter key refused (" + code + ")";
        if (code == 402) return "OpenRouter balance is too low (402)";
        return "Gemini TTS error " + code + (raw.isEmpty() ? "" : ": " + shorten(raw));
    }

    private static String shorten(String s) {
        if (s == null) return "";
        s = s.replace('\n', ' ').trim();
        return s.length() > 200 ? s.substring(0, 200) + "…" : s;
    }
}
