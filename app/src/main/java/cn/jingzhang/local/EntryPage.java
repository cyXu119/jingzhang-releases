package cn.jingzhang.local;

import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.StringJoiner;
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
                debit(page, entry);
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

    /**
     * 任一明细都能查看整笔合付及分项金额，分开时一并校验所有明细。
     */
    private void debit(LinearLayout page, Entry entry) {
        if (entry.getDebitId().isEmpty()) {
            return;
        }
        List<Entry> items = new ArrayList<>();
        StringJoiner amounts = new StringJoiner(" + ");
        for (Entry other : host.ledger().entries()) {
            if (entry.getDebitId().equals(other.getDebitId())) {
                items.add(other);
                amounts.add(yuan(other.getCents()));
            }
        }
        if (items.size() < CombinedDebit.MIN_ITEMS) {
            return;
        }
        String total = yuan(items.stream().mapToLong(Entry::getCents).sum());
        String count = items.size() + " 笔明细";
        String hint = items.size() == CombinedDebit.MIN_ITEMS ? amounts.toString() : count;
        gap(page, 12);
        LinearLayout box = card();
        add(box, option(R.drawable.v_layers, "银行合并扣款 " + total, hint + "，总额未重复计入",
            () -> showPrivate(new Sheet.Builder(host)
                .setTitle("将银行扣款单独入账？")
                .setMessage(amounts + "\n\n仅当银行另扣了一笔时分开。保留 " + count + "，支出将增加 " + total + "。")
                .setNegativeButton("取消", null)
                .setPositiveButton("分开记账", (dialog, which) -> host.ledger().separateDebit(items, host::message)))));
        add(page, box);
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
        } else if (entry.investment()) {
            pair(box, "分类", Categories.label(entry));
            fact(box, "统计方式", "计入本金，不计消费");
        }
        fact(box, entry.investment() ? "基金名称" : "商品或服务", detail.product());
        if (!entry.investment()) {
            fact(box, "交易场景", detail.scene());
        }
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
        gap(page, 14);
        int count = entry.sources().size();
        String title = "识别依据" + (count > 1 ? "  ·  " + count + " 个来源" : "");
        LinearLayout panel = card();
        LinearLayout sources = column();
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
        String basis = entry.investment() ? Categories.investmentBasis(entry) : info.basis();
        fact(sources, "分类依据", basis);
        boolean classified = entry.investment() || entry.getKind() == Entry.Kind.EXPENSE;
        if (classified && !basis.isEmpty()) {
            fact(sources, "用途判断", Categories.confidence(entry));
        }
        fact(sources, "商户依据", info.merchantSource());
        fact(sources, "商品依据", info.productSource());
        fact(sources, "配送依据", info.deliveryBasis());
        disclosure(panel, title, sources);
        add(page, panel);
    }

    /**
     * 只替换备注，通过与编辑页相同的版本检查写入，保留分类和自动核对条件。
     */
    private void note(Entry entry) {
        EditText note = input("例如周末与家人聚餐", Facts.FIELD_LIMIT);
        note.setText(entry.details().note());
        note.setSelection(note.length());
        pad(note, 22, 12);
        Sheet dialog = showPrivate(new Sheet.Builder(host).setTitle("个人备注").setView(note)
            .setPositiveButton("保存", null));
        dialog.primaryAction().setOnClickListener(view -> {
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
