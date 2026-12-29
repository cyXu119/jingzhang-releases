package cn.jingzhang.local;

import android.graphics.Color;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.time.LocalDate;
import java.time.YearMonth;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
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
    private long expense;
    private long refund;
    private long income;
    /**
     * 用户确认的定投本金不计入消费。
     */
    private long investment;
    private long todayExpense;
    private int payments;
    /**
     * 当月已入账且用途未知的消费笔数。
     */
    private int unassigned;
    private int converting;
    private boolean estimated;

    LedgerPage(MainActivity host, LinearLayout page, List<Entry> rows, YearMonth month) {
        super(host);
        this.page = page;
        this.month = month;
        for (Entry row : rows) {
            if (row.awaitingAmount()) {
                reminders.add(row);
                continue;
            }
            if (row.needsReview()) {
                pending.add(row);
                continue;
            }
            LocalDate date = local(row.getTime()).toLocalDate();
            if (!YearMonth.from(date).equals(month)) {
                continue;
            }
            visible.add(row);
            if (row.awaitingRate()) {
                converting++;
                continue;
            }
            estimated |= row.estimated() && row.getKind() != Entry.Kind.TRANSFER;
            if (today.equals(date)) {
                todayExpense += row.expense();
            }
            switch (row.getKind()) {
                case EXPENSE:
                    expense += row.getCents();
                    payments++;
                    if (row.needsCategory()) {
                        unassigned++;
                    }
                    break;
                case REFUND:
                    refund += row.getCents();
                    break;
                case INCOME:
                    income += row.getCents();
                    break;
                case TRANSFER:
                    if (row.investment()) {
                        investment += row.getCents();
                    }
                    break;
                default:
                    throw new IllegalStateException("未知交易类型");
            }
        }
    }

    void home(Entry.Kind filter, int limit) {
        LinearLayout head = row();
        TextView title = text("静账", 25, INK, true);
        title.setLetterSpacing(0.035f);
        fill(head, title);
        head.addView(status());
        add(page, head);
        gap(page, 15);
        add(page, hero());
        Options options = host.ledger().options();
        boolean requested = options.enabled() && options.reviewAlerts();
        if (requested && !host.ledger().alerts().available()) {
            gap(page, 12);
            LinearLayout alert = card();
            add(alert, option(R.drawable.v_bell, "允许待核对提醒", "系统通知未开启，点此设置", host::allowReviewAlerts));
            add(page, alert);
        }
        if (filter == null || filter == Entry.Kind.EXPENSE) {
            new FundingReview(host).offer(page, visible);
            if (unassigned > 0) {
                gap(page, 12);
                LinearLayout organize = row();
                pad(organize, 14, 12);
                organize.addView(glyph(R.drawable.v_layers, GREEN, 20));
                gap(organize, 8);
                fill(organize, text("本月 " + unassigned + " 笔待分类，已计入支出", 13, GREEN, true));
                organize.addView(glyph(R.drawable.v_next, GREEN, 16));
                add(page, tap(organize, MINT, 15, () -> host.openCategory(Categories.UNASSIGNED)));
            }
        }
        reviewLink();
        gap(page, 20);
        LinearLayout bar = row();
        fill(bar, text("收支明细", 18, INK, true));
        bar.addView(pill("整理本月", GREEN, MINT, () -> new CleanupDialog(host).show(month)));
        gap(bar, 8);
        bar.addView(pill("＋ 记一笔", WHITE, GREEN, () -> host.editor(null)));
        add(page, bar);
        gap(page, 10);
        if (visible.isEmpty()) {
            empty();
        } else {
            LinearLayout filters = row();
            filters.setBackground(surface(0xFFE8EDE8, 15));
            pad(filters, 4, 4);
            segment(filters, "全部", filter == null, () -> host.setFilter(null));
            for (Entry.Kind value : Entry.Kind.values()) {
                segment(filters, value.caption(), value == filter, () -> host.setFilter(value));
            }
            add(page, filters);
            List<Entry> selected = new ArrayList<>();
            for (Entry row : visible) {
                if (filter == null || filter == row.getKind()) {
                    selected.add(row);
                }
            }
            if (selected.isEmpty()) {
                gap(page, 25);
                center("当月暂无这类记录", 14, SUB);
            } else {
                list(selected, limit);
            }
        }
        gap(page, 19);
        TextView note = small("只在本机保存   ·   数据已加密");
        note.setGravity(Gravity.CENTER);
        add(page, note);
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

    private View status() {
        Options options = host.ledger().options();
        boolean granted = options.access();
        boolean connected = options.enabled() && granted && PaymentListener.connected();
        String name = "开启自动记账";
        if (connected) {
            name = GuardService.active() ? "通知守护中" : "通知已连接";
        } else if (options.enabled()) {
            name = granted ? "正在连接" : "等待授权";
        }
        int foreground = connected ? GREEN : AMBER;
        LinearLayout badge = row();
        pad(badge, 12, 9);
        View dot = new View(host);
        dot.setBackground(surface(connected ? 0xFF21A479 : 0xFFDB8F35, 4));
        badge.addView(dot, dp(7), dp(7));
        gap(badge, 7);
        badge.addView(text(name, 12, foreground, true));
        gap(badge, 3);
        badge.addView(glyph(R.drawable.v_next, foreground, 12));
        return tap(badge, connected ? MINT : SAND, 24, () -> host.navigate(MainActivity.SETTINGS));
    }

    private FrameLayout hero() {
        FrameLayout box = new Landscape(host);
        box.setBackground(surface(GREEN, 24));
        box.setClipToOutline(true);
        LinearLayout content = column();
        content.setPadding(dp(20), dp(15), dp(20), dp(19));
        box.addView(content, FILL, WRAP);
        LinearLayout date = row();
        TextView label = text(month.getYear() + " 年 " + month.getMonthValue() + " 月", 14, WHITE, true);
        label.setMinHeight(dp(34));
        label.setGravity(Gravity.CENTER_VERTICAL);
        date.addView(tap(label, Color.TRANSPARENT, 10, this::pickMonth));
        gap(date, 5);
        date.addView(actionIcon(R.drawable.v_down, "选择月份", WHITE, Color.TRANSPARENT, 30, this::pickMonth));
        date.addView(new View(host), new LinearLayout.LayoutParams(0, 1, 1f));
        int icon = host.masked() ? R.drawable.v_hide : R.drawable.v_eye;
        date.addView(actionIcon(icon, host.masked() ? "显示金额" : "隐藏金额", WHITE, 0x1FFFFFFF, 34, host::mask));
        add(content, date);
        gap(content, 8);
        add(content, text(netLabel(), 13, 0xFFC3E4D7, false));
        gap(content, 3);
        TextView amount = single(shown(expense - refund), 34, WHITE, true);
        fit(amount, 15, 35);
        amount.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout mainLine = row();
        mainLine.addView(amount, new LinearLayout.LayoutParams(0, dp(47), 0.7f));
        mainLine.addView(new View(host), new LinearLayout.LayoutParams(0, 1, 0.3f));
        add(content, mainLine);
        gap(content, 14);
        View line = new View(host);
        line.setBackgroundColor(0x36FFFFFF);
        content.addView(line, FILL, Math.max(1, dp(0.6f)));
        gap(content, 14);
        LinearLayout stats = row();
        if (YearMonth.from(today).equals(month)) {
            stat(stats, "今日净支出", shown(todayExpense));
        } else {
            stat(stats, "消费笔数", payments + " 笔");
        }
        stat(stats, "当月收入", shown(income));
        stat(stats, "退款到账", shown(refund));
        add(content, stats);
        return box;
    }

    private void stat(LinearLayout parent, String label, String amount) {
        LinearLayout group = column();
        add(group, text(label, 12, 0xFFC3DFD6, false));
        gap(group, 5);
        TextView value = single(amount, 15, WHITE, true);
        fit(value, 9, 15);
        group.addView(value, FILL, dp(21));
        fill(parent, group);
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

    private String shown(long value) {
        return host.masked() ? "••••" : yuan(value);
    }

    private String netLabel() {
        return estimated ? "当月净支出 · 含汇率估算" : "当月净支出";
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
            add(box, primary("设置自动记账", () -> host.navigate(MainActivity.SETTINGS)));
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
        LinearLayout top = row();
        top.addView(actionIcon(R.drawable.v_prev, "回到账本", INK, WHITE, 38, () -> host.navigate(MainActivity.LEDGER)));
        gap(top, 12);
        fill(top, text("账目核对", 22, INK, true));
        add(page, top);
        gap(page, 14);
        LinearLayout filters = row();
        filters.setBackground(surface(0xFFE8EDE8, 15));
        pad(filters, 4, 4);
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
        if (!pairs.isEmpty()) {
            gap(page, 12);
            LinearLayout offer = card();
            String hint = pairs.size() + " 组可对照已入账明细，勾选同一笔后合并";
            add(offer, option(R.drawable.v_layers, "批量核对同额记录", hint, () -> new ReviewDialog(host).show(pairs)));
            add(page, offer);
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
                add(page, text(header, 13, SUB, true));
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
        return tap(line, Color.TRANSPARENT, 12, () -> host.editor(entry));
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

    private void segment(LinearLayout parent, String label, boolean active, Runnable click) {
        TextView item = text(label, 13, active ? GREEN : SUB, active);
        item.setGravity(Gravity.CENTER);
        item.setMinHeight(dp(34));
        tap(item, active ? WHITE : Color.TRANSPARENT, 12, click);
        fill(parent, item);
    }

    void summary(boolean accounts) {
        LinearLayout top = row();
        fill(top, text("月度统计", 24, INK, true));
        top.addView(pill(month.getYear() + " 年 " + month.getMonthValue() + " 月  ﹀", GREEN, WHITE, this::pickMonth));
        add(page, top);
        gap(page, 18);
        LinearLayout numbers = card();
        pad(numbers, 20, 19);
        add(numbers, small(netLabel()));
        gap(numbers, 7);
        add(numbers, text(shown(expense - refund), 27, INK, true));
        gap(numbers, 17);
        rule(numbers);
        metric(numbers, "消费合计  ·  " + payments + " 笔", expense);
        metric(numbers, "退款到账", refund);
        metric(numbers, "本月收入", income);
        if (investment > 0) {
            metric(numbers, "基金定投 · 不计入消费", investment);
        }
        if (converting > 0) {
            gap(numbers, 12);
            add(numbers, small("另有 " + converting + " 笔外币已记录，换算后计入人民币统计。"));
        }
        add(page, numbers);
        MonthlyInsights insights = new MonthlyInsights(host, month, today);
        insights.overview(page);
        heading(page, "消费分布");
        LinearLayout choose = row();
        choose.setBackground(surface(0xFFE8EDE8, 16));
        pad(choose, 4, 4);
        segment(choose, "按分类", !accounts, () -> host.switchSummary(false));
        segment(choose, "按付款账户", accounts, () -> host.switchSummary(true));
        add(page, choose);
        gap(page, 12);
        Map<String, Long> totals = new LinkedHashMap<>();
        for (Entry entry : visible) {
            if (!entry.posted() || entry.getKind() != Entry.Kind.EXPENSE) {
                continue;
            }
            if (accounts) {
                Funding.allocate(totals, entry);
            } else {
                totals.merge(groupName(entry), entry.getCents(), Long::sum);
            }
        }
        LinearLayout content = card();
        pad(content, 18, 14);
        if (totals.isEmpty()) {
            String copy = converting > 0 ? "外币消费换算后显示在这里" : "本月还没有消费记录";
            TextView empty = text(copy, 14, SUB, false);
            empty.setGravity(Gravity.CENTER);
            pad(empty, 0, 20);
            add(content, empty);
        } else {
            List<Map.Entry<String, Long>> sorted = new ArrayList<>(totals.entrySet());
            sorted.sort(Map.Entry.<String, Long>comparingByValue().reversed());
            for (Map.Entry<String, Long> item : sorted) {
                distribution(content, item.getKey(), item.getValue(), accounts);
            }
        }
        add(page, content);
        gap(page, 12);
        add(page, small("消费分布按付款时金额统计。退款在到账月份冲减净支出，转账、还款和待核对记录不计收支。"));
        insights.habits(page);
    }

    private void metric(LinearLayout box, String key, long value) {
        LinearLayout line = row();
        gap(box, 12);
        fill(line, text(key, 14, SUB, false));
        line.addView(text(shown(value), 15, INK, true));
        add(box, line);
    }

    private void distribution(LinearLayout box, String label, long amount, boolean accounts) {
        LinearLayout group = row();
        pad(group, 0, 11);
        int color = accounts ? GREEN : categoryColor(label);
        group.addView(picture(accounts ? R.drawable.v_card : categoryIcon(label), color, tint(color), 38, 19));
        gap(group, 12);
        LinearLayout body = column();
        LinearLayout labels = row();
        fill(labels, single(label, 14, INK, true));
        labels.addView(text(shown(amount), 14, INK, true));
        add(body, labels);
        gap(body, 8);
        LinearLayout track = row();
        track.setBackground(surface(LINE, 5));
        track.setWeightSum(1f);
        View bar = new View(host);
        bar.setBackground(surface(color, 5));
        track.addView(bar, new LinearLayout.LayoutParams(0, dp(5), (float) amount / expense));
        add(body, track);
        fill(group, body);
        if (!accounts) {
            gap(group, 5);
            group.addView(glyph(R.drawable.v_next, SUB, 14));
            tap(group, Color.TRANSPARENT, 10, () -> host.openCategory(label));
        }
        add(box, group);
    }
}
