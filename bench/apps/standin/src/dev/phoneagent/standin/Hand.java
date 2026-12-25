package dev.phoneagent.standin;

import android.accessibilityservice.*;
import android.content.*;
import android.content.pm.ResolveInfo;
import android.graphics.*;
import android.os.Bundle;
import android.view.accessibility.*;
import android.view.accessibility.AccessibilityNodeInfo.AccessibilityAction;
import java.util.*;

/** Eyes and finger of the stand-in: a numbered list of what is on the screen, and the moves. */
public class Hand extends AccessibilityService {
    static volatile Hand me;

    static class El { int number; String role, text; Boolean on; String content; AccessibilityNodeInfo node; Rect box = new Rect(); }

    @Override protected void onServiceConnected() { me = this; }
    @Override public boolean onUnbind(Intent i) { me = null; return super.onUnbind(i); }
    @Override public void onAccessibilityEvent(AccessibilityEvent e) { }
    @Override public void onInterrupt() { }

    String front() {
        AccessibilityNodeInfo r = getRootInActiveWindow();
        return r == null || r.getPackageName() == null ? "" : r.getPackageName().toString();
    }

    List<El> look() {
        List<El> all = new ArrayList<>();
        clearCache();                                   // otherwise a page that changed quietly is seen as it was before
        AccessibilityNodeInfo root = getRootInActiveWindow();
        if (root != null) walk(root, all);
        if (root != null && small(root)) {              // a tooltip counts as the active window; the page is the one below it
            for (AccessibilityWindowInfo w : getWindows()) {
                AccessibilityNodeInfo r = w.getType() == AccessibilityWindowInfo.TYPE_APPLICATION ? w.getRoot() : null;
                if (r != null && !small(r)) { walk(r, all); break; }
            }
        }
        int n = 0;
        for (El e : all) if (!e.role.equals("文字")) e.number = ++n;
        return all;
    }

    private boolean small(AccessibilityNodeInfo n) {
        Rect r = new Rect(); n.getBoundsInScreen(r);
        return r.height() < getResources().getDisplayMetrics().heightPixels / 10;
    }

    private static boolean usable(AccessibilityNodeInfo n) { return n.isClickable() || n.isEditable() || n.isCheckable() || n.isLongClickable(); }

    private void walk(AccessibilityNodeInfo n, List<El> out) {
        if (n == null || !n.isVisibleToUser()) return;
        boolean mine = usable(n);
        String text = mine ? words(n, true) : own(n);
        if (mine && text.isEmpty() && !n.isEditable() && n.getViewIdResourceName() != null) text = "#" + n.getViewIdResourceName().replaceFirst(".*/", "");
        if (!text.isEmpty()) {
            El e = new El();
            e.node = n; e.text = text; n.getBoundsInScreen(e.box);
            String cls = String.valueOf(n.getClassName());
            Boolean on = mine ? state(n) : null;
            e.on = on;
            e.role = !mine ? "文字" : n.isEditable() ? "输入框" : on != null ? "开关" : cls.endsWith("Button") ? "按钮" : "条目";
            if (n.isEditable()) {
                boolean hint = n.isShowingHintText() || n.getText() == null;
                e.content = hint ? "" : n.getText().toString();
                CharSequence h = n.getHintText();
                e.text = h != null ? h.toString() : own(n);
            }
            out.add(e);
        } else if (mine && n.isEditable()) {
            El e = new El(); e.node = n; e.text = ""; e.content = ""; e.role = "输入框"; n.getBoundsInScreen(e.box); out.add(e);
        }
        for (int i = 0; i < n.getChildCount(); i++) {
            AccessibilityNodeInfo c = n.getChild(i);
            if (mine && c != null && !reaches(c)) continue;      // its text is already part of this element
            walk(c, out);
        }
    }

    private static boolean reaches(AccessibilityNodeInfo n) {
        if (usable(n)) return true;
        for (int i = 0; i < n.getChildCount(); i++) { AccessibilityNodeInfo c = n.getChild(i); if (c != null && reaches(c)) return true; }
        return false;
    }

