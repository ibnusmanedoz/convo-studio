package com.kashmoni.convo;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Script reader, identical rules to convo-tts/convogen.py:
 *
 *   # voiceA: en-US-AvaMultilingualNeural     (directives: voiceA/voiceB, rateA/rateB,
 *   # gap: 0.35                                 pitchA/pitchB, gap, lead, tail, master)
 *   A: Hey, you. Are you still at the office?
 *   B (pause=0.8): Close your eyes.          (per-line params: pause, rate, pitch, voice)
 *
 * Lines must start with A: or B: (optionally "Speaker A:"); // starts a comment.
 */
public final class ConvoScript {

    public static final String[] DIR_KEYS = {
            "voiceA", "voiceB", "rateA", "rateB", "pitchA", "pitchB", "gap", "lead", "tail", "master"};

    public static final Map<String, String> DEFAULTS = new LinkedHashMap<>();
    static {
        DEFAULTS.put("voiceA", "en-US-AvaMultilingualNeural");
        DEFAULTS.put("voiceB", "en-US-BrianMultilingualNeural");
        DEFAULTS.put("rateA", "+0%");
        DEFAULTS.put("rateB", "+0%");
        DEFAULTS.put("pitchA", "+0Hz");
        DEFAULTS.put("pitchB", "+0Hz");
        DEFAULTS.put("gap", "0.4");
        DEFAULTS.put("lead", "1.0");
        DEFAULTS.put("tail", "1.0");
        DEFAULTS.put("master", "warm");
    }

    private static final Pattern DIRECTIVE = Pattern.compile("^\\s*#\\s*([A-Za-z][A-Za-z0-9_]*)\\s*:\\s*(.+?)\\s*$");
    private static final Pattern LINE = Pattern.compile(
            "^\\s*(?:speaker\\s*)?(A|B)\\s*(?:\\(([^)]*)\\))?\\s*:\\s*(.+?)\\s*$", Pattern.CASE_INSENSITIVE);
    private static final Pattern TAG = Pattern.compile("^\\s*\\[([^\\]]+)\\]\\s*");

    public static final class Line {
        public String spk;          // "A" or "B"
        public String text;
        public Map<String, String> params = new LinkedHashMap<>();
    }

    public static final class Parsed {
        public Map<String, String> meta = new LinkedHashMap<>();
        public List<Line> lines = new ArrayList<>();
    }

    private ConvoScript() {}

    public static Parsed parse(String script) {
        if (script == null) script = "";
        Parsed out = new Parsed();
        String[] raw = script.split("\\r?\\n", -1);
        for (int i = 0; i < raw.length; i++) {
            String s = raw[i].trim();
            if (s.isEmpty() || s.startsWith("//")) continue;
            if (s.startsWith("#")) {
                Matcher m = DIRECTIVE.matcher(s);
                if (m.matches()) {
                    String key = canonical(m.group(1));
                    out.meta.put(key, m.group(2));
                }
                continue;
            }
            Matcher m = LINE.matcher(s);
            if (!m.matches()) {
                throw new IllegalArgumentException("Line " + (i + 1) + ": cannot read \"" + s
                        + "\"\n  every line must start with A: or B:");
            }
            Line ln = new Line();
            ln.spk = m.group(1).toUpperCase(Locale.US);
            ln.params = parseParams(m.group(2) == null ? "" : m.group(2));
            ln.text = TAG.matcher(m.group(3)).replaceFirst("").trim();
            out.lines.add(ln);
        }
        if (out.lines.isEmpty()) {
            throw new IllegalArgumentException("No A: / B: lines found. Write one line per speaker, e.g.\nA: Hello?\nB: Hi, it's me.");
        }
        return out;
    }

    public static Map<String, String> parseParams(String s) {
        Map<String, String> out = new LinkedHashMap<>();
        for (String part : s.trim().split("[,\\s]+")) {
            if (part.isEmpty()) continue;
            int eq = part.indexOf('=');
            if (eq > 0) {
                out.put(part.substring(0, eq).trim().toLowerCase(Locale.US), part.substring(eq + 1).trim());
            }
        }
        return out;
    }

    private static String canonical(String key) {
        String canon = key.replace("_", "");
        for (String k : DEFAULTS.keySet()) if (canon.equalsIgnoreCase(k)) return k;
        return key;
    }

    /** Prefix every output file starts with, so the three files of one take sort together. */
    public static final String FILE_PREFIX = "KMV_";

    /** File-name safe text: lowercase letters and digits joined by single dashes ("" if nothing is left). */
    public static String slug(String text, int maxLen) {
        if (text == null) return "";
        String s = text.toLowerCase(Locale.US).replaceAll("[^a-z0-9]+", "-")
                .replaceAll("^-+", "").replaceAll("-+$", "");
        if (maxLen > 0 && s.length() > maxLen) {
            s = s.substring(0, maxLen);
            int cut = s.lastIndexOf('-');
            if (cut > maxLen / 2) s = s.substring(0, cut);
            s = s.replaceAll("-+$", "");
        }
        return s;
    }

    /** Voice id reduced to something short and file-safe: us-avamultilingual, phone-en-us-x-sfg-local. */
    public static String voiceSlug(String id) {
        if (id == null) return "";
        String s = id.trim();
        if (s.startsWith("phone:")) return slug("phone-" + s.substring(6), 28);
        s = s.replaceAll("(?i)^en-", "").replaceAll("(?i)Neural$", "");
        return slug(s, 24);
    }

    /**
     * Distinct, self-describing names for one take (mix, speaker A track, speaker B track):
     *
     *   KMV_2026-12-15_0030_lovers-checking-in-after-work_1-MIX_us-ava+us-roger.wav
     *   KMV_2026-12-15_0030_lovers-checking-in-after-work_2-SPEAKER-A_us-ava.wav
     *   KMV_2026-12-15_0030_lovers-checking-in-after-work_3-SPEAKER-B_us-roger.wav
     *
     * stamp is the date+time of the take, e.g. "2026-12-15_0030".
     */
    public static String[] outputNames(String title, String voiceA, String voiceB, String stamp) {
        String st = stamp == null ? "" : stamp.trim().replaceAll("[^0-9A-Za-z_-]", "").replaceAll("-+", "-");
        if (st.isEmpty()) st = "0000-00-00_0000";
        String t = slug(title, 36);
        if (t.isEmpty()) t = "conversation";
        String a = voiceSlug(voiceA);
        String b = voiceSlug(voiceB);
        if (a.isEmpty()) a = "voice-a";
        if (b.isEmpty()) b = "voice-b";
        String base = FILE_PREFIX + st + "_" + t + "_";
        return new String[]{
                base + "1-MIX_" + a + "+" + b + ".wav",
                base + "2-SPEAKER-A_" + a + ".wav",
                base + "3-SPEAKER-B_" + b + ".wav"
        };
    }
}
