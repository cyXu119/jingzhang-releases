package cn.jingzhang.local;

import android.app.AlertDialog;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.time.format.DateTimeFormatter;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

/**
 * 已入账交易的只读视图。来源和推断依据与个人备注分开，避免把猜测当作商品描述。
 *
 * @author Codex
 * @date 2026/12/29
 */
final class EntryPage extends Ui {
    /**
     * 账本按北京时间显示原始交易日期。
     */
    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("yyyy 年 M 月 d 日  HH:mm", Locale.CHINA);

    EntryPage(MainActivity host) {
        super(host);
    }

    void show(LinearLayout page, String id) {
        LinearLayout bar = header(page, "账目详情");
        for (Entry entry : host.ledger().entries()) {
            if (!host.masked() && entry.getId().equals(id)) {
                bar.addView(iconPill(R.drawable.v_pencil, "编辑", () -> host.editor(entry)));
                hero(page, entry);
                attributes(page, entry);
                evidence(page, entry);
                String note = entry.details().note();
                if (!note.isEmpty()) {
                    heading(page, "个人备注");
                    TextView content = text(note, 15, INK, false);
                    content.setBackground(surface(WHITE, 18));
                    pad(content, 16, 14);
                    add(page, content);
                }
                gap(page, 17);
                add(page, primary(note.isEmpty() ? "添加备注" : "修改备注", () -> note(entry)));
                return;
            }
        }
        center(page, host.masked() ? "当前已隐藏金额" : "账目已移除或已并入其他记录", 15, SUB, false);
        gap(page, 20);
        add(page, primary("返回", host::backPage));
    }

    private void hero(LinearLayout page, Entry entry) {
        center(page, title(entry), 19, INK, true);
        gap(page, 9);
        String figure = amount(entry);
        if (entry.getCents() != null) {
            figure = figure.replace(Money.format(entry.getCents()), yuan(entry.getCents()));
        }
        TextView number = single(figure, 39, INK, true);
        fit(number, 15, 39);
        number.setGravity(android.view.Gravity.CENTER);
        page.addView(number, FILL, dp(54));
        gap(page, 7);
        String method = entry.from(Source.Family.MANUAL) ? "手动记账" : "自动记账";
        if (entry.from(Source.Family.BILL)) {
            method = "账单核对";
        }
        if (entry.awaitingRate()) {
            method = "待折算，暂未计入收支";
        }
        center(page, entry.getKind().caption() + "  ·  " + method, 13, GREEN, true);
        gap(page, 19);
    }

    private void attributes(LinearLayout page, Entry entry) {
        LinearLayout box = card();
        PurchaseDetails detail = entry.details();
        if (entry.getKind() == Entry.Kind.EXPENSE || entry.getKind() == Entry.Kind.REFUND) {
            pair(box, "分类", Categories.label(entry));
        }
        fact(box, "商品或服务", detail.product());
        fact(box, "交易场景", detail.scene());
        fact(box, "交易时间", DATE.format(local(entry.getTime())));
        fact(box, "下单平台", entry.getPlatform());
        fact(box, "支付渠道", entry.getChannel());
        if (entry.getFunding() == null || !entry.posted()) {
            fact(box, "资金账户", entry.getAccount());
        } else {
            Map<String, Long> accounts = new LinkedHashMap<>();
            Funding.allocate(accounts, entry);
            for (Map.Entry<String, Long> item : accounts.entrySet()) {
                fact(box, item.getKey(), yuan(item.getValue()));
            }
        }
        if (detail.original() != null && detail.discount() > 0) {
            fact(box, "原价", yuan(detail.original()));
            fact(box, "优惠", yuan(detail.discount()));
        }
        if (entry.getForeign() != null) {
            ForeignAmount foreign = entry.getForeign();
            fact(box, "原币金额", foreign.display());
            if (entry.estimated()) {
                fact(box, "参考汇率", foreign.rate().toPlainString() + "  ·  " + foreign.date());
            }
        }
        add(page, box);
    }

    private void fact(LinearLayout box, String key, String value) {
        if (value != null && !value.isEmpty()) {
            if (box.getChildCount() > 0) {
                rule(box);
            }
            pair(box, key, value);
        }
    }

    private void evidence(LinearLayout page, Entry entry) {
        LinearLayout bar = row();
        gap(page, 17);
        fill(bar, text("识别依据", 17, INK, true));
        int count = entry.sources().size();
        if (count > 1) {
            bar.addView(small(count + " 个来源，记 1 笔"));
        }
        add(page, bar);
        gap(page, 10);
        LinearLayout sources = card();
        for (Source source : entry.sources()) {
            String label = switch (source.family()) {
                case RECEIPT -> "支付页或单笔详情";
                case BANK, MESSAGE -> "动账通知";
                case BILL -> "导入账单";
                case ORDER -> "订单信息";
                case WALLET -> "交易提醒";
                case MANUAL -> "手动填写";
            };
            fact(sources, source.label(), label);
        }
        PurchaseDetails info = entry.details();
        fact(sources, "时间依据", entry.timeBasis());
        fact(sources, "分类依据", info.basis());
        fact(sources, "商户依据", info.merchantSource());
        fact(sources, "商品依据", info.productSource());
        fact(sources, "配送依据", info.deliveryBasis());
        add(page, sources);
    }

    /**
     * 只替换备注，通过与编辑页相同的版本检查写入，保留分类和自动核对条件。
     */
    private void note(Entry entry) {
        EditText note = input("例如周末与家人聚餐", Facts.FIELD_LIMIT);
        note.setText(entry.details().note());
        note.setSelection(note.length());
        pad(note, 22, 12);
        AlertDialog dialog = showPrivate(new AlertDialog.Builder(host).setTitle("个人备注").setView(note)
            .setNegativeButton("取消", null).setPositiveButton("保存", null));
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(view -> {
            Entry update = entry.copy();
            update.details().setNote(Facts.tidy(note.getText().toString()));
            view.setEnabled(false);
            host.ledger().edit(entry, update, false, message -> {
                view.setEnabled(true);
                host.message(message);
                if (LedgerApp.SAVED.equals(message)) {
                    dialog.dismiss();
                }
            });
        });
    }
}
