package cn.jingzhang.local;

import java.time.DateTimeException;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 只从单笔微信支付结果或详情提取记账字段。
 */
final class WechatReceipt {
    enum Page {
        /**
         * 当次付款完成页。
         */
        PAYMENT,
        /**
         * 有明确交易时间的账单详情。
         */
        DETAIL,
        /**
         * 已发送的红包详情。
         */
        GIFT,
        /**
         * 有时间的红包单笔详情。
         */
        GIFT_DETAIL,
        /**
         * 付款方已发出的微信转账结果，不代表对方已经收款。
         */
        TRANSFER,
        /**
         * 有时间的转账单笔详情。
         */
        TRANSFER_DETAIL
    }

    private static final String WALLET_WEB = "com.tencent.mm.plugin.webview.ui.tools.WalletWebViewUI";
    static final String TRANSFER_NAME = "微信转账";
    static final String SENT_TRANSFER = "微信转账 · 已发出";
    private static final String CONFIRM_RECEIPT = "确认收款";
    private static final String WAITING = "待对方确认收款";
    private static final Pattern WAITING_LABEL = Pattern.compile(
        "^(?:(支付成功|转账成功|付款成功|交易成功)\\s*)?(?:等?待.{0,48}?确认收[款钱]|等待对方收款)"
            + "\\s*((?:[¥￥]?\\s*[\\d,]{1,11}\\.\\d{2}元?)?)\\s*(完成)?$");
    private static final Pattern WAITING_PART = Pattern.compile("^等?待.{0,48}$");
    private static final Pattern SUCCESS_PART = Pattern.compile("^(支付|转账|付款)\\s*成功$");
    private static final Pattern PAY_WORD = Pattern.compile("^(?:支付|转账|付款)$");
    private static final Pattern FINISH_BUTTON = Pattern.compile("^完成\\s*按钮$");
    private static final Pattern SENT_AMOUNT = Pattern.compile(
        "^(?:(?:¥|人民币)\\d[\\d,]{0,10}\\.\\d{2}元?|\\d[\\d,]{0,10}\\.\\d{2}元)$");
    private static final Pattern SUCCESS_LABEL = Pattern.compile("^(?:支付|微信支付|付款|转账|交易)成功$");
    private static final String SUCCEEDED = "成功";
    private static final Pattern WAITING_START = Pattern.compile("^等?待$");
    private static final Pattern UNIT_AMOUNT = Pattern.compile("^([+-]?¥|[+-])\\s*$");
    private static final Pattern VALUE_ONLY = Pattern.compile("^(?:\\d{1,3}(?:,\\d{3})+|\\d{1,8})\\.\\d{1,2}(?:元)?$");
    private static final String[] PAYMENT_MODULES = {
        "wallet.", "wallet_core.", "mall.", "luckymoney.", "remittance.", "wxpay.", "wallet_pay.", "pay.",
        "wallet_payu."
    };
    private static final ZoneId CHINA = ZoneId.of("Asia/Shanghai");
    private static final int MAX_LINES = 96;
    private static final int MAX_LINE = 160;
    private static final int MAX_MERCHANT = 36;
    private static final int BARE_MONEY_LIMIT = 8;
    private static final int MAX_TEXT = 4096;
    private static final long FUTURE_TOLERANCE = 60_000L;
    private static final Pattern NUMBER = Pattern.compile(
        "^(?:(实际支付|实付金额|实付|支付金额|付款金额|交易金额|红包总额|红包金额|红包总金额|"
            + "转账金额|转账成功|已转账|退款金额|到账金额|金额|支付成功|红包已发出|红包发送成功|发红包成功|已发红包):?)?"
            + "([+-]?)(¥|人民币|CNY)?([+-]?)(\\d{1,3}(?:,\\d{3})+|\\d{1,8})(\\.\\d{1,2})?(元)?$");
    private static final Pattern DATE = Pattern.compile(
        "(?<!\\d)(20\\d{2})[-年/.](\\d{1,2})[-月/.](\\d{1,2})(?:日|\\s|T)+(\\d{1,2}):(\\d{2})(?::(\\d{2}))?");
    private static final Pattern ORDER = Pattern.compile(
        "(?:微信支付单号|交易单号|支付单号|微信订单号|转账单号|转账单据号|红包单号)\\s*:?\\s*([A-Za-z0-9_-]{10,64})(?![A-Za-z0-9_-])");
    private static final Pattern SHOP = Pattern.compile(
        "^(?:商户全称|商户名称|商家名称|商户|商家|交易对方|收款方)\\s*:?\\s*(.*)$");
    private static final Pattern PAYMENT_METHOD = Pattern.compile("^(?:支付方式|付款方式|扣款方式|转账方式|入账方式|使用账户)\\s*:?\\s*(.*)$");
    private static final Pattern SENSITIVE = Pattern.compile("https?://|\\d{6,}|验证码|密码|卡号|姓名|电话|地址|账户|订单号");
    private static final Pattern LINES = Pattern.compile("[\\r\\n，；;]+|(?<!\\d),|,(?!\\d)");
    private static final Pattern GAP = Pattern.compile("\\s+");

