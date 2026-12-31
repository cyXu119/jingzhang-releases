package cn.jingzhang.local;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 记录每笔付款已冲减的金额和先到的退款凭证。与账本在同一线程更新，查询时不改动原记录。
 *
 * @author Codex
 * @date 2026/12/31
 */
final class RefundLedger {
    /**
     * 已关联到原付款的退款总额，单位为分。
     */
    private final Map<String, Long> refunded = new HashMap<>();
    /**
     * 先收到退款、后收到原单时，只重查相同原交易号的未关联退款。
     */
    private final Map<String, Set<String>> waitingRefunds = new HashMap<>();

    boolean hasRefund(Entry row) {
        return refunded.containsKey(row.getId());
    }

    boolean waiting() {
        return !waitingRefunds.isEmpty();
    }

    static boolean eligible(Entry row) {
        boolean waiting = PaymentParser.WAITING_REVERSAL.equals(row.getReview());
        return row.getKind() == Entry.Kind.REFUND && (row.posted() || waiting);
    }

    void update(Entry row, boolean added) {
        if (!eligible(row)) {
            return;
        }
        String related = row.getRelated();
        if (!related.isEmpty()) {
            long change = added ? row.getCents() : -row.getCents();
            if (refunded.merge(related, change, Long::sum) == 0L) {
                refunded.remove(related);
            }
            return;
        }
        String parent = PaymentParser.possiblePayment(row);
        boolean manual = Book.protectedRow(row) || row.details().hasPersonalDetails();
        if (parent.isEmpty() || manual) {
            return;
        }
        Set<String> ids = waitingRefunds.computeIfAbsent(parent, unused -> new HashSet<>());
        if (added) {
            ids.add(row.getId());
        } else if (ids.remove(row.getId()) && ids.isEmpty()) {
            waitingRefunds.remove(parent);
        }
    }

    /**
     * 同一批凭证按退款时间抵扣，同一时间优先已到账的小额退款。余额不足的整笔暂缓计入。
     */
    void append(Book book, Entry payment, List<Entry> changes) {
        Set<String> waiting = new HashSet<>();
        for (String key : payment.signatures()) {
            Set<String> ids = waitingRefunds.get(key);
            if (ids != null) {
                waiting.addAll(ids);
            }
        }
        if (waiting.isEmpty()) {
            return;
        }
        long available = refundable(payment);
        List<Entry> bills = new ArrayList<>();
        for (String id : waiting) {
            bills.add(book.get(id));
        }
        bills.sort(Comparator.comparing(Entry::getTime).thenComparing(Entry::pending)
            .thenComparing(Entry::getCents).thenComparing(Entry::getId));
        for (Entry refund : bills) {
            Entry copy = refund.copy();
            if (check(payment, copy, available)) {
                changes.add(copy);
                if (copy.posted()) {
                    available -= copy.getCents();
                }
            }
        }
    }

    void checkOriginal(Entry payment, Entry refund) {
        check(payment, refund, refundable(payment));
    }

    private long refundable(Entry order) {
        return order.getCents() - refunded.getOrDefault(order.getId(), 0L);
    }

    /**
     * 原单号明确时同步核对已退总额。多张凭证合计超出实付的部分留待核对，不直接冲减消费。
     */
    private boolean check(Entry payment, Entry refund, long available) {
        if (payment.getForeign() != null || refund.getForeign() != null) {
            return false;
        }
        if (!PaymentParser.parentPayment(refund).isEmpty() && Book.conflictingPayment(payment, refund)) {
            refund.setReview("退款账户与原付款不一致");
            return true;
        }
        if (refund.getCents() > available) {
            refund.setReview("同一笔付款的退款合计超过实付");
            return true;
        }
        if (!canRefund(payment, refund)) {
            return false;
        }
        linkRefund(refund, payment);
        return true;
    }

    static void linkRefund(Entry refund, Entry original) {
        if (PaymentParser.WAITING_REVERSAL.equals(refund.getReview())) {
            refund.setReview("");
        }
        refund.setRelated(original.getId());
        if (!original.needsCategory() || Facts.OTHER.equals(refund.getCategory())) {
            Categories.assign(refund, Categories.path(original), PurchaseDetails.LINK);
        }
        if (refund.getMerchant().isEmpty()) {
            refund.setMerchant(original.getMerchant());
            refund.details().setMerchantSource(PurchaseDetails.LINK);
        }
    }

    boolean canRefund(Entry order, Entry refund) {
        if (order.getForeign() != null || refund.getForeign() != null) {
            return false;
        }
        if (!order.posted() || order.getKind() != Entry.Kind.EXPENSE) {
            return false;
        }
        if (Book.conflictingPayment(order, refund) || refund.getCents() > refundable(order)) {
            return false;
        }
        boolean exact = order.signatures().contains(PaymentParser.possiblePayment(refund));
        boolean full = order.getCents().equals(refund.getCents());
        if (PaymentParser.WAITING_REVERSAL.equals(refund.getReview())) {
            return exact && full && !order.getEdited();
        }
        boolean sameMerchant = Book.same(order.getMerchant(), refund.getMerchant());
        boolean samePurchase = Book.same(order.getPlatform(), refund.getPlatform())
            && Book.same(order.getAccount(), refund.getAccount()) && full;
        return exact || sameMerchant || samePurchase;
    }
}
