package cn.jingzhang.local;

import android.widget.LinearLayout;

/**
 * 权限确认页直接说明作用、授权范围与停止方式。更详细的统计和存储规则按主题展开。
 *
 * @author Codex
 * @date 2026/12/30
 */
final class Guides extends Ui {
    Guides(MainActivity host) {
        super(host);
    }

    /**
     * 通知访问授权的范围和实际处理范围需要同时可见。
     */
    LinearLayout automatic() {
        LinearLayout box = column();
        add(box, option(R.drawable.v_bell, "需要通知使用权", "系统授权可读取多种通知。静账仅处理启用后所选来源的提醒。", null));
        rule(box);
        add(box, option(R.drawable.v_lock, "在本机识别", "微信只匹配支付或银行提醒标题，不保存通知正文。配送进度只补已有付款的店名。", null));
        rule(box);
        add(box, option(R.drawable.v_wallet, "外币按公开汇率估算", "可联网下载整张汇率表，不上传账单。", null));
        rule(box);
        add(box, option(R.drawable.v_settings, "可随时暂停或撤销授权", "汇率和应用更新分别在守护的设置中管理。", null));
        return box;
    }

    /**
     * 支付页识别与普通通知分开授权，保留两个平台各自的匹配限制。
     */
    LinearLayout payment(boolean wechat) {
        LinearLayout box = column();
        String name = wechat ? "微信" : "支付宝";
        add(box, option(R.drawable.v_phone, "单独授权无障碍服务", "系统可提供屏幕内容，包括无关文字。静账只接收" + name + "窗口事件。", null));
        rule(box);
        String method = wechat ? "仅在三种共用窗口中，先用系统搜索。未命中时，在本机逐个比对控件的固定字样。"
            : "在本机比对固定字样，补记碰一碰、余额宝等付款。";
        add(box, option(R.drawable.v_scan, "先核实支付标记", method, null));
        rule(box);
        String fields = wechat ? "仅从支付、红包、转账结果和单笔详情提取金额、时间、商户、付款方式。"
            : "仅从付款成功页提取实付金额、商户和付款方式。";
        add(box, option(R.drawable.v_ledger, "确认结果后才记账", fields + "页面不可读时可能漏记。", null));
        rule(box);
        add(box, option(R.drawable.v_lock, "跳过聊天、输入和密码页", "不截屏、不代点、不保存页面原文。可关闭识别并在系统中撤销授权。", null));
        return box;
    }

    LinearLayout background() {
        LinearLayout box = column();
        add(box, option(R.drawable.v_shield, "静账", "开启自动记账并授权。可选常驻守护。", null));
        rule(box);
        add(box, option(R.drawable.v_phone, "小米应用信息", "经常断线时检查自启动和省电限制，保留支付保护。", null));
        rule(box);
        add(box, option(R.drawable.v_bank, "银行或信用卡应用", "检查通知开关和交易提醒门槛。无需公开锁屏金额。", null));
        rule(box);
        add(box, option(R.drawable.v_bell, "重启后解锁", "强制停止后需重开静账。重连仅核对授权后 12 小时内仍可见的通知。", null));
        return box;
    }

    LinearLayout rates() {
        LinearLayout box = column();
        add(box, option(R.drawable.v_wallet, "≈ 表示估算", "首次换算后金额固定，可在账目详情改成银行结算额。", null));
        rule(box);
        add(box, option(R.drawable.v_chart, "欧洲央行参考汇率", "优先使用 12 小时内的缓存。需要更新时向 Frankfurter 请求整张汇率表。", null));
        rule(box);
        add(box, option(R.drawable.v_lock, "原币保留在本机", "断网时保留原币，恢复联网后重试。关闭联网更新时可手填人民币金额。", null));
        gap(box, 8);
        add(box, small("服务方可见网络地址和请求时间，不会收到卡号、交易金额、交易日期或通知内容。"));
        return box;
    }

    /**
     * 不可恢复的数据丢失风险独立显示，不随技术细节折叠。
     */
    LinearLayout privacy() {
        LinearLayout box = column();
        add(box, option(R.drawable.v_lock, "本机加密 · 无云同步", "私有目录保存账目，密钥由 Android 密钥库保护，不参加系统云备份。", null));
        gap(box, 6);
        android.widget.TextView warning = text("卸载、清除数据或重置手机会丢失账本。请用相同签名覆盖安装。", 13, AMBER, true);
        warning.setBackground(surface(SAND, 14));
        pad(warning, 14, 12);
        add(box, warning);
        gap(box, 10);
        disclosure(box, "网络与版本更新", small("汇率和版本检查独立。GitHub 自动检查默认关闭。服务方可见网络地址和请求时间。"
            + "选定更新后才会下载，校验版本、签名和摘要后由系统确认安装。账单不上传。"));
        rule(box);
        disclosure(box, "通知与支付页", small("不读取通讯录、短信箱或相册，不保存通知原文和验证码。只处理已启用来源。"
            + "配送线索仅在内存短暂保留，为已有交易补商户和分类。监听中断仅本机记录时间。\n\n"
            + "微信和支付宝页面识别默认关闭，各自授权。微信只处理支付结果和单笔详情，支付宝只处理付款成功页。"
            + "跳过聊天、密码和输入页，不截屏、不代点，不保存页面原文。"));
        rule(box);
        disclosure(box, "删除与导出", small("商户、商品摘要、分类规则和备注随账本加密保存。删除后保留不可直接阅读的防重识别码。"
            + "通知里的商户、卡尾号和应用名只能作为线索，不能作为付款凭证。\n\n"
            + "手动导出的分析文件为明文，默认隐藏商户名、商品、个人备注和自定义分类名。请妥善保管，静账不会发送给 AI。"));
        return box;
    }
}
