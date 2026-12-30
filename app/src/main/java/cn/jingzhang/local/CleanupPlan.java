package cn.jingzhang.local;

import java.time.LocalDate;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 本月账本的整理预览。先排除重叠候选和关联退款，由用户确认后才会影响历史账目。
 *
 * @author Codex
 * @date 2026/12/28
 */
final class CleanupPlan {
    private static final long PAGE_WINDOW = 240_000L;
    private static final int REPEAT_DAYS = 3;

    enum Action {
        /**
         * 一笔银行扣款与两条支付宝交易重复计入了支出。
         */
        COMBINED_DEBIT,
        /**
         * 两笔都已计入支出。
         */
        DUPLICATE,
        /**
         * 多日同一小时的同额扣款，只有用户确认后才按基金定投处理。
         */
        INVESTMENT,
        /**
         * 下单平台、云闪付和发卡行的三张凭证。
         */
        ORDER,
        /**
         * 已入账和待核对的两张凭证。
         */
        RECEIPT,
        /**
         * 仅为缺少用途的旧消费补充分类。
         */
        CATEGORY
    }

    static final class Group {
        /**
         * 整理方式。
         */
        final Action action;
        /**
         * 合并扣款组第一条是总额，其后为保留的两笔明细。定投组各自保留。
         */
        final List<Entry> rows;
        /**
         * 这组对净消费的调减额，单位为分。
         */
        final long reduction;

        /**
         * 分类建议的预览副本，合并和定投组没有此项。
         */
        final Entry suggestion;

        private Group(Action action, List<Entry> rows) {
            this(action, rows, null);
        }

        private Group(Action action, List<Entry> rows, Entry suggestion) {
            this.suggestion = suggestion;
            this.action = action;
            this.rows = Collections.unmodifiableList(new ArrayList<>(rows));
            if (action == Action.INVESTMENT) {
                reduction = rows.stream().mapToLong(Entry::expense).sum();
            } else {
                boolean duplicate = action == Action.DUPLICATE || action == Action.COMBINED_DEBIT;
                reduction = duplicate ? rows.get(0).getCents() : 0L;
            }
        }
    }

    /**
     * 预览时的账本版本。
     */
    final long version;
    /**
     * 仅用于对照整理前后的本月金额。
     */
    final long net;
    /**
     * 有效的上一批撤销记录所在月份。
     */
    final YearMonth undoMonth;
    /**
     * 只展示本月命中的组。
     */
    private final List<Group> groups = new ArrayList<>();
    /**
     * 同一条凭证不会进入两个组。
     */
    private final Set<String> used = new HashSet<>();

    CleanupPlan(Book book, YearMonth month, long version, YearMonth undoMonth) {
        this.version = version;
        this.undoMonth = undoMonth;
        List<Entry> entries = book.visible();
        List<Entry> current = new ArrayList<>();
        Map<String, List<Entry>> linked = new HashMap<>();
        long total = 0L;
        for (Entry row : entries) {
            if (!row.getRelated().isEmpty()) {
                linked.computeIfAbsent(row.getRelated(), key -> new ArrayList<>()).add(row);
            }
            if (month.equals(YearMonth.from(Ui.local(row.getTime())))) {
                total += row.expense();
                if (row.getKind() == Entry.Kind.EXPENSE) {
                    current.add(row);
                }
            }
        }
        net = total;
        for (Entry row : current) {
            List<Entry> group = book.debitGroup(row, true);
            if (!group.isEmpty() && group.stream().noneMatch(item -> linked.containsKey(item.getId()))) {
                offer(Action.COMBINED_DEBIT, group);
            }
        }
        duplicatePages(current, linked);
        repeatedDebits(current, linked);
        orders(current);
        Map<Entry, Entry> pairs = Book.reviewPairs(entries);
        for (Entry pending : current) {
            Entry recorded = pairs.get(pending);
            if (recorded == null || !month.equals(YearMonth.from(Ui.local(recorded.getTime())))) {
                continue;
            }
            boolean supported = Book.supportedByCard(recorded, pending) || Book.supportedByOrder(recorded, pending);
            if (supported || Book.pageEvidence(recorded, pending)) {
                offer(Action.RECEIPT, Arrays.asList(recorded, pending));
            }
        }
        for (Entry row : current) {
            if (used.contains(row.getId()) || linked.containsKey(row.getId())) {
                continue;
            }
            Entry suggestion = book.suggestCategory(row);
            if (suggestion != null) {
                groups.add(new Group(Action.CATEGORY, Collections.singletonList(row), suggestion));
            }
        }
    }

