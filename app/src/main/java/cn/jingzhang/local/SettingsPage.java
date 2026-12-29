package cn.jingzhang.local;

import android.app.AlertDialog;
import android.content.Intent;
import android.net.Uri;
import android.provider.Settings;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;

/**
 * 后台守护状态和数据来源均由用户直接控制。
 */
final class SettingsPage extends Ui {
    private final LinearLayout page;
    private final Options options;
    private final boolean access;
    private final boolean connected;

    SettingsPage(MainActivity host, LinearLayout page) {
        super(host);
        this.page = page;
        options = host.ledger().options();
        access = options.access();
        connected = access && options.enabled() && PaymentListener.connected();
    }

    void show() {
        AppUpdates updates = host.ledger().updates();
        LinearLayout title = row();
        fill(title, text("记账守护", 24, INK, true));
        title.addView(pill(updates.available() ? "发现新版" : "检查更新", GREEN, MINT, host::checkUpdates));
        add(page, title);
        gap(page, 7);
        add(page, text("通知在手机上识别，不上传账单。", 13, SUB, false));
        gap(page, 17);
        status();
        heading(page, "自动记账");
        LinearLayout capture = card();
        add(capture, toggle(R.drawable.v_home, "自动记账", "暂停后停止通知和支付页识别", options.enabled(),
            host::switchAutomatic));
        rule(capture);
        String guardState = "在通知栏显示连接状态，定期检查断线";
        if (options.guard()) {
            guardState = GuardService.active() ? "运行中 · 状态通知不展示消费明细" : "未运行 · 请检查后台限制或重新开启";
        }
        add(capture, toggle(R.drawable.v_shield, "常驻守护", guardState, options.guard(), host::guard));
        rule(capture);
        reviewAlerts(capture);
        rule(capture);
        add(capture, option(R.drawable.v_layers, "记账来源", "管理来源，查看各渠道最近的识别结果", this::sources));
        add(page, capture);

        heading(page, "微信补漏");
        LinearLayout wechat = card();
        add(wechat, toggle(R.drawable.v_wallet, "微信支付页识别", pageState(), options.pages(), this::pages));
        if (options.pages() && !WechatPageService.connected()) {
            add(wechat, pill("去系统开启无障碍服务", GREEN, MINT, this::openAccessibility));
            gap(wechat, 10);
        }
        rule(wechat);
        add(wechat, option(R.drawable.v_question, "转账、红包漏记排查", "用已有的单笔详情检测，无需再次付款", this::wechatHelp));
        add(page, wechat);

        heading(page, "支付宝补漏");
        LinearLayout alipay = card();
        add(alipay, toggle(R.drawable.v_wallet, "支付宝支付结果识别", alipayState(), options.alipayPages(),
            this::alipayPages));
        if (options.alipayPages() && !AlipayPageService.connected()) {
            add(alipay, pill("去系统授权支付宝结果识别", GREEN, MINT, this::openAlipayAccess));
            gap(alipay, 10);
        }
        rule(alipay);
        add(alipay, option(R.drawable.v_question, "碰一碰漏记排查", "核对实付和立减，查看最近一次识别结果", this::alipayHelp));
        add(page, alipay);

        heading(page, "外币消费");
        LinearLayout currency = card();
        String rates = options.onlineRates() ? "只下载整张公开汇率表，不发送交易信息" : "仅用有效缓存，无汇率时保留原币";
        add(currency, toggle(R.drawable.v_wallet, "联网更新汇率", rates, options.onlineRates(), () -> {
            options.onlineRates(!options.onlineRates());
            host.ledger().rates().request(false);
            host.render();
        }));
        rule(currency);
        add(currency, option(R.drawable.v_question, "人民币折算", host.ledger().rates().status(), this::exchange));
        add(page, currency);

        heading(page, "小米后台设置");
        LinearLayout background = card();
        add(background, option(R.drawable.v_settings, "应用信息", "查看自启动和省电策略", this::appInfo));
        rule(background);
        add(background, option(R.drawable.v_bell, "通知使用权", access ? "已授权，可随时撤销" : "尚未授权",
            host::notificationAccess));
        rule(background);
        add(background, option(R.drawable.v_question, "澎湃 OS 设置指南", "减少断线与漏记", this::help));
        add(page, background);

        heading(page, "本机数据");
        LinearLayout data = card();
        add(data, option(R.drawable.v_layers, "分类与商户规则", "自定义分类，管理记住的商户，预览历史调整",
            () -> new CategoryDialogs(host).manage()));
        rule(data);
        add(data, option(R.drawable.v_download, "账单补漏", "按需选择微信或支付宝账单，无需每月导入", host::chooseBill));
        rule(data);
        add(data, option(R.drawable.v_chart, "导出分析数据", "本机保存 JSON，默认隐藏商户、商品和个人备注",
            () -> new ExportDialog(host).choose()));
        rule(data);
        add(data, toggle(R.drawable.v_hide, "阻止截屏", "在账本界面禁止系统截屏和录屏", options.privateMode(), () -> {
            options.privateMode(!options.privateMode());
            host.secure();
            host.render();
        }));
        rule(data);
        add(data, option(R.drawable.v_lock, "隐私与数据保存", "本机加密 · 汇率与应用更新可单独设置", this::privacy));
        add(page, data);
        gap(page, 18);
        TextView note = small("静账   " + updates.installed() + "    /    本地版");
        note.setGravity(android.view.Gravity.CENTER);
        add(page, note);
    }

