package cn.jingzhang.local;

import android.graphics.Color;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.time.LocalDate;
import java.time.YearMonth;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 账本、待核对清单和月报使用相同的净支出口径。
 */
final class LedgerPage extends Ui {
    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("M月d日  EEE", Locale.CHINA);
    private final LinearLayout page;
    private final YearMonth month;
    /**
     * 分类、列表和图表共用的边界，待核对入口仍包含所有月份。
     */
    private final LedgerPeriod period;
    private final LocalDate today = LocalDate.now(ZONE);
    private final List<Entry> visible = new ArrayList<>();
    private final List<Entry> pending = new ArrayList<>();
    /**
     * 缺金额的普通提醒仍在账本中等待后续凭证，不占用首页的人工核对数。
     */
    private final List<Entry> reminders = new ArrayList<>();
    /**
     * 只在核对页展示可成对比较的两条记录。
     */
    private Map<Entry, Entry> pairs = Collections.emptyMap();
    /**
     * 汇总只统计已入账部分，列表额外保留等待汇率的交易。
     */
    private final LedgerStats stats;
    private int converting;

    LedgerPage(MainActivity host, LinearLayout page, List<Entry> rows, LedgerPeriod period) {
        super(host);
        this.page = page;
        this.period = period;
        month = YearMonth.from(period.anchor());
        stats = new LedgerStats(rows, period.first(), period.last());
        for (Entry entry : rows) {
            if (entry.awaitingAmount()) {
                reminders.add(entry);
            } else if (entry.needsReview()) {
                pending.add(entry);
            } else if (period.contains(local(entry.getTime()).toLocalDate())) {
                visible.add(entry);
                if (entry.awaitingRate()) {
                    converting++;
                }
            }
        }
    }

    void home(Entry.Kind filter, int limit) {
        LinearLayout head = titleBar(page, "账本");
        TextView chart = pill("统计", GREEN, WHITE, () -> host.open(MainActivity.SUMMARY));
        chart.setContentDescription("收支统计");
        chart.setCompoundDrawablesWithIntrinsicBounds(R.drawable.v_chart, 0, 0, 0);
        chart.setCompoundDrawableTintList(android.content.res.ColorStateList.valueOf(GREEN));
        chart.setCompoundDrawablePadding(dp(5));
        chart.setMinHeight(dp(44));
        head.addView(chart);
        gap(head, 8);
        head.addView(actionIcon(R.drawable.v_search, "查一笔账", INK, WHITE, 44, () -> host.search("")));
        gap(head, 8);
        head.addView(actionIcon(R.drawable.v_add, "记一笔", INK, WHITE, 44, () -> host.editor(null)));
        gap(page, 14);
        new PeriodPicker(host, period, host::selectPeriod).controls(page);
        LinearLayout overview = row();
        overview.setBackground(surface(WHITE, 23));
        pad(overview, 8, 18);
        centeredMetric(overview, "支出", number(stats.expense()), 18);
        centeredMetric(overview, "退款", number(stats.refunds()), 18);
        centeredMetric(overview, "收入", number(stats.income()), 18);
        add(page, overview);
        if (stats.estimated() || converting > 0) {
            gap(page, 7);
            String note = stats.estimated() ? "含汇率估算  " : "";
            if (converting > 0) {
                note += converting + " 笔外币待换算。";
            }
            add(page, small(note));
        }
        gap(page, 12);
        LinearLayout filters = segments();
        segment(filters, "全部", filter == null, () -> host.setFilter(null));
        for (Entry.Kind value : new Entry.Kind[]{Entry.Kind.EXPENSE, Entry.Kind.INCOME,
            Entry.Kind.REFUND, Entry.Kind.TRANSFER}) {
            segment(filters, value.caption(), value == filter, () -> host.setFilter(value));
        }
        add(page, filters);
        reviewLink();
        if (filter == null || filter == Entry.Kind.EXPENSE) {
            new FundingReview(host).offer(page, visible);
        }
        List<Entry> selected = new ArrayList<>();
        for (Entry entry : visible) {
            if (filter == null || entry.getKind() == filter) {
                selected.add(entry);
            }
        }
        if (visible.isEmpty()) {
            gap(page, 18);
            empty();
        } else if (selected.isEmpty()) {
            gap(page, 28);
            center("暂无这类记录", 15, SUB);
        } else {
            list(selected, limit, filter);
        }
        boolean monthly = period.unit() == LedgerPeriod.Unit.MONTH;
        boolean canOrganize = monthly && !visible.isEmpty();
        if (stats.unclassified() > 0 || canOrganize) {
            gap(page, 14);
            LinearLayout tools = card();
            if (stats.unclassified() > 0) {
                add(tools, option(R.drawable.v_tags, stats.unclassified() + " 笔待分类", "批量整理",
                    () -> host.openCategory(Categories.UNASSIGNED)));
            }
            if (canOrganize) {
                if (stats.unclassified() > 0) {
                    rule(tools);
                }
                add(tools, option(R.drawable.v_layers, "整理本月", "重复记录和分类建议",
                    () -> new CleanupDialog(host).show(month)));
            }
            add(page, tools);
        }
    }

