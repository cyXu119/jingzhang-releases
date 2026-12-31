package cn.jingzhang.local;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 解析明确的交易结果。金额或状态不足时绝不猜测应付金额。
 */
final class PaymentParser {
    static final String MISSING_AMOUNT = "未能确定实付金额";
    static final String WAITING_REVERSAL = "等待核对已撤销的原付款";
    static final String MISSING_REFUND = "未能确定本次退款金额";
    static final String SETTLEMENT_KEY = "settlement:";
    static final String NOTICE_KEY = "notice:";
    private static final String INCOMPLETE_NOTICE = NOTICE_KEY + "open:";
    private static final String PARENT_PAYMENT = NOTICE_KEY + "refund-parent:";
    private static final String POSSIBLE_PARENT = NOTICE_KEY + "original-number:";
    private static final String COMPLETE_NOTICE = NOTICE_KEY + "paid:";
    private static final int MAX_NOTICE_LENGTH = 1200;
    private static final String REVERSED = "撤销";
    private static final String BANK_TITLE = "招商银行|招商银行信用卡|招商银行信用卡中心|招行信用卡|交通银行|"
        + "交通银行信用卡|交通银行信用卡买单吧|交通银行微银行|广发银行|广发信用卡|广发银行信用卡";
    private static final Pattern SMS_SENDER = Pattern.compile("^(?:" + BANK_TITLE + ")$");
    private static final Pattern REJECT = Pattern.compile("验证码|动态码|动态口令|安全码|校验码|密码|开户|授信|"
        + "支付失败|交易失败|扣款失败|未成功|付款失败|扣费失败|交易未通过|交易拒绝|未通过审核|"
        + "余额不足|还款失败|预授权(?!完成)|冻结|解冻|取消支付|取消订单|已取消|支付取消|拒绝交易|"
        + "交易未成功|未支付|未付款|支付未完成|未扣款|未扣费|尚未支付|未消费|消费失败|消费未成功|交易被拒|"
        + "待支付|待付款|待还款|预约还款|还款日|最低还款|还款提醒|还款计划|还款中|"
        + "退款申请|申请退款|退款处理中|退款中|冲正失败|冲正处理中|申请冲正|冲正申请|预计.{0,10}退|退款失败|发起退款|退款审核|"
        + "账单日|账单已出|已出账|本期账单|需还款|即将扣|将于|预计扣|预计支付|支付中|待扣款|"
        + "点击支付|确认支付|去付款|去支付|付款码(?!支付成功|付款成功|扣款成功)|请付款|请支付|领取|优惠券到账|"
        + "预计实付|预估实付|到手价|券后价|券后实付|预计可省|支付立减|首单立减|下单立减|仅需支付|"
        + "收款请求|请求付款|发起收款|等待收款|待收款|申请已提交|等待支付|等待付款|待入账|"
        + "有机会|满\\d+(?:\\.\\d+)?元?减|抽奖|最高可|消费达标|笔笔返|开通提醒|快递|已送达|"
        + "正在配送|已发货|骑手已|取餐码|交易查询|本月累计|交易汇总|开通自动续费|免密支付已开通");
    private static final Pattern SPEND = Pattern.compile("支付成功|付款成功|交易成功|扣款成功|扣费成功|预授权完成|"
        + "消费成功|完成支付|支付完成|付款完成|成功支付|成功付款|已扣款|已付款|已支付|已扣费|实际支付|实付|"
        + "缴纳成功|缴费成功|充值成功|续费成功|"
        + "已支出|自动扣款成功|向.{1,36}付款|你有一笔.{0,20}支出|支付凭证|付款凭证|"
        + "已从.{1,24}扣除|扣款金额|扣费金额|付款金额|支出金额|消费金额|"
        + "(?:消费|扣款|扣费|支付|支出|付款|代扣|刷卡|交易金额)\\s*(?:了|人民币|金额|CNY|为|共|:|¥|\\s)*"
        + "\\d[\\d,.]*(?:元|\\.\\d{1,2})");
    private static final Pattern BANK_SPEND = Pattern.compile("消费提醒|消费通知|借记卡支出|账户支出|资金支出|"
        + "消费人民币|卡消费|网上消费|快捷消费|快捷支付|消费支出|POS消费|代扣|扣款通知|刷卡消费|发生一笔消费|"
        + "信用卡动账|信用卡交易提醒|消费交易|发生消费|支出提醒|支出通知|扣款提醒|消费扣款");
    private static final Pattern ONLINE = Pattern.compile("(?:网上|网络|线上|境外)交\\s*易(?:金额)?[为:\\s]*"
        + "(?=人民币|CNY|[¥\\d]|美元|美金|US\\$|[A-Z]{3}\\s*\\d|港币|港元|欧元|日元|英镑|澳元|加元|新加坡元|韩元|泰铢)",
        Pattern.CASE_INSENSITIVE);
    private static final Pattern NOT_CHARGED = Pattern.compile("未完成|未通过|拒绝|被拒|禁止|不成功|未扣|失败|"
        + "已关闭|已拦截|限额调整|交易限额|交易验证|交易密码|开通网上|预约交易|授权码|待确认交易|交易申请|被取消|交易取消");
    private static final Pattern ONLINE_SPLIT = Pattern.compile("(网上|网络|线上|境外)交\\s+易");
    private static final Pattern PROMOTION = Pattern.compile("(?:付款|支付)成功后|预计付款|下单实付|下次支付|"
        + "完成支付后|仅限首单|满额立减|优惠后仅需");
    private static final Pattern REFUND = Pattern.compile("退款成功|退款到账|到账退款|退款已到账|退款入账|退回成功|退款已完成|"
        + "退款通知|已退款|已退回|退货入账|退货人民币|已退还|消费撤销|交易撤销|冲正成功|原路退回|"
        + "已原路退还|本次退款|实际退款|实退金额|"
        + "(?:退款|已退|退回)(?:金额|人民币|到账|:|\\s|¥)*\\d[\\d,.]*(?:元|\\.\\d{1,2})");
    private static final Pattern CANCELED_ORDER = Pattern.compile("订单已取消|已取消订单|取消订单");
    private static final Pattern COMPLETED_REFUND = Pattern.compile("退款成功|退款已?到账|退款入账|已原路退回|已退款至");
    private static final Pattern PENDING_REFUND = Pattern.compile("预计.{0,20}到账|等待到账|待到账|尚未到账|未到账|"
        + "退款申请完成|退款已完成审核|待退款|待退回|退回中|退回失败|退还失败|退款(?:已)?(?:发起|受理|提交|处理中|关闭|被拒)|"
        + "正在处理中|等待.{0,8}处理|待银行处理|退款.{0,15}处理中|"
        + "(?:将|等待|正在).{0,15}(?:退回|退款|退还|到账)");
    private static final Pattern REPAY = Pattern.compile("还款成功|已还款|还款入账|还款到账|还款扣款|已为您还款|"
        + "还信用卡|信用卡还款|自动还款|花呗还款|白条还款|月付还款|还款已到账|(?:还款|还入)(?:金额|人民币|:|\\s|¥)*\\d");
    private static final Pattern TRANSFER = Pattern.compile("转账成功|转账到账|转入|转出|转账给|转账收款|"
        + "提现成功|零钱充值|充值到零钱|余额充值|充值到余额|转至银行卡|取现|取款|汇款成功");
    private static final Pattern INCOME = Pattern.compile("收款成功|收款到账|已收款|向你付款|向您付款|"
        + "工资到账|工资入账|代发工资|收入人民币|收入金额|收款人民币|收到付款|商家收款");
    private static final Pattern OFFICIAL = Pattern.compile("^(?:\\[\\d+条])?\\s*(?:微信支付|微信支付凭证|"
        + "微信收款助手|微信支付商家助手|" + BANK_TITLE + ")(?:\\s*[:：].*|\\s*\\(\\d+\\))?$");
    private static final Pattern MERCHANT = Pattern.compile("(?:商户名称|商户全称|交易商户|交易对象|收款方|对方名称|"
        + "商家名称|商户|商家|门店|商店|交易对方|消费地点)\\s*[:：为]?\\s*"
        + "([^，,。;；|【】<>\\n]{1,50}?)"
        + "(?=\\s*(?:[，,。;；|【】<>]|支付方式|付款方式|交易金额|金额|实付|扣款|交易时间|"
        + "支付成功|消费人民币|支付人民币|余额|点击|可用|详情|订单|商品说明|商品名称|商品详情|商品信息|商品:|¥|\\d+\\.\\d+元)|$)");
    private static final Pattern AT = Pattern.compile("(?:向|在|于)\\s*([^,，。:;；\\d¥]{2,23}?)"
        + "\\s*(?:消费|付款|支付|完成交易|刷卡)");
    private static final String IDENTIFIER = "\\s*[:#]?\\s*([A-Za-z0-9_-]{9,72})(?![A-Za-z0-9_-])";
    private static final Pattern REVERSAL = Pattern.compile("^(?:微信支付|支付宝|交易提醒|交易撤销通知)?\\s*"
        + "(?:支付|付款|交易|消费)(?:已撤销|撤销成功)[, 。:]+原(?:付款|支付|交易)金额[ :]*"
        + "(?:人民币|¥)?(\\d{1,8}\\.\\d{2})元?[, 。]+(?:原)?(?:交易单号|支付单号)" + IDENTIFIER + "[。! ]*$");
    private static final Pattern REFUND_ID = Pattern.compile("(?:退款单号|退款流水号|退款交易号|退款订单号)" + IDENTIFIER);
    private static final Pattern PARENT = Pattern.compile("原(?:支付|订单|交易|支付宝交易|微信支付)(?:单号|号)"
        + IDENTIFIER);
    private static final Pattern ORDER = Pattern.compile("(?<!原)(?:支付单号|交易单号|交易订单号|转账单号|支付宝交易号|"
        + "微信支付单号)" + IDENTIFIER);
    private static final Pattern SENSITIVE = Pattern.compile("https?://|\\d{7,}|密码|验证码|安全码|开卡|请点击|点此|"
        + "^(?:刷卡|支付|消费|扣款)(?:人民币|[A-Za-z]{3}|美元|¥|\\d)");
    private static final Pattern BANK_NUMBER = Pattern.compile("^(?:\\+?86)?(?:95555|1065\\d{0,4}95555|"
        + "1065\\d{0,4}95559|95559|95508|4008009888|4008205555|95555\\d{1,6})$");
    private static final Pattern FUND_PAYMENT = Pattern.compile("余额宝\\s*\\(\\s*转出资金付款\\s*\\)");
    private static final Pattern ALIPAY_PAID = Pattern.compile(
        "(支付成功|付款成功|成功支付|成功付款|已支付|已付款|已扣款|已扣费|实付金额|实付|实际支付|实际付款|"
            + "付款金额|支付金额|支出金额|有一笔|付款|支付|支出)[, :]*(人民币|¥)?\\s*"
            + "((?:\\d{1,3}(?:,\\d{3})+|\\d{1,8})(?:\\.\\d{1,2})?)(?![\\d.])\\s*(元?)");
    private static final Pattern EXPENSE_NOTICE = Pattern.compile("您有一笔.{1,20}支出");
    private static final String SINGLE_NOTICE = "有一笔";
    private static final Pattern SUNFLOWERS = Pattern.compile("恭喜[你您]获得\\s*\\d+\\s*葵花籽\\s*[, ]*去领取");
    // 仅移除支付宝单笔支出后的领取提示。营销、第二个金额及其他交易状态仍由原规则拦截。
    private static final Pattern PAID_REWARD = Pattern.compile(
        "^((?:支付宝\\s*)?(?:交易提醒|支出提醒|支付通知)?\\s*[你您]有一笔\\s*(?:人民币|¥)?\\s*"
            + "(?:\\d{1,8}|\\d{1,3}(?:,\\d{3})+)\\s*(?:\\.\\d{1,2})?\\s*元的?支出)"
            + "[ ,。!]+点击领取\\s*\\d{1,3}\\s*个支付(?:积分|有礼|奖励金?|红包|优惠券?|券|礼金|福利|立减金|宝积分)?[.。!~ ]*$");

