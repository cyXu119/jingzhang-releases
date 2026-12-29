package cn.jingzhang.local;

import android.app.AlertDialog;
import android.graphics.Color;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.time.LocalDate;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * 月度统计的依据说明和非打扰式提示。查看详情、补漏和处理待核对均由用户主动发起。
 *
 * @author Codex
 * @date 2026/12/29
 */
final class MonthlyInsights extends Ui {
    private static final int PREVIEW = 3;
    private static final long MINUTE_MS = 60_000L;
    private static final int SCALE = 100;
    private static final String ROUNDED_ZERO = "0.0%";
    private static final String ROUNDED_FULL = "100.0%";
    private static final int INFERRED = 0xFF67AC95;
    private static final int GUESSED = 0xFFE9BC72;
    private static final int UNKNOWN = 0xFFDDE5E2;
    /**
     * 当前统计月份。
     */
    private final YearMonth month;
    /**
     * 按所选月收支口径筛选的统计。
     */
    private final SpendingQuality quality;
    /**
     * 仅本机月报允许参照前三个月。
     */
    private final SpendingPatterns patterns;
    /**
     * 所选月的可观测断线。
     */
    private final ListenerHistory.Report gaps;
    /**
     * 有银行扣款但缺失常用钱包记录的渠道。
     */
    private final List<String> quiet = new ArrayList<>();
    /**
     * 只有当前月才显示实时状态。
     */
    private final String liveIssue;

    MonthlyInsights(MainActivity host, YearMonth month, LocalDate today) {
        super(host);
        this.month = month;
        Options options = host.ledger().options();
        List<Entry> ledger = host.ledger().entries();
        LocalDate start = month.atDay(1);
        long first = start.atStartOfDay(ZONE).toInstant().toEpochMilli();
        long until = start.plusMonths(1).atStartOfDay(ZONE).toInstant().toEpochMilli();
        List<Entry> rows = new ArrayList<>();
        for (Entry entry : ledger) {
            if (entry.getTime() >= first && entry.getTime() < until) {
                rows.add(entry);
            }
        }
        quality = new SpendingQuality(rows);
        patterns = SpendingPatterns.month(ledger, month, today);
        gaps = options.gaps(start, month.atEndOfMonth());
        boolean current = month.equals(YearMonth.from(today));
        liveIssue = current ? connectionIssue(options) : "";
        boolean settled = current && today.getDayOfMonth() > SpendingQuality.RECENT_DAYS;
        if (settled && liveIssue.isEmpty()) {
            checkWallets(options, ledger, today.minusDays(1));
        }
    }

    private static String connectionIssue(Options options) {
        if (!options.enabled()) {
            return "自动记账已暂停";
        }
        if (!options.access()) {
            return "通知使用权未开启";
        }
        return PaymentListener.connected() ? "" : "通知监听尚未连接";
    }

    private void checkWallets(Options options, List<Entry> rows, LocalDate end) {
        for (Source source : new Source[]{Source.ALIPAY, Source.WECHAT, Source.UNION}) {
            if (options.allowed(source) && SpendingQuality.bankOnly(rows, source, end, options.since(source))) {
                quiet.add(source.label());
            }
        }
    }

    void overview(LinearLayout page) {
        heading(page, "记账质量");
        LinearLayout block = card();
        pad(block, 18, 16);
        LinearLayout title = row();
        fill(title, text("有分类依据的消费", 15, INK, true));
        title.addView(text(percentage(), 18, GREEN, true));
        gap(title, 5);
        title.addView(glyph(R.drawable.v_next, SUB, 15));
        add(block, title);
        if (quality.gross() > 0) {
            if (!host.masked()) {
                gap(block, 12);
                LinearLayout overview = row();
                segment(overview, quality.explained(), GREEN);
                segment(overview, quality.gross() - quality.explained(), UNKNOWN);
                add(block, overview);
            }
            gap(block, 9);
            add(block, small(shown(quality.explained()) + " / " + shown(quality.gross()) + "   ·   不含仅按平台推测的部分"));
            gap(block, 7);
            add(block, text(evidence(), 13, GREEN, true));
        } else {
            gap(block, 8);
            add(block, small("当月还没有已入账消费，暂无可计算的占比。"));
        }
        String hint = hint();
        if (!hint.isEmpty()) {
            gap(block, 12);
            rule(block);
            gap(block, 11);
            add(block, text(hint, 13, AMBER, true));
        }
        tap(block, WHITE, 20, this::details);
        add(page, block);
    }

