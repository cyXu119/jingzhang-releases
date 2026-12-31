package cn.jingzhang.local;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * 核对一笔银行卡扣款与同批支付宝明细。只保留明细参与统计，原扣款可恢复。
 *
 * @author Codex
 * @date 2026/12/30
 */
final class CombinedDebit {
    /**
     * 银行通知或短信可能比同一批钱包明细晚到。
     */
    private static final long LIVE_WINDOW = 45_000L;
    /**
     * 钱包明细自身仍须集中在很短的时间内。
     */
    private static final long ITEM_SPAN = 20_000L;
    /**
     * 历史记录由用户逐组核对，允许通知延迟到一分钟。
     */
    private static final long REVIEW_WINDOW = 60_000L;
    /**
     * 至少两笔明细。限制同批规模，不从密集流水中挑选部分金额凑数。
     */
    static final int MIN_ITEMS = 2;
    private static final int MAX_ITEMS = 8;

    /**
     * 支付宝凭证明确列出的账户。分开记账时不得抹掉这条证据。
     */
    private static final String WALLET_ACCOUNT = PaymentParser.NOTICE_KEY + "wallet-account";

    private CombinedDebit() {}

    static long window(boolean history) {
        return history ? REVIEW_WINDOW : LIVE_WINDOW;
    }

    static boolean relevant(Entry row) {
        boolean wallet = Funding.alipayTotal(row) || Source.ALIPAY.label().equals(row.getChannel());
        return wallet && row.getKind() == Entry.Kind.EXPENSE && !row.getIgnored();
    }

    static boolean candidate(Entry row, boolean history) {
        if (!relevant(row) || !row.posted()) {
            return false;
        }
        if (Book.protectedRow(row) || ServiceNotice.present(row)) {
            return false;
        }
        if (!row.getDebitId().isEmpty() || !row.getRelated().isEmpty()) {
            return false;
        }
        if (row.getCents() <= 0 || !Source.ALIPAY.label().equals(row.getChannel())) {
            return false;
        }
        return bank(row) || !history && item(row);
    }

    private static boolean bank(Entry row) {
        if (!cardKnown(row) || !row.sources().stream().anyMatch(CombinedDebit::issuer)) {
            return false;
        }
        boolean plain = row.needsCategory() && !row.details().hasPersonalDetails();
        if (!plain || !row.details().product().isEmpty()) {
            return false;
        }
        if (row.sources().stream().allMatch(CombinedDebit::issuer)) {
            return Funding.gateway(row) && row.getPlatform().isEmpty();
        }
        boolean summary = row.sources().stream().allMatch(s -> issuer(s) || s == Source.ALIPAY_PAGE);
        return summary && row.signatures().contains(WALLET_ACCOUNT) && summaryName(row);
    }

    private static boolean cardKnown(Entry row) {
        String account = row.getAccount();
        return !Facts.bank(account).isEmpty() && !Facts.tail(account).isEmpty();
    }

    private static boolean summaryName(Entry row) {
        String name = row.getMerchant();
        return Funding.gatewayName(name) || "淘宝闪购".equals(name);
    }

    static boolean detailPage(Entry row) {
        return row.sources().size() == 1 && row.sources().contains(Source.ALIPAY_PAGE);
    }

    static boolean summaryPage(Entry row) {
        boolean posted = detailPage(row) && row.posted();
        if (!posted || Book.protectedRow(row)) {
            return false;
        }
        boolean plain = row.needsCategory() && row.details().product().isEmpty();
        return plain && cardKnown(row) && summaryName(row);
    }

    static void preserveAccount(Entry result, Entry first, Entry extra) {
        if (summaryPage(first) || summaryPage(extra)) {
            result.signatures().add(WALLET_ACCOUNT);
        }
        boolean attached = !result.getDebitId().isEmpty();
        if (attached && matchesCard(first, extra)) {
            result.signatures().add(WALLET_ACCOUNT);
        }
    }

    private static boolean issuer(Source source) {
        return source.family() == Source.Family.BANK || source.family() == Source.Family.MESSAGE;
    }

    static boolean sameCard(Entry bank, Entry incoming, long window) {
        if (bank == null || !bank.getIgnored()) {
            return false;
        }
        if (!incoming.getCents().equals(bank.getCents()) || Math.abs(bank.getTime() - incoming.getTime()) > window) {
            return false;
        }
        return matchesCard(bank, incoming);
    }

    private static boolean matchesCard(Entry bank, Entry incoming) {
        return cardKnown(incoming) && !Book.conflictingPayment(bank, incoming);
    }

