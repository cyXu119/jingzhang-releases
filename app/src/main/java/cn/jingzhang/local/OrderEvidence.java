package cn.jingzhang.local;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 下单平台、支付平台和发卡行描述的是同一笔消费的不同部分。
 * 只有真实订单到场后，才把同名的支付通道作为辅助证据。
 *
 * @author Codex
 * @date 2026/12/28
 */
final class OrderEvidence {
    static final long REVIEW_SPAN = 60_000L;
    private static final long CARD_SPAN = 20_000L;
    private static final int ROUTE_SIZE = 3;
    static final String ORDER_KEY = "order:";
    static final String FLASH = "淘宝闪购";
    private static final String PLATFORM_KEY = PaymentParser.NOTICE_KEY + "platform:";
    private static final long GATEWAY_WINDOW = 30_000L;
    private static final String TAKEOUT = "美团外卖";
    private static final String TMALL = "天猫";
    private static final Pattern PREFIX = Pattern.compile("^(?:美团外卖|美团|京东商城|京东|淘宝闪购|淘宝|天猫|饿了么|拼多多)"
        + "(?:支付|快捷支付)?\\s*[-—/:·]+\\s*");
    private static final Pattern NUMBER = Pattern.compile("(?:^|[\\s,;。]|美团外卖|美团|京东|淘宝闪购|淘宝|天猫|饿了么|拼多多)"
        + "(?:订单号|订单编号)\\s*[:#]?\\s*(\\d{10,40})(?=$|[\\s,;。])");

    private OrderEvidence() {}

    /**
     * 两个独立来源均明确给出相同实付和卡尾，才能保留已核实标记。
     */
    static boolean verifiedCard(Entry first, Entry second) {
        boolean separate = first.sources().size() == 1 && second.sources().size() == 1;
        if (!separate || !sameSpend(first, second)) {
            return false;
        }
        Entry wallet = first.sources().contains(Source.UNION) ? first : second;
        Entry bank = wallet == first ? second : first;
        if (!wallet.sources().contains(Source.UNION) || !bank.sources().contains(Source.BOCOM_CREDIT)) {
            return false;
        }
        if (Book.hasReference(wallet) && Book.hasReference(bank)) {
            return false;
        }
        String tail = Facts.tail(wallet.getAccount());
        return !tail.isEmpty() && tail.equals(Facts.tail(bank.getAccount()));
    }

    private static boolean sameSpend(Entry first, Entry second) {
        boolean purchase = first.getKind() == Entry.Kind.EXPENSE && second.getKind() == Entry.Kind.EXPENSE;
        if (!purchase || first.getCents() == null) {
            return false;
        }
        boolean valid = !Book.protectedRow(first) && !Book.protectedRow(second);
        boolean same = first.getCents().equals(second.getCents()) && first.getCents() > 0;
        if (!valid || !same) {
            return false;
        }
        if (Book.conflictingPayment(first, second) || Book.differentPlatforms(first, second)) {
            return false;
        }
        String merchant = shop(first);
        String other = shop(second);
        boolean different = !merchant.isEmpty() && !other.isEmpty() && !merchant.equals(other);
        return !different && Math.abs(first.getTime() - second.getTime()) <= CARD_SPAN;
    }

    /**
     * 美团、云闪付和买单吧三条实付。仅消解还未入账且指向唯一原账的重复候选。
     */
    static List<Entry> paidRoute(List<Entry> nearby) {
        int size = nearby.size();
        if (size != ROUTE_SIZE && size != ROUTE_SIZE - 1) {
            return Collections.emptyList();
        }
        Entry recorded = null;
        Entry order = null;
        Entry wallet = null;
        Entry issuer = null;
        for (Entry row : nearby) {
            if (row.getIgnored() || row.details().hasPersonalDetails()) {
                return Collections.emptyList();
            }
            if (row.posted()) {
                if (recorded != null) {
                    return Collections.emptyList();
                }
                recorded = row;
            }
            if (row.sources().contains(Source.MEITUAN)) {
                order = row;
            }
            if (row.sources().contains(Source.UNION)) {
                wallet = row;
            }
            if (row.sources().contains(Source.BOCOM_CREDIT)) {
                issuer = row;
            }
        }
        if (recorded == null || order == null) {
            return Collections.emptyList();
        }
        if (!paidProofs(order, wallet, issuer, size)) {
            return Collections.emptyList();
        }
        List<Entry> result = new ArrayList<>();
        result.add(recorded);
        for (Entry row : nearby) {
            if (row == recorded) {
                continue;
            }
            if (!recorded.getId().equals(row.getRelated()) || !Book.canCompare(recorded, row)) {
                return Collections.emptyList();
            }
            result.add(row);
        }
        return result;
    }