    private String percentage() {
        if (quality.gross() == 0) {
            return "—";
        }
        if (host.masked()) {
            return "••••";
        }
        long known = quality.explained();
        if (known == 0 || known == quality.gross()) {
            return known == 0 ? "0%" : "100%";
        }
        double percent = (double) known / quality.gross() * SCALE;
        String formatted = String.format(Locale.CHINA, "%.1f%%", percent);
        if (ROUNDED_ZERO.equals(formatted)) {
            return "<0.1%";
        }
        return ROUNDED_FULL.equals(formatted) ? ">99.9%" : formatted;
    }

    private void addBar(LinearLayout block) {
        gap(block, 12);
        LinearLayout bar = row();
        segment(bar, quality.specified(), GREEN);
        segment(bar, quality.inferred(), INFERRED);
        segment(bar, quality.platform(), GUESSED);
        segment(bar, quality.unknown(), UNKNOWN);
        add(block, bar);
    }

    private void segment(LinearLayout bar, long amount, int color) {
        if (amount > 0) {
            View part = new View(host);
            part.setBackground(surface(color, 4));
            bar.addView(part, new LinearLayout.LayoutParams(0, dp(7), (float) amount / quality.gross()));
        }
    }

    private String evidence() {
        String line = "跨来源 " + quality.multiple() + " 笔   ·   单类来源 " + quality.single() + " 笔";
        return quality.manual() == 0 ? line : line + "   ·   手动 " + quality.manual() + " 笔";
    }

    private String hint() {
        List<String> lines = new ArrayList<>();
        if (!liveIssue.isEmpty()) {
            lines.add(liveIssue);
        }
        if (quality.review() > 0) {
            lines.add(quality.review() + " 笔待核对");
        }
        if (gaps.count() > 0) {
            lines.add("监听中断 " + gaps.count() + " 次");
        }
        if (!quiet.isEmpty()) {
            lines.add("近期钱包提醒较少");
        }
        return String.join("   ·   ", lines);
    }

    private void details() {
        ScrollView scroll = new ScrollView(host);
        LinearLayout box = column();
        pad(box, 22, 12);
        scroll.addView(box);
        if (quality.gross() > 0) {
            add(box, text("分类依据   " + percentage(), 16, INK, true));
            if (!host.masked()) {
                addBar(box);
            }
            amountLine(box, "手选、商户规则或账单分类", quality.specified(), GREEN);
            amountLine(box, "按商户、商品等信息推断", quality.inferred(), INFERRED);
            amountLine(box, "仅按平台推断", quality.platform(), GUESSED);
            amountLine(box, "暂无充分依据", quality.unknown(), UNKNOWN);
            gap(box, 10);
            add(box, small("前两项占已入账消费原额的比例。推断可能有误，分类占比不能说明是否漏账。"));
            gap(box, 16);
            add(box, text(evidence(), 14, GREEN, true));
            gap(box, 6);
            add(box, small("银行和银行短信算一类，钱包、支付页和账单算一类，订单付款算一类。配送进度只补店名。"));
            if (quality.enriched() > 0) {
                gap(box, 5);
                add(box, small("其中 " + quality.enriched() + " 笔由配送通知补充商户，可点开账目查看关联依据。"));
            }
        }
        connection(box);
        List<String> pending = new ArrayList<>();
        if (quality.review() > 0) {
            pending.add(quality.review() + " 笔待核对");
        }
        if (quality.missing() > 0) {
            pending.add(quality.missing() + " 条待补金额");
        }
        if (quality.waiting() > 0) {
            pending.add(quality.waiting() + " 笔待换汇");
        }
        if (!pending.isEmpty()) {
            gap(box, 14);
            add(box, small("尚未计入收支   " + String.join("，", pending)));
        }
        gap(box, 12);
        add(box, small("日常无需导入。发现缺漏时，可单独选微信或支付宝账单，在本机预览后决定是否补充。"));
        AlertDialog dialog = new AlertDialog.Builder(host)
            .setTitle(month.getMonthValue() + " 月记账情况")
            .setView(scroll)
            .setNegativeButton("关闭", null)
            .setPositiveButton("按需补漏", (item, which) -> host.chooseBill())
            .create();
        actions(box, dialog);
        showPrivate(dialog);
    }

