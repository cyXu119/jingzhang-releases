package cn.jingzhang.local;

import java.util.regex.Pattern;

/**
 * 仅比对支付宝付款结果的固定标记。每次检查从头开始，不保留控件文字或跨页面拼接。
 */
final class AlipayMarkers {
    static final int MAX_LABEL = 512;
    static final String SUCCESS = "支付成功|付款成功|支付完成";
    static final String METHOD = "交易方式|付款方式|支付方式";
    private static final String BOUNDARY = "(?:^|[\\s\\p{Z},，;；:：|])";
    private static final Pattern TITLE = Pattern.compile(BOUNDARY + "(?:" + SUCCESS + ")"
        + "(?=$|[\\s\\p{Z}¥￥,，;；:：|]|人民币)");
    private static final Pattern PAYMENT = Pattern.compile(BOUNDARY + "(?:" + METHOD + ")");
    private static final Pattern EXIT = Pattern.compile(BOUNDARY + "(?:回首页|返回首页|完成)(?:按钮)?"
        + "(?=$|[\\s\\p{Z},，;；:：|])");
    private static final Pattern TOUCH = Pattern.compile(BOUNDARY + "碰一[下碰](?:支付)?(?:立减|优惠)");
    private static final Pattern STOP = Pattern.compile("支付密码|登录密码|验证码|确认支付|确认付款|输入金额|请输入|安全键盘|"
        + "指纹验证|付款码数字|消息记录|聊天记录|发送消息|交易明细|账单详情|交易详情|全部账单|支付失败|付款失败|"
        + "未支付|待支付|未付款|支付中|支付未完成|已取消|已关闭|交易关闭|未成功|退款|已撤销|未扣款|申请支付|"
        + "转账|向你付款|向您付款|收款成功|代付请求|确认收款|开通免密|信用卡还款|花呗还款|余额宝转出成功|"
        + "充值成功|提现成功|支付成功后|付款成功后|支付完成后");
    private static final Pattern FIRST = Pattern.compile("^\\s*(?:支付|付款)\\s*$");
    private static final Pattern SECOND = Pattern.compile("^\\s*成功\\s*$");

    private boolean text;
    private boolean previousPay;
    private boolean success;
    private boolean method;
    private boolean exit;
    private boolean touch;
    private boolean rejected;

    void check(CharSequence value) {
        if (rejected || value == null) {
            return;
        }
        if (value.length() == 0) {
            return;
        }
        text = true;
        if (value.length() > MAX_LABEL || STOP.matcher(value).find()) {
            rejected = true;
            return;
        }
        success |= TITLE.matcher(value).find() || previousPay && SECOND.matcher(value).matches();
        previousPay = FIRST.matcher(value).matches();
        method |= PAYMENT.matcher(value).find();
        exit |= EXIT.matcher(value).find();
        touch |= TOUCH.matcher(value).find();
    }

    boolean rejected() {
        return rejected;
    }

    boolean matches() {
        return !rejected && success && method && (exit || touch);
    }

    boolean outsideResult() {
        return text && !rejected && !success && !method && !exit && !touch;
    }

    String reason() {
        if (rejected) {
            return "A3 · 已跳过非付款结果或受保护的页面";
        }
        if (success) {
            return "A4 · 看到成功提示，缺少交易方式或结果页标记";
        }
        return text ? "A2 · 未匹配到付款成功页" : "A1 · 支付宝未提供可见文字";
    }
}
