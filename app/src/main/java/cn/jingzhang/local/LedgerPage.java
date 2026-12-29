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
import java.util.Set;
import java.util.TreeSet;

/**
 * 账本、待核对清单和月报使用相同的净支出口径。
 */
final class LedgerPage extends Ui {
    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("M月d日  EEE", Locale.CHINA);
    private static final int MONTH_OPTIONS = 13;
    private final LinearLayout page;
    private final YearMonth month;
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

    LedgerPage(MainActivity host, LinearLayout page, List<Entry> rows, YearMonth month) {
        super(host);
        this.page = page;
        this.month = month;
        stats = LedgerStats.month(rows, month);
        for (Entry entry : rows) {
            if (entry.awaitingAmount()) {
                reminders.add(entry);
            } else if (entry.needsReview()) {
                pending.add(entry);
            } else if (YearMonth.from(local(entry.getTime())).equals(month)) {
                visible.add(entry);
                if (entry.awaitingRate()) {
                    converting++;
                }
            }
        }
    }

    void home(Entry.Kind filter, int limit) {
        LinearLayout head = titleBar(page, "账本");
        head.addView(actionIcon(R.drawable.v_search, "查一笔账", INK, WHITE, 44, () -> host.search("")));
        gap(head, 9);
        head.addView(actionIcon(R.drawable.v_add, "记一笔", INK, WHITE, 44, () -> host.editor(null)));
        gap(page, 10);
        LinearLayout date = row();
        TextView choice = single(monthName(), 17, INK, true);
        choice.setCompoundDrawablePadding(dp(6));
        choice.setCompoundDrawablesWithIntrinsicBounds(0, 0, R.drawable.v_down, 0);
        choice.setCompoundDrawableTintList(android.content.res.ColorStateList.valueOf(INK));
        choice.setMinHeight(dp(44));
        choice.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout period = row();
        period.addView(tap(choice, Color.TRANSPARENT, 14, this::pickMonth));
        fill(date, period);
        LinearLayout jump = row();
        pad(jump, 7, 12);
        jump.addView(glyph(R.drawable.v_chart, GREEN, 16));
        gap(jump, 5);
        jump.addView(text("收支统计  ›", 14, GREEN, true));
        date.addView(tap(jump, Color.TRANSPARENT, 14, () -> host.summary(month)));
        add(page, date);
        gap(page, 10);
        LinearLayout overview = row();
        overview.setBackground(surface(WHITE, 23));
        pad(overview, 8, 18);
        centeredMetric(overview, "支出", number(stats.expense()), 18);
        centeredMetric(overview, "退款", number(stats.refunds()), 18);
        centeredMetric(overview, "收入", number(stats.income()), 18);
        add(page, overview);
        if (stats.estimated() || converting > 0) {
            gap(page, 7);
            String note = stats.estimated() ? "收支含按参考汇率折算的金额。" : "";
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
            center("当月暂无这类记录", 15, SUB);
        } else {
            list(selected, limit);
        }
        gap(page, 14);
        LinearLayout tools = card();
        if (stats.unclassified() > 0) {
            add(tools, option(R.drawable.v_tags, stats.unclassified() + " 笔待分类", "已计入支出，可批量整理",
                () -> host.openCategory(Categories.UNASSIGNED)));
            rule(tools);
        }
        add(tools, option(R.drawable.v_layers, "整理本月", "预览重复记录和分类建议", () -> new CleanupDialog(host).show(month)));
        add(page, tools);
    }

    private String number(long value) {
        return host.masked() ? "••••" : Money.format(value);
    }

    private String monthName() {
        return month.getYear() + " 年 " + month.getMonthValue() + " 月";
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
        String label = quiet ? reminders.size() + " 条提醒待补金额，暂不计收支"
            : pending.size() + " 笔待核对，暂不计入收支";
        gap(page, 12);
        LinearLayout link = row();
        pad(link, 14, 12);
        link.addView(glyph(R.drawable.v_inbox, color, 20));
        gap(link, 8);
        fill(link, text(label, 13, color, !quiet));
        link.addView(glyph(R.drawable.v_next, color, 16));
        add(page, tap(link, quiet ? WHITE : SAND, 15, () -> host.openReview(quiet)));
    }

