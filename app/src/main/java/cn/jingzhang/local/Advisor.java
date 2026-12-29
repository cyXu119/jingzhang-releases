package cn.jingzhang.local;

import android.os.Bundle;
import android.view.Gravity;
import android.view.inputmethod.EditorInfo;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.time.LocalDate;
import java.time.YearMonth;
import java.util.List;
import java.util.Locale;

/**
 * 静账助理只分派支持的本机查询，不调用模型、写入账本或替用户作出消费决定。
 *
 * @author Codex
 * @date 2026/12/29
 */
final class Advisor extends Ui {
    /**
     * 决定本地分析能使用的字段。
     */
    private final Options options;

    /**
     * 订阅追问的选择只在当前活动内使用。
     */
    private final SubscriptionPage subscriptions;

    /**
     * 试算保留当前页面内的替代成本和次数。
     */
    private final SavingsPage savings;

    /**
     * 从统计或搜索进入观察页时沿用选中的月份。
     */
    private YearMonth period = YearMonth.now(ZONE);

    /**
     * 观察的具体分类。
     */
    private String path = LedgerStats.DELIVERY;

    /**
     * 仅在本次页面会话中跳过订阅建议。
     */
    private boolean skipped;

    Advisor(MainActivity host) {
        super(host);
        options = host.ledger().options();
        subscriptions = new SubscriptionPage(host);
        savings = new SavingsPage(host);
    }

    void focus(String category, YearMonth month) {
        path = category;
        period(month);
    }

    void period(YearMonth month) {
        period = month;
    }

    void save(Bundle state) {
        state.putString("insight_month", period.toString());
        state.putString("insight_topic", path);
    }

    void restore(Bundle state) {
        period = YearMonth.parse(state.getString("insight_month", period.toString()));
        path = state.getString("insight_topic", path);
    }

    void show(LinearLayout page, int screen) {
        boolean home = screen == MainActivity.AI;
        LinearLayout bar;
        if (home) {
            bar = row();
            bar.setMinimumHeight(dp(52));
            bar.addView(single("静账 AI", 26, INK, true));
            gap(bar, 8);
            TextView badge = text("本机分析", 11, GREEN, true);
            badge.setBackground(surface(0xDCFFFFFF, 16));
            pad(badge, 9, 6);
            bar.addView(badge);
            bar.addView(new android.view.View(host), new LinearLayout.LayoutParams(0, 1, 1f));
            add(page, bar);
        } else {
            bar = header(page, titleFor(screen));
        }
        bar.addView(pill("分析范围", GREEN, WHITE, () -> host.open(MainActivity.PRIVACY)));
        if (host.masked() || !options.summaries()) {
            paused(page);
            return;
        }
        LocalDate today = LocalDate.now(ZONE);
        boolean current = home || screen == MainActivity.RENEW || screen == MainActivity.TODAY;
        YearMonth month = current ? YearMonth.from(today) : period;
        SpendingInsight insight = new SpendingInsight(host.ledger().entries(), month, today);
        AnalysisPage analysis = new AnalysisPage(host, insight);
        switch (screen) {
            case MainActivity.OBSERVE -> analysis.observe(page, path);
            case MainActivity.RECAP -> analysis.recap(page);
            case MainActivity.TODAY -> analysis.today(page, today, savings);
            case MainActivity.ESTIMATE -> savings.show(page, insight.now);
            case MainActivity.RENEW -> subscriptions.suggest(page, insight);
            default -> home(page, insight);
        }
        if (insight.now.estimated() || insight.before.estimated()) {
            gap(page, 8);
            center(page, "金额含汇率估算", 12, SUB, false);
        }
        askBox(page, month);
    }

    private String titleFor(int screen) {
        return switch (screen) {
            case MainActivity.OBSERVE -> "消费观察";
            case MainActivity.ESTIMATE -> "省钱试算";
            case MainActivity.TODAY -> "今日消费";
            case MainActivity.RENEW -> "续费建议";
            default -> period.equals(YearMonth.now(ZONE)) ? "本月复盘" : period.getMonthValue() + " 月复盘";
        };
    }