    private WechatReceipt() {}

    /**
     * 只认交易结果及单笔详情。普通网页、聊天、收银台、金额输入和待领红包窗口均不匹配。
     */
    static Page window(String type) {
        if (!paymentComponent(type)) {
            return null;
        }
        String screen = simpleName(type);
        return switch (screen) {
            case "WalletOrderInfoNewUI", "WalletOrderInfoUI", "WalletMixOrderInfoUI", "WalletOrderInfoUIV2",
                "WalletPayResultUI", "WalletPaySuccessUI", "WcPayOrderInfoUI", "WalletOrderInfoNewUIV2",
                "WalletOrderInfoNewUIV3", "WalletPayResultNewUI" -> Page.PAYMENT;
            case "WalletBillDetailUI", "WalletBillDetailInfoUI", "MallOrderDetailInfoUI", "WalletOrderDetailUI",
                "WalletTransactionDetailUI", "WalletBalanceDetailUI", "WalletBillDetailNewUI" -> Page.DETAIL;
            case "LuckyMoneySendSuccessUI", "LuckyMoneySendResultUI", "LuckyMoneyPaySuccessUI" -> Page.GIFT;
            case "LuckyMoneyDetailUI", "LuckyMoneyDetailNewUI", "LuckyMoneyNewDetailUI",
                "LuckyMoneyGroupDetailUI", "LuckyMoneyDetailUIV2" -> Page.GIFT_DETAIL;
            case "RemittanceResultNewUI", "RemittanceResultUI", "RemittanceBusiResultUI",
                "RemittanceResultNewUIV2", "RemittanceResultUIV2", "RemittancePayResultUI" -> Page.TRANSFER;
            case "RemittanceDetailUI", "RemittanceDetailNewUI", "RemittanceDetailUIV2",
                "RemittanceBusiDetailUI", "RemittanceNewDetailUI" -> Page.TRANSFER_DETAIL;
            default -> null;
        };
    }

    static boolean paymentComponent(String type) {
        if (WALLET_WEB.equals(type)) {
            return true;
        }
        if (!type.startsWith("com.tencent.mm.plugin.")) {
            return false;
        }
        String name = type.substring("com.tencent.mm.plugin.".length());
        for (String prefix : PAYMENT_MODULES) {
            if (name.startsWith(prefix)) {
                return true;
            }
        }
        return false;
    }

    static String simpleName(String type) {
        return type.substring(type.lastIndexOf('.') + 1);
    }

