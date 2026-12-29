package cn.jingzhang.local;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.format.DateTimeFormatter;
import java.time.temporal.TemporalAdjusters;
import java.util.List;
import java.util.Locale;

/**
 * 账本、统计、搜索下钻共享的自然日、自然周和自然月。日期一律使用账本时区。
 *
 * @author Codex
 * @date 2026/12/30
 */
final class LedgerPeriod {
    /**
     * 切换粒度时保留锚点日期，周一至周日可以跨月、跨年。
     */
    enum Unit {
        /**
         * 当天零点至下一天零点前。
         */
        DAY("日", "今天"),
        /**
         * 周一开始的自然周。
         */
        WEEK("周", "本周"),
        /**
         * 所选月份的第一天至最后一天。
         */
        MONTH("月", "本月");

        /**
         * 分段栏中的短标签。
         */
        final String label;
        /**
         * 回到当前周期的快捷入口。
         */
        final String current;

        Unit(String label, String current) {
            this.label = label;
            this.current = current;
        }
    }

    /**
     * 日视图同时提示星期，便于核对工作日和周末。
     */
    private static final DateTimeFormatter DAY_LABEL = DateTimeFormatter.ofPattern("M月d日 EEE", Locale.CHINA);
    /**
     * 跨年自然周的两端都显示年份。
     */
    private static final DateTimeFormatter FULL = DateTimeFormatter.ofPattern("yyyy.MM.dd", Locale.CHINA);
    /**
     * 查询的粒度。
     */
    private final Unit unit;
    /**
     * 用户点选的日期。
     */
    private final LocalDate anchor;
    /**
     * 期间起始日。
     */
    private final LocalDate first;
    /**
     * 期间结束日，包含当天。
     */
    private final LocalDate last;

    LedgerPeriod(Unit unit, LocalDate anchor) {
        this.unit = unit;
        this.anchor = anchor;
        first = switch (unit) {
            case DAY -> anchor;
            case WEEK -> monday(anchor);
            case MONTH -> anchor.withDayOfMonth(1);
        };
        last = switch (unit) {
            case DAY -> anchor;
            case WEEK -> first.plusDays(6);
            case MONTH -> YearMonth.from(anchor).atEndOfMonth();
        };
    }

    /**
     * 当前月份默认落到今天，其他月份落到月初。
     */
    static LedgerPeriod month(YearMonth month) {
        LocalDate today = LocalDate.now(Ui.ZONE);
        return new LedgerPeriod(Unit.MONTH, month.equals(YearMonth.from(today)) ? today : month.atDay(1));
    }

    static LocalDate monday(LocalDate date) {
        return date.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
    }

    Unit unit() {
        return unit;
    }

    LocalDate anchor() {
        return anchor;
    }

    LocalDate first() {
        return first;
    }

    LocalDate last() {
        return last;
    }

    boolean contains(LocalDate date) {
        return !date.isBefore(first) && !date.isAfter(last);
    }

    /**
     * 跨越年份边界时，只要整周仍有可记账的日子就允许查看。
     */
    LedgerPeriod move(int step) {
        LocalDate next = shift(anchor, step);
        if (Facts.validYear(next.getYear())) {
            return new LedgerPeriod(unit, next);
        }
        if (unit == Unit.WEEK) {
            LocalDate edge = step < 0 ? first.minusDays(1) : last.plusDays(1);
            if (Facts.validYear(edge.getYear())) {
                return new LedgerPeriod(unit, edge);
            }
        }
        return this;
    }

    private LocalDate shift(LocalDate date, int step) {
        return switch (unit) {
            case DAY -> date.plusDays(step);
            case WEEK -> date.plusWeeks(step);
            case MONTH -> date.plusMonths(step);
        };
    }

    /**
     * 过去期间比较完整周期，当前期间只比较已过去的天数。
     */
    LedgerStats comparison(List<Entry> entries, LocalDate through) {
        LocalDate previous = shift(first, -1);
        LocalDate end = last.equals(through) ? first.minusDays(1) : shift(through, -1);
        return new LedgerStats(entries, previous, end);
    }

    /**
     * 同一自然年内的日期省略重复年份。
     */
    String label() {
        if (unit == Unit.MONTH) {
            return anchor.getYear() + "年" + anchor.getMonthValue() + "月";
        }
        String prefix = first.getYear() == LocalDate.now(Ui.ZONE).getYear() ? "" : first.getYear() + "年";
        if (unit == Unit.DAY) {
            return prefix + DAY_LABEL.format(first);
        }
        if (first.getYear() != last.getYear()) {
            return FULL.format(first) + " – " + FULL.format(last);
        }
        return prefix + first.getMonthValue() + "月" + first.getDayOfMonth()
            + "日 – " + last.getMonthValue() + "月" + last.getDayOfMonth() + "日";
    }
}
