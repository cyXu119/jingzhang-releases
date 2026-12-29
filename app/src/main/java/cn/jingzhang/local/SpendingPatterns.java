package cn.jingzhang.local;

import java.time.LocalDate;
import java.time.YearMonth;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 按具体商户查找多日消费和近三次同额付款规律。结果仅供查看，不写入账本或产生提醒。
 *
 * @author Codex
 * @date 2026/12/29
 */
final class SpendingPatterns {
    private static final int MIN_DAYS = 3;
    private static final int WEEK = 7;
    private static final int WEEK_TOLERANCE = 1;
    private static final int MONTH_TOLERANCE = 3;
    static final String MONTHLY = "monthly";
    static final String WEEKLY = "weekly";

    /**
     * 所选期间内真正发生的付款，按商户聚合。
     */
    private final List<Group> recurring = new ArrayList<>();
    /**
     * 只在本机按月计算的历史规律变化。
     */
    private final List<Group> absent = new ArrayList<>();

    /**
     * 只用已选范围的数据提取可导出的事实，不跨范围查询。
     */
    static SpendingPatterns within(List<Entry> selected) {
        return new SpendingPatterns(selected, null, null);
    }

    /**
     * 本机月报最多参看之前三个月，不使用所选月份之后的数据。
     */
    static SpendingPatterns month(List<Entry> ledger, YearMonth month, LocalDate today) {
        LocalDate end = month.atEndOfMonth();
        return new SpendingPatterns(ledger, month.atDay(1), end.isAfter(today) ? today : end);
    }

    private SpendingPatterns(List<Entry> ledger, LocalDate start, LocalDate end) {
        if (start != null && start.isAfter(end)) {
            return;
        }
        long first = start == null ? Long.MIN_VALUE : midnight(start);
        long lower = start == null ? first : midnight(start.minusMonths(MIN_DAYS));
        long until = end == null ? Long.MAX_VALUE : midnight(end.plusDays(1));
        Map<String, Group> shops = new LinkedHashMap<>();
        Set<String> blocked = new HashSet<>();
        List<Entry> unclear = new ArrayList<>();
        for (Entry row : ledger) {
            boolean within = row.getTime() >= lower && row.getTime() < until;
            if (!within || row.getIgnored()) {
                continue;
            }
            if (row.getKind() == Entry.Kind.REFUND && !row.getRelated().isEmpty()) {
                blocked.add(row.getRelated());
            }
            if (row.getKind() != Entry.Kind.EXPENSE) {
                continue;
            }
            String key = merchantKey(row);
            if (!row.posted() || key.isEmpty()) {
                unclear.add(row);
                continue;
            }
            shops.computeIfAbsent(key, Group::new).add(row, first);
        }
        for (Group group : shops.values()) {
            group.finish(blocked);
            if (group.repeated()) {
                recurring.add(group);
            }
            if (end != null && group.interrupted(start, end, unclear)) {
                absent.add(group);
            }
        }
        recurring.sort(Comparator.comparingLong(Group::amount).reversed());
        absent.sort(Comparator.comparingLong(Group::latestTime).reversed());
    }

    static String merchantKey(Entry row) {
        if (row.getMerchant().equals(row.getPlatform()) || Facts.GIFT.equals(row.getCategory())) {
            return "";
        }
        return Categories.merchantKey(row.getMerchant());
    }

    private static long midnight(LocalDate day) {
        return day.atStartOfDay(Ui.ZONE).toInstant().toEpochMilli();
    }

    List<Group> recurring() {
        return Collections.unmodifiableList(recurring);
    }

    List<Group> absent() {
        return Collections.unmodifiableList(absent);
    }

    /**
     * 商户内的本期付款和最近三次可比扣款，不把同商户当作同一件商品。
     *
     * @author Codex
     * @date 2026/12/29
     */
    static final class Group {
        /**
         * 与分析导出的商户代号使用相同的分组键。
         */
        private final String key;
        /**
         * 包含有限历史，仅供判断周期使用。
         */
        private final List<Entry> history = new ArrayList<>();
        /**
         * 所选期间的付款。
         */
        private final List<Entry> selected = new ArrayList<>();
        /**
         * 按上海时区去重的付款日。
         */
        private final Set<LocalDate> days = new HashSet<>();
        /**
         * 仅当期付款原额。
         */
        private long amount;
        /**
         * 周或月的等额规律，无证据为空。
         */
        private String cadence = "";

