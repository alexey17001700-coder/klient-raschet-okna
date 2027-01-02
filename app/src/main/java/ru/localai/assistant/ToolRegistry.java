package ru.localai.assistant;

import org.json.JSONException;
import org.json.JSONObject;

import java.util.Arrays;
import java.util.Collections;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

final class ToolRegistry {
    interface Tool {
        String name();
        String description();
        JSONObject validate(JSONObject arguments) throws JSONException;
        void execute(MainActivity activity, JSONObject arguments);
    }

    private static final Map<String, Tool> TOOLS;

    static {
        Map<String, Tool> tools = new LinkedHashMap<>();
        register(tools, simple("get_ui_tree", "Read the active screen tree."));
        register(tools, stringArgument("tap_node", "Click a clickable node from the latest UI tree.", "node_id", 64));
        register(tools, coordinates("tap", "Tap screen coordinates.", Arrays.asList("x", "y")));
        register(tools, coordinates("swipe", "Swipe between two screen points.",
                Arrays.asList("start_x", "start_y", "end_x", "end_y")));
        register(tools, stringArgument("input_text", "Enter text into the focused editable field.", "text", 4000));
        register(tools, simple("press_back", "Perform Android Back."));
        register(tools, stringArgument("open_app", "Open an installed app by package name.", "package_name", 255));
        register(tools, stringArgument("finish", "Finish the current task.", "reason", 500));
        TOOLS = Collections.unmodifiableMap(tools);
    }

    static Tool get(String name) {
        return TOOLS.get(name);
    }

    static List<Tool> all() {
        return Collections.unmodifiableList(new ArrayList<>(TOOLS.values()));
    }

    static void execute(MainActivity activity, String name, JSONObject arguments) {
        Tool tool = get(name);
        if (tool == null) {
            activity.addToolLog("Неизвестный инструмент отклонён: " + name);
            return;
        }
        try {
            tool.execute(activity, tool.validate(arguments));
        } catch (JSONException error) {
            activity.addToolLog("Инструмент отклонён: " + error.getMessage());
        }
    }

    private static Tool simple(String name, String description) {
        return new Tool() {
            public String name() { return name; }
            public String description() { return description; }
            public JSONObject validate(JSONObject arguments) { return new JSONObject(); }
            public void execute(MainActivity activity, JSONObject arguments) {
                activity.executeToolFromRegistry(name, arguments);
            }
        };
    }

    private static Tool stringArgument(String name, String description, String key, int maxLength) {
        return new Tool() {
            public String name() { return name; }
            public String description() { return description; }
            public JSONObject validate(JSONObject arguments) throws JSONException {
                String value = arguments.optString(key, "");
                if (value.isEmpty() || value.length() > maxLength) {
                    throw new JSONException("Параметр " + key + " пуст или превышает лимит.");
                }
                JSONObject clean = new JSONObject();
                clean.put(key, value);
                return clean;
            }
            public void execute(MainActivity activity, JSONObject arguments) {
                activity.executeToolFromRegistry(name, arguments);
            }
        };
    }

    private static Tool coordinates(String name, String description, List<String> keys) {
        return new Tool() {
            public String name() { return name; }
            public String description() { return description; }
            public JSONObject validate(JSONObject arguments) throws JSONException {
                JSONObject clean = new JSONObject();
                for (String key : keys) {
                    if (!arguments.has(key) || arguments.isNull(key)) {
                        throw new JSONException("Не указана координата " + key + ".");
                    }
                    int value = arguments.getInt(key);
                    if (value < 0 || value > 10000) {
                        throw new JSONException("Координата " + key + " вне допустимого диапазона.");
                    }
                    clean.put(key, value);
                }
                return clean;
            }
            public void execute(MainActivity activity, JSONObject arguments) {
                activity.executeToolFromRegistry(name, arguments);
            }
        };
    }

    private static void register(Map<String, Tool> tools, Tool tool) {
        tools.put(tool.name(), tool);
    }

    private ToolRegistry() {}
}
