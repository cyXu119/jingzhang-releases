package cn.jingzhang.local;

import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.time.LocalDate;
import java.time.YearMonth;
import java.util.HashSet;
import java.util.Set;
import java.util.function.Consumer;

/**
 * 在账本和统计页直接切换相邻周期，从同一个日历跳转到指定日、周或月。
 *
 * @author Codex
 * @date 2026/12/30
 */
final class PeriodPicker extends Ui {
    /**
     * 每周从周一开始，月末包含相邻月的完整周。
     */
    private static final String[] WEEK = {"一", "二", "三", "四", "五", "六", "日"};
    /**
     * 只记录已入账日期，用小圆点标出有流水的日子。
     */
    private final Set<LocalDate> active = new HashSet<>();
    /**
     * 月份网格中的流水标记。
     */
    private final Set<YearMonth> months = new HashSet<>();
    /**
     * 以打开面板时的日期为准。
     */
    private final LocalDate today = LocalDate.now(ZONE);
    /**
     * 已应用的选择，翻页不会修改账本。
     */
    private final LedgerPeriod selected;
    /**
     * 用户点选后再提交新的时间范围。
     */
    private final Consumer<LedgerPeriod> change;
    /**
     * 翻页复用同一内容区域。
     */
    private final LinearLayout body;
    /**
     * 当前查看的月份。
     */
    private YearMonth cursor;
    /**
     * 面板内可切换粒度，编辑交易时固定选日。
     */
    private LedgerPeriod.Unit unit;
    /**
     * 支持返回上一级页面而不修改查询条件。
     */
    private Sheet dialog;

    PeriodPicker(MainActivity host, LedgerPeriod period, Consumer<LedgerPeriod> change) {
        super(host);
        this.selected = period;
        this.change = change;
        body = column();
        cursor = YearMonth.from(period.anchor());
        unit = period.unit();
    }

    /**
     * 两行分别显示选择粒度和精确范围，跨年日期在窄屏也能读全。
     */
    void controls(LinearLayout page) {
        add(page, tabs(this::applyUnit));
        gap(page, 6);
        LinearLayout dates = row();
        dates.addView(step(-1));
        TextView name = single(selected.label(), 17, INK, true);
        name.setCompoundDrawablePadding(dp(5));
        name.setCompoundDrawablesWithIntrinsicBounds(0, 0, R.drawable.v_down, 0);
        name.setCompoundDrawableTintList(android.content.res.ColorStateList.valueOf(GREEN));
        name.setGravity(Gravity.CENTER);
        name.setMinHeight(dp(46));
        fit(name, 10, 17);
        LinearLayout label = row();
        label.setGravity(Gravity.CENTER);
        label.addView(name);
        fill(dates, tap(label, Color.TRANSPARENT, 16, () -> show(false, false)));
        dates.addView(step(1));
        add(page, dates);
        gap(page, 8);
    }

    private View step(int direction) {
        LedgerPeriod target = selected.move(direction);
        String title = (direction < 0 ? "上一" : "下一") + unit.label;
        View arrow = actionIcon(direction < 0 ? R.drawable.v_prev : R.drawable.v_next,
            title, GREEN, WHITE, 44, () -> change.accept(target));
        if (target == selected) {
            arrow.setEnabled(false);
            arrow.setAlpha(0.35f);
        }
        return arrow;
    }

    /**
     * 暂处于日历翻页时只改变可见月份，选中日期才更新页面。
     */
    void show(boolean onlyDay, boolean allowAll) {
        if (!onlyDay && !host.masked()) {
            for (Entry row : host.ledger().entries()) {
                if (row.posted()) {
                    LocalDate date = local(row.getTime()).toLocalDate();
                    active.add(date);
                    months.add(YearMonth.from(date));
                }
            }
        }
        String title = onlyDay ? "交易日期" : "选择日期";
        dialog = new Sheet.Builder(host).setTitle(title).setView(body).create();
        draw(onlyDay, allowAll);
        dialog.show();
    }

    private LinearLayout tabs(Consumer<LedgerPeriod.Unit> clicked) {
        LinearLayout bar = segments();
        for (LedgerPeriod.Unit choice : LedgerPeriod.Unit.values()) {
            segment(bar, choice.label, unit == choice, () -> clicked.accept(choice));
        }
        return bar;
    }

    private void applyUnit(LedgerPeriod.Unit target) {
        if (unit != target) {
            change.accept(new LedgerPeriod(target, selected.anchor()));
        }
    }

    /**
     * 当前页的月、自然周和单日共用同一翻页位置。
     */
    private void draw(boolean onlyDay, boolean allowAll) {
        body.removeAllViews();
        if (!onlyDay) {
            add(body, tabs(target -> {
                unit = target;
                draw(false, allowAll);
            }));
            gap(body, 12);
        }
        boolean monthly = unit == LedgerPeriod.Unit.MONTH;
        LinearLayout bar = row();
        bar.addView(flip(-1, onlyDay, allowAll));
        String month = monthly ? "" : cursor.getMonthValue() + "月";
        TextView label = text(cursor.getYear() + "年" + month, 17, INK, true);
        label.setGravity(Gravity.CENTER);
        fill(bar, label);
        bar.addView(flip(1, onlyDay, allowAll));
        add(body, bar);
        gap(body, 10);
        if (monthly) {
            months();
        } else {
            days();
        }
        gap(body, 12);
        LinearLayout shortcuts = row();
        if (allowAll) {
            fill(shortcuts, pill("全部日期", SUB, PAPER, () -> finish(null)));
            gap(shortcuts, 10);
        }
        TextView now = pill("回到" + unit.current, GREEN, MINT, () -> finish(new LedgerPeriod(unit, today)));
        now.setMinHeight(dp(48));
        fill(shortcuts, now);
        add(body, shortcuts);
    }

