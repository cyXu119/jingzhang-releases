package cn.jingzhang.local;

import android.app.AlertDialog;
import android.widget.CheckBox;
import android.widget.LinearLayout;
import android.widget.ScrollView;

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
        showPrivate(new AlertDialog.Builder(host)
            .setTitle("导出分析数据")
            .setSingleChoiceItems(labels, 0, null)
            .setNegativeButton("取消", null)
            .setPositiveButton("下一步", (dialog, button) -> {
                int i = ((AlertDialog) dialog).getListView().getCheckedItemPosition();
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
        ScrollView scroll = new ScrollView(host);
        LinearLayout content = column();
        pad(content, 22, 12);
        scroll.addView(content);
        String dates = start == null ? "全部记录" : start + " 至 " + end;
        add(content, text(dates + "   ·   " + basic.size() + " 笔", 14, GREEN, true));
        gap(content, 10);
        add(content, small(basic.coverage()));
        gap(content, 10);
        add(content, small("默认导出真实时间、金额、分类及依据、场景、平台、渠道和账户类型。"
            + "统计含所选期间的来源构成、商户消费规律和可观测的监听中断次数、时长。"
            + "同一商户在文件内使用同一代号，方便分析消费频率。账户和自定义分类也使用代号。"
            + "核对项会列出与候选账目的时间差和卡尾是否一致。不导出原始通知、卡号或交易单号。"));
        gap(content, 12);
        rule(content);
        CheckBox summary = selection("附消费商户、商品、来源和自定义分类名称");
        CheckBox notes = selection("另附个人备注");
        add(content, summary);
        add(content, notes);
        rule(content);
        gap(content, 10);
        add(content, small("选填文字会遮盖部分号码，仍可能含姓名、地址或其他私人信息。分享前请检查文件。"));
        gap(content, 12);
        add(content, text("JSON 是明文文件，仅用于分析，不能恢复账本。请选择手机本地目录，静账不会替你发送。", 13, AMBER, true));
        showPrivate(new AlertDialog.Builder(host)
            .setTitle("确认导出范围")
            .setView(scroll)
            .setNegativeButton("取消", null)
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
