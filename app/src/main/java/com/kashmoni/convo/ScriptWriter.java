package com.kashmoni.convo;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;
import okhttp3.ResponseBody;

/**
 * Writes a two-speaker script with one OpenRouter chat completion (DeepSeek by default).
 * Pure Java + OkHttp, so the exact same code runs on the phone and in jvmtest/.
 *
 * Cost design (one tap = one small call, nothing runs in the background):
 *  - SYSTEM is a compile-time constant and the topic goes in the USER message, so every
 *    request starts with the identical token prefix and OpenRouter's prompt cache can bill
 *    it at the cached rate (DeepSeek caches prefixes >= 64 tokens automatically).
 *  - No chat history: previous scripts are never sent back.
 *  - max_tokens is capped (MAX_TOKENS) and thinking is switched off, so output can't balloon.
 *  - usage.include=true makes OpenRouter return the exact cost in USD for this one call.
 */
public final class ScriptWriter {

    public static final String ENDPOINT = "https://openrouter.ai/api/v1/chat/completions";
    public static final String DEFAULT_MODEL = "deepseek/deepseek-v4-flash";
    public static final int MAX_TOKENS = 800;
    public static final int TIMEOUT_S = 60;

    /** Static, verbatim-identical on every call -> cacheable prefix. Keep it dense; every token is billed. */
    public static final String SYSTEM = String.join("\n",
            "You write spoken two-speaker dialogues for an app that turns scripts into audio.",
            "Output plain text only. No markdown, no code fences, no notes before or after the dialogue.",
            "Format, strictly:",
            "# title: <3-6 word title>",
            "A: <first line>",
            "B: <reply>",
            "...",
            "Rules:",
            "- Every spoken line starts with \"A: \" or \"B: \". One speaker per line. Alternate naturally.",
            "- Only the \"# title:\" line may start with #. Add no other directives.",
            "- 12 to 16 lines. Each line 5 to 20 words, short and easy to say out loud.",
            "- Sound like real speech: contractions, quick reactions, follow-up questions, small interruptions.",
            "- Give A and B different rhythm and vocabulary so they are easy to tell apart by ear.",
            "- Use a pause marker when a beat helps, like: A (pause=0.6): I did not expect that.",
            "- No narration, stage directions, emojis or surrounding quotation marks.",
            "- Write in the language of the user's topic."
    );

    /** Same line shape ConvoScript accepts: [Speaker] A|B [(pause=..)] : text */
    private static final Pattern LINE = Pattern.compile("^\\s*(?:speaker\\s*)?(A|B)\\b\\s*(\\([^)]*\\))?\\s*[:\\-\u2014)]?\\s*(.+)$", Pattern.CASE_INSENSITIVE);

    private static final OkHttpClient CLIENT = new OkHttpClient.Builder()
            .connectTimeout(TIMEOUT_S, java.util.concurrent.TimeUnit.SECONDS)
            .readTimeout(TIMEOUT_S, java.util.concurrent.TimeUnit.SECONDS)
            .writeTimeout(TIMEOUT_S, java.util.concurrent.TimeUnit.SECONDS)
            .build();

    private ScriptWriter() {}

    /** What one call produced and what it cost. */
    public static final class Result {
        public String script = "";        // cleaned, ready for the editor
        public String raw = "";           // exactly what the model returned
        public int promptTokens;
        public int completionTokens;
        public int cachedTokens;
        public double costUsd;            // from usage.cost, or a fallback estimate; -1 if unknown
        public String model = "";
    }

    public static final class ApiException extends Exception {
        public final int http;
        public ApiException(int http, String msg) {
            super(msg);
            this.http = http;
        }
    }

    // ------------------------------------------------------------------ request

    public static String requestBody(String model, String topic, String tone, String notes) {
        StringBuilder user = new StringBuilder("Write the dialogue.\nTopic: ").append(topic.trim());
        if (tone != null && !tone.trim().isEmpty()) user.append("\nTone: ").append(tone.trim()).append('.');
        if (notes != null && !notes.trim().isEmpty()) user.append("\nAlso: ").append(notes.trim());

        StringBuilder b = new StringBuilder(1024);
        b.append("{\"model\":").append(q(model == null || model.trim().isEmpty() ? DEFAULT_MODEL : model.trim()));
        b.append(",\"messages\":[{\"role\":\"system\",\"content\":").append(q(SYSTEM));
        b.append("},{\"role\":\"user\",\"content\":").append(q(user.toString())).append("}]");
        b.append(",\"max_tokens\":").append(MAX_TOKENS);
        b.append(",\"temperature\":0.9");
        b.append(",\"reasoning\":{\"enabled\":false}");   // no paid thinking tokens
        b.append(",\"usage\":{\"include\":true}");          // -> usage.cost in the reply
        b.append('}');
        return b.toString();
    }

