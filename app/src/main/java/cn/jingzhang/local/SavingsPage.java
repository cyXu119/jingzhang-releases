package cn.jingzhang.local;

import android.app.AlertDialog;
import android.text.InputType;
import android.view.Gravity;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.List;
import java.util.function.IntConsumer;
import java.util.function.LongConsumer;

/**
 * 用实付均价和用户可调整的单次替代成本试算。所有金额以分计算，试算不改变账本。
 *
 * @author Codex
 * @date 2026/12/29
 */
final class SavingsPage extends Ui {
    /**
     * 零成本仅适用于替代项。
     */
    private static final java.util.regex.Pattern FREE = java.util.regex.Pattern.compile("0+([.]0{1,2})?");

    /**
     * 可修改的默认替代餐费。
     */
    private static final long MEAL = 1_200L;

    /**
     * 每月替换的最大次数。
     */
    private static final int MAX_COUNT = 99;

    /**
     * 没有真实数据时允许用户输入参考单价。
     */
    private long baseline;

    /**
     * 替代餐费。
     */
    private long mealCost = MEAL;

    /**
     * 替换的外卖订单数。
     */
    private int meals = 2;

    /**
     * 饮品试算每次替代成本。
     */
    private long drinkCost = 500L;

    /**
     * 替换的饮品消费笔数。
     */
    private int drinks = 2;

    SavingsPage(MainActivity host) {
        super(host);
    }

    void show(LinearLayout page, LedgerStats stats) {
        List<Entry> orders = stats.expenses(LedgerStats.DELIVERY);
        long amount = orders.isEmpty() ? baseline : SpendingInsight.unit(orders);
        long each = amount - mealCost;
        boolean ready = amount > 0;
        star(page, 69);
        gap(page, 10);
        center(page, ready ? resultLabel(each) : "先确定每单外卖多少钱", 17, INK, true);
        gap(page, 6);
        center(page, ready ? shown(Math.abs(each * meals)) : "—", 35, GREEN, true);
        gap(page, 8);
        if (ready) {
            String comparison = "每次" + (each >= 0 ? "少花 " : "多花 ") + Money.format(Math.abs(each));
            center(page, comparison + " 元，一个月换 " + meals + " 顿。", 14, SUB, false);
        }
        gap(page, 17);
        LinearLayout box = card();
        pad(box, 16, 16);
        count(box, "每月少点几次外卖？", meals, value -> meals = value);
        gap(box, 11);
        if (orders.isEmpty()) {
            add(box, small("所选月份还没有外卖支出。可输入自己的参考价，仅用于本次试算。"));
            gap(box, 8);
            String label = ready ? "参考单价 " + shown(amount) : "输入外卖单价";
            add(box, pill(label, GREEN, MINT, () -> price("每单外卖价格", baseline, false, v -> baseline = v)));
        } else {
            String price = Money.format(amount);
            add(box, small(stats.period() + " 共 " + orders.size() + " 笔外卖，平均每单 " + price + " 元。"));
        }
        gap(box, 16);
        rule(box);
        gap(box, 16);
        add(box, text("换成食堂或自己做，每顿多少钱？", 15, INK, true));
        gap(box, 14);
        costs(box);
        add(page, box);
        gap(page, 13);
        LinearLayout math = card();
        LinearLayout bar = row();
        fill(bar, text("这笔钱怎么算？", 16, INK, true));
        bar.addView(pill("重置", GREEN, 0, this::reset));
        add(math, bar);
        if (ready) {
            pair(math, "少点外卖   " + Money.format(amount) + " × " + meals, shown(amount * meals));
            pair(math, "替代餐费   " + Money.format(mealCost) + " × " + meals, shown(mealCost * meals));
            rule(math);
            pair(math, "每月差额", shown(each * meals));
        } else {
            pair(math, "预计差额", "等待输入参考单价");
        }
        add(page, math);
        gap(page, 10);
        add(page, small("试算基于每次实付均价和假设的替代成本，不含退款，不会修改账目。"));
    }

    private String resultLabel(long each) {
        return each < 0 ? "预计每月多花" : each == 0 ? "预计每月支出不变" : "预计每月少花";
    }

    private void reset() {
        meals = 2;
        mealCost = MEAL;
        baseline = 0;
        host.render();
    }

    private void costs(LinearLayout box) {
        LinearLayout choices = row();
        boolean custom = true;
        for (long value : new long[]{800, MEAL, 1_500}) {
            custom &= value != mealCost;
            chip(choices, value / 100 + " 元", value == mealCost, () -> {
                mealCost = value;
                host.render();
            });
            gap(choices, 6);
        }
        chip(choices, custom ? shown(mealCost) : "自定义", custom,
            () -> price("每顿替代餐费", mealCost, true, v -> mealCost = v));
        add(box, choices);
    }

    private void chip(LinearLayout choices, String label, boolean selected, Runnable action) {
        TextView button = pill(label, selected ? WHITE : GREEN, selected ? GREEN : MINT, action);
        button.setMaxLines(2);
        pad(button, 2, 9);
        button.setSelected(selected);
        fill(choices, button);
    }

    private void price(String title, long current, boolean zeroAllowed, LongConsumer change) {
        EditText value = input("金额（元）", 13);
        value.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL);
        value.setText(Money.input(current));
        value.selectAll();
        pad(value, 22, 15);
        AlertDialog dialog = showPrivate(new AlertDialog.Builder(host).setTitle(title).setView(value)
            .setPositiveButton("确定", null).setNegativeButton("取消", null));
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(view -> {
            String raw = value.getText().toString().trim();
            Long cents = Money.parse(raw);
            if (zeroAllowed && FREE.matcher(raw).matches()) {
                cents = 0L;
            }
            if (cents == null || raw.startsWith("-")) {
                value.setError("请输入有效金额，最多两位小数");
                return;
            }
            change.accept(cents);
            dialog.dismiss();
            host.render();
        });
    }

    /**
     * 次数允许降到零，便于与不调整习惯的情形对比。
     */
    private void count(LinearLayout box, String label, int value, IntConsumer change) {
        LinearLayout item = row();
        fill(item, text(label, 15, INK, true));
        item.addView(actionIcon(R.drawable.v_minus, "减少次数", GREEN, MINT, 38,
            () -> adjust(value - 1, change)));
        TextView number = text(String.valueOf(value), 20, INK, true);
        number.setGravity(Gravity.CENTER);
        item.addView(number, dp(41), WRAP);
        item.addView(actionIcon(R.drawable.v_add, "增加次数", GREEN, MINT, 38,
            () -> adjust(value + 1, change)));
        add(box, item);
    }

    private void adjust(int next, IntConsumer change) {
        if (next >= 0 && next <= MAX_COUNT) {
            change.accept(next);
            host.render();
        }
    }

    /**
     * 从实际饮品账目取得单次金额，不推断一笔付款里买了几杯。
     */
    void coffee(LinearLayout page, long mean) {
        gap(page, 14);
        LinearLayout box = card();
        pad(box, 16, 15);
        count(box, "每月改为自制几次？", drinks, value -> drinks = value);
        gap(box, 10);
        add(box, small("今日咖啡茶饮每笔平均 " + shown(mean) + "，按一次消费替换一次估算。"));
        gap(box, 10);
        add(box, pill("调整自制成本 · " + shown(drinkCost), GREEN, MINT,
            () -> price("每次自制成本", drinkCost, true, v -> drinkCost = v)));
        gap(box, 12);
        rule(box);
        pair(box, resultLabel(mean - drinkCost), shown(Math.abs((mean - drinkCost) * drinks)));
        add(page, box);
    }
}
