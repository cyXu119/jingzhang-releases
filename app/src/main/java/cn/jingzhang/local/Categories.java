package cn.jingzhang.local;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * 分类选项与识别关键词共用一份目录。先匹配具体消费，再考虑宽泛的平台名称。
 *
 * @author Codex
 * @date 2026/12/28
 */
final class Categories {
    static final String UNASSIGNED = "待分类";
    static final String MERCHANT = "商户";
    static final String PRODUCT = "商品";
    static final String PLATFORM = "平台推断";
    static final String NOTIFICATION = "通知关键词";
    static final String HISTORY = "相同商户的历史手选分类";
    private static final String RENEWAL_BASIS = "续费标记";
    private static final int MIN_SHOP_LENGTH = 2;
    private static final String RENEWAL = "自动续费";
    private static final String MEDIA = "订阅/影音会员";
    private static final String SOFTWARE = "订阅/软件服务";
    private static final String MEMBERSHIP = "订阅/会员续费";
    static final String[] PARENTS = {
        "餐饮", "日用", "交通", "购物", "居家", "订阅", "数码", "娱乐", "健康", "学习", "旅行", "人情", Facts.GIFT, Facts.OTHER
    };
    private static final Pattern GENERIC = Pattern.compile("(?:(?:支付宝|微信支付|微信|财付通|云闪付|银联|"
        + "美团|饿了么|京东|抖音|淘宝|淘宝闪购|拼多多|天猫|网联|快钱|小米钱包|美团外卖|网银在线|京东金融|蚂蚁|淘宝天猫)"
        + "(?:快捷|在线|网络|扫码|免密|特约|支付|扣款|交易|订单|消费|平台|钱包|商城|外卖|商户|服务|中国|有限公司"
        + "|红包|转账|收款码|收款|付款|技术|清算|科技|小程序|个人|二维码|余额|零钱|充值|转出)*)"
        + "|(?:个人|商户|商家|特约|经营)?(?:收款码|收款|收款方|付款码|二维码|码牌)"
        + "|(?:零钱通?|余额宝?|储蓄卡|借记卡|信用卡|银行卡|一卡通|白条|花呗|还款|还信用卡|月付|卡支付)"
        + "|[\\p{L}]{0,14}银行(?:信用卡|储蓄卡|借记卡|股份有限公司|卡中心|信用卡中心|卡|支付)?"
        + "|(?:快捷|网上|线上|网络|扫码|二维码|刷卡|银行卡|信用卡|移动)?"
        + "(?:支付|收款|消费|交易|扣款|支出|商户|付款|收款码|收款方|订单|转账|还款|红包|未知|其他|个人|暂无|无)"
        + "|.*(?:支付科技有限公司|支付有限公司|备付金|特约商户|待补充|尾号|•••).*|[^\\p{L}]+");
    private static final Pattern SPACES = Pattern.compile("[\\s·_（）()\\-—/.:]+");
    private static final Pattern SHOP_FORMAT = Pattern.compile("[\\s()]+");
    private static final Pattern MULTI_PURPOSE = Pattern.compile("便利店|便利超市|生活超市|综合超市|商场服务台|"
        + "综合商店|百货商场|生活广场|生活服务中心|聚合收款|超市收银台");
    private static final Pattern SUPPLIES = Pattern.compile("(?:酒店|宾馆|医院|饭店|咖啡|奶茶|火锅|地铁|药房|"
        + "电影院|民宿|烘焙|航空|餐饮|早餐|口腔)(?:专用|同款)?(?:设备|配件|培训|器材|用品|耗材|"
        + "原材料|原料|管理软件|模型|玩具|布草|加盟|家具)|咖啡机|面包机|充电桩配件");
    private static final Pattern MARKETPLACE = Pattern.compile("淘宝闪购|美团外卖|美团|饿了么|淘宝|天猫|京东|拼多多|抖音");
    private static final String[][] PRESETS = {
        {"健康/药品", "药房", "药店", "大药", "医药", "买药", "药品", "布洛芬", "感冒药", "感冒灵", "止咳糖浆",
            "退烧药", "药片", "药用胶囊", "医用口罩", "创可贴", "体温计", "处方药", "药品费"},
        {"健康/医疗", "医院", "诊所", "体检", "挂号", "医疗", "门诊", "牙科", "口腔", "卫生院", "社区卫生服务中心", "急诊"},
        {"健康/运动", "健身", "游泳馆", "羽毛球馆"},
        {"交通/加油充电", "加油", "中石化", "中石油", "充电桩", "充电费", "特来电"},
        {"居家/水电燃气", "水费", "电费", "燃气", "国家电网", "南方电网", "自来水公司", "供电公司"},
        {"居家/房屋物业", "房租", "物业", "租金"},
        {"居家/通信", "宽带", "话费", "手机充值", "移动充值", "联通充值", "电信充值", "流量包", "流量充值"},
        {"居家/家政维修", "家政", "保洁", "维修费"},
        {"交通/打车", "打车", "滴滴", "网约车", "出租车", "高德出行", "曹操出行"},
        {"交通/公共交通", "地铁", "公交", "轨道交通", "通勤", "乘车码"},
        {"交通/停车过路", "停车", "高速", "通行费", "路桥费"},
        {"交通/铁路", "高铁", "铁路", "12306", "火车票"},
        {"交通/骑行", "单车", "骑行"},
        {"旅行/机票", "机票", "航旅", "航空"},
        {"旅行/住宿", "酒店", "宾馆", "民宿", "旅馆"},
        {"旅行/景点", "景区", "景点", "乐园门票"},
        {"学习/书籍文具", "图书", "书店", "文具", "书城", "绘本", "真题", "教辅", "教材", "字帖", "练习册",
            "中性笔", "铅笔", "课本"},
        {"学习/课程", "课程", "培训", "教育", "网课", "英语班", "辅导班", "补习班"},
        {SOFTWARE, "软件订阅", "网盘会员", "云存储会员", "软件会员", "chatgpt plus"},
        {MEDIA, "视频会员", "音乐会员", "爱奇艺会员", "优酷会员", "哔哩哔哩大会员"},
        {MEMBERSHIP, "连续包月", "连续包年", RENEWAL, "连续包季", "会员续费"},
        {"数码/软件服务", "云服务", "云存储", "网盘", "chatgpt", "openai", "icloud", "软件服务"},
        {"娱乐/影音", "爱奇艺", "腾讯视频", "网易云音乐", "哔哩哔哩"},
        {"数码/设备配件", "电脑", "耳机", "数码", "手机壳", "键盘", "鼠标", "充电器", "显示器", "数据线",
            "充电线", "手机配件", "充电头", "移动电源", "钢化膜", "硬盘", "路由器", "转接线", "蓝牙音箱"},
        {"娱乐/电影演出", "影城", "电影", "演出", "剧院", "猫眼", "淘票票"},
        {"娱乐/游戏", "游戏", "点券", "steam"},
        {"购物/服饰鞋包", "服饰", "服装", "鞋店", "衣服", "衬衫", "羽绒服", "运动鞋", "袜子", "外套", "长裤", "短袖"},
        {"购物/母婴", "母婴", "纸尿裤"},
        {"购物/美妆护肤", "美妆", "护肤", "化妆品", "护肤面膜", "口红"},
        {"日用/个人护理", "理发店", "理发工作室", "美发沙龙", "美发店", "理发馆", "剪发服务", "洗剪吹", "快剪店"},
        {"日用/生活用品", "洗衣液", "卫生纸", "纸巾", "牙膏", "洗发水", "沐浴露", "日用品", "抽纸", "洗洁精",
            "面巾纸", "卷纸", "洗手液", "垃圾袋", "牙刷", "牙线", "香皂", "保鲜膜", "洗衣粉", "洗衣凝珠", "湿巾"},
        {"日用/便利店", "便利店", "便利超市", "美宜佳", "便利蜂", "罗森便利", "全家便利", "7-eleven", "苏果便利", "好邻居便利"},
        {"日用/生鲜", "生鲜", "菜场", "盒马", "水果", "买菜", "菜市场", "朴朴"},
        {"日用/超市", "超市", "商超", "山姆", "沃尔玛", "大润发", "永辉", "苏果"},
        {"餐饮/咖啡茶饮", "咖啡", "奶茶", "茶饮", "茶百道", "瑞幸", "星巴克", "霸王茶姬", "蜜雪冰城", "喜茶", "库迪"},
        {"餐饮/烘焙零食", "烘焙", "面包", "蛋糕", "零食", "甜品"},
        {"餐饮/早餐", "早餐", "早饭", "包子铺", "早点铺", "早点店", "早餐铺"},
        {"餐饮/正餐", "餐厅", "饭店", "面馆", "食堂", "汉堡", "肯德基", "麦当劳", "火锅", "食府", "披萨", "小吃",
            "午餐", "晚餐", "午饭", "晚饭", "快餐", "米线", "麻辣烫", "烧烤", "盖饭", "便当",
            "螺蛳粉", "螺狮粉", "米粉店", "黄焖鸡", "沙县小吃", "麻辣香锅", "馄饨", "饺子馆", "炸鸡", "牛肉面",
            "牛肉粉", "羊肉粉", "酸辣粉", "汤粉", "炒粉", "肉夹馍", "麻辣拌", "盖浇饭", "米粉套餐", "炒饭",
            "猪脚饭", "鸡腿饭", "卤肉饭", "酸菜鱼", "肠粉", "煎饼", "拌面", "拉面", "水饺", "小笼包", "粥铺"},
        {"餐饮/餐饮权益", "超级吃货卡", "外卖神券包"},
        {"人情/礼物", "礼品", "礼物", "鲜花"},
        {"人情/随礼", "随礼", "礼金"}
    };
    private static final String[][] BROAD = {
        {"餐饮/外卖", "外卖", "饿了么"}, {"餐饮", "餐饮", "美食", "餐费"}, {"购物", "购物", "商城", "百货", "淘宝", "天猫", "拼多多", "京东"},
        {"旅行", "携程", "旅游"}, {"交通", "出行", "交通"}, {"订阅", "订阅", "续费"},
        {"娱乐", "视频", "音乐", "娱乐"}, {"日用", "日用", "日常用品"}, {"健康", "健康"}, {"学习", "学习"}
    };