    /**
     * 新版钱包若改了结果页类名，额外要求由支付组件明确声明单笔详情或交易完成标题。
     */
    static boolean titledResult(String type) {
        if (!paymentComponent(type)) {
            return false;
        }
        String name = simpleName(type);
        if (Facts.any(name, "Prepare", "Password", "Pwd", "Cashier", "Input", "Verify", "List", "Index")) {
            return false;
        }
        return Facts.any(name, "Detail", "Result", "Success", "OrderInfo") || name.equals("WalletWebViewUI");
    }

    static Page titledPage(String type, String title) {
        if (!titledResult(type)) {
            return null;
        }
        return switch (title) {
            case "账单详情", "交易详情", "支付详情" -> Page.DETAIL;
            case "转账详情", "转账单据" -> Page.TRANSFER_DETAIL;
            case "红包详情", "微信红包详情" -> Page.GIFT_DETAIL;
            case "支付成功", "付款成功" -> Page.PAYMENT;
            case "转账成功" -> Page.TRANSFER;
            case "红包发送成功", "发红包成功" -> Page.GIFT;
            default -> null;
        };
    }

    /**
     * 展开文本只用来补齐当前通知。多条消息合并的展开内容不参与解析。
     */
    static String currentText(String text, String extended) {
        if (extended.length() <= text.length() || extended.contains("\n")) {
            return text;
        }
        String prefix = text.replace("…", "").replace("...", "").trim();
        return extended.startsWith(prefix) ? extended : text;
    }

    /**
     * 共用窗口必须在同一帧中再次出现成对的交易标记，避免页面切换时误记。普通付款还需要商户或付款字段。
     */
    static Entry parseShared(List<String> raw, Page page, long now, String token) {
        List<String> lines = clean(raw);
        String text = String.join(" ", lines);
        if (Facts.any(text, "全部账单", "账单列表", "账单统计", "聊天记录", "发送消息", "交易记录", "收款请求")) {
            return null;
        }
        if (page == Page.DETAIL) {
            boolean title = lines.contains("账单详情") || lines.contains("交易详情") || lines.contains("转账详情")
                || lines.contains("红包详情") || lines.contains("微信红包详情") || lines.contains("支付详情");
            Matcher order = ORDER.matcher(text);
            boolean singleOrder = title && order.find() && !order.find();
            if (!singleOrder || !Facts.any(text, "交易时间", "支付时间", "转账时间", "付款时间", "发出时间")) {
                return null;
            }
        } else if (page == Page.PAYMENT) {
            boolean completed = lines.contains("完成") && (paymentSuccess(lines) || lines.contains("红包发送成功")
                || lines.contains("发红包成功"));
            boolean supported = lines.contains(WAITING) || isTransfer(page, text) || isGift(text)
                || Facts.any(text, "商户名称", "商户全称", "支付金额", "实付金额", "付款方式", "支付方式");
            boolean result = completed && supported;
            if (!result || Facts.any(text, "交易详情", "账单详情", "转账详情", "红包详情")) {
                return null;
            }
        } else {
            return null;
        }
        return transaction(lines, page, now, token);
    }

    static Entry parse(List<String> raw, Page page, long now, String token) {
        return transaction(clean(raw), page, now, token);
    }

    /**
     * 无完成按钮时只接受付款方成功页的最小结构，金额必须带币种。调用方还需在同一窗口独立核对第二次。
     */
    static Entry sentCandidate(List<String> raw, long now, String token) {
        List<String> lines = clean(raw);
        if (!paymentSuccess(lines) || !lines.contains(WAITING)) {
            return null;
        }
        Long cents = null;
        for (String line : lines) {
            boolean heading = Source.WECHAT.label().equals(line) || TRANSFER_NAME.equals(line);
            boolean status = WAITING.equals(line) || SUCCESS_LABEL.matcher(line).matches();
            if (heading || status) {
                continue;
            }
            String price = compact(line);
            if (cents != null || !SENT_AMOUNT.matcher(price).matches()) {
                return null;
            }
            cents = Money.parse(price);
            if (cents == null) {
                return null;
            }
        }
        if (cents == null) {
            return null;
        }
        Entry row = create(Entry.Kind.TRANSFER, cents, now);
        row.setMerchant(SENT_TRANSFER);
        markSource(row, Source.WECHAT_PAGE, token);
        return row;
    }