    List<Group> groups() {
        return Collections.unmodifiableList(groups);
    }

    /**
     * 后续编辑、退款关联或组合支付涉及整理过的账目时，旧快照失效，防止撤销时覆盖新信息。
     */
    static boolean touches(Set<String> saved, Collection<Entry> changes) {
        if (saved.isEmpty()) {
            return false;
        }
        for (Entry row : changes) {
            if (saved.contains(row.getId()) || saved.contains(row.getRelated())) {
                return true;
            }
            if (!Collections.disjoint(saved, row.separateParts())) {
                return true;
            }
            Funding split = row.getFunding();
            if (split != null && saved.contains(split.partId())) {
                return true;
            }
        }
        return false;
    }

    private void offer(Action action, List<Entry> rows) {
        if (rows.isEmpty() || rows.stream().anyMatch(row -> used.contains(row.getId()))) {
            return;
        }
        groups.add(new Group(action, rows));
        rows.forEach(row -> used.add(row.getId()));
    }

    /**
     * 仅查相邻且双方唯一的同额支出。账本按时间倒序，四分钟内有第三笔同价消费时不建议合并。
     */
    private void duplicatePages(List<Entry> current, Map<String, List<Entry>> linked) {
        Map<Long, List<Entry>> amounts = new LinkedHashMap<>();
        for (Entry row : current) {
            if (row.posted()) {
                amounts.computeIfAbsent(row.getCents(), key -> new ArrayList<>()).add(row);
            }
        }
        for (List<Entry> rows : amounts.values()) {
            for (int i = 1; i < rows.size(); i++) {
                boolean crowded = close(rows, i - 1) || close(rows, i + 1);
                if (crowded || !close(rows, i)) {
                    continue;
                }
                Entry first = rows.get(i - 1);
                Entry second = rows.get(i);
                boolean bankFirst = first.from(Source.Family.BANK);
                Entry bank = bankFirst ? first : second;
                Entry page = bankFirst ? second : first;
                if (!linked.containsKey(page.getId()) && pagePair(bank, page)) {
                    duplicate(bank, page, linked.getOrDefault(bank.getId(), Collections.emptyList()));
                }
            }
        }
    }

    private static boolean close(List<Entry> rows, int index) {
        if (index <= 0 || index >= rows.size()) {
            return false;
        }
        return rows.get(index - 1).getTime() - rows.get(index).getTime() <= PAGE_WINDOW;
    }

    private static boolean ordinary(Entry row) {
        boolean single = row.getFunding() == null && row.separateParts().isEmpty();
        boolean automatic = row.getForeign() == null && !row.from(Source.Family.MANUAL);
        return single && automatic && row.getRelated().isEmpty() && row.getDebitId().isEmpty();
    }

    private static boolean pagePair(Entry bank, Entry page) {
        if (!bank.from(Source.Family.BANK) || !page.sources().contains(Source.ALIPAY_PAGE)) {
            return false;
        }
        if (page.sources().size() != 1 || Categories.merchantKey(page.getMerchant()).isEmpty()) {
            return false;
        }
        if (!ordinary(bank) || !ordinary(page)) {
            return false;
        }
        if (!Source.ALIPAY.label().equals(bank.getChannel()) || Book.conflictingPayment(bank, page)) {
            return false;
        }
        if (Book.hasReference(bank) && Book.hasReference(page)) {
            return false;
        }
        if (bank.sources().contains(Source.ALIPAY_PAGE)) {
            boolean protectedPage = page.getEdited() || page.details().hasPersonalDetails();
            return !protectedPage && bank.getMerchant().equals(page.getMerchant());
        }
        boolean protectedBank = bank.getEdited() || bank.details().hasPersonalDetails();
        return !protectedBank && Funding.gateway(bank);
    }

