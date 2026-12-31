package cn.jingzhang.local;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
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
     * 只有金额和渠道时，先等同批付款到达，再于快捷分类提醒前核对。
     */
    static final long SETTLE_DELAY = 15_000L;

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
        if (result != null && hint.identifies(result)) {
            return result;
        }
        if (hint.time() <= now && now - hint.time() < DeliveryHint.WINDOW) {
            if (recent.size() >= LIMIT) {
                recent.remove(0);
            }
            recent.add(hint);
        }
        return null;
    }

    /**
     * 同批付款到齐后再补店名。多个进度指向同一笔却给出不同店名时，整组跳过。
     */
    List<Entry> settle(Book book, List<DeliveryHint> applied) {
        Map<String, Entry> matches = new HashMap<>();
        Set<String> conflicts = new HashSet<>();
        Map<DeliveryHint, String> used = new HashMap<>();
        for (DeliveryHint hint : recent) {
            Entry match = book.delivery(hint, Collections.emptyList());
            if (match == null) {
                continue;
            }
            used.put(hint, match.getId());
            Entry previous = matches.put(match.getId(), match);
            if (previous != null && !OrderEvidence.shop(previous).equals(OrderEvidence.shop(match))) {
                conflicts.add(match.getId());
            }
        }
        recent.removeAll(used.keySet());
        matches.keySet().removeAll(conflicts);
        used.forEach((hint, id) -> {
            if (matches.containsKey(id)) {
                applied.add(hint);
            }
        });
        return new ArrayList<>(matches.values());
    }

    /**
     * 重用原有合并、组合支付和待核对流程，只允许给本批次唯一命中的消费添加店名。
     */
    List<Entry> changes(Book book, Entry payment, List<DeliveryHint> applied) {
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
            Entry change = uniqueShop(book, updates, row, applied);
            if (change != null) {
                result.set(index, change);
            }
        }
        return result;
    }

    private Entry uniqueShop(Book book, List<Entry> updates, Entry row, List<DeliveryHint> applied) {
        Entry result = null;
        List<DeliveryHint> used = new ArrayList<>();
        boolean ambiguous = false;
        for (DeliveryHint hint : recent) {
            Entry match = book.delivery(hint, updates);
            boolean samePayment = match != null && match.getId().equals(row.getId());
            if (!samePayment || !hint.identifies(match)) {
                continue;
            }
            used.add(hint);
            if (result != null && !OrderEvidence.shop(result).equals(OrderEvidence.shop(match))) {
                ambiguous = true;
            }
            result = match;
        }
        recent.removeAll(used);
        if (ambiguous) {
            return null;
        }
        applied.addAll(used);
        return result;
    }
}
