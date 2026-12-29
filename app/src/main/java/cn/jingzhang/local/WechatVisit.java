package cn.jingzhang.local;

import java.util.List;
import java.util.UUID;

/**
 * 一个微信窗口对应一次访问。只有账本工作线程操作比对状态，窗口切换后不复用。
 */
final class WechatVisit {
    private static final long MIN_GAP_MS = 100L;
    private static final long MAX_GAP_MS = 1800L;
    private final String token = UUID.randomUUID().toString();

    /**
     * 仅用于核对同一窗口的两次金额，内存中不保留页面文字或对方昵称。
     */
    private String pending;
    private long firstRead;
    private boolean conflict;

    Entry read(List<String> labels, WechatReceipt.Page page, long opened, long observed, boolean shared) {
        if (!shared) {
            return WechatReceipt.parse(labels, page, opened, token);
        }
        Entry row = WechatReceipt.parseShared(labels, page, opened, token);
        if (page != WechatReceipt.Page.PAYMENT) {
            pending = null;
            conflict = false;
            return row;
        }
        if (conflict) {
            return null;
        }
        if (row != null && pending == null) {
            return row;
        }
        // 完成按钮可能在第二次检查时才出现。此时也要与首帧的金额核对。
        Entry candidate = row == null ? WechatReceipt.sentCandidate(labels, opened, token) : row;
        if (candidate == null) {
            pending = null;
            return null;
        }
        return verify(candidate, observed, row != null);
    }

    private Entry verify(Entry candidate, long observed, boolean complete) {
        String fingerprint = Facts.stamp(token + "|" + candidate.getCents());
        long elapsed = observed - firstRead;
        if (pending == null || elapsed > MAX_GAP_MS) {
            if (complete) {
                pending = null;
                return candidate;
            }
            pending = fingerprint;
            firstRead = observed;
            return null;
        }
        if (!fingerprint.equals(pending)) {
            conflict = true;
            pending = null;
            return null;
        }
        if (!complete && elapsed < MIN_GAP_MS) {
            return null;
        }
        pending = null;
        return candidate;
    }

    String skipped(List<String> labels, WechatReceipt.Page page, long time) {
        if (conflict) {
            return "W8 · 同一结果页金额发生变化，已跳过";
        }
        if (pending != null) {
            return "W7 · 已见转账提示，未能再次核实金额";
        }
        return WechatReceipt.skipped(labels, page, time);
    }
}