    private PaymentParser() {}

    static boolean isPaymentSender(Source source, String title) {
        String value = Facts.tidy(title);
        if (source == Source.WECHAT) {
            return OFFICIAL.matcher(value).matches();
        }
        if (source == Source.MESSAGE) {
            return BANK_NUMBER.matcher(value).matches() || SMS_SENDER.matcher(value).matches();
        }
        return true;
    }

    static boolean deliveryUpdate(Source source, String text) {
        return source.family() == Source.Family.ORDER && DeliveryHint.isProgress(text)
            && !COMPLETED_REFUND.matcher(text).find();
    }

    static Entry parse(Source source, String title, String body, long time, String notificationId) {
        if (!isPaymentSender(source, title)) {
            return null;
        }
        String text = Facts.tidy(title + " " + body);
        if (text.length() > MAX_NOTICE_LENGTH || deliveryUpdate(source, text)) {
            return null;
        }
        if (source == Source.ALIPAY) {
            text = alipayText(text);
            if (ServiceNotice.fundMessage(text)) {
                String debit = ServiceNotice.removeConfirmation(text);
                return REJECT.matcher(debit).find() ? null : ServiceNotice.fund(debit, time, notificationId);
            }
        }
        boolean bankNotice = isBankNotice(source, title);
        if (!bankNotice && source.family() == Source.Family.WALLET) {
            if (text.contains(REVERSED) && !COMPLETED_REFUND.matcher(text).find()) {
                return reversal(source, text, time, notificationId);
            }
            text = WalletNotice.current(text, source);
            if (text.isEmpty() || PROMOTION.matcher(text).find()) {
                return null;
            }
        }
        // 外卖和购物平台会在同一条通知里确认取消订单及退款到账。
        if (source.family() == Source.Family.ORDER && COMPLETED_REFUND.matcher(text).find()) {
            text = CANCELED_ORDER.matcher(text).replaceAll(" ");
        }
        if (REJECT.matcher(text).find()) {
            return null;
        }
        if (source == Source.WECHAT && WechatGift.isPaymentNotice(title, text)) {
            return WechatGift.notice(text, time, notificationId);
        }
        if (bankNotice && NOT_CHARGED.matcher(text).find()) {
            return null;
        }
        if (bankNotice) {
            text = ONLINE_SPLIT.matcher(text).replaceAll("$1交易");
        }
        boolean wechatPay = source == Source.WECHAT && title.contains(Source.WECHAT.label());
        boolean sent = wechatPay && WechatReceipt.transferNotice(text);
        String issuer = issuer(source, title);
        Entry.Kind kind = sent ? Entry.Kind.TRANSFER : direction(bankNotice, issuer, text);
        boolean service = source == Source.ALIPAY && ServiceNotice.paidService(text);
        boolean alipayExpense = service || source == Source.ALIPAY && EXPENSE_NOTICE.matcher(text).find();
        if (kind == null && alipayExpense) {
            kind = Entry.Kind.EXPENSE;
        }
        if (kind == null) {
            return null;
        }
        // 受理消息经常附带原付款金额，必须在按支出取金额前拦截。
        boolean refundNotice = kind == Entry.Kind.EXPENSE && Facts.any(text, "退回", "退款", "退还");
        if (refundNotice && PENDING_REFUND.matcher(text).find()) {
            return null;
        }
        if (kind == Entry.Kind.REFUND && pendingRefund(text)) {
            return null;
        }
        boolean walletExpense = kind == Entry.Kind.EXPENSE && source.family() == Source.Family.WALLET;
        if (walletExpense && WalletNotice.zeroPayment(text)) {
            return null;
        }
        boolean foreign = Money.foreign(text);
        Long amount = foreign ? null : amount(source, kind, text);
        if (service && kind == Entry.Kind.EXPENSE) {
            if (amount == null || Facts.any(text, "赠送", "红包到账", "返现", "奖励", "可获", "成功后")) {
                return null;
            }
        }
        Entry row = new Entry();
        row.setKind(kind);
        row.setCents(amount);
        row.setTime(time);
        row.sources().add(source);
        row.setMerchant(sent ? "微信转账" : merchant(text));
        row.setAccount(Facts.account(text, issuer));
        row.setPlatform(Facts.platform(text));
        row.setChannel(Facts.channel(text));
        if (source.family() == Source.Family.ORDER && row.getPlatform().isEmpty()) {
            row.setPlatform(source.label());
        }
        boolean wallet = source.family() == Source.Family.WALLET && !bankNotice;
        if (wallet && row.getChannel().isEmpty()) {
            row.setChannel(source.label());
        }
        if (kind == Entry.Kind.TRANSFER && REPAY.matcher(text).find()) {
            row.setMerchant("还款");
            row.details().repayment();
        }
        if (!row.getMerchant().isEmpty()) {
            row.details().setMerchantSource(source.label());
        }
        if (kind == Entry.Kind.EXPENSE || kind == Entry.Kind.REFUND) {
            row.details().readNotice(text, source, row);
            Categories.infer(row, text, Categories.NOTIFICATION);
        }
        if (source == Source.ALIPAY && !foreign) {
            Funding.read(row, text, false);
        }
        boolean foreignCard = bankNotice && foreign;
        if (foreignCard && cardMovement(kind)) {
            row.setForeign(ForeignAmount.read(text, kind));
        }
        if (row.getForeign() != null) {
            row.setCents(ForeignAmount.billed(text, kind));
            if (row.getCents() == null) {
                row.setReview(ForeignAmount.WAITING);
            }
        } else if (foreign) {
            row.setReview("含外币，请核对人民币结算额");
        } else if (row.getCents() == null) {
            row.setReview(missingAmount(source, kind, text));
        } else if (kind == Entry.Kind.TRANSFER && requiresReview(sent, text)) {
            row.setReview("请确认转账用途");
        }
        if (Facts.any(text, "需确认", "待确认", "交易处理中", "请核实是否本人", "疑似")) {
            row.setReview("交易状态未确定");
        }
        boolean domestic = wallet && kind == Entry.Kind.EXPENSE && amount != null && !foreign;
        boolean singlePayment = domestic && row.getFunding() == null;
        if (singlePayment && WalletNotice.conflictingAmounts(text, amount)) {
            row.setCents(null);
            row.setReview(MISSING_AMOUNT);
        }
        boolean bankMessage = source == Source.MESSAGE && kind != Entry.Kind.TRANSFER;
        if (bankMessage && row.getAccount().isEmpty()) {
            row.setReview("请核对银行短信来源");
        }
        row.signatures().add("event:" + Facts.stamp(source + "|" + notificationId + "|" + time + "|" + text));
        boolean identified = rememberReference(row, text);
        if (!identified) {
            if (source.family() == Source.Family.ORDER) {
                OrderEvidence.rememberNumber(row, source, text);
            } else if (source.family() == Source.Family.BANK && row.getForeign() != null) {
                rememberSettlement(row, source, notificationId);
            }
        }
        if (wallet) {
            OrderEvidence.rememberPlatformOrder(row, text);
        }
        if (service) {
            ServiceNotice.mark(row, title, notificationId);
        }
        rememberNotice(row, source, notificationId);
        return row;
    }

