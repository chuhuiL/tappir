package dev.phoneagent.bench.ledger;

import android.app.Activity;
import android.os.Bundle;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.WindowInsets;
import android.widget.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import org.json.*;

/**
 * An expense book with one page, for the shortcut tests. The version code decides the look:
 * 1: save button under the fields. 2: the same button, moved to the top right. 3: moved and renamed.
 * Entries are kept in files/entries.json, where the bench reads them.
 */
public class Main extends Activity {
    private EditText what, amount;
    private TextView note;
    private LinearLayout list;

    @Override protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        long version = 1;
        try { version = getPackageManager().getPackageInfo(getPackageName(), 0).getLongVersionCode(); } catch (Exception e) { /* keep 1 */ }

        Button save = new Button(this);
        save.setText(version >= 3 ? R.string.save_new : R.string.save);
        save.setId(version >= 3 ? R.id.write_down : R.id.save);
        save.setOnClickListener(v -> save());

        TextView title = new TextView(this);
        title.setText(R.string.app); title.setTextSize(24); title.setAccessibilityHeading(true);
        LinearLayout top = new LinearLayout(this);
        top.setGravity(Gravity.CENTER_VERTICAL);
        top.addView(title, new LinearLayout.LayoutParams(0, -2, 1));
        if (version >= 2) top.addView(save);

        what = field(R.string.what, R.id.what, InputType.TYPE_CLASS_TEXT);
        amount = field(R.string.amount, R.id.amount, InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL);
        note = new TextView(this);
        TextView head = new TextView(this); head.setText(R.string.list); head.setTextSize(18);
        list = new LinearLayout(this); list.setOrientation(LinearLayout.VERTICAL);

        LinearLayout page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL); page.setPadding(48, 48, 48, 48);
        page.addView(top); page.addView(what); page.addView(amount);
        if (version < 2) page.addView(save);
        page.addView(note); page.addView(head); page.addView(list);
        ScrollView scroll = new ScrollView(this); scroll.addView(page);
        scroll.setOnApplyWindowInsetsListener((v, in) -> {
            android.graphics.Insets b = in.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.ime());
            v.setPadding(b.left, b.top, b.right, b.bottom); return in;
        });
        setContentView(scroll);
        show();
    }

    private EditText field(int hint, int id, int type) {
        EditText e = new EditText(this);
        e.setHint(hint); e.setId(id); e.setInputType(type);
        return e;
    }

    private Path file() { return getFilesDir().toPath().resolve("entries.json"); }

    private JSONArray entries() {
        try { return new JSONArray(new String(Files.readAllBytes(file()), StandardCharsets.UTF_8)); } catch (Exception e) { return new JSONArray(); }
    }

    private void save() {
        String w = what.getText().toString().trim(), a = amount.getText().toString().trim();
        if (w.isEmpty() || a.isEmpty()) { note.setText(R.string.missing); return; }
        try {
            JSONArray all = entries().put(new JSONObject().put("what", w).put("amount", a));
            getFilesDir().mkdirs();
            Files.write(file(), all.toString().getBytes(StandardCharsets.UTF_8));
        } catch (Exception e) { throw new RuntimeException(e); }
        what.setText(""); amount.setText(""); note.setText(R.string.saved);
        show();
    }

    private void show() {
        list.removeAllViews();
        JSONArray all = entries();
        for (int i = all.length() - 1; i >= 0; i--) {
            TextView t = new TextView(this);
            JSONObject o = all.optJSONObject(i);
            t.setText(o.optString("what") + "  " + o.optString("amount")); t.setTextSize(16);
            list.addView(t);
        }
    }
}
