package ru.localai.assistant;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.GestureDescription;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.graphics.Path;
import android.graphics.Rect;
import android.os.Build;
import android.os.Bundle;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

public final class AgentAccessibilityService extends AccessibilityService {
    private final Map<String, NodeReference> nodePaths = new HashMap<>();
    private int nextNodeId;
    private BroadcastReceiver requestReceiver;

    @Override
    public void onCreate() {
        super.onCreate();
        requestReceiver = new BroadcastReceiver() {
            @Override
            public void onReceive(Context context, Intent intent) {
                if (!AgentProtocol.REQUEST.equals(intent.getAction())) return;
                String requestId = intent.getStringExtra(AgentProtocol.EXTRA_REQUEST_ID);
                String tool = intent.getStringExtra(AgentProtocol.EXTRA_TOOL);
                String arguments = intent.getStringExtra(AgentProtocol.EXTRA_ARGUMENTS);
                handleRequest(requestId, tool, arguments);
            }
        };
        IntentFilter filter = new IntentFilter(AgentProtocol.REQUEST);
        if (Build.VERSION.SDK_INT >= 33) {
            registerReceiver(requestReceiver, filter, Context.RECEIVER_NOT_EXPORTED);
        } else {
            registerReceiver(requestReceiver, filter);
        }
    }

    @Override
    public void onAccessibilityEvent(AccessibilityEvent event) {
        // Screen contents are read only after an explicit in-app get_ui_tree request.
    }

    @Override
    public void onInterrupt() {}

    @Override
    public void onDestroy() {
        if (requestReceiver != null) unregisterReceiver(requestReceiver);
        nodePaths.clear();
        super.onDestroy();
    }

    private void handleRequest(String requestId, String tool, String argumentsJson) {
        try {
            JSONObject arguments = new JSONObject(argumentsJson == null ? "{}" : argumentsJson);
            switch (tool) {
                case "get_ui_tree":
                    reply(requestId, true, getUiTree());
                    break;
                case "tap_node":
                    if (!isExpectedPackage(arguments.optString("expected_package"))) {
                        reply(requestId, false, "Активное приложение изменилось после снимка.");
                        break;
                    }
                    boolean tapped = tapNode(arguments.optString("node_id"));
                    reply(requestId, tapped, tapped ? "Нажатие выполнено."
                            : "Узел изменился после снимка или не является кликабельным.");
                    break;
                case "tap":
                    if (!isExpectedPackage(arguments.optString("expected_package"))) {
                        reply(requestId, false, "Активное приложение изменилось после снимка.");
                        break;
                    }
                    tap(requestId, arguments.optInt("x", -1), arguments.optInt("y", -1));
                    break;
                case "swipe":
                    if (!isExpectedPackage(arguments.optString("expected_package"))) {
                        reply(requestId, false, "Активное приложение изменилось после снимка.");
                        break;
                    }
                    swipe(requestId, arguments);
                    break;
                case "input_text":
                    if (!isExpectedPackage(arguments.optString("expected_package"))) {
                        reply(requestId, false, "Активное приложение изменилось после снимка.");
                        break;
                    }
                    reply(requestId, inputText(arguments.optString("text", "")), null);
                    break;
                case "press_back":
                    if (!isExpectedPackage(arguments.optString("expected_package"))) {
                        reply(requestId, false, "Активное приложение изменилось после снимка.");
                        break;
                    }
                    reply(requestId, performGlobalAction(GLOBAL_ACTION_BACK),
                            "Выполнено системное действие «Назад».");
                    break;
                default:
                    reply(requestId, false, "Неизвестный инструмент.");
            }
        } catch (JSONException error) {
            reply(requestId, false, "Аргументы действия не являются корректным JSON.");
        } catch (RuntimeException error) {
            reply(requestId, false, "Действие не выполнено: " + error.getMessage());
        }
    }