    private String number(long value) {
        return host.masked() ? "••••" : Money.format(value);
    }

    /**
     * 只剩缺金额的通知时保留一个低干扰的查看入口。
     */
    private void reviewLink() {
        if (pending.isEmpty() && reminders.isEmpty()) {
            return;
        }
        boolean quiet = pending.isEmpty();
        int color = quiet ? SUB : AMBER;
        String label = quiet ? reminders.size() + " 条提醒待补金额"
            : pending.size() + " 笔待核对  ·  全部月份";
        gap(page, 12);
        LinearLayout link = row();
        pad(link, 14, 12);
        link.addView(glyph(R.drawable.v_inbox, color, 20));
        gap(link, 8);
        fill(link, text(label, 13, color, !quiet));
        link.addView(glyph(R.drawable.v_next, color, 16));
        add(page, tap(link, quiet ? WHITE : SAND, 15, () -> host.openReview(quiet)));
    }

    private void empty() {
        LinearLayout box = card();
        box.setGravity(Gravity.CENTER_HORIZONTAL);
        pad(box, 20, 24);
        boolean enabled = host.ledger().options().enabled() && host.ledger().options().access();
        box.addView(picture(enabled ? R.drawable.v_inbox : R.drawable.v_bell, GREEN, MINT, 52, 25), dp(52), dp(52));
        gap(box, 15);
        center(box, "这段时间暂无记录", 16, INK, true);
        gap(box, 17);
        if (!enabled) {
            add(box, primary("设置自动记账", () -> host.navigate(MainActivity.GUARD)));
            gap(box, 10);
        }
        box.addView(pill("导入微信或支付宝账单", GREEN, enabled ? MINT : WHITE, host::chooseBill));
        add(page, box);
    }

    /**
     * 从统计定位到具体消费和细分类。未知用途可以一次整理多笔。
     */
    void category(String name, int limit) {
        LinearLayout top = row();
        top.addView(actionIcon(R.drawable.v_prev, "返回", INK, WHITE, 38, host::closeCategory));
        gap(top, 10);
        fill(top, single(name, 21, INK, true));
        List<Entry> rows = new ArrayList<>();
        long total = 0;
        for (Entry entry : visible) {
            boolean expenseRow = entry.posted() && entry.getKind() == Entry.Kind.EXPENSE;
            if (expenseRow && name.equals(groupName(entry))) {
                rows.add(entry);
                total += entry.getCents();
            }
        }
        boolean unknown = Categories.UNASSIGNED.equals(name);
        if (unknown && !rows.isEmpty()) {
            top.addView(pill("批量分类", WHITE, GREEN, () -> new CategoryDialogs(host).batch(rows)));
        }
        add(page, top);
        gap(page, 16);
        add(page, text(period.label(), 14, SUB, false));
        gap(page, 6);
        add(page, text(rows.size() + " 笔  ·  " + shown(total), 20, INK, true));
        if (unknown && !rows.isEmpty()) {
            gap(page, 12);
            LinearLayout source = card();
            add(source, option(R.drawable.v_download, "从个人账单补全", "微信、支付宝  ·  导入前可预览", host::chooseBill));
            add(page, source);
        }
        list(rows, limit, Entry.Kind.EXPENSE);
    }

