package cn.jingzhang.local;

import org.json.JSONException;
import org.json.JSONObject;

import java.util.List;
import java.util.Objects;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 分开保存付款事实、分类依据和个人备注。只保存短字段，不保存原始通知或页面。
 *
 * @author Codex
 * @date 2026/12/28
 */
final class PurchaseDetails {
    static final String USER = "手动";
    static final String RULE = "商户规则";
    static final String LINK = "关联消费";
    static final String LEGACY = "旧版记录";
    static final String BILL = "账单分类";
    static final String BILL_TIME = "账单时间";
    static final String INVESTMENT = "基金定投";
    private static final String TOUCH = "碰一下";
    private static final String ONLINE = "线上交易";
    private static final String PRICE = "\\s*[:为]?\\s*-?\\s*(?:人民币|¥)?\\s*"
        + "(\\d{1,10}(?:\\.\\d{1,2})?)(?![.\\d]|,\\d)";
    private static final Pattern GROSS = Pattern.compile("(?:原价|订单原价|订单金额|商品总价)" + PRICE);
    private static final Pattern SAVED = Pattern.compile("(?:优惠金额|已优惠|已省|立减|优惠)" + PRICE);
    private static final int MIN_PRODUCT_LENGTH = 2;
    private static final String PRODUCT_LABEL = "(?:商品说明|商品名称|商品详情|商品信息|商品或服务|订单内容|消费项目|商品)";
    private static final Pattern RECEIPT_PRODUCT = Pattern.compile("^" + PRODUCT_LABEL + "(?:\\s*[: ]\\s*(.*))?$");
    private static final Pattern NON_PRODUCT = Pattern.compile("联系方式|电话|地址|小区|楼栋|单元|姓名|用户|备注|"
        + "收款|付款|支付|银行|钱包|余额|优惠|立减|交易|订单|到账|商户|门店|商家|完成|返回|广告|奖励|领券|红包|"
        + "点击|查看|推荐|时间|消息|发票|\\d(?:[ -]?\\d){4}|[¥￥$@:<>]|\\d+\\.\\d+元");
    private static final Pattern GOODS = Pattern.compile(PRODUCT_LABEL
        + "\\s*[:：]\\s*([^，,。;；|【】<>\\n]{1,100}?)"
        + "(?=\\s*(?:[，,。;；|【】<>]|支付方式|付款方式|交易金额|订单号|金额|实付|交易时间|收款方|商家|商户|¥)|$)");
    private static final Pattern ORDER_LABEL = Pattern.compile("(?:美团外卖|美团|饿了么|京东|拼多多|淘宝闪购|淘宝|天猫|外卖)"
        + "(?:订单|消费|支付|交易)?|订单|商品|消费记录");
    private static final Pattern PRIVATE = Pattern.compile("https?://|www\\.|密码|验证码|校验码|安全码|卡号|尾号|"
        + "手机号|收货|配送地址|联系人|身份证|订单号|交易单号|取件码|取餐码|\\d{6,}|[A-Za-z0-9_-]{20,}|@",
        Pattern.CASE_INSENSITIVE);

    /**
     * 从商品字段提取的简短描述。
     */
    private String product;

    /**
     * 商品说明的提供方，手动清空也是有效选择。
     */
    private String productSource;

    /**
     * 商户来自哪条记账途径。
     */
    private String merchantSource;

    /**
     * 配送通知与实付记录的匹配依据，不保留通知正文。
     */
    private String deliveryBasis;

    /**
     * 云闪付与买单吧同额同卡已核实，保留另一条提醒时间以核对三方时差。
     */
    private Long cardNoticeTime;

    /**
     * 只有用户填写的备注。
     */
    private String note;

    /**
     * 由明确字样识别的交易场景。
     */
    private String scene;

    /**
     * 交易时间的实际依据，合并其他来源时保留。
     */
    private String timeBasis;

    /**
     * 仅为保留 0.4.0 的旧字段而随原账密文读写，不参与分类、合并或导出。
     */
    private String legacyRating;

    /**
     * 一级分类下的细分用途。
     */
    private String subcategory;

    /**
     * 是什么信息决定了分类。
     */
    private String basis;

    /**
     * 与实付、优惠核算一致的原价，单位为人民币分。
     */
    private Long original;

    /**
     * 经核算的优惠额，单位为人民币分。
     */
    private Long discount;

    /**
     * 编辑或合并时保护界面正在使用的快照。
     */
    PurchaseDetails copy() {
        PurchaseDetails result = new PurchaseDetails();
        result.product = product;
        result.productSource = productSource;
        result.merchantSource = merchantSource;
        result.deliveryBasis = deliveryBasis;
        result.cardNoticeTime = cardNoticeTime;
        result.note = note;
        result.scene = scene;
        result.timeBasis = timeBasis;
        result.legacyRating = legacyRating;
        result.subcategory = subcategory;
        result.basis = basis;
        result.original = original;
        result.discount = discount;
        return result;
    }

    String product() {
        return Objects.toString(product, "");
    }

    String productSource() {
        return Objects.toString(productSource, "");
    }