    private static boolean item(Entry row) {
        return row.sources().contains(Source.ALIPAY)
            && row.sources().stream().allMatch(s -> s == Source.ALIPAY || s == Source.ALIPAY_PAGE);
    }

    private static boolean paidFrom(Entry row, Entry bank) {
        return item(row) && (row.getAccount().isEmpty() || matchesCard(bank, row));
    }

    /**
     * 只允许一张银行凭证。所有明细必须来自同一批，金额逐分扣完，不能遗漏任何候选。
     */
    static List<Entry> match(List<Entry> nearby, boolean history) {
        int count = nearby.size() - 1;
        if (count < MIN_ITEMS || count > MAX_ITEMS) {
            return Collections.emptyList();
        }
        if (!nearby.stream().allMatch(row -> candidate(row, false))) {
            return Collections.emptyList();
        }
        List<Entry> rows = new ArrayList<>(nearby);
        rows.sort((a, b) -> Long.compare(b.getCents(), a.getCents()));
        Entry total = rows.get(0);
        List<Entry> items = rows.subList(1, rows.size());
        boolean compatible = bank(total) && items.stream().allMatch(item -> paidFrom(item, total));
        if (!compatible || !balanced(total, items)) {
            return Collections.emptyList();
        }
        long start = items.stream().mapToLong(Entry::getTime).min().orElse(total.getTime());
        long end = items.stream().mapToLong(Entry::getTime).max().orElse(total.getTime());
        if (!history && end - start > ITEM_SPAN) {
            return Collections.emptyList();
        }
        long earliest = Math.min(total.getTime(), start);
        long latest = Math.max(total.getTime(), end);
        boolean sameDate = Ui.local(earliest).toLocalDate().equals(Ui.local(latest).toLocalDate());
        return sameDate && latest - earliest <= window(history) ? rows : Collections.emptyList();
    }

    private static boolean balanced(Entry bank, List<Entry> items) {
        Set<String> ids = new HashSet<>();
        long remaining = bank.getCents();
        for (Entry item : items) {
            if (!item.posted() || !ids.add(item.getId())) {
                return false;
            }
            if (item.getCents() <= 0 || item.getCents() > remaining) {
                return false;
            }
            remaining -= item.getCents();
        }
        return remaining == 0;
    }

    static boolean termsChanged(Entry before, Entry after) {
        if (before == null || before.getDebitId().isEmpty()) {
            return false;
        }
        boolean amount = after.getKind() != before.getKind() || !before.getCents().equals(after.getCents());
        boolean sameAccount = before.getAccount().equals(after.getAccount())
            && before.getChannel().equals(after.getChannel());
        return amount || !sameAccount || !before.getTime().equals(after.getTime());
    }

    static List<Entry> join(List<Entry> group) {
        Entry bank = group.get(0).copy();
        bank.setIgnored(true);
        List<Entry> result = new ArrayList<>();
        result.add(bank);
        for (Entry item : group.subList(1, group.size())) {
            result.add(attach(item, bank));
        }
        return result;
    }

    private static Entry attach(Entry original, Entry bank) {
        Entry item = original.copy();
        item.setDebitId(bank.getId());
        if (item.getAccount().isEmpty()) {
            item.setAccount(bank.getAccount());
        } else {
            item.signatures().add(WALLET_ACCOUNT);
        }
        return item;
    }

    /**
     * 分开时只撤回从银行推断的账户，保留用户后来填写的备注、分类和其他凭证。
     */
    static List<Entry> separate(Entry bank, List<Entry> items) {
        return separate(bank, items, true);
    }

    static List<Entry> separate(Entry bank, List<Entry> items, boolean byUser) {
        if (bank == null || !bank.getIgnored()) {
            return Collections.emptyList();
        }
        if (bank.getCents() == null || items.size() < MIN_ITEMS) {
            return Collections.emptyList();
        }
        if (!items.stream().allMatch(item -> bank.getId().equals(item.getDebitId())) || !balanced(bank, items)) {
            return Collections.emptyList();
        }
        Entry restored = bank.copy();
        restored.setIgnored(false);
        restored.setEdited(byUser || bank.getEdited());
        List<Entry> changes = new ArrayList<>();
        changes.add(restored);
        for (Entry item : items) {
            changes.add(detach(item, bank));
        }
        return changes;
    }

    private static Entry detach(Entry original, Entry bank) {
        Entry item = original.copy();
        item.setDebitId("");
        boolean explicit = item.signatures().remove(WALLET_ACCOUNT) || item.from(Source.Family.BILL);
        if (!explicit && item.getAccount().equals(bank.getAccount())) {
            item.setAccount("");
        }
        return item;
    }
}
