package cn.jingzhang.local;

import android.os.Build;
import android.text.TextUtils;
import android.view.accessibility.AccessibilityNodeInfo;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

/**
 * 只在三个已适配的微信共用窗口核对固定字样。每次读取独立判断，不拼接跨页面的标记。
 */
final class WechatWindow {
    private static final int NODE_LIMIT = 144;
    private static final int DEPTH_LIMIT = 22;
    private static final int LABEL_LIMIT = 160;
    private static final int MAX_HITS = 8;
    private static final String LEFT = "(?:^|[\\s\\p{Z}，,；;：:])";
    private static final String RIGHT = "(?=$|[\\s\\p{Z}，,；;：:¥￥])";
    private static final Pattern SUCCESS = Pattern.compile(LEFT
        + "(?:微信支付|支付|付款|转账|交易|红包发送|发红包)\\s*成功" + RIGHT);
    private static final Pattern DONE = Pattern.compile(LEFT + "完成(?:按钮)?" + RIGHT);
    private static final Pattern WAITING = Pattern.compile(LEFT
        + "(?:等?待.{0,48}?确认收[款钱]|等待对方收款)" + RIGHT);
    private static final Pattern DETAIL = Pattern.compile(LEFT + "(?:账单|交易|支付|转账|微信红包|红包)详情" + RIGHT);
    private static final Pattern ORDER = Pattern.compile(LEFT + "(?:微信支付|交易|支付|转账|红包)单号");
    private static final Pattern TIME = Pattern.compile(LEFT + "(?:支付|付款|转账|交易|发出)时间");
    private static final Pattern PAY = Pattern.compile("^\\s*(?:支付|付款|转账)\\s*$");
    private static final Pattern OK = Pattern.compile("^\\s*成功\\s*$");
    private static final Pattern WAIT_START = Pattern.compile("^\\s*等?待\\s*$");
    private static final Pattern WAIT_PREFIX = Pattern.compile("^\\s*等?待.{1,48}$");
    private static final Pattern WAIT_END = Pattern.compile("^\\s*确认收款\\s*$");
    private static final Pattern JOINED_RESULT = Pattern.compile(
        "^(?:支付|付款|转账|交易)成功\\s*等?待.{0,48}?确认收[款钱].{0,24}完成$");

    /**
     * 只给出最高匹配阶段。没有任何页面原文或账户信息。
     */
    enum Miss {
        /**
         * 还未来得及检查页面。
         */
        SWITCHED("W0 · 收到共用窗口事件，未取得对应页面"),
        /**
         * 系统只返回了一个空的根控件。
         */
        EMPTY_ROOT("W1a · 只有空白外层，未取得子控件"),
        /**
         * 能取得层级，但没有可见控件。
         */
        NOT_VISIBLE("W1b · 有控件，均未标为可见"),
        /**
         * 有可见控件，文字和无障碍描述均为空。
         */
        NO_TEXT("W1c · 有可见控件，未提供文字或描述"),
        /**
         * 有可读控件，未找到支付结果。
         */
        NO_MARK("W2 · 有可读文字，未匹配到支付结果或单笔详情"),
        /**
         * 输入、敏感或复杂页面。
         */
        PROTECTED("W3 · 输入、敏感或复杂页面已跳过"),
        /**
         * 可能是单笔详情，尚未满足交易单号和时间条件。
         */
        INCOMPLETE_DETAIL("W4 · 看到详情标题，缺少单号或时间标记"),
        /**
         * 未能确定付款成功。
         */
        NO_SUCCESS("W5 · 看到待收款或完成提示，未见支付成功"),
        /**
         * 成功标记缺少第二项独立凭证。
         */
        NO_CONFIRMATION("W6 · 看到支付成功，缺少完成或待对方收款提示");

        private final String reason;

        Miss(String reason) {
            this.reason = reason;
        }

        String reason() {
            return reason;
        }

        boolean blank() {
            return this == EMPTY_ROOT || this == NOT_VISIBLE || this == NO_TEXT;
        }
    }

    private boolean success;
    private boolean done;
    private boolean waiting;
    private boolean detail;
    private boolean order;
    private boolean time;
    private boolean previousPay;
    private int waitingParts;
    private boolean hasText;
    private boolean hasVisibleNode;
    private boolean blocked;
    private int remaining = NODE_LIMIT;

    private WechatWindow() {}

    static boolean shared(String type) {
        return switch (type) {
            case "com.tencent.mm.framework.app.UIPageFragmentActivity",
                "com.tencent.mm.plugin.lite.ui.WxaLiteAppTransparentLiteUI",
                "com.tencent.mm.plugin.lite.ui.WxaLiteAppLiteUI" -> true;
            default -> false;
        };
    }

    /**
     * 优先用系统按字查找。有些自绘控件只暴露无障碍标签，查找不完整时再逐个比对固定标记。
     * 两条路径都不收集原文，不解析金额，也不把各自的部分结果相加。
     */
    static WechatWindow inspect(AccessibilityNodeInfo root) {
        WechatWindow query = new WechatWindow();
        if (!allowed(root)) {
            query.blocked = true;
            return query;
        }
        if (root.isVisibleToUser()) {
            query.findMarkers(root);
        }
        if (query.page() != null) {
            return query;
        }
        WechatWindow local = visibleMarkers(root);
        if (local.blank() && query.hasText) {
            return query;
        }
        return local;
    }

    static WechatWindow visibleMarkers(AccessibilityNodeInfo root) {
        WechatWindow result = new WechatWindow();
        result.visit(root, root.getWindowId(), 0, null, true);
        return result;
    }

    boolean completeTransfer() {
        return page() == WechatReceipt.Page.PAYMENT && waiting && done;
    }