    /**
     * 人工归为其他的消费与尚无分类依据的消费分开统计。
     */
    private static String groupName(Entry entry) {
        return entry.needsCategory() ? Categories.UNASSIGNED : entry.getCategory();
    }

    void review(int limit, boolean showReminders, String focus) {
        header(page, "待核对").addView(small("全部月份 · 未入账"));
        LinearLayout filters = segments();
        segment(filters, "待核对 " + pending.size(), !showReminders, () -> host.openReview(false));
        segment(filters, "待补金额 " + reminders.size(), showReminders, () -> host.openReview(true));
        add(page, filters);
        gap(page, 12);
        if (showReminders) {
            amountReminders(limit);
            return;
        }
        if (pending.isEmpty()) {
            gap(page, 56);
            center("暂无需要核对的账目", 18, GREEN);
            gap(page, 20);
            add(page, primary("回到账本", () -> host.navigate(MainActivity.LEDGER)));
            return;
        }
        pairs = Book.reviewPairs(host.ledger().entries());
        Entry target = findReview(focus);
        if (target != null) {
            add(page, text("本次提醒  ·  " + DAY.format(local(target.getTime())), 14, GREEN, true));
            gap(page, 8);
            LinearLayout shown = card();
            add(shown, entryRow(target));
            add(page, shown);
            gap(page, 12);
        } else if (!focus.isEmpty()) {
            add(page, small("这条提醒已处理，以下是其他待核对记录。"));
            gap(page, 8);
        }
        if (pairs.size() > 1 && !host.masked()) {
            LinearLayout offer = card();
            String hint = pairs.size() + " 组疑似重复";
            add(offer, option(R.drawable.v_layers, "批量核对同额记录", hint, () -> new ReviewDialog(host).show(pairs)));
            add(page, offer);
        }
        boolean singlePair = pending.size() == 1 && pairs.size() == 1;
        boolean showSingle = target == null && !host.masked();
        if (singlePair && showSingle) {
            Entry single = pending.get(0);
            LinearLayout compare = card();
            add(compare, option(R.drawable.v_layers, "这是同一笔消费吗？", "查看两条提醒和合并后的金额",
                () -> host.detail(single)));
            add(page, compare);
            return;
        }
        List<Entry> others = new ArrayList<>(pending);
        others.remove(target);
        list(others, limit, null);
    }

    /**
     * 在分页前定位通知指向的账目。已合并、已忽略或已确认的记录不会再出现。
     */
    private Entry findReview(String focus) {
        for (Entry row : pending) {
            if (row.getId().equals(focus)) {
                return row;
            }
        }
        return null;
    }

    private void amountReminders(int limit) {
        if (reminders.isEmpty()) {
            gap(page, 56);
            center("暂无缺少金额的提醒", 17, GREEN);
            return;
        }
        LinearLayout source = card();
        add(source, option(R.drawable.v_download, "从个人账单补全", "微信、支付宝  ·  导入前可预览", host::chooseBill));
        add(page, source);
        list(reminders, limit, null);
    }

    private void center(String title, int size, int color) {
        TextView label = text(title, size, color, true);
        label.setGravity(Gravity.CENTER);
        add(page, label);
    }