    /**
     * 标题和正文分次送达时，同一来源、系统通知键和原始毫秒时间用于补金额。
     * 短信共用应用包名，不能用来判断是否同一通知。账本只保留摘要。
     */
    private static void rememberNotice(Entry row, Source source, String notificationId) {
        boolean noKey = notificationId == null || notificationId.isEmpty();
        if (source == Source.MESSAGE || noKey) {
            return;
        }
        boolean special = row.getForeign() != null;
        if (row.getTime() <= 0 || special) {
            return;
        }
        boolean purchase = row.getKind() == Entry.Kind.EXPENSE || row.getKind() == Entry.Kind.REFUND;
        boolean completeOrMissing = row.posted() || row.awaitingAmount();
        if (purchase && completeOrMissing) {
            row.signatures().add(noticeKey(source, notificationId, row.getTime(), row.posted()));
        }
    }

    static String noticeKey(Source source, String notificationId, long time, boolean paid) {
        boolean noKey = notificationId == null || notificationId.isEmpty();
        if (noKey || time <= 0) {
            return "";
        }
        String marker = paid ? COMPLETE_NOTICE : INCOMPLETE_NOTICE;
        return marker + Facts.stamp(source + "|" + notificationId + "|" + time);
    }

    /**
     * 账单先补全了时间和金额时，仍能认出后来更新的同一条通知。两次完整付款不能靠通知位置合并。
     */
    static boolean updatesNotice(Entry saved, Entry incoming) {
        for (String key : incoming.signatures()) {
            if (key.startsWith(INCOMPLETE_NOTICE)) {
                String paid = COMPLETE_NOTICE + key.substring(INCOMPLETE_NOTICE.length());
                return saved.signatures().contains(paid);
            }
            if (key.startsWith(COMPLETE_NOTICE)) {
                String open = INCOMPLETE_NOTICE + key.substring(COMPLETE_NOTICE.length());
                return !saved.signatures().contains(key) && saved.signatures().contains(open);
            }
        }
        return false;
    }

