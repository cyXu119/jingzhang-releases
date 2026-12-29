package cn.jingzhang.local;

import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ArrayAdapter;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;

import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * 一组只显示一次金额，按待核对、已入账两行对齐时间和来源。确认前不写入账本。
 *
 * @author Codex
 * @date 2026/12/28
 */
final class ReviewDialog extends Ui {
    /**
     * 不同年份的记录也能明确区分。
     */
    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("yyyy.M.d", Locale.CHINA);
    /**
     * 仅对本次打开的候选生效，进入时不预选。
     */
    private final Map<Entry, Entry> selected = new LinkedHashMap<>();
    /**
     * 同时具有订单或卡片证据的候选。
     */
    private final Set<Entry> suggested = new LinkedHashSet<>();
    /**
     * 只修改勾选状态的快捷按钮。
     */
    private final TextView choose;
    /**
     * 预览时保留选择，便于返回修改。
     */
    private Sheet panel;

    ReviewDialog(MainActivity host) {
        super(host);
        choose = text("", 13, GREEN, true);
        choose.setGravity(Gravity.CENTER);
        choose.setBackground(surface(MINT, 16));
        choose.setMinHeight(dp(46));
    }

    void show(Map<Entry, Entry> pairs) {
        List<Entry> pending = new ArrayList<>(pairs.keySet());
        for (Entry row : pending) {
            Entry original = pairs.get(row);
            if (Book.supportedByOrder(original, row) || Book.supportedByCard(original, row)) {
                suggested.add(row);
            }
        }
        ListView list = new ListView(host);
        list.setDivider(new ColorDrawable(WHITE));
        list.setDividerHeight(dp(12));
        list.setSelector(new ColorDrawable(Color.TRANSPARENT));
        ArrayAdapter<Entry> entries = new ArrayAdapter<>(host, android.R.layout.simple_list_item_1, pending) {
            @Override
            public View getView(int position, View recycled, ViewGroup parent) {
                Entry item = pending.get(position);
                return pairCard(item, pairs.get(item));
            }
        };
        if (suggested.size() > 1) {
            choose.setOnClickListener(view -> {
                boolean all = selected.keySet().containsAll(suggested);
                for (Entry item : suggested) {
                    select(item, pairs.get(item), !all);
                }
                entries.notifyDataSetChanged();
            });
            list.addHeaderView(choose, null, false);
        }
        list.setAdapter(entries);
        list.setOnItemClickListener((parent, view, index, id) -> {
            Entry item = (Entry) parent.getItemAtPosition(index);
            if (item != null) {
                select(item, pairs.get(item), !selected.containsKey(item));
                entries.notifyDataSetChanged();
            }
        });
        panel = new Sheet.Builder(host).setTitle("勾选重复记录").setList(list)
            .setPositiveButton("下一步", null).create();
        panel.show();
        panel.primaryAction().setOnClickListener(view -> confirm());
        update();
    }

    private void select(Entry row, Entry recorded, boolean checked) {
        if (checked) {
            selected.put(row, recorded);
        } else {
            selected.remove(row);
        }
        update();
    }

    private void update() {
        panel.selectedAction("下一步", selected.size(), "组");
        boolean all = selected.keySet().containsAll(suggested);
        choose.setText(all ? "取消勾选凭证相符项" : "勾选 " + suggested.size() + " 组凭证相符项");
    }

    private View pairCard(Entry row, Entry original) {
        LinearLayout box = column();
        boolean active = selected.containsKey(row);
        box.setBackground(surface(active ? MINT : PAPER, 18));
        pad(box, 13, 12);
        LinearLayout header = row();
        header.addView(selectionMark(active), dp(32), dp(32));
        gap(header, 4);
        TextView day = single(DATE.format(local(row.getTime())), 14, INK, true);
        fit(day, 10, 14);
        fill(header, day);
        gap(header, 4);
        String label = row.getKind() == Entry.Kind.REFUND ? "退款 " : "";
        TextView amount = single(label + shown(row.getCents()), 18, INK, true);
        amount.setMaxWidth(dp(host.getResources().getConfiguration().screenWidthDp * 0.38f));
        fit(amount, 10, 18);
        header.addView(amount);
        add(box, header);
        proofRow(box, row, true, false);
        boolean nextDay = !local(row.getTime()).toLocalDate().equals(local(original.getTime()).toLocalDate());
        proofRow(box, original, false, nextDay);
        if (suggested.contains(row)) {
            gap(box, 6);
            String proof = Book.supportedByOrder(original, row) ? "订单与付款相符" : "卡信息相符";
            add(box, text(proof, 12, SUCCESS, true));
        }
        box.setSelected(active);
        return box;
    }

    /**
     * 最终确认仍交由账本逐组验证，任何候选变化时整批不提交。
     */
    private void confirm() {
        if (selected.isEmpty()) {
            return;
        }
        Map<Entry, Entry> snapshot = new LinkedHashMap<>(selected);
        LinearLayout content = column();
        add(content, option(R.drawable.v_double_check, "保留已入账的金额和时间", "只补充来源和交易信息", null));
        rule(content);
        add(content, option(R.drawable.v_layers, "合并后无法自动拆分", "选中的待核对记录将不再单列", null));
        new Sheet.Builder(host).setTitle("合并这 " + snapshot.size() + " 组记录？").setView(content)
            .setNegativeButton("返回修改", null)
            .setPositiveButton("确认合并", (dialog, which) -> {
                panel.dismiss();
                host.ledger().confirmPairs(snapshot, host::message);
            }).show();
    }
}