    /**
     * 全部流水显示当日净支出，单项筛选只汇总该类型金额。转账不进入收支。
     */
    private void list(List<Entry> entries, int limit, Entry.Kind filter) {
        String label = filter == null ? "净支出 " : filter.caption() + " ";
        Map<LocalDate, Long> daily = new java.util.HashMap<>();
        for (Entry entry : entries) {
            if (entry.posted() && filter != Entry.Kind.TRANSFER) {
                long value = filter == null ? entry.expense() : entry.getCents();
                daily.merge(local(entry.getTime()).toLocalDate(), value, Long::sum);
            }
        }
        LinearLayout group = null;
        LocalDate day = null;
        for (int i = 0; i < Math.min(limit, entries.size()); i++) {
            Entry entry = entries.get(i);
            LocalDate date = local(entry.getTime()).toLocalDate();
            if (!date.equals(day)) {
                day = date;
                gap(page, 16);
                String header = DAY.format(day);
                if (day.equals(today)) {
                    header = "今天   " + header;
                } else if (day.equals(today.minusDays(1))) {
                    header = "昨天   " + header;
                } else if (day.getYear() != today.getYear()) {
                    header = day.getYear() + "年" + header;
                }
                LinearLayout dateLine = row();
                TextView heading = single(header, 13, SUB, true);
                fit(heading, 10, 13);
                fill(dateLine, heading);
                if (daily.containsKey(date) && !host.masked()) {
                    gap(dateLine, 4);
                    TextView total = single(label + yuan(daily.get(date)), 12, SUB, true);
                    total.setMaxWidth(dp(host.getResources().getConfiguration().screenWidthDp * 0.52f));
                    fit(total, 10, 12);
                    dateLine.addView(total);
                }
                add(page, dateLine);
                gap(page, 8);
                group = card();
                add(page, group);
            } else {
                rule(group);
            }
            add(group, entryRow(entry));
        }
        if (entries.size() > limit) {
            gap(page, 14);
            add(page, pill("继续显示 · 还有 " + (entries.size() - limit) + " 笔", GREEN, MINT, host::more));
        }
    }

    private View entryRow(Entry entry) {
        if (entry.posted()) {
            return transaction(entry, false);
        }
        LinearLayout line = row();
        pad(line, 0, 13);
        int icon = switch (entry.getKind()) {
            case REFUND -> R.drawable.v_refund;
            case TRANSFER -> R.drawable.v_transfer;
            case INCOME -> R.drawable.v_income;
            case EXPENSE -> categoryIcon(entry.getCategory());
        };
        int tone = entry.getKind() == Entry.Kind.EXPENSE ? categoryColor(entry.getCategory()) : GREEN;
        boolean narrow = host.getResources().getConfiguration().screenWidthDp < NARROW_WIDTH;
        line.addView(picture(icon, tone, tint(tone), narrow ? 34 : 40, narrow ? 18 : 21));
        gap(line, narrow ? 8 : 11);
        LinearLayout labels = column();
        String main = title(entry);
        String generic = entry.getCategory() + "消费";
        if (entry.getMerchant().isEmpty() && main.equals(generic)) {
            main = entry.sourceNames();
        }
        add(labels, single(main, 15, INK, true));
        String note = entry.details().note();
        String detail = note.isEmpty() ? entry.details().product() : note;
        boolean useful = !detail.isEmpty() && !detail.equals(main);
        if (useful && !host.masked()) {
            gap(labels, 4);
            add(labels, single(detail, 13, SUB, false));
        }
        gap(labels, 6);
        String context = CLOCK.format(local(entry.getTime()));
        boolean review = entry.needsReview();
        Entry match = pairs.get(entry);
        if (match != null || entry.awaitingAmount()) {
            if (!main.equals(entry.sourceNames()) && !main.startsWith(entry.sourceNames() + " · ")) {
                context += "  " + entry.sourceNames();
            }
        } else if (review) {
            context += "  " + entry.getReview();
        } else if (entry.getFunding() != null) {
            context += "  组合支付 · " + entry.getFunding().wallet() + " + 银行卡";
        } else if (entry.from(Source.Family.ORDER) && entry.sources().size() > 1) {
            context += "  " + orderPayment(entry, host.masked());
        } else if (!entry.getAccount().isEmpty()) {
            context += "  " + entry.getAccount();
        } else if (!entry.getChannel().isEmpty()) {
            context += "  " + entry.getChannel();
        } else {
            context += "  " + entry.sourceNames();
        }
        add(labels, text(context, 12, review ? AMBER : SUB, false));
        if (match != null) {
            gap(labels, 4);
            String other = CLOCK.format(local(match.getTime())) + "  " + match.sourceNames();
            add(labels, text("已记  " + other, 12, GREEN, false));
        }
        fill(line, labels);
        gap(line, 6);
        LinearLayout values = column();
        values.setGravity(Gravity.END);
        int color = switch (entry.getKind()) {
            case REFUND, INCOME -> GREEN;
            case TRANSFER -> BLUE;
            case EXPENSE -> INK;
        };
        TextView figure = single(host.masked() ? "••••" : amount(entry), 16, color, true);
        fit(figure, 10, 16);
        figure.setMaxWidth(dp(host.getResources().getConfiguration().screenWidthDp * 0.37f));
        values.addView(figure, WRAP, WRAP);
        gap(values, 5);
        String category = entry.getKind() == Entry.Kind.EXPENSE ? Categories.label(entry) : entry.getKind().caption();
        if (entry.awaitingRate()) {
            category = "待换算";
        } else if (entry.getForeign() != null) {
            values.addView(small(host.masked() ? "••••" : entry.getForeign().display()), WRAP, WRAP);
            gap(values, 4);
        }
        if (entry.awaitingAmount()) {
            category = "未入账";
        } else if (review) {
            category = match == null ? "待核对" : "疑似重复";
        }
        TextView tag = single(category, 12, entry.needsCategory() ? AMBER : SUB, false);
        tag.setMaxWidth(dp(125));
        values.addView(tag, WRAP, WRAP);
        line.addView(values);
        return tap(line, Color.TRANSPARENT, 12, () -> host.detail(entry));
    }