    /**
     * 通知换标点或补字段时保留原付款。时间、来源和系统通知键都包含在身份摘要中。
     */
    static boolean samePostedNotice(Entry saved, Entry incoming) {
        boolean posted = saved.posted() && incoming.posted();
        if (!posted || saved.getKind() != incoming.getKind()) {
            return false;
        }
        return incoming.signatures().stream().anyMatch(key -> key.startsWith(COMPLETE_NOTICE)
            && saved.signatures().contains(key));
    }

    /**
     * 银行补发人民币结算额时正文会变化。只有同一条通知、同一时刻、同卡且原币一致才能关联。
     * 账本只保存摘要，不保存系统通知键和正文。
     */
    private static void rememberSettlement(Entry row, Source source, String notificationId) {
        if (notificationId == null || notificationId.isEmpty()) {
            return;
        }
        String tail = Facts.tail(row.getAccount());
        if (tail.isEmpty() || row.getTime() <= 0) {
            return;
        }
        ForeignAmount original = row.getForeign();
        String signature = source + "|" + notificationId + "|" + row.getTime() + "|" + tail + "|"
            + row.getKind() + "|" + original.code() + "|" + original.minor();
        row.signatures().add(SETTLEMENT_KEY + Facts.stamp(signature));
    }

    private static boolean cardMovement(Entry.Kind kind) {
        return kind == Entry.Kind.EXPENSE || kind == Entry.Kind.REFUND;
    }

