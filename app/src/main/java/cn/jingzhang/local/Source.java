package cn.jingzhang.local;

import java.util.HashMap;
import java.util.Map;

/**
 * 只在包名匹配且该来源已启用时提取正文。
 */
enum Source {
    /**
     * 招行手机银行。
     */
    CMB("招商银行", Family.BANK, "招商银行", "cmb.pb"),
    /**
     * 招行信用卡。
     */
    CMB_CREDIT("掌上生活", Family.BANK, "招商银行信用卡", "com.cmbchina.ccd.pluto.cmbActivity"),
    /**
     * 交行手机银行。
     */
    BOCOM("交通银行", Family.BANK, "交通银行", "com.bankcomm.Bankcomm"),
    /**
     * 交行信用卡。
     */
    BOCOM_CREDIT("买单吧", Family.BANK, "交通银行信用卡", "com.bankcomm.maidanba"),
    /**
     * 广发手机银行。
     */
    CGB("广发银行", Family.BANK, "广发银行", "com.cgbchina.xpt"),
    /**
     * 广发信用卡。
     */
    CGB_CREDIT("发现精彩", Family.BANK, "广发银行信用卡", "com.cs_credit_bank"),
    /**
     * 微信官方支付提醒。
     */
    WECHAT("微信支付", Family.WALLET, "", "com.tencent.mm"),
    /**
     * 另行授权的微信交易结果页面。
     */
    WECHAT_PAGE("微信支付页", Family.RECEIPT, ""),
    /**
     * 有交易时间的微信单笔详情，与实时支付页交叉核对。
     */
    WECHAT_DETAIL("微信账单详情", Family.RECEIPT, ""),
    /**
     * 兼容 0.2.0 账本中已经保存的来源值，新版本不再生成。
     */
    WECHAT_IMAGE("微信截图", Family.RECEIPT, ""),
    /**
     * 支付宝提醒。
     */
    ALIPAY("支付宝", Family.WALLET, "", "com.eg.android.AlipayGphone"),
    /**
     * 另行授权的支付宝支付结果页面。
     */
    ALIPAY_PAGE("支付宝支付页", Family.RECEIPT, ""),
    /**
     * 银联动账提醒。
     */
    UNION("云闪付", Family.WALLET, "", "com.unionpay"),
    /**
     * 小米钱包或智能卡。
     */
    MI("小米钱包", Family.WALLET, "", "com.mipay.wallet", "com.miui.tsmclient"),
    /**
     * 美团主应用和外卖。
     */
    MEITUAN("美团", Family.ORDER, "", "com.sankuai.meituan", "com.sankuai.meituan.takeoutnew"),
    /**
     * 外卖应用。
     */
    ELE("饿了么", Family.ORDER, "", "me.ele"),
    /**
     * 淘宝订单。
     */
    TAO("淘宝", Family.ORDER, "", "com.taobao.taobao"),
    /**
     * 京东订单。
     */
    JD("京东", Family.ORDER, "", "com.jingdong.app.mall"),
    /**
     * 拼多多订单。
     */
    PDD("拼多多", Family.ORDER, "", "com.xunmeng.pinduoduo"),
    /**
     * 用户另外选择的短信应用通知，不读取短信数据库。
     */
    MESSAGE("银行短信通知", Family.MESSAGE, "", "com.android.mms", "com.android.messaging",
        "com.google.android.apps.messaging"),
    /**
     * 个人对账文件。
     */
    WECHAT_BILL("微信账单", Family.BILL, ""),
    /**
     * 支付宝个人对账文件。
     */
    ALIPAY_BILL("支付宝账单", Family.BILL, ""),
    /**
     * 在本机手动填写。
     */
    MANUAL("手动记录", Family.MANUAL, "");

    enum Family {
        /**
         * 银行和信用卡。
         */
        BANK,
        /**
         * 移动支付。
         */
        WALLET,
        /**
         * 消费平台。
         */
        ORDER,
        /**
         * 短信应用。
         */
        MESSAGE,
        /**
         * 对账文件。
         */
        BILL,
        /**
         * 支付结果或账单详情。
         */
        RECEIPT,
        /**
         * 手工输入。
         */
        MANUAL
    }

    private static final Map<String, Source> PACKAGES = new HashMap<>();

    static {
        for (Source source : values()) {
            for (String name : source.packages) {
                PACKAGES.put(name, source);
            }
        }
    }

    private final String label;
    private final Family family;
    private final String bank;
    private final String[] packages;

    Source(String label, Family family, String bank, String... packages) {
        this.label = label;
        this.family = family;
        this.bank = bank;
        this.packages = packages;
    }

    static Source find(String packageName) {
        return PACKAGES.get(packageName);
    }

    String label() {
        return label;
    }

    String bank() {
        return bank;
    }

    Family family() {
        return family;
    }

    String switchKey() {
        if (family == Family.BANK) {
            return "source_" + bank.replace("信用卡", "");
        }
        if (family == Family.ORDER || family == Family.MESSAGE) {
            return "source_" + family.name();
        }
        return "source_" + name();
    }
}
