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
 *   A: Wait... pause0.6 Let me check.        (pause marker in the text -> real silence, never spoken)
 *
 * Lines must start with A: or B: (optionally "Speaker A:"); // starts a comment.
 */
public final class ConvoScript {

    public static final String[] DIR_KEYS = {
            "voiceA", "voiceB", "rateA", "rateB", "pitchA", "pitchB", "gap", "lead", "tail", "master", "natural"};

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
        DEFAULTS.put("natural", "off");
    }

    private static final Pattern DIRECTIVE = Pattern.compile("^\\s*#\\s*([A-Za-z][A-Za-z0-9_]*)\\s*:\\s*(.+?)\\s*$");
    private static final Pattern LINE = Pattern.compile(
            "^\\s*(?:speaker\\s*)?(A|B)\\s*(?:\\(([^)]*)\\))?\\s*:\\s*(.+?)\\s*$", Pattern.CASE_INSENSITIVE);
    private static final Pattern TAG = Pattern.compile("^\\s*\\[([^\\]]+)\\]\\s*");
    /**
     * Pause marker written inside the spoken text: pause0.3, pause=0.3, pause: 0.3, optionally
     * wrapped in [ ] or ( ) and optionally with an "s" suffix, and in brackets as its own line
     * ([pause0.3]). The marker is cut out of the text (never spoken) and turns into real silence
     * of that many seconds. A plain "pause 3 seconds" in prose is left alone: the digit must
     * touch "pause" or follow = or :.
     */
    private static final Pattern INLINE_PAUSE = Pattern.compile(
            "(?i)(?:\\[|\\(\\s*)?\\bpause(?![a-z])(?:\\s*[=:]\\s*|(?=\\d))(\\d+(?:\\.\\d+)?)(?:\\s*(?:s(?![a-z0-9])|sec(?:ond)?s?\\b))?\\s*(?:\\]|\\))?");
    /** Same marker written as a leading [pause0.3] tag (which the tag stripper would otherwise drop). */
    private static final Pattern TAG_PAUSE = Pattern.compile(
            "(?i)^pause(?![a-z])(?:\\s*[=:]\\s*|(?=\\d))\\d+(?:\\.\\d+)?\\s*s?$");

    public static final class Line {
        public String spk;          // "A" or "B"
        public String text;
        public Map<String, String> params = new LinkedHashMap<>();
    }

    public static final class Parsed {
        public Map<String, String> meta = new LinkedHashMap<>();
        public List<Line> lines = new ArrayList<>();
        /** Extra silence (seconds) still to be added to the pause of the line with the same index. */
        final List<Double> extras = new ArrayList<>();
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
            String body = m.group(3).trim();
            Matcher tm = TAG.matcher(body);
            if (tm.find()) {
                String tag = tm.group(1).trim();
                String rest = body.substring(tm.end());
                // [pause0.3] at the start of a line is a pause, not a directive: keep it in the text
                body = TAG_PAUSE.matcher(tag).matches() ? tag + " " + rest : rest;
            }
            ln.text = body.trim();
            addLine(out, ln);
        }
        applyPauseExtras(out);
        if (out.lines.isEmpty()) {
            throw new IllegalArgumentException("No A: / B: lines found. Write one line per speaker, e.g.\nA: Hello?\nB: Hi, it's me.");
        }
        return out;
    }

    /**
     * Adds one script line to out. If its text contains pause markers, the text is cut at every
     * marker and each spoken piece becomes its own line (same speaker and params) with the
     * marker's seconds as its pause. A marker with nothing to say before it (a pause-only line
     * like "A: pause0.5") adds its seconds to the pause after the previous line instead.
     */
    private static void addLine(Parsed out, Line ln) {
        Matcher pm = INLINE_PAUSE.matcher(ln.text == null ? "" : ln.text);
        if (!pm.find()) {
            out.lines.add(ln);
            out.extras.add(0.0);
            return;
        }
        int pos = 0;
        double pending = 0;
        int first = out.lines.size();   // first line this call emits
        do {
            String piece = trimPiece(ln.text.substring(pos, pm.start()));
            double sec = parseSec(pm.group(1));
            pos = pm.end();
            if (piece.isEmpty()) { pending += sec; continue; }
            if (pending > 0) {
                if (!out.lines.isEmpty()) out.extras.set(out.lines.size() - 1, out.extras.get(out.lines.size() - 1) + pending);
                pending = 0;
            }
            Line sub = new Line();
            sub.spk = ln.spk;
            sub.text = piece;
            sub.params = new LinkedHashMap<>(ln.params);
            sub.params.put("pause", fmtSec(sec));
            out.lines.add(sub);
            out.extras.add(0.0);
        } while (pm.find());
        if (pending > 0 && !out.lines.isEmpty()) {
            out.extras.set(out.lines.size() - 1, out.extras.get(out.lines.size() - 1) + pending);
            pending = 0;
        }
        String tail = trimPiece(ln.text.substring(pos));
        if (!tail.isEmpty()) {
            Line sub = new Line();
            sub.spk = ln.spk;
            sub.text = tail;
            sub.params = new LinkedHashMap<>(ln.params);   // keeps the line's own (pause=…), if any
            out.lines.add(sub);
            out.extras.add(0.0);
            return;
        }
        // the line ended on a marker: its seconds are the last pause, so add the line's own
        // (pause=…) value on top of it
        int lastIdx = out.lines.size() - 1;
        if (lastIdx >= first && ln.params.containsKey("pause")) {
            double sec = parseSec(ln.params.get("pause")) + parseSec(out.lines.get(lastIdx).params.get("pause"));
            out.lines.get(lastIdx).params.put("pause", fmtSec(sec));
        }
    }

    /** Pause-only markers collected while reading add to the pause after their line (on top of gap). */
    private static void applyPauseExtras(Parsed out) {
        double gap = parseSecOrDefault(out.meta.get("gap"), 0.4);
        for (int i = 0; i < out.lines.size(); i++) {
            double extra = out.extras.get(i);
            if (extra <= 0) continue;
            Line ln = out.lines.get(i);
            double base = ln.params.containsKey("pause") ? parseSecOrDefault(ln.params.get("pause"), gap) : gap;
            ln.params.put("pause", fmtSec(base + extra));
        }
    }

    /** Cut a text piece at a pause marker and tidy the punctuation left hanging at the cut. */
    private static String trimPiece(String s) {
        s = s.trim().replaceAll("\\s+", " ");
        s = s.replaceAll("^[,;:]+\\s*", "").replaceAll("\\s*[,;:]+$", "");
        return s.trim();
    }

    private static double parseSec(String s) {
        try {
            double v = Double.parseDouble(s.trim());
            return Math.max(MIN_PAUSE, Math.min(v, 30));   // negative = overlap
        } catch (Exception e) {
            return 0;
        }
    }

    /** Lowest pause (s): a negative value is an overlap, capped at the engine's 1 second limit. */
    static final double MIN_PAUSE = -1.0;

    private static double parseSecOrDefault(String s, double def) {
        if (s == null) return def;
        try {
            double v = Double.parseDouble(s.trim());
            return Math.max(MIN_PAUSE, Math.min(v, 60));
        } catch (Exception e) {
            return def;
        }
    }

    static String fmtSec(double v) {
        if (v == Math.rint(v)) return String.format(Locale.US, "%.1f", v);
        String s = String.format(Locale.US, "%.3f", v);
        while (s.endsWith("0")) s = s.substring(0, s.length() - 1);
        return s;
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