    private void amountLine(LinearLayout box, String label, long value, int color) {
        LinearLayout line = row();
        View mark = new View(host);
        mark.setBackground(surface(color, 5));
        line.addView(mark, dp(9), dp(9));
        gap(line, 8);
        fill(line, text(label, 13, INK, false));
        line.addView(text(shown(value), 13, INK, true));
        gap(box, 10);
        add(box, line);
    }

    private void connection(LinearLayout box) {
        gap(box, 16);
        String state = gaps.observed() ? "未观察到较长的监听中断" : "该月暂无监听统计";
        if (gaps.count() > 0) {
            long minutes = gaps.duration() / MINUTE_MS;
            String length = minutes < 1 ? "不足 1 分钟" : "约 " + minutes + " 分钟";
            state = "通知监听中断 " + gaps.count() + " 次，共 " + length;
        }
        add(box, text(state, 14, gaps.count() > 0 ? AMBER : INK, true));
        if (gaps.count() > 0) {
            gap(box, 5);
            add(box, small("最近一次从 " + STAMP.format(local(gaps.latest())) + " 起，时长按所在月拆分。"));
        }
        gap(box, 6);
        add(box, small("只统计静账观察到的两分钟以上断线。进程退出和平台没有发通知时，仍可能漏记。"));
        if (!quiet.isEmpty()) {
            gap(box, 10);
            String wallets = String.join("、", quiet);
            add(box, text(wallets + " 近三个完整日有银行扣款，未见相应钱包提醒。已入账的无需重记，可检查钱包通知设置。",
                13, AMBER, false));
        }
    }

    private void actions(LinearLayout box, AlertDialog dialog) {
        if (!liveIssue.isEmpty() || !quiet.isEmpty()) {
            String note = liveIssue.isEmpty() ? "查看钱包来源及最近识别结果" : liveIssue;
            add(box, option(R.drawable.v_shield, "检查记账守护", note, () -> {
                dialog.dismiss();
                host.navigate(MainActivity.SETTINGS);
            }));
        }
        if (quality.review() > 0) {
            add(box, option(R.drawable.v_inbox, "处理待核对", "查看所有月份的核对项", () -> {
                dialog.dismiss();
                host.openReview(false);
            }));
        }
        if (quality.missing() > 0) {
            add(box, option(R.drawable.v_question, "查看缺金额的提醒", "所有月份，可能与已入账记录重复", () -> {
                dialog.dismiss();
                host.openReview(true);
            }));
        }
        if (quality.unassigned() > 0) {
            add(box, option(R.drawable.v_layers, "查看 " + quality.unassigned() + " 笔待分类", "已计入当月支出，可稍后再整理", () -> {
                dialog.dismiss();
                host.openCategory(Categories.UNASSIGNED);
            }));
        }
    }

    void habits(LinearLayout page) {
        List<SpendingPatterns.Group> regular = patterns.recurring();
        List<SpendingPatterns.Group> changes = patterns.absent();
        if (regular.isEmpty() && changes.isEmpty()) {
            return;
        }
        heading(page, "消费规律");
        if (!regular.isEmpty()) {
            list(page, regular, false);
            gap(page, 9);
            add(page, small("显示当月在至少三天消费过的商户，或最近三次同额且有周期的付款。点开查看明细。"));
        }
        if (!changes.isEmpty()) {
            gap(page, 12);
            list(page, changes, true);
            gap(page, 9);
            add(page, small("前三个月在相近日期有同额付款，当月暂未匹配到。可能已经停用，静账不会自动补记。"));
        }
    }