    private String getUiTree() throws JSONException {
        AccessibilityNodeInfo root = getRootInActiveWindow();
        if (root == null) throw new IllegalStateException("Нет доступного активного окна.");
        try {
            nodePaths.clear();
            nextNodeId = 0;
            JSONArray nodes = new JSONArray();
            appendNode(root, new ArrayList<>(), 0, nodes);
            JSONObject result = new JSONObject();
            result.put("packageName", String.valueOf(root.getPackageName()));
            result.put("nodes", nodes);
            return result.toString();
        } finally {
            root.recycle();
        }
    }

    private void appendNode(AccessibilityNodeInfo node, List<Integer> path, int depth,
                            JSONArray output) throws JSONException {
        if (output.length() >= 80 || depth > 18) return;
        String id = "node-" + (++nextNodeId);
        Rect bounds = new Rect();
        node.getBoundsInScreen(bounds);
        NodeReference reference = new NodeReference(
                new ArrayList<>(path), value(node.getText()), value(node.getContentDescription()),
                value(node.getViewIdResourceName()), bounds.flattenToString());
        nodePaths.put(id, reference);
        JSONObject item = new JSONObject();
        item.put("node_id", id);
        item.put("text", compact(value(node.getText()), 160));
        item.put("contentDescription", compact(value(node.getContentDescription()), 160));
        item.put("viewId", compact(value(node.getViewIdResourceName()), 160));
        item.put("bounds", bounds.flattenToString());
        item.put("clickable", node.isClickable());
        item.put("editable", node.isEditable());
        item.put("enabled", node.isEnabled());
        item.put("packageName", value(node.getPackageName()));
        output.put(item);

        for (int i = 0; i < node.getChildCount() && output.length() < 120; i++) {
            AccessibilityNodeInfo child = node.getChild(i);
            if (child == null) continue;
            List<Integer> childPath = new ArrayList<>(path);
            childPath.add(i);
            try {
                appendNode(child, childPath, depth + 1, output);
            } finally {
                child.recycle();
            }
        }
    }

    private boolean tapNode(String nodeId) {
        NodeReference reference = nodePaths.get(nodeId);
        if (reference == null) return false;
        AccessibilityNodeInfo node = findNode(reference.path);
        if (node == null) return false;
        try {
            Rect bounds = new Rect();
            node.getBoundsInScreen(bounds);
            boolean unchanged = reference.text.equals(value(node.getText()))
                    && reference.description.equals(value(node.getContentDescription()))
                    && reference.viewId.equals(value(node.getViewIdResourceName()))
                    && reference.bounds.equals(bounds.flattenToString());
            return unchanged && node.isEnabled() && node.isClickable()
                    && node.performAction(AccessibilityNodeInfo.ACTION_CLICK);
        } finally {
            node.recycle();
        }

        private boolean isExpectedPackage(String expectedPackage) {
            if (expectedPackage == null || expectedPackage.isEmpty()) return false;
            AccessibilityNodeInfo root = getRootInActiveWindow();
            if (root == null) return false;
            try {
                return expectedPackage.contentEquals(root.getPackageName());
            } finally {
                root.recycle();
            }
        }
    }

    private AccessibilityNodeInfo findNode(List<Integer> path) {
        AccessibilityNodeInfo current = getRootInActiveWindow();
        if (current == null) return null;
        for (Integer index : path) {
            AccessibilityNodeInfo child = current.getChild(index);
            current.recycle();
            if (child == null) return null;
            current = child;
        }
        return current;
    }

    private void tap(String requestId, int x, int y) {
        if (!insideScreen(x, y)) {
            reply(requestId, false, "Координаты нажатия выходят за пределы экрана.");
            return;
        }
        Path path = new Path();
        path.moveTo(x, y);
        boolean accepted = dispatchGesture(new GestureDescription.Builder()
                .addStroke(new GestureDescription.StrokeDescription(path, 0, 80))
                .build(), new GestureResultCallback() {
                    @Override
                    public void onCompleted(GestureDescription gestureDescription) {
                        reply(requestId, true, "Нажатие выполнено.");
                    }

                    @Override
                    public void onCancelled(GestureDescription gestureDescription) {
                        reply(requestId, false, "Android отменил нажатие.");
                    }
                }, null);
        if (!accepted) reply(requestId, false, "Android не принял жест нажатия.");
    }