    /**
     * 支付页重新打开时，银行记录旁还可能挂着同店的第一次支付页。不能给未确认的其他交易改关联。
     */
    private void duplicate(Entry bank, Entry page, List<Entry> links) {
        boolean keepBank = bank.sources().contains(Source.ALIPAY_PAGE);
        Entry primary = keepBank ? bank : page;
        Entry secondary = keepBank ? page : bank;
        if (links.isEmpty()) {
            offer(Action.DUPLICATE, Arrays.asList(primary, secondary));
            return;
        }
        if (links.size() != 1 || keepBank) {
            return;
        }
        Entry pending = links.get(0);
        if (!YearMonth.from(Ui.local(pending.getTime())).equals(YearMonth.from(Ui.local(bank.getTime())))) {
            return;
        }
        boolean samePage = pending.sources().equals(page.sources()) && pending.getMerchant().equals(page.getMerchant());
        if (!samePage || !Book.POSSIBLE_DUPLICATE.equals(pending.getReview())) {
            return;
        }
        if (pending.getEdited() || pending.details().hasPersonalDetails()) {
            return;
        }
        boolean samePrice = pending.getKind() == Entry.Kind.EXPENSE && page.getCents().equals(pending.getCents());
        boolean plain = pending.getFunding() == null && pending.getForeign() == null;
        if (!samePrice || !plain) {
            return;
        }
        if (Book.conflictingPayment(page, pending) || Book.conflictingPayment(bank, pending)) {
            return;
        }
        if (Math.abs(pending.getTime() - bank.getTime()) <= OrderEvidence.REVIEW_SPAN) {
            offer(Action.DUPLICATE, Arrays.asList(primary, secondary, pending));
        }
    }

    /**
     * 只展示无具体商户、无商品和未分类的规律扣款。相同金额与时间本身不决定用途。
     */
    private void repeatedDebits(List<Entry> current, Map<String, List<Entry>> linked) {
        Map<String, List<Entry>> patterns = new LinkedHashMap<>();
        for (Entry row : current) {
            if (!row.needsCategory() || !ordinary(row)) {
                continue;
            }
            if (row.getEdited() || row.details().hasPersonalDetails()) {
                continue;
            }
            if (linked.containsKey(row.getId()) || used.contains(row.getId())) {
                continue;
            }
            if (row.getAccount().isEmpty() || row.getChannel().isEmpty()) {
                continue;
            }
            if (!Categories.merchantKey(row.getMerchant()).isEmpty() || !row.details().product().isEmpty()) {
                continue;
            }
            if (!row.getPlatform().isEmpty() || !row.from(Source.Family.BANK)) {
                continue;
            }
            String key = row.getChannel() + "|" + row.getAccount() + "|" + row.getCents()
                + "|" + Ui.local(row.getTime()).getHour();
            patterns.computeIfAbsent(key, unused -> new ArrayList<>()).add(row);
        }
        for (List<Entry> pattern : patterns.values()) {
            Set<LocalDate> dates = new HashSet<>();
            for (Entry row : pattern) {
                dates.add(Ui.local(row.getTime()).toLocalDate());
            }
            if (dates.size() >= REPEAT_DAYS && dates.size() == pattern.size()) {
                offer(Action.INVESTMENT, pattern);
            }
        }
    }

    private void orders(List<Entry> current) {
        int start = 0;
        int end = 0;
        for (Entry row : current) {
            if (!row.needsReview() || used.contains(row.getId())) {
                continue;
            }
            long time = row.getTime();
            while (start < current.size() && current.get(start).getTime() > time + OrderEvidence.REVIEW_SPAN) {
                start++;
            }
            while (end < current.size() && current.get(end).getTime() >= time - OrderEvidence.REVIEW_SPAN) {
                end++;
            }
            offer(Action.ORDER, OrderEvidence.route(current.subList(start, end), false));
        }
    }

    /**
     * 在工作线程根据原始快照创建变更。调用方在同一事务保存撤销数据。
     */
    List<Entry> changes(Book book, List<Group> selection) {
        Set<Group> unique = new HashSet<>(selection);
        if (unique.size() != selection.size() || !groups.containsAll(selection)) {
            return Collections.emptyList();
        }
        List<Entry> changes = new ArrayList<>();
        for (Group group : selection) {
            for (Entry row : group.rows) {
                if (book.get(row.getId()) != row || book.included(row)) {
                    return Collections.emptyList();
                }
            }
            if (group.action == Action.COMBINED_DEBIT) {
                changes.addAll(CombinedDebit.join(group.rows));
            } else if (group.action == Action.CATEGORY) {
                changes.add(group.suggestion.copy());
            } else if (group.action == Action.INVESTMENT) {
                for (Entry original : group.rows) {
                    Entry copy = original.copy();
                    copy.setKind(Entry.Kind.TRANSFER);
                    copy.details().investment();
                    copy.setEdited(true);
                    changes.add(copy);
                }
            } else {
                List<Entry> combined = book.combineProofs(group.rows);
                Entry result = combined.get(0);
                if (group.action == Action.DUPLICATE && !result.getEdited()) {
                    Entry earlier = group.rows.get(1);
                    if (earlier.getTime() < result.getTime()) {
                        result.setTime(earlier.getTime());
                        result.details().setTimeBasis(earlier.timeBasis());
                    }
                }
                result.setEdited(true);
                changes.addAll(combined);
            }
        }
        return changes;
    }
}
