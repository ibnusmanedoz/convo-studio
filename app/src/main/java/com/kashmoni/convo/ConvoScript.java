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
}