    private void paused(LinearLayout page) {
        gap(page, 55);
        star(page, 104);
        gap(page, 26);
        boolean hidden = host.masked();
        center(page, hidden ? "金额已隐藏" : "已暂停本机分析", 22, INK, true);
        gap(page, 10);
        center(page, hidden ? "在首页点眼睛图标即可恢复查看。" : "开启分类汇总即可复盘。单笔账目与个人备注可单独选择。",
            14, SUB, false);
        gap(page, 24);
        add(page, primary(hidden ? "返回首页" : "设置分析范围", () -> {
            if (hidden) {
                host.navigate(MainActivity.HOME);
            } else {
                host.open(MainActivity.PRIVACY);
            }
        }));
    }

    private void home(LinearLayout page, SpendingInsight insight) {
        int height = host.getResources().getConfiguration().screenHeightDp;
        int space = Math.max(12, Math.min(53, (height - 762) / 2));
        gap(page, space);
        star(page, Math.max(62, Math.min(84, height - 640)));
        gap(page, 12);
        List<Entry> members = options.individual() && !skipped
            ? insight.memberships() : java.util.Collections.emptyList();
        long unknown = LedgerStats.paid(insight.now.expenses(Categories.UNASSIGNED));
        if (unknown > 0 && unknown >= insight.now.expense() - unknown) {
            uncertain(page, insight, unknown, space);
        } else if (members.size() == SpendingInsight.PAIR_SIZE) {
            subscriptions.question(page, insight.period, members, space, () -> {
                skipped = true;
                host.renderTop();
            });
        } else {
            spotlight(page, insight, space);
        }
        gap(page, 14);
        LinearLayout actions = row();
        tool(actions, "本月复盘", R.drawable.v_calendar, GREEN, () -> host.report(insight.period));
        gap(actions, 9);
        tool(actions, "查一笔账", R.drawable.v_search, BLUE, () -> host.search("", insight.period));
        gap(actions, 9);
        tool(actions, "省钱试算", R.drawable.v_calculator, AMBER, () -> calculate(insight.period));
        add(page, actions);
    }

    /**
     * 待分类占实付一半及以上时先显示缺口，避免用少数已分类记录代表全部支出。
     */
    private void uncertain(LinearLayout page, SpendingInsight insight, long unknown, int space) {
        LedgerStats now = insight.now;
        center(page, "本月待分类", 16, SUB, true);
        gap(page, 4);
        center(page, shown(unknown), 32, INK, true);
        gap(page, 7);
        center(page, now.unclassified() + " 笔  ·  占实付 " + LedgerStats.percent(unknown, now.expense()), 14, AMBER, true);
        gap(page, space);
        LinearLayout box = card();
        pad(box, 17, 16);
        LinearLayout totals = row();
        centeredMetric(totals, "全部实付", shown(now.expense()), 19);
        centeredMetric(totals, "已分类", shown(now.expense() - unknown), 19);
        add(box, totals);
        gap(box, 16);
        add(box, primary("查看待分类支出", () -> host.monthCategory(Categories.UNASSIGNED, insight.period)));
        add(page, box);
    }

    /**
     * 汇总页只描述已知的笔数和单价，具体商户仍需用户主动查账或授权单笔分析。
     */
    private void spotlight(LinearLayout page, SpendingInsight insight, int space) {
        LedgerStats now = insight.now;
        List<Entry> video = now.expenses(SpendingInsight.VIDEO);
        boolean suggest = !skipped && !options.individual() && video.size() > 1;
        String topic = suggest ? SpendingInsight.VIDEO : insight.topic();
        String question = suggest ? "影音会员都在用吗？" : "这个月，钱花在哪儿了？";
        if (!now.hasActivity()) {
            question = "本月还没有消费";
        }
        center(page, question, 22, INK, true);
        gap(page, 9);
        String summary = suggest ? video.size() + " 笔会员支出  ·  " + shown(LedgerStats.paid(video))
            : now.purchases() + " 笔支出  ·  净支出 " + shown(now.net());
        center(page, summary, 14, SUB, false);
        gap(page, space);
        LinearLayout box = card();
        pad(box, 17, 18);
        if (suggest) {
            LinearLayout metrics = row();
            centeredMetric(metrics, "平均每笔", shown(SpendingInsight.unit(video)), 19);
            centeredMetric(metrics, "占本月实付", LedgerStats.percent(LedgerStats.paid(video), now.expense()), 19);
            add(box, metrics);
            gap(box, 18);
            add(box, primary("查看会员支出", () -> host.expenses(SpendingInsight.VIDEO, insight.period)));
            gap(box, 4);
            add(box, pill("看看其他消费", GREEN, 0, () -> {
                skipped = true;
                host.renderTop();
            }));
        } else if (!topic.isEmpty()) {
            List<Entry> recent = now.expenses(topic);
            String name = SpendingInsight.name(topic);
            pair(box, name + "  ·  " + recent.size() + " 笔", shown(LedgerStats.paid(recent)));
            rule(box);
            pair(box, "每笔平均", shown(SpendingInsight.unit(recent)));
            gap(box, 5);
            add(box, small(insight.reason(topic)));
            gap(box, 15);
            add(box, primary("看看" + name + "支出", () -> host.observe(topic, insight.period)));
            if (skipped) {
                add(box, pill("查看会员支出", GREEN, 0, () -> {
                    skipped = false;
                    host.renderTop();
                }));
            }
        } else {
            boolean refund = now.refunds() > 0;
            if (refund) {
                pair(box, "本月到账退款", shown(now.refunds()));
                gap(box, 12);
                add(box, primary("查看退款", () -> host.search("退款", insight.period)));
            } else {
                add(box, primary("记一笔", () -> host.editor(null)));
            }
        }
        add(page, box);
    }