    private static Entry transaction(List<String> lines, Page page, long now, String token) {
        String all = String.join(" ", lines);
        String compact = compact(all);
        if (all.isEmpty() || all.length() > MAX_TEXT) {
            return null;
        }
        boolean sent = sentTransfer(lines, page, compact);
        boolean uncertain = !sent && unconfirmedTransfer(compact);
        if (forbidden(compact) || uncertain) {
            return null;
        }
        Value value = amount(lines);
        if (value == null) {
            return null;
        }
        boolean gift = isGift(compact);
        boolean transfer = sent || isTransfer(page, compact);
        Entry.Kind kind = identify(page, compact, value.sign, gift, transfer, sent);
        if (kind == null) {
            return null;
        }
        Long time = transactionTime(all);
        if (!validTime(time, now, page, compact)) {
            return null;
        }
        Entry row = create(kind, value.cents, time == null ? now : time);
        Source source = source(page, compact);
        row.setAccount(account(lines, compact));
        if (transfer) {
            row.setMerchant(sent ? SENT_TRANSFER : TRANSFER_NAME);
        } else if (gift) {
            WechatGift.label(row);
        } else {
            row.setMerchant(shop(lines));
            row.setPlatform(Facts.platform(row.getMerchant()));
            if (!row.getMerchant().isEmpty()) {
                row.details().setMerchantSource(source.label());
            }
            if (kind == Entry.Kind.EXPENSE || kind == Entry.Kind.REFUND) {
                row.details().readReceipt(lines, source);
                Categories.infer(row, "", "");
            } else {
                row.setCategory(Facts.category(row.getMerchant() + " " + row.getPlatform()));
            }
        }
        markSource(row, source, token);
        Matcher order = ORDER.matcher(all);
        if (order.find()) {
            String key = PaymentParser.referenceKey(row, order.group(1));
            row.signatures().add(key);
            if (source == Source.WECHAT_DETAIL) {
                String detail = key + "|" + row.getCents() + "|" + row.getMerchant() + "|" + row.getAccount();
                row.signatures().add("detail:" + Facts.stamp(detail));
            }
        } else if (time != null && source == Source.WECHAT_DETAIL) {
            String identity = time + "|" + row.getKind() + "|" + row.getCents() + "|" + row.getMerchant();
            row.signatures().add("detail:" + Facts.stamp(identity + "|" + row.getAccount()));
        }
        return row;
    }

    private static Entry create(Entry.Kind kind, long cents, long time) {
        Entry row = new Entry();
        row.setTime(time);
        row.setKind(kind);
        row.setCents(cents);
        row.setChannel(Source.WECHAT.label());
        return row;
    }

    private static void markSource(Entry row, Source source, String token) {
        row.sources().add(source);
        // 结果页的一次展示只记一次。详情可在同一窗口换单，必须按交易本身识别。
        if (source == Source.WECHAT_PAGE) {
            row.signatures().add("proof:" + Facts.stamp(source + "|" + token));
        }
    }

    private static Source source(Page page, String text) {
        if (page == Page.TRANSFER_DETAIL || page == Page.GIFT_DETAIL) {
            return Source.WECHAT_DETAIL;
        }
        return page == Page.DETAIL || text.contains("账单详情") ? Source.WECHAT_DETAIL : Source.WECHAT_PAGE;
    }

    private static boolean isTransfer(Page page, String text) {
        if (page == Page.TRANSFER || page == Page.TRANSFER_DETAIL) {
            return true;
        }
        return Facts.any(text, "微信转账", "转账成功", "转账给", "转账详情", "已转账", "转账金额", "转账单号",
            "转账-转给", "转账-来自", "转账已被接收", "转账时间");
    }

