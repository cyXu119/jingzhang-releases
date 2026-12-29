package cn.jingzhang.local;

import java.math.BigDecimal;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 账本金额一律用人民币分。出现两个同等可信的不同金额时留待确认。
 */
final class Money {
    private static final int MAX_TEXT_LENGTH = 45;
    private static final int CONTEXT_LENGTH = 18;
    static final long MAX_CENTS = 999_999_999_999L;
    private static final int UNIT_ONLY = 1;
    private static final int TRANSACTION_AMOUNT = 2;
    private static final int LABELED_AMOUNT = 3;
    private static final int PAID_AMOUNT = 4;
    private static final String NUMBER = "(?:\\d{1,3}(?:,\\d{3})+|\\d{1,10})(?:\\.\\d{1,2})?";
    private static final Pattern AMOUNT = Pattern.compile(
        "(?<![\\d.])(?:([¥￥]|人民币|CNY|RMB)\\s*)?(" + NUMBER + ")(?![\\d.])(\\s*元)?",
        Pattern.CASE_INSENSITIVE);
    private static final Pattern EXACT = Pattern.compile("[+-]?" + NUMBER);
    private static final Pattern UNIT = Pattern.compile("^(?:[¥￥]|人民币|CNY|RMB)\\s*|\\s*元$",
        Pattern.CASE_INSENSITIVE);
    private static final Pattern NO_MONEY = Pattern.compile("(?:余额|可用|额度|剩余|积分|红包抵扣|优惠|折扣|立减|满减|"
        + "已省|实省|原价|券后|节省|抵扣|最高|应还|应付|待付|截至|累计|合计还款|返现|尾号|返还积分|"
        + "减免|总价|预估|手续费|上限|下限|限额|卡号|账单金额|还需|活动奖励|优惠券|可领|立返|"
        + "已减|券额|红包|返利|可省|将返)[^，,。；;\\d]{0,8}$");
    private static final Pattern PAID = Pattern.compile("(?:实际支付|实际扣款|实际付款|实付|实际消费|实扣|实际入账|实际结算|"
        + "实际支出|实退|实际退款|本次扣款|本次退款)[金额为共计：: ]*$");
    /**
     * “余额支付成功”和“优惠后实付”说明的是本次扣款。余额数值、优惠金额仍需排除。
     */
    private static final Pattern COMPLETED_PAYMENT = Pattern.compile(
        "(?:余额(?:宝)?\\s*(?:支付成功|付款成功|扣款成功|已付款|已支付|已扣款)"
            + "|(?:优惠|折扣|立减|抵扣)后\\s*(?:实付|实际支付|实际付款))[金额为共计：: ]*$");
    private static final Pattern ACTUAL_REFUND = Pattern.compile("(?:实退|实际退款|本次退款|本次退还|实际退回)"
        + "[金额为共计: ]*$");
    private static final Pattern RETURNED = Pattern.compile("(?:退款|退回|退还|已退|退货|消费撤销|交易撤销|冲正|实际到账)"
        + "(?:已|成功|完成|到账|入账|金额|通知|为|共计|共|了|[, :]){0,8}$");
    private static final Pattern RETURNED_AFTER = Pattern.compile("\\s*(?:已退款|(?:已|已成功)?(?:按原路|原路)?"
        + "(?:退回|退还|退款成功|退款到账|退至))");
    private static final Pattern PURCHASE = Pattern.compile("(?:实付|原单|原订单|支付|消费|扣款|原交易|付款|商品|订单)"
        + "(?:成功|总额|金额|为|共计|共|[: ]){0,6}$");
    private static final Pattern LABELED = Pattern.compile("(?:到账金额|退款金额|交易金额|消费金额|支付金额|还款金额|"
        + "付款金额|支出金额|扣款金额|扣费金额)[金额为共计：: ]*$");
    private static final Pattern NEAR = Pattern.compile("(?:支付|付款|消费|扣款|扣费|扣收|支出|交易|退款|退回|"
        + "退还|已退|冲正|撤销|退货|收款|还款|转账|转出|转入|入账|充值|到账|存入|支取|收到|收入|"
        + "扣减|刷卡|转存|代扣|购入|付出|金额)(?:已|成功|完成|人民币|共|计|为|了|到账|金额|：|:|\\s)*$");
    private static final Pattern NON_CNY = Pattern.compile(
        "(?<![A-Z])(?:USD|EUR|HKD|JPY|AUD|GBP|CAD|SGD|THB|KRW)(?![A-Z])|"
        + "[€£$]|美元|美金|"
        + "港币|港元|欧元|日元|日币|英镑|澳元|澳门元|外币|新加坡元|新币|加元|加拿大元|新台币|韩元|泰铢",
        Pattern.CASE_INSENSITIVE);

