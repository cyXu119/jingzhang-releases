package cn.jingzhang.local;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 本人明确选择的商户规则和自定义分类。发布到界面后只读，修改时使用副本。
 *
 * @author Codex
 * @date 2026/12/28
 */
final class CategoryRules {
    static final int NAME_LIMIT = 10;

    /**
     * 自定义分类的完整路径。
     */
    private final Set<String> custom = new LinkedHashSet<>();

    /**
     * 同一商户最多保留一个目标分类。
     */
    private final Map<String, String> merchants = new LinkedHashMap<>();

    /**
     * 暂停使用但仍可恢复的商户规则。
     */
    private final Set<String> paused = new LinkedHashSet<>();

    /**
     * 关闭时仍保留本人明确设置的商户规则。
     */
    private Boolean learning;

    /**
     * 保存成功后才替换正在使用的规则。
     */
    CategoryRules copy() {
        CategoryRules next = new CategoryRules();
        next.custom.addAll(custom);
        next.merchants.putAll(merchants);
        next.paused.addAll(paused);
        next.learning = learning;
        return next;
    }

    boolean learning() {
        return !Boolean.FALSE.equals(learning);
    }

    void setLearning(boolean enabled) {
        learning = enabled;
    }

    boolean exists(String path) {
        int split = path.indexOf('/');
        if (split < 0) {
            return choices("").contains(path);
        }
        return choices(Categories.parent(path)).contains(path.substring(split + 1));
    }

    Map<String, String> merchants() {
        return Collections.unmodifiableMap(merchants);
    }

    Set<String> custom() {
        return Collections.unmodifiableSet(custom);
    }

    List<String> choices(String parent) {
        return Categories.choices(parent, custom);
    }

    /**
     * 校验分类名称并只允许两级路径。
     */
    String add(String parent, String value) {
        String name = Facts.tidy(value);
        boolean invalid = name.isEmpty() || name.contains("/") || name.length() > NAME_LIMIT;
        if (invalid) {
            return "分类名需为 1 到 10 个字，不能包含斜杠";
        }
        if (Categories.UNASSIGNED.equals(name) || choices(parent).contains(name)) {
            return "名称已使用，请换一个";
        }
        if (!parent.isEmpty() && !choices("").contains(parent)) {
            return "请先选择一级分类";
        }
        custom.add(parent.isEmpty() ? name : parent + "/" + name);
        return "";
    }

    /**
     * 收起自定义项时保留历史记录，仍有子类或规则使用的分类不能直接移除。
     */
    String remove(String path) {
        if (merchants.containsValue(path)) {
            return "请先调整使用此分类的商户规则";
        }
        for (String item : custom) {
            if (item.startsWith(path + "/")) {
                return "请先移除下面的二级分类";
            }
        }
        return custom.remove(path) ? "" : "仅支持移除自定义分类";
    }

    /**
     * 只记住明确商户。新选择同时恢复先前暂停的规则。
     */
    boolean remember(String merchant, String path) {
        String key = Categories.merchantKey(merchant);
        if (key.isEmpty() || path.isEmpty()) {
            return false;
        }
        merchants.put(key, path);
        paused.remove(key);
        return true;
    }

    boolean paused(String key) {
        return paused.contains(key);
    }

    /**
     * 暂停和启用都只作用于后续识别。
     */
    void toggle(String key) {
        if (merchants.containsKey(key) && !paused.remove(key)) {
            paused.add(key);
        }
    }

    /**
     * 删除规则不重写已入账的历史。
     */
    void forget(String key) {
        merchants.remove(key);
        paused.remove(key);
    }

    /**
     * 识别新账或已补全的账目。手选的分类始终保留。
     */
    void apply(Entry row) {
        if (!Categories.applicable(row)) {
            return;
        }
        String key = Categories.merchantKey(row.getMerchant());
        String path = merchants.get(key);
        boolean matched = path != null && !paused(key) && row.getKind() == Entry.Kind.EXPENSE;
        if (matched) {
            Categories.assign(row, path, PurchaseDetails.RULE);
        } else {
            Categories.infer(row, "", "");
        }
    }

    /**
     * 选择历史回填时仅处理该商户的已入账消费，排除手动选择和旧版人工修改。
     */
    static boolean eligible(Entry row, String key) {
        boolean purchase = row.posted() && row.getKind() == Entry.Kind.EXPENSE;
        if (key.isEmpty() || !purchase) {
            return false;
        }
        boolean same = key.equals(Categories.merchantKey(row.getMerchant()));
        return same && !PurchaseDetails.USER.equals(row.details().basis());
    }

    /**
     * 以独立密文保存分类设置，避免商户名出现在系统偏好中。
     */
    JSONObject encode() throws JSONException {
        JSONObject data = new JSONObject();
        data.put("custom", new JSONArray(custom));
        data.put("learning", learning());
        JSONArray rules = new JSONArray();
        for (Map.Entry<String, String> pair : merchants.entrySet()) {
            JSONObject item = new JSONObject();
            item.put("key", pair.getKey());
            item.put("path", pair.getValue());
            item.put("paused", paused(pair.getKey()));
            rules.put(item);
        }
        data.put("rules", rules);
        return data;
    }

    /**
     * 从本机账本恢复规则。无规则的旧版使用空目录。
     */
    static CategoryRules decode(JSONObject data) throws JSONException {
        CategoryRules result = new CategoryRules();
        result.setLearning(data.optBoolean("learning", true));
        JSONArray paths = data.getJSONArray("custom");
        for (int i = 0; i < paths.length(); i++) {
            result.custom.add(paths.getString(i));
        }
        JSONArray rules = data.getJSONArray("rules");
        for (int i = 0; i < rules.length(); i++) {
            JSONObject item = rules.getJSONObject(i);
            String key = item.getString("key");
            result.merchants.put(key, item.getString("path"));
            if (item.getBoolean("paused")) {
                result.paused.add(key);
            }
        }
        return result;
    }
}
