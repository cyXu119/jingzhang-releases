package cn.jingzhang.local;

import android.app.AlertDialog;
import android.text.InputFilter;
import android.view.View;
import android.widget.EditText;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

/**
 * 主动整理账目时才显示分类选择和规则管理，不干扰付款流程。
 *
 * @author Codex
 * @date 2026/12/28
 */
final class CategoryDialogs extends Ui {
    CategoryDialogs(MainActivity host) {
        super(host);
    }

    /**
     * 可选择一级分类，也可以继续选更细的用途。
     */
    void pick(Consumer<String> selected) {
        CategoryRules rules = host.ledger().rules();
        List<String> parents = rules.choices("");
        showPrivate(new AlertDialog.Builder(host)
            .setTitle("消费分类")
            .setItems(parents.toArray(new String[0]), (d, i) -> children(rules, parents.get(i), selected))
            .setNegativeButton("取消", null));
    }

    /**
     * 没有细类的分类只需点一次。
     */
    private void children(CategoryRules rules, String name, Consumer<String> selected) {
        List<String> children = rules.choices(name);
        if (children.isEmpty()) {
            selected.accept(name);
            return;
        }
        children.add(0, "只选「" + name + "」");
        showPrivate(new AlertDialog.Builder(host)
            .setTitle(name)
            .setItems(children.toArray(new String[0]), (d, i) -> {
                String path = i == 0 ? name : name + "/" + children.get(i);
                selected.accept(path);
            })
            .setNegativeButton("返回上一级", (d, i) -> pick(selected)));
    }

    /**
     * 待分类清单只处理用户明确勾选的消费。
     */
    void batch(List<Entry> rows) {
        CategoryRules rules = host.ledger().rules();
        boolean[] checked = new boolean[rows.size()];
        String[] labels = new String[rows.size()];
        for (int i = 0; i < rows.size(); i++) {
            Entry row = rows.get(i);
            String value = host.masked() ? "••••" : yuan(row.getCents());
            String detail = row.details().product();
            labels[i] = title(row) + (detail.isEmpty() ? "" : " · " + detail) + "\n"
                + STAMP.format(local(row.getTime())) + "    " + value;
        }
        showPrivate(new AlertDialog.Builder(host)
            .setTitle("选择用途相同的消费")
            .setMultiChoiceItems(labels, checked, (d, i, on) -> checked[i] = on)
            .setNegativeButton("取消", null)
            .setPositiveButton("选分类", (d, i) -> {
                List<Entry> selected = new ArrayList<>();
                for (int index = 0; index < checked.length; index++) {
                    if (checked[index]) {
                        selected.add(rows.get(index));
                    }
                }
                if (selected.isEmpty()) {
                    host.message("未选择账目，未做更改");
                    return;
                }
                pick(path -> confirm(rules, selected, path));
            }));
    }

    /**
     * 分类批量变更前再次列明范围，不改交易金额或备注。
     */
    private void confirm(CategoryRules rules, List<Entry> selected, String path) {
        showPrivate(new AlertDialog.Builder(host)
            .setTitle("将 " + selected.size() + " 笔归入「" + Categories.display(path) + "」？")
            .setMessage("只修改选中的记录，保留其他明细，不自动建立商户规则。")
            .setNegativeButton("取消", null)
            .setPositiveButton("确认分类", (d, i) ->
                host.ledger().organize(rules, null, selected, path, host::message)));
    }

    /**
     * 列出规则状态和自定义分类入口。
     */
    void manage() {
        if (!host.ledger().ready()) {
            host.message("请稍候再打开账本");
            return;
        }
        CategoryRules rules = host.ledger().rules();
        List<String> labels = new ArrayList<>();
        labels.add("新建一级分类");
        labels.add("新建二级分类");
        labels.add("管理自定义分类  ·  " + rules.custom().size());
        List<String> keys = new ArrayList<>();
        for (Map.Entry<String, String> rule : rules.merchants().entrySet()) {
            String key = rule.getKey();
            keys.add(key);
            String state = rules.paused(key) ? "已暂停  ·  " : "";
            labels.add(state + key + "\n→  " + Categories.display(rule.getValue()));
        }
        int offset = labels.size() - keys.size();
        AlertDialog.Builder builder = new AlertDialog.Builder(host)
            .setTitle("分类与商户规则")
            .setNegativeButton("关闭", null)
            .setNeutralButton("如何记住商户", (d, i) -> help());
        showPrivate(builder.setItems(labels.toArray(new String[0]), (d, i) -> {
            if (i == 0) {
                name(rules, "");
            } else if (i == 1) {
                parent(rules);
            } else if (i < offset) {
                custom(rules);
            } else {
                rule(rules, keys.get(i - offset));
            }
        }));
    }

    /**
     * 明确规则范围和保护手动分类的约定。
     */
    private void help() {
        showPrivate(new AlertDialog.Builder(host)
            .setTitle("只记住具体商户")
            .setMessage("打开一笔支出，选择分类并勾选「记住这个商户」，保存后同名商户自动归类。"
                + "支付渠道、综合平台和未知商户不适用。不同用途常混在一起的店铺，建议只改本笔。"
                + "\n\n点击已有规则可以调整、停用、移除，或先预览再应用到历史记录。")
            .setPositiveButton("知道了", null));
    }