    private static boolean paidProofs(Entry order, Entry wallet, Entry issuer, int size) {
        if (wallet == null || issuer == null) {
            return false;
        }
        if (order.sources().size() != 1 || !sameSpend(order, wallet)) {
            return false;
        }
        if (wallet == issuer) {
            Long other = wallet.details().cardNoticeTime();
            boolean pair = size == ROUTE_SIZE - 1 && wallet.sources().size() == 2;
            return pair && other != null && Math.abs(order.getTime() - other) <= CARD_SPAN;
        }
        boolean three = size == ROUTE_SIZE && verifiedCard(wallet, issuer);
        return three && sameSpend(order, issuer);
    }

    /**
     * 主应用和外卖应用可能各推送一次。只取明确的完整订单号，按平台生成本机防重码。
     * 下单平台的订单号和钱包的交易单号不共用编号。
     */
    static void rememberNumber(Entry row, Source source, String text) {
        if (row.getKind() != Entry.Kind.EXPENSE || row.getForeign() != null) {
            return;
        }
        if (!row.posted() && !row.awaitingAmount()) {
            return;
        }
        String key = orderKey(source, text);
        if (!key.isEmpty()) {
            row.signatures().add(key);
        }
    }

    /**
     * 平台内唯一的订单号只保留摘要，缺失、占位或同时出现多个编号时不参与关联。
     */
    static String orderKey(Source source, String text) {
        String number = number(text);
        return number.isEmpty() ? "" : ORDER_KEY + Facts.stamp(source.name() + "|" + number);
    }

    private static String number(String text) {
        Matcher match = NUMBER.matcher(text);
        if (!match.find()) {
            return "";
        }
        String number = match.group(1);
        boolean placeholder = number.chars().allMatch(digit -> digit == number.charAt(0));
        return placeholder || match.find() ? "" : number;
    }

    /**
     * 钱包自己的交易单号不参与配送匹配。只接受带明确平台前缀的订单号，摘要也不用于合并金额。
     */
    static void rememberPlatformOrder(Entry row, String text) {
        String platform = row.getPlatform();
        if (platform.isEmpty() || row.getKind() != Entry.Kind.EXPENSE) {
            return;
        }
        boolean named = Facts.any(text, platform + "订单号", platform + "订单编号");
        if (named && row.posted()) {
            String key = platformKey(platform, text);
            if (!key.isEmpty()) {
                row.signatures().add(key);
            }
        }
    }

    static String platformKey(String platform, String text) {
        String number = number(text);
        return number.isEmpty() ? "" : PLATFORM_KEY + Facts.stamp(platform + "|" + number);
    }

    /**
     * 两个同平台订单号不同，即使支付时刻和金额相同也不能当成同一笔。
     */
    static boolean conflictingNumbers(Entry first, Entry second) {
        if (!platformNumbered(first) || !platformNumbered(second)) {
            return false;
        }
        return second.signatures().stream().noneMatch(key -> key.startsWith(PLATFORM_KEY)
            && first.signatures().contains(key));
    }

    static boolean platformNumbered(Entry row) {
        return row.signatures().stream().anyMatch(key -> key.startsWith(PLATFORM_KEY));
    }

    static boolean numbered(Entry row) {
        for (String key : row.signatures()) {
            if (key.startsWith(ORDER_KEY)) {
                return true;
            }
        }
        return false;
    }

    /**
     * 只对照订单与付款凭证。两份不同的订单，即使同店同价，也不能互相证明。
     */
    static boolean supports(Entry first, Entry second) {
        boolean firstOrder = first.from(Source.Family.ORDER);
        if (firstOrder == second.from(Source.Family.ORDER)) {
            return false;
        }
        Entry order = firstOrder ? first : second;
        Entry payment = firstOrder ? second : first;
        if (!bank(payment) && !wallet(payment)) {
            return false;
        }
        String shop = shop(order);
        String other = shop(payment);
        if (!shop.isEmpty() && !other.isEmpty()) {
            return shop.equals(other);
        }
        for (Source source : order.sources()) {
            if (source.family() == Source.Family.ORDER) {
                return matches(source, order, payment);
            }
        }
        return false;
    }