    private static Entry.Kind identify(Page page, String text, String sign, boolean gift, boolean transfer,
        boolean sent) {
        boolean giftScreen = page == Page.GIFT || page == Page.GIFT_DETAIL;
        boolean wrongScreen = giftScreen && !gift;
        boolean conflicting = gift && transfer;
        if (wrongScreen || conflicting) {
            return null;
        }
        if (sent) {
            return sign.contains("+") ? null : Entry.Kind.TRANSFER;
        }
        if (transfer) {
            return confirmedTransfer(text, sign) ? Entry.Kind.TRANSFER : null;
        }
        boolean signedGift = page == Page.GIFT_DETAIL && !sign.isEmpty();
        boolean single = page == Page.DETAIL || signedGift;
        return direction(text, sign, gift, single || text.contains("账单详情"));
    }

    static boolean transferNotice(String text) {
        if (!text.contains("转账") || forbidden(text)) {
            return false;
        }
        return confirmedTransfer(text, "");
    }

    /**
     * 付款方看到支付成功和完成按钮就已发出。仅凭待收款提示不能判断方向，也不表示对方已收款。
     */
    private static boolean sentTransfer(List<String> lines, Page page, String text) {
        if (!lines.contains(WAITING) || Facts.any(text, "已退还", "已退回", "已过期", "已拒绝", "已退款",
            "已收款", "已收钱", "已被接收", "已接收", "转账中", "收款请求", "等待付款", "已关闭", "退回成功", "收款成功")) {
            return false;
        }
        if (page == Page.PAYMENT || page == Page.TRANSFER) {
            return paymentSuccess(lines) && lines.contains("完成") && !Facts.any(text, "账单详情", "转账详情", "交易详情");
        }
        boolean detail = page == Page.DETAIL || page == Page.TRANSFER_DETAIL;
        return detail && isTransfer(page, text) && text.contains("转账时间") && ORDER.matcher(text).find()
            && Facts.any(text, "支付方式", "付款方式", "转账方式");
    }

    private static boolean paymentSuccess(List<String> lines) {
        for (String line : lines) {
            if (SUCCESS_LABEL.matcher(line).matches()) {
                return true;
            }
        }
        return false;
    }

    private static boolean unconfirmedTransfer(String text) {
        return Facts.any(text, CONFIRM_RECEIPT, "确认收钱", "等待对方收款", "待收款", "待接收", "待对方收钱", "等你收款");
    }

    private static boolean confirmedTransfer(String text, String sign) {
        if (Facts.any(text, "待收款", "待接收", "等待对方", "待对方", "等待收款", "待收钱", "未接收", "未收款",
            "待收取", "请确认收款", "已被退还", "已退还", "已退回", "退回成功", "已过期", "已拒绝", "转账中")) {
            return false;
        }
        if (Facts.any(text, "转账成功", "转账已完成", "转账完成", "已转账", "已被接收", "已被领取", "对方已收钱",
            "已收款", "已收钱", "已收取", "已接收", "已存入零钱", "已转入零钱", "已成功转账", "已到账")) {
            return true;
        }
        boolean complete = Facts.any(text, "支付成功", "交易成功", "付款成功", "已支付");
        if (complete && !sign.contains("+")) {
            return true;
        }
        boolean receipt = text.contains("转账单号") && text.contains("收款时间");
        return receipt && !sign.isEmpty();
    }

    static String skipped(List<String> labels, Page page, long now) {
        List<String> lines = clean(labels);
        if (lines.isEmpty()) {
            return "页面未提供可读文字";
        }
        String all = String.join(" ", lines);
        String summary = compact(all);
        if (forbidden(summary)) {
            return "交易未完成或页面不适用";
        }
        if (amount(lines) == null) {
            return "缺少明确的单笔金额或有多个金额";
        }
        if (!validTime(transactionTime(all), now, page, summary)) {
            return "详情缺少有效交易时间";
        }
        if (unconfirmedTransfer(summary)) {
            return "未能确认这笔转账已由你发出";
        }
        return "未取得明确的交易状态或收支方向";
    }

