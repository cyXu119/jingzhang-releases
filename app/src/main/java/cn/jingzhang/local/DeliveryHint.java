package cn.jingzhang.local;

import java.util.Collection;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 配送进度只能为已有付款补商户，不参与金额计算、去重或付款凭证计数。
 * 记录订单号和通知身份的摘要，丢弃原文及没有归属依据的进度。
 *
 * @author Codex
 * @date 2026/12/29
 */
final class DeliveryHint {
    static final long WINDOW = 5L * 60_000;
    private static final long ORDER_WINDOW = 2L * 60 * 60_000;
    private static final long EARLY = 60_000L;
    private static final int MAX_LENGTH = 1200;
    private static final String RIDER = "(?:骑士|骑手|配送员|外卖员)";
    private static final Pattern PROGRESS = Pattern.compile(RIDER + "(?:已|正|即将|正在|为您|正在为您)|"
        + "商家已接单|订单已接单|正在配送|已送达|配送中|已取餐|已到店取餐|预计\\d+分钟后可送出");
    private static final Pattern EXCLUDED = Pattern.compile("取消|失败|关闭|退款|退货|待付|待支付|未付|未支付|"
        + "口令|验证码|取件码|取餐码|隐私号|收货地址|配送地址|预估实付|预计实付|领[取券]|红包|抢购|优惠券|"
        + "满减|再来一单|到手价|点击|奖励|电话|联系|请支付|待扣款|[0-9]+笔订单");
    private static final Pattern SHOP = Pattern.compile("(?:(?:商家|商户|店铺|门店|店名)(?:名称)?\\s*:\\s*|"
        + RIDER + "已到店[ :·]+|(?:商家|订单)已接单[ :·]+)([\\p{L}0-9()·& -]{2,46}?)"
        + "(?=\\s*(?:[,。;|!]|订单号|订单编号|实付|实际支付|支付方式|付款方式|$))");
    private static final Pattern PRIVATE = Pattern.compile("\\d(?:[- ]?\\d){3,}|尾号|收货|地址|小区\\d|楼栋|单元|"
        + "骑手|骑士|配送|已到店|正在|取餐|送达|取货|接单|预计|实付|请您|您[好的]|订单|提醒|付款|支付");
    private static final Pattern STORE_LINE = Pattern.compile("[\\p{L}0-9·& -]{1,30}"
        + "(?:店|馆|坊|铺|茶|咖啡|牛肉粉|药房|超市)(?:[（(].{1,10}[）)])?");
    private static final Pattern PRICE = Pattern.compile("(?:实付(?:金额)?|实际支付)\\s*[:为]?\\s*(人民币|¥)?\\s*"
        + "(\\d{1,8}(?:\\.\\d{1,2})?)\\s*(元?)(?=$|[ ,。;!|])");
    private static final Pattern ANOTHER_PRICE = Pattern.compile("¥\\s*\\d|\\d\\s*元|实付|实际支付");
    private static final Pattern CHANNEL = Pattern.compile("(?:付款方式|支付方式|通过)\\s*:?\\s*(支付宝|微信支付|云闪付|美团支付|京东支付)");

    /**
     * 订单平台的通知来源。
     */
    private final Source source;
    /**
     * 通知自带时间，不能用服务重连时间替代。
     */
    private final long time;
    /**
     * 提取并过滤后的单个商户名。
     */
    private final String shop;
    /**
     * 同平台订单号摘要。
     */
    private final String order;
    /**
     * 供明确标有平台订单号的钱包通知核对。
     */
    private final String platformOrder;
    /**
     * 同一条支付通知的身份摘要。
     */
    private final String notice;
    /**
     * 仅用于核对的明确实付额，以分计。
     */
    private final Long paid;
    /**
     * 明示的支付渠道。
     */
    private final String channel;
    /**
     * 已校验的下单平台。
     */
    private final String platform;

    private DeliveryHint(Source source, long time, String key, String text, String shop, Long paid) {
        this.source = source;
        this.time = time;
        this.shop = shop;
        this.paid = paid;
        order = OrderEvidence.orderKey(source, text);
        notice = PaymentParser.noticeKey(source, key, time, true);
        Matcher method = CHANNEL.matcher(text);
        channel = method.find() ? method.group(1) : "";
        String label = Facts.platform(text);
        platform = label.isEmpty() ? source.label() : label;
        platformOrder = order.isEmpty() ? "" : OrderEvidence.platformKey(platform, text);
    }

    static boolean isProgress(String text) {
        return PROGRESS.matcher(text).find();
    }

    static boolean plainStoreLine(String text) {
        return !PRIVATE.matcher(text).find() && !EXCLUDED.matcher(text).find()
            && STORE_LINE.matcher(text).matches();
    }

    static boolean describesOrder(String text) {
        return isProgress(text) || SHOP.matcher(text).find() || PRICE.matcher(text).find()
            || CHANNEL.matcher(text).find() || Facts.any(text, "订单号", "订单编号");
    }

