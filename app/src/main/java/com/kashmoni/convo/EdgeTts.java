package com.kashmoni.convo;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.WebSocket;
import okhttp3.WebSocketListener;
import okio.ByteString;

/**
 * Talks to the free Microsoft Edge read-aloud service (the same voices edge-tts uses).
 * Pure Java + OkHttp -> identical code runs on the phone and in jvmtest/.
 */
public final class EdgeTts {

    /**
     * The read-aloud service only serves MP3 (checked 2026-12-14: riff/wav, 48 kHz and 160 kbps
     * requests are accepted then closed with no audio). 24 kHz / 96 kbps is the best one it gives.
     */
    public static final String FORMAT_MP3 = "audio-24khz-96kbitrate-mono-mp3";

    private static final String BASE = "speech.platform.bing.com/consumer/speech/synthesize/readaloud";
    private static final String UA = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36"
            + " (KHTML, like Gecko) Chrome/143.0.0.0 Safari/537.36 Edg/143.0.0.0";

    private static final OkHttpClient CLIENT = new OkHttpClient.Builder()
            .pingInterval(15, TimeUnit.SECONDS)
            .connectTimeout(20, TimeUnit.SECONDS)
            .build();

    public static boolean DEBUG = false;
    private static void dbg(String s) { if (DEBUG) System.err.println("[edge] " + s); }

    private EdgeTts() {}

    public static String escape(String text) {
        StringBuilder sb = new StringBuilder(text.length() + 16);
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c == '&') sb.append("&amp;");
            else if (c == '<') sb.append("&lt;");
            else if (c == '>') sb.append("&gt;");
            else if (c < 0x20 && c != '\n' && c != '\t' && c != '\r') sb.append(' ');
            else sb.append(c);
        }
        return sb.toString();
    }

    public static String ssml(String text, String voice, String rate, String pitch) {
        return "<speak version='1.0' xmlns='http://www.w3.org/2001/10/synthesis' xml:lang='en-US'>"
                + "<voice name='" + voice + "'>"
                + "<prosody pitch='" + pitch + "' rate='" + rate + "' volume='+0%'>"
                + escape(text)
                + "</prosody></voice></speak>";
    }

    /** Synthesize one line. Returns the audio bytes (RIFF file for FORMAT_WAV, raw MP3 for FORMAT_MP3). */
    public static byte[] synthesize(String text, String voice, String rate, String pitch,
                                    String format, int timeoutSec) throws IOException {
        String connId = EdgeToken.connectionId();
        String url = "wss://" + BASE + "/edge/v1?TrustedClientToken=" + EdgeToken.TRUSTED_CLIENT_TOKEN
                + "&ConnectionId=" + connId
                + "&Sec-MS-GEC=" + EdgeToken.tokenNow()
                + "&Sec-MS-GEC-Version=" + EdgeToken.SEC_MS_GEC_VERSION;
        Request req = new Request.Builder()
                .url(url)
                .header("Pragma", "no-cache")
                .header("Cache-Control", "no-cache")
                .header("Origin", "chrome-extension://jdiccldimpdaibmpdkjnbmckianbfold")
                .header("User-Agent", UA)
                .header("Accept-Language", "en-US,en;q=0.9")
                .header("Cookie", "muid=" + EdgeToken.muid() + ";")
                .build();

        final CountDownLatch done = new CountDownLatch(1);
        final ByteArrayOutputStream audio = new ByteArrayOutputStream();
        final AtomicReference<String> failure = new AtomicReference<>();

        WebSocketListener listener = new WebSocketListener() {
            @Override public void onOpen(WebSocket ws, Response r) {
                dbg("open");
                java.text.SimpleDateFormat fmt = new java.text.SimpleDateFormat(
                        "EEE MMM dd yyyy HH:mm:ss", java.util.Locale.US);
                fmt.setTimeZone(java.util.TimeZone.getTimeZone("GMT"));
                String ts = fmt.format(new java.util.Date()) + " GMT+0000 (Coordinated Universal Time)";
                ws.send("X-Timestamp:" + ts + "\r\n"
                        + "Content-Type:application/json; charset=utf-8\r\n"
                        + "Path:speech.config\r\n\r\n"
                        + "{\"context\":{\"synthesis\":{\"audio\":{\"metadataoptions\":"
                        + "{\"sentenceBoundaryEnabled\":\"false\",\"wordBoundaryEnabled\":\"false\"},"
                        + "\"outputFormat\":\"" + format + "\"}}}}\r\n");
                String rid = EdgeToken.connectionId();
                ws.send("X-RequestId:" + rid + "\r\n"
                        + "Content-Type:application/ssml+xml\r\n"
                        + "X-Timestamp:" + ts + "Z\r\n"
                        + "Path:ssml\r\n\r\n"
                        + ssml(text, voice, rate, pitch));
            }

            @Override public void onMessage(WebSocket ws, String text) {
                if (text != null) dbg("text: " + text.substring(0, Math.min(160, text.length())).replace("\r\n", " | "));
                if (text != null && text.contains("Path:turn.end")) {
                    ws.close(1000, "done");
                    done.countDown();
                }
            }

            @Override public void onMessage(WebSocket ws, ByteString bytes) {
                byte[] b = bytes.toByteArray();
                if (b.length < 2) return;
                dbg("bin " + b.length);
                int hlen = ((b[0] & 0xFF) << 8) | (b[1] & 0xFF);
                if (hlen + 2 > b.length) return;
                String head = new String(b, 2, hlen, StandardCharsets.UTF_8);
                if (!head.contains("Path:audio")) return;
                synchronized (audio) {
                    audio.write(b, 2 + hlen, b.length - 2 - hlen);
                }
            }

            @Override public void onFailure(WebSocket ws, Throwable t, Response r) {
                dbg("failure " + t + " resp=" + (r != null ? r.code() + " " + r.message() : "-"));
                failure.set(t.getMessage() == null ? t.toString() : t.getMessage());
                done.countDown();
            }

            @Override public void onClosed(WebSocket ws, int code, String reason) {
                dbg("closed " + code + " " + reason);
                done.countDown();
            }
        };

        WebSocket ws = CLIENT.newWebSocket(req, listener);
        try {
            if (!done.await(timeoutSec, TimeUnit.SECONDS)) {
                ws.cancel();
                throw new IOException("timeout waiting for audio");
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            ws.cancel();
            throw new IOException("interrupted");
        }
        byte[] out;
        synchronized (audio) { out = audio.toByteArray(); }
        if (out.length == 0) {
            throw new IOException("no audio received" + (failure.get() != null ? ": " + failure.get() : ""));
        }
        return out;
    }

    /** Voice list JSON straight from the service. */
    public static String voicesJson() throws IOException {
        String url = "https://" + BASE + "/voices/list?trustedclienttoken=" + EdgeToken.TRUSTED_CLIENT_TOKEN;
        Request req = new Request.Builder().url(url)
                .header("User-Agent", UA)
                .header("Accept", "*/*")
                .header("Sec-CH-UA-Mobile", "?0")
                .build();
        try (Response r = CLIENT.newCall(req).execute()) {
            if (!r.isSuccessful() || r.body() == null) throw new IOException("voices HTTP " + r.code());
            return r.body().string();
        }
    }
}