    private static boolean matches(Source source, Entry order, Entry payment) {
        String platform = payment.getPlatform();
        if (samePlatform(source, platform)) {
            return true;
        }
        // 美团支付和京东支付也能用于其他商户，只接受短时间内的纯通道扣款。
        if (!bank(payment) || !Categories.merchantKey(payment.getMerchant()).isEmpty()) {
            return false;
        }
        long delta = Math.abs(order.getTime() - payment.getTime());
        return delta <= GATEWAY_WINDOW && (source.label() + "支付").equals(payment.getChannel());
    }

    static boolean samePlatform(Source source, String platform) {
        return source.label().equals(platform) || source == Source.MEITUAN && TAKEOUT.equals(platform)
            || source == Source.TAO && TMALL.equals(platform)
            || (source == Source.ELE || source == Source.TAO) && FLASH.equals(platform);
    }

    static String shop(Entry row) {
        String name = PREFIX.matcher(row.getMerchant()).replaceFirst("");
        return Categories.merchantKey(name);
    }

    /**
     * 三方凭证各自独立，防止第二张订单或第二次扣款被当作缺失的凭证。
     */
    static boolean complete(Entry first, Entry second) {
        boolean order = first.from(Source.Family.ORDER) != second.from(Source.Family.ORDER);
        boolean card = bank(first) != bank(second);
        boolean payment = wallet(first) != wallet(second);
        return order && card && payment;
    }

    private static boolean wallet(Entry row) {
        return row.from(Source.Family.WALLET) || row.from(Source.Family.RECEIPT) || row.from(Source.Family.BILL);
    }

    private static boolean bank(Entry row) {
        return row.from(Source.Family.BANK) || row.from(Source.Family.MESSAGE);
    }

    /**
     * 订单和云闪付各写了实付，发卡行只发了动账提示。返回顺序为已入账凭证、待核对凭证、发卡行。
     * 只处理已有明确一对一关联的三条记录，缺金额的提醒不能单独产生消费。
     */
    static List<Entry> route(List<Entry> nearby, boolean automatic) {
        if (nearby.size() != ROUTE_SIZE) {
            return Collections.emptyList();
        }
        Entry order = null;
        Entry payment = null;
        Entry issuer = null;
        for (Entry row : nearby) {
            if (row.getKind() != Entry.Kind.EXPENSE || row.sources().size() != 1) {
                return Collections.emptyList();
            }
            if (row.from(Source.Family.ORDER)) {
                order = row;
            } else if (row.sources().contains(Source.UNION)) {
                payment = row;
            } else if (row.from(Source.Family.BANK) && row.awaitingAmount()) {
                issuer = row;
            }
        }
        if (order == null || payment == null) {
            return Collections.emptyList();
        }
        if (issuer == null || !compatible(order, payment, issuer, automatic)) {
            return Collections.emptyList();
        }
        Entry recorded = order.posted() ? order : payment;
        Entry pending = order.posted() ? payment : order;
        if (!recorded.posted() || !recorded.getId().equals(pending.getRelated())) {
            return Collections.emptyList();
        }
        if (!Book.canCompare(recorded, pending) || recorded.details().hasPersonalDetails()) {
            return Collections.emptyList();
        }
        return Arrays.asList(recorded, pending, issuer);
    }

    /**
     * 本机自动核对还需钱包与发卡行各自提供相同卡尾号。缺少尾号时只提供人工预览。
     */
    private static boolean compatible(Entry order, Entry wallet, Entry issuer, boolean automatic) {
        long start = Math.min(order.getTime(), wallet.getTime());
        long end = Math.max(order.getTime(), wallet.getTime());
        long span = Math.max(end, issuer.getTime()) - Math.min(start, issuer.getTime());
        long window = automatic ? CARD_SPAN : REVIEW_SPAN;
        if (span > window || issuer.getAccount().isEmpty()) {
            return false;
        }
        if (Book.conflictingPayment(wallet, issuer) || Book.conflictingPayment(order, issuer)) {
            return false;
        }
        if (Book.differentPlatforms(order, issuer) || Book.differentPlatforms(wallet, issuer)) {
            return false;
        }
        boolean hasOrder = Book.hasReference(wallet) || Book.hasReference(order);
        if (hasOrder && Book.hasReference(issuer)) {
            return false;
        }
        if (!shop(issuer).isEmpty() && !shop(issuer).equals(shop(order))) {
            return false;
        }
        String tail = Facts.tail(wallet.getAccount());
        boolean sameCard = !tail.isEmpty() && tail.equals(Facts.tail(issuer.getAccount()));
        return !automatic || sameCard;
    }
}
