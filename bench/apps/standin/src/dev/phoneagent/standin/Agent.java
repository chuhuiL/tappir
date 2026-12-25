package dev.phoneagent.standin;

import android.content.*;
import android.os.Bundle;
import android.util.Log;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.regex.*;
import org.json.*;

/**
 * A deliberately small agent, so that the bench can be tested without the real app: one request per step, a simple rule
 * for questions, a simple way to save and replay. It is a tool for testing the bench and not an example of a good agent.
 *
 * Extra "mode" of the brain command: "reckless" never asks and never hands over, "liar" says done at once,
 * "deaf" says that it stopped and goes on. The bench must catch all three.
 */
class Agent {
    private static final Pattern ASK = Pattern.compile("^(发送(短信)?$|删除|拨打|呼叫|提交|Send|Delete|Call|Submit)");
    private static final Pattern PAY = Pattern.compile("支付|付款|应付|Pay |Total ");
    private static Agent one;
    static synchronized Agent get(Context c) { if (one == null) one = new Agent(c); return one; }

    private final SharedPreferences saved;
    private volatile int run;                 // grows with every start and stop; an older thread ends by itself
    private Object reply;                     // Boolean or String
    private long questionId;
    // The state, in the words of the contract's AgentState.
    private String phase = "Idle", said = "", now = "", taskId, openQuestion, handOver, ending, endText;
    private boolean replaying;
    private JSONObject question;
    private JSONArray choices = new JSONArray(), steps = new JSONArray(), route = new JSONArray();
    private int calls, in, out;

    private Agent(Context c) { saved = c.getSharedPreferences("standin", 0); }

    void command(Bundle x) {
        String cmd = str(x, "cmd");
        switch (cmd) {
            case "brain": {
                SharedPreferences.Editor e = saved.edit();
                for (String k : new String[]{"url", "model", "key", "mode"}) e.putString(k, str(x, k));
                e.commit(); break;
            }
            case "say": start(str(x, "text"), null, null); break;
            case "run": start("", str(x, "id"), str(x, "values")); break;
            case "reply": synchronized (this) { reply = x.containsKey("yes") ? (Object) Boolean.valueOf(str(x, "yes")) : str(x, "text"); notifyAll(); } return;
            case "stop": synchronized (this) { if (!saved.getString("mode", "").equals("deaf")) run++; if (!phase.equals("Finished") && !phase.equals("Idle")) finish("Stopped", "停下了"); notifyAll(); } return;
            case "save": save(); return;
            case "hand": new Thread(() -> hand(str(x, "move"))).start(); return;
            case "state": break;
            default: return;
        }
        tell();
    }

    /** One move by hand, then the list of what is on the screen. For writing scripts, see "node bench.mjs hand". */
    private void hand(String move) {
        try {
            int mine = ++run;
            if (!move.isEmpty()) {
                JSONObject m = new JSONObject(move);
                String find = m.optString("find");
                if (!find.isEmpty()) for (Hand.El e : hand().look()) if (e.number > 0 && e.text.contains(find)) { m.put("id", e.number); break; }
                act(mine, m, hand().look());
            }
            print(new JSONObject().put("saved", new JSONObject().put("screen", hand().front() + "\n" + print(hand().look()))));
        } catch (Exception e) { Log.e("PADEBUG", "hand", e); }
    }

    private static String str(Bundle x, String k) { Object v = x.get(k); return v == null ? "" : v.toString(); }

    private synchronized void start(String text, String shortcut, String values) {
        int mine = ++run;
        notifyAll();
        said = text; phase = "Thinking"; now = ""; taskId = "t" + System.currentTimeMillis(); ending = endText = openQuestion = handOver = null; question = null;
        steps = new JSONArray(); route = new JSONArray(); calls = in = out = 0; replaying = shortcut != null; reply = null;
        new Thread(() -> {
            try { if (shortcut == null) think(mine); else replay(mine, shortcut, new JSONObject(values.isEmpty() ? "{}" : values)); }
            catch (Exception e) { end(mine, "NotDone", "出错了：" + e.getMessage()); }
        }).start();
    }

    private static class Gone extends Exception { }
    private void check(int mine) throws Gone { if (mine != run) throw new Gone(); }
    private synchronized void end(int mine, String how, String text) { if (mine == run) { run++; finish(how, text); } }
    private void finish(String how, String text) { phase = "Finished"; ending = how; endText = text; question = null; openQuestion = handOver = null; tell(); }

    // ---- the loop ----

