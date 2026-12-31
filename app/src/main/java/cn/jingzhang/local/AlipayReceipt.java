package cn.jingzhang.local;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 只解析付款成功标题到交易方式之间的收据。后方的广告、奖励和券后价不参与记账。
 */
final class AlipayReceipt {
    private static final int LIMIT = 96;
    private static final int MAX_CHARS = 6144;
    private static final int MIN_SHOP = 2;
    private static final int METHOD_LIMIT = 10;
    private static final String NUMBER = "(?:\\d{1,3}(?:,\\d{3})+|\\d{1,8})";
    private static final String PRICE = "(?:(?:¥|人民币)\\s*" + NUMBER + "(?:\\.\\d{1,2})?\\s*元?|"
        + NUMBER + "(?:\\.\\d{1,2})?\\s*元|" + NUMBER + "\\.\\d{2})";
    private static final Pattern SEPARATOR = Pattern.compile("[\\r\\n，;；|]+|(?<!\\d),|,(?!\\d)");
    private static final Pattern SPACE = Pattern.compile(" +");
    private static final Pattern PACKED = Pattern.compile("(?:^| )(?:" + AlipayMarkers.SUCCESS
        + ")(?= |:|¥|人民币).* (?:" + AlipayMarkers.METHOD + ")");
    private static final Pattern TITLE = Pattern.compile("^(?:" + AlipayMarkers.SUCCESS + ")\\s*:?\\s*(.*)$");
    private static final Pattern METHOD = Pattern.compile("^(?:" + AlipayMarkers.METHOD + ")\\s*:?\\s*(.*)$");
    private static final Pattern PAID = Pattern.compile("^(?:实际支付|实付金额|实付|付款金额|支付金额)\\s*:?\\s*(.*)$");
    private static final Pattern CASH = Pattern.compile("^" + PRICE + "$");
    private static final Pattern ORIGINAL = Pattern.compile("^(.*?)(?:\\s*[: ]?\\s*)([¥]|人民币)("
        + NUMBER + "(?:\\.\\d{1,2})?元?)$");
    private static final Pattern OFFER = Pattern.compile("^(?:碰一[下碰](?:支付)?|支付|商家|平台|支付宝|红包)?"
        + "(?:立减|优惠金额|优惠|抵扣|减免|已省)\\s*:?\\s*(.*)$");
    private static final Pattern SHOP = Pattern.compile("^(?:商户名称|商户全称|商家名称|收款方|商户|商家|门店)\\s*:?\\s*(.*)$");
    private static final Pattern PRIVATE = Pattern.compile("https?://|\\d{5,}|[¥$@]|余额|单号|密码|电话|转出|尾号|银行卡|"
        + "信用卡|储蓄卡|付款|立减|优惠|金额|原价|总价|实付|能量|葵花籽|领取|红包|券后|下一单|首页|参与|积分|倒计时");
    private static final Pattern STORE = Pattern.compile("店|超市|便利|商行|商场|餐厅|饭馆|小吃|茶饮|咖啡|商贸|公司|药房|市场|加油站");
    private static final Pattern PLAIN = Pattern.compile("^" + NUMBER + "(?:\\.\\d{0,2})?元?$");
    private static final Pattern WHOLE = Pattern.compile("^-?(?:¥|人民币)?\\s*" + NUMBER + "$");
    private static final Pattern FRACTION = Pattern.compile("^\\d{1,2}元?$");
    private static final Pattern CARD_TAIL = Pattern.compile(
        "^(?:\\((?:尾号)?\\s*\\d{4}\\)|(?:尾号|\\*{2,}|·)\\s*\\d{4})$");
    private static final Pattern GRAMS = Pattern.compile("^(?:\\d+\\s*(?:g|克)|图标|按钮|完成|回首页|返回首页)$");

    private AlipayReceipt() {}

