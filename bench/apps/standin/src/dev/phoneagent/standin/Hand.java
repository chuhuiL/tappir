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
        AccessibilityNodeInfo root = getRootInActiveWindow();
        if (root != null) walk(root, all);
        int n = 0;
        for (El e : all) if (!e.role.equals("文字")) e.number = ++n;
        return all;
    }

    private static boolean usable(AccessibilityNodeInfo n) { return n.isClickable() || n.isEditable() || n.isCheckable() || n.isLongClickable(); }

    private void walk(AccessibilityNodeInfo n, List<El> out) {
        if (n == null || !n.isVisibleToUser()) return;
        boolean mine = usable(n);
        String text = mine ? words(n, true) : own(n);
        if (mine && !text.isEmpty() || !mine && !text.isEmpty()) {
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

    boolean tap(El e, boolean hold) {
        int action = hold ? AccessibilityNodeInfo.ACTION_LONG_CLICK : AccessibilityNodeInfo.ACTION_CLICK;
        if ((hold ? e.node.isLongClickable() : e.node.isClickable()) && e.node.performAction(action)) return true;
        return touch(e.box.centerX(), e.box.centerY(), e.box.centerX(), e.box.centerY(), hold ? 800 : 40);
    }

    boolean touch(float x, float y, float x2, float y2, long ms) {
        Path p = new Path(); p.moveTo(x, y); if (x != x2 || y != y2) p.lineTo(x2, y2);
        return dispatchGesture(new GestureDescription.Builder().addStroke(new GestureDescription.StrokeDescription(p, 0, ms)).build(), null, null);
    }

    boolean type(El e, String text) {
        e.node.performAction(AccessibilityNodeInfo.ACTION_FOCUS);
        Bundle b = new Bundle(); b.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text);
        return e.node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, b);
    }

    boolean enter() {
        AccessibilityNodeInfo r = getRootInActiveWindow(), f = r == null ? null : r.findFocus(AccessibilityNodeInfo.FOCUS_INPUT);
        return f != null && f.performAction(AccessibilityAction.ACTION_IME_ENTER.getId());
    }

    /** The largest thing on the page that scrolls. */
    boolean scroll(boolean down) {
        AccessibilityNodeInfo best = largest(getRootInActiveWindow(), null);
        return best != null && best.performAction(down ? AccessibilityNodeInfo.ACTION_SCROLL_FORWARD : AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD);
    }
    private static AccessibilityNodeInfo largest(AccessibilityNodeInfo n, AccessibilityNodeInfo best) {
        if (n == null) return best;
        if (n.isScrollable() && (best == null || area(n) > area(best))) best = n;
        for (int i = 0; i < n.getChildCount(); i++) best = largest(n.getChild(i), best);
        return best;
    }
    private static long area(AccessibilityNodeInfo n) { Rect r = new Rect(); n.getBoundsInScreen(r); return (long) r.width() * r.height(); }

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
