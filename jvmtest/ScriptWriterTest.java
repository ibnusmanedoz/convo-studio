import com.kashmoni.convo.ScriptWriter;

/** Offline checks for the AI script writer: request JSON, clean-up, reply parsing, cost numbers. */
public class ScriptWriterTest {
    static int fails = 0;
    static void ok(boolean c, String what) {
        System.out.println((c ? "PASS " : "FAIL ") + what);
        if (!c) fails++;
    }

    public static void main(String[] a) throws Exception {
        // 1. request body: static system prompt, topic only in the user message, caps present
        String b1 = ScriptWriter.requestBody(null, "two friends arguing about a flat tyre", "warm, playful", null);
        String b2 = ScriptWriter.requestBody("deepseek/deepseek-v4-flash", "a boss asking for a report", "", "one joke");
        ok(b1.contains("\"model\":\"deepseek/deepseek-v4-flash\""), "default model");
        ok(b1.contains("\"max_tokens\":1000") && b1.contains("\"reasoning\":{\"enabled\":false}") && b1.contains("\"usage\":{\"include\":true}"), "caps + usage + no thinking");
        ok(!b1.contains("\\n\\n"), "system prompt has no blank lines (fewer tokens)");
        String sys1 = b1.substring(b1.indexOf("\"role\":\"system\",\"content\":"), b1.indexOf("},{\"role\":\"user\""));
        String sys2 = b2.substring(b2.indexOf("\"role\":\"system\",\"content\":"), b2.indexOf("},{\"role\":\"user\""));
        ok(sys1.equals(sys2), "system prompt byte-identical across calls (cacheable)");
        ok(!sys1.contains("flat tyre") && !sys1.contains("report"), "topic never leaks into the cached prefix");
        ok(b1.contains("Tone: warm, playful.") && !b2.contains("Tone"), "tone only when set");
        ok(b2.contains("Also: one joke"), "extra note sent");
        ok(!ScriptWriter.requestBody(null, "a \"quote\" and \\ backslash", null, null).contains("\\u0000"), "quotes escaped");

        // 1b. long form: per-part user messages, part count, title only in part 1
        String u1 = ScriptWriter.userMessage("a long road trip", "warm", null, 1, 8, null);
        String u3 = ScriptWriter.userMessage("a long road trip", "warm", null, 3, 8, java.util.Arrays.asList("A: one", "B: two"));
        ok(u1.contains("part 1 of 8") && u1.contains("Start the dialogue"), "part 1 starts the dialogue");
        ok(u3.contains("part 3 of 8") && u3.contains("New lines only") && u3.contains("B: two"), "part 3 continues from last lines");
        ok(u1.contains("Length: 42 to 50 lines."), "line count asked for");
        String um = ScriptWriter.userMessage("x", null, null, 1, 1, null);
        ok(ScriptWriter.requestBody(null, "x", null, null).contains(um.split("\n")[0]), "short form = one-part message");
        ok(ScriptWriter.partsForMinutes(3) == 1 && ScriptWriter.partsForMinutes(30) == 8 && ScriptWriter.partsForMinutes(120) == 12, "parts from minutes");

        // 2. clean-up of messy model output
        String raw = "```text\nSure! Here is your script:\n# Title: Flat Tyre\nSpeaker A: You have got to be kidding me.\nB : It is just a tyre, calm down.\nA (pause=0.6): Just a tyre?!\nStage direction: they laugh\n\n\nB: We will be on the road in ten minutes.\n```";
        String c = ScriptWriter.clean(raw);
        ok(c.startsWith("# title: Flat Tyre\n"), "title normalised: " + c.split("\n")[0]);
        ok(c.contains("\nA: You have got to be kidding me."), "Speaker A: folded to A:");
        ok(c.contains("\nB: It is just a tyre, calm down."), "B : folded to B:");
        ok(c.contains("\nA (pause=0.6): Just a tyre?!"), "pause marker kept");
        ok(!c.contains("Stage direction") && !c.contains("```") && !c.contains("Sure!"), "prose + fences dropped");
        ok(c.split("\n").length == 5, "5 lines survive, got " + c.split("\n").length);
        ok(ScriptWriter.clean("A: hi\nB: hello").startsWith("# title: Conversation\n"), "missing title -> Conversation");
        ok(ScriptWriter.clean("no dialogue here").isEmpty(), "garbage -> empty (treated as error)");

        // 3. reply parsing (shape of an OpenRouter non-streaming reply)
        String json = "{\"id\":\"gen-1\",\"model\":\"deepseek/deepseek-v4-flash\",\"choices\":[{\"index\":0,\"message\":{\"role\":\"assistant\",\"content\":\"# title: Flat Tyre\\nA: You have got to be kidding.\\nB: It is just a tyre.\\nA: Just a tyre?!\"},\"finish_reason\":\"stop\"}],\"usage\":{\"prompt_tokens\":238,\"completion_tokens\":44,\"total_tokens\":282,\"cost\":0.00002934,\"prompt_tokens_details\":{\"cached_tokens\":192}}}";
        ScriptWriter.Result r = ScriptWriter.parse(json);
        ok(r.script.startsWith("# title: Flat Tyre") && r.script.contains("A: Just a tyre?!"), "content extracted and cleaned");
        ok(r.promptTokens == 238 && r.completionTokens == 44, "tokens parsed");
        ok(r.cachedTokens == 192, "cached tokens parsed");
        ok(Math.abs(r.costUsd - 0.00002934) < 1e-9, "usage.cost used when present");
        ok(r.model.equals("deepseek/deepseek-v4-flash"), "model echoed");

        // 4. cost fallback + ceilings
        String json2 = "{\"model\":\"deepseek/deepseek-v4-flash\",\"choices\":[{\"message\":{\"content\":\"# title: T\\nA: hi\\nB: hey\"}}],\"usage\":{\"prompt_tokens\":1000000,\"completion_tokens\":1000000}}";
        ScriptWriter.Result r2 = ScriptWriter.parse(json2);
        ok(r2.costUsd > 0.26 && r2.costUsd < 0.28, "fee table fallback -> $0.27/M+$0.18/M, got " + r2.costUsd);
        ok(ScriptWriter.estimateCost("deepseek/deepseek-v4-flash", 420, 1000) < 0.0003, "worst-case ceiling per call < $0.0002");
        ok(ScriptWriter.estimateCost("someone/unknown-model", 260, 800) < 0, "unknown model -> no fake estimate");
        String err = "{\"error\":{\"message\":\"Insufficient credits\",\"code\":402}}";
        ok("Insufficient credits".equals(ScriptWriter.jsonString(err, "message")), "error message extracted");

        System.out.println(fails == 0 ? "ALL PASS" : fails + " FAILED");
        if (fails != 0) System.exit(1);
    }
}