    /** One call. Returns the cleaned script plus tokens and cost. Never retries, never loops. */
    public static Result write(String apiKey, String model, String topic, String tone, String notes) throws IOException, ApiException {
        if (apiKey == null || apiKey.trim().isEmpty()) throw new ApiException(401, "No OpenRouter API key saved.");
        if (topic == null || topic.trim().isEmpty()) throw new ApiException(0, "Type a topic first.");

        Request req = new Request.Builder()
                .url(ENDPOINT)
                .header("Authorization", "Bearer " + apiKey.trim())
                .header("Content-Type", "application/json")
                .header("X-Title", "Kash Moni Voices")
                .post(RequestBody.create(requestBody(model, topic, tone, notes).getBytes(StandardCharsets.UTF_8),
                        MediaType.parse("application/json; charset=utf-8")))
                .build();

        try (Response resp = CLIENT.newCall(req).execute()) {
            ResponseBody body = resp.body();
            String json = body == null ? "" : body.string();
            if (!resp.isSuccessful()) {
                String msg = jsonString(json, "message");
                if (msg == null || msg.isEmpty()) msg = "HTTP " + resp.code();
                throw new ApiException(resp.code(), msg);
            }
            Result r = parse(json);
            if (r.script.isEmpty()) throw new ApiException(resp.code(), "The model returned no script.");
            return r;
        }
    }

    // ------------------------------------------------------------------ parsing

    public static Result parse(String json) {
        Result r = new Result();
        r.raw = nullToEmpty(jsonString(json, "content"));
        r.script = clean(r.raw);
        r.model = nullToEmpty(jsonString(json, "model"));
        r.promptTokens = (int) number(json, "prompt_tokens");
        r.completionTokens = (int) number(json, "completion_tokens");
        r.cachedTokens = -1;
        // usage.prompt_tokens_details.cached_tokens
        double pt = jsonNumberBlock(json, "prompt_tokens_details", "cached_tokens");
        if (pt >= 0) r.cachedTokens = (int) pt;
        double cost = number(json, "cost");
        if (cost >= 0) r.costUsd = cost;
        else r.costUsd = estimateCost(r.model, r.promptTokens, r.completionTokens);
        return r;
    }

    /** Rugged clean-up: drop fences, keep only #/A:/B: lines, fix sloppy prefixes. */
    public static String clean(String raw) {
        if (raw == null) return "";
        String s = raw.replace("\r\n", "\n").replace("\r", "\n").replace("```", "\n");
        String title = null;
        List<String> lines = new ArrayList<>();
        for (String ln : s.split("\n")) {
            String t = ln.trim();
            if (t.isEmpty()) continue;
            String up = t.toUpperCase(Locale.US);
            if (up.startsWith("#")) {
                String rest = t.replaceFirst("^#+\\s*", "");
                if (rest.toLowerCase(Locale.US).startsWith("title")) {
                    String v = rest.substring(5).replaceFirst("^[\\s:]+", "").trim();
                    if (!v.isEmpty() && title == null) title = v;
                }
                continue; // no other directive is wanted from the model
            }
            // "Speaker A:", "A :", "A -", "A (pause=0.6):" all become the app's own line form
            Matcher m = LINE.matcher(t);
            if (!m.matches()) continue;
            String who = m.group(1).toUpperCase(Locale.US);
            String params = m.group(2) == null ? "" : m.group(2);
            String rest = m.group(3).trim();
            if (rest.isEmpty()) continue;
            lines.add(who + (params.isEmpty() ? "" : " " + params) + ": " + rest);
        }
        if (lines.isEmpty()) return "";
        StringBuilder sb = new StringBuilder("# title: ").append(title == null || title.isEmpty() ? "Conversation" : title);
        for (String l : lines) sb.append('\n').append(l);
        return sb.toString();
    }

    /** Rough pre-call ceiling shown in the UI, USD. Uses max output tokens, so it is never low. */
    public static double estimateCost(String model, int promptTokens, int completionTokens) {
        double[] p = price(model);
        if (p == null) return -1;
        return promptTokens / 1e6 * p[0] + completionTokens / 1e6 * p[1];
    }

