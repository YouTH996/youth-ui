package cn.youth996.ui.automation;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/**
 * 自动化任务持久化（SharedPreferences + JSON）。
 */
public final class AutomationStore {

    public static final String PREFS_NAME = "automation_settings";
    private static final String KEY_TASKS = "tasks";

    private static List<AutomationTask> cache;

    private AutomationStore() {
    }

    public static synchronized List<AutomationTask> all(Context context) {
        ensureLoaded(context);
        return new ArrayList<>(cache);
    }

    public static synchronized int count(Context context) {
        ensureLoaded(context);
        return cache.size();
    }

    public static synchronized AutomationTask byId(Context context, String id) {
        ensureLoaded(context);
        for (AutomationTask task : cache) {
            if (task.id.equals(id)) {
                return task;
            }
        }
        return null;
    }

    public static synchronized void save(Context context, AutomationTask task) {
        ensureLoaded(context);
        boolean replaced = false;
        for (int i = 0; i < cache.size(); i++) {
            if (cache.get(i).id.equals(task.id)) {
                cache.set(i, task);
                replaced = true;
                break;
            }
        }
        if (!replaced) {
            cache.add(task);
        }
        persist(context);
    }

    public static synchronized void remove(Context context, String id) {
        ensureLoaded(context);
        for (int i = 0; i < cache.size(); i++) {
            if (cache.get(i).id.equals(id)) {
                cache.remove(i);
                break;
            }
        }
        persist(context);
    }

    public static synchronized void setEnabled(Context context, String id, boolean enabled) {
        ensureLoaded(context);
        for (AutomationTask task : cache) {
            if (task.id.equals(id)) {
                task.enabled = enabled;
                break;
            }
        }
        persist(context);
    }

    private static void persist(Context context) {
        JSONArray array = new JSONArray();
        for (AutomationTask task : cache) {
            try {
                array.put(task.toJson());
            } catch (Exception ignored) {
            }
        }
        prefs(context).edit().putString(KEY_TASKS, array.toString()).apply();
        // 任务变化后重新建立触发基线，避免保存瞬间误触发
        AutomationEngine.get(context).refresh();
    }

    private static void ensureLoaded(Context context) {
        if (cache != null) {
            return;
        }
        cache = new ArrayList<>();
        String raw = prefs(context).getString(KEY_TASKS, null);
        if (raw == null || raw.isEmpty()) {
            return;
        }
        try {
            JSONArray array = new JSONArray(raw);
            for (int i = 0; i < array.length(); i++) {
                JSONObject json = array.optJSONObject(i);
                if (json != null) {
                    cache.add(AutomationTask.fromJson(json));
                }
            }
        } catch (Exception ignored) {
        }
    }

    private static SharedPreferences prefs(Context context) {
        return context.getApplicationContext()
                .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
    }
}
