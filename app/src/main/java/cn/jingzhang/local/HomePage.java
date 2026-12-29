package cn.jingzhang.local;

import android.graphics.Color;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.time.LocalDate;
import java.time.YearMonth;
import java.util.List;
import java.util.Map;

/**
 * 首页只展示当天流水和当月收支。跨月查看账本不会改变首页的日期。
 *
 * @author Codex
 * @date 2026/12/29
 */
final class HomePage extends Ui {
    /**
     * 高屏给星环留出更多空间。
     */
    private static final int TALL = 800;

    /**
     * 首页默认展示的明细数。
     */
    private static final int RECENT = 3;

    /**
     * 授权状态取自系统和本机开关。
     */
    private final Options options;
    private final boolean connected;
    private final LocalDate today = LocalDate.now(ZONE);
    private final LedgerStats day;
    private final LedgerStats month;
    private final int pending;

    HomePage(MainActivity host) {
        super(host);
        options = host.ledger().options();
        connected = options.listening() && PaymentListener.connected();
        List<Entry> all = host.ledger().entries();
        day = new LedgerStats(all, today, today);
        month = LedgerStats.month(all, YearMonth.from(today));
        int count = 0;
        for (Entry entry : all) {
            if (entry.needsReview()) {
                count++;
            }
        }
        pending = count;
    }

    void show(LinearLayout page) {
        toolbar(page);
        hero(page);
        LinearLayout overview = row();
        pad(overview, 16, 17);
        overview.setMinimumHeight(dp(87));
        String caption = today.getMonthValue() + " 月净支出";
        metricColumn(overview, caption, shown(month.net()), 22);
        metricDivider(overview);
        gap(overview, 17);
        metricColumn(overview, "本月收入", shown(month.income()), 22);
        overview.addView(glyph(R.drawable.v_next, SUB, 18));
        add(page, tap(overview, 0xF5FFFFFF, 23, () -> host.summary(YearMonth.from(today))));
        if (month.estimated()) {
            gap(page, 6);
            add(page, small("收支含按参考汇率折算的金额"));
        }
        if (!connected) {
            issue(page);
        }
        gap(page, 14);
        todayCard(page);
        boolean alerts = options.enabled() && options.reviewAlerts();
        if (alerts && !host.ledger().alerts().available()) {
            gap(page, 10);
            add(page, pill("允许待核对提醒", GREEN, WHITE, host::allowReviewAlerts));
        }
    }

    private void toolbar(LinearLayout page) {
        LinearLayout row = row();
        row.setMinimumHeight(dp(52));
        row.addView(text("静账", 27, INK, true));
        gap(row, 10);
        String state = connected ? "自动记账中" : issueTitle();
        TextView status = single("●  " + state, 12, connected ? SUCCESS : AMBER, true);
        status.setGravity(Gravity.CENTER_VERTICAL);
        status.setMinHeight(dp(44));
        fill(row, tap(status, Color.TRANSPARENT, 16, () -> host.navigate(MainActivity.GUARD)));
        int eye = host.masked() ? R.drawable.v_hide : R.drawable.v_eye;
        row.addView(actionIcon(eye, host.masked() ? "显示金额" : "隐藏金额", INK, Color.TRANSPARENT, 44, host::mask));
        gap(row, 4);
        row.addView(actionIcon(R.drawable.v_add, "记一笔", INK, WHITE, 44, () -> host.editor(null)));
        add(page, row);
    }

    private String issueTitle() {
        if (!options.enabled()) {
            return "记账已暂停";
        }
        return options.access() ? "守护异常" : "等待授权";
    }

    private void issue(LinearLayout page) {
        gap(page, 12);
        LinearLayout prompt = row();
        pad(prompt, 14, 13);
        prompt.addView(glyph(R.drawable.v_bell, AMBER, 18));
        gap(prompt, 8);
        String message = "自动记账已暂停，仍可手动记账";
        if (options.enabled()) {
            message = options.access() ? "通知监听断开，新付款可能漏记" : "允许通知使用权后才能识别付款";
        }
        fill(prompt, text(message, 13, AMBER, false));
        gap(prompt, 5);
        prompt.addView(text(options.enabled() ? "排查" : "开启", 13, AMBER, true));
        prompt.addView(glyph(R.drawable.v_next, AMBER, 14));
        add(page, tap(prompt, SAND, 18, () -> {
            if (options.enabled()) {
                host.open(MainActivity.DIAGNOSE);
            } else {
                host.switchAutomatic();
            }
        }));
    }