    private static List<String> clean(List<String> raw) {
        List<String> lines = new ArrayList<>();
        for (String part : raw) {
            if (part == null || part.length() > MAX_TEXT) {
                continue;
            }
            for (String line : LINES.split(part)) {
                String item = Facts.tidy(line).replace('−', '-').replace('￥', '¥');
                if (!item.isEmpty() && item.length() <= MAX_LINE) {
                    append(lines, item);
                }
                if (lines.size() >= MAX_LINES) {
                    return lines;
                }
            }
        }
        return lines;
    }

    /**
     * 微信有时把状态、昵称和收款提示合成一个标签，有时把货币符号单独显示。这里只保留固定状态和金额。
     */
    private static void append(List<String> lines, String item) {
        int last = lines.size() - 1;
        String previous = last < 0 ? "" : lines.get(last);
        if (item.equals(SUCCEEDED) && PAY_WORD.matcher(previous).matches()) {
            lines.set(last, previous + item);
            return;
        }
        Matcher success = SUCCESS_PART.matcher(item);
        if (success.matches()) {
            lines.add(success.group(1) + SUCCEEDED);
            return;
        }
        if (FINISH_BUTTON.matcher(item).matches()) {
            lines.add("完成");
            return;
        }
        if (VALUE_ONLY.matcher(item).matches() && UNIT_AMOUNT.matcher(previous).matches()) {
            lines.set(last, previous + item);
            return;
        }
        if (item.equals(CONFIRM_RECEIPT)) {
            if (last > 0 && WAITING_START.matcher(lines.get(last - 1)).matches()) {
                lines.remove(last);
                item = lines.remove(last - 1) + previous + item;
            } else if (WAITING_PART.matcher(previous).matches()) {
                item = lines.remove(last) + item;
            }
        }
        Matcher waiting = WAITING_LABEL.matcher(item);
        if (!waiting.matches() || Facts.any(item, "待我确认", "待你确认", "待您确认", "待本人确认", "等待我确认",
            "待自己确认", "待你的确认", "待您的确认", "请确认收款", "失败", "未支付", "已取消", "已退回", "密码")) {
            lines.add(item);
            return;
        }
        if (waiting.group(1) != null) {
            lines.add(waiting.group(1));
        }
        lines.add(WAITING);
        if (!waiting.group(2).isEmpty()) {
            lines.add(waiting.group(2).trim());
        }
        if (waiting.group(3) != null) {
            lines.add(waiting.group(3));
        }
    }

    private static String compact(String text) {
        return GAP.matcher(text).replaceAll("");
    }

    private static boolean forbidden(String text) {
        if (Money.foreign(text)) {
            return true;
        }
        return Facts.any(text, "请输入支付密码", "输入密码", "密码输入", "安全键盘", "指纹验证", "确认付款", "立即支付",
            "塞钱进红包", "拼手气红包个数", "支付失败", "交易失败", "付款失败", "发送失败", "退款失败", "失败原因",
            "支付中", "等待支付", "未支付", "待支付", "待付款", "未付款", "交易关闭", "取消支付", "已取消",
            "待确认", "退款处理中", "正在退款", "待退回", "退款中", "退回中", "待入账", "待发送", "将退回",
            "预计退回", "即将退回", "动态口令", "验证码", "预授权", "请勿泄露",
            "零钱充值", "零钱提现", "信用卡还款", "付款码数字", "二维码收款", "转账失败", "转账未成功",
            "确认转账", "确认支付", "转账处理中", "转账已取消", "转账已关闭", "交易处理中", "已撤销", "未完成", "未成功");
    }

