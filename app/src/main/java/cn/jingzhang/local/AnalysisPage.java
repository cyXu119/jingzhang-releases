package cn.jingzhang.local;

import android.widget.LinearLayout;

import java.time.LocalDate;
import java.util.List;

/**
 * 消费观察、月度复盘和今日消费。先显示摘要，授权后才展开单笔商户。
 *
 * @author Codex
 * @date 2026/12/29
 */
final class AnalysisPage extends Ui {
    /**
     * 同一快照中的当期和上期数据。
     */
    private final SpendingInsight insight;

    AnalysisPage(MainActivity host, SpendingInsight insight) {
        super(host);
        this.insight = insight;
    }

    void observe(LinearLayout page, String path) {
        List<Entry> recent = insight.now.expenses(path);
        List<Entry> earlier = insight.before.expenses(path);
        String label = SpendingInsight.name(path);
        long total = LedgerStats.paid(recent);
        long previous = LedgerStats.paid(earlier);
        boolean compare = insight.before.hasActivity() && insight.now.hasActivity();
        LinearLayout main = card();
        pad(main, 16, 15);
        LinearLayout title = row();
        fill(title, text(label + "支出", 17, INK, true));
        if (compare && previous > 0) {
            String ratio = LedgerStats.percent(Math.abs(total - previous), previous);
            String words = total == previous ? "同期持平" : (total > previous ? "上升 " : "下降 ") + ratio;
            title.addView(text(words, 14, GREEN, true));
        }
        add(main, title);
        gap(main, 10);
        add(main, text(shown(total), 30, INK, true));
        gap(main, 12);
        periodBar(main, insight.now, total, Math.max(total, previous), GREEN);
        gap(main, 11);
        periodBar(main, insight.before, previous, Math.max(total, previous), BLUE);
        add(page, main);
        String question = "次数和均价";
        if (compare && total != previous) {
            String change = total > previous ? "多花" : "少花";
            question = "为什么" + change + "了 " + Money.format(Math.abs(total - previous)) + " 元？";
        }
        heading(page, question);
        LinearLayout metrics = card();
        pad(metrics, 16, 16);
        LinearLayout row = row();
        metricColumn(row, "消费次数", recent.size() + " 次", 20);
        metricColumn(row, "平均每笔", recent.isEmpty() ? "—" : shown(SpendingInsight.unit(recent)), 20);
        add(metrics, row);
        gap(metrics, 13);
        rule(metrics);
        gap(metrics, 13);
        if (!earlier.isEmpty()) {
            add(metrics, small("上月同期 " + earlier.size() + " 次，平均每笔 " + shown(SpendingInsight.unit(earlier))));
            gap(metrics, 7);
        }
        add(metrics, text(insight.reason(path), 14, INK, false));
        add(page, metrics);
        if (!recent.isEmpty()) {
            recent(page, "近期" + label, recent, "全部 " + recent.size() + " 笔",
                () -> host.expenses(path, insight.period));
        } else {
            gap(page, 14);
            center(page, "这个期间还没有已入账的" + label + "支出。", 14, SUB, false);
        }
        gap(page, 16);
        if (LedgerStats.DELIVERY.equals(path)) {
            add(page, primary("少点几次外卖，能省多少？", () -> host.open(MainActivity.ESTIMATE)));
        } else {
            add(page, primary("查看当月复盘", () -> host.report(insight.period)));
        }
    }

    /**
     * 两期使用相同量程。缺少整期支出记录时不把空白画成下降趋势。
     */
    private void periodBar(LinearLayout parent, LedgerStats stats, long value, long max, int color) {
        LinearLayout legend = row();
        fill(legend, text(stats.period(), 13, SUB, false));
        legend.addView(text(stats.hasActivity() ? shown(value) : "暂无收支", 14, INK, true));
        add(parent, legend);
        gap(parent, 6);
        LinearLayout track = row();
        track.setBackground(surface(PAPER, 5));
        track.setWeightSum(1f);
        if (max > 0 && value > 0) {
            android.view.View bar = new android.view.View(host);
            bar.setBackground(surface(color, 5));
            track.addView(bar, new LinearLayout.LayoutParams(0, dp(9), (float) value / max));
        }
        parent.addView(track, FILL, dp(9));
    }