    static Entry parse(List<String> raw, long time, String token) {
        List<String> lines = clean(raw);
        int title = unique(lines, TITLE);
        int method = unique(lines, METHOD);
        if (title < 0 || method <= title) {
            return null;
        }
        String payment = paymentText(lines, method);
        if (Money.foreign(payment) || !paymentMethod(payment)) {
            return null;
        }
        List<String> receipt = new ArrayList<>(lines.subList(title, method));
        String first = value(receipt.remove(0), TITLE);
        if (!first.isEmpty()) {
            receipt.add(0, first);
        }
        if (receipt.isEmpty() || Money.foreign(String.join(" ", receipt))) {
            return null;
        }
        boolean labeled = PAID.matcher(receipt.get(0)).matches();
        Long cents = paid(receipt);
        if (cents == null) {
            return null;
        }
        Purchase purchase = new Purchase(cents);
        if (!purchase.check(receipt, labeled)) {
            return null;
        }
        Entry row = new Entry();
        row.setKind(Entry.Kind.EXPENSE);
        row.setCents(cents);
        row.setTime(time);
        row.setChannel(Source.ALIPAY.label());
        row.setAccount(Facts.account(payment, ""));
        row.setMerchant(purchase.shop);
        row.setPlatform(Facts.platform(purchase.shop));
        if (!purchase.shop.isEmpty()) {
            row.details().setMerchantSource(Source.ALIPAY_PAGE.label());
        }
        row.details().prices(row, purchase.original, purchase.discount);
        row.details().readReceipt(receipt, Source.ALIPAY_PAGE);
        row.details().readScene(String.join(" ", receipt));
        Categories.infer(row, "", "");
        row.sources().add(Source.ALIPAY_PAGE);
        row.signatures().add("proof:" + Facts.stamp(Source.ALIPAY_PAGE + "|" + token));
        Funding.read(row, payment, true);
        return row;
    }

    /**
     * 不能从整页找第一个数字。成功标题后只允许实付标签和金额，缺失时不回退到商品原价。
     */
    private static Long paid(List<String> receipt) {
        String first = receipt.remove(0);
        Matcher label = PAID.matcher(first);
        if (label.matches()) {
            first = label.group(1);
            if (first.isEmpty() && !receipt.isEmpty()) {
                first = receipt.remove(0);
            }
        }
        return cash(first);
    }

    private static boolean paymentMethod(String method) {
        if (Facts.any(method, "去领取", "奖励", "优惠", "积分", "广告", "葵花籽", "下一单", "券后", "推荐")) {
            return false;
        }
        return Facts.any(method, "余额宝", "余额", "花呗", "银行卡", "借记卡", "储蓄卡", "信用卡", "贷记卡", "银行",
            "亲情卡", "亲密付", "小荷包", "网商贷", "组合支付", "组合付款", "混合支付", "组合扣款", "联合支付", "信用购", "零钱", "红包抵扣");
    }

    /**
     * 组合支付的卡片、金额和余额宝可能分成多个控件。只接续能明确归入付款方式的字段。
     */
    private static String paymentText(List<String> lines, int method) {
        String first = value(lines.get(method), METHOD);
        int i = method + 1;
        if (first.isEmpty() && i < lines.size()) {
            first = lines.get(i++);
        }
        if (!paymentMethod(first)) {
            return first;
        }
        int next = i;
        StringBuilder payment = new StringBuilder(first);
        int end = Math.min(lines.size(), method + METHOD_LIMIT);
        for (; i < end; i++) {
            String part = lines.get(i);
            boolean delimiter = "+".equals(part) || "&".equals(part);
            boolean component = delimiter || CASH.matcher(part).matches() || CARD_TAIL.matcher(part).matches();
            if (!component && !paymentMethod(part)) {
                break;
            }
            payment.append(' ').append(part);
        }
        String methods = payment.toString();
        if (Funding.combination(methods)) {
            return methods;
        }
        // 单卡付款也可能把尾号放在下一个控件里。其余文字不属于本次付款方式。
        boolean hasTail = next < end && CARD_TAIL.matcher(lines.get(next)).matches();
        if (hasTail && !Facts.bank(first).isEmpty()) {
            return first + " " + lines.get(next);
        }
        return first;
    }

    private static Long cash(String value) {
        return CASH.matcher(value).matches() ? Money.parse(value) : null;
    }

    private static String value(String line, Pattern pattern) {
        Matcher match = pattern.matcher(line);
        return match.matches() ? match.group(1).trim() : "";
    }

    private static String field(List<String> lines, int index, Pattern pattern) {
        String part = value(lines.get(index), pattern);
        if (part.isEmpty() && index + 1 < lines.size()) {
            return lines.get(index + 1);
        }
        return part;
    }

    private static int unique(List<String> lines, Pattern pattern) {
        int found = -1;
        for (int i = 0; i < lines.size(); i++) {
            if (pattern.matcher(lines.get(i)).matches()) {
                if (found >= 0) {
                    return -1;
                }
                found = i;
            }
        }
        return found;
    }

