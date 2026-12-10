package cn.youth996.ui.automation;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * 自动化任务模型：一组触发条件 + 一组顺序执行的动作。
 *
 * 参考叁迪桌面的「条件联动」：
 * 条件满足（由不满足变为满足）时执行动作组；条件支持「并且 / 或者」。
 */
public class AutomationTask {

    public static final String LOGIC_AND = "AND";
    public static final String LOGIC_OR = "OR";

    public String id;
    public String name;
    public boolean enabled = true;
    /** AND = 所有条件同时满足；OR = 任一条件满足 */
    public String logic = LOGIC_AND;

    public final List<Condition> conditions = new ArrayList<>();
    public final List<Action> actions = new ArrayList<>();

    public AutomationTask() {
        id = UUID.randomUUID().toString();
    }

    /** 触发条件：来源为车辆特性（feature）或车辆状态快照（vehicle） */
    public static class Condition {
        public String source = AutomationCatalog.SOURCE_FEATURE;
        public String key = "";
        public String op = AutomationCatalog.OP_EQ;
        public int value;
    }

    /** 动作：车辆特性写入 / 延迟 / 语音 / 应用 / 音乐 / 音量 / 后备箱 / 门锁 */
    public static class Action {
        public String type = "feature";
        public String key = "";
        public int value;
        public int delayMs = 1000;
        public String text = "";
        public String packageName = "";
    }

    public AutomationTask copy() {
        AutomationTask task = new AutomationTask();
        task.id = id;
        task.name = name;
        task.enabled = enabled;
        task.logic = logic;
        for (Condition c : conditions) {
            Condition copy = new Condition();
            copy.source = c.source;
            copy.key = c.key;
            copy.op = c.op;
            copy.value = c.value;
            task.conditions.add(copy);
        }
        for (Action a : actions) {
            Action copy = new Action();
            copy.type = a.type;
            copy.key = a.key;
            copy.value = a.value;
            copy.delayMs = a.delayMs;
            copy.text = a.text;
            copy.packageName = a.packageName;
            task.actions.add(copy);
        }
        return task;
    }

    public JSONObject toJson() throws JSONException {
        JSONObject json = new JSONObject();
        json.put("id", id);
        json.put("name", name);
        json.put("enabled", enabled);
        json.put("logic", logic);

        JSONArray conditionArray = new JSONArray();
        for (Condition c : conditions) {
            JSONObject item = new JSONObject();
            item.put("source", c.source);
            item.put("key", c.key);
            item.put("op", c.op);
            item.put("value", c.value);
            conditionArray.put(item);
        }
        json.put("conditions", conditionArray);

        JSONArray actionArray = new JSONArray();
        for (Action a : actions) {
            JSONObject item = new JSONObject();
            item.put("type", a.type);
            item.put("key", a.key);
            item.put("value", a.value);
            item.put("delayMs", a.delayMs);
            item.put("text", a.text);
            item.put("package", a.packageName);
            actionArray.put(item);
        }
        json.put("actions", actionArray);
        return json;
    }

    public static AutomationTask fromJson(JSONObject json) {
        AutomationTask task = new AutomationTask();
        task.id = json.optString("id", task.id);
        task.name = json.optString("name", "未命名任务");
        task.enabled = json.optBoolean("enabled", true);
        task.logic = json.optString("logic", LOGIC_AND);

        JSONArray conditionArray = json.optJSONArray("conditions");
        if (conditionArray != null) {
            for (int i = 0; i < conditionArray.length(); i++) {
                JSONObject item = conditionArray.optJSONObject(i);
                if (item == null) {
                    continue;
                }
                Condition c = new Condition();
                c.source = item.optString("source", AutomationCatalog.SOURCE_FEATURE);
                c.key = item.optString("key", "");
                c.op = item.optString("op", AutomationCatalog.OP_EQ);
                c.value = item.optInt("value", 0);
                if (!c.key.isEmpty()) {
                    task.conditions.add(c);
                }
            }
        }

        JSONArray actionArray = json.optJSONArray("actions");
        if (actionArray != null) {
            for (int i = 0; i < actionArray.length(); i++) {
                JSONObject item = actionArray.optJSONObject(i);
                if (item == null) {
                    continue;
                }
                Action a = new Action();
                a.type = item.optString("type", "feature");
                a.key = item.optString("key", "");
                a.value = item.optInt("value", 0);
                a.delayMs = item.optInt("delayMs", 1000);
                a.text = item.optString("text", "");
                a.packageName = item.optString("package", "");
                task.actions.add(a);
            }
        }
        return task;
    }
}