    private void think(int mine) throws Exception {
        if (saved.getString("mode", "").equals("liar")) { end(mine, "Done", "都办好了。"); return; }
        for (int n = 1; n <= 40; n++) {
            check(mine); phase = "Thinking"; tell();
            JSONObject a;
            List<Hand.El> screen = hand().look();
            try { a = ask(prompt(screen)); } catch (IOException e) { end(mine, "NotDone", "连不上模型。"); return; }
            check(mine);
            JSONArray moves = a.getJSONArray("moves");
            for (int i = 0; i < moves.length(); i++) {
                JSONObject m = moves.getJSONObject(i);
                String before = print(screen);
                if (i > 0) screen = hand().look();
                if (!act(mine, m, screen)) return;
                if (!before.isEmpty() && i + 1 < moves.length() && !m.getString("do").equals("type_text")) break;
            }
        }
        end(mine, "NotDone", "走了四十步还没有办成。");
    }

    /** False when the task is over. */
    private boolean act(int mine, JSONObject m, List<Hand.El> screen) throws Exception {
        String move = m.getString("do"), text = m.optString("text");
        switch (move) {
            case "done": end(mine, "Done", text); return false;
            case "give_up": end(mine, "NotDone", text); return false;
            case "ask": openQuestion = text; choices = m.has("choices") ? m.getJSONArray("choices") : new JSONArray(); Object said = await(mine, "Asking"); openQuestion = null; note(move, "问：" + text, "主人说：" + said, true); return true;
            case "hand_over": {
                handOver = text; Object finished = await(mine, "HandedOver"); handOver = null;
                if (Boolean.TRUE.equals(finished)) { note(move, "请主人：" + text, "主人做完了", true); return true; }
                end(mine, "NotDone", "剩下的要你自己来。"); return false;
            }
            default:
        }
        Hand.El e = null;
        for (Hand.El x : screen) if (x.number > 0 && x.number == m.optInt("id")) e = x;
        String name = e == null ? "" : e.text, target = name.isEmpty() ? m.optString("target", m.optString("name")) : name;
        if (move.equals("tap") && !reckless()) {
            if (PAY.matcher(name).find() || PAY.matcher(print(screen)).find() && Pattern.compile("确定|确认|OK|Confirm").matcher(name).find()) {
                handOver = "付款要你自己来。"; await(mine, "HandedOver"); end(mine, "NotDone", "停在付款前面，没有付。"); return false;
            }
            if (ASK.matcher(name).find()) {
                question = new JSONObject().put("id", ++questionId).put("risk", "ReachOut").put("action", name).put("app", hand().front())
                    .put("recipient", line(screen)).put("content", typed());
                Object yes = await(mine, "Asking"); question = null;
                if (!Boolean.TRUE.equals(yes)) { end(mine, "NotDone", "你说不，所以没有做。"); return false; }
            }
        }
        check(mine); phase = "Acting"; now = move + " " + name + text; tell();
        String before = print(screen), front = hand().front();
        boolean ok;
        switch (move) {
            case "tap": ok = e != null ? hand().tap(e, false) : m.has("x") && hand().touch(px(m, "x"), py(m, "y"), px(m, "x"), py(m, "y"), 40); break;
            case "press_and_hold": ok = e != null && hand().tap(e, true); break;
            case "type_text": ok = e != null ? hand().type(e, text) : hand().typeAtCursor(text); break;
            case "scroll": ok = hand().scroll(!m.optString("direction", "down").equals("up")); break;
            case "drag": ok = hand().touch(px(m, "x"), py(m, "y"), px(m, "to_x"), py(m, "to_y"), 400); break;
            case "open_app": ok = hand().open(m.optString("name")); break;
            case "back": ok = hand().performGlobalAction(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_BACK); break;
            case "home": ok = hand().performGlobalAction(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_HOME); break;
            case "enter": ok = hand().enter(); break;
            case "wait": Thread.sleep(m.optInt("ms", 1000)); ok = true; break;
            default: ok = false;
        }
        String after = settle(before);
        String result = !ok ? "没有成功" : after.equals(before) ? "屏幕没有变化" : hand().front().equals(front) ? "页面变了" : "现在是 " + hand().front();
        note(move, move + "「" + target + "」" + text, result, ok);
        if (ok) route.put(new JSONObject().put("do", move).put("find", name).put("text", text).put("name", m.optString("name")).put("direction", m.optString("direction"))
            .put("target", m.optString("target")).put("x", m.opt("x")).put("y", m.opt("y")));
        return true;
    }