    /**
     * 商户同意退款与退款实际到账可能分两次通知，不能在申请获批时提前冲减支出。
     */
    private static boolean pendingRefund(String text) {
        if (PENDING_REFUND.matcher(text).find()) {
            return true;
        }
        boolean approved = Facts.any(text, "同意退款", "退款已通过", "批准退款", "退款获批");
        return approved && !COMPLETED_REFUND.matcher(text).find();
    }

    /**
     * 缺少组合支付总额时单独留待确认，防止银行分项被用于补全整笔实付。
     */
    private static String missingAmount(Source source, Entry.Kind kind, String text) {
        if (kind == Entry.Kind.REFUND) {
            return MISSING_REFUND;
        }
        boolean alipay = source == Source.ALIPAY && kind == Entry.Kind.EXPENSE;
        return alipay && Funding.combination(text) ? "未能确定组合支付总额" : MISSING_AMOUNT;
    }

    /**
     * 余额宝的付款说明含有“转出”二字。只处理明确的消费说明，保留真正的转出、转账及退款。
     */
    private static String alipayText(String text) {
        String expense = PAID_REWARD.matcher(text).replaceFirst("$1");
        String payment = FUND_PAYMENT.matcher(expense).replaceAll(Funding.FUND);
        if (ALIPAY_PAID.matcher(payment).find()) {
            return SUNFLOWERS.matcher(payment).replaceAll("");
        }
        return payment;
    }