    private void pickMonth() {
        List<YearMonth> choices = new ArrayList<>();
        Set<YearMonth> periods = new TreeSet<>((x, y) -> y.compareTo(x));
        for (int i = 0; i < MONTH_OPTIONS; i++) {
            periods.add(YearMonth.now(ZONE).minusMonths(i));
        }
        for (Entry entry : host.ledger().entries()) {
            periods.add(YearMonth.from(local(entry.getTime())));
        }
        choices.addAll(periods);
        String[] names = new String[choices.size()];
        for (int i = 0; i < choices.size(); i++) {
            YearMonth option = choices.get(i);
            names[i] = option.getYear() + " 年 " + option.getMonthValue() + " 月";
        }
        new android.app.AlertDialog.Builder(host).setTitle("选择月份")
            .setSingleChoiceItems(names, choices.indexOf(month), (dialog, which) -> {
                host.selectMonth(choices.get(which));
                dialog.dismiss();
            }).setNegativeButton("取消", null).show();
    }

    private void empty() {
        LinearLayout box = card();
        box.setGravity(Gravity.CENTER_HORIZONTAL);
        pad(box, 20, 24);
        boolean enabled = host.ledger().options().enabled() && host.ledger().options().access();
        box.addView(picture(enabled ? R.drawable.v_inbox : R.drawable.v_bell, GREEN, MINT, 52, 25), dp(52), dp(52));
        gap(box, 15);
        TextView title = text(enabled ? "这个月还没有记录" : "付款后，账目自动整理", 17, INK, true);
        title.setGravity(Gravity.CENTER);
        add(box, title);
        gap(box, 8);
        String copy = enabled ? "支持的消费通知会在这里汇总。\n也可以从个人账单补入之前的记录。"
            : "授权后，在手机上识别交易通知。\n金额明确就记账，拿不准的留给你核对。";
        TextView explain = text(copy, 13, SUB, false);
        explain.setGravity(Gravity.CENTER);
        explain.setLineSpacing(dp(5), 1);
        add(box, explain);
        gap(box, 18);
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
        String date = month.getYear() + " 年 " + month.getMonthValue() + " 月";
        add(page, text(date + "  ·  " + rows.size() + " 笔  ·  " + shown(total), 15, GREEN, true));
        gap(page, 9);
        if (unknown) {
            String tip = rows.isEmpty() ? "本月已整理完" : "这些消费已计入支出。点开一笔补用途，或勾选相同用途一起分类。";
            add(page, small(tip));
            if (!rows.isEmpty()) {
                gap(page, 12);
                LinearLayout source = card();
                add(source, option(R.drawable.v_download, "从个人账单补充明细",
                    "本机核对微信或支付宝账单，先预览再导入", host::chooseBill));
                add(page, source);
            }
        } else {
            add(page, small("按付款时的实付金额统计。点开一笔可查看来源、修改分类和补充备注。"));
        }
        list(rows, limit);
    }

    /**
     * 人工归为其他的消费与尚无分类依据的消费分开统计。
     */
    private static String groupName(Entry entry) {
        return entry.needsCategory() ? Categories.UNASSIGNED : entry.getCategory();
    }

