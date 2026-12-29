package cn.jingzhang.local;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.text.Normalizer;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 只从已筛选的交易中提取记账所需的短字段。
 */
final class Facts {
    static final String OTHER = "其他";
    static final String GIFT = "红包";
    static final String WECHAT_BALANCE = "微信零钱";
    static final int FIELD_LIMIT = 46;
    private static final int DIGEST_BYTES = 16;
    private static final String CHANGE = "零钱";
    private static final String BALANCE = "余额";
    private static final int FIRST_YEAR = 2000;
    private static final int LAST_YEAR = 2100;
    private static final String LAST_FOUR = "[（(\\[【:：*·\\s-]*(\\d{4})(?!\\d|年|[./-]\\d|\\s*(?:元|人民币|美元|USD|CNY))";
    private static final Pattern TAIL_LABEL = Pattern.compile("(?:尾号(?:为)?|尾数|末四位|卡号后四位)" + LAST_FOUR);
    private static final Pattern LAST = Pattern.compile("(?:信用卡|储蓄卡|借记卡|一卡通|银行|银行卡|账户|卡片|账号|卡|[*]{2,})"
        + LAST_FOUR);
    private static final Pattern END = Pattern.compile("(?:[·*（(]|尾号)\\s*(\\d{4})[)）]?\\s*$");
    private static final Pattern IDENTIFIER = Pattern.compile("\\d(?:[ -]?\\d){5,}");
    private static final Pattern SPACE = Pattern.compile("[\\s\\p{Z}]+");
    private static final Pattern CONTROLS = Pattern.compile("[\\p{Cf}\\p{Cc}]");
    private static final Pattern PREFIX = Pattern.compile("^(?:(?:财付通|微信支付|微信|支付宝|银联|云闪付)"
        + "\\s*[-—/·:：]+\\s*)+");
    private static final Pattern TRAILING = Pattern.compile("[。 ，,；;:：、]+$");

    private Facts() {}

    static boolean validYear(int year) {
        return year >= FIRST_YEAR && year <= LAST_YEAR;
    }

    static String tidy(String text) {
        String normalized = Normalizer.normalize(text, Normalizer.Form.NFKC);
        return CONTROLS.matcher(SPACE.matcher(normalized).replaceAll(" ")).replaceAll("").trim();
    }

    static String shortField(String value) {
        String text = IDENTIFIER.matcher(tidy(value)).replaceAll("•••");
        text = TRAILING.matcher(text).replaceAll("");
        if (text.codePointCount(0, text.length()) > FIELD_LIMIT) {
            return text.substring(0, text.offsetByCodePoints(0, FIELD_LIMIT));
        }
        return text;
    }

    static String shop(String value) {
        return PREFIX.matcher(shortField(value)).replaceFirst("");
    }

    static boolean any(String text, String... tokens) {
        for (String token : tokens) {
            if (text.contains(token)) {
                return true;
            }
        }
        return false;
    }

    static String category(String text) {
        return Categories.category(text);
    }

    /**
     * 支付服务名称不足以证明订单来自同名电商平台。
     */
    static String platform(String original) {
        String text = withoutGateways(original);
        if (text.contains("淘宝闪购")) {
            return "淘宝闪购";
        }
        if (text.contains("美团外卖")) {
            return "美团外卖";
        }
        for (String name : new String[]{"美团", "饿了么", "京东", "拼多多", "淘宝", "天猫", "滴滴", "抖音"}) {
            if (text.contains(name)) {
                return name;
            }
        }
        return "";
    }

    /**
     * 商户和分类识别时去掉容易被误解为消费用途的机构名称。
     */
    static String withoutGateways(String text) {
        return normalizeGateways(text).replace("交通银行", "").replace("京东支付", "").replace("美团支付", "");
    }

    private static String normalizeGateways(String text) {
        return text.replace("美团快捷支付", "美团支付").replace("京东快捷支付", "京东支付");
    }

    static String channel(String original) {
        String text = normalizeGateways(original);
        if (any(text, "微信", "财付通", "零钱通")) {
            return "微信支付";
        }
        for (String name : new String[]{"支付宝", "云闪付", "小米钱包", "京东支付", "美团支付", "银联"}) {
            if (text.contains(name)) {
                return name;
            }
        }
        return "";
    }

    static String bank(String text) {
        if (any(text, "招商银行", "招行", "掌上生活")) {
            return "招商银行";
        }
        if (any(text, "交通银行", "交行", "买单吧")) {
            return "交通银行";
        }
        if (any(text, "广发银行", "广发信用卡", "广发卡", "发现精彩", "广发借记卡", "广发储蓄卡")) {
            return "广发银行";
        }
        return "";
    }

    static String account(String text, String fallback) {
        String issuer = bank(fallback);
        if (issuer.isEmpty()) {
            issuer = bank(text);
        }
        String suffix = suffix(text);
        if (!issuer.isEmpty()) {
            if (any(text, "储蓄卡", "借记卡", "一卡通", "储蓄账户")) {
                return issuer + "储蓄卡" + suffix;
            }
            if (any(text, "信用卡", "贷记卡", "白金卡", "双币卡") || fallback.endsWith("信用卡")) {
                return issuer + "信用卡" + suffix;
            }
            return issuer + suffix;
        }
        for (String label : new String[]{"零钱通", "微信零钱", "余额宝", "支付宝余额", "花呗", "京东白条", "美团月付"}) {
            if (text.contains(label)) {
                return label;
            }
        }
        if (text.equals(CHANGE) || any(text, "方式:零钱", "方式 零钱", "方式: 零钱", "零钱支付", "从零钱扣")) {
            return WECHAT_BALANCE;
        }
        if (text.equals(BALANCE)) {
            return "支付宝余额";
        }
        if (!suffix.isEmpty()) {
            return "银行卡" + suffix;
        }
        return "";
    }

    /**
     * 明确写出的尾号优先于紧跟卡名的四位数字，排除日期和金额。
     */
    private static String suffix(String text) {
        Matcher label = TAIL_LABEL.matcher(text);
        if (label.find()) {
            return " · " + label.group(1);
        }
        Matcher card = LAST.matcher(text);
        return card.find() ? " · " + card.group(1) : "";
    }

    static String tail(String account) {
        Matcher matcher = END.matcher(account);
        return matcher.find() ? matcher.group(1) : "";
    }

    /**
     * 同一笔支付的凭证可能分别写出卡种和尾号。只组合已识别的银行及标准卡名。
     */
    static String fullerAccount(String first, String second) {
        boolean preferSecond = second.length() > first.length();
        String longer = preferSecond ? second : first;
        String other = preferSecond ? first : second;
        if (other.isEmpty() || longer.equals(other)) {
            return longer;
        }
        String issuer = bank(other);
        String digits = tail(longer);
        if (issuer.isEmpty() || digits.isEmpty()) {
            return longer;
        }
        String suffix = " · " + digits;
        boolean untyped = longer.equals(issuer + suffix) || longer.equals("银行卡" + suffix);
        boolean standard = other.equals(issuer) || other.equals(issuer + "信用卡") || other.equals(issuer + "储蓄卡");
        return untyped && standard ? other + suffix : longer;
    }

    static String stamp(String value) {
        try {
            byte[] result = MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));
            StringBuilder out = new StringBuilder();
            for (int i = 0; i < DIGEST_BYTES; i++) {
                out.append(String.format(Locale.ROOT, "%02x", result[i]));
            }
            return out.toString();
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }
}