    private View flip(int direction, boolean onlyDay, boolean allowAll) {
        boolean annual = unit == LedgerPeriod.Unit.MONTH;
        YearMonth target = annual ? cursor.plusYears(direction) : cursor.plusMonths(direction);
        String caption = (direction < 0 ? "上一" : "下一") + (annual ? "年" : "月");
        View arrow = actionIcon(direction < 0 ? R.drawable.v_prev : R.drawable.v_next,
            caption, GREEN, PAPER, 44, () -> {
                cursor = target;
                draw(onlyDay, allowAll);
            });
        if (!Facts.validYear(target.getYear())) {
            arrow.setEnabled(false);
            arrow.setAlpha(0.35f);
        }
        return arrow;
    }

    /**
     * 每行一个季度，今天所在月用轮廓，已选择的月份用实色。
     */
    private void months() {
        int monthsPerQuarter = 3;
        int yearLength = java.time.Month.values().length;
        for (int start = 0; start < yearLength; start += monthsPerQuarter) {
            LinearLayout line = row();
            for (int i = 1; i <= monthsPerQuarter; i++) {
                int number = start + i;
                YearMonth month = cursor.withMonth(number);
                boolean chosen = month.equals(YearMonth.from(selected.anchor()));
                if (i > 1) {
                    gap(line, 8);
                }
                View option = cell(number + "月", chosen, month.equals(YearMonth.from(today)),
                    months.contains(month), false, () -> finish(LedgerPeriod.month(month)));
                fill(line, option);
            }
            add(body, line);
            gap(body, 8);
        }
    }

    /**
     * 周模式整行选中，首尾日连同相邻月份一起展示。
     */
    private void days() {
        LinearLayout labels = row();
        for (String day : WEEK) {
            TextView name = text(day, 12, SUB, false);
            name.setGravity(Gravity.CENTER);
            fill(labels, name);
        }
        add(body, labels);
        gap(body, 6);
        LocalDate first = LedgerPeriod.monday(cursor.atDay(1));
        for (LocalDate date = first; !date.isAfter(cursor.atEndOfMonth()); date = date.plusWeeks(1)) {
            week(date);
        }
    }

    private void week(LocalDate first) {
        LinearLayout line = row();
        boolean byWeek = unit == LedgerPeriod.Unit.WEEK;
        boolean highlight = byWeek && first.equals(LedgerPeriod.monday(selected.anchor()));
        if (highlight) {
            line.setBackground(surface(MINT, 16));
        }
        for (int i = 0; i < WEEK.length; i++) {
            LocalDate date = first.plusDays(i);
            boolean edge = highlight && (i == 0 || i == WEEK.length - 1);
            boolean chosen = edge || !byWeek && date.equals(selected.anchor());
            boolean adjacent = !YearMonth.from(date).equals(cursor);
            View day = cell(Integer.toString(date.getDayOfMonth()), chosen, date.equals(today),
                active.contains(date), adjacent, () -> finish(new LedgerPeriod(unit, date)));
            day.setContentDescription(date + (byWeek ? " 所在周" : ""));
            if (!Facts.validYear(date.getYear())) {
                day.setVisibility(View.INVISIBLE);
            }
            fill(line, day);
        }
        add(body, line);
        gap(body, 3);
    }

    /**
     * 统一圆角与数字基线。小圆点不携带任何金额信息。
     */
    private View cell(String value, boolean chosen, boolean current, boolean marked, boolean adjacent, Runnable click) {
        boolean month = unit == LedgerPeriod.Unit.MONTH;
        LinearLayout item = column();
        item.setGravity(Gravity.CENTER);
        item.setMinimumHeight(dp(month ? 54 : 46));
        int background = month ? PAPER : Color.TRANSPARENT;
        tap(item, chosen ? GREEN : background, 15, click);
        if (current && !chosen) {
            GradientDrawable outline = surface(Color.TRANSPARENT, 15);
            outline.setStroke(dp(1), GREEN);
            item.setForeground(outline);
        }
        int normal = adjacent ? MUTED : INK;
        int color = chosen ? WHITE : current ? GREEN : normal;
        gap(item, 6);
        item.addView(text(value, month ? 16 : 14, color, chosen || current), WRAP, WRAP);
        gap(item, 3);
        View dot = new View(host);
        if (marked) {
            dot.setBackground(surface(chosen ? WHITE : GREEN, 3));
        }
        item.addView(dot, dp(4), dp(4));
        item.setSelected(chosen);
        return item;
    }

    private void finish(LedgerPeriod period) {
        dialog.dismiss();
        change.accept(period);
    }
}