        private Group(String key) {
            this.key = key;
        }

        private void add(Entry row, long first) {
            history.add(row);
            if (row.getTime() >= first) {
                selected.add(row);
                days.add(day(row));
                amount = Math.addExact(amount, row.getCents());
            }
        }

        private void finish(Set<String> blocked) {
            if (history.size() < MIN_DAYS) {
                return;
            }
            Comparator<Entry> newest = Comparator.comparingLong((Entry item) -> item.getTime()).reversed();
            history.sort(newest);
            selected.sort(newest);
            Entry latest = history.get(0);
            for (Entry row : history.subList(0, MIN_DAYS)) {
                boolean reversed = blocked.contains(row.getId()) || row.getForeign() != null;
                if (reversed || !comparable(latest, row)) {
                    return;
                }
            }
            LocalDate a = day(latest);
            LocalDate b = day(history.get(1));
            LocalDate c = day(history.get(2));
            if (monthly(a, b) && monthly(b, c)) {
                cadence = MONTHLY;
            } else if (weekly(a, b) && weekly(b, c)) {
                cadence = WEEKLY;
            }
        }

        private static boolean comparable(Entry latest, Entry row) {
            if (!latest.getCents().equals(row.getCents()) || row.from(Source.Family.MANUAL)) {
                return false;
            }
            if (Book.conflictingPayment(latest, row) || Book.differentPlatforms(latest, row)) {
                return false;
            }
            boolean channel = !latest.getChannel().isEmpty() && latest.getChannel().equals(row.getChannel());
            boolean account = !latest.getAccount().isEmpty() && latest.getAccount().equals(row.getAccount());
            return channel || account;
        }

        private static LocalDate day(Entry row) {
            return Ui.local(row.getTime()).toLocalDate();
        }

        private static boolean monthly(LocalDate later, LocalDate before) {
            boolean consecutive = YearMonth.from(before).plusMonths(1).equals(YearMonth.from(later));
            return consecutive && Math.abs(later.getDayOfMonth() - before.getDayOfMonth()) <= MONTH_TOLERANCE;
        }

        private static boolean weekly(LocalDate later, LocalDate before) {
            return Math.abs(ChronoUnit.DAYS.between(before, later) - WEEK) <= WEEK_TOLERANCE;
        }

        private boolean repeated() {
            return days.size() >= MIN_DAYS || !selected.isEmpty() && !cadence.isEmpty();
        }

        /**
         * 历史三个月规律明确且本期已过通常日期才提示。有疑似对应的提醒时保持沉默。
         */
        private boolean interrupted(LocalDate start, LocalDate end, List<Entry> unclear) {
            if (!selected.isEmpty() || !MONTHLY.equals(cadence)) {
                return false;
            }
            Entry latest = history.get(0);
            if (!YearMonth.from(day(latest)).equals(YearMonth.from(start).minusMonths(1))) {
                return false;
            }
            int usual = 0;
            for (Entry row : history.subList(0, MIN_DAYS)) {
                usual = Math.max(usual, day(row).getDayOfMonth());
            }
            if (end.getDayOfMonth() <= usual + MONTH_TOLERANCE) {
                return false;
            }
            for (Entry possible : unclear) {
                if (day(possible).isBefore(start)) {
                    continue;
                }
                boolean sameAmount = latest.getCents().equals(possible.getCents());
                boolean uncertain = possible.getCents() == null || sameAmount;
                if (uncertain && !Book.conflictingPayment(latest, possible)) {
                    return false;
                }
            }
            return true;
        }

        private long latestTime() {
            return history.get(0).getTime();
        }

        String key() {
            return key;
        }

        String merchant() {
            return history.get(0).getMerchant();
        }

        int days() {
            return days.size();
        }

        long amount() {
            return amount;
        }

        String cadence() {
            return cadence;
        }

        List<Entry> rows() {
            return Collections.unmodifiableList(selected);
        }

        List<Entry> recent() {
            return Collections.unmodifiableList(history.subList(0, MIN_DAYS));
        }
    }
}