    private Categories() {}

    /**
     * 升级时只用现存的具体商品或商户规则补全空分类，不把旧账按平台批量改写。
     */
    static void inferMissing(Entry row) {
        if (!row.needsCategory() || row.getEdited()) {
            return;
        }
        if (row.from(Source.Family.MANUAL) || row.details().hasPersonalDetails()) {
            return;
        }
        if (choose(row, row.details().product(), PRODUCT, PRESETS)) {
            return;
        }
        String merchant = row.getMerchant();
        boolean identifiable = !merchant.equals(row.getPlatform()) && !merchantKey(merchant).isEmpty();
        if (identifiable && !MULTI_PURPOSE.matcher(merchant).find()) {
            choose(row, merchant, MERCHANT, PRESETS);
        }
    }

    /**
     * 仅对可区分的商户使用记忆，支付通道、聚合平台和泛称都不建立规则。
     */
    static String merchantKey(String merchant) {
        String key = Facts.shop(merchant).toLowerCase(Locale.ROOT);
        String plain = SPACES.matcher(key).replaceAll("");
        if (plain.length() < MIN_SHOP_LENGTH || GENERIC.matcher(plain).matches()) {
            return "";
        }
        return key;
    }

    /**
     * 仅对学习样本消除空格、括号差异，保留括号内的分店名称。手工规则仍按原键保存。
     */
    static String learningKey(String merchant) {
        String key = merchantKey(merchant);
        return SHOP_FORMAT.matcher(key).replaceAll("");
    }