    private void tool(LinearLayout parent, String name, int icon, int color, Runnable action) {
        LinearLayout tile = column();
        tile.setGravity(Gravity.CENTER);
        pad(tile, 2, 12);
        tile.addView(picture(icon, color, tint(color), 39, 20), dp(39), dp(39));
        gap(tile, 8);
        center(tile, name, 13, INK, true);
        fill(parent, tap(tile, 0xF5FFFFFF, 21, action));
    }

    private void calculate(YearMonth month) {
        period(month);
        host.open(MainActivity.ESTIMATE);
    }

    private void askBox(LinearLayout page, YearMonth month) {
        gap(page, 14);
        LinearLayout field = row();
        field.setBackground(surface(WHITE, 29));
        field.setPadding(dp(15), dp(6), dp(9), dp(6));
        field.addView(glyph(R.drawable.v_sparkle, GREEN, 19));
        gap(field, 9);
        EditText input = input("本月外卖花了多少？", 80);
        input.setImeOptions(EditorInfo.IME_ACTION_SEND | EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING);
        input.setOnEditorActionListener((view, code, event) -> {
            if (code == EditorInfo.IME_ACTION_SEND) {
                ask(input.getText().toString(), month);
                return true;
            }
            return false;
        });
        fill(field, input);
        field.addView(actionIcon(R.drawable.v_ask, "提问", WHITE, GREEN, 41,
            () -> ask(input.getText().toString(), month)));
        add(page, field);
    }

    /**
     * 只处理已支持的时间和意图。不能可靠回答的问题保留原词交给用户选择查询。
     */
    private void ask(String question, YearMonth month) {
        String query = question.trim().toLowerCase(Locale.ROOT);
        if (query.isEmpty()) {
            host.message("可以问“本月外卖花了多少”或“上月收入”");
            return;
        }
        if (query.contains("上月") || query.contains("上个月")) {
            month = YearMonth.now(ZONE).minusMonths(1);
        } else if (query.contains("本月") || query.contains("这个月")) {
            month = YearMonth.now(ZONE);
        }
        if (Facts.any(query, "试算", "省钱", "能省")) {
            calculate(month);
            return;
        }
        if (query.contains("复盘") || query.contains("总结")) {
            host.report(month);
            return;
        }
        LocalDate today = LocalDate.now(ZONE);
        boolean daily = Facts.any(query, "今天", "今日", "昨天");
        LocalDate day = query.contains("昨天") ? today.minusDays(1) : today;
        LocalDate first = daily ? day : month.atDay(1);
        LocalDate last = month.equals(YearMonth.from(today)) ? today : month.atEndOfMonth();
        LocalDate end = daily ? day : last;
        String keyword = subject(query);
        String topic = category(keyword);
        Entry.Kind kind = query.contains("退款") ? Entry.Kind.REFUND : Entry.Kind.EXPENSE;
        if (query.contains("收入")) {
            kind = Entry.Kind.INCOME;
        }
        boolean credit = kind != Entry.Kind.EXPENSE;
        boolean usesKeyword = !keyword.isEmpty() && (topic.isEmpty() || credit);
        if (usesKeyword) {
            lookup(keyword, first, end, kind);
        } else if (credit) {
            answer(query, first, end, topic);
        } else if (daily) {
            if (topic.isEmpty() && day.equals(today)) {
                host.open(MainActivity.TODAY);
            } else {
                answer(query, first, end, topic);
            }
        } else if (!topic.isEmpty()) {
            host.observe(topic, month);
        } else {
            host.report(month);
        }
    }

