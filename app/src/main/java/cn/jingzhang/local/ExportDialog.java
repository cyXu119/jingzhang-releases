package cn.jingzhang.local;

import android.widget.CheckBox;
import android.widget.LinearLayout;

import java.time.LocalDate;
import java.time.YearMonth;
import java.util.List;

/**
 * 仅在用户主动操作时选择范围和可分享字段。每次打开都重新关闭两项文本授权。
 *
 * @author Codex
 * @date 2026/12/28
 */
final class ExportDialog extends Ui {
    private static final int WEEK = 7;
    private static final int RECENT = 30;

    ExportDialog(MainActivity host) {
        super(host);
    }

    /**
     * 日期与月报一致，按中国标准时间计算。
     */
    void choose() {
        if (!host.ledger().ready()) {
            host.message("账本暂不可用");
            return;
        }
        LocalDate today = LocalDate.now(ZONE);
        YearMonth current = YearMonth.from(today);
        YearMonth last = current.minusMonths(1);
        String[] labels = {"最近 7 天（含今天）", "最近 30 天（含今天）", "本月", "上个月", "全部记录"};
        LocalDate[] starts = {today.minusDays(WEEK - 1L), today.minusDays(RECENT - 1L), current.atDay(1),
            last.atDay(1), null};
        LocalDate[] ends = {today, today, current.atEndOfMonth(), last.atEndOfMonth(), null};
        showPrivate(new Sheet.Builder(host)
            .setTitle("导出分析数据")
            .setSingleChoiceItems(labels, 0)

            .setPositiveButton("下一步", (dialog, button) -> {
                int i = ((Sheet) dialog).selection();
                if (i >= 0 && i < labels.length) {
                    options(starts[i], ends[i]);
                }
            }));
    }

    /**
     * 在用户确认前说明明文、真实金额、时间和可能包含隐私的字段。
     */
    private void options(LocalDate start, LocalDate end) {
        List<Entry> snapshot = host.ledger().entries();
        ListenerHistory.Report gaps = host.ledger().options().gaps(start, end);
        AnalysisExport basic = new AnalysisExport(snapshot, start, end, false, false, gaps);
        if (basic.size() == 0) {
            host.message("这段时间没有可导出的记录");
            return;
        }
        LinearLayout content = column();
        String dates = start == null ? "全部记录" : start + " 至 " + end;
        add(content, text(dates, 14, INK, true));
        gap(content, 6);
        add(content, text(basic.size() + " 笔", 23, GREEN, true));
        gap(content, 12);
        LinearLayout warning = column();
        warning.setBackground(surface(SAND, 15));
        pad(warning, 13, 12);
        add(warning, text("明文 JSON，含真实金额和时间", 14, AMBER, true));
        gap(warning, 5);
        add(warning, small("仅供分析，不能恢复账本。请保存到本机，分享前检查内容。"));
        add(content, warning);
        gap(content, 8);
        LinearLayout fields = column();
        add(fields, small(basic.coverage()));
        gap(fields, 8);
        add(fields, small("包含分类和依据、场景、平台、渠道、账户类型及来源统计。商户、账户和自定义分类默认使用代号。"));
        gap(fields, 8);
        add(fields, small("统计商户消费规律和已知的监听中断。核对项含候选账目的时间差和卡尾匹配结果，不含原始通知、卡号或交易单号。"));
        disclosure(content, "默认导出哪些信息？", fields);
        rule(content);
        gap(content, 6);
        CheckBox summary = selection("附商户、商品、来源和自定义分类名称");
        CheckBox notes = selection("附个人备注");
        add(content, summary);
        add(content, notes);
        add(content, small("选填文字仍可能含姓名和地址，仅本次导出有效。"));
        showPrivate(new Sheet.Builder(host)
            .setTitle("确认导出范围")
            .setView(content)

            .setPositiveButton("选择保存位置", (dialog, button) -> {
                boolean detailed = summary.isChecked() || notes.isChecked();
                AnalysisExport file = detailed
                    ? new AnalysisExport(snapshot, start, end, summary.isChecked(), notes.isChecked(), gaps) : basic;
                host.createExport(file);
            }));
    }

    /**
     * 可选文本授权仅用于当前一次导出。
     */
    private CheckBox selection(String label) {
        CheckBox control = new CheckBox(host);
        control.setText(label);
        control.setTextColor(INK);
        control.setTextSize(14);
        control.setMinHeight(dp(48));
        control.setChecked(false);
        return control;
    }
}
