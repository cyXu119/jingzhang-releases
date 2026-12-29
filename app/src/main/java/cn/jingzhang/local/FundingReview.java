package cn.jingzhang.local;

import android.app.AlertDialog;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.ScrollView;

import java.util.List;

/**
 * 只在用户打开账本时提供核对入口，不在支付期间弹出确认窗口。
 */
final class FundingReview extends Ui {
    private static final String[] METHODS = {Funding.FUND, Funding.BALANCE, Funding.OTHER};

    FundingReview(MainActivity host) {
        super(host);
    }

    void offer(LinearLayout page, List<Entry> entries) {
        List<Funding.Pair> pairs = Funding.candidates(entries);
        if (pairs.isEmpty()) {
            return;
        }
        gap(page, 12);
        LinearLayout box = row();
        pad(box, 15, 12);
        box.addView(glyph(R.drawable.v_layers, GREEN, 20));
        gap(box, 10);
        LinearLayout copy = column();
        add(copy, text("核对组合支付", 14, GREEN, true));
        gap(copy, 4);
        add(copy, small("支付宝和银行卡可能重复记账，当前仍按两笔统计"));
        fill(box, copy);
        gap(box, 4);
        box.addView(glyph(R.drawable.v_next, GREEN, 15));
        add(page, tap(box, MINT, 15, () -> select(pairs)));
    }

    void reconsider(LinearLayout content, Entry original, Runnable close) {
        List<Funding.Pair> pairs = Funding.dismissed(original, host.ledger().entries());
        if (pairs.isEmpty()) {
            return;
        }
        gap(content, 12);
        add(content, pill("重新核对组合支付", GREEN, MINT, () -> {
            close.run();
            select(pairs);
        }));
    }

    private void select(List<Funding.Pair> pairs) {
        if (pairs.size() == 1) {
            confirm(pairs.get(0));
            return;
        }
        String[] names = new String[pairs.size()];
        for (int index = 0; index < pairs.size(); index++) {
            Funding.Pair pair = pairs.get(index);
            names[index] = STAMP.format(local(pair.total().getTime())) + "    支付宝 " + yuan(pair.total().getCents())
                + "\n" + pair.part().getAccount() + "    " + yuan(pair.part().getCents());
        }
        new AlertDialog.Builder(host).setTitle("选择要核对的两条记录")
            .setItems(names, (dialog, index) -> confirm(pairs.get(index)))
            .setNegativeButton("取消", null).show();
    }

    private void confirm(Funding.Pair pair) {
        Entry total = pair.total();
        Entry part = pair.part();
        LinearLayout body = column();
        pad(body, 23, 14);
        add(body, text(STAMP.format(local(total.getTime())) + "   " + title(total), 14, SUB, false));
        gap(body, 14);
        amountLine(body, "支付宝实付总额", total.getCents());
        amountLine(body, part.getAccount(), part.getCents());
        rule(body);
        amountLine(body, "其余资金", total.getCents() - part.getCents());
        gap(body, 6);
        add(body, small("如果是同一笔，银行卡扣款已包含在实付总额中。请选择其余资金来源。"));
        RadioGroup choices = new RadioGroup(host);
        for (int i = 0; i < METHODS.length; i++) {
            RadioButton item = new RadioButton(host);
            item.setId(View.generateViewId());
            item.setTag(METHODS[i]);
            item.setText(METHODS[i]);
            item.setTextColor(INK);
            item.setMinHeight(dp(40));
            choices.addView(item);
        }
        Funding existing = total.getFunding();
        if (existing != null) {
            for (int i = 0; i < METHODS.length; i++) {
                if (METHODS[i].equals(existing.wallet())) {
                    choices.check(choices.getChildAt(i).getId());
                }
            }
        }
        add(body, choices);
        gap(body, 7);
        add(body, text("合并后只计 " + yuan(total.getCents()) + "，可在账目详情中撤销。", 13, GREEN, true));
        ScrollView scroll = new ScrollView(host);
        scroll.addView(body);
        AlertDialog dialog = new AlertDialog.Builder(host).setTitle("这是同一笔组合支付吗？").setView(scroll)
            .setNeutralButton("分开记", (d, i) -> host.ledger().combine(pair, null, host::message))
            .setNegativeButton("稍后", null)
            .setPositiveButton("合为一笔", (d, i) -> {
                RadioButton selected = choices.findViewById(choices.getCheckedRadioButtonId());
                if (selected != null) {
                    host.ledger().combine(pair, (String) selected.getTag(), host::message);
                }
            }).show();
        boolean selected = choices.getCheckedRadioButtonId() != View.NO_ID;
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setEnabled(selected);
        choices.setOnCheckedChangeListener((group, checked) ->
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setEnabled(checked != View.NO_ID));
    }

    private void amountLine(LinearLayout parent, String caption, long cents) {
        LinearLayout line = row();
        pad(line, 0, 8);
        fill(line, text(caption, 14, INK, false));
        gap(line, 6);
        line.addView(text(yuan(cents), 16, GREEN, true));
        add(parent, line);
    }

    void details(LinearLayout page, Entry total, Runnable close) {
        Funding split = total.getFunding();
        gap(page, 12);
        LinearLayout block = column();
        pad(block, 14, 12);
        block.setBackground(surface(MINT, 14));
        add(block, text("组合支付 · 只计一笔", 15, GREEN, true));
        if (split.cents() == null) {
            gap(block, 7);
            add(block, small(split.card() + " + " + split.wallet() + "，等待银行扣款确认分摊金额。"));
        } else {
            amountLine(block, split.card(), split.cents());
            amountLine(block, split.wallet(), total.getCents() - split.cents());
        }
        String undo = split.linked() ? "取消合并" : "取消分摊";
        String result = split.linked() ? "将恢复原来的两条记录，银行卡部分会单独计入支出。" : "将保留总金额，移除分摊明细。";
        add(block, pill(undo, GREEN, WHITE, () -> new AlertDialog.Builder(host).setTitle(undo + "？")
            .setMessage(result).setNegativeButton("返回", null)
            .setPositiveButton(undo, (d, i) -> {
                host.ledger().undoFunding(total, host::message);
                close.run();
            }).show()));
        add(page, block);
    }
}