    void recap(LinearLayout page) {
        LedgerStats now = insight.now;
        LedgerStats before = insight.before;
        boolean compare = before.hasActivity() && now.hasActivity();
        long change = before.net() - now.net();
        star(page, 77);
        gap(page, 10);
        String heading = change > 0 ? "比上月同期少花了" : "比上月同期多花了";
        center(page, compare && change != 0 ? heading : "这段时间的净支出", 17, INK, true);
        gap(page, 7);
        long amount = compare && change != 0 ? Math.abs(change) : now.net();
        center(page, shown(amount), 34, GREEN, true);
        gap(page, 8);
        String label = change > 0 ? "下降 " : "上升 ";
        String rate = before.net() > 0 ? label + LedgerStats.percent(Math.abs(change), before.net()) : "对比上月同期";
        String context = change == 0 ? "同期持平" : rate;
        center(page, now.period() + "  ·  " + (compare ? context : "暂无两期可比数据"), 14, SUB, false);
        gap(page, 22);
        LinearLayout totals = card();
        LinearLayout title = row();
        fill(title, text(compare && change > 0 ? "钱省在哪儿？" : "收支拆解", 16, INK, true));
        title.addView(pill("看统计  ›", GREEN, 0, () -> host.summary(insight.period)));
        add(totals, title);
        String topic = insight.topic();
        if (compare && !topic.isEmpty()) {
            long part = LedgerStats.paid(before.expenses(topic)) - LedgerStats.paid(now.expenses(topic));
            difference(totals, SpendingInsight.name(topic), part);
            rule(totals);
            difference(totals, "其余净支出", change - part);
        } else {
            pair(totals, "实付支出", shown(now.expense()));
            rule(totals);
            pair(totals, "退款到账", shown(now.refunds()));
        }
        pair(totals, "当期净支出", shown(now.net()));
        add(page, totals);
        gap(page, 10);
        add(page, small("按已入账记录计算，净支出扣除到账退款，不计转账、还款和定投本金。"));
        if (!topic.isEmpty()) {
            gap(page, 15);
            LinearLayout note = card();
            String name = SpendingInsight.name(topic);
            add(note, option(R.drawable.v_sparkle, name + "消费观察", insight.reason(topic),
                () -> host.observe(topic, insight.period)));
            add(page, note);
        }
        gap(page, 14);
        add(page, primary("试算少点外卖能省多少", () -> host.open(MainActivity.ESTIMATE)));
    }

    private void difference(LinearLayout box, String label, long reduction) {
        String change = reduction == 0 ? "持平" : reduction > 0 ? "少花" : "多花";
        pair(box, label + change, shown(Math.abs(reduction)));
    }

    void today(LinearLayout page, LocalDate today, SavingsPage savings) {
        LedgerStats stats = new LedgerStats(host.ledger().entries(), today, today);
        star(page, 79);
        gap(page, 12);
        center(page, HomePage.headline(stats, true, false), 20, INK, true);
        gap(page, 9);
        String amounts = "付款 " + shown(stats.expense()) + "，净支出 " + shown(stats.net());
        center(page, amounts, 14, SUB, false);
        String label = today.getMonthValue() + " 月 " + today.getDayOfMonth() + " 日";
        recent(page, label, stats.rows(), "查看账本", () -> host.ledgerMonth(insight.period));
        List<Entry> coffee = stats.expenses(LedgerStats.COFFEE);
        if (!coffee.isEmpty()) {
            savings.coffee(page, SpendingInsight.unit(coffee));
        }
        gap(page, 16);
        add(page, primary("看看这个月的消费", () -> host.report(insight.period)));
    }

    private void recent(LinearLayout page, String caption, List<Entry> items, String link, Runnable open) {
        gap(page, 15);
        LinearLayout block = card();
        LinearLayout title = row();
        fill(title, text(caption, 16, INK, true));
        title.addView(pill(link + "  ›", GREEN, 0, open));
        add(block, title);
        if (host.ledger().options().individual()) {
            for (int i = 0; i < Math.min(3, items.size()); i++) {
                Entry item = items.get(i);
                rule(block);
                LinearLayout row = row();
                pad(row, 0, 12);
                String name = item.getMerchant().isEmpty() ? Categories.label(item) : item.getMerchant();
                fill(row, labels(name, STAMP.format(local(item.getTime())) + "  ·  " + item.getKind().caption()));
                gap(row, 6);
                row.addView(text(amount(item), 16, INK, true));
                add(block, tap(row, 0, 10, () -> host.detail(item)));
            }
        } else {
            add(block, option(R.drawable.v_lock, "单笔分析未开启", "可直接查看账本，或调整本机分析范围",
                () -> host.open(MainActivity.PRIVACY)));
        }
        add(page, block);
    }
}