    void review(int limit, boolean showReminders, String focus) {
        header(page, "待核对");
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
        add(page, small("包含所有月份。这里只列需要判断的记录，确认前不计入收支。"));
        if (pairs.size() > 1 && !host.masked()) {
            gap(page, 12);
            LinearLayout offer = card();
            String hint = pairs.size() + " 组可对照已入账明细，勾选同一笔后合并";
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
        list(others, limit);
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
        add(page, small("这些通知缺少明确金额，可能与已记账目重复。暂不计入收支。"
            + "收到匹配的凭证后会自动补全，也可以点开手动填写。"));
        gap(page, 12);
        LinearLayout source = card();
        add(source, option(R.drawable.v_download, "用微信或支付宝账单补全", "仅在本机核对，导入前可预览", host::chooseBill));
        add(page, source);
        list(reminders, limit);
    }

    private void center(String title, int size, int color) {
        TextView label = text(title, size, color, true);
        label.setGravity(Gravity.CENTER);
        add(page, label);
    }

    private void list(List<Entry> entries, int limit) {
        Map<LocalDate, Long> daily = new java.util.HashMap<>();
        for (Entry entry : entries) {
            if (entry.posted()) {
                daily.merge(local(entry.getTime()).toLocalDate(), entry.expense(), Long::sum);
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
                fill(dateLine, single(header, 13, SUB, true));
                if (daily.containsKey(date) && !host.masked()) {
                    dateLine.addView(single("净支出 " + yuan(daily.get(date)), 12, SUB, true));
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
        line.addView(picture(icon, tone, tint(tone), 40, 21));
        gap(line, 11);
        LinearLayout labels = column();
        String main = title(entry);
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
            context += "  " + entry.sourceNames();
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
        add(labels, single(context, 12, review ? AMBER : SUB, false));
        if (match != null) {
            gap(labels, 4);
            String other = CLOCK.format(local(match.getTime())) + "  " + title(match);
            add(labels, single("已记  " + other, 12, GREEN, false));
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
        figure.setMaxWidth(dp(136));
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
     * 收支趋势按当月实际天数绘制，历史月份比较完整自然月。
     */
    void summary(boolean accounts, boolean weekly) {
        LinearLayout top = header(page, "收支统计");
        top.addView(pill(monthName() + " ﹀", GREEN, WHITE, this::pickMonth));
        boolean current = YearMonth.from(today).equals(month);
        LedgerStats span = current ? LedgerStats.through(visible, today) : stats;
        LedgerStats before = span.previous(host.ledger().entries(), today);
        LinearLayout block = card();
        pad(block, 16, 15);
        LinearLayout controls = row();
        String caption = current ? "本月净支出" : "月净支出";
        fill(controls, text(caption, 15, INK, true));
        LinearLayout period = segments();
        segment(period, "按日", !weekly, () -> host.weekly(false));
        segment(period, "按周", weekly, () -> host.weekly(true));
        controls.addView(period, dp(125), WRAP);
        add(block, controls);
        gap(block, 9);
        TextView amount = single(shown(stats.net()), 28, INK, true);
        fit(amount, 14, 28);
        block.addView(amount, FILL, dp(37));
        String average = shown(LedgerStats.average(span.net(), span.length()));
        add(block, small("日均 " + average + (stats.estimated() ? "   ·   含汇率估算" : "")));
        if (span.length() != stats.length() && span.rows().size() != stats.rows().size()) {
            add(block, small("总额含本月未来日期的账目，日均和趋势只算到今天。"));
        }
        if (!host.masked() && span.hasActivity()) {
            gap(block, 8);
            block.addView(new MoneyChart(host, span.trend(weekly)), FILL, dp(105));
            LinearLayout dates = row();
            fill(dates, small("1 日"));
            dates.addView(small(weekly ? "按周累计" : "按日累计"));
            TextView end = small(span.length() + " 日");
            end.setGravity(Gravity.END);
            fill(dates, end);
            add(block, dates);
            gap(block, 12);
            String delta = MoneyChart.comparison(span, before);
            add(block, text(delta, 13, GREEN, true));
        }
        if (stats.invested() > 0) {
            pair(block, "定投本金 · 不计消费", shown(stats.invested()));
        }
        if (converting > 0) {
            add(block, small(converting + " 笔外币换算后计入收支"));
        }
        add(page, block);
        gap(page, 14);
        LinearLayout group = card();
        pad(group, 16, 14);
        LinearLayout sort = row();
        fill(sort, text(accounts ? "付款账户" : "支出分类", 16, INK, true));
        sort.addView(pill(accounts ? "按分类" : "按账户", GREEN, MINT, () -> host.switchSummary(!accounts)));
        add(group, sort);
        List<Map.Entry<String, Long>> sorted = stats.distribution(accounts);
        if (sorted.isEmpty()) {
            gap(group, 17);
            center(group, "当月还没有可统计的消费", 14, SUB, false);
        } else if (host.masked()) {
            pair(group, "已隐藏金额", "••••");
        } else {
            MoneyChart.distribution(this, group, sorted, stats.expense(), accounts, month);
        }
        add(page, group);
        gap(page, 10);
        add(page, small("消费按实付统计，退款在到账月冲减净支出。转账、还款和待核对记录不计收支。"));
        if (host.ledger().options().summaries() && !host.masked()) {
            gap(page, 14);
            add(page, primary("让 AI 解读这个月", () -> host.report(month)));
        }
        MonthlyInsights insights = new MonthlyInsights(host, month, today);
        insights.overview(page);
        insights.habits(page);
    }
}