    /**
     * 创建二级分类前先选父级。
     */
    private void parent(CategoryRules rules) {
        List<String> parents = rules.choices("");
        showPrivate(new AlertDialog.Builder(host)
            .setTitle("归到哪个一级分类？")
            .setItems(parents.toArray(new String[0]), (d, i) -> name(rules, parents.get(i)))
            .setNegativeButton("取消", null));
    }

    /**
     * 检查重复名称后保存新分类。
     */
    private void name(CategoryRules rules, String parent) {
        EditText input = new EditText(host);
        input.setSingleLine(true);
        input.setFilters(new InputFilter[]{new InputFilter.LengthFilter(CategoryRules.NAME_LIMIT)});
        input.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);
        input.setHint("最多 10 个字");
        String title = parent.isEmpty() ? "新建一级分类" : parent + "  ·  新建二级分类";
        showPrivate(new AlertDialog.Builder(host)
            .setView(input)
            .setTitle(title)
            .setNegativeButton("取消", null)
            .setPositiveButton("保存", (d, i) -> {
                CategoryRules next = rules.copy();
                String error = next.add(parent, input.getText().toString());
                persist(rules, next, error);
            }));
    }

    /**
     * 移除自定义选项时保留已入账的分类。
     */
    private void custom(CategoryRules rules) {
        if (rules.custom().isEmpty()) {
            host.message("尚未新建分类");
            return;
        }
        List<String> paths = new ArrayList<>(rules.custom());
        showPrivate(new AlertDialog.Builder(host)
            .setTitle("自定义分类")
            .setItems(paths.toArray(new String[0]), (d, i) -> remove(rules, paths.get(i)))
            .setNegativeButton("关闭", null));
    }

    /**
     * 避免误触直接移除。
     */
    private void remove(CategoryRules rules, String path) {
        showPrivate(new AlertDialog.Builder(host)
            .setTitle("移除「" + Categories.display(path) + "」？")
            .setMessage("只移除分类选项，历史记录仍保留原分类。")
            .setNegativeButton("取消", null)
            .setPositiveButton("移除", (d, i) -> {
                CategoryRules next = rules.copy();
                persist(rules, next, next.remove(path));
            }));
    }

    /**
     * 编辑规则只影响下一次识别，回填旧账另行确认。
     */
    private void rule(CategoryRules rules, String key) {
        String path = rules.merchants().get(key);
        String change = rules.paused(key) ? "重新启用" : "暂停使用";
        String[] actions = {"更改分类并启用", change, "预览并应用到历史", "删除规则"};
        showPrivate(new AlertDialog.Builder(host)
            .setTitle(key + "\n" + Categories.display(path))
            .setItems(actions, (d, i) -> {
                CategoryRules next = rules.copy();
                switch (i) {
                    case 0:
                        pick(value -> {
                            boolean ok = next.remember(key, value);
                            persist(rules, next, ok ? "" : "请使用具体商户");
                        });
                        break;
                    case 1:
                        next.toggle(key);
                        persist(rules, next, "");
                        break;
                    case 2:
                        history(rules, key, path);
                        break;
                    default:
                        forget(rules, key);
                        break;
                }
            })
            .setNegativeButton("返回", (d, i) -> manage()));
    }

    /**
     * 删除规则不会批量更改交易分类。
     */
    private void forget(CategoryRules rules, String key) {
        showPrivate(new AlertDialog.Builder(host)
            .setTitle("删除「" + key + "」的规则？")
            .setMessage("之前的账目保持不变。")
            .setNegativeButton("取消", null)
            .setPositiveButton("删除", (d, i) -> {
                CategoryRules next = rules.copy();
                next.forget(key);
                persist(rules, next, "");
            }));
    }

    /**
     * 只选完整商户名相同且分类确实需要改变的已入账支出。
     */
    private void history(CategoryRules rules, String key, String path) {
        List<Entry> matches = new ArrayList<>();
        long sum = 0;
        for (Entry row : host.ledger().entries()) {
            if (!CategoryRules.eligible(row, key)) {
                continue;
            }
            if (!path.equals(Categories.path(row)) || row.needsCategory()) {
                matches.add(row);
                sum += row.getCents();
            }
        }
        if (matches.isEmpty()) {
            host.message("没有需要改动的历史消费");
            return;
        }
        String total = host.masked() ? "" : "，共 " + yuan(sum);
        showPrivate(new AlertDialog.Builder(host)
            .setTitle("将历史消费归入「" + Categories.display(path) + "」？")
            .setMessage("所有月份中商户为「" + key + "」的 " + matches.size() + " 笔" + total
                + "。跳过手动分类，确认后会锁定这批记录的分类。")
            .setNegativeButton("取消", null)
            .setPositiveButton("应用", (d, i) ->
                host.ledger().organize(rules, null, matches, path, host::message)));
    }

    /**
     * 校验不通过时保留正在使用的设置。
     */
    private void persist(CategoryRules rules, CategoryRules next, String error) {
        if (!error.isEmpty()) {
            host.message(error);
            return;
        }
        host.ledger().organize(rules, next, Collections.emptyList(), "", host::message);
    }
}
