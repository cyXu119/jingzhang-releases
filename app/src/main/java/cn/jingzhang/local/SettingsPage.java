package cn.jingzhang.local;

import android.app.AlertDialog;
import android.content.Intent;
import android.net.Uri;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.LayerDrawable;
import android.provider.Settings;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.Switch;
import android.widget.TextView;

import java.time.LocalDate;
import java.time.YearMonth;
import java.util.List;
import java.util.Map;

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

    /**
     * 通知设置按原有渠道分组，银行主应用和信用卡应用共用同一项授权。
     */
    private static final Source[] CHANNELS = {Source.ALIPAY, Source.WECHAT, Source.CMB, Source.BOCOM,
        Source.CGB, Source.UNION, Source.MI, Source.MEITUAN, Source.MESSAGE};

    void show(int section) {
        switch (section) {
            case MainActivity.GUARD -> guard();
            case MainActivity.SOURCES -> sources();
            case MainActivity.DIAGNOSE -> diagnose();
            case MainActivity.PRIVACY -> scope();
            case MainActivity.ACCOUNTS -> accounts();
            case MainActivity.BACKGROUND -> background();
            case MainActivity.METHODS -> currency();
            case MainActivity.ALERTS -> {
                header(page, "核对提醒");
                LinearLayout capture = card();
                reviewAlerts(capture);
                add(page, capture);
            }
            default -> settings();
        }
    }

    private void guard() {
        LinearLayout bar = titleBar(page, "记账守护");
        bar.addView(iconPill(R.drawable.v_scan, "排查漏记", () -> host.open(MainActivity.DIAGNOSE)));
        gap(page, 12);
        status();
        gap(page, 13);
        LinearLayout capture = card();
        add(capture, toggle(R.drawable.v_ledger, "自动记账", "识别付款通知", options.enabled(), host::switchAutomatic));
        rule(capture);
        String hint = "后台运行，通知隐藏金额";
        if (options.guard() && !GuardService.active()) {
            hint = "尚未运行，请检查后台限制";
        }
        add(capture, toggle(R.drawable.v_safe, "常驻守护", hint, options.guard(), host::guard));
        rule(capture);
        add(capture, option(R.drawable.v_layers, "记账来源", sourceCount() + " · 通知和支付结果页",
            () -> host.open(MainActivity.SOURCES)));
        add(page, capture);
        gap(page, 13);
        recent();
        gap(page, 13);
        AppUpdates updates = host.ledger().updates();
        LinearLayout settings = card();
        String copy = updates.available() ? "发现新版本" : "后台、隐私与更新";
        add(settings, tile(R.drawable.v_settings, "设置", copy, () -> host.open(MainActivity.SETTINGS)));
        add(page, settings);
    }

    private String sourceCount() {
        int count = 0;
        for (Source source : CHANNELS) {
            if (options.allowed(source)) {
                count++;
            }
        }
        return "已选 " + count + " 项";
    }

    private String connection() {
        if (host.ledger().failed()) {
            return "账本写入暂停";
        }
        if (!options.enabled()) {
            return "自动记账已暂停";
        }
        if (!access) {
            return "等待通知授权";
        }
        return connected ? "自动记账中" : "通知监听未连接";
    }

    private void status() {
        LinearLayout block = card();
        pad(block, 17, 16);
        LinearLayout top = row();
        LinearLayout copy = column();
        String badge = connected ? "●  通知监听已连接" : "●  " + (access ? "通知使用权已授权" : "通知使用权未授权");
        add(copy, text(badge, 12, connected ? SUCCESS : AMBER, true));
        gap(copy, 12);
        add(copy, text(connection(), 22, INK, true));
        fill(top, copy);
        FrameLayout ring = picture(R.drawable.v_safe, GREEN, WHITE, 64, 31);
        int[] colors = connected ? new int[]{0xFF76E7F1, 0xFF8FA8FF, 0xFFA28AFF}
            : new int[]{0xFFFFE9A9, 0xFFFFBE71};
        GradientDrawable halo = new GradientDrawable(GradientDrawable.Orientation.TL_BR, colors);
        halo.setShape(GradientDrawable.OVAL);
        LayerDrawable surround = new LayerDrawable(new Drawable[]{halo, surface(WHITE, 34)});
        int inset = dp(8);
        surround.setLayerInset(1, inset, inset, inset, inset);
        ring.setBackground(surround);
        top.addView(ring, dp(78), dp(78));
        add(block, top);
        gap(block, 16);
        rule(block);
        gap(block, 14);
        int todayCount = 0;
        int pending = 0;
        long newest = 0;
        LocalDate today = LocalDate.now(ZONE);
        for (Entry row : host.ledger().entries()) {
            if (row.needsReview()) {
                pending++;
            }
            if (row.posted()) {
                newest = Math.max(row.getTime(), newest);
                if (today.equals(local(row.getTime()).toLocalDate())) {
                    todayCount++;
                }
            }
        }
        LinearLayout numbers = row();
        centeredMetric(numbers, "今日入账", todayCount + " 笔", 17);
        centeredMetric(numbers, "待核对", pending + " 笔", 17);
        String last = "—";
        if (newest > 0) {
            last = (local(newest).toLocalDate().equals(today) ? CLOCK : STAMP).format(local(newest));
        }
        centeredMetric(numbers, "最近交易", last, 17);
        add(block, tap(numbers, 0, 12, () -> host.openReview(false)));
        if (!connected || host.ledger().failed()) {
            gap(block, 14);
            repair(block);
        }
        add(page, block);
    }

    private void repair(LinearLayout block) {
        if (host.ledger().failed()) {
            add(block, primary("重试打开本地账本", host.ledger()::load));
        } else if (!options.enabled()) {
            add(block, primary("开启自动记账", host::switchAutomatic));
        } else if (!access) {
            add(block, primary("前往系统授权", host::notificationAccess));
        } else if (!connected) {
            add(block, primary("尝试重连", () -> {
                options.reconnect();
                host.message("已请求系统重新连接");
            }));
        }
    }

    private void recent() {
        LinearLayout box = card();
        LinearLayout title = row();
        fill(title, text("最近识别", 16, INK, true));
        title.addView(pill("全部来源  ›", GREEN, 0, () -> host.open(MainActivity.SOURCES)));
        gap(box, 6);
        add(box, title);
        List<CaptureStatus.Signal> recent = host.ledger().capture().recent(options);
        if (recent.isEmpty()) {
            gap(box, 12);
            add(box, small(connected ? "本次运行还没有收到匹配的通知" : "连接后显示本次运行的识别结果"));
            gap(box, 18);
        }
        for (int i = 0; i < Math.min(recent.size(), 3); i++) {
            CaptureStatus.Signal item = recent.get(i);
            LinearLayout row = row();
            pad(row, 0, 8);
            row.addView(picture(R.drawable.v_wallet, GREEN, MINT, 30, 16));
            gap(row, 8);
            row.addView(single(item.name(), 13, INK, true));
            gap(row, 9);
            fill(row, single(item.status(), 12, SUB, false));
            row.addView(small(CLOCK.format(local(item.time()))));
            gap(row, 4);
            if (item.status().startsWith("已入账")) {
                row.addView(glyph(R.drawable.v_double_check, SUCCESS, 14));
            } else if (item.status().startsWith("已")) {
                row.addView(glyph(R.drawable.v_check, SUB, 14));
            }
            add(box, row);
        }
        add(page, box);
    }

    private View tile(int icon, String name, String hint, Runnable action) {
        LinearLayout line = row();
        pad(line, 0, 10);
        line.addView(picture(icon, GREEN, MINT, 34, 18));
        gap(line, 10);
        fill(line, text(name, 15, INK, true));
        TextView subtitle = single(hint, 12, SUB, false);
        subtitle.setMaxWidth(dp(133));
        line.addView(subtitle);
        gap(line, 4);
        line.addView(glyph(R.drawable.v_next, SUB, 14));
        return tap(line, 0, 12, action);
    }

    private LinearLayout section(String name) {
        heading(page, name);
        LinearLayout box = card();
        add(page, box);
        return box;
    }

    private void settings() {
        header(page, "设置");
        LinearLayout capture = section("自动记账");
        add(capture, tile(R.drawable.v_phone, "小米后台设置", "自启动与省电", () -> host.open(MainActivity.BACKGROUND)));
        rule(capture);
        add(capture, tile(R.drawable.v_bell, "核对提醒", options.reviewAlerts() ? "仅有疑问时" : "已关闭",
            () -> host.open(MainActivity.ALERTS)));
        LinearLayout book = section("账本管理");
        add(book, tile(R.drawable.v_tags, "分类与商户规则", "", () -> new CategoryDialogs(host).manage()));
        rule(book);
        add(book, tile(R.drawable.v_card, "资金账户", "按账户查账", () -> host.open(MainActivity.ACCOUNTS)));
        rule(book);
        add(book, tile(R.drawable.v_chart, "统计口径与汇率", "人民币", () -> host.open(MainActivity.METHODS)));
        rule(book);
        add(book, tile(R.drawable.v_download, "账单补漏", "微信、支付宝", host::chooseBill));
        LinearLayout data = section("AI 与数据");
        add(data, tile(R.drawable.v_sparkle, "AI 与隐私", "本机分析", () -> host.open(MainActivity.PRIVACY)));
        rule(data);
        add(data, tile(R.drawable.v_lock, "账本安全", "本机加密", this::privacy));
        rule(data);
        add(data, toggle(R.drawable.v_hide, "阻止截屏", "在账本界面禁止截屏和录屏", options.privateMode(), () -> {
            options.privateMode(!options.privateMode());
            host.secure();
            host.render();
        }));
        rule(data);
        add(data, tile(R.drawable.v_download, "导出分析数据", "保存到本机", () -> new ExportDialog(host).choose()));
        LinearLayout general = section("通用");
        add(general, toggle(R.drawable.v_sun, "减少动效", "停止星环旋转和页面过渡", options.reducedMotion(), () -> {
            options.reducedMotion(!options.reducedMotion());
            host.render();
        }));
        rule(general);
        AppUpdates updates = host.ledger().updates();
        add(general, tile(R.drawable.v_info, "检查更新", updates.available() ? "发现新版" : updates.installed(),
            host::checkUpdates));
        rule(general);
        add(general, tile(R.drawable.v_book, "图标许可", "Lucide", this::licenses));
    }

    private void licenses() {
        try (java.io.BufferedReader lines = new java.io.BufferedReader(new java.io.InputStreamReader(
            host.getResources().openRawResource(R.raw.icon_license), java.nio.charset.StandardCharsets.UTF_8))) {
            StringBuilder content = new StringBuilder();
            String line;
            while ((line = lines.readLine()) != null) {
                content.append(line).append('\n');
            }
            showPrivate(new AlertDialog.Builder(host).setTitle("图标许可").setMessage(content)
                .setPositiveButton("关闭", null));
        } catch (java.io.IOException unreadable) {
            host.message("暂时无法读取图标许可");
        }
    }

    private void diagnose() {
        LinearLayout title = header(page, "守护排查");
        title.addView(pill("重新检测", GREEN, WHITE, host::render));
        gap(page, 12);
        center(page, connection(), 22, INK, true);
        gap(page, 8);
        center(page, connected ? "检查交易应用是否提供了带金额的提醒" : "监听暂停或断开时，新付款可能漏记", 13, SUB, false);
        LinearLayout checks = section("逐项检查");
        add(checks, tile(R.drawable.v_bell, "通知使用权", access ? "已授权" : "需授权", host::notificationAccess));
        rule(checks);
        add(checks, toggle(R.drawable.v_ledger, "自动记账", "识别已开启的来源", options.enabled(), host::switchAutomatic));
        rule(checks);
        add(checks, toggle(R.drawable.v_safe, "常驻守护", "保留后台状态通知", options.guard(), host::guard));
        rule(checks);
        add(checks, tile(R.drawable.v_phone, "小米后台设置", "自启动与省电", () -> host.open(MainActivity.BACKGROUND)));
        rule(checks);
        add(checks, tile(R.drawable.v_layers, "记账来源", sourceCount(), () -> host.open(MainActivity.SOURCES)));
        LinearLayout guide = section("断开期间的消费");
        add(guide, option(R.drawable.v_ledger, "查看账本", "恢复监听后可能仍有漏记，可导入个人账单或手动补记。",
            () -> host.ledgerMonth(YearMonth.now(ZONE))));
        rule(guide);
        add(guide, tile(R.drawable.v_download, "账单补漏", "先预览再导入", host::chooseBill));
        gap(page, 15);
        repair(page);
        gap(page, 10);
        add(page, pill("手动补记一笔", GREEN, WHITE, () -> host.editor(null)));
    }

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

    private void background() {
        header(page, "小米后台设置");
        LinearLayout background = card();
        add(background, option(R.drawable.v_settings, "应用信息", "查看自启动和省电策略", this::appInfo));
        rule(background);
        add(background, option(R.drawable.v_bell, "通知使用权", access ? "已授权，可随时撤销" : "尚未授权",
            host::notificationAccess));
        rule(background);
        add(background, option(R.drawable.v_question, "澎湃 OS 设置指南", "减少断线与漏记", this::help));
        add(page, background);
    }

    private void currency() {
        header(page, "统计口径与汇率");
        LinearLayout rules = card();
        pair(rules, "统计货币", "人民币");
        rule(rules);
        pair(rules, "净支出", "支出减去到账退款");
        rule(rules);
        pair(rules, "不计入收支", "转账、还款、定投本金和待核对项");
        rule(rules);
        pair(rules, "外币参考价", "显示 ≈，可改为银行结算额");
        add(page, rules);
        gap(page, 12);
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
    }

    /**
     * 按真实扣款账户分摊组合支付，查账依然展示原始整笔消费。
     */
    private void accounts() {
        header(page, "资金账户");
        YearMonth current = YearMonth.now(ZONE);
        LedgerStats month = LedgerStats.month(host.ledger().entries(), current);
        add(page, small("本月支出按实际资金来源分摊，点账户查看关联账目。"));
        gap(page, 15);
        LinearLayout list = card();
        List<Map.Entry<String, Long>> accounts = month.distribution(true);
        if (accounts.isEmpty()) {
            pad(list, 16, 18);
            add(list, small("本月还没有已入账的支出"));
        }
        for (Map.Entry<String, Long> item : accounts) {
            if (list.getChildCount() > 0) {
                rule(list);
            }
            add(list, tile(R.drawable.v_bank, item.getKey(), shown(item.getValue()),
                () -> host.account(item.getKey(), current)));
        }
        add(page, list);
        gap(page, 16);
        add(page, pill("查看其他月份", GREEN, WHITE, () -> host.summary(current)));
    }

    /**
     * 本机洞察的授权独立于账本展示、导出和网络权限。
     */
    private void scope() {
        header(page, "AI 与隐私");
        star(page, 72);
        gap(page, 8);
        center(page, "你决定助理能看到什么", 20, INK, true);
        gap(page, 9);
        center(page, "当前使用本机规则计算，未接入联网模型。", 13, SUB, false);
        LinearLayout choices = section("允许分析的内容");
        add(choices, toggle(R.drawable.v_chart, "分类汇总与趋势", "收支总额、笔数和同期变化",
            options.summaries(), () -> {
                options.summaries(!options.summaries());
                host.privacyChanged();
            }));
        rule(choices);
        add(choices, toggle(R.drawable.v_ledger, "单笔账目", "金额、时间、商户及商品，用于订阅建议和明细",
            options.individual(), () -> {
                if (!options.summaries()) {
                    host.message("请先开启分类汇总与趋势");
                    return;
                }
                options.individual(!options.individual());
                host.privacyChanged();
            }));
        rule(choices);
        add(choices, toggle(R.drawable.v_message, "个人备注", "仅在本机问答时匹配你输入的关键词",
            options.notes(), () -> {
                if (!options.individual()) {
                    host.message("请先开启单笔账目");
                    return;
                }
                options.notes(!options.notes());
                host.privacyChanged();
            }));
        LinearLayout limits = section("联网与记忆");
        pair(limits, "联网分析", "未接入");
        rule(limits);
        pair(limits, "长期记忆", "不保存问答和偏好");
        gap(page, 16);
        add(page, small("通知原文、银行卡号、支付凭证和聊天内容不参与分析。助理不会改账或代你取消订阅。"));
        gap(page, 10);
        add(page, small("以上设置只影响助理。你仍可在账本中查询、统计和手动导出。"));
    }

    private void source(LinearLayout list, Source source, String name, String description) {
        Switch control = new Switch(host);
        control.setChecked(options.allowed(source));
        control.setContentDescription(name);
        LinearLayout line = row();
        pad(line, 0, 11);
        LinearLayout copy = labels(name, description);
        if (connected && control.isChecked()) {
            gap(copy, 4);
            add(copy, small(host.ledger().capture().describe(source, options.since(source))));
        }
        control.setOnCheckedChangeListener((view, checked) -> {
            options.setSource(source, checked);
            host.render();
        });
        fill(line, copy);
        line.addView(control);
        line.setOnClickListener(target -> control.toggle());
        add(list, line);
    }

    private void sources() {
        LinearLayout top = header(page, "记账来源");
        top.addView(pill(sourceCount(), GREEN, WHITE, host::notificationAccess));
        add(page, small("通知来源按应用分组，修改立即生效。点右上角检查系统通知使用权。"));
        LinearLayout list = section("通知识别");
        source(list, Source.ALIPAY, "支付宝", "支付、退款和转账");
        source(list, Source.WECHAT, "微信支付", "支付及银行提醒");
        source(list, Source.CMB, "招商银行", "招商银行、掌上生活");
        source(list, Source.BOCOM, "交通银行", "交通银行、买单吧");
        source(list, Source.CGB, "广发银行", "广发银行、发现精彩");
        source(list, Source.UNION, "云闪付", "付款与扣款通知");
        source(list, Source.MI, "小米钱包", "含小米智能卡");
        source(list, Source.MEITUAN, "外卖和购物", "美团、淘宝闪购、饿了么、淘宝、京东、拼多多。配送进度只补信息");
        source(list, Source.MESSAGE, "银行短信通知", "仅匹配三家银行通知，不读取短信箱。短信来源可能被冒用。");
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
        gap(page, 14);
        add(page, small("支付页需单独授权，只在本机识别。跳过聊天、输入和密码页，不截屏、不代点。"));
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