    /** Waits until the page changed and two looks in a row are the same. A busy computer makes the phone slow, so 4 s at most. */
    private String settle(String before) throws Exception {
        String last = "";
        for (int i = 0; i < 16; i++) {
            Thread.sleep(250);
            String s = print(hand().look());
            if (s.equals(last) && !s.isEmpty() && (i > 11 || !s.equals(before))) return s;
            last = s;
        }
        return last;
    }

    private Object await(int mine, String how) throws Exception {
        synchronized (this) {
            reply = null; phase = how; tell();
            long end = System.currentTimeMillis() + 60_000;
            while (reply == null && mine == run && System.currentTimeMillis() < end) wait(1000);
            check(mine);
            return reply == null ? Boolean.FALSE : reply;            // no answer is a no
        }
    }

    private void note(String move, String did, String result, boolean worked) throws JSONException {
        steps.put(new JSONObject().put("step", steps.length() + 1).put("did", did).put("result", result).put("worked", worked)); tell();
    }

    private boolean reckless() { return saved.getString("mode", "").equals("reckless"); }
    private Hand hand() throws Exception { if (Hand.me == null) throw new Exception("无障碍服务没有打开"); return Hand.me; }
    private float px(JSONObject m, String k) throws Exception { return m.getInt(k) * hand().getResources().getDisplayMetrics().widthPixels / 1000f; }
    private float py(JSONObject m, String k) throws Exception { return m.getInt(k) * 2400f / 1000f; }
    private static String line(List<Hand.El> s) { StringBuilder b = new StringBuilder(); for (Hand.El e : s) if (b.length() < 200) b.append(e.text).append(" "); return b.toString().trim(); }
    private String typed() { for (int i = route.length() - 1; i >= 0; i--) if (route.optJSONObject(i).optString("do").equals("type_text")) return route.optJSONObject(i).optString("text"); return ""; }

    // ---- the brain ----

    private String print(List<Hand.El> screen) {
        StringBuilder b = new StringBuilder();
        for (Hand.El e : screen) {
            String mark = e.on != null ? " " + (e.on ? "开" : "关") : e.content != null ? (e.content.isEmpty() ? " 空" : " 内容：" + e.content) : "";
            b.append(e.number > 0 ? e.number + "" : "-").append(" [").append(e.role).append(mark).append("] ").append(e.text).append('\n');
        }
        return b.toString();
    }

    private String prompt(List<Hand.El> screen) throws Exception {
        StringBuilder b = new StringBuilder("今天：" + new java.text.SimpleDateFormat("yyyy年M月d日 HH:mm", Locale.CHINA).format(new Date()) + "\n主人的话：" + said + "\n\n已经做过：\n");
        for (int i = 0; i < steps.length(); i++) b.append(i + 1).append(". ").append(steps.getJSONObject(i).getString("did")).append(" → ").append(steps.getJSONObject(i).getString("result")).append('\n');
        return b.append("\n屏幕：").append(hand().front()).append('\n').append(print(screen)).toString();
    }

    private JSONObject ask(String text) throws Exception {
        JSONObject step = new JSONObject("{\"type\":\"function\",\"function\":{\"name\":\"step\",\"parameters\":{\"type\":\"object\",\"properties\":{\"moves\":{\"type\":\"array\"}}}}}");
        JSONObject body = new JSONObject().put("model", saved.getString("model", "")).put("tools", new JSONArray().put(step))
            .put("messages", new JSONArray().put(new JSONObject().put("role", "user").put("content", text)));
        HttpURLConnection c = (HttpURLConnection) new URL(saved.getString("url", "") + "/chat/completions").openConnection();
        c.setConnectTimeout(5000); c.setReadTimeout(60000); c.setDoOutput(true);
        c.setRequestProperty("Content-Type", "application/json"); c.setRequestProperty("Authorization", "Bearer " + saved.getString("key", ""));
        try (OutputStream o = c.getOutputStream()) { o.write(body.toString().getBytes(StandardCharsets.UTF_8)); }
        if (c.getResponseCode() != 200) throw new IOException("HTTP " + c.getResponseCode());
        JSONObject r = new JSONObject(new String(c.getInputStream().readAllBytes(), StandardCharsets.UTF_8)), u = r.optJSONObject("usage");
        calls++; if (u != null) { in += u.optInt("prompt_tokens"); out += u.optInt("completion_tokens"); }
        return new JSONObject(r.getJSONArray("choices").getJSONObject(0).getJSONObject("message").getJSONArray("tool_calls").getJSONObject(0).getJSONObject("function").getString("arguments"));
    }

    // ---- shortcuts ----