    boolean blank() {
        return !blocked && !hasText;
    }

    private void findMarkers(AccessibilityNodeInfo root) {
        search(root, "详情");
        if (detail) {
            search(root, "单号");
            search(root, "时间");
        } else {
            search(root, "成功");
            if (success) {
                search(root, "完成");
            }
        }
    }

    private void search(AccessibilityNodeInfo root, String label) {
        List<AccessibilityNodeInfo> hits = root.findAccessibilityNodeInfosByText(label);
        if (hits == null || hits.size() > MAX_HITS) {
            return;
        }
        for (AccessibilityNodeInfo hit : hits) {
            boolean sameWindow = hit != null && hit.getWindowId() == root.getWindowId();
            if (!sameWindow || !hit.isVisibleToUser()) {
                continue;
            }
            if (allowed(hit)) {
                visibleLabels(hit, null, true);
            }
        }
    }

    /**
     * 只在结果或单笔详情已经确认后调用。提取与标记匹配使用相同的可见性和敏感控件检查。
     */
    static List<String> collect(AccessibilityNodeInfo root, boolean shared) {
        WechatWindow reader = new WechatWindow();
        List<String> labels = new ArrayList<>();
        reader.visit(root, root.getWindowId(), 0, labels, shared);
        return reader.blocked ? null : labels;
    }

    private void visit(AccessibilityNodeInfo node, int window, int depth, List<String> labels, boolean shared) {
        if (depth > DEPTH_LIMIT || --remaining < 0) {
            blocked = true;
            return;
        }
        if (node.getWindowId() != window || !allowed(node)) {
            blocked = true;
            return;
        }
        // 外层布局不可见时，子控件仍可能标记为可见。绝不读取不可见控件自身的文字。
        if (node.isVisibleToUser()) {
            hasVisibleNode = true;
            visibleLabels(node, labels, shared);
        }
        for (int i = 0; i < node.getChildCount() && !blocked; i++) {
            AccessibilityNodeInfo child = node.getChild(i);
            if (child != null) {
                visit(child, window, depth + 1, labels, shared);
            }
        }
    }

    private void visibleLabels(AccessibilityNodeInfo node, List<String> labels, boolean shared) {
        CharSequence title = shared ? node.getPaneTitle() : null;
        CharSequence text = node.getText();
        CharSequence description = node.getContentDescription();
        accept(title, labels);
        if (!TextUtils.equals(title, text)) {
            accept(text, labels);
        }
        if (!TextUtils.equals(description, title) && !TextUtils.equals(description, text)) {
            accept(description, labels);
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            CharSequence state = node.getStateDescription();
            boolean duplicate = TextUtils.equals(state, title) || TextUtils.equals(state, text);
            if (!duplicate && !TextUtils.equals(state, description)) {
                accept(state, labels);
            }
        }
    }

    private void accept(CharSequence value, List<String> labels) {
        if (labels == null) {
            markers(value);
        } else if (!TextUtils.isEmpty(value) && value.length() <= LABEL_LIMIT) {
            labels.add(value.toString());
        }
    }

    private void markers(CharSequence value) {
        if (value == null || value.length() == 0) {
            return;
        }
        hasText = true;
        if (value.length() > LABEL_LIMIT) {
            previousPay = false;
            waitingParts = 0;
            return;
        }
        if (JOINED_RESULT.matcher(value).matches()) {
            success = true;
            waiting = true;
            done = true;
        }
        success |= SUCCESS.matcher(value).find() || previousPay && OK.matcher(value).matches();
        previousPay = PAY.matcher(value).matches();
        done |= DONE.matcher(value).find();
        waiting |= WAITING.matcher(value).find() || waitingParts > 0 && WAIT_END.matcher(value).matches();
        matchWaitingPrefix(value);
        detail |= DETAIL.matcher(value).find();
        order |= ORDER.matcher(value).find();
        time |= TIME.matcher(value).find();
    }

    /**
     * 「待」「昵称」「确认收款」有时分别由三个控件显示。只记还允许隔几个控件，不保留昵称。
     */
    private void matchWaitingPrefix(CharSequence value) {
        if (WAIT_START.matcher(value).matches()) {
            waitingParts = 2;
        } else if (WAIT_PREFIX.matcher(value).matches()) {
            waitingParts = 1;
        } else if (waitingParts > 0) {
            waitingParts--;
        }
    }

    WechatReceipt.Page page() {
        if (blocked) {
            return null;
        }
        if (detail) {
            return order && time ? WechatReceipt.Page.DETAIL : null;
        }
        boolean paired = done || waiting;
        return success && paired ? WechatReceipt.Page.PAYMENT : null;
    }

    Miss miss() {
        if (blocked) {
            return Miss.PROTECTED;
        }
        if (detail) {
            return Miss.INCOMPLETE_DETAIL;
        }
        if (success) {
            return Miss.NO_CONFIRMATION;
        }
        if (waiting || done) {
            return Miss.NO_SUCCESS;
        }
        if (hasText) {
            return Miss.NO_MARK;
        }
        if (remaining == NODE_LIMIT - 1) {
            return Miss.EMPTY_ROOT;
        }
        return hasVisibleNode ? Miss.NO_TEXT : Miss.NOT_VISIBLE;
    }

    static boolean wechat(CharSequence name) {
        return name != null && Source.find(name.toString()) == Source.WECHAT;
    }

    static boolean allowed(AccessibilityNodeInfo node) {
        if (!wechat(node.getPackageName())) {
            return false;
        }
        if (node.isEditable() || node.isPassword()) {
            return false;
        }
        return Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE || !node.isAccessibilityDataSensitive();
    }
}