    private static List<String> clean(List<String> raw) {
        AlipayMarkers markers = new AlipayMarkers();
        List<String> lines = new ArrayList<>();
        int length = 0;
        for (String label : raw) {
            if (label == null || label.isEmpty()) {
                continue;
            }
            length += label.length();
            markers.check(label);
            if (length > MAX_CHARS || markers.rejected()) {
                return Collections.emptyList();
            }
            for (String part : SEPARATOR.split(label)) {
                String line = Facts.tidy(part).replace('−', '-').replace('￥', '¥');
                if (PACKED.matcher(line).find()) {
                    // 有些控件只提供一整行收据描述。仅在成功标题和交易方式同时存在时拆开。
                    for (String word : SPACE.split(line)) {
                        append(lines, word);
                    }
                } else {
                    append(lines, line);
                }
                if (lines.size() > LIMIT) {
                    return Collections.emptyList();
                }
            }
        }
        return markers.matches() ? lines : Collections.emptyList();
    }

    private static void append(List<String> lines, String part) {
        int last = lines.size() - 1;
        String prev = last < 0 ? "" : lines.get(last);
        if (part.isEmpty() || GRAMS.matcher(part).matches()) {
            return;
        }
        if (part.equals(prev) && !CASH.matcher(part).matches()) {
            return;
        }
        boolean title = "成功".equals(part) && ("支付".equals(prev) || "付款".equals(prev));
        boolean unit = "¥".equals(prev) || "-¥".equals(prev) || "人民币".equals(prev);
        boolean negative = "-".equals(prev) && part.startsWith("¥");
        boolean currency = unit && PLAIN.matcher(part).matches();
        boolean joined = title || negative;
        boolean amount = currency || decimal(prev, part);
        if (joined || amount) {
            lines.set(last, prev + part);
        } else {
            lines.add(part);
        }
    }

    private static boolean decimal(String previous, String part) {
        if (part.startsWith(".")) {
            return WHOLE.matcher(previous).matches();
        }
        if (!previous.endsWith(".") || !FRACTION.matcher(part).matches()) {
            return false;
        }
        return WHOLE.matcher(previous.substring(0, previous.length() - 1)).matches();
    }

    /**
     * 有明细时按分核对原价和优惠。它们只能校验实付，不能替代实付。
     */
    private static final class Purchase {
        private final long paid;
        private String shop = "";
        private Long original;
        private long discount;

        private Purchase(long paid) {
            this.paid = paid;
        }

        private boolean check(List<String> lines, boolean labeled) {
            for (int i = 0; i < lines.size(); i++) {
                String item = lines.get(i);
                Matcher offer = OFFER.matcher(item);
                if (offer.matches()) {
                    String cut = offer.group(1);
                    if (cut.isEmpty() && i + 1 < lines.size()) {
                        cut = lines.get(++i);
                    }
                    Long cents = cash(cut.startsWith("-") ? cut.substring(1).trim() : cut);
                    if (cents == null) {
                        return false;
                    }
                    discount += cents;
                } else if (!line(lines, i)) {
                    return false;
                }
            }
            if (original == null) {
                // 只有一笔无标注的金额和立减时，无法区分实付与原价。
                return discount == 0 || labeled;
            }
            return original == paid + discount;
        }

        private boolean line(List<String> lines, int i) {
            String item = lines.get(i);
            Matcher gross = ORIGINAL.matcher(item);
            boolean price = gross.matches();
            if (price || CASH.matcher(item).matches()) {
                String name = price ? gross.group(1).trim() : "";
                if (original != null || name.endsWith("-")) {
                    return false;
                }
                original = price ? Money.parse(gross.group(3)) : cash(item);
                if (!name.isEmpty()) {
                    store(name);
                } else if (i > 0 && shop.isEmpty()) {
                    store(lines.get(i - 1));
                }
                return original != null;
            }
            if (item.startsWith(".") || PLAIN.matcher(item).matches()) {
                return false;
            }
            boolean unexpected = item.startsWith("-") || item.contains("¥");
            if (unexpected || PAID.matcher(item).matches()) {
                return false;
            }
            if (SHOP.matcher(item).matches()) {
                store(field(lines, i, SHOP));
            } else if (!PurchaseDetails.productLine(lines, i) && STORE.matcher(item).find()) {
                store(item);
            }
            return true;
        }

        private void store(String candidate) {
            if (candidate.length() < MIN_SHOP || candidate.length() > Facts.FIELD_LIMIT) {
                return;
            }
            if (PRIVATE.matcher(candidate).find() || CASH.matcher(candidate).matches()) {
                return;
            }
            if (shop.isEmpty() && !SHOP.matcher(candidate).matches()) {
                shop = Facts.shop(candidate);
            }
        }
    }
}
