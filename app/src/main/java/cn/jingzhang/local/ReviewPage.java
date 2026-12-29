package cn.jingzhang.local;

import android.widget.LinearLayout;
import android.widget.TextView;

import java.time.YearMonth;
import java.util.Map;

/**
 * 对照唯一匹配的两条提醒，在决定前展示对净支出的实际影响。
 *
 * @author Codex
 * @date 2026/12/29
 */
final class ReviewPage extends Ui {
    /**
     * 仅在当前页面实例内保留上次核对的撤销信息。
     */
    private LedgerApp.Decision decision;

    /**
     * 写入完成前禁止再次提交。
     */
    private boolean saving;

    ReviewPage(MainActivity host) {
        super(host);
    }

    /**
     * 账本推送新快照时重新检查候选，避免直接使用过期的金额和商户。
     */
    void compare(LinearLayout page, String id) {
        LinearLayout bar = header(page, "待核对");
        bar.addView(pill("稍后处理", GREEN, WHITE, host::backPage));
        if (saving) {
            center(page, "正在保存…", 15, SUB, false);
            return;
        }
        if (!host.masked()) {
            for (Map.Entry<Entry, Entry> match : Book.reviewPairs(host.ledger().entries()).entrySet()) {
                if (match.getKey().getId().equals(id)) {
                    preview(page, match.getValue(), match.getKey());
                    return;
                }
            }
        }
        unavailable(page);
    }

    private void preview(LinearLayout page, Entry original, Entry pending) {
        boolean refund = pending.getKind() == Entry.Kind.REFUND;
        long seconds = Math.abs(original.getTime() - pending.getTime()) / 1000;
        String apart = seconds == 0 ? "同一秒" : "相隔 " + seconds + " 秒";
        center(page, refund ? "同一笔退款？" : "同一笔消费？", 18, INK, true);
        gap(page, 6);
        TextView number = single(shown(pending.getCents()), 36, INK, true);
        number.setGravity(android.view.Gravity.CENTER);
        fit(number, 14, 36);
        page.addView(number, FILL, dp(50));
        gap(page, 12);
        LinearLayout proofs = card();
        pad(proofs, 15, 15);
        java.time.LocalDate date = local(pending.getTime()).toLocalDate();
        LinearLayout head = row();
        fill(head, text(date.toString(), 14, INK, true));
        head.addView(text(apart, 13, GREEN, true));
        add(proofs, head);
        gap(proofs, 10);
        rule(proofs);
        proofRow(proofs, pending, true, false);
        proofRow(proofs, original, false, !date.equals(local(original.getTime()).toLocalDate()));
        add(page, proofs);
        gap(page, 14);
        Entry combined = Book.merge(original, pending);
        combined.setTime(original.getTime());
        host.ledger().rules().apply(combined);
        LinearLayout preview = card();
        pair(preview, "合并后", title(combined));
        rule(preview);
        pair(preview, "分类", Categories.label(combined));
        String method = combined.getAccount();
        if (!method.isEmpty()) {
            rule(preview);
            pair(preview, "账户", method);
        }
        YearMonth period = YearMonth.from(local(original.getTime()));
        long net = LedgerStats.month(host.ledger().entries(), period).net();
        rule(preview);
        pair(preview, period.getMonthValue() + " 月净支出不变", shown(net));
        add(page, preview);
        gap(page, 18);
        add(page, primary("合并为一笔", () -> decide(original, pending, true)));
        gap(page, 10);
        String effect = "保留两笔  ·  增加" + (refund ? "退款 " : "支出 ") + shown(pending.getCents());
        TextView keep = pill(effect, GREEN, WHITE, () -> decide(original, pending, false));
        keep.setMinHeight(dp(50));
        add(page, keep);
        gap(page, 8);
        add(page, pill("修改或移除待核对项", SUB, 0, () -> host.editor(pending)));
    }

    private void decide(Entry original, Entry pending, boolean merge) {
        if (saving) {
            return;
        }
        saving = true;
        host.ledger().decide(pending, original, merge, result -> {
            saving = false;
            decision = result;
            host.reviewResult(pending.getId());
        }, this::failed);
    }

    private void failed(String reason) {
        saving = false;
        host.message(reason);
        host.render();
    }

    void result(LinearLayout page) {
        LinearLayout bar = header(page, "核对结果");
        boolean visible = decision != null && !host.masked();
        if (!visible || !host.ledger().entries().contains(decision.posted)) {
            unavailable(page);
            return;
        }
        bar.addView(pill("撤销", GREEN, WHITE, this::undo));
        boolean merged = decision.merged();
        star(page, 84);
        gap(page, 12);
        center(page, merged ? "已合并为一笔" : "已保留两笔", 23, INK, true);
        gap(page, 8);
        center(page, merged ? "两份来源信息都保留，净支出不变。" : "两笔记录已分别入账。", 14, SUB, false);
        gap(page, 18);
        LinearLayout block = card();
        if (!merged) {
            add(block, transaction(decision.original, true));
            rule(block);
        }
        add(block, transaction(decision.posted, true));
        rule(block);
        pair(block, "支付渠道", route(decision.posted));
        pair(block, "资金账户", decision.posted.getAccount().isEmpty() ? "未记录" : decision.posted.getAccount());
        add(page, block);
        heading(page, "原始来源");
        LinearLayout proofs = card();
        pair(proofs, decision.original.sourceNames(), STAMP.format(local(decision.original.getTime())));
        rule(proofs);
        pair(proofs, decision.pending.sourceNames(), STAMP.format(local(decision.pending.getTime())));
        add(page, proofs);
        gap(page, 18);
        add(page, primary("查看账本", () -> host.ledgerMonth(YearMonth.from(local(decision.posted.getTime())))));
        gap(page, 10);
        LinearLayout home = iconPill(R.drawable.v_home, "返回首页", () -> host.navigate(MainActivity.HOME));
        home.setGravity(android.view.Gravity.CENTER);
        add(page, home);
    }

    private void undo() {
        if (saving || decision == null) {
            return;
        }
        saving = true;
        host.ledger().undoDecision(decision, () -> {
            saving = false;
            decision = null;
            host.message("已恢复到核对前");
            host.returnToReview();
        }, this::failed);
    }

    private void unavailable(LinearLayout page) {
        center(page, host.masked() ? "金额已隐藏，请先回首页显示" : "账目已变化，请回到账本查看", 15, SUB, false);
        gap(page, 20);
        add(page, primary("回到账本", () -> host.navigate(MainActivity.LEDGER)));
    }
}