    private void swipe(String requestId, JSONObject arguments) {
        int startX = arguments.optInt("start_x", -1);
        int startY = arguments.optInt("start_y", -1);
        int endX = arguments.optInt("end_x", -1);
        int endY = arguments.optInt("end_y", -1);
        if (!insideScreen(startX, startY) || !insideScreen(endX, endY)) {
            reply(requestId, false, "Координаты свайпа выходят за пределы экрана.");
            return;
        }
        Path path = new Path();
        path.moveTo(startX, startY);
        path.lineTo(endX, endY);
        boolean accepted = dispatchGesture(new GestureDescription.Builder()
                .addStroke(new GestureDescription.StrokeDescription(path, 0, 350))
                .build(), new GestureResultCallback() {
                    @Override
                    public void onCompleted(GestureDescription gestureDescription) {
                        reply(requestId, true, "Свайп выполнен.");
                    }

                    @Override
                    public void onCancelled(GestureDescription gestureDescription) {
                        reply(requestId, false, "Android отменил свайп.");
                    }
                }, null);
        if (!accepted) reply(requestId, false, "Android не принял жест свайпа.");
    }

    private boolean inputText(String text) {
        if (text.isEmpty() || text.length() > 4000) return false;
        AccessibilityNodeInfo root = getRootInActiveWindow();
        if (root == null) return false;
        try {
            AccessibilityNodeInfo focused = findFocusedEditable(root, 0);
            if (focused == null || !focused.isEnabled()) {
                if (focused != null) focused.recycle();
                return false;
            }
            try {
                Bundle args = new Bundle();
                args.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text);
                return focused.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args);
            } finally {
                focused.recycle();
            }
        } finally {
            root.recycle();
        }
    }

    private AccessibilityNodeInfo findFocusedEditable(AccessibilityNodeInfo node, int depth) {
        if (depth > 18) return null;
        if (node.isFocused() && node.isEditable()) return AccessibilityNodeInfo.obtain(node);
        for (int i = 0; i < node.getChildCount(); i++) {
            AccessibilityNodeInfo child = node.getChild(i);
            if (child == null) continue;
            AccessibilityNodeInfo found;
            try {
                found = findFocusedEditable(child, depth + 1);
            } finally {
                child.recycle();
            }
            if (found != null) return found;
        }
        return null;
    }

    private boolean insideScreen(int x, int y) {
        return x >= 0 && y >= 0 && x < getResources().getDisplayMetrics().widthPixels
                && y < getResources().getDisplayMetrics().heightPixels;
    }

    private static String value(CharSequence value) {
        return value == null ? "" : value.toString();
    }

    private static String compact(String value, int maxLength) {
        return value.length() <= maxLength ? value : value.substring(0, maxLength) + "…";
    }

    private void reply(String requestId, boolean success, String result) {
        Intent response = new Intent(AgentProtocol.RESULT);
        response.setPackage(getPackageName());
        response.putExtra(AgentProtocol.EXTRA_REQUEST_ID, requestId);
        response.putExtra(AgentProtocol.EXTRA_SUCCESS, success);
        response.putExtra(AgentProtocol.EXTRA_RESULT, result == null ? "" : result);
        sendBroadcast(response);
    }

    private static final class NodeReference {
        final List<Integer> path;
        final String text;
        final String description;
        final String viewId;
        final String bounds;

        NodeReference(List<Integer> path, String text, String description, String viewId,
                      String bounds) {
            this.path = path;
            this.text = text;
            this.description = description;
            this.viewId = viewId;
            this.bounds = bounds;
        }
    }
}
