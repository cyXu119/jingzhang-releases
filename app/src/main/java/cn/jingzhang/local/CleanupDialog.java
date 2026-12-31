package cn.jingzhang.local;

import android.widget.CheckBox;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.time.YearMonth;
import java.util.ArrayList;
import java.util.List;

/**
 * 只在用户打开月度整理时展示建议。所有组默认不选，提交前对照净消费变化。
 *
 * @author Codex
 * @date 2026/12/28
 */
final class CleanupDialog extends Ui {
    CleanupDialog(MainActivity host) {
        super(host);
    }

    void show(YearMonth month) {
        host.ledger().previewCleanup(month, plan -> {
            if (!host.isFinishing() && !host.isDestroyed()) {
                preview(month, plan);
            }
        }, host::message);
    }

    private void preview(YearMonth month, CleanupPlan plan) {
        Sheet.Builder builder = new Sheet.Builder(host)
            .setTitle(month.getMonthValue() + " 月账目整理");
        if (plan.undoMonth != null) {
            builder.setNeutralButton("撤销上次", (dialog, which) -> undo(plan));
        }
        if (plan.groups().isEmpty()) {
            builder.setMessage("暂无整理建议。未入账记录请看待核对。");
            showPrivate(builder);
            return;
        }
        ScrollView scroll = new ScrollView(host);
        LinearLayout list = column();
        pad(list, 22, 12);
        scroll.addView(list);
        add(list, small("只勾选确认的记录，下一步预览对收支的影响。"));
        List<CleanupPlan.Group> selected = new ArrayList<>();
        CleanupPlan.Action previous = null;
        for (CleanupPlan.Group group : plan.groups()) {
            if (group.action != previous) {
                heading(list, section(group.action));
                previous = group.action;
            } else {
                rule(list);
            }
            choice(list, group, selected);
        }
        builder.setView(scroll).setPositiveButton("预览变化", null);
        Sheet dialog = showPrivate(builder);
        dialog.primaryAction().setOnClickListener(view -> {
            if (selected.isEmpty()) {
                host.message("请先勾选确认的记录");
                return;
            }
            confirm(dialog, plan, selected);
        });
    }

    private static String section(CleanupPlan.Action action) {
        return switch (action) {
            case COMBINED_DEBIT -> "银行合并扣款";
            case DUPLICATE -> "疑似重复入账";
            case INVESTMENT -> "规律扣款";
            case ORDER -> "订单与扣款核对";
            case RECEIPT -> "确认同一笔，补全明细";
            case CATEGORY -> "补全待分类";
        };
    }

    private void choice(LinearLayout list, CleanupPlan.Group group, List<CleanupPlan.Group> selected) {
        CheckBox check = new CheckBox(host);
        check.setText(headingText(group, host.masked()));
        check.setTextSize(15);
        check.setTextColor(INK);
        check.setOnCheckedChangeListener((button, enabled) -> {
            if (enabled) {
                selected.add(group);
            } else {
                selected.remove(group);
            }
        });
        add(list, check);
        TextView detail = small(description(group, host.masked()));
        detail.setOnClickListener(view -> check.toggle());
        pad(detail, 5, 6);
        add(list, detail);
    }

    static String headingText(CleanupPlan.Group group, boolean masked) {
        String total = money(group.rows.get(0).getCents(), masked);
        return switch (group.action) {
            case COMBINED_DEBIT -> total + "  ·  合付 " + (group.rows.size() - 1) + " 笔";
            case DUPLICATE -> total + "  ·  两笔只计一次";
            case INVESTMENT -> group.rows.size() + " 笔 × " + total + "  ·  标为基金定投";
            case ORDER, RECEIPT -> total + "  ·  合并凭证，金额不变";
            case CATEGORY -> total + "  →  " + Categories.label(group.suggestion);
        };
    }