    /**
     * 订单行同时显示消费平台和扣款账户，完整来源在明细中查看。
     */
    static String orderPayment(Entry entry, boolean masked) {
        String platform = entry.getPlatform();
        if (masked) {
            return platform;
        }
        String account = entry.getAccount().replace("招商银行", "招行").replace("交通银行", "交行")
            .replace("广发银行", "广发");
        String payment = account.isEmpty() ? entry.getChannel() : account;
        if (platform.isEmpty() || platform.equals(title(entry))) {
            return payment;
        }
        return payment.isEmpty() || payment.startsWith(platform) ? platform : platform + " · " + payment;
    }

    /**
     * 收支、图表和分类共享同一时间范围。
     */
    void summary(boolean accounts, boolean weekly) {
        LinearLayout top = header(page, "收支统计");
        top.addView(actionIcon(R.drawable.v_info, "统计口径", GREEN, WHITE, 44, this::definitions));
        new PeriodPicker(host, period, host::selectPeriod).controls(page);
        overview(weekly);
        gap(page, 14);
        LinearLayout group = card();
        pad(group, 16, 12);
        LinearLayout sort = row();
        fill(sort, text(accounts ? "付款账户" : "支出分类", 16, INK, true));
        sort.addView(pill(accounts ? "按分类" : "按账户", GREEN, MINT, () -> host.switchSummary(!accounts)));
        add(group, sort);
        List<Map.Entry<String, Long>> sorted = stats.distribution(accounts);
        if (sorted.isEmpty()) {
            gap(group, 17);
            center(group, "暂无支出", 14, SUB, false);
        } else if (host.masked()) {
            pair(group, "已隐藏金额", "••••");
        } else {
            gap(group, 4);
            add(group, small("实付 " + shown(stats.expense()) + (stats.refunds() > 0 ? "，未扣退款" : "")));
            MoneyChart.distribution(this, group, sorted, stats.expense(), accounts, period);
        }
        add(page, group);
        if (period.unit() == LedgerPeriod.Unit.MONTH) {
            MonthlyInsights insights = new MonthlyInsights(host, month, today);
            insights.overview(page);
            if (host.ledger().options().summaries() && hasVisibleSpending()) {
                gap(page, 14);
                add(page, pill("查看月度分析  ›", GREEN, WHITE, () -> host.report(month)));
            }
            insights.habits(page);
        } else if (!stats.rows().isEmpty()) {
            gap(page, 14);
            add(page, pill("查看这" + (period.unit() == LedgerPeriod.Unit.DAY ? "一天" : "一周") + "的流水",
                GREEN, WHITE, () -> host.search("")));
        }
    }

