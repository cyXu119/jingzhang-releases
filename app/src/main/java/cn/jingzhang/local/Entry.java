package cn.jingzhang.local;

import java.util.LinkedHashSet;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/**
 * 一笔资金变动可由多个支付渠道共同证明。
 */
final class Entry {
    enum Kind {
        /**
         * 购买商品或服务。
         */
        EXPENSE("支出"),
        /**
         * 退款到账，按到账日冲减实际支出。
         */
        REFUND("退款"),
        /**
         * 还款、充值或转账，不计入消费。
         */
        TRANSFER("转账"),
        /**
         * 已确认到账的收款。
         */
        INCOME("收入");

        private final String caption;

        Kind(String caption) {
            this.caption = caption;
        }

        String caption() {
            return caption;
        }
    }

    /**
     * 本机账目编号。
     */
    private String id = UUID.randomUUID().toString();

    /**
     * 交易时间，单位为毫秒。
     */
    private Long time = System.currentTimeMillis();

    /**
     * 人民币分。未获得实付金额时留空，不能计入收支。
     */
    private Long cents = null;

    /**
     * 银行原币金额及本次折算依据。人民币交易不含此项。
     */
    private ForeignAmount foreign;

    /**
     * 资金变动类型。
     */
    private Kind kind = Kind.EXPENSE;

    /**
     * 商户名称。早期版本可能含有用户填写的说明。
     */
    private String merchant = "";

    /**
     * 消费分类。
     */
    private String category = Facts.OTHER;

    /**
     * 交易事实、分类依据与个人备注各自独立，旧账缺失的细节留空。
     */
    private PurchaseDetails details = new PurchaseDetails();

    /**
     * 下单平台。
     */
    private String platform = "";

    /**
     * 支付渠道。
     */
    private String channel = "";

    /**
     * 资金账户简称，最多保留卡号后四位。
     */
    private String account = "";

    /**
     * 非空表示待核对，不计入统计。
     */
    private String review = "";

    /**
     * 可能重复时指向候选账目，退款确认后指向原消费。
     */
    private String related = "";

    /**
     * 用户是否确认或修订过交易金额、时间、商户或支付身份，旧账沿用先前的保护标记。
     */
    private Boolean edited = false;

    /**
     * 已移除记录只保留重放识别码。被明细替代的银行总额保留原凭证，供拆分恢复。
     */
    private Boolean ignored = false;

    /**
     * 两条支付宝明细共同对应的银行扣款编号。未合并时为空。
     */
    private String debitId = "";

    /**
     * 可选的组合支付明细，旧版账目不含此字段。
     */
    private Funding funding;

    /**
     * 用户明确选择分开记的银行卡记录，不再重复建议合并。
     */
    private final Set<String> separateParts = new LinkedHashSet<>();

    private final Set<Source> sources = new LinkedHashSet<>();
    private final Set<String> signatures = new LinkedHashSet<>();

    Entry copy() {
        Entry result = new Entry();
        result.id = id;
        result.time = time;
        result.cents = cents;
        result.foreign = foreign;
        result.kind = kind;
        result.merchant = merchant;
        result.category = category;
        result.details = details.copy();
        result.platform = platform;
        result.channel = channel;
        result.account = account;
        result.review = review;
        result.related = related;
        result.edited = edited;
        result.ignored = ignored;
        result.debitId = debitId;
        result.funding = funding;
        result.separateParts.addAll(separateParts);
        result.sources.addAll(sources);
        result.signatures.addAll(signatures);
        return result;
    }

    String getDebitId() {
        return debitId;
    }

    void setDebitId(String value) {
        debitId = value;
    }

    Funding getFunding() {
        return funding;
    }

    void setFunding(Funding value) {
        funding = value;
    }

    Set<String> separateParts() {
        return separateParts;
    }

    boolean pending() {
        return cents == null || !review.isEmpty();
    }

    boolean posted() {
        return !ignored && !pending();
    }

    boolean awaitingRate() {
        return foreign != null && cents == null && ForeignAmount.WAITING.equals(review);
    }

    /**
     * 只有缺少金额的普通消费和退款通知可以等后续凭证。状态、币种和组合支付有疑问时仍需核对。
     */
    boolean awaitingAmount() {
        if (cents != null || !related.isEmpty()) {
            return false;
        }
        boolean manual = ignored || edited;
        boolean special = foreign != null || funding != null;
        if (manual || special) {
            return false;
        }
        boolean purchase = kind == Kind.EXPENSE || kind == Kind.REFUND;
        boolean missing = PaymentParser.MISSING_AMOUNT.equals(review) || PaymentParser.MISSING_REFUND.equals(review);
        return purchase && missing && fromNotification() && !details.hasPersonalDetails();
    }