    private static Long amount(Source source, Entry.Kind kind, String text) {
        if (source != Source.ALIPAY || kind != Entry.Kind.EXPENSE) {
            return Money.extract(text, kind);
        }
        boolean discounted = Facts.any(text, "碰一下", "碰一碰", "立减", "原价", "优惠金额");
        if (!discounted && !text.contains(Funding.FUND)) {
            return Money.extract(text);
        }
        // 有立减时不从原价、优惠或推广信息推算实付。明确的实付字段优先于成功标题。
        Matcher match = ALIPAY_PAID.matcher(text);
        Long selected = null;
        int priority = 0;
        boolean conflict = false;
        while (match.find()) {
            String number = match.group(3);
            boolean unit = match.group(2) != null || !match.group(4).isEmpty();
            if (!number.contains(".") && !unit) {
                continue;
            }
            if (SINGLE_NOTICE.equals(match.group(1)) && !text.contains("支出")) {
                continue;
            }
            int rank = match.group(1).startsWith("实") ? 2 : 1;
            Long cents = Money.parse(number);
            if (rank > priority) {
                priority = rank;
                selected = cents;
                conflict = false;
            } else if (rank == priority) {
                conflict |= selected == null || !selected.equals(cents);
            }
        }
        if (priority == 0 && !discounted) {
            return Money.extract(text);
        }
        return conflict ? null : selected;
    }