    private static boolean isGift(String text) {
        if (Facts.any(text, "红包优惠", "红包立减", "红包抵扣", "优惠红包", "使用红包", "红包减免")) {
            return false;
        }
        return Facts.any(text, "微信红包", "发红包", "发出的红包", "红包详情", "红包已", "红包发送", "红包退回",
            "红包退款", "收到红包", "已发送红包", "已发出红包", "我发的红包", "你发的红包", "红包-发给", "红包-发出");
    }

    private static Entry.Kind direction(String text, String sign, boolean gift, boolean detail) {
        if (gift) {
            boolean sentBill = detail && sign.contains("-") && Facts.any(text, "微信红包", "红包-发给", "红包-发出")
                && Facts.any(text, "支付时间", "交易时间", "发出时间") && ORDER.matcher(text).find()
                && Facts.any(text, "支付方式", "付款方式", "已发出", "已支付");
            if (sentBill && !Facts.any(text, "退款", "退回", "已退还", "收红包", "收到红包", "已关闭")) {
                return Entry.Kind.EXPENSE;
            }
            boolean progress = Facts.any(text, "领取了", "已领取", "未领取", "剩余", "已被领", "已抢完");
            if (progress && !detail) {
                return null;
            }
            if (Facts.any(text, "待领取", "领取红包", "手慢了", "抢红包")) {
                return null;
            }
            Entry.Kind explicit = WechatGift.direction(text);
            if (explicit != null) {
                return agrees(explicit, sign) ? explicit : null;
            }
            if (Facts.any(text, "红包退款", "红包退回") && text.contains("退款成功")) {
                return agrees(Entry.Kind.REFUND, sign) ? Entry.Kind.REFUND : null;
            }
            if (detail && Facts.any(text, "微信红包", "红包详情")) {
                return signedKind(sign);
            }
            return null;
        }
        if (Facts.any(text, "退款到账", "退款成功", "已退回零钱", "已原路退回")) {
            return agrees(Entry.Kind.REFUND, sign) ? Entry.Kind.REFUND : null;
        }
        if (Facts.any(text, "收款到账", "已收款", "收款成功")) {
            return agrees(Entry.Kind.INCOME, sign) ? Entry.Kind.INCOME : null;
        }
        boolean success = Facts.any(text, "支付成功", "付款成功", "已支付", "交易成功", "支付完成", "付款完成");
        if (success && !sign.contains("+")) {
            return Entry.Kind.EXPENSE;
        }
        if (detail && Facts.any(text, "付款方式", "支付方式", "支付时间", "交易单号")) {
            return signedKind(sign);
        }
        return null;
    }

    private static boolean agrees(Entry.Kind kind, String sign) {
        if (kind == Entry.Kind.EXPENSE) {
            return !sign.contains("+");
        }
        return !sign.contains("-");
    }

    private static Entry.Kind signedKind(String sign) {
        if (sign.contains("-")) {
            return Entry.Kind.EXPENSE;
        }
        return sign.contains("+") ? Entry.Kind.INCOME : null;
    }

    private static Value amount(List<String> lines) {
        Value best = null;
        boolean conflict = false;
        for (int index = 0; index < lines.size(); index++) {
            String item = compact(lines.get(index));
            String prefix = index == 0 ? "" : compact(lines.get(index - 1));
            if (Facts.any(prefix, "余额", "优惠", "原价", "剩余", "已领取", "手续费", "积分", "抵扣", "减免")) {
                continue;
            }
            Matcher match = NUMBER.matcher(item);
            if (!match.matches()) {
                continue;
            }
            String decimals = match.group(6);
            String sign = match.group(2) + match.group(4);
            String digits = match.group(5) + (decimals == null ? "" : decimals);
            Long cents = Money.parse(digits);
            boolean labeled = match.group(1) != null || isLabel(prefix);
            boolean unit = match.group(3) != null || match.group(7) != null || prefix.endsWith("¥");
            boolean numeric = decimals != null && index <= BARE_MONEY_LIMIT;
            if (cents == null || sign.length() > 1) {
                continue;
            }
            boolean marked = labeled || unit;
            if (!marked && !numeric) {
                continue;
            }
            int rank = rank(labeled, unit, sign);
            if (best == null || rank > best.rank) {
                best = new Value(cents, sign, rank);
                conflict = false;
            } else if (rank == best.rank) {
                if (!best.cents.equals(cents) || !best.sign.equals(sign)) {
                    conflict = true;
                }
            }
        }
        return conflict ? null : best;
    }

