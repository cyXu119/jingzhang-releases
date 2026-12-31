package cn.jingzhang.local;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 支付宝可能为同一笔扣款分开发送交易提醒和业务结果。业务结果能说明用途，
 * 普通提醒和银行卡动账只补充付款凭证。两个不同的业务结果不能按同额直接合并。
 *
 * @author Codex
 * @date 2026/12/30
 */
final class ServiceNotice {
    static final String FUND_BASIS = "基金定投扣款通知";
    private static final String SERVICE = PaymentParser.NOTICE_KEY + "service";
    private static final String WALLET = PaymentParser.NOTICE_KEY + "service-wallet";
    private static final long WINDOW = 30_000L;
    private static final long FUND_WINDOW = 60_000L;
    /**
     * 定投结果有时晚于扣款提醒。超过一分钟须有银行和钱包双方佐证。
     */
    private static final long CONFIRMED_FUND_WINDOW = 120_000L;
    private static final Pattern FUND = Pattern.compile("基金定投|定投金额|基金申购确认|基金份额确认");
    private static final Pattern CONFIRMATION = Pattern.compile("[,。 ]*定投受理结果预计将?于\\s*"
        + "\\d{4}[-年]\\d{1,2}[-月]\\d{1,2}日?\\s*确认[。! ]*$");
    private static final String SUCCESS = "基金定投扣款成功(?:消息)?(?:通知|提醒)?";
    private static final String AMOUNT = "(?:本次)?(?:定投|扣款)金额\\s*[为:]?\\s*(?:人民币|¥)?\\s*"
        + "((?:\\d{1,3}(?:,\\d{3})+|\\d{1,10})(?:\\.\\d{1,2})?)\\s*元[。! ]*$";
    private static final Pattern DEBIT = Pattern.compile("^(?:支付宝\\s*)?(?:" + SUCCESS + "[ :,。]*)?"
        + "(?:[您你]的)?基金\\s*([\\p{L}\\d()·& +.\\-]{2,46}?)\\s*定投(?:扣款)?成功[,。! ]+" + AMOUNT);
    private static final Pattern NO_NAME = Pattern.compile("^(?:支付宝\\s*)?" + SUCCESS + "[ :,。!]+" + AMOUNT);
    private static final Pattern SERVICE_PAID = Pattern.compile("续费(?:扣款)?成功|(?:自动续费|连续包[年月季])"
        + ".{0,24}(?:已扣款|扣款成功|扣费成功)|缴费成功|缴纳成功|充值成功|代扣成功");
    private static final Pattern SERVICE_TITLE = Pattern.compile("续费|缴费|缴纳|充值|代扣|扣费");

    private ServiceNotice() {}

    /**
     * 仅去掉已成功扣款后的预计确认日。未来扣款、失败和历史申购确认均不能成为新支出。
     */
    static String removeConfirmation(String text) {
        return CONFIRMATION.matcher(text).replaceFirst("");
    }

    static boolean fundMessage(String text) {
        return FUND.matcher(text).find();
    }

    /**
     * 两个白名单模板都要求扣款成功和唯一的人民币金额。只保存提取出的基金名。
     */
    static Entry fund(String text, long time, String key) {
        if (Facts.any(text, "失败", "申购确认", "份额确认", "未成功", "撤销", "退款", "取消", "待扣", "预告")) {
            return null;
        }
        Matcher debit = DEBIT.matcher(text);
        String product = "";
        String amount;
        if (debit.matches()) {
            product = debit.group(1).trim();
            amount = debit.group(2);
        } else {
            Matcher simple = NO_NAME.matcher(text);
            if (!simple.matches()) {
                return null;
            }
            amount = simple.group(1);
        }
        Long cents = Money.parse(amount);
        if (cents == null || time <= 0) {
            return null;
        }
        Entry row = new Entry();
        row.setKind(Entry.Kind.TRANSFER);
        row.setTime(time);
        row.setCents(cents);
        row.setChannel(Source.ALIPAY.label());
        row.sources().add(Source.ALIPAY);
        row.details().investment();
        row.details().setProduct(product, FUND_BASIS);
        row.details().classify("", FUND_BASIS);
        remember(row, key);
        row.signatures().add("event:" + Facts.stamp(Source.ALIPAY + "|" + key + "|" + time + "|" + text));
        return row;
    }

    static boolean paidService(String text) {
        return SERVICE_PAID.matcher(text).find() && Facts.any(text, "话费", "电费", "燃气费", "水费", "宽带",
            "物业费", "自动续费", "会员续费", "会员自动续费", "连续包月", "连续包年", "连续包季");
    }

