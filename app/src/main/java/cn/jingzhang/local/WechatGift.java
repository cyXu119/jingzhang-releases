package cn.jingzhang.local;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 拆分红包支出、收到红包和原路退回。过滤营销红包、待领取提示和群内领取进度。
 */
final class WechatGift {
    private static final String SENT = "发微信红包";
    private static final String RECEIVED = "收到微信红包";
    private static final String RETURNED = "微信红包退回";
    private static final Pattern MONEY = Pattern.compile(
        "(?<![\\d.])(?:人民币|[¥￥])?\\s*(\\d{1,5}(?:\\.\\d{1,2})?)(?![\\d.])\\s*(元)?");
    private static final Pattern SENT_TO = Pattern.compile(
        "(?:你|您|已|成功)(?:向|给).{1,28}?(?:发送|发了|发出|发放).{0,15}红包");

    private WechatGift() {}

    static boolean isBill(String type, String product) {
        return type.contains(Facts.GIFT) || product.startsWith("微信红包");
    }

    static boolean isPaymentNotice(String title, String text) {
        if (!title.contains(Source.WECHAT.label()) || !text.contains(Facts.GIFT)) {
            return false;
        }
        return !Facts.any(text, "红包抵扣", "红包优惠", "红包立减", "使用红包", "优惠红包", "红包减免",
            "有红包", "领红包", "赠送红包", "消费红包", "分享红包");
    }

    static Entry.Kind direction(String text) {
        if (!text.contains(Facts.GIFT) || Facts.any(text, "待领取", "待发送", "已抢完", "手慢了", "待支付", "领取红包",
            "正在发送", "待入账", "退回中", "待退回", "将退回", "预计退回", "将于", "预计到账")) {
            return null;
        }
        if (Facts.any(text, "红包已退回", "红包退回成功", "红包退款成功", "红包已退还", "红包已原路退回")) {
            return Entry.Kind.REFUND;
        }
        if (Facts.any(text, "收到红包", "收到微信红包", "已收取红包", "红包已入账", "红包已存入零钱")) {
            return Entry.Kind.INCOME;
        }
        boolean sent = Facts.any(text, "已发出红包", "已发送红包", "已发红包", "你发出的红包", "您发出的红包",
            "我发出的红包", "我发的红包", "你发的红包",
            "发红包成功", "红包已发出", "红包发送成功", "红包已发送", "微信红包支付成功", "发出微信红包");
        if (sent || SENT_TO.matcher(text).find()) {
            return Entry.Kind.EXPENSE;
        }
        return null;
    }

    static Entry notice(String text, long time, String notificationId) {
        Entry.Kind kind = direction(text);
        if (kind == null || Money.foreign(text)) {
            return null;
        }
        if (Facts.any(text, "剩余", "已领取", "领取了", "未领取", "退回中", "待退回", "将退回", "已被领")) {
            return null;
        }
        Entry row = new Entry();
        row.setTime(time);
        row.setKind(kind);
        row.setAccount(Facts.account(text, ""));
        row.setCents(singleAmount(text));
        row.setChannel(Source.WECHAT.label());
        row.sources().add(Source.WECHAT);
        label(row);
        if (row.getCents() == null) {
            row.setReview(PaymentParser.MISSING_AMOUNT);
        }
        row.signatures().add("event:" + Facts.stamp("gift|" + time + "|" + notificationId + "|" + text));
        return row;
    }

    private static Long singleAmount(String text) {
        Matcher matcher = MONEY.matcher(text);
        Long result = null;
        while (matcher.find()) {
            boolean currency = matcher.group(2) != null || Facts.any(matcher.group(), "¥", "￥", "人民币");
            if (!currency) {
                continue;
            }
            Long amount = Money.parse(matcher.group(1));
            if (result != null && !result.equals(amount)) {
                return null;
            }
            result = amount;
        }
        return result;
    }

    static void label(Entry row) {
        row.setCategory(Facts.GIFT);
        row.setMerchant(switch (row.getKind()) {
            case EXPENSE -> SENT;
            case INCOME -> RECEIVED;
            case REFUND -> RETURNED;
            case TRANSFER -> "微信红包";
        });
    }
}