    static String description(CleanupPlan.Group group, boolean masked) {
        List<String> lines = new ArrayList<>();
        if (group.action == CleanupPlan.Action.COMBINED_DEBIT) {
            Entry bank = group.rows.get(0);
            String account = masked ? "" : "  ·  " + bank.getAccount();
            lines.add(STAMP.format(local(bank.getTime())) + account);
            for (Entry row : group.rows.subList(1, group.rows.size())) {
                lines.add((masked ? "支付明细" : title(row)) + "  " + money(row.getCents(), masked));
            }
            lines.add("保留支付宝明细，银行总额不再计入支出。");
        } else if (group.action == CleanupPlan.Action.INVESTMENT) {
            Entry first = group.rows.get(0);
            String account = masked ? "" : " · " + first.getAccount();
            lines.add(first.getChannel() + account + "\n仅在以下扣款都是基金定投时勾选，日常消费请跳过。");
            for (Entry row : group.rows) {
                lines.add(STAMP.format(local(row.getTime())));
            }
        } else if (group.action == CleanupPlan.Action.CATEGORY) {
            Entry row = group.suggestion;
            lines.add(STAMP.format(local(row.getTime())) + (masked ? "" : "  ·  " + title(row)));
            lines.add(row.details().basis());
        } else {
            for (Entry row : group.rows) {
                String text = STAMP.format(local(row.getTime())) + "  " + row.sourceNames();
                if (!masked && !row.getMerchant().isEmpty()) {
                    text += " · " + row.getMerchant();
                }
                if (!masked && !row.getAccount().isEmpty()) {
                    text += " · " + row.getAccount();
                }
                if (row.awaitingAmount()) {
                    text += "（无金额）";
                } else if (row.needsReview()) {
                    text += "（未入账）";
                }
                lines.add(text);
            }
        }
        return String.join("\n", lines);
    }

    private static String money(long cents, boolean masked) {
        return masked ? "••••" : yuan(cents);
    }

    static String impact(CleanupPlan plan, List<CleanupPlan.Group> groups, boolean masked) {
        long duplicate = 0L;
        long investment = 0L;
        int evidence = 0;
        int categories = 0;
        for (CleanupPlan.Group group : groups) {
            if (group.action == CleanupPlan.Action.DUPLICATE || group.action == CleanupPlan.Action.COMBINED_DEBIT) {
                duplicate += group.reduction;
            } else if (group.action == CleanupPlan.Action.INVESTMENT) {
                investment += group.reduction;
            } else if (group.action == CleanupPlan.Action.CATEGORY) {
                categories++;
            } else {
                evidence++;
            }
        }
        List<String> lines = new ArrayList<>();
        long after = plan.net - duplicate - investment;
        lines.add("本月净支出\n" + money(plan.net, masked) + "  →  " + money(after, masked) + "\n");
        if (duplicate > 0) {
            lines.add("去掉重复支出  " + money(duplicate, masked));
        }
        if (investment > 0) {
            lines.add("转为基金定投  " + money(investment, masked) + "\n保留逐笔扣款，在转账中查看。");
        }
        if (evidence > 0) {
            lines.add("合并 " + evidence + " 组凭证，收支不变。");
        }
        if (categories > 0) {
            lines.add("补全 " + categories + " 笔分类，收支不变。");
        }
        lines.add("\n仅可撤销最近一次整理。再次整理或修改涉及的账目后，原撤销记录失效。");
        return String.join("\n", lines);
    }

    private void confirm(Sheet parent, CleanupPlan plan, List<CleanupPlan.Group> selected) {
        showPrivate(new Sheet.Builder(host)
            .setTitle("确认整理这 " + selected.size() + " 组？")
            .setMessage(impact(plan, selected, host.masked()))
            .setNegativeButton("返回检查", null)
            .setPositiveButton("确认整理", (dialog, which) -> {
                parent.dismiss();
                host.ledger().applyCleanup(plan, selected, host::message);
            }));
    }

    private void undo(CleanupPlan plan) {
        YearMonth month = plan.undoMonth;
        showPrivate(new Sheet.Builder(host)
            .setTitle("撤销上次整理？")
            .setMessage("将 " + month.getYear() + " 年 " + month.getMonthValue()
                + " 月上次整理涉及的记录还原，其他账目不变。")

            .setPositiveButton("确认撤销", (dialog, which) -> host.ledger().undoCleanup(plan, host::message)));
    }
}