    /**
     * 跟随系统实际授权状态，不把通知监听授权当作发送通知的权限。
     */
    private void reviewAlerts(LinearLayout capture) {
        boolean on = options.reviewAlerts();
        boolean allowed = host.ledger().alerts().available();
        String hint = "仅在需要你判断时提醒，不显示金额和商户";
        if (on && !allowed) {
            hint = "系统未允许发送，开启通知后生效";
        }
        add(capture, toggle(R.drawable.v_bell, "待核对提醒", hint, on, host::switchReviewAlerts));
        if (!on) {
            return;
        }
        LinearLayout actions = row();
        if (allowed) {
            actions.addView(pill("发送测试提醒", GREEN, MINT, host::testReviewAlert));
        } else {
            actions.addView(pill("允许通知", GREEN, MINT, host::allowReviewAlerts));
        }
        gap(actions, 8);
        actions.addView(pill("通知设置", GREEN, PAPER, host::reviewSettings));
        add(capture, actions);
        gap(capture, 8);
        add(capture, small("需要顶部弹出时，请在系统中允许悬浮通知。测试不会新增账目。"));
        gap(capture, 12);
    }

    private void status() {
        LinearLayout block = column();
        block.setBackground(surface(connected ? 0xFFDFF1E8 : 0xFFFFF0DC, 20));
        pad(block, 18, 17);
        LinearLayout line = row();
        int tone = connected ? GREEN : AMBER;
        String name = "尚未开启";
        if (connected) {
            name = "通知监听已连接";
        } else if (options.enabled()) {
            name = access ? "等待系统连接" : "等待通知授权";
        }
        line.addView(glyph(connected ? R.drawable.v_shield : R.drawable.v_bell, tone, 22));
        gap(line, 9);
        fill(line, text(name, 17, tone, true));
        add(block, line);
        gap(block, 10);
        if (connected) {
            String last = "已就绪，等待新的交易提醒";
            for (Entry entry : host.ledger().entries()) {
                if (entry.fromNotification()) {
                    last = "最近识别的交易  " + STAMP.format(local(entry.getTime()));
                    break;
                }
            }
            add(block, text(last, 13, SUB, false));
            gap(block, 5);
            add(block, small("微信和支付宝的页面识别状态见下方。"));
        } else if (!options.enabled()) {
            add(block, text("明确的扣款会自动入账。需要你判断时，可以通过通知栏提醒。", 13, INK, false));
            gap(block, 13);
            add(block, primary("开启自动记账", host::switchAutomatic));
        } else if (!access) {
            add(block, text("请在系统中允许「静账 · 本地记账」读取通知。", 13, INK, false));
            gap(block, 13);
            add(block, primary("前往系统授权", host::notificationAccess));
        } else {
            add(block, small("检查通知使用权，系统可能需要一点时间恢复。"));
            gap(block, 13);
            add(block, primary("尝试重连", () -> {
                options.reconnect();
                host.message("已请求系统重新连接");
            }));
        }
        if (host.ledger().failed()) {
            gap(block, 12);
            add(block, text("账本写入暂停，请回到账本重试。", 13, RED, true));
        }
        add(page, block);
    }

    private View toggle(int icon, String name, String hint, boolean active, Runnable action) {
        LinearLayout item = option(icon, name, hint, null);
        Switch control = new Switch(host);
        control.setChecked(active);
        control.setClickable(false);
        control.setFocusable(false);
        control.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        gap(item, 6);
        item.addView(control);
        item.setContentDescription(name + (active ? "，已开启" : "，已关闭") + "。" + hint);
        return tap(item, 0, 12, action);
    }

