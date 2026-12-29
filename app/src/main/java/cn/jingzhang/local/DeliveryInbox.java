package cn.jingzhang.local;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.function.BiPredicate;

/**
 * 只在账本工作线程使用。配送先到时在内存暂存少量线索，等待已授权的付款凭证。
 *
 * @author Codex
 * @date 2026/12/29
 */
final class DeliveryInbox {
    private static final int LIMIT = 16;

    /**
     * 短时待关联的配送信息，不进入数据库或导出。
     */
    private final List<DeliveryHint> recent = new ArrayList<>();

    boolean waiting() {
        return !recent.isEmpty();
    }

    void clear() {
        recent.clear();
    }

    /**
     * 到期或用户已关闭相应来源时，丢弃尚未使用的线索。
     */
    void expire(long now, BiPredicate<Source, Long> accepts) {
        recent.removeIf(hint -> now - hint.time() >= DeliveryHint.WINDOW || !accepts.test(hint.source(), hint.time()));
    }

    Entry receive(Book book, DeliveryHint hint, long now) {
        Entry result = book.delivery(hint, Collections.emptyList());
        boolean current = hint.time() <= now && now - hint.time() < DeliveryHint.WINDOW;
        if (result == null && current) {
            if (recent.size() >= LIMIT) {
                recent.remove(0);
            }
            recent.add(hint);
        }
        return result;
    }

    /**
     * 重用原有合并、组合支付和待核对流程，只允许给本批次唯一命中的消费添加店名。
     */
    List<Entry> changes(Book book, Entry payment) {
        List<Entry> updates = book.changes(payment);
        if (recent.isEmpty() || payment.getKind() != Entry.Kind.EXPENSE) {
            return updates;
        }
        List<Entry> result = new ArrayList<>(updates);
        for (int index = 0; index < updates.size(); index++) {
            Entry row = updates.get(index);
            if (!row.posted() || Book.protectedRow(row)) {
                continue;
            }
            Entry change = uniqueShop(book, updates, row);
            if (change != null) {
                result.set(index, change);
            }
        }
        return result;
    }

    private Entry uniqueShop(Book book, List<Entry> updates, Entry row) {
        Entry result = null;
        List<DeliveryHint> used = new ArrayList<>();
        boolean ambiguous = false;
        for (DeliveryHint hint : recent) {
            Entry match = book.delivery(hint, updates);
            if (match == null || !match.getId().equals(row.getId())) {
                continue;
            }
            used.add(hint);
            if (result != null && !OrderEvidence.shop(result).equals(OrderEvidence.shop(match))) {
                ambiguous = true;
            }
            result = match;
        }
        recent.removeAll(used);
        return ambiguous ? null : result;
    }
}
