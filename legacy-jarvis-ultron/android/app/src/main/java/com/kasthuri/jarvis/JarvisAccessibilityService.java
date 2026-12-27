package com.kasthuri.jarvis;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.GestureDescription;
import android.graphics.Path;
import android.graphics.Rect;
import android.os.Bundle;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** Optional, user-enabled Pilot service. No action runs from events alone. */
public class JarvisAccessibilityService extends AccessibilityService {
    public static volatile JarvisAccessibilityService instance;
    public static volatile boolean stopped = false;
    public static volatile boolean teachMode = false;
    public static final java.util.List<String> teachLog = java.util.Collections.synchronizedList(new java.util.ArrayList<>());
    public static volatile String lastPackage = "";

    @Override public void onServiceConnected() { instance = this; stopped = false; }
    @Override public void onAccessibilityEvent(AccessibilityEvent event) {
        if (event == null) return;
        if (event.getPackageName() != null) lastPackage = event.getPackageName().toString();
        // Safety monitor: entering a sensitive app stops Pilot immediately.
        String pkg = lastPackage.toLowerCase(Locale.US);
        if (pkg.contains("bank") || pkg.contains("paytm") || pkg.contains("phonepe")
                || pkg.contains("google.android.apps.nbu.paisa") || pkg.contains("authenticator")) {
            stopped = true;
        }
        if (teachMode && !stopped) {
            String type = AccessibilityEvent.eventTypeToString(event.getEventType());
            String text = "";
            if (event.getText() != null && !event.getText().isEmpty()) text = event.getText().get(0).toString();
            else if (event.getContentDescription() != null) text = event.getContentDescription().toString();
            String line = System.currentTimeMillis() + " " + type + " " + lastPackage + " " + redact(text);
            synchronized (teachLog) {
                teachLog.add(line.length() > 240 ? line.substring(0, 240) : line);
                while (teachLog.size() > 120) teachLog.remove(0);
            }
        }
    }
    @Override public void onInterrupt() { stopped = true; }
    @Override public boolean onUnbind(android.content.Intent intent) { instance = null; return super.onUnbind(intent); }

    public static boolean isEnabled() { return instance != null; }
    public static void stopPilot() { stopped = true; }
    public static void resumePilot() { stopped = false; }

    private boolean sensitivePackage(AccessibilityNodeInfo root) {
        if (root == null || root.getPackageName() == null) return true;
        String pkg = root.getPackageName().toString().toLowerCase(Locale.US);
        return pkg.contains("bank") || pkg.contains("paytm") || pkg.contains("phonepe")
                || pkg.contains("google.android.apps.nbu.paisa") || pkg.contains("bhim")
                || pkg.contains("password") || pkg.contains("authenticator");
    }

    private boolean hasPasswordField(AccessibilityNodeInfo node, int depth) {
        if (node == null || depth > 18) return false;
        if (node.isPassword()) return true;
        for (int i = 0; i < node.getChildCount(); i++) {
            AccessibilityNodeInfo child = node.getChild(i);
            boolean found = hasPasswordField(child, depth + 1);
            if (child != null) child.recycle();
            if (found) return true;
        }
        return false;
    }

    private AccessibilityNodeInfo safeRoot() {
        AccessibilityNodeInfo root = getRootInActiveWindow();
        if (root == null || sensitivePackage(root) || hasPasswordField(root, 0)) {
            if (root != null) root.recycle();
            return null;
        }
        return root;
    }

    public String readScreenText() {
        if (stopped) return "Pilot is stopped. Tap Resume Pilot first.";
        AccessibilityNodeInfo root = safeRoot();
        if (root == null) return "I cannot read this screen. It may be a banking, password, or protected screen.";
        List<String> lines = new ArrayList<>();
        collectText(root, lines, 0);
        root.recycle();
        String joined = String.join("\n", lines);
        if (joined.length() > 6000) joined = joined.substring(0, 6000);
        return redact(joined.isEmpty() ? "No readable text found on this screen." : joined);
    }

    private void collectText(AccessibilityNodeInfo node, List<String> out, int depth) {
        if (node == null || depth > 20 || out.size() >= 160) return;
        CharSequence text = node.getText();
        CharSequence desc = node.getContentDescription();
        if (text != null && text.length() > 0 && !node.isPassword()) out.add(text.toString());
        else if (desc != null && desc.length() > 0) out.add(desc.toString());
        for (int i = 0; i < node.getChildCount(); i++) {
            AccessibilityNodeInfo child = node.getChild(i);
            collectText(child, out, depth + 1);
            if (child != null) child.recycle();
        }
    }