    private void source(LinearLayout list, Source source, String name, String description) {
        Switch control = new Switch(host);
        control.setChecked(options.allowed(source));
        control.setContentDescription(name);
        LinearLayout line = row();
        pad(line, 0, 11);
        LinearLayout copy = labels(name, description);
        if (connected) {
            TextView state = small(host.ledger().capture().describe(source, options.since(source)));
            state.setTextColor(GREEN);
            state.setVisibility(control.isChecked() ? View.VISIBLE : View.GONE);
            gap(copy, 4);
            add(copy, state);
            control.setOnCheckedChangeListener((view, checked) -> {
                options.setSource(source, checked);
                state.setText(host.ledger().capture().describe(source, options.since(source)));
                state.setVisibility(checked ? View.VISIBLE : View.GONE);
            });
        } else {
            control.setOnCheckedChangeListener((view, checked) -> options.setSource(source, checked));
        }
        fill(line, copy);
        line.addView(control);
        line.setOnClickListener(target -> control.toggle());
        add(list, line);
    }

    private void sources() {
        LinearLayout list = column();
        pad(list, 23, 14);
        String scope = connected ? "显示本次运行各渠道最近一条提醒的处理结果，关闭重开此页可刷新。不保存原文。"
            : "按应用来源筛选，调整立即生效。系统权限的可见范围仍由 Android 管理。";
        add(list, small(scope));
        gap(list, 6);
        source(list, Source.CMB, "招商银行", "招商银行、掌上生活");
        source(list, Source.BOCOM, "交通银行", "交通银行、买单吧");
        source(list, Source.CGB, "广发银行", "广发银行、发现精彩");
        rule(list);
        source(list, Source.WECHAT, "微信支付", "支付及银行提醒，也控制另行授权的微信支付页识别");
        source(list, Source.ALIPAY, "支付宝", "支付提醒，也控制单独授权的支付宝结果识别");
        source(list, Source.UNION, "云闪付", "");
        source(list, Source.MI, "小米钱包", "含小米智能卡");
        rule(list);
        source(list, Source.MEITUAN, "外卖和购物", "美团、淘宝闪购、饿了么、淘宝、京东、拼多多。配送进度只补信息");
        source(list, Source.MESSAGE, "银行短信通知", "仅匹配三家银行提醒，不读取短信箱。短信来源可能被冒用，请定期核对。");
        ScrollView content = new ScrollView(host);
        content.addView(list);
        new AlertDialog.Builder(host).setTitle("记账来源").setView(content)
            .setPositiveButton("完成", null).setOnDismissListener(dialog -> host.render()).show();
    }