    /**
     * 多订单、营销、未完成付款和来源冲突均不进入关联流程。
     */
    static DeliveryHint parse(Source source, String text, long time, String key) {
        boolean invalid = text.length() > MAX_LENGTH || time <= 0;
        if (invalid || !PaymentParser.deliveryUpdate(source, text)) {
            return null;
        }
        if (EXCLUDED.matcher(text).find() || Money.foreign(text)) {
            return null;
        }
        Matcher label = SHOP.matcher(text);
        if (!label.find()) {
            return null;
        }
        String name = label.group(1).trim();
        boolean ambiguous = label.find() || Categories.merchantKey(name).isEmpty();
        if (ambiguous || PRIVATE.matcher(name).find()) {
            return null;
        }
        Matcher money = PRICE.matcher(text);
        boolean hasPrice = money.find() && (money.group(1) != null || !money.group(3).isEmpty());
        Long amount = hasPrice ? Money.parse(money.group(2)) : null;
        String rest = amount == null ? text : money.replaceFirst("");
        if (ANOTHER_PRICE.matcher(rest).find()) {
            return null;
        }
        DeliveryHint hint = new DeliveryHint(source, time, key, text, name, amount);
        Matcher method = CHANNEL.matcher(text);
        boolean multiple = method.find() && method.find();
        if (multiple || !OrderEvidence.samePlatform(source, hint.platform)) {
            return null;
        }
        boolean invalidOrder = hint.order.isEmpty() && Facts.any(text, "订单号", "订单编号");
        return invalidOrder || hint.noIdentity() ? null : hint;
    }

    private boolean noIdentity() {
        return order.isEmpty() && notice.isEmpty() && paid == null;
    }

    Source source() {
        return source;
    }

    long time() {
        return time;
    }

    long start() {
        return time - (order.isEmpty() ? WINDOW : ORDER_WINDOW);
    }

    long end() {
        return time + EARLY;
    }

    boolean identifies(Entry row) {
        return !order.isEmpty() && row.signatures().contains(order)
            || !platformOrder.isEmpty() && row.signatures().contains(platformOrder)
            || !notice.isEmpty() && row.signatures().contains(notice);
    }

    /**
     * 先找明确的同一订单或同一通知，弱一档的匹配必须同时有实付额和平台或支付渠道。
     */
    private String match(Entry row) {
        boolean expense = !row.getIgnored() && row.getKind() == Entry.Kind.EXPENSE;
        if (!expense || row.getCents() == null) {
            return "";
        }
        boolean outside = row.getTime() < start() || row.getTime() > end();
        boolean mismatch = paid != null && !paid.equals(row.getCents());
        if (outside || mismatch) {
            return "";
        }
        boolean knowsChannel = !channel.isEmpty() && !row.getChannel().isEmpty();
        if (knowsChannel && !channel.equals(row.getChannel())) {
            return "";
        }
        boolean platformKnown = !row.getPlatform().isEmpty();
        if (platformKnown && !OrderEvidence.samePlatform(source, row.getPlatform())) {
            return "";
        }
        if (!order.isEmpty()) {
            boolean bySource = OrderEvidence.numbered(row);
            boolean byPlatform = OrderEvidence.platformNumbered(row);
            if (bySource && !row.signatures().contains(order)) {
                return "";
            }
            if (byPlatform && !row.signatures().contains(platformOrder)) {
                return "";
            }
            if (bySource || byPlatform) {
                return "同平台订单号一致";
            }
        }
        if (!notice.isEmpty() && row.signatures().contains(notice)) {
            return "同一条订单通知更新";
        }
        if (paid == null || time - row.getTime() > WINDOW) {
            return "";
        }
        if (platformKnown) {
            return "实付与下单平台一致";
        }
        return channel.equals(row.getChannel()) && !channel.isEmpty() ? "实付与支付渠道一致" : "";
    }

    /**
     * 先检查所有候选的歧义，再判断唯一命中能否更新，避免跳过手改账后误选另一笔。
     */
    Entry supplement(Collection<Entry> nearby, CategoryRules rules) {
        Entry target = null;
        String reason = "";
        boolean byId = false;
        boolean multiple = false;
        for (Entry row : nearby) {
            boolean exact = identifies(row);
            if (byId && !exact) {
                continue;
            }
            String basis = match(row);
            if (exact && basis.isEmpty()) {
                return null;
            }
            if (basis.isEmpty()) {
                continue;
            }
            if (exact && !byId) {
                byId = true;
                multiple = false;
            } else if (target != null) {
                multiple = true;
            }
            target = row;
            reason = basis;
        }
        if (multiple || target == null) {
            return null;
        }
        return apply(target, rules, reason);
    }

    private Entry apply(Entry target, CategoryRules rules, String reason) {
        if (!target.posted() || PurchaseDetails.USER.equals(target.details().merchantSource())) {
            return null;
        }
        if (Book.protectedRow(target) || target.details().hasPersonalDetails()) {
            return null;
        }
        boolean eligible = Categories.applicable(target) && !target.investment();
        if (!eligible || !OrderEvidence.shop(target).isEmpty()) {
            return null;
        }
        Entry result = target.copy();
        result.setMerchant(shop);
        result.details().delivery(platform, reason);
        if (result.getPlatform().isEmpty() || OrderEvidence.FLASH.equals(platform)) {
            result.setPlatform(platform);
        }
        rules.apply(result);
        return result;
    }
}