    private void hero(LinearLayout page) {
        int height = host.getResources().getConfiguration().screenHeightDp;
        int size = Math.min(152, Math.max(94, height - 681));
        LinearLayout area = column();
        area.setGravity(Gravity.CENTER);
        gap(area, height >= TALL ? 25 : 13);
        star(area, size);
        gap(area, 12);
        String label = day.refunds() != 0 ? "今日净支出" : "今天花了";
        LinearLayout amount = row();
        amount.setGravity(Gravity.CENTER);
        amount.setBaselineAligned(true);
        amount.addView(text(label, 22, INK, true));
        gap(amount, 7);
        TextView figure = single(shown(day.net()), 38, INK, true);
        int width = host.getResources().getConfiguration().screenWidthDp;
        figure.setMaxWidth(dp(Math.max(width - 157, 130)));
        fit(figure, 13, 38);
        amount.addView(figure, WRAP, dp(50));
        add(area, amount);
        gap(area, 4);
        center(area, headline(day, options.summaries(), host.masked()) + "  ›", 15, GREEN, true);
        gap(area, height >= TALL ? 34 : 21);
        add(page, tap(area, Color.TRANSPARENT, 30, () -> {
            if (day.rows().isEmpty() || host.masked()) {
                openMonth();
            } else if (!options.summaries()) {
                host.dayEntries(today);
            } else {
                host.open(MainActivity.TODAY);
            }
        }));
    }

    /**
     * 只依据已分类的付款计算占比，未分类项不会被猜成餐饮或购物。
     */
    static String headline(LedgerStats day, boolean allowed, boolean hidden) {
        if (day.rows().isEmpty()) {
            return "今天还没有入账，查看账本";
        }
        boolean privateView = !allowed || hidden;
        if (privateView || !day.hasActivity()) {
            return "查看今日 " + day.rows().size() + " 笔流水";
        }
        List<Map.Entry<String, Long>> categories = day.distribution(false);
        if (categories.isEmpty()) {
            return "今天有退款到账";
        }
        Map.Entry<String, Long> top = categories.get(0);
        if (Categories.UNASSIGNED.equals(top.getKey())) {
            return day.unclassified() + " 笔消费待分类";
        }
        if (categories.size() == 1) {
            return "今天有 " + day.purchases() + " 笔" + top.getKey() + "消费";
        }
        return top.getKey() + "占今日付款的 " + LedgerStats.percent(top.getValue(), day.expense());
    }

    private void todayCard(LinearLayout page) {
        LinearLayout card = card();
        LinearLayout title = row();
        title.setMinimumHeight(dp(51));
        fill(title, text("今日流水", 16, INK, true));
        if (pending > 0) {
            title.addView(pill(pending + " 笔待核对  ›", AMBER, SAND, () -> host.openReview(false)));
        } else {
            title.addView(pill("看账本  ›", GREEN, Color.TRANSPARENT, this::openMonth));
        }
        add(card, title);
        int count = day.rows().size();
        if (count == 0) {
            gap(card, 13);
            center(card, "今天还没有流水", 16, INK, true);
            gap(card, 7);
            center(card, "核对过的收支会显示在这里", 13, SUB, false);
            gap(card, 18);
            add(card, pill("手动记一笔", GREEN, MINT, () -> host.editor(null)));
            gap(card, 11);
        }
        for (int i = 0; i < Math.min(RECENT, count); i++) {
            if (i > 0) {
                rule(card);
            }
            add(card, transaction(day.rows().get(i), false));
        }
        if (count > RECENT) {
            rule(card);
            add(card, pill("查看今天全部 " + count + " 笔", GREEN, WHITE, () -> host.dayEntries(today)));
        }
        add(page, card);
    }

    private void openMonth() {
        host.ledgerMonth(YearMonth.from(today));
    }
}