    /**
     * 提供基础分类，详细依据在入账前由同一套规则确定。
     */
    static String category(String text) {
        String path = match(text, PRESETS);
        if (path.isEmpty()) {
            path = match(text, BROAD);
        }
        return path.isEmpty() ? Facts.OTHER : parent(path);
    }

    /**
     * 先比较商品与具体商户，再依次考察通知摘要、账单分类和平台。
     */
    static void infer(Entry row, String hint, String origin) {
        if (!applicable(row)) {
            return;
        }
        String product = row.details().product();
        String shop = row.getMerchant();
        if (RENEWAL.equals(row.details().scene())) {
            String context = (product + " " + shop + " " + hint).toLowerCase(Locale.ROOT);
            String path = renewalPath(context);
            boolean known = RENEWAL_BASIS.equals(row.details().basis()) && !MEMBERSHIP.equals(path(row));
            if (!known || !MEMBERSHIP.equals(path)) {
                assign(row, path, RENEWAL_BASIS);
            }
            return;
        }
        String platform = row.getPlatform();
        boolean generic = shop.equals(platform) || merchantKey(shop).isEmpty();
        if (generic) {
            shop = "";
        }
        if (NOTIFICATION.equals(origin) && !platform.isEmpty()) {
            hint = hint.replace(platform, "");
        }
        if (choose(row, product, PRODUCT, PRESETS)) {
            return;
        }
        if (MULTI_PURPOSE.matcher(shop).find() || SUPPLIES.matcher(shop).find()) {
            hint = hint.replace(shop, "");
            shop = "";
        }
        if (choose(row, shop, MERCHANT, PRESETS)) {
            return;
        }
        if (choose(row, hint, origin, PRESETS) || choose(row, hint, origin, BROAD)) {
            return;
        }
        String basis = row.details().basis();
        boolean keep = NOTIFICATION.equals(basis) || PurchaseDetails.BILL.equals(basis);
        if (keep && !Facts.OTHER.equals(row.getCategory())) {
            return;
        }
        if (choose(row, product, PRODUCT, BROAD) || choose(row, shop, MERCHANT, BROAD)) {
            return;
        }
        if (!MARKETPLACE.matcher(platform).matches() && choose(row, platform, PLATFORM, PRESETS)) {
            return;
        }
        if (Facts.OTHER.equals(row.getCategory())) {
            row.details().classify("", "");
        }
    }