    private void list(LinearLayout page, List<SpendingPatterns.Group> groups, boolean absent) {
        LinearLayout box = card();
        pad(box, 16, 8);
        if (absent) {
            gap(box, 8);
            add(box, text("本月未再出现", 14, AMBER, true));
        }
        int count = Math.min(groups.size(), PREVIEW);
        for (int index = 0; index < count; index++) {
            if (index > 0) {
                rule(box);
            }
            SpendingPatterns.Group group = groups.get(index);
            add(box, shop(group, absent));
        }
        if (count < groups.size()) {
            rule(box);
            TextView more = text("查看全部 " + groups.size() + " 家", 14, GREEN, true);
            more.setGravity(android.view.Gravity.CENTER);
            pad(more, 8, 12);
            add(box, tap(more, Color.TRANSPARENT, 10, () -> allShops(groups, absent)));
        }
        add(page, box);
    }

    private View shop(SpendingPatterns.Group group, boolean absent) {
        LinearLayout line = row();
        pad(line, 0, 11);
        LinearLayout body = column();
        add(body, single(group.merchant(), 15, INK, true));
        gap(body, 5);
        add(body, small(summary(group, absent)));
        fill(line, body);
        gap(line, 8);
        String value = absent ? "每笔 " + shown(group.recent().get(0).getCents()) : shown(group.amount());
        line.addView(text(value, 14, absent ? AMBER : GREEN, true));
        gap(line, 4);
        line.addView(glyph(R.drawable.v_next, MUTED, 14));
        return tap(line, Color.TRANSPARENT, 10, () -> purchases(group, absent));
    }

    private static String summary(SpendingPatterns.Group group, boolean absent) {
        if (absent) {
            return "此前连续三个月同额付款";
        }
        String label = group.days() + " 天  ·  " + group.rows().size() + " 笔";
        if (!group.cadence().isEmpty()) {
            String cycle = SpendingPatterns.MONTHLY.equals(group.cadence()) ? "月" : "周";
            label += "  ·  近三次按" + cycle + "同额";
        }
        return label;
    }

    private void allShops(List<SpendingPatterns.Group> groups, boolean absent) {
        String[] items = new String[groups.size()];
        for (int i = 0; i < items.length; i++) {
            SpendingPatterns.Group group = groups.get(i);
            String amount = absent ? "" : "   " + shown(group.amount());
            items[i] = group.merchant() + "\n" + summary(group, absent) + amount;
        }
        showPrivate(new AlertDialog.Builder(host)
            .setTitle(absent ? "本月未再出现" : "消费规律")
            .setItems(items, (dialog, index) -> purchases(groups.get(index), absent))
            .setNegativeButton("关闭", null));
    }

    private void purchases(SpendingPatterns.Group group, boolean absent) {
        boolean recent = absent || group.rows().size() < PREVIEW;
        List<Entry> items = recent ? group.recent() : group.rows();
        String[] labels = new String[items.size()];
        for (int index = 0; index < items.size(); index++) {
            Entry row = items.get(index);
            String amount = host.masked() ? "••••" : Ui.amount(row);
            labels[index] = STAMP.format(local(row.getTime())) + "    " + amount + "\n" + Categories.label(row);
        }
        String period = recent ? "近三次付款" : month.getMonthValue() + " 月付款";
        showPrivate(new AlertDialog.Builder(host)
            .setTitle(group.merchant() + " · " + period)
            .setItems(labels, (dialog, index) -> host.editor(items.get(index)))
            .setNegativeButton("关闭", null));
    }

    private String shown(long value) {
        return host.masked() ? "••••" : yuan(value);
    }
}
