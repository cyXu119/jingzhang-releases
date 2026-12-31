package cn.jingzhang.local;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 每个来源只保留最近一次处理的时间和结果，进程结束即丢弃。这里不接收通知原文或交易字段。
 */
final class CaptureStatus {
    static final String DELIVERY_RECEIVED = "已收到配送进度";
    private final Map<String, Signal> latest = new HashMap<>();

    /**
     * 仅记录本次授权后是否收到了微信事件，不收集未匹配页面的名称、时间或文字。
     */
    private long wechatSession;

    /**
     * 本次授权期间是否遇到过共用窗口。未匹配时不记录具体页面和访问时间。
     */
    private long sharedSession;

    /**
     * 最近一个共用窗口内达到的识别阶段。不记录页面名称、访问时间或原文。
     */
    private WechatWindow.Miss sharedMiss;
    private boolean sharedMatched;
    private int blankChecks;

    /**
     * 仅在内存保留支付宝固定标记的检查进度，不记录普通页面的访问时间和名称。
     */
    private String alipayState;
    private long alipaySession;

    synchronized void alipayWindow(long since, String state) {
        boolean fresh = alipaySession != since || alipayState == null;
        if (fresh || state.compareTo(alipayState) > 0) {
            alipayState = state;
            alipaySession = since;
        }
    }

    synchronized void resetAlipayResult() {
        latest.remove(Source.ALIPAY_PAGE.switchKey());
        alipayState = null;
        alipaySession = 0L;
    }

    synchronized void wechatEvent(long since) {
        wechatSession = since;
    }

    synchronized void sharedWindow(long since, WechatWindow.Miss miss) {
        if (sharedSession != since || miss == WechatWindow.Miss.SWITCHED) {
            sharedSession = since;
            sharedMiss = null;
            sharedMatched = false;
            blankChecks = 0;
        }
        if (sharedMatched) {
            return;
        }
        if (miss.blank()) {
            blankChecks = Math.min(99, blankChecks + 1);
        }
        if (sharedMiss == null || miss.compareTo(sharedMiss) > 0) {
            sharedMiss = miss;
        }
    }

    synchronized void sharedMatch(long since) {
        sharedSession = since;
        sharedMatched = true;
        sharedMiss = null;
        blankChecks = 0;
    }

    synchronized String wechatCheck(long since) {
        if (sharedSession != since) {
            return "尚未检查共用窗口";
        }
        if (sharedMatched) {
            return "匹配到结果或详情标记，入账情况以账本为准";
        }
        if (sharedMiss == null) {
            return "等待检查";
        }
        String reason = sharedMiss.reason();
        return sharedMiss.blank() && blankChecks > 1 ? reason + "（已检查 " + blankChecks + " 次）" : reason;
    }

    synchronized void resetWechatResult() {
        latest.remove(Source.WECHAT_PAGE.switchKey());
        wechatSession = 0L;
        sharedSession = 0L;
        sharedMiss = null;
        sharedMatched = false;
        blankChecks = 0;
    }

    synchronized void observe(Source source, long time, String outcome) {
        String key = source.switchKey();
        Signal previous = latest.get(key);
        boolean newer = previous == null || previous.time < time;
        if (newer || refined(previous, source, time, outcome)) {
            latest.put(key, new Signal(source, time, outcome));
        }
    }

    private static boolean refined(Signal previous, Source source, long time, String outcome) {
        if (previous.time != time) {
            return false;
        }
        if (previous.source == source && DELIVERY_RECEIVED.equals(previous.outcome)) {
            return true;
        }
        if (source != Source.WECHAT_PAGE && source != Source.ALIPAY_PAGE) {
            return false;
        }
        // 同一个窗口可能在首帧之后才显示金额。保留最终写入状态，避免被稍后的重复回调覆盖。
        return priority(outcome) >= priority(previous.outcome);
    }

    private static int priority(String result) {
        return switch (result) {
            case "已入账", "待核对", "保存失败", "已记转账 · 发出时待收款", "已记红包支出", "已记转账" -> 2;
            case "已处理过", "早于启用时间，已跳过" -> 1;
            case "交易页停留过短或已切换" -> -1;
            default -> 0;
        };
    }

    synchronized String describe(Source group, long since) {
        Signal signal = latest.get(group.switchKey());
        if (signal == null || signal.time < since) {
            if (group == Source.ALIPAY_PAGE) {
                return alipaySession == since && alipayState != null ? alipayState : "等候支付宝付款结果";
            }
            if (group == Source.WECHAT_PAGE) {
                if (sharedSession == since && sharedSession != 0L) {
                    return wechatCheck(since);
                }
                return wechatSession == since ? "收到微信事件，尚未匹配支付结果或单笔详情" : "本次运行尚未收到微信窗口事件";
            }
            return "本次暂无匹配提醒";
        }
        String at = Ui.STAMP.format(Ui.local(signal.time));
        String origin = signal.source.family() == Source.Family.MESSAGE ? "" : signal.source.label() + " · ";
        return at + " · " + origin + signal.outcome;
    }

    /**
     * 守护页只展示本次授权后仍开启的来源，按处理时间倒序。
     */
    synchronized List<Signal> recent(Options options) {
        List<Signal> result = new ArrayList<>();
        for (Signal signal : latest.values()) {
            Source source = signal.source;
            boolean show = switch (source) {
                case ALIPAY_PAGE -> options.alipayAllowed(signal.time);
                case WECHAT_PAGE, WECHAT_DETAIL -> options.pageAllowed(signal.time);
                default -> options.accepts(source, signal.time);
            };
            if (show) {
                result.add(signal);
            }
        }
        result.sort((left, right) -> Long.compare(right.time, left.time));
        return result;
    }

    static final class Signal {
        private final Source source;
        private final long time;
        private final String outcome;

        String name() {
            return source.label();
        }

        String status() {
            return outcome;
        }

        long time() {
            return time;
        }

        private Signal(Source source, long time, String outcome) {
            this.source = source;
            this.time = time;
            this.outcome = outcome;
        }
    }
}