    private Money() {}

    static boolean foreign(String text) {
        return NON_CNY.matcher(text).find();
    }

    static Long parse(String value) {
        if (value == null || value.length() > MAX_TEXT_LENGTH) {
            return null;
        }
        String digits = UNIT.matcher(value.trim()).replaceAll("");
        if (!EXACT.matcher(digits).matches()) {
            return null;
        }
        try {
            long cents = new BigDecimal(digits.replace(",", "")).movePointRight(2).abs().longValueExact();
            if (cents < 1 || cents > MAX_CENTS) {
                return null;
            }
            return cents;
        } catch (ArithmeticException | NumberFormatException invalid) {
            return null;
        }
    }

    static Long extract(String text) {
        return extract(text, Entry.Kind.EXPENSE);
    }

    /**
     * 退款通知经常同时包含原消费和本次退回的金额，按交易方向分别筛选。
     */
    static Long extract(String text, Entry.Kind kind) {
        Long best = null;
        int bestRank = 0;
        boolean ambiguous = false;
        Matcher match = AMOUNT.matcher(text);
        while (match.find()) {
            String before = text.substring(Math.max(0, match.start() - CONTEXT_LENGTH), match.start());
            boolean paid = kind == Entry.Kind.EXPENSE && COMPLETED_PAYMENT.matcher(before).find();
            if (!paid && NO_MONEY.matcher(before).find()) {
                continue;
            }
            int rank = kind == Entry.Kind.REFUND ? refundRank(match, before, text) : rank(match, before);
            if (rank == 0) {
                continue;
            }
            Long amount = parse(match.group(2));
            if (amount == null) {
                continue;
            }
            if (rank > bestRank) {
                best = amount;
                bestRank = rank;
                ambiguous = false;
            } else if (rank == bestRank && !amount.equals(best)) {
                ambiguous = true;
            }
        }
        return ambiguous ? null : best;
    }

    /**
     * 只接受退款语句明确指向的金额。原单实付、可用额度和累计退款都不能代替本次退款。
     */
    private static int refundRank(Matcher match, String before, String text) {
        boolean hasUnit = match.group(1) != null || match.group(3) != null;
        boolean plausible = hasUnit || match.group(2).contains(".");
        if (!plausible && !LABELED.matcher(before).find()) {
            return 0;
        }
        if (ACTUAL_REFUND.matcher(before).find()) {
            return PAID_AMOUNT;
        }
        if (RETURNED.matcher(before).find()) {
            return LABELED_AMOUNT;
        }
        if (PURCHASE.matcher(before).find()) {
            return 0;
        }
        boolean returned = RETURNED_AFTER.matcher(text).region(match.end(), text.length()).lookingAt();
        return returned ? LABELED_AMOUNT : 0;
    }

    private static int rank(Matcher match, String before) {
        if (PAID.matcher(before).find()) {
            return PAID_AMOUNT;
        }
        if (LABELED.matcher(before).find()) {
            return LABELED_AMOUNT;
        }
        boolean hasUnit = match.group(1) != null || match.group(3) != null;
        boolean plausible = hasUnit || match.group(2).contains(".");
        if (plausible && NEAR.matcher(before).find()) {
            return TRANSACTION_AMOUNT;
        }
        return hasUnit ? UNIT_ONLY : 0;
    }

    static String format(long cents) {
        return String.format(Locale.CHINA, "%,.2f", BigDecimal.valueOf(cents, 2));
    }

    static String input(Long cents) {
        return cents == null ? "" : BigDecimal.valueOf(cents, 2).toPlainString();
    }
}