    private static boolean requiresReview(boolean sent, String text) {
        return !sent && !REPAY.matcher(text).find();
    }

    /**
     * 退款单号用于防重，原交易号只用于查找付款。原单摘要不进入防重索引。
     */
    private static boolean rememberReference(Entry row, String text) {
        if (row.getKind() == Entry.Kind.REFUND) {
            String parent = uniqueId(PARENT.matcher(text));
            if (!parent.isEmpty()) {
                row.signatures().add(PARENT_PAYMENT + referenceKey(row.getChannel(), Entry.Kind.EXPENSE, parent));
            }
            String refund = uniqueId(REFUND_ID.matcher(text));
            if (!refund.isEmpty()) {
                row.signatures().add(referenceKey(row, refund));
                return true;
            }
            text = PARENT.matcher(text).replaceAll("");
        }
        String number = uniqueId(ORDER.matcher(text));
        if (number.isEmpty()) {
            return false;
        }
        row.signatures().add(referenceKey(row, number));
        if (row.getKind() == Entry.Kind.REFUND && row.from(Source.Family.WALLET)) {
            // 部分钱包在全额退款时重复展示支付单号。只有实际找到同渠道同号付款才采信。
            String origin = referenceKey(row.getChannel(), Entry.Kind.EXPENSE, number);
            row.signatures().add(POSSIBLE_PARENT + origin);
        }
        return true;
    }

    /**
     * 只有明确成功、原金额和原单号齐全的支付撤销才进入核对。
     * 沿用退款的防重和原单关联，不把撤销申请或历史原付款记为一笔新消费。
     */
    private static Entry reversal(Source source, String text, long time, String notificationId) {
        Matcher result = REVERSAL.matcher(text);
        boolean supported = source == Source.WECHAT || source == Source.ALIPAY;
        if (!supported || !result.matches()) {
            return null;
        }
        Long cents = Money.parse(result.group(1));
        String reference = result.group(2);
        if (cents == null || reference.chars().allMatch(c -> c == reference.charAt(0))) {
            return null;
        }
        Entry row = new Entry();
        row.setKind(Entry.Kind.REFUND);
        row.setChannel(source.label());
        row.setCents(cents);
        row.setTime(time);
        row.sources().add(source);
        row.setReview(WAITING_REVERSAL);
        row.signatures().add("event:" + Facts.stamp(source + "|" + notificationId + "|" + time + "|" + text));
        row.signatures().add(PARENT_PAYMENT + referenceKey(row.getChannel(), Entry.Kind.EXPENSE, reference));
        row.signatures().add(referenceKey(row, reference));
        return row;
    }