    String merchantSource() {
        return Objects.toString(merchantSource, "");
    }

    void setMerchantSource(String value) {
        merchantSource = value;
        deliveryBasis = null;
    }

    void copyMerchantSource(PurchaseDetails other) {
        merchantSource = other.merchantSource;
        deliveryBasis = other.deliveryBasis;
    }

    String deliveryBasis() {
        return Objects.toString(deliveryBasis, "");
    }

    void setCardNoticeTime(Long value) {
        cardNoticeTime = value;
    }

    Long cardNoticeTime() {
        return cardNoticeTime;
    }

    void delivery(String platform, String reason) {
        merchantSource = platform + "配送通知";
        deliveryBasis = reason;
        if (scene().isEmpty() || ONLINE.equals(scene)) {
            scene = "即时配送";
        }
    }

    String note() {
        return Objects.toString(note, "");
    }

    void setNote(String value) {
        note = value;
    }

    String scene() {
        return Objects.toString(scene, "");
    }

    /**
     * 还款与普通转账都不计入消费，但在数据分析中可分开核对。
     */
    void repayment() {
        scene = "还款";
    }

    /**
     * 用户确认或收到明确的基金定投扣款结果后标注本金。
     */
    void investment() {
        scene = INVESTMENT;
    }

    void clearInvestment() {
        if (INVESTMENT.equals(scene)) {
            scene = null;
            if (ServiceNotice.FUND_BASIS.equals(basis)) {
                classify("", "");
            }
        }
    }

    String timeBasis() {
        return Objects.toString(timeBasis, "");
    }

    void setTimeBasis(String value) {
        timeBasis = value;
    }

    /**
     * 用户对上下文的修改与金额校正独立生效。
     */
    boolean hasPersonalDetails() {
        return USER.equals(basis) || USER.equals(productSource) || !note().isEmpty();
    }

    String subcategory() {
        return Objects.toString(subcategory, "");
    }

    String basis() {
        return Objects.toString(basis, "");
    }

    Long original() {
        return original;
    }

    Long discount() {
        return discount;
    }

    /**
     * 同时更新细分用途和判断依据，防止旧依据残留。
     */
    void classify(String child, String reason) {
        subcategory = child;
        basis = reason;
    }

    /**
     * 主动选择的其他类和自定义细类都算已分类。
     */
    boolean unclassified() {
        return subcategory().isEmpty() && !USER.equals(basis) && !RULE.equals(basis);
    }

    /**
     * 在已校验的单笔交易区取明确标注的商品。键值可在同一控件或相邻两行，
     * 多个不同商品、地址、付款方式、营销等字段不作为用途，也不保留页面原文。
     */
    void readReceipt(List<String> lines, Source source) {
        String product = "";
        for (int index = 0; index < lines.size(); index++) {
            Matcher label = RECEIPT_PRODUCT.matcher(lines.get(index));
            if (!label.matches()) {
                continue;
            }
            String value = Objects.toString(label.group(1), "").trim();
            if (value.isEmpty() && index + 1 < lines.size()) {
                value = lines.get(index + 1).trim();
            }
            boolean conflict = !product.isEmpty() && !value.equals(product);
            if (!safeProduct(value) || conflict) {
                return;
            }
            product = value;
        }
        if (!product.isEmpty()) {
            setProduct(product, source.label());
        }
    }

    static boolean productLine(List<String> lines, int index) {
        if (RECEIPT_PRODUCT.matcher(lines.get(index)).matches()) {
            return true;
        }
        if (index == 0) {
            return false;
        }
        Matcher label = RECEIPT_PRODUCT.matcher(lines.get(index - 1));
        return label.matches() && Objects.toString(label.group(1), "").isEmpty();
    }

    private static boolean safeProduct(String value) {
        if (value.length() < MIN_PRODUCT_LENGTH || value.length() > Facts.FIELD_LIMIT) {
            return false;
        }
        return !NON_PRODUCT.matcher(value).find() && !PRIVATE.matcher(value).find()
            && !RECEIPT_PRODUCT.matcher(value).matches();
    }

    /**
     * 只从明确标注的商品字段中取值，不把通知正文当商品。
     */
    void readNotice(String text, Source source, Entry row) {
        Matcher goods = GOODS.matcher(text);
        if (goods.find()) {
            String value = goods.group(1).trim();
            if (!goods.find() && !NON_PRODUCT.matcher(value).find()) {
                setProduct(value, source.label());
            }
        }
        readScene(text);
        if (row.getKind() == Entry.Kind.EXPENSE && row.getCents() != null) {
            prices(row, single(GROSS, text), single(SAVED, text));
        }
    }

    /**
     * 只有明确且唯一的价格字段才用于复核。多项优惠不推算。
     */
    private static Long single(Pattern label, String text) {
        Matcher match = label.matcher(text);
        if (!match.find()) {
            return null;
        }
        Long amount = Money.parse(match.group(1));
        return match.find() ? null : amount;
    }

