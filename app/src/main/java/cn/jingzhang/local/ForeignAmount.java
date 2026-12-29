package cn.jingzhang.local;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 银行通知中明确给出的原币金额。原币和人民币采用独立字段，换算只在本机执行。
 */
final class ForeignAmount {
    static final String WAITING = "已记原币，待换算人民币";
    private static final String NUMBER = "(?:\\d{1,3}(?:,\\d{3})+|\\d{1,10})(?:\\.\\d{1,2})?";
    private static final String UNIT = "(?:美元|美金|USD|US\\$|港币|港元|HKD|欧元|EUR|日元|日币|JPY|"
        + "英镑|GBP|澳元|AUD|加拿大元|加元|CAD|新加坡元|新币|SGD|韩元|KRW|泰铢|THB)";
    private static final String SPEND = "(?:网上交易|网络交易|线上交易|境外交易|消费|扣款|支出|支付|刷卡|付款)";
    private static final String REFUND = "(?:退款|退货|退回|退还|实退|消费撤销|交易撤销|冲正)";
    private static final String VALUE = "(?:成功|金额|为|币种|到账|入账|[:\\s]){0,10}"
        + "(?:(" + UNIT + ")\\s*(" + NUMBER + ")(?![\\d.]|,\\d)|(" + NUMBER + ")\\s*(" + UNIT + "))";
    private static final Pattern DEBIT = Pattern.compile(SPEND + VALUE, Pattern.CASE_INSENSITIVE);
    private static final Pattern TRADE = Pattern.compile("(?:" + SPEND + "|交易金额|交易币种)" + VALUE,
        Pattern.CASE_INSENSITIVE);
    private static final Pattern REFUNDED = Pattern.compile(REFUND + VALUE, Pattern.CASE_INSENSITIVE);
    private static final String SETTLED = "(?:实际入账|实际结算|入账金额|结算金额)(?:金额|为|[:\\s]){0,8}";
    private static final String CNY = "(?:人民币|CNY|RMB|¥)";
    private static final Pattern BILLED = Pattern.compile("(?:" + SETTLED + CNY + "|"
        + "人民币(?:入账|结算)(?:金额|为|[:\\s]){0,8})\\s*(" + NUMBER + ")(?![\\d.]|,\\d)"
        + "|" + SETTLED + "(" + NUMBER + ")\\s*(?:元?\\s*" + CNY + "|元)", Pattern.CASE_INSENSITIVE);
    private static final Pattern NON_FINAL = Pattern.compile("预计|约合|预估|折合|参考|待入账|待结算|估算");
    private final String code;
    private final long minor;
    private final BigDecimal rate;
    private final String date;

    ForeignAmount(String code, long minor, BigDecimal rate, String date) {
        this.code = code;
        this.minor = minor;
        this.rate = rate;
        this.date = date;
    }

    /**
     * 消费动作紧邻原币金额时，无论币种写在数字前后，都有明确支出方向。
     */
    static boolean spent(String text) {
        return DEBIT.matcher(text).find();
    }

    /**
     * 兼容币种在金额前的银行退款通知。
     */
    static boolean refunded(String text) {
        return REFUNDED.matcher(text).find();
    }

    /**
     * 退款只取退回的原币，避免把同一条通知里的原消费整笔冲减。
     */
    static ForeignAmount read(String text, Entry.Kind kind) {
        Pattern action = kind == Entry.Kind.REFUND ? REFUNDED : TRADE;
        Matcher m = action.matcher(text);
        if (!m.find()) {
            return null;
        }
        String unit = m.group(1) == null ? m.group(4) : m.group(1);
        String digits = m.group(2) == null ? m.group(3) : m.group(2);
        Long minor = Money.parse(digits);
        if (minor == null || m.find()) {
            return null;
        }
        String code = switch (unit.toUpperCase(Locale.ROOT)) {
            case "美元", "美金", "US$" -> "USD";
            case "港币", "港元" -> "HKD";
            case "欧元" -> "EUR";
            case "日元", "日币" -> "JPY";
            case "英镑" -> "GBP";
            case "澳元" -> "AUD";
            case "加元", "加拿大元" -> "CAD";
            case "新加坡元", "新币" -> "SGD";
            case "韩元" -> "KRW";
            case "泰铢" -> "THB";
            default -> unit.toUpperCase(Locale.ROOT);
        };
        return new ForeignAmount(code, minor, null, "");
    }

    /**
     * 仅接受银行明确给出的结算额。退款通知前半段的原单结算信息不参与本次折算。
     */
    static Long billed(String text, Entry.Kind kind) {
        if (NON_FINAL.matcher(text).find()) {
            return null;
        }
        Matcher m = BILLED.matcher(text);
        if (kind == Entry.Kind.REFUND) {
            Matcher refund = REFUNDED.matcher(text);
            if (!refund.find()) {
                return null;
            }
            m.region(refund.end(), text.length());
        }
        if (!m.find()) {
            return null;
        }
        Long amount = Money.parse(m.group(1) == null ? m.group(2) : m.group(1));
        return m.find() ? null : amount;
    }

    String code() {
        return code;
    }

    long minor() {
        return minor;
    }

    String date() {
        return date;
    }

    BigDecimal rate() {
        return rate;
    }

    String display() {
        return code + " " + Money.format(minor);
    }

    boolean sameOriginal(ForeignAmount other) {
        return other != null && minor == other.minor && code.equals(other.code);
    }

    ForeignAmount settled() {
        return new ForeignAmount(code, minor, null, "");
    }

    /**
     * 只填尚无结算额的记录。成功后锁定本次参考价，后续更新汇率不改变历史统计。
     */
    static boolean convert(Entry row, BigDecimal rate, String day) {
        if (!row.awaitingRate() || rate == null) {
            return false;
        }
        ForeignAmount original = row.getForeign();
        BigDecimal cents = BigDecimal.valueOf(original.minor).multiply(rate).setScale(0, RoundingMode.HALF_UP);
        if (cents.signum() <= 0 || cents.compareTo(BigDecimal.valueOf(Money.MAX_CENTS)) > 0) {
            row.setReview("换算金额超出范围，请核对");
            return false;
        }
        row.setCents(cents.longValueExact());
        row.setForeign(new ForeignAmount(original.code, original.minor, rate, day));
        row.setReview("");
        return true;
    }
}
