package cn.jingzhang.local;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/**
 * 核对一笔银行卡扣款与两条支付宝交易。只保留明细参与统计，原扣款可恢复。
 *
 * @author Codex
 * @date 2026/12/30
 */
final class CombinedDebit {
    /**
     * 实时通知只接受短时间内连续到达的一组凭证。
     */
    private static final long LIVE_WINDOW = 12_000L;
    /**
     * 历史记录由用户逐组核对，允许通知延迟到一分钟。
     */
    private static final long REVIEW_WINDOW = 60_000L;
    /**
     * 只处理一张银行凭证和两条明细，附近多出任何候选都不尝试凑金额。
     */
    private static final int GROUP_SIZE = 3;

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
        if (!Funding.gateway(row) || Facts.tail(row.getAccount()).isEmpty()) {
            return false;
        }
        boolean issuer = row.sources().stream().allMatch(CombinedDebit::issuer);
        boolean plain = row.needsCategory() && !row.details().hasPersonalDetails();
        return issuer && plain && row.getPlatform().isEmpty() && row.details().product().isEmpty();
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
        String account = incoming.getAccount();
        return Facts.bank(account).equals(Facts.bank(bank.getAccount()))
            && Facts.tail(account).equals(Facts.tail(bank.getAccount()));
    }

    private static boolean item(Entry row) {
        return row.sources().contains(Source.ALIPAY) && row.sources().size() == 1 && row.getAccount().isEmpty();
    }

    /**
     * 第一条固定为总额。金额用分相减，避免浮点舍入和两笔相加溢出。
     */
    static List<Entry> match(List<Entry> nearby, boolean history) {
        if (nearby.size() != GROUP_SIZE || !nearby.stream().allMatch(row -> candidate(row, false))) {
            return Collections.emptyList();
        }
        List<Entry> rows = new ArrayList<>(nearby);
        rows.sort((a, b) -> Long.compare(b.getCents(), a.getCents()));
        Entry total = rows.get(0);
        Entry first = rows.get(1);
        Entry second = rows.get(2);
        boolean items = item(first) && item(second);
        if (!bank(total) || !items) {
            return Collections.emptyList();
        }
        long earliest = Math.min(total.getTime(), Math.min(first.getTime(), second.getTime()));
        long latest = Math.max(total.getTime(), Math.max(first.getTime(), second.getTime()));
        boolean sameDate = Ui.local(earliest).toLocalDate().equals(Ui.local(latest).toLocalDate());
        if (latest - earliest > window(history) || !sameDate) {
            return Collections.emptyList();
        }
        return total.getCents() - first.getCents() == second.getCents() ? rows : Collections.emptyList();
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
        return Arrays.asList(bank, attach(group.get(1), bank), attach(group.get(2), bank));
    }

    private static Entry attach(Entry original, Entry bank) {
        Entry item = original.copy();
        item.setDebitId(bank.getId());
        item.setAccount(bank.getAccount());
        return item;
    }

    /**
     * 分开时只撤回从银行推断的账户，保留用户后来填写的备注、分类和其他凭证。
     */
    static List<Entry> separate(Entry bank, Entry first, Entry second) {
        if (bank == null || !bank.getIgnored()) {
            return Collections.emptyList();
        }
        boolean posted = first.posted() && second.posted();
        if (bank.getCents() == null || !posted) {
            return Collections.emptyList();
        }
        if (!bank.getId().equals(first.getDebitId()) || !bank.getId().equals(second.getDebitId())) {
            return Collections.emptyList();
        }
        if (first.getId().equals(second.getId()) || bank.getCents() - first.getCents() != second.getCents()) {
            return Collections.emptyList();
        }
        Entry restored = bank.copy();
        restored.setIgnored(false);
        restored.setEdited(true);
        return Arrays.asList(restored, detach(first, bank), detach(second, bank));
    }

    private static Entry detach(Entry original, Entry bank) {
        Entry item = original.copy();
        item.setDebitId("");
        if (item.getAccount().equals(bank.getAccount()) && !item.from(Source.Family.BILL)) {
            item.setAccount("");
        }
        return item;
    }
}
