package com.kashmoni.convo;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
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
    public static final int MAX_TOKENS = 1000;          // one part (~46 lines) fits with room to spare
    public static final int LINES_PER_PART = 46;         // ~4 minutes of speech per part
    public static final int TIMEOUT_S = 90;

    /** Static, verbatim-identical on every call -> cacheable prefix. Keep it dense; every token is billed. */
    public static final String SYSTEM = String.join("\n",
            "You write spoken two-speaker dialogues for an app that turns scripts into audio. A long dialogue is written in parts: one request per part, each part continues the same conversation.",
            "Output plain text only. No markdown, no code fences, no notes before or after the dialogue.",
            "Format, strictly:",
            "# title: <3-6 word title>",
            "A: <first line>",
            "B: <reply>",
            "...",
            "Rules:",
            "- Every spoken line starts with \"A: \" or \"B: \". One speaker per line. Alternate naturally.",
            "- Start with a \"# title:\" line only when the request says to start the dialogue. Continuation requests get dialogue lines only: no title, no recap, no summary.",
            "- Only the \"# title:\" line may start with #. Add no other directives.",
            "- Write as many lines as the request asks for. Each line 4 to 18 words, short and easy to say out loud.",
            "- Sound like real speech: contractions, quick reactions, follow-up questions, small interruptions, callbacks to earlier details.",
            "- Move the conversation forward in every part: new developments, not repeated small talk.",
            "- Give A and B different rhythm and vocabulary so they are easy to tell apart by ear.",
            "- Use a pause marker when a beat helps, like: A (pause=0.6): I did not expect that.",
            "- A quick reaction can land on top of the other speaker: put a small negative pause on the line before it, like A (pause=-0.2): I told you, the meeting's at nine. then B: Wait, what? The reply then starts a moment before A has finished. Use it only when the next line is a 1-3 word reaction, at most once every 8 lines.",
            "- Let the pace vary: some replies come straight back with no pause marker, some wait a beat.",
            "- No narration, stage directions, emojis or surrounding quotation marks.",
            "- Never mention the request, the line count, the parts, or that this is generated.",
            "- Write in the language of the user's topic."
    );

    /** Parts needed for a target audio length; one part is about 4 minutes of speech. */
    public static int partsForMinutes(int minutes) {
        if (minutes <= 4) return 1;
        int p = (int) Math.round(minutes / 4.0);
        return Math.max(1, Math.min(12, p));
    }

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
        public boolean cancelled;         // writeLong: stopped between parts, script holds what was written
        public int partsDone;             // writeLong: parts that actually came back
        public int humanPasses;           // chunks the "Make it human" second pass successfully rewrote
    }

    public static final class ApiException extends Exception {
        public final int http;
        public ApiException(int http, String msg) {
            super(msg);
            this.http = http;
        }
    }

    // ------------------------------------------------------------------ request

    /** User turn for one part. The system block stays byte-identical; only this text changes. */
    public static String userMessage(String topic, String tone, String notes, int part, int parts, List<String> lastLines) {
        StringBuilder u = new StringBuilder();
        if (parts <= 1) u.append("Start the dialogue and write the whole dialogue in this reply.\n");
        else if (part <= 1) u.append("Start the dialogue: write part 1 of ").append(parts).append(" of a long dialogue.\n");
        else u.append("Continue the same dialogue: write part ").append(part).append(" of ").append(parts)
                .append(". New lines only: no title, no recap, no summary.\n");
        u.append("Topic: ").append(topic == null ? "" : topic.trim());
        if (tone != null && !tone.trim().isEmpty()) u.append("\nTone: ").append(tone.trim()).append('.');
        if (notes != null && !notes.trim().isEmpty()) u.append("\nAlso: ").append(notes.trim());
        u.append("\nLength: ").append(LINES_PER_PART - 4).append(" to ").append(LINES_PER_PART + 4).append(" lines.");
        if (part > 1 && lastLines != null && !lastLines.isEmpty()) {
            u.append("\nLast lines so far:\n");
            for (String l : lastLines) u.append(l).append('\n');
        }
        return u.toString().trim();
    }

    public static String requestBody(String model, String message) {
        return requestBody(model, SYSTEM, message, 0.9);
    }

    public static String requestBody(String model, String system, String message, double temperature) {
        StringBuilder b = new StringBuilder(1024);
        b.append("{\"model\":").append(q(model == null || model.trim().isEmpty() ? DEFAULT_MODEL : model.trim()));
        b.append(",\"messages\":[{\"role\":\"system\",\"content\":").append(q(system));
        b.append("},{\"role\":\"user\",\"content\":").append(q(message)).append("}]");
        b.append(",\"max_tokens\":").append(MAX_TOKENS);
        b.append(",\"temperature\":").append(String.format(Locale.US, "%.2f", temperature));
        b.append(",\"reasoning\":{\"enabled\":false}");   // no paid thinking tokens
        b.append(",\"usage\":{\"include\":true}");          // -> usage.cost in the reply
        b.append('}');
        return b.toString();
    }

    public static String requestBody(String model, String topic, String tone, String notes) {
        return requestBody(model, userMessage(topic, tone, notes, 1, 1, null));
    }

    /** One call. Returns the cleaned script plus tokens and cost. Never retries, never loops. */
    public static Result write(String apiKey, String model, String topic, String tone, String notes) throws IOException, ApiException {
        if (apiKey == null || apiKey.trim().isEmpty()) throw new ApiException(401, "No OpenRouter API key saved.");
        if (topic == null || topic.trim().isEmpty()) throw new ApiException(0, "Type a topic first.");
        return call(apiKey, model, userMessage(topic, tone, notes, 1, 1, null));
    }

    private static Result call(String apiKey, String model, String message) throws IOException, ApiException {
        return call(apiKey, model, SYSTEM, message, 0.9, true);
    }

    /** One HTTP call for any (system, user) pair; failEmpty throws when the reply holds no script line. */
    private static Result call(String apiKey, String model, String system, String message, double temperature,
                               boolean failEmpty) throws IOException, ApiException {
        Request req = new Request.Builder()
                .url(ENDPOINT)
                .header("Authorization", "Bearer " + apiKey.trim())
                .header("Content-Type", "application/json")
                .header("X-Title", "Kash Moni Voices")
                .post(RequestBody.create(requestBody(model, system, message, temperature).getBytes(StandardCharsets.UTF_8),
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
            if (failEmpty && r.script.isEmpty()) throw new ApiException(resp.code(), "The model returned no script.");
            return r;
        }
    }

    /** Called before each part: "Writing part 2 of 8…". */
    public interface PartProgress {
        void update(String message, int part, int parts);
    }

    /**
     * A long dialogue in N small calls. Each call continues from the last lines of the one before.
     * One part = one request, no retries. Cancelling keeps the parts already written.
     */
    public static Result writeLong(String apiKey, String model, String topic, String tone, String notes, int parts,
                                   PartProgress progress, java.util.function.BooleanSupplier cancel, boolean humanize)
            throws IOException, ApiException {
        if (apiKey == null || apiKey.trim().isEmpty()) throw new ApiException(401, "No OpenRouter API key saved.");
        if (topic == null || topic.trim().isEmpty()) throw new ApiException(0, "Type a topic first.");
        parts = Math.max(1, Math.min(12, parts));
        String wanted = model == null || model.trim().isEmpty() ? DEFAULT_MODEL : model.trim();

        Result total = new Result();
        total.model = wanted;
        total.cachedTokens = 0;
        double cost = 0;
        boolean costKnown = true, cancelled = false;
        String title = null;
        List<String> all = new ArrayList<>();
        StringBuilder raw = new StringBuilder();

        for (int p = 1; p <= parts; p++) {
            if (cancel != null && cancel.getAsBoolean()) { cancelled = true; break; }
            if (progress != null) progress.update(p == 1 && parts == 1 ? "Writing…" : "Writing part " + p + " of " + parts + "…", p, parts);
            List<String> last = all.isEmpty() ? null : new ArrayList<>(all.subList(Math.max(0, all.size() - 4), all.size()));
            Result r = call(apiKey, wanted, userMessage(topic, tone, notes, p, parts, last));
            total.partsDone = p;
            raw.append(r.raw).append('\n');
            total.promptTokens += r.promptTokens;
            total.completionTokens += r.completionTokens;
            total.cachedTokens += Math.max(0, r.cachedTokens);
            if (r.costUsd >= 0) cost += r.costUsd; else costKnown = false;
            if (r.model != null && !r.model.isEmpty()) total.model = r.model;
            for (String ln : r.script.split("\n")) {
                String t = ln.trim();
                if (t.isEmpty()) continue;
                if (t.startsWith("#")) {
                    String rest = t.replaceFirst("^#+\\s*", "");
                    if (rest.toLowerCase(Locale.US).startsWith("title") && title == null) {
                        String v = rest.substring(5).replaceFirst("^[\\s:]+", "").trim();
                        if (!v.isEmpty()) title = v;
                    }
                    continue;
                }
                if (t.length() > 3 && (t.startsWith("A") || t.startsWith("B"))) all.add(t);
            }
        }
        if (all.isEmpty()) throw new ApiException(200, "The model returned no dialogue lines.");
        total.costUsd = costKnown ? cost : -1;
        if (humanize && !cancelled) {       // a stopped run must not pay for the second pass
            humanize(total, apiKey, total.model.isEmpty() ? model : total.model, all, progress, cancel);
            if (cancel != null && cancel.getAsBoolean()) cancelled = true;   // stopped between chunks
        }
        StringBuilder sb = new StringBuilder("# title: ").append(title == null || title.isEmpty() ? "Conversation" : title);
        for (String l : all) sb.append('\n').append(l);
        total.script = sb.toString();
        total.raw = raw.toString();
        total.cancelled = cancelled;
        return total;
    }

    // ------------------------------------------------------------------ "Make it human" pass

    /** Lines sent to the second pass per call; two or three small calls make up a normal script. */
    public static final int HUMAN_LINES = 40;

    /** Static and verbatim-identical on every chunk, so it caches too. */
    public static final String HUMAN_SYSTEM = String.join("\n",
            "You are an editor. Below is a numbered stretch of a spoken dialogue between speakers A and B. It was written, not said. Make it sound like people actually talking.",
            "Rewrite every line so it is easier to say out loud: contractions, shorter sentences, the occasional natural filler (well, I mean, look), no written-style phrasing, no stacked clauses.",
            "Keep the same meaning, the same speaker and roughly the same length (about as many words). Keep every name, number and fact exactly as it is.",
            "Keep the line format exactly: <number>. <speaker> [(pause=..)]: <text>. Copy the number, the speaker name and any (pause=..) unchanged from the input line.",
            "Return every numbered line, in order, one per line. No notes, no markdown, no title, no extra lines.");

    /** "12. A (pause=0.6): text" -> 12 | A | text */
    private static final Pattern HUMAN_LINE = Pattern.compile(
            "^\\s*(\\d{1,4})\\s*[.):]\\s*(?:speaker\\s*)?(A|B)\\b\\s*(?:\\([^)]*\\))?\\s*[:\\-\\u2014]?\\s*(.+?)\\s*$",
            Pattern.CASE_INSENSITIVE);
    /** The part kept verbatim: "A (pause=0.6): " */
    private static final Pattern HUMAN_PREFIX = Pattern.compile(
            "^\\s*(?:speaker\\s*)?(A|B)\\b\\s*(?:\\([^)]*\\))?\\s*[:\\-\\u2014]?\\s*", Pattern.CASE_INSENSITIVE);

    /**
     * Second pass over the finished lines: the model rewrites each chunk to sound spoken. The
     * speaker, the pause params and the order of the lines never change; a line that comes back
     * broken, empty or wildly longer or shorter keeps its first version, and a chunk whose request
     * fails is simply left as written. The script only gets better, never lost. Never throws.
     */
    public static void humanize(Result total, String apiKey, String model, List<String> lines,
                                PartProgress progress, java.util.function.BooleanSupplier cancel) {
        int chunks = (lines.size() + HUMAN_LINES - 1) / HUMAN_LINES;
        for (int c = 0; c < chunks; c++) {
            if (cancel != null && cancel.getAsBoolean()) return;
            int from = c * HUMAN_LINES, to = Math.min(lines.size(), from + HUMAN_LINES);
            if (progress != null) progress.update("Making it sound human (" + (c + 1) + " of " + chunks + ")…", c + 1, chunks);
            StringBuilder u = new StringBuilder();
            for (int i = from; i < to; i++) u.append(i - from + 1).append(". ").append(lines.get(i)).append('\n');
            try {
                Result r = call(apiKey, model, HUMAN_SYSTEM, u.toString(), 0.7, false);
                total.promptTokens += r.promptTokens;
                total.completionTokens += r.completionTokens;
                total.cachedTokens += Math.max(0, r.cachedTokens);
                if (r.costUsd >= 0) {
                    if (total.costUsd >= 0) total.costUsd += r.costUsd;
                } else {
                    total.costUsd = -1;
                }
                List<String> next = applyHuman(lines.subList(from, to), r.raw);
                for (int i = 0; i < next.size(); i++) lines.set(from + i, next.get(i));
                total.humanPasses++;
            } catch (Exception e) {
                // keep the lines of this chunk exactly as first written
            }
        }
    }

    /** Applies the model's rewritten lines to the originals. Pure, no network: easy to test. */
    static List<String> applyHuman(List<String> orig, String reply) {
        List<String> out = new ArrayList<>(orig);
        int n = orig.size();
        Map<Integer, String> got = new HashMap<>();
        if (reply != null) {
            for (String rawLn : reply.replace("```", "\n").split("\n")) {
                Matcher m = HUMAN_LINE.matcher(rawLn.trim());
                if (!m.matches()) continue;
                int idx;
                try { idx = Integer.parseInt(m.group(1)); } catch (Exception e) { continue; }
                if (idx < 1 || idx > n || got.containsKey(idx)) continue;
                if (!m.group(2).equalsIgnoreCase(speakerOf(orig.get(idx - 1)))) continue;
                got.put(idx, m.group(3));
            }
            if (got.isEmpty()) {          // the model dropped the numbers: accept positionally if the count matches
                List<String> pos = new ArrayList<>();
                for (String rawLn : reply.replace("```", "\n").split("\n")) {
                    String t = rawLn.trim();
                    Matcher m = HUMAN_PREFIX.matcher(t);
                    if (t.isEmpty() || !m.find()) continue;
                    String sp = m.group(1).toUpperCase(Locale.US);
                    if (sp.equals("A") || sp.equals("B")) pos.add(sp + "\u0001" + t.substring(m.end()));
                }
                if (pos.size() != n) return out;
                for (int i = 0; i < n; i++) {
                    String[] kv = pos.get(i).split("\u0001", 2);
                    if (!kv[0].equalsIgnoreCase(speakerOf(orig.get(i)))) return out;   // out of step: trust nothing
                    got.put(i + 1, kv[1]);
                }
            }
        }
        for (Map.Entry<Integer, String> e : got.entrySet()) {
            String o = orig.get(e.getKey() - 1);
            String text = e.getValue().trim().replaceAll("^[\"\\u201c]+|[\"\\u201d]+$", "").trim();
            Matcher pm = HUMAN_PREFIX.matcher(o);
            if (!pm.find()) continue;
            String oldText = o.substring(pm.end());
            if (!plausible(oldText, text)) continue;
            out.set(e.getKey() - 1, o.substring(0, pm.end()) + text);
        }
        return out;
    }

    static String speakerOf(String line) {
        Matcher pm = HUMAN_PREFIX.matcher(line == null ? "" : line);
        return pm.find() ? pm.group(1).toUpperCase(Locale.US) : "";
    }

    static String textOf(String line) {
        Matcher pm = HUMAN_PREFIX.matcher(line == null ? "" : line);
        return pm.find() ? line.substring(pm.end()) : (line == null ? "" : line);
    }

    /** Is a rewritten line acceptable? Same speaker and beat, still a spoken line, same facts. */
    static boolean plausible(String oldText, String newText) {
        if (newText == null) return false;
        String t = newText.trim();
        if (t.length() < 2) return false;
        for (char ch : new char[] { '\n', '#', '[', ']', '*', '(', ')', '|' }) if (t.indexOf(ch) >= 0) return false;
        int ow = wordCount(oldText), nw = wordCount(t);
        if (nw < 1) return false;
        if (nw > Math.max(ow + 5, (int) Math.ceil(ow * 1.6))) return false;
        if (nw < Math.max(1, ow / 2)) return false;
        double ratio = t.length() / (double) Math.max(8, oldText == null ? 0 : oldText.trim().length());
        if (ratio < 0.5 || ratio > 1.6) return false;
        Matcher d = Pattern.compile("\\d[\\d.,]*").matcher(oldText == null ? "" : oldText);
        while (d.find()) if (!t.contains(d.group())) return false;
        return true;
    }

    static int wordCount(String s) {
        int n = 0;
        if (s == null) return 0;
        for (String tok : s.trim().split("\\s+")) {
            for (int i = 0; i < tok.length(); i++) if (Character.isLetterOrDigit(tok.charAt(i))) { n++; break; }
        }
        return n;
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