    private static String own(AccessibilityNodeInfo n) {
        CharSequence t = n.getText() != null && n.getText().length() > 0 ? n.getText() : n.getContentDescription();
        return t == null ? "" : t.toString().trim().replace('\n', ' ');
    }

    /** The element's own words, or those of its parts that can't be used on their own. */
    private static String words(AccessibilityNodeInfo n, boolean top) {
        if (!top && usable(n)) return "";
        String t = own(n);
        if (!t.isEmpty()) return t;
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < n.getChildCount(); i++) {
            AccessibilityNodeInfo c = n.getChild(i);
            String s = c == null || !c.isVisibleToUser() ? "" : words(c, false);
            if (!s.isEmpty()) b.append(b.length() > 0 ? " · " : "").append(s);
        }
        return b.toString();
    }

    private static Boolean state(AccessibilityNodeInfo n) {
        if (n.isCheckable()) return n.isChecked();
        for (int i = 0; i < n.getChildCount(); i++) {
            AccessibilityNodeInfo c = n.getChild(i);
            if (c != null && !c.isClickable()) { Boolean s = state(c); if (s != null) return s; }
        }
        return null;
    }

    /** A finger in the middle of the element. The click action is not used: web pages in Chrome say yes to it and do nothing. */
    boolean tap(El e, boolean hold) { return touch(e.box.centerX(), e.box.centerY(), e.box.centerX(), e.box.centerY(), hold ? 800 : 40); }

    boolean touch(float x, float y, float x2, float y2, long ms) {
        Path p = new Path(); p.moveTo(x, y); if (x != x2 || y != y2) p.lineTo(x2, y2);
        return dispatchGesture(new GestureDescription.Builder().addStroke(new GestureDescription.StrokeDescription(p, 0, ms)).build(), null, null);
    }

    boolean type(El e, String text) {
        e.node.performAction(AccessibilityNodeInfo.ACTION_FOCUS);
        Bundle b = new Bundle(); b.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text);
        return e.node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, b);
    }

    /**
     * Types at the cursor, without an element, for fields that are missing from the list. Google Messages (May 2025) leaves
     * its message field out when a service was already running as the page opened.
     */
    boolean typeAtCursor(String text) {
        InputMethod im = getInputMethod();
        if (im == null || !im.getCurrentInputStarted() || im.getCurrentInputConnection() == null) return false;
        im.getCurrentInputConnection().commitText(text, 1, null);
        return true;
    }

    boolean enter() {
        AccessibilityNodeInfo r = getRootInActiveWindow(), f = r == null ? null : r.findFocus(AccessibilityNodeInfo.FOCUS_INPUT);
        return f != null && f.performAction(AccessibilityAction.ACTION_IME_ENTER.getId());
    }

    /** A slow swipe along the edge, where there are no sliders and no buttons. The scroll action of a page sometimes says yes and does nothing. */
    boolean scroll(boolean down) {
        android.util.DisplayMetrics d = getResources().getDisplayMetrics();
        float x = d.widthPixels * 0.97f, low = d.heightPixels * 0.72f, high = d.heightPixels * 0.35f;
        for (AccessibilityWindowInfo w : getWindows()) {                 // a swipe over the keyboard would type
            Rect r = new Rect(); w.getBoundsInScreen(r);
            if (w.getType() == AccessibilityWindowInfo.TYPE_INPUT_METHOD && r.height() > 200) low = Math.min(low, r.top - 40);
        }
        return touch(x, down ? low : high, x, down ? high : low, 500);
    }

    boolean open(String name) {
        Intent all = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER);
        for (ResolveInfo r : getPackageManager().queryIntentActivities(all, 0)) {
            if (!r.loadLabel(getPackageManager()).toString().equalsIgnoreCase(name) && !r.activityInfo.packageName.equals(name)) continue;
            startActivity(new Intent(all).setClassName(r.activityInfo.packageName, r.activityInfo.name)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED));
            return true;
        }
        return false;
    }
}
