package cn.jingzhang.local;

import android.view.Gravity;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.time.LocalDate;
import java.time.YearMonth;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;

/**
 * 根据实际的两笔会员消费发问。使用习惯没有确认前，只展示假设与核对入口。
 *
 * @author Codex
 * @date 2026/12/29
 */
final class SubscriptionPage extends Ui {
    /**
     * 预计续费日不包含时刻。
     */
    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("M 月 d 日", Locale.CHINA);

    /**
     * 仅按本次选择关联两笔账目，切换用户或账目变化后不沿用建议。
     */
    private Entry first;

    /**
     * 第二个候选平台。
     */
    private Entry second;

    /**
     * 最近常用的服务，空值表示两者都用或都不用。
     */
    private Entry preferred;

    /**
     * 两个平台都没用时，分别核对是否还有其他使用人。
     */
    private boolean unused;

    /**
     * 共用情况只在当前会话有效。
     */
    private String sharing = "";

    SubscriptionPage(MainActivity host) {
        super(host);
    }

    void question(LinearLayout page, YearMonth period, List<Entry> members, int space, Runnable skip) {
        Entry a = members.get(0);
        Entry b = members.get(1);
        center(page, "两份会员都在用吗？", 22, INK, true);
        gap(page, 9);
        String type = recurring(a) && recurring(b) ? "续费" : "会员支出";
        center(page, period.getMonthValue() + " 月这 2 笔" + type + "共 " + shown(a.getCents() + b.getCents()),
            14, SUB, false);
        gap(page, space);
        LinearLayout card = card();
        add(card, member(a, false, false));
        rule(card);
        add(card, member(b, true, false));
        rule(card);
        gap(card, 9);
        LinearLayout prompt = row();
        fill(prompt, text("最近常用哪个？", 15, INK, true));
        prompt.addView(pill("跳过", SUB, 0, skip));
        add(card, prompt);
        gap(card, 7);
        LinearLayout choices = row();
        choice(choices, a.getMerchant(), false, () -> choose(a, b, a, false));
        choice(choices, b.getMerchant(), false, () -> choose(a, b, b, false));
        if (host.getResources().getConfiguration().screenWidthDp < NARROW_WIDTH) {
            add(card, choices);
            gap(card, 6);
            choices = row();
        }
        choice(choices, "都常用", false, () -> choose(a, b, null, false));
        choice(choices, "都没用", false, () -> choose(a, b, null, true));
        add(card, choices);
        gap(card, 12);
        add(page, card);
    }

    private void choice(LinearLayout group, String label, boolean active, Runnable action) {
        if (group.getChildCount() > 0) {
            gap(group, 6);
        }
        TextView pick = single(label, 13, active ? WHITE : GREEN, true);
        fit(pick, 10, 13);
        pick.setContentDescription(label);
        pad(pick, 3, 6);
        pick.setGravity(Gravity.CENTER);
        pick.setMinHeight(dp(46));
        fill(group, tap(pick, active ? GREEN : 0xFFF0F2FF, 16, action));
    }

    private void choose(Entry a, Entry b, Entry selected, boolean neither) {
        first = a;
        second = b;
        preferred = selected;
        unused = neither;
        sharing = "";
        host.open(MainActivity.RENEW);
    }

    private boolean recurring(Entry entry) {
        return "自动续费".equals(entry.details().scene()) || "续费标记".equals(entry.details().basis())
            || entry.details().product().contains("连续包月");
    }

    private String cadence(Entry entry, boolean forecast) {
        boolean monthly = entry.details().product().contains("连续包月");
        LocalDate date = local(entry.getTime()).toLocalDate();
        LocalDate next = date.plusMonths(1);
        boolean canPredict = forecast && monthly;
        if (canPredict && !next.isBefore(LocalDate.now(ZONE))) {
            return "预计 " + DAY.format(next) + "  ·  按月推算";
        }
        String type = monthly ? "连续包月" : recurring(entry) ? "续费" : "影音会员";
        return date.getMonthValue() + "/" + date.getDayOfMonth() + " · " + type;
    }