    private static boolean isLabel(String text) {
        return Facts.any(text, "实付", "支付金额", "付款金额", "红包总额", "红包金额", "红包总金额", "交易金额", "转账金额", "退款金额");
    }

    private static int rank(boolean labeled, boolean unit, String sign) {
        if (labeled) {
            return 4;
        }
        if (!sign.isEmpty()) {
            return 3;
        }
        return unit ? 2 : 1;
    }

    private static String field(List<String> lines, Pattern label) {
        for (int i = 0; i < lines.size(); i++) {
            Matcher match = label.matcher(lines.get(i));
            if (match.matches()) {
                String value = match.group(1).trim();
                if (value.isEmpty() && i + 1 < lines.size()) {
                    return lines.get(i + 1);
                }
                return value;
            }
        }
        return "";
    }

    private static String shop(List<String> lines) {
        String name = field(lines, SHOP);
        if (name.length() > MAX_MERCHANT || SENSITIVE.matcher(name).find()) {
            return "";
        }
        if (Facts.any(name, "支付方式", "付款方式", "交易时间", "支付时间", "交易单号", "尾号", "信用卡")) {
            return "";
        }
        return Facts.shop(name);
    }

    private static String account(List<String> lines, String compact) {
        String method = field(lines, PAYMENT_METHOD);
        String account = Facts.account(method, "");
        if (!account.isEmpty()) {
            return account;
        }
        if (lines.contains("零钱通") || Facts.any(compact, "零钱通支付", "存入零钱通", "从零钱通扣")) {
            return "零钱通";
        }
        if (lines.contains("零钱") || lines.contains(Facts.WECHAT_BALANCE)) {
            return Facts.WECHAT_BALANCE;
        }
        if (Facts.any(compact, "零钱支付", "支付方式零钱", "付款方式零钱", "从零钱扣", "存入零钱")) {
            return Facts.WECHAT_BALANCE;
        }
        return "";
    }

    private static Long transactionTime(String text) {
        Matcher found = DATE.matcher(text);
        if (!found.find()) {
            return null;
        }
        try {
            LocalDateTime local = LocalDateTime.of(Integer.parseInt(found.group(1)), Integer.parseInt(found.group(2)),
                Integer.parseInt(found.group(3)), Integer.parseInt(found.group(4)), Integer.parseInt(found.group(5)),
                found.group(6) == null ? 0 : Integer.parseInt(found.group(6)));
            return local.atZone(CHINA).toInstant().toEpochMilli();
        } catch (DateTimeException invalid) {
            return null;
        }
    }

    private static boolean validTime(Long time, long now, Page page, String text) {
        if (time != null) {
            return time <= now + FUTURE_TOLERANCE;
        }
        if (text.contains("账单详情")) {
            return false;
        }
        if (page == Page.PAYMENT || page == Page.TRANSFER) {
            return true;
        }
        return page == Page.GIFT && Facts.any(text, "红包发送成功", "发红包成功", "红包已发送", "红包已发出");
    }

    private static final class Value {
        private final Long cents;
        private final String sign;
        private final int rank;

        private Value(Long cents, String sign, int rank) {
            this.cents = cents;
            this.sign = sign;
            this.rank = rank;
        }
    }
}