    /**
     * 单独保留有明确依据的消费方式，避免把网上交易猜成订阅。
     */
    void readScene(String text) {
        if (Facts.any(text, "碰一下立减", "碰一碰支付", "碰一下支付", "碰一碰立减")) {
            scene = TOUCH;
        } else if (Facts.any(text, "自动续费", "连续包月", "连续包季", "连续包年", "会员续费成功")) {
            scene = "自动续费";
        } else if (text.contains("淘宝闪购")) {
            scene = "即时配送";
        } else if (Facts.any(text, "外卖", "饿了么")) {
            scene = "外卖";
        } else if (Facts.any(text, "网上交易", "线上交易", "网络交易")) {
            scene = ONLINE;
        } else if (Facts.any(text, "扫码付款", "扫码支付", "二维码支付")) {
            scene = "扫码支付";
        }
    }

    /**
     * 丢弃可能含联系方式、私密信息或冗长编号的外部商品字段。
     */
    void setProduct(String value, String source) {
        String text = Facts.tidy(value);
        if (!USER.equals(source)) {
            boolean placeholder = text.isEmpty() || "/".equals(text) || "-".equals(text) || "无".equals(text);
            if (placeholder || PRIVATE.matcher(text).find()) {
                return;
            }
        }
        product = Facts.shortField(text);
        productSource = source;
    }

    /**
     * 只有原价减优惠等于当前人民币实付时才保留价格细节。
     */
    void prices(Entry row, Long gross, Long saved) {
        boolean expense = row.getKind() == Entry.Kind.EXPENSE && row.getForeign() == null;
        boolean complete = gross != null && saved != null && row.getCents() != null;
        boolean valid = expense && complete && saved >= 0 && gross > saved && gross - saved == row.getCents();
        original = valid ? gross : null;
        discount = valid ? saved : null;
    }

    /**
     * 优先采用订单明示的商品，其余凭证补缺。用户清空或编辑的商品不从旧账单恢复。
     */
    boolean supplement(Entry row, Entry incoming) {
        PurchaseDetails extra = incoming.details();
        boolean changed = false;
        boolean canFill = product().isEmpty() || betterProduct(row, incoming);
        canFill = canFill && !USER.equals(productSource);
        if (canFill && !extra.product().isEmpty()) {
            product = extra.product;
            productSource = extra.productSource;
            changed = true;
        }
        boolean general = scene().isEmpty() || ONLINE.equals(scene);
        boolean stronger = general && !extra.scene().isEmpty() && !scene().equals(extra.scene());
        boolean touch = TOUCH.equals(extra.scene()) && !TOUCH.equals(scene);
        boolean updateScene = stronger || touch;
        if (updateScene && !row.investment()) {
            scene = extra.scene;
            changed = true;
        }
        if (original == null && extra.original != null) {
            prices(row, extra.original, extra.discount);
            changed |= original != null;
        }
        return changed;
    }

    boolean genericProduct() {
        return ORDER_LABEL.matcher(product()).matches();
    }

    private boolean betterProduct(Entry row, Entry incoming) {
        if (row.getEdited()) {
            return false;
        }
        PurchaseDetails extra = incoming.details();
        if (extra.genericProduct() || extra.product().equals(product())) {
            return false;
        }
        boolean detailed = incoming.from(Source.Family.RECEIPT) || incoming.from(Source.Family.BILL);
        if (detailed && genericProduct()) {
            return true;
        }
        return row.from(Source.Family.ORDER) && (genericProduct() || incoming.from(Source.Family.ORDER));
    }

    /**
     * 仅写入本机加密行，分享文件使用独立的字段白名单。
     */
    JSONObject encode() throws JSONException {
        JSONObject data = new JSONObject();
        data.put("product", product);
        data.put("productSource", productSource);
        data.put("merchantSource", merchantSource);
        data.put("deliveryBasis", deliveryBasis);
        data.put("cardNoticeTime", cardNoticeTime);
        data.put("note", note);
        data.put("scene", scene);
        data.put("timeBasis", timeBasis);
        if (legacyRating != null) {
            data.put("rating", legacyRating);
        }
        data.put("subcategory", subcategory);
        data.put("basis", basis);
        data.put("original", original);
        data.put("discount", discount);
        return data;
    }

    /**
     * 旧版只有一个混合商户字段，不能从中推测具体商品。
     */
    void restore(Entry row, JSONObject data) {
        if (data == null) {
            merchantSource = row.getMerchant().isEmpty() ? "" : LEGACY;
            basis = row.getEdited() ? USER : LEGACY;
            timeBasis = LEGACY;
            return;
        }
        product = data.optString("product", "");
        productSource = data.optString("productSource", "");
        merchantSource = data.optString("merchantSource", "");
        deliveryBasis = data.optString("deliveryBasis", "");
        cardNoticeTime = data.isNull("cardNoticeTime") ? null : data.optLong("cardNoticeTime");
        note = data.optString("note", "");
        scene = data.optString("scene", "");
        timeBasis = data.optString("timeBasis", "");
        legacyRating = data.isNull("rating") ? null : data.optString("rating", "");
        subcategory = data.optString("subcategory", "");
        basis = data.optString("basis", "");
        if (data.has("original") && data.has("discount")) {
            prices(row, data.optLong("original"), data.optLong("discount"));
        }
    }
}