    /**
     * 明确续费后再细分服务类型，单纯的软件商户名不证明存在连续扣款。
     */
    private static String renewalPath(String context) {
        if (Facts.any(context, "视频", "音乐", "爱奇艺", "优酷", "哔哩哔哩", "芒果tv", "b站大会员")) {
            return MEDIA;
        }
        if (Facts.any(context, "软件", "网盘", "云存储", "chatgpt", "openai", "icloud")) {
            return SOFTWARE;
        }
        return MEMBERSHIP;
    }

    /**
     * 不自动覆盖手选分类、商户规则和已对上的原消费。
     */
    static boolean applicable(Entry row) {
        String basis = row.details().basis();
        boolean chosen = PurchaseDetails.USER.equals(basis) || PurchaseDetails.RULE.equals(basis)
            || PurchaseDetails.LINK.equals(basis);
        boolean spending = row.getKind() == Entry.Kind.EXPENSE || row.getKind() == Entry.Kind.REFUND;
        return spending && !chosen && !Facts.GIFT.equals(row.getCategory());
    }

    /**
     * 仅保存依据的类型，不保存命中关键词附近的原文。
     */
    private static boolean choose(Entry row, String text, String reason, String[][] catalog) {
        String path = match(text, catalog);
        if (path.isEmpty()) {
            return false;
        }
        assign(row, path, reason);
        return true;
    }