    /**
     * 只移除明确的提问语和时间前缀，避免把商户查询误当成当月全部消费。
     */
    static String subject(String question) {
        String clean = question.replaceFirst("[？?！!。，,]+$", "").trim();
        clean = clean.replaceFirst("^(?:帮我查一下|查一下|请问)?(?:我?(?:本月|这个月|上月|上个月|今天|今日|昨天))?", "");
        clean = clean.replaceFirst("^我?在|^我(?=花|支出|消费|收入|退款)", "");
        clean = clean.replaceFirst("(?:一共|总共|共计|共)?(?:花费|花|支付|付|支出|消费)了?(?:多少钱|多少|几次|几笔)$", "");
        return clean.replaceFirst("的?(?:支出|消费|花费|付款|收入|退款)(?:多少钱|多少)?$", "").trim();
    }

    private String category(String keyword) {
        for (String name : Categories.PARENTS) {
            if (keyword.equals(name)) {
                return name;
            }
        }
        return switch (keyword) {
            case "咖啡", "茶饮", "咖啡茶饮" -> LedgerStats.COFFEE;
            case "外卖" -> LedgerStats.DELIVERY;
            case "影音会员" -> SpendingInsight.VIDEO;
            case "会员" -> "订阅";
            default -> "";
        };
    }

    private void answer(String query, LocalDate first, LocalDate end, String topic) {
        LedgerStats stats = new LedgerStats(host.ledger().entries(), first, end);
        String label = topic.isEmpty() ? "付款" : SpendingInsight.name(topic) + "付款";
        long value = LedgerStats.paid(stats.expenses(topic));
        if (query.contains("退款")) {
            label = "全部到账退款";
            value = stats.refunds();
        } else if (query.contains("收入")) {
            label = "全部收入";
            value = stats.income();
        }
        showPrivate(new Sheet.Builder(host).setTitle(stats.period() + "  ·  " + label)
            .setMessage(shown(value) + (stats.estimated() ? "（含汇率估算）" : "") + "\n仅统计已入账的记录。")
            .setPositiveButton("查看账本", (d, which) -> host.ledgerMonth(YearMonth.from(first))));
    }

    private void lookup(String keyword, LocalDate first, LocalDate end, Entry.Kind kind) {
        String summary = "当前只分析分类汇总。可以直接去账本查找，或在分析范围里允许单笔账目。";
        if (options.individual()) {
            LedgerStats stats = new LedgerStats(host.ledger().entries(), first, end);
            summary = keywordResult(stats, keyword, kind);
        }
        showPrivate(new Sheet.Builder(host).setTitle("本机查询").setMessage(summary)
            .setPositiveButton("去查账", (d, which) -> host.search(keyword, YearMonth.from(first))));
    }

    /**
     * 查询仅在当前时段同类型的已入账记录中匹配，个人备注需要独立授权。
     */
    private String keywordResult(LedgerStats stats, String keyword, Entry.Kind kind) {
        long paid = 0;
        int count = 0;
        boolean approximate = false;
        for (Entry row : stats.rows()) {
            if (row.getKind() != kind) {
                continue;
            }
            String facts = row.getMerchant() + " " + row.details().product();
            if (options.notes()) {
                facts += " " + row.details().note();
            }
            if (facts.toLowerCase(Locale.ROOT).contains(keyword)) {
                paid += row.getCents();
                approximate |= row.estimated();
                count++;
            }
        }
        if (count == 0) {
            return stats.period() + "没有匹配的已入账" + kind.caption() + "。可试试分类名称，或去账本按关键词查找。";
        }
        String total = shown(paid) + (approximate ? "（含汇率估算）" : "");
        String method = options.notes() ? "按商户、商品及备注匹配" : "按商户和商品匹配";
        return stats.period() + "匹配 " + count + " 笔" + kind.caption() + "，合计 " + total
            + "。" + method + (kind == Entry.Kind.EXPENSE ? "，未扣除退款。" : "。");
    }
}
