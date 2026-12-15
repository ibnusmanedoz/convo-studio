package com.kashmoni.convo;

import java.util.*;

/** Offline checks for natural timing, overlaps and the "Make it human" pass. Not part of the app. */
public class NaturalTest {
    static int fails = 0;
    static void ok(boolean c, String what) {
        System.out.println((c ? "PASS " : "FAIL ") + what);
        if (!c) fails++;
    }

    public static void main(String[] a) {
        // ---- 1. script parsing: negative pauses and the natural directive
        String sc = "A: So I told him, the meeting's at nine, and he just stared at me.\n"
            + "B: Wait, what?\n"
            + "A: Yeah, exactly.\n"
            + "B: pause0.2 I mean, I thought it was at ten.\n"
            + "A (pause=-0.3): It was.\n"
            + "A: But they moved it.\n"
            + "B: Mm-hm.";
        ConvoScript.Parsed p = ConvoScript.parse(sc);
        ok(p.lines.get(4).params.containsKey("pause") && Math.abs(Float.parseFloat(p.lines.get(4).params.get("pause")) + 0.3f) < 1e-6,
                "per-line negative pause parsed: " + p.lines.get(4).params);
        // a negative written inline is not a pause marker: the words stay in the spoken text
        ConvoScript.Parsed neg = ConvoScript.parse("B: pause-0.25 I mean, ten.");
        ok(neg.lines.size() == 1 && neg.lines.get(0).text.equals("pause-0.25 I mean, ten.") && neg.lines.get(0).params.isEmpty(),
                "inline negative pause left as text");
        // a huge negative per-line pause is clamped to -1.0 s by the engine
        ConvoScript.Parsed big = ConvoScript.parse("A (pause=-9): One two three.\nB: Four five six.");
        Map<String, String> c0 = new HashMap<>(); c0.put("voiceA", "a"); c0.put("voiceB", "b");
        List<ConvoEngine.Cue> b0 = ConvoEngine.layout(big.lines, new float[]{3f, 3f}, c0, 0.4f, false, 1.0f);
        ok(Math.abs(b0.get(0).pauseAfter + 1.0f) < 1e-4f, "huge negative pause clamped to -1.0: " + b0.get(0).pauseAfter);
        ok(ConvoScript.parse("A (pause=-1.0): x").lines.get(0).params.get("pause") != null, "exactly -1.0 accepted");

        // ---- 2. layout: off = strict turn taking, natural = varied gaps + overlaps
        Map<String, String> cfg = new HashMap<>();
        cfg.put("voiceA", "a"); cfg.put("voiceB", "b");
        float[] durs = new float[p.lines.size()];
        for (int i = 0; i < durs.length; i++) durs[i] = 1.0f + 0.5f * (i % 3);
        float totalOff = 0, totalOn = 0;
        for (boolean nat : new boolean[]{false, true}) {
            List<ConvoEngine.Cue> cues = ConvoEngine.layout(p.lines, durs, cfg, 0.4f, nat, 1.0f);
            float tot = ConvoEngine.totalOf(cues, 1.0f);
            if (nat) totalOn = tot; else totalOff = tot;
            boolean noOverlap = true;
            for (int i = 1; i < cues.size(); i++) if (cues.get(i).start < cues.get(i - 1).end - 1e-4f) noOverlap = false;
            ok(nat != noOverlap, nat ? "natural: overlap present" : "off: strictly one at a time");
            // the explicit (pause=-0.3) on line 5 is an overlap only in natural mode? no: it is honoured both ways
            for (ConvoEngine.Cue c : cues) if (c.index == 5) ok(Math.abs(c.pauseAfter + 0.3f) < 0.001f, "explicit overlap kept (" + nat + ")");
        }
        ok(totalOn < totalOff, "natural is shorter (" + totalOn + " < " + totalOff + ")");
        List<ConvoEngine.Cue> cuesOn = ConvoEngine.layout(p.lines, durs, cfg, 0.4f, true, 1.0f);
        ok(ConvoEngine.naturalNote(true, cuesOn).toLowerCase(Locale.US).contains("natural"), "natural note shown when on");
        ok(!ConvoEngine.naturalNote(false, cuesOn).toLowerCase(Locale.US).contains("natural timing"), "no natural note when off");

        // same speaker never talks over himself
        ConvoScript.Parsed same = ConvoScript.parse("A: One two three four five.\nA (pause=-0.8): Six seven.");
        Map<String, String> c2 = new HashMap<>(); c2.put("voiceA", "a"); c2.put("voiceB", "b");
        List<ConvoEngine.Cue> sc2 = ConvoEngine.layout(same.lines, new float[]{2f, 2f}, c2, 0.4f, true, 1.0f);
        ok(sc2.get(1).start >= sc2.get(0).end + 0.019f, "same-speaker overlap clamped (" + sc2.get(1).start + " vs " + sc2.get(0).end + ")");

        // default gap fills the lines that have no pause param at all
        ConvoScript.Parsed bare = ConvoScript.parse("A: One two three four.\nB: Wait, what?\nA: Five six seven eight.");
        Map<String, String> c3 = new HashMap<>(); c3.put("voiceA", "a"); c3.put("voiceB", "b");
        List<ConvoEngine.Cue> b3 = ConvoEngine.layout(bare.lines, new float[]{2f, 1f, 2f}, c3, 0.4f, true, 1.0f);
        ok(b3.get(0).pauseAfter < 0f && b3.get(0).pauseAfter > -1f, "2-word reaction overlaps the long line: " + b3.get(0).pauseAfter);
        ok(b3.get(1).pauseAfter > 0f, "short line -> normal gap after it: " + b3.get(1).pauseAfter);
        // deterministic: same script, same result
        List<ConvoEngine.Cue> b3b = ConvoEngine.layout(bare.lines, new float[]{2f, 1f, 2f}, c3, 0.4f, true, 1.0f);
        ok(Math.abs(b3.get(0).pauseAfter - b3b.get(0).pauseAfter) < 1e-6f, "natural gaps are deterministic");

        // ---- 3. loudness: short reactions sit softer in natural mode, everything else unchanged
        float[] tone = new float[24000];
        for (int i = 0; i < tone.length; i++) tone[i] = (float) (0.3 * Math.sin(i * 0.05));
        float[] lng = Dsp.levelLine(tone.clone(), true, 8);
        float[] lngOff = Dsp.levelLine(tone.clone(), false, 8);
        ok(Arrays.equals(lng, lngOff), "long line levelled the same with natural on or off");
        float[] reactOn = Dsp.levelLine(tone.clone(), true, 2);
        float[] reactOff = Dsp.levelLine(tone.clone(), false, 2);
        ok(Arrays.equals(reactOff, lngOff), "one-word line = normal loudness when natural off");
        ok(rms(reactOn) < rms(lngOff) * 0.95f, "reaction softer when natural on (" + rms(reactOn) + " < " + rms(lngOff) + ")");

        // ---- 4. "Make it human" helpers (pure parts)
        List<String> orig = Arrays.asList("A: I am going to tell him the meeting is at nine.", "B (pause=-0.2): Wait, what?", "A: Yeah, nine.");
        String reply = "1. A: I'm gonna tell him the meeting's at nine.\n"
            + "2. B (pause=-0.2): Wait, what?\n"
            + "3. A: Yeah. Nine.";
        List<String> after = ScriptWriter.applyHuman(orig, reply);
        ok(after.get(0).equals("A: I'm gonna tell him the meeting's at nine."), "rewrite applied: " + after.get(0));
        ok(after.get(1).equals("B (pause=-0.2): Wait, what?"), "pause param kept verbatim: " + after.get(1));
        ok(ScriptWriter.applyHuman(orig, "garbage, no lines here").equals(orig), "junk reply leaves the lines untouched");
        ok(ScriptWriter.applyHuman(orig, "1. B: Wait, what?\n2. A: sorry").get(0).equals(orig.get(0)), "speaker mismatch rejected");
        ok(ScriptWriter.applyHuman(orig, "1. A: Nine.\n2. B: Wait.\n3. A: Yeah.").equals(orig), "wildly shortened lines rejected");
        ok(!ScriptWriter.plausible("The meeting is at 9.", "The meeting is at 10."), "changed number rejected");
        ok(ScriptWriter.plausible("The meeting is at nine.", "The meeting's at nine."), "plausible contraction accepted");
        ok(!ScriptWriter.plausible("The meeting is at nine.", "(laughs)"), "stage direction rejected");
        ok(ScriptWriter.speakerOf("B (pause=-0.2): Wait") .equals("B") && ScriptWriter.textOf("B (pause=-0.2): Wait").equals("Wait"), "speaker/text split");

        // ---- 5. prompts
        String body = ScriptWriter.requestBody(null, "two friends arguing about a flat tyre", "warm, playful", null);
        ok(body.contains("pause=-0.2") && body.contains("line before it"), "writer prompt has the overlap rule");
        ok(ScriptWriter.HUMAN_SYSTEM.contains("Keep the same meaning") && ScriptWriter.HUMAN_SYSTEM.contains("No notes, no markdown"),
                "human prompt keeps facts and format");
        ok(ScriptWriter.HUMAN_LINES == 40 && ScriptWriter.HUMAN_LINES < ScriptWriter.LINES_PER_PART, "human chunks smaller than a part");
        ScriptWriter.Result r = new ScriptWriter.Result();
        ok(r.humanPasses == 0, "Result.humanPasses starts at 0");

        System.out.println(fails == 0 ? "ALL PASS" : fails + " FAILED");
        if (fails > 0) System.exit(1);
    }

    static double rms(float[] x) {
        double s = 0;
        for (float v : x) s += v * v;
        return Math.sqrt(s / Math.max(1, x.length));
    }
}