    private static String uniqueId(Matcher matcher) {
        if (!matcher.find()) {
            return "";
        }
        String number = matcher.group(1);
        if (number.chars().allMatch(c -> c == number.charAt(0))) {
            return "";
        }
        while (matcher.find()) {
            if (!matcher.group(1).equals(number)) {
                return "";
            }
        }
        return number;
    }

    static String parentPayment(Entry row) {
        for (String key : row.signatures()) {
            if (key.startsWith(PARENT_PAYMENT)) {
                return key.substring(PARENT_PAYMENT.length());
            }
        }
        return "";
    }

    static String possiblePayment(Entry row) {
        String parent = parentPayment(row);
        if (!parent.isEmpty()) {
            return parent;
        }
        for (String key : row.signatures()) {
            if (key.startsWith(POSSIBLE_PARENT)) {
                return key.substring(POSSIBLE_PARENT.length());
            }
        }
        return "";
    }

    static String referenceKey(Entry entry, String reference) {
        return referenceKey(entry.getChannel(), entry.getKind(), reference);
    }

    private static String referenceKey(String channel, Entry.Kind kind, String reference) {
        return "ref:" + Facts.stamp(channel + "/" + kind.name() + "/" + reference);
    }

    private static boolean isBankNotice(Source source, String title) {
        if (source == Source.WECHAT) {
            return !Facts.bank(title.split("[:：]", 2)[0]).isEmpty();
        }
        return source.family() == Source.Family.BANK || source == Source.MESSAGE;
    }

    private static Entry.Kind direction(boolean bankNotice, String issuer, String text) {
        if (REFUND.matcher(text).find() || ForeignAmount.refunded(text)) {
            return Entry.Kind.REFUND;
        }
        if (REPAY.matcher(text).find() || TRANSFER.matcher(text).find()) {
            return Entry.Kind.TRANSFER;
        }
        if (INCOME.matcher(text).find()) {
            return Entry.Kind.INCOME;
        }
        if (SPEND.matcher(text).find()) {
            return Entry.Kind.EXPENSE;
        }
        if (bankNotice && bankSpend(text)) {
            return Entry.Kind.EXPENSE;
        }
        boolean creditCard = bankNotice && (text.contains("信用卡") || issuer.endsWith("信用卡"));
        boolean deposit = text.contains("入账金额") && !Facts.any(text, "预计", "预估");
        if (!creditCard && deposit) {
            return Entry.Kind.INCOME;
        }
        return null;
    }

    /**
     * 信用卡消费通知中的入账金额是结算金额，需先判断消费动作。
     */
    private static boolean bankSpend(String text) {
        return BANK_SPEND.matcher(text).find() || ONLINE.matcher(text).find() || ForeignAmount.spent(text);
    }

    private static String issuer(Source source, String title) {
        if (source != Source.MESSAGE) {
            return source.bank();
        }
        if (title.endsWith("95555") || title.endsWith("4008205555")) {
            return "招商银行";
        }
        if (title.endsWith("95559") || title.endsWith("4008009888")) {
            return "交通银行";
        }
        if (title.endsWith("95508")) {
            return "广发银行";
        }
        return Facts.bank(title);
    }

    static String merchant(String text) {
        Matcher match = MERCHANT.matcher(text);
        if (!match.find()) {
            match = AT.matcher(text);
            if (!match.find()) {
                return "";
            }
        }
        String value = match.group(1).trim();
        if (SENSITIVE.matcher(value).find() || Facts.any(value, "银行卡", "尾号", "还款", "您", "提醒")) {
            return "";
        }
        return Facts.shop(value);
    }
}