    /**
     * 仅把专门的业务通知和普通交易提醒配对。单纯带有商品说明的两次付款仍分开记。
     */
    static void mark(Entry row, String title, String key) {
        if (!row.posted() || row.getKind() != Entry.Kind.EXPENSE) {
            return;
        }
        if (row.needsCategory() || Book.protectedRow(row)) {
            return;
        }
        if (SERVICE_TITLE.matcher(title).find()) {
            remember(row, key);
        }
    }

    /**
     * 同一条业务通知可能先展示摘要，再展开全文。通知键还会复用，须同时核对时间、金额和类型。
     */
    private static void remember(Entry row, String key) {
        row.signatures().add(SERVICE);
        if (key != null && !key.isEmpty()) {
            String identity = key + "|" + row.getTime() + "|" + row.getCents() + "|" + row.getKind();
            row.signatures().add("event:service:" + Facts.stamp(identity));
        }
    }

    static boolean present(Entry row) {
        return row.signatures().contains(SERVICE);
    }

    /**
     * 同一业务凭证只接收一次普通钱包提醒和一次同渠道银行动账。
     * 商户、订单、支付账户有冲突时不以金额和时间覆盖原记录。
     */
    static boolean matches(Entry first, Entry second) {
        if (present(first) == present(second)) {
            return false;
        }
        Entry proof = present(first) ? first : second;
        Entry payment = proof == first ? second : first;
        if (!proof.posted() || !payment.posted()) {
            return false;
        }
        if (payment.getKind() != Entry.Kind.EXPENSE || !payment.getPlatform().isEmpty()) {
            return false;
        }
        long window = proof.investment() ? fundWindow(payment) : WINDOW;
        if (Math.abs(first.getTime() - second.getTime()) > window || !first.getCents().equals(second.getCents())) {
            return false;
        }
        if (!Source.ALIPAY.label().equals(payment.getChannel()) || Book.conflictingPayment(first, second)) {
            return false;
        }
        if (Book.hasReference(first) && Book.hasReference(second)) {
            return false;
        }
        boolean wallet = payment.sources().contains(Source.ALIPAY);
        boolean bank = bankNotice(payment);
        if (!bank && !wallet) {
            return false;
        }
        if (wallet && proof.signatures().contains(WALLET)) {
            return false;
        }
        if (bank && bankNotice(proof)) {
            return false;
        }
        if (payment.from(Source.Family.ORDER) || payment.from(Source.Family.BILL)) {
            return false;
        }
        // 已经手选用途时仍要识别可能的重复凭证，由账本转入核对，不能重复入账。
        return payment.details().product().isEmpty() && Categories.merchantKey(payment.getMerchant()).isEmpty()
            && (payment.needsCategory() || payment.details().hasPersonalDetails())
            && payment.getForeign() == null && payment.getFunding() == null;
    }

    private static long fundWindow(Entry payment) {
        boolean corroborated = payment.sources().contains(Source.ALIPAY) && bankNotice(payment);
        return corroborated ? CONFIRMED_FUND_WINDOW : FUND_WINDOW;
    }

    /**
     * 同额扣款已证实是定投时，不再把另有交易单号和商户的独立付款留在待核对。
     */
    static boolean separatePurchase(Entry fund, Entry purchase) {
        if (!bankNotice(fund) || !fund.getId().equals(purchase.getRelated())) {
            return false;
        }
        boolean individual = purchase.sources().size() == 1 && purchase.sources().contains(Source.ALIPAY);
        boolean identified = Book.hasReference(purchase) && !Categories.merchantKey(purchase.getMerchant()).isEmpty();
        return individual && identified && !present(purchase) && Book.POSSIBLE_DUPLICATE.equals(purchase.getReview());
    }

    private static boolean bankNotice(Entry row) {
        return row.from(Source.Family.BANK) || row.from(Source.Family.MESSAGE);
    }

    /**
     * 保留原账编号、账号和时间。用户修订过的用途不由晚到的通知重写。
     */
    static Entry join(Entry first, Entry second) {
        Entry proof = present(first) ? first : second;
        Entry payment = proof == first ? second : first;
        Entry result = first.copy();
        result.sources().addAll(second.sources());
        result.signatures().addAll(second.signatures());
        if (payment.sources().contains(Source.ALIPAY)) {
            result.signatures().add(WALLET);
        }
        result.setAccount(Facts.fullerAccount(first.getAccount(), second.getAccount()));
        if (proof == second) {
            result.setKind(proof.getKind());
            result.details().supplement(result, proof);
            if (proof.investment()) {
                result.details().investment();
            }
            if (!proof.getMerchant().isEmpty()) {
                result.setMerchant(proof.getMerchant());
                result.details().copyMerchantSource(proof.details());
            }
            result.setPlatform(proof.getPlatform());
            Categories.assign(result, Categories.path(proof), proof.details().basis());
        }
        return result;
    }
}