    private LinearLayout member(Entry entry, boolean alternate, boolean forecast) {
        LinearLayout item = row();
        pad(item, 0, 11);
        int shade = alternate ? 0xFF7743BD : SUCCESS;
        int icon = alternate ? R.drawable.v_film : R.drawable.v_play;
        item.addView(picture(icon, shade, tint(shade), 39, 20));
        gap(item, 10);
        fill(item, labels(entry.getMerchant(), cadence(entry, forecast)));
        gap(item, 5);
        TextView price = single(shown(entry.getCents()), 16, INK, true);
        price.setMaxWidth(dp(host.getResources().getConfiguration().screenWidthDp * 0.33f));
        fit(price, 10, 16);
        item.addView(price);
        gap(item, 6);
        item.addView(glyph(R.drawable.v_next, SUB, 13));
        return tap(item, 0, 12, () -> host.detail(entry));
    }

    void suggest(LinearLayout page, SpendingInsight insight) {
        List<Entry> members = host.ledger().options().individual()
            ? insight.memberships() : java.util.Collections.emptyList();
        boolean valid = members.contains(first) && members.contains(second);
        if (!valid) {
            center(page, "账目或分析范围已变化，请重新选择", 15, SUB, false);
            gap(page, 18);
            add(page, primary("返回静账 AI", () -> host.navigate(MainActivity.AI)));
            return;
        }
        star(page, 76);
        gap(page, 13);
        boolean keep = preferred == null && !unused;
        Entry candidate = preferred == first ? second : first;
        String selection = unused ? "两个平台都没用" : keep ? "两个平台都常用" : "常用 " + preferred.getMerchant();
        center(page, selection, 15, GREEN, true);
        gap(page, 14);
        if (keep) {
            center(page, "先保留两份会员", 23, INK, true);
            gap(page, 9);
            center(page, "暂不计入可省金额。", 14, SUB, false);
        } else {
            estimate(page, candidate);
        }
        heading(page, keep || unused ? "核对这两笔会员支出" : "可以先看看这份会员");
        LinearLayout charges = card();
        add(charges, member(candidate, false, !keep));
        if (keep || unused) {
            rule(charges);
            add(charges, member(second, true, !keep));
        }
        add(page, charges);
        gap(page, 10);
        add(page, small("续费信息以平台为准，静账不会自动退订。"));
        if (!keep) {
            sharing(page, candidate);
        }
        gap(page, 16);
        add(page, primary("改选常用平台", () -> host.navigate(MainActivity.AI)));
        gap(page, 6);
        add(page, pill("先跳过", GREEN, WHITE, () -> host.report(insight.period)));
    }

    private void estimate(LinearLayout page, Entry candidate) {
        boolean blocked = !sharing.isEmpty() && !"只有我".equals(sharing);
        long amount = candidate.getCents() + (unused ? second.getCents() : 0);
        String title = blocked ? "先确认使用情况" : "下次不续费，预计少花";
        center(page, title, 17, INK, true);
        gap(page, 7);
        center(page, shown(blocked ? 0 : amount), 32, GREEN, true);
        gap(page, 8);
        String basis = unused ? "按两份会员本次实付合计试算" : "按 " + candidate.getMerchant() + " 本次实付试算";
        center(page, blocked ? "还有共用需求或情况不明，暂不计入可省金额。" : basis + "，不代表已节省。", 13, SUB, false);
    }

    private void sharing(LinearLayout page, Entry candidate) {
        heading(page, unused ? "还有别人使用这些会员吗？" : "还有别人用" + candidate.getMerchant() + "吗？");
        LinearLayout group = row();
        for (String answer : new String[]{"只有我", "有人共用", "不确定"}) {
            choice(group, answer, sharing.equals(answer), () -> {
                sharing = answer;
                host.render();
            });
        }
        add(page, group);
    }
}