    private boolean hasVisibleSpending() {
        return !host.masked() && stats.hasActivity();
    }

    /**
     * 首先显示净支出，再展示原额、退款与收入。三个视图采用相同的统计边界。
     */
    private void overview(boolean weekly) {
        LinearLayout block = card();
        pad(block, 16, 16);
        LinearLayout heading = row();
        LinearLayout headline = column();
        String note = stats.estimated() ? "  ·  含汇率估算" : "";
        add(headline, text("净支出" + note, 14, SUB, true));
        gap(headline, 4);
        TextView amount = single(shown(stats.net()), 30, INK, true);
        fit(amount, 12, 30);
        headline.addView(amount, FILL, dp(42));
        fill(heading, headline);
        if (period.unit() == LedgerPeriod.Unit.MONTH && hasVisibleSpending()) {
            gap(heading, 6);
            LinearLayout mode = segments();
            segment(mode, "每天", !weekly, () -> host.weekly(false));
            segment(mode, "每周", weekly, () -> host.weekly(true));
            heading.addView(mode, dp(112), WRAP);
        }
        add(block, heading);
        if (hasVisibleSpending()) {
            comparison(block);
        }
        gap(block, 14);
        LinearLayout totals = row();
        centeredMetric(totals, "支出", number(stats.expense()), 16);
        centeredMetric(totals, "退款", number(stats.refunds()), 16);
        centeredMetric(totals, "收入", number(stats.income()), 16);
        add(block, totals);
        if (hasVisibleSpending()) {
            gap(block, 16);
            new MoneyChart(host, period, stats, weekly).show(block);
        }
        if (stats.invested() > 0) {
            pair(block, "定投本金 · 不计支出", shown(stats.invested()));
        }
        if (converting > 0) {
            gap(block, 8);
            add(block, small(converting + " 笔外币待换算"));
        }
        add(page, block);
    }

    /**
     * 仅在存在可比的支出或退款时给出差额。有未来日期的账目时按完整期间计算。
     */
    private void comparison(LinearLayout block) {
        boolean future = stats.rows().stream().anyMatch(row -> local(row.getTime()).toLocalDate().isAfter(today));
        LocalDate through = !future && period.contains(today) ? today : period.last();
        int days = (int) (through.toEpochDay() - period.first().toEpochDay()) + 1;
        boolean single = period.unit() == LedgerPeriod.Unit.DAY;
        String mean = single ? "" : "日均 " + shown(LedgerStats.average(stats.net(), days));
        LedgerStats prior = period.comparison(host.ledger().entries(), through);
        String text = mean;
        if (prior.hasActivity()) {
            long difference = stats.net() - prior.net();
            String previous = single ? "前一天" : "上" + period.unit().label;
            if (!through.equals(period.last())) {
                previous += "同期";
            }
            String delta = difference == 0 ? "持平" : (difference > 0 ? "多 " : "少 ") + shown(Math.abs(difference));
            String comparison = "比" + previous + delta;
            String joined = mean + "  ·  " + comparison;
            int width = host.getResources().getConfiguration().screenWidthDp;
            boolean wrap = small(joined).getPaint().measureText(joined) > dp(width - 70);
            text = single ? comparison : (wrap ? mean + "\n" + comparison : joined);
        }
        if (!text.isEmpty()) {
            gap(block, 4);
            add(block, small(text));
        }
    }

    /**
     * 统计口径可随时查看，常用页面只保留数字和需要处理的状态。
     */
    private void definitions() {
        LinearLayout box = column();
        add(box, option(R.drawable.v_wallet, "净支出", "实付支出减去期间内到账的退款", null));
        rule(box);
        add(box, option(R.drawable.v_chart, "分类和账户", "按支出原额统计，组合支付拆分到账户", null));
        rule(box);
        add(box, option(R.drawable.v_calendar, "每周从周一开始", "月图只统计所选月内的日期", null));
        rule(box);
        add(box, option(R.drawable.v_inbox, "不计入收支", "转账、还款、待核对和待换算记录", null));
        new Sheet.Builder(host).setTitle("统计口径").setView(box).show();
    }
}
