package cn.jingzhang.local;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 统计已提交的账目。按消费日汇总付款，按到账日冲减退款，未折算和待处理项不进入金额。
 *
 * @author Codex
 * @date 2026/12/29
 */
final class LedgerStats {
    /**
     * 外卖和咖啡按账本已有的细分类统计，不能把平台名直接当成消费用途。
     */
    static final String DELIVERY = "餐饮/外卖";

    /**
     * 咖啡和茶饮在账本里共用一个细分类。
     */
    static final String COFFEE = "餐饮/咖啡茶饮";

    /**
     * 对比月份的第一天。
     */
    private final LocalDate start;

    /**
     * 对比截止日包含当天。
     */
    private final LocalDate end;

    /**
     * 按时间倒序，保留明细用于点击核对。
     */
    private final List<Entry> rows = new ArrayList<>();

    /**
     * 各支出分类和细分类，同一笔金额仅在各自维度累计一次。
     */
    private final Map<String, Long> totals = new LinkedHashMap<>();

    /**
     * 按日统计净支出，含没有交易的日期。
     */
    private final long[] days;

    /**
     * 当期支出，单位分。
     */
    private long expense;

    /**
     * 退款，单位分。
     */
    private long refunds;

    /**
     * 当期收入，单位分。
     */
    private long income;

    /**
     * 单独展示的定投本金，单位分。
     */
    private long invested;

    /**
     * 支出笔数。
     */
    private int purchases;

    /**
     * 待分类支出。
     */
    private int unclassified;

    /**
     * 已入账金额中是否有外币估算。
     */
    private boolean estimated;

    /**
     * 当日或按月的区间，包括起止边界。
     */
    LedgerStats(List<Entry> all, LocalDate first, LocalDate last) {
        start = first;
        end = last;
        days = new long[(int) (last.toEpochDay() - first.toEpochDay()) + 1];
        long from = first.atStartOfDay(Ui.ZONE).toInstant().toEpochMilli();
        long until = last.plusDays(1).atStartOfDay(Ui.ZONE).toInstant().toEpochMilli();
        for (Entry entry : all) {
            boolean within = entry.getTime() >= from && entry.getTime() < until;
            if (entry.posted() && within) {
                add(entry);
            }
        }
    }

    static LedgerStats month(List<Entry> all, YearMonth period) {
        return new LedgerStats(all, period.atDay(1), period.atEndOfMonth());
    }

    static LedgerStats through(List<Entry> all, LocalDate date) {
        return new LedgerStats(all, date.withDayOfMonth(1), date);
    }

    /**
     * 已结束的月份比较完整自然月，本月比较上月同日，遇到短月时截到月末。
     */
    LedgerStats previous(List<Entry> all, LocalDate today) {
        YearMonth before = YearMonth.from(start).minusMonths(1);
        if (YearMonth.from(today).equals(YearMonth.from(start))) {
            return through(all, today.minusMonths(1));
        }
        return month(all, before);
    }

    private void add(Entry entry) {
        rows.add(entry);
        long paid = entry.getCents();
        int day = (int) (Ui.local(entry.getTime()).toLocalDate().toEpochDay() - start.toEpochDay());
        days[day] += entry.expense();
        estimated |= entry.estimated() && entry.getKind() != Entry.Kind.TRANSFER;
        switch (entry.getKind()) {
            case EXPENSE -> {
                purchases++;
                expense += paid;
                if (entry.needsCategory()) {
                    unclassified++;
                }
                totals.merge(group(entry), paid, Long::sum);
            }
            case REFUND -> refunds += paid;
            case INCOME -> income += paid;
            case TRANSFER -> {
                if (entry.investment()) {
                    invested += paid;
                }
            }
            default -> throw new IllegalStateException("未知交易类型");
        }
    }

    static String group(Entry row) {
        return row.needsCategory() ? Categories.UNASSIGNED : row.getCategory();
    }

    /**
     * 只输出有消费凭证的分类，先列占比最高的类别。
     */
    List<Map.Entry<String, Long>> distribution(boolean accounts) {
        Map<String, Long> values = totals;
        if (accounts) {
            values = new LinkedHashMap<>();
            for (Entry row : rows) {
                if (row.getKind() == Entry.Kind.EXPENSE) {
                    Funding.allocate(values, row);
                }
            }
        }
        List<Map.Entry<String, Long>> sorted = new ArrayList<>(values.entrySet());
        sorted.sort(Map.Entry.comparingByValue(Comparator.reverseOrder()));
        return sorted;
    }

    /**
     * 分类观察只看已入账的支出原额，退款单独在净支出中体现。
     */
    List<Entry> expenses(String category) {
        List<Entry> result = new ArrayList<>();
        for (Entry row : rows) {
            if (row.getKind() != Entry.Kind.EXPENSE) {
                continue;
            }
            if (matches(row, category)) {
                result.add(row);
            }
        }
        return result;
    }

    /**
     * 统计和明细共用相同的分类规则。
     */
    static boolean matches(Entry row, String category) {
        if (category.isEmpty()) {
            return true;
        }
        return group(row).equals(category) || Categories.path(row).equals(category);
    }

    /**
     * 明确区分一笔消费和一笔退款，避免按绝对值累计。
     */
    static long paid(List<Entry> items) {
        long sum = 0;
        for (Entry row : items) {
            if (row.posted() && row.getKind() == Entry.Kind.EXPENSE) {
                sum += row.getCents();
            }
        }
        return sum;
    }

    static long average(long total, int count) {
        if (count == 0) {
            return 0;
        }
        return BigDecimal.valueOf(total).divide(BigDecimal.valueOf(count), 0, RoundingMode.HALF_UP).longValueExact();
    }

    /**
     * 金额在界面按分展示，比值只在最后一步取整。
     */
    static String percent(long part, long base) {
        if (base <= 0) {
            return "—";
        }
        return BigDecimal.valueOf(part).movePointRight(2).divide(BigDecimal.valueOf(base), 1, RoundingMode.HALF_UP)
            .stripTrailingZeros().toPlainString() + "%";
    }

    String period() {
        String month = end.getMonthValue() + " 月 ";
        if (start.equals(end)) {
            return month + end.getDayOfMonth() + " 日";
        }
        return month + start.getDayOfMonth() + "–" + end.getDayOfMonth() + " 日";
    }

    /**
     * 按日或按周累加，最后一个点始终等于当期净支出。
     */
    long[] trend(boolean weekly) {
        int span = weekly ? 7 : 1;
        long[] series = new long[(days.length + span - 1) / span + 1];
        long sum = 0;
        for (int i = 0; i < days.length; i++) {
            sum += days[i];
            series[i / span + 1] = sum;
        }
        return series;
    }

    List<Entry> rows() {
        return rows;
    }

    long expense() {
        return expense;
    }

    long income() {
        return income;
    }

    long refunds() {
        return refunds;
    }

    long net() {
        return expense - refunds;
    }

    long invested() {
        return invested;
    }

    int purchases() {
        return purchases;
    }

    int unclassified() {
        return unclassified;
    }

    int length() {
        return days.length;
    }

    boolean estimated() {
        return estimated;
    }

    boolean hasActivity() {
        return expense > 0 || refunds > 0;
    }
}