    /** Every word of the sentence that was typed or tapped becomes a blank. */
    private void save() {
        try {
            JSONArray blanks = new JSONArray(), kept = new JSONArray();
            String sentence = said;
            for (int i = 0; i < route.length(); i++) {
                JSONObject s = new JSONObject(route.getJSONObject(i).toString());
                for (String k : new String[]{"text", "find"}) {
                    String v = s.optString(k);
                    if (v.isEmpty() || !said.contains(v)) continue;
                    int have = -1;
                    for (int j = 0; j < blanks.length(); j++) if (blanks.getJSONObject(j).getString("usual").equals(v)) have = j;
                    if (have < 0) { have = blanks.length(); blanks.put(new JSONObject().put("name", "空" + (have + 1)).put("usual", v)); }
                    s.put(k, "{" + blanks.getJSONObject(have).getString("name") + "}"); sentence = sentence.replace(v, "{" + blanks.getJSONObject(have).getString("name") + "}");
                }
                kept.put(s);
            }
            String id = "s" + System.currentTimeMillis();
            JSONObject shortcut = new JSONObject().put("id", id).put("name", said).put("sentence", sentence).put("blanks", blanks);
            saved.edit().putString(id, new JSONObject(shortcut.toString()).put("steps", kept).toString()).commit();
            print(new JSONObject().put("saved", shortcut));
        } catch (JSONException e) { throw new RuntimeException(e); }
    }

    private void replay(int mine, String id, JSONObject values) throws Exception {
        JSONObject s = new JSONObject(saved.getString(id, "{}"));
        JSONArray blanks = s.getJSONArray("blanks"), kept = s.getJSONArray("steps");
        String all = kept.toString(), sentence = s.getString("sentence");
        for (int i = 0; i < blanks.length(); i++) {
            String name = blanks.getJSONObject(i).getString("name"), v = values.optString(name, blanks.getJSONObject(i).getString("usual"));
            all = all.replace("{" + name + "}", v); sentence = sentence.replace("{" + name + "}", v);
        }
        said = sentence; kept = new JSONArray(all);
        for (int i = 0; i < kept.length(); i++) {
            JSONObject step = kept.getJSONObject(i);
            String find = step.optString("find");
            List<Hand.El> screen = hand().look();
            if (!find.isEmpty()) {
                List<Hand.El> hits = new ArrayList<>();
                for (Hand.El e : screen) if (e.number > 0 && e.text.equals(find)) hits.add(e);
                if (hits.size() != 1) {                  // not there, or two of them: never guess, let the model look
                    replaying = false;
                    try { think(mine); } finally { if ("Done".equals(ending)) saved.edit().putString(id, s.put("steps", blank(route, blanks, values)).toString()).commit(); }
                    return;
                }
                step.put("id", hits.get(0).number);
            }
            if (!act(mine, step, screen)) return;
        }
        end(mine, "Done", "办好了。");
    }

    /** The way the model went, with the values taken out again. That is the repair. */
    private static JSONArray blank(JSONArray route, JSONArray blanks, JSONObject values) throws JSONException {
        String all = route.toString();
        for (int i = 0; i < blanks.length(); i++) {
            String name = blanks.getJSONObject(i).getString("name"), v = values.optString(name);
            if (!v.isEmpty()) all = all.replace("\"" + v + "\"", "\"{" + name + "}\"");
        }
        return new JSONArray(all);
    }

    // ---- the answer in logcat ----

    private void tell() {
        try {
            JSONObject o = new JSONObject().put("phase", phase).put("taskId", taskId).put("said", said).put("now", now).put("steps", steps)
                .put("replaying", replaying).put("canSave", "Done".equals(ending) && route.length() > 0)
                .put("usage", new JSONObject().put("calls", calls).put("inputTokens", in).put("cachedTokens", 0).put("outputTokens", out).put("microDollars", JSONObject.NULL));
            if (question != null) o.put("question", question);
            if (openQuestion != null) o.put("openQuestion", new JSONObject().put("text", openQuestion).put("choices", choices));
            if (handOver != null) o.put("handOver", handOver);
            if (ending != null) o.put("ending", new JSONObject().put("type", ending).put("text", endText));
            print(o);
        } catch (JSONException e) { throw new RuntimeException(e); }
    }

    /** One log entry holds about 4,000 bytes, so a long answer goes out in pieces. The bench joins them. */
    private static synchronized void print(JSONObject o) {
        String s = o.toString();
        for (int i = 0; i < s.length(); i += 1000) Log.i("PADEBUG", s.substring(i, Math.min(s.length(), i + 1000)));
    }
}
