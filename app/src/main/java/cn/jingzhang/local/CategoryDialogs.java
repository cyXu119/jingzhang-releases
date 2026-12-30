package cn.jingzhang.local;

import android.graphics.drawable.ColorDrawable;
import android.text.InputFilter;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ArrayAdapter;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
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
        chooseParent("消费分类", rules, parent -> children(rules, parent, selected));
    }

    /**
     * 分类图标与快捷记账页一致。自定义分类可以换行，长名称不会挤掉相邻列。
     */
    private void chooseParent(String title, CategoryRules rules, Consumer<String> callback) {
        List<String> parents = rules.choices("");
        int count = host.getResources().getConfiguration().screenWidthDp < NARROW_WIDTH ? 3 : 4;
        LinearLayout grid = column();
        Sheet sheet = new Sheet.Builder(host).setTitle(title).setView(grid).create();
        for (int start = 0; start < parents.size(); start += count) {
            LinearLayout line = row();
            for (int i = start; i < start + count; i++) {
                if (i >= parents.size()) {
                    fill(line, new View(host));
                    continue;
                }
                String name = parents.get(i);
                int color = categoryColor(name);
                LinearLayout item = column();
                item.setGravity(Gravity.CENTER);
                pad(item, 2, 10);
                item.addView(picture(categoryIcon(name), color, tint(color), 39, 21), dp(39), dp(39));
                gap(item, 5);
                center(item, name, 14, INK, true);
                fill(line, tap(item, 0, 14, () -> {
                    sheet.dismiss();
                    callback.accept(name);
                }));
            }
            add(grid, line);
        }
        sheet.show();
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
        showPrivate(new Sheet.Builder(host)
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
        Set<Entry> selected = new LinkedHashSet<>();
        ListView list = new ListView(host);
        list.setDivider(new ColorDrawable(WHITE));
        list.setDividerHeight(dp(8));
        ArrayAdapter<Entry> adapter = new ArrayAdapter<>(host, android.R.layout.simple_list_item_1, rows) {
            @Override
            public View getView(int index, View recycled, ViewGroup parent) {
                Entry row = rows.get(index);
                return candidate(row, selected.contains(row));
            }
        };
        list.setAdapter(adapter);
        Sheet sheet = new Sheet.Builder(host)
            .setTitle("选择同类消费")
            .setList(list)
            .setPositiveButton("选分类", (d, i) -> {
                if (!selected.isEmpty()) {
                    pick(path -> confirm(rules, new ArrayList<>(selected), path));
                }
            }).create();
        sheet.selectedAction("选分类", 0, "笔");
        list.setOnItemClickListener((parent, view, index, id) -> {
            Entry entry = rows.get(index);
            if (!selected.remove(entry)) {
                selected.add(entry);
            }
            sheet.selectedAction("选分类", selected.size(), "笔");
            adapter.notifyDataSetChanged();
        });
        sheet.show();
    }

    private View candidate(Entry row, boolean selected) {
        LinearLayout item = row();
        item.setBackground(surface(selected ? MINT : PAPER, 16));
        pad(item, 10, 11);
        item.addView(selectionMark(selected), dp(32), dp(32));
        gap(item, 6);
        LinearLayout labels = column();
        String name = title(row);
        add(labels, text(name, 14, INK, true));
        String detail = row.details().product();
        boolean description = !detail.isEmpty() && !detail.equals(name);
        if (!host.masked() && description) {
            gap(labels, 3);
            add(labels, small(detail));
        }
        gap(labels, 4);
        TextView stamp = single(STAMP.format(local(row.getTime())), 12, SUB, false);
        fit(stamp, 10, 12);
        add(labels, stamp);
        fill(item, labels);
        gap(item, 6);
        TextView total = single(shown(row.getCents()), 16, INK, true);
        fit(total, 10, 16);
        total.setMaxWidth(dp(host.getResources().getConfiguration().screenWidthDp * 0.36f));
        item.addView(total);
        item.setSelected(selected);
        return item;
    }

    /**
     * 分类批量变更前再次列明范围，不改交易金额或备注。
     */
    private void confirm(CategoryRules rules, List<Entry> selected, String path) {
        showPrivate(new Sheet.Builder(host)
            .setTitle("将 " + selected.size() + " 笔归入「" + Categories.display(path) + "」？")
            .setMessage("只修改选中的记录，保留其他明细，不自动建立商户规则。")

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
        int manageCustom = labels.size();
        labels.add("管理自定义分类  ·  " + rules.custom().size());
        labels.add("按手选记录学习  ·  " + (rules.learning() ? "已开启" : "已关闭"));
        List<String> keys = new ArrayList<>();
        for (Map.Entry<String, String> rule : rules.merchants().entrySet()) {
            String key = rule.getKey();
            keys.add(key);
            String state = rules.paused(key) ? "已暂停  ·  " : "";
            labels.add(state + key + "\n→  " + Categories.display(rule.getValue()));
        }
        int offset = labels.size() - keys.size();
        Sheet.Builder builder = new Sheet.Builder(host)
            .setTitle("分类与商户规则")

            .setNeutralButton("如何记住商户", (d, i) -> help());
        showPrivate(builder.setItems(labels.toArray(new String[0]), (d, i) -> {
            if (i == 0) {
                name(rules, "");
            } else if (i == 1) {
                parent(rules);
            } else if (i == manageCustom) {
                custom(rules);
            } else if (i < offset) {
                learning(rules);
            } else {
                rule(rules, keys.get(i - offset));
            }
        }));
    }

    private void learning(CategoryRules rules) {
        String action = rules.learning() ? "关闭学习" : "开启学习";
        showPrivate(new Sheet.Builder(host)
            .setTitle("按手选记录学习")
            .setMessage("近半年在同一商户至少 3 天手选相同分类，以后缺分类时自动补上。"
                + "用途有分歧就跳过。关闭后保留已有分类和商户规则。")
            .setNegativeButton("返回", (d, i) -> manage())
            .setPositiveButton(action, (d, i) -> {
                CategoryRules next = rules.copy();
                next.setLearning(!rules.learning());
                persist(rules, next, "");
            }));
    }

    /**
     * 明确规则范围和保护手动分类的约定。
     */
    private void help() {
        LinearLayout help = column();
        add(help, option(R.drawable.v_pencil, "编辑一笔支出", "选好分类，勾选记住商户后保存。", null));
        rule(help);
        add(help, option(R.drawable.v_tags, "下次自动归类", "仅针对具体商户。支付渠道和综合平台不适用。", null));
        rule(help);
        add(help, option(R.drawable.v_layers, "点已有规则调整", "可停用、移除，或预览后应用到历史记录。", null));
        showPrivate(new Sheet.Builder(host).setTitle("如何记住商户").setView(help));
    }

    /**
     * 创建二级分类前先选父级。
     */
    private void parent(CategoryRules rules) {
        chooseParent("选择一级分类", rules, parent -> name(rules, parent));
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
        showPrivate(new Sheet.Builder(host)
            .setView(input)
            .setTitle(title)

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
        showPrivate(new Sheet.Builder(host)
            .setTitle("自定义分类")
            .setItems(paths.toArray(new String[0]), (d, i) -> remove(rules, paths.get(i))));
    }

    /**
     * 避免误触直接移除。
     */
    private void remove(CategoryRules rules, String path) {
        showPrivate(new Sheet.Builder(host)
            .setTitle("移除「" + Categories.display(path) + "」？")
            .setMessage("只移除分类选项，历史记录仍保留原分类。")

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
        showPrivate(new Sheet.Builder(host)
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
        showPrivate(new Sheet.Builder(host)
            .setTitle("删除「" + key + "」的规则？")
            .setMessage("之前的账目保持不变。")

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
        showPrivate(new Sheet.Builder(host)
            .setTitle("将历史消费归入「" + Categories.display(path) + "」？")
            .setMessage("所有月份中商户为「" + key + "」的 " + matches.size() + " 笔" + total
                + "。跳过手动分类，确认后会锁定这批记录的分类。")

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
