package cn.jingzhang.local;

import java.util.List;
import java.util.UUID;

/**
 * 一个支付宝结果页对应一次短暂访问，金额需经过两次读取核对。
 */
final class AlipayVisit {
    private static final long MIN_GAP_MS = 100L;
    private static final long MAX_GAP_MS = 1800L;
    private final String token = UUID.randomUUID().toString();
    private String pending;
    private long firstRead;
    private boolean conflict;
    private volatile boolean finished;

    boolean finished() {
        return finished;
    }

    void finish() {
        finished = true;
    }

    Entry read(List<String> labels, long opened, long observed) {
        if (finished || conflict) {
            return null;
        }
        Entry row = AlipayReceipt.parse(labels, opened, token);
        if (row == null) {
            pending = null;
            return null;
        }
        String fingerprint = Facts.stamp(token + "|" + row.getCents());
        long elapsed = observed - firstRead;
        if (pending == null || elapsed > MAX_GAP_MS) {
            pending = fingerprint;
            firstRead = observed;
            return null;
        }
        if (!fingerprint.equals(pending)) {
            conflict = true;
            pending = null;
            return null;
        }
        if (elapsed < MIN_GAP_MS) {
            return null;
        }
        pending = null;
        return row;
    }

    String skipped() {
        if (conflict) {
            return "A7 · 两次读到的实付不同，已跳过";
        }
        if (pending != null) {
            return "A6 · 只读到一次实付，尚未核实";
        }
        return "A5 · 实付不明确或与优惠明细不符，已跳过";
    }
}