    public static String redact(String text) {
        if (text == null) return "";
        return text
                .replaceAll("(?i)\\b(otp|password|pin|cvv)\\s*(is|:|=)?\\s*\\d{3,8}\\b", "[redacted-code]")
                .replaceAll("\\b(?:\\d[ -]?){13,19}\\b", "[redacted-number]")
                .replaceAll("\\b[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}\\b", "[redacted-email]");
    }

    public boolean clickByText(String wanted) {
        if (stopped || wanted == null || wanted.trim().isEmpty()) return false;
        AccessibilityNodeInfo root = safeRoot();
        if (root == null) return false;
        List<AccessibilityNodeInfo> matches = root.findAccessibilityNodeInfosByText(wanted.trim());
        boolean done = false;
        if (matches != null) {
            for (AccessibilityNodeInfo node : matches) {
                AccessibilityNodeInfo target = node;
                while (target != null && !target.isClickable()) target = target.getParent();
                if (target != null && target.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
                    done = true; break;
                }
                Rect bounds = new Rect(); node.getBoundsInScreen(bounds);
                if (!bounds.isEmpty()) { done = tap(bounds.centerX(), bounds.centerY()); break; }
            }
            for (AccessibilityNodeInfo node : matches) if (node != null) node.recycle();
        }
        root.recycle();
        return done;
    }

    public boolean typeIntoFocused(String text) {
        if (stopped || text == null || looksSecret(text)) return false;
        AccessibilityNodeInfo root = safeRoot();
        if (root == null) return false;
        AccessibilityNodeInfo focused = root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT);
        boolean done = false;
        if (focused != null && focused.isEditable() && !focused.isPassword()) {
            Bundle args = new Bundle();
            args.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text);
            done = focused.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args);
            focused.recycle();
        }
        root.recycle();
        return done;
    }

    public static boolean looksSecret(String text) {
        String t = text.toLowerCase(Locale.US);
        return t.contains("password") || t.contains("otp") || t.contains("upi pin")
                || t.contains("cvv") || t.matches(".*\\b\\d{4,8}\\b.*");
    }

    public boolean scroll(String direction) {
        if (stopped) return false;
        AccessibilityNodeInfo root = safeRoot();
        if (root == null) return false;
        root.recycle();
        int w = getResources().getDisplayMetrics().widthPixels;
        int h = getResources().getDisplayMetrics().heightPixels;
        Path path = new Path();
        if ("up".equals(direction)) { path.moveTo(w / 2f, h * 0.30f); path.lineTo(w / 2f, h * 0.72f); }
        else if ("left".equals(direction)) { path.moveTo(w * 0.25f, h / 2f); path.lineTo(w * 0.75f, h / 2f); }
        else if ("right".equals(direction)) { path.moveTo(w * 0.75f, h / 2f); path.lineTo(w * 0.25f, h / 2f); }
        else { path.moveTo(w / 2f, h * 0.72f); path.lineTo(w / 2f, h * 0.30f); }
        GestureDescription gesture = new GestureDescription.Builder()
                .addStroke(new GestureDescription.StrokeDescription(path, 0, 320)).build();
        return dispatchGesture(gesture, null, null);
    }

    private boolean tap(int x, int y) {
        Path path = new Path(); path.moveTo(x, y);
        GestureDescription gesture = new GestureDescription.Builder()
                .addStroke(new GestureDescription.StrokeDescription(path, 0, 80)).build();
        return dispatchGesture(gesture, null, null);
    }

    public boolean global(String action) {
        if (stopped && !"stop".equals(action)) return false;
        if ("back".equals(action)) return performGlobalAction(GLOBAL_ACTION_BACK);
        if ("home".equals(action)) return performGlobalAction(GLOBAL_ACTION_HOME);
        if ("recents".equals(action)) return performGlobalAction(GLOBAL_ACTION_RECENTS);
        if ("notifications".equals(action)) return performGlobalAction(GLOBAL_ACTION_NOTIFICATIONS);
        return false;
    }
}