    /**
     * 首页只提示需要人判断的记录，等待汇率或完整通知的项目另列。
     */
    boolean needsReview() {
        return !ignored && pending() && !awaitingRate() && !awaitingAmount();
    }

    boolean estimated() {
        return foreign != null && foreign.rate() != null;
    }

    ForeignAmount getForeign() {
        return foreign;
    }

    void setForeign(ForeignAmount value) {
        foreign = value;
    }

    long expense() {
        if (!posted()) {
            return 0;
        }
        if (kind == Kind.REFUND) {
            return -cents;
        }
        return kind == Kind.EXPENSE ? cents : 0;
    }

    boolean fromNotification() {
        return from(Source.Family.WALLET) || from(Source.Family.BANK)
            || from(Source.Family.MESSAGE) || from(Source.Family.ORDER);
    }

    boolean from(Source.Family family) {
        for (Source source : sources) {
            if (source.family() == family) {
                return true;
            }
        }
        return false;
    }

    String sourceNames() {
        Set<String> names = new LinkedHashSet<>();
        for (Source source : sources) {
            names.add(source.label());
        }
        return String.join("、", names);
    }

    Set<Source> sources() {
        return sources;
    }

    Set<String> signatures() {
        return signatures;
    }

    String getId() {
        return id;
    }

    void setId(String value) {
        id = value;
    }

    Long getTime() {
        return time;
    }

    void setTime(Long value) {
        time = value;
    }

    Long getCents() {
        return cents;
    }

    void setCents(Long value) {
        cents = value;
    }

    Kind getKind() {
        return kind;
    }

    void setKind(Kind value) {
        kind = value;
        if (kind != Kind.TRANSFER) {
            details.clearInvestment();
        }
    }

    boolean investment() {
        return kind == Kind.TRANSFER && PurchaseDetails.INVESTMENT.equals(details.scene());
    }

    String getMerchant() {
        return merchant;
    }

    void setMerchant(String value) {
        merchant = value;
    }

    String getCategory() {
        return category;
    }

    /**
     * 编辑时只修改副本中的消费详情。
     */
    PurchaseDetails details() {
        return details;
    }

    /**
     * 缺少分类不影响已入账金额。主动选了其他类的消费无需重复提醒。
     */
    boolean needsCategory() {
        boolean expense = posted() && kind == Kind.EXPENSE;
        return expense && Facts.OTHER.equals(category) && details.unclassified();
    }

    /**
     * 单独修改分类、用途和备注不锁定结算额。用户明确核对过的交易事实继续受保护。
     */
    void protectEdits(Entry before) {
        if (before == null || !before.time.equals(time)) {
            details.setTimeBasis(PurchaseDetails.USER);
            edited = true;
            return;
        }
        boolean terms = kind != before.kind || !Objects.equals(cents, before.cents)
            || estimated() != before.estimated() || !review.equals(before.review);
        boolean identity = !merchant.equals(before.merchant) || !channel.equals(before.channel)
            || !account.equals(before.account);
        boolean purpose = investment() != before.investment();
        edited = before.edited || terms || identity || purpose;
    }

    /**
     * 支付通知的到达时间可能与消费时间有偏差，分析时保留时间来源。
     */
    String timeBasis() {
        if (!details.timeBasis().isEmpty()) {
            return details.timeBasis();
        }
        if (from(Source.Family.BILL)) {
            return PurchaseDetails.BILL_TIME;
        }
        if (from(Source.Family.MANUAL)) {
            return PurchaseDetails.USER;
        }
        if (from(Source.Family.RECEIPT)) {
            return "支付页或识别时间";
        }
        return fromNotification() ? "通知时间" : "来源未知";
    }

    void setCategory(String value) {
        category = value;
    }

    String getPlatform() {
        return platform;
    }

    void setPlatform(String value) {
        platform = value;
    }

    String getChannel() {
        return channel;
    }

    void setChannel(String value) {
        channel = value;
    }

    String getAccount() {
        return account;
    }

    void setAccount(String value) {
        account = value;
    }

    String getReview() {
        return review;
    }

    void setReview(String value) {
        review = value;
    }

    String getRelated() {
        return related;
    }

    void setRelated(String value) {
        related = value;
    }

    Boolean getEdited() {
        return edited;
    }

    void setEdited(Boolean value) {
        edited = value;
    }

    Boolean getIgnored() {
        return ignored;
    }

    void setIgnored(Boolean value) {
        ignored = value;
    }
}