    private void appInfo() {
        host.settings(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
            Uri.parse("package:" + host.getPackageName())));
    }

    private String pageState() {
        if (!options.pages()) {
            return "可选 · 识别零钱、红包和转账结果及单笔详情";
        }
        if (!options.allowed(Source.WECHAT)) {
            return "已暂停，请在记账来源中启用微信支付";
        }
        if (!WechatPageService.connected()) {
            return "等待系统授权或服务连接";
        }
        String recent = host.ledger().capture().describe(Source.WECHAT_PAGE, options.pageStart());
        return "已连接 · " + recent;
    }

    private void pages() {
        if (options.pages()) {
            options.pages(false);
            WechatPageService.stopReading();
            host.render();
            return;
        }
        if (!options.enabled() || !options.allowed(Source.WECHAT)) {
            host.message("请先开启自动记账，并在记账来源中启用微信支付");
            return;
        }
        new AlertDialog.Builder(host).setTitle("允许识别微信支付结果？")
            .setMessage("这是独立的可选功能。Android 无障碍服务具有读取屏幕内容的能力，授权范围较大。\n\n"
                + "只接收微信窗口事件。在三种共用窗口中，先请系统查找支付标记，未命中时在本机逐个比对可见控件的固定字样。"
                + "系统可能提供无关文字。匹配交易结果前不提取金额。"
                + "只在已识别的支付、红包、转账结果和单笔详情窗口提取记账信息。"
                + "金额、时间、商户和付款方式用于本机记账。不会读取聊天、模拟点击、截屏或保存页面原文。\n\n"
                + "微信可能不提供可读文字。发红包后若直接回到聊天，可能需要打开自己发出的红包账单详情。"
                + "你可以随时在这里关闭识别，再在系统中撤销授权。")
            .setNegativeButton("暂不开启", null)
            .setPositiveButton("同意并开启", (dialog, which) -> {
                options.pages(true);
                host.render();
                if (!WechatPageService.connected()) {
                    openAccessibility();
                }
            }).show();
    }

    private void openAccessibility() {
        host.settings(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS));
        host.message("请在已下载的服务中选择「静账 · 微信支付页识别」");
    }

    private void wechatHelp() {
        String check = host.ledger().capture().wechatCheck(options.pageStart());
        String notice = host.ledger().capture().describe(Source.WECHAT, options.since(Source.WECHAT));
        AlertDialog.Builder help = new AlertDialog.Builder(host).setTitle("转账、红包漏记排查")
            .setMessage("微信通知 · " + (options.allowed(Source.WECHAT) ? notice : "已暂停")
                + "\n最近检查的共用窗口 · " + check
                + "\n\n共用窗口也可能是其他功能页。W1 表示静账没有读到可见文字，无法判断金额或支付状态。"
                + "\n\n无需再付款。点「重新检测」后，在微信 → 我 → 服务 → 钱包 → 账单，"
                + "打开启用识别后的一笔转账详情，停留约 3 秒再返回。可读的单笔详情能补记。"
                + "若仍是 W1，可使用「账单补漏」。请保留支付保护。"
                + "\n\n已发出的转账列在「账本 → 转账」，不计入净支出。静账不检查聊天卡片。"
                + "重新检测只清空页面识别提示，不改账目或授权。")
            .setPositiveButton("知道了", null).setNegativeButton("账单补漏", (dialog, item) -> host.chooseBill());
        if (WechatPageService.authorized(options, System.currentTimeMillis())) {
            help.setNeutralButton("重新检测", (dialog, item) -> {
                host.ledger().capture().resetWechatResult();
                host.render();
                host.message("请打开微信钱包里已有的单笔账单详情");
            });
        }
        help.show();
    }

    private String alipayState() {
        if (!options.alipayPages()) {
            return "可选 · 碰一碰、余额宝付款没有通知时，识别成功页实付";
        }
        if (!options.allowed(Source.ALIPAY)) {
            return "已暂停，请在记账来源中启用支付宝";
        }
        if (!AlipayPageService.connected()) {
            return "等待系统授权或服务连接";
        }
        return "已连接 · " + host.ledger().capture().describe(Source.ALIPAY_PAGE, options.alipayStart());
    }

    private void alipayPages() {
        if (options.alipayPages()) {
            options.alipayPages(false);
            AlipayPageService.stopReading();
            host.ledger().capture().resetAlipayResult();
            host.render();
            return;
        }
        if (!options.enabled() || !options.allowed(Source.ALIPAY)) {
            host.message("请先开启自动记账，并在记账来源中启用支付宝");
            return;
        }
        new AlertDialog.Builder(host).setTitle("允许识别支付宝付款结果？")
            .setMessage("用于补记碰一碰、余额宝等付款。此功能默认关闭，需单独授权，与微信开关相互独立。\n\n"
                + "Android 无障碍服务具有读取屏幕内容的能力。静账只接收支付宝窗口事件，在本机比对固定标记。"
                + "系统可能同时提供无关文字。确认是付款成功页后，才提取实付、商户和付款方式。\n\n"
                + "跳过输入、密码和敏感页面，不截屏、不点击、不保存页面原文。没有可读结果时可能漏记。"
                + "可随时在这里关闭。")
            .setNegativeButton("暂不开启", null)
            .setPositiveButton("同意并开启", (dialog, which) -> {
                options.alipayPages(true);
                host.render();
                if (!AlipayPageService.connected()) {
                    openAlipayAccess();
                }
            }).show();
    }

    private void openAlipayAccess() {
        host.settings(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS));
        host.message("请在已下载的服务中选择「静账 · 支付宝支付结果识别」");
    }

    private void alipayHelp() {
        String notice = host.ledger().capture().describe(Source.ALIPAY, options.since(Source.ALIPAY));
        AlertDialog.Builder help = new AlertDialog.Builder(host).setTitle("碰一碰漏记排查")
            .setMessage("支付宝通知 · " + (options.allowed(Source.ALIPAY) ? notice : "已暂停") + "\n"
                + "结果识别 · " + alipayState() + "\n\n"
                + "付款成功页按顶部实付记一笔支出。原价与立减只用于核对，余额宝转出资金付款按消费记账。\n\n"
                + "仅在启用后识别新的付款结果，不查看历史账单。没有通知或页面不可读时，可导入支付宝个人对账文件。"
                + "不需要再次付款或关闭支付保护。")
            .setPositiveButton("知道了", null).setNegativeButton("账单补漏", (dialog, which) -> host.chooseBill());
        if (AlipayPageService.authorized(options, System.currentTimeMillis())) {
            help.setNeutralButton("清空提示", (dialog, which) -> {
                host.ledger().capture().resetAlipayResult();
                host.render();
                host.message("已清空结果页提示，账目和授权不变");
            });
        }
        help.show();
    }

    private void help() {
        new AlertDialog.Builder(host).setTitle("减少后台漏记")
            .setMessage("1. 在静账开启自动记账并授权。想随时查看连接状态，可再开启常驻守护。\n\n"
                + "2. 长按静账图标进入应用信息，检查后台自启动和省电策略。若经常断线，可允许自启动并将省电设为无限制。"
                + "不同系统版本的入口可能有差异，无需关闭支付保护。\n\n"
                + "3. 在招行、交行、广发及对应信用卡应用内检查交易提醒和金额门槛。银行应用自身也需允许发送通知。"
                + "不需要把锁屏上的金额公开。\n\n"
                + "4. 重启并解锁后会尝试恢复；强制停止后需重新打开静账。重连只检查授权后 12 小时内仍在通知栏的提醒。"
                + "没有可读通知的交易可通过账单补漏或手动记录。")
            .setPositiveButton("应用信息", (dialog, which) -> appInfo())
            .setNegativeButton("知道了", null).show();
    }

    private void exchange() {
        AlertDialog.Builder info = new AlertDialog.Builder(host).setTitle("按参考汇率折算")
            .setMessage("有外币消费时，静账优先使用 12 小时内的本机缓存。需要更新时，只向 Frankfurter 请求欧洲央行的公开汇率表。"
                + "服务方可能看到网络地址和请求时间，不会收到卡号、交易金额、交易日期或通知内容。\n\n"
                + "原币在本机换算为人民币。「≈」表示估算，按首次换算的汇率计入收支，之后不会随汇率波动。"
                + "银行实际结算可能不同，可在账目详情里填写结算额。\n\n"
                + "断网时先保留原币，联网后自动重试。若关闭联网更新，可随时手动补充人民币金额。")
            .setNegativeButton("知道了", null);
        if (options.enabled() && options.onlineRates()) {
            info.setPositiveButton("立即更新", (dialog, item) -> host.ledger().rates().request(true));
        }
        info.show();
    }

    private void privacy() {
        new AlertDialog.Builder(host).setTitle("数据留在这台手机")
            .setMessage("联网更新汇率和检查应用版本互相独立。检查更新会访问 GitHub，自动检查默认关闭。"
                + "服务方可以看到网络地址和请求时间。只有你选择更新后才下载安装包，核对版本、签名和摘要后由系统确认安装。\n\n"
                + "不上传账单，不读取通讯录、短信箱或相册。交易存放在应用私有目录，"
                + "用 Android 密钥库保护的密钥加密，不参加系统云备份。\n\n"
                + "微信和支付宝页面识别均默认关闭，需要分别同意并授权无障碍。微信只处理支付结果和单笔详情，"
                + "支付宝只处理付款成功页。跳过聊天、密码和输入页，不截屏、不模拟点击，不保存页面原文。\n\n"
                + "开启后只处理所选来源的交易和订单进度，不保存通知原文或验证码。配送线索在内存短暂等待匹配，"
                + "只给已有付款补商户和分类。监听断线统计只在本机保存时间。为避免重复入账，移除账目后仍保留不可直接阅读的识别码。"
                + "通知中的商户、卡尾号及推送应用只能作为记账线索，不能作为付款凭证。\n\n"
                + "商品摘要、分类规则和个人备注随账本加密存放。仅在你手动选择后导出明文分析文件，"
                + "文件由你自行保管，默认隐藏商户名称、商品、个人备注和自定义分类名称。静账不会发送给 AI。\n\n"
                + "卸载应用、清除应用数据或重置手机会丢失本地账本。当前不提供云同步。更新时使用相同签名覆盖安装。")
            .setPositiveButton("知道了", null).show();
    }
}