    /**
     * 根据目录顺序匹配，忽略英文字母大小写。
     */
    private static String match(String text, String[][] catalog) {
        if (text.isEmpty()) {
            return "";
        }
        String clean = SUPPLIES.matcher(Facts.withoutGateways(text)).replaceAll(" ");
        String key = clean.replace("淘宝闪购", "").toLowerCase(Locale.ROOT);
        for (String[] rule : catalog) {
            for (int i = 1; i < rule.length; i++) {
                if (key.contains(rule[i])) {
                    return rule[0];
                }
            }
        }
        return "";
    }

    /**
     * 将目录编码拆成两个可独立统计的字段。
     */
    static void assign(Entry row, String path, String reason) {
        // 闪购还可能买药、买菜。只有明确为餐食的订单才细分为外卖。
        boolean meal = "餐饮/正餐".equals(path) && !PurchaseDetails.USER.equals(reason)
            && !PurchaseDetails.RULE.equals(reason) && !PurchaseDetails.LINK.equals(reason) && !HISTORY.equals(reason);
        if (meal && Facts.any(row.details().scene(), "外卖", "即时配送")) {
            path = "餐饮/外卖";
        }
        row.setCategory(parent(path));
        int split = path.indexOf('/');
        row.details().classify(split < 0 ? "" : path.substring(split + 1), reason);
    }

    /**
     * 取分类路径的第一层。
     */
    static String parent(String path) {
        int split = path.indexOf('/');
        return split < 0 ? path : path.substring(0, split);
    }

    /**
     * 路径只用于配置与展示，未分类和手动的其他类分开显示。
     */
    static String label(Entry row) {
        if (row.investment()) {
            return "投资理财 · 基金定投";
        }
        if (row.needsCategory()) {
            return UNASSIGNED;
        }
        return display(path(row));
    }

    static String investmentBasis(Entry row) {
        return ServiceNotice.FUND_BASIS.equals(row.details().basis()) ? ServiceNotice.FUND_BASIS : PurchaseDetails.USER;
    }

    /**
     * 用可核实的来源描述可信程度，不把交易次数换算成未经验证的概率。
     */
    static String confidence(Entry row) {
        if (row.investment()) {
            return ServiceNotice.FUND_BASIS.equals(investmentBasis(row)) ? "明确扣款" : "手动确认";
        }
        String basis = row.details().basis();
        if (PurchaseDetails.USER.equals(basis) || PurchaseDetails.RULE.equals(basis)) {
            return "手动确认";
        }
        if (HISTORY.equals(basis)) {
            return "历史推断";
        }
        if (PLATFORM.equals(basis)) {
            return PLATFORM;
        }
        if (PurchaseDetails.BILL.equals(basis)) {
            return "账单明示";
        }
        return SpendingQuality.UNKNOWN.equals(SpendingQuality.purpose(row)) ? "依据不足" : "明细推断";
    }

    /**
     * 组合当前账目的分类路径。
     */
    static String path(Entry row) {
        String child = row.details().subcategory();
        return child.isEmpty() ? row.getCategory() : row.getCategory() + "/" + child;
    }

    /**
     * 将分类路径换成易读的两级名称。
     */
    static String display(String path) {
        return path.replace("/", " · ");
    }

    /**
     * 返回一级名称或所选一级下的全部子类。
     */
    static List<String> choices(String parent, Set<String> custom) {
        Set<String> names = new LinkedHashSet<>();
        if (parent.isEmpty()) {
            Collections.addAll(names, PARENTS);
        } else {
            for (String[][] group : new String[][][]{PRESETS, BROAD}) {
                for (String[] rule : group) {
                    addChild(names, parent, rule[0]);
                }
            }
        }
        for (String path : custom) {
            addChild(names, parent, path);
        }
        return new ArrayList<>(names);
    }

    /**
     * 只收录直接下级，排除重复的一级名称。
     */
    private static void addChild(Set<String> names, String root, String path) {
        int split = path.indexOf('/');
        if (root.isEmpty() && split < 0) {
            names.add(path);
        } else if (split >= 0 && parent(path).equals(root)) {
            names.add(path.substring(split + 1));
        }
    }
}
