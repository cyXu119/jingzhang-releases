package cn.jingzhang.local;

import android.app.AlertDialog;
import android.widget.Button;

import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 对照核实同额记录的时间和来源，只有用户勾选并确认后才合并。
 *
 * @author Codex
 * @date 2026/12/28
 */
final class ReviewDialog extends Ui {
    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("yyyy年M月d日", Locale.CHINA);
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("HH:mm:ss", Locale.CHINA);
    private static final String SELECT = "勾选凭证相符项";

    ReviewDialog(MainActivity host) {
        super(host);
    }

    /**
     * 默认不勾选。列表按账本顺序排列，给用户核对不同来源的原始时间。
     */
    void show(Map<Entry, Entry> pairs) {
        List<Entry> pending = new ArrayList<>(pairs.keySet());
        List<Integer> suggested = new ArrayList<>();
        boolean[] checked = new boolean[pending.size()];
        String[] labels = new String[pending.size()];
        for (int i = 0; i < pending.size(); i++) {
            Entry row = pending.get(i);
            Entry recorded = pairs.get(row);
            String amount = host.masked() ? "••••" : yuan(row.getCents());
            String evidence = "";
            if (Book.supportedByOrder(recorded, row)) {
                evidence = "  ·  订单与付款相符";
            } else if (Book.supportedByCard(recorded, row)) {
                evidence = "  ·  卡信息相符";
            }
            if (!evidence.isEmpty()) {
                suggested.add(i);
            }
            String day = DATE.format(local(row.getTime()));
            String originalDay = DATE.format(local(recorded.getTime()));
            String crossDay = day.equals(originalDay) ? "" : originalDay + " ";
            labels[i] = day + "    " + row.getKind().caption() + " " + amount
                + evidence
                + "\n待核对  " + source(row) + "\n已入账  " + crossDay + source(recorded);
        }
        AlertDialog.Builder builder = new AlertDialog.Builder(host)
            .setTitle("勾选属于同一笔的记录")
            .setMultiChoiceItems(labels, checked, (dialog, index, selected) -> {
                checked[index] = selected;
                if (suggested.size() > 1) {
                    updateLabel((AlertDialog) dialog, suggested, checked);
                }
            })
            .setNegativeButton("取消", null)
            .setPositiveButton("下一步", (dialog, which) -> {
                Map<Entry, Entry> selected = new LinkedHashMap<>();
                for (int i = 0; i < checked.length; i++) {
                    if (checked[i]) {
                        Entry row = pending.get(i);
                        selected.put(row, pairs.get(row));
                    }
                }
                confirm(selected);
            });
        if (suggested.size() > 1) {
            builder.setNeutralButton(SELECT, null);
        }
        AlertDialog dialog = showPrivate(builder);
        if (suggested.size() > 1) {
            Button choose = dialog.getButton(AlertDialog.BUTTON_NEUTRAL);
            choose.setOnClickListener(view -> selectSuggested(dialog, suggested, checked));
        }
    }

    /**
     * 快捷键只调整勾选状态，不提交合并，也不改变手动选择的其他组。
     */
    private void selectSuggested(AlertDialog dialog, List<Integer> suggested, boolean[] checked) {
        boolean add = suggested.stream().anyMatch(index -> !checked[index]);
        for (int index : suggested) {
            checked[index] = add;
            dialog.getListView().setItemChecked(index, add);
        }
        updateLabel(dialog, suggested, checked);
    }

    private void updateLabel(AlertDialog dialog, List<Integer> suggested, boolean[] checked) {
        boolean all = suggested.stream().allMatch(index -> checked[index]);
        dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setText(all ? "取消勾选相符项" : SELECT);
    }

    private String source(Entry entry) {
        String name = host.masked() ? "" : "  " + title(entry);
        return TIME.format(local(entry.getTime())) + "  " + entry.sourceNames() + name;
    }

    private void confirm(Map<Entry, Entry> selected) {
        if (selected.isEmpty()) {
            host.message("没有选择记录，账本未改动");
            return;
        }
        showPrivate(new AlertDialog.Builder(host)
            .setTitle("合并这 " + selected.size() + " 组记录？")
            .setMessage("保留已入账的金额和时间，补充来源和交易信息。选中的待核对记录不再单列，合并后无法自动拆分。")
            .setNegativeButton("取消", null)
            .setPositiveButton("确认合并", (dialog, which) -> host.ledger().confirmPairs(selected, host::message)));
    }
}