    /** Price list of common models, USD per million tokens. null = unknown (cost stays -1). */
    public static double[] price(String model) {
        String id = model == null ? "" : model.trim().toLowerCase(Locale.US);
        if (id.startsWith("deepseek/deepseek-v4-flash-0731")) return new double[]{0.06, 0.18};
        if (id.startsWith("deepseek/deepseek-v4-flash")) return new double[]{0.09, 0.18};
        if (id.startsWith("deepseek/deepseek-v4.1-flash-1017")) return new double[]{0.03, 0.26};
        if (id.startsWith("deepseek/deepseek-v4.1-flash-1214")) return new double[]{0.10, 0.40};
        if (id.startsWith("deepseek/deepseek-v4.1-flash")) return new double[]{0.10, 0.48};
        if (id.startsWith("deepseek/deepseek-v4-pro")) return new double[]{0.75, 1.56};
        if (id.startsWith("deepseek/deepseek-v3.2")) return new double[]{0.28, 0.42};
        if (id.startsWith("deepseek/deepseek-chat")) return new double[]{0.32, 0.89};
        return null;
    }

    // ------------------------------------------------------------------ tiny JSON helpers

    static String q(String s) {
        StringBuilder b = new StringBuilder(s.length() + 16).append('"');
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '"': b.append("\\\""); break;
                case '\\': b.append("\\\\"); break;
                case '\n': b.append("\\n"); break;
                case '\r': b.append("\\r"); break;
                case '\t': b.append("\\t"); break;
                default:
                    if (c < 0x20) b.append(String.format(Locale.US, "\\u%04x", (int) c));
                    else b.append(c);
            }
        }
        return b.append('"').toString();
    }

    /** First string value of "key" anywhere in the JSON. Escapes handled. null if missing. */
    public static String jsonString(String json, String key) {
        if (json == null) return null;
        String k = "\"" + key + "\"";
        int at = json.indexOf(k);
        if (at < 0) return null;
        int i = json.indexOf(':', at + k.length());
        if (i < 0) return null;
        i++;
        while (i < json.length() && Character.isWhitespace(json.charAt(i))) i++;
        if (i >= json.length() || json.charAt(i) != '"') return null;
        StringBuilder b = new StringBuilder();
        i++;
        while (i < json.length()) {
            char c = json.charAt(i++);
            if (c == '"') return b.toString();
            if (c != '\\') { b.append(c); continue; }
            if (i >= json.length()) break;
            char e = json.charAt(i++);
            switch (e) {
                case 'n': b.append('\n'); break;
                case 'r': b.append('\r'); break;
                case 't': b.append('\t'); break;
                case 'b': b.append('\b'); break;
                case 'f': b.append('\f'); break;
                case 'u':
                    try {
                        b.append((char) Integer.parseInt(json.substring(i, i + 4), 16));
                        i += 4;
                    } catch (Exception ex) { /* leave it out */ }
                    break;
                default: b.append(e);
            }
        }
        return b.toString();
    }

    /** First numeric value of "key" in the JSON; -1 when missing. */
    static double number(String json, String key) {
        if (json == null) return -1;
        String k = "\"" + key + "\"";
        int at = json.indexOf(k);
        if (at < 0) return -1;
        int i = json.indexOf(':', at + k.length());
        if (i < 0) return -1;
        i++;
        while (i < json.length() && Character.isWhitespace(json.charAt(i))) i++;
        int st = i;
        while (i < json.length()) {
            char c = json.charAt(i);
            if ((c >= '0' && c <= '9') || c == '.' || c == '-' || c == '+' || c == 'e' || c == 'E') i++;
            else break;
        }
        try {
            return Double.parseDouble(json.substring(st, i));
        } catch (Exception ex) {
            return -1;
        }
    }

    /** number of "inner" inside the object of "outer", e.g. usage.prompt_tokens_details.cached_tokens. */
    static double jsonNumberBlock(String json, String outer, String inner) {
        if (json == null) return -1;
        String k = "\"" + outer + "\"";
        int at = json.indexOf(k);
        if (at < 0) return -1;
        int open = json.indexOf('{', at + k.length());
        if (open < 0) return -1;
        int close = json.indexOf('}', open);
        if (close < 0) return -1;
        return number(json.substring(open, close + 1), inner);
    }

    private static String nullToEmpty(String s) { return s == null ? "" : s; }
}
