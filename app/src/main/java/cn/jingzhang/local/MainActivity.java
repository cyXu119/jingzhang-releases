package cn.jingzhang.local;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.app.NotificationManager;
import android.content.ActivityNotFoundException;
import android.content.ComponentName;
import android.content.ContentResolver;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Toast;

import java.time.YearMonth;

/**
 * 静账的单一界面入口。所有账目仅从同一份已提交快照展示。
 */
public final class MainActivity extends Activity {
    static final int LEDGER = 0;
    static final int SUMMARY = 1;
    static final int SETTINGS = 2;
    private static final int PAGE_SIZE = 50;
    private static final int FILE_PICKER = 51;
    private static final int NOTIFICATION_PERMISSION = 52;
    private static final int EXPORT_DOCUMENT = 53;
    private static final int REVIEW_PERMISSION = 54;
    /**
     * 仅在选择保存位置期间保留本次确认的快照，不写入状态包或磁盘缓存。
     */
    private AnalysisExport pendingExport;
    private LedgerApp app;
    private Ui ui;

    /**
     * 只在前台响应用户的更新操作。
     */
    private UpdateDialog updateDialog;

    private ScrollView scroller;
    private LinearLayout page;
    private LinearLayout nav;
    private int tab;
    private boolean review;
    /**
     * 核对页当前是否显示缺少金额的通知。
     */
    private boolean showReminders;
    /**
     * 从提醒进入时置顶对应的本机记录，不按时间猜测目标。
     */
    private String reviewFocus = "";
    /**
     * 从月报或待分类入口查看某一类消费，留空时展示原页面。
     */
    private String category = "";
    private boolean hidden;
    private boolean byAccount;
    private int visibleCount = PAGE_SIZE;
    private boolean importing;
    private Entry.Kind kind;
    private YearMonth month = YearMonth.now(Ui.ZONE);

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        app = (LedgerApp) getApplication();
        Object pending = getLastNonConfigurationInstance();
        if (pending instanceof AnalysisExport) {
            pendingExport = (AnalysisExport) pending;
        }
        ui = new Ui(this);
        updateDialog = new UpdateDialog(this);
        if (state != null) {
            tab = state.getInt("tab");
            review = state.getBoolean("review");
            showReminders = state.getBoolean("showReminders");
            reviewFocus = state.getString(ReviewAlerts.FOCUS, "");
            category = state.getString("category", "");
            hidden = state.getBoolean("hidden");
            byAccount = state.getBoolean("byAccount");
            month = YearMonth.parse(state.getString("month", month.toString()));
        } else if (ReviewAlerts.OPEN.equals(getIntent().getAction())) {
            selectReview(getIntent());
        } else if (getIntent().getBooleanExtra("show_guard", false)) {
            tab = SETTINGS;
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            setRecentsScreenshotEnabled(false);
        }
        secure();
        LinearLayout layout = ui.column();
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            layout.setForceDarkAllowed(false);
        }
        layout.setBackgroundColor(Ui.PAPER);
        scroller = new ScrollView(this);
        scroller.setVerticalScrollBarEnabled(false);
        scroller.setOverScrollMode(View.OVER_SCROLL_IF_CONTENT_SCROLLS);
        scroller.setFillViewport(true);
        page = ui.column();
        page.setPadding(ui.dp(18), ui.dp(14), ui.dp(18), ui.dp(24));
        scroller.addView(page, Ui.FILL, Ui.WRAP);
        layout.addView(scroller, new LinearLayout.LayoutParams(Ui.FILL, 0, 1f));
        ui.rule(layout);
        nav = ui.row();
        nav.setBackgroundColor(Ui.WHITE);
        ui.pad(nav, 6, 4);
        ui.add(layout, nav);
        setContentView(layout);
    }

    @Override
    protected void onResume() {
        super.onResume();
        app.observe(this::render);
        Startup.restore(this);
        app.rates().request(false);
        updateDialog.resume();
        render();
    }

    @Override
    protected void onPause() {
        updateDialog.pause();
        app.observe(null);
        super.onPause();
    }

    /**
     * 释放当前窗口，不影响后台记账。
     */
    @Override
    protected void onDestroy() {
        updateDialog.close();
        super.onDestroy();
    }

    /**
     * 用户从守护页打开应用更新。
     */
    void checkUpdates() {
        updateDialog.show();
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        if (ReviewAlerts.OPEN.equals(intent.getAction())) {
            selectReview(intent);
            renderTop();
        } else if (intent.getBooleanExtra("show_guard", false)) {
            navigate(SETTINGS);
        }
    }

    @Override
    protected void onSaveInstanceState(Bundle out) {
        out.putInt("tab", tab);
        out.putBoolean("review", review);
        out.putBoolean("showReminders", showReminders);
        out.putString(ReviewAlerts.FOCUS, reviewFocus);
        out.putString("category", category);
        out.putBoolean("hidden", hidden);
        out.putBoolean("byAccount", byAccount);
        out.putString("month", month.toString());
        super.onSaveInstanceState(out);
    }

    @Override
    public void onBackPressed() {
        if (!category.isEmpty()) {
            closeCategory();
        } else if (review || tab != LEDGER) {
            navigate(LEDGER);
        } else {
            super.onBackPressed();
        }
    }

    void navigate(int index) {
        tab = index;
        category = "";
        kind = null;
        visibleCount = PAGE_SIZE;
        review = false;
        reviewFocus = "";
        renderTop();
    }

    void openReview(boolean reminders) {
        selectReview(null);
        showReminders = reminders;
        renderTop();
    }

    /**
     * 应用已打开或刚启动时都选中待核对标签。通知只能定位到仍在待核对列表中的记录。
     */
    private void selectReview(Intent intent) {
        tab = LEDGER;
        category = "";
        kind = null;
        visibleCount = PAGE_SIZE;
        review = true;
        showReminders = false;
        String focus = intent == null ? null : intent.getStringExtra(ReviewAlerts.FOCUS);
        reviewFocus = focus == null ? "" : focus;
    }

    void renderTop() {
        scroller.scrollTo(0, 0);
        render();
    }

    /**
     * 分类明细仍使用进入前的月份和导航页。
     */
    void openCategory(String name) {
        category = name;
        visibleCount = PAGE_SIZE;
        renderTop();
    }

    /**
     * 返回之前的账本或月报。
     */
    void closeCategory() {
        category = "";
        renderTop();
    }

    void render() {
        if (isFinishing() || isDestroyed()) {
            return;
        }
        page.removeAllViews();
        nav.removeAllViews();
        addTab(LEDGER, R.drawable.v_home, "账本");
        addTab(SUMMARY, R.drawable.v_chart, "统计");
        addTab(SETTINGS, R.drawable.v_shield, app.updates().available() ? "守护 · 新版" : "守护");
        if (tab == SETTINGS) {
            new SettingsPage(this, page).show();
        } else if (app.failed()) {
            ui.heading(page, "本地账本暂时无法打开");
            ui.add(page, ui.small("已停止写入，原始数据未被覆盖。请解锁设备并检查剩余空间。不要卸载或清除应用数据。"));
            ui.gap(page, 18);
            ui.add(page, ui.primary("重试", app::load));
        } else if (!app.ready()) {
            ui.heading(page, "正在打开本地账本…");
        } else {
            LedgerPage view = new LedgerPage(this, page, app.entries(), month);
            if (review) {
                view.review(visibleCount, showReminders, reviewFocus);
            } else if (!category.isEmpty()) {
                view.category(category, visibleCount);
            } else if (tab == SUMMARY) {
                view.summary(byAccount);
            } else {
                view.home(kind, visibleCount);
            }
        }
    }

    private void addTab(int index, int icon, String name) {
        boolean active = index == tab;
        LinearLayout target = ui.column();
        target.setGravity(Gravity.CENTER);
        target.addView(ui.glyph(icon, active ? Ui.GREEN : Ui.SUB, 23), ui.dp(23), ui.dp(23));
        ui.gap(target, 3);
        target.addView(ui.text(name, 12, active ? Ui.GREEN : Ui.SUB, active), Ui.WRAP, Ui.WRAP);
        ui.pad(target, 0, 7);
        ui.tap(target, Color.TRANSPARENT, 18, () -> navigate(index));
        target.setSelected(active);
        ui.fill(nav, target);
    }

    void setFilter(Entry.Kind filter) {
        kind = filter;
        visibleCount = PAGE_SIZE;
        render();
    }

    void more() {
        visibleCount += PAGE_SIZE;
        render();
    }

    void switchSummary(boolean accounts) {
        byAccount = accounts;
        render();
    }

    void selectMonth(YearMonth target) {
        if (Facts.validYear(target.getYear())) {
            month = target;
            visibleCount = PAGE_SIZE;
            renderTop();
        }
    }

    boolean masked() {
        return hidden;
    }

    void mask() {
        hidden = !hidden;
        render();
    }

    void secure() {
        if (app.options().privateMode()) {
            getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        } else {
            getWindow().clearFlags(WindowManager.LayoutParams.FLAG_SECURE);
        }
    }

    LedgerApp ledger() {
        return app;
    }

    void message(String text) {
        if (!isFinishing() && !isDestroyed()) {
            Toast.makeText(this, text, Toast.LENGTH_SHORT).show();
        }
    }

    void editor(Entry row) {
        if (app.ready()) {
            new EntryEditor(this, row).show();
        }
    }

    void settings(Intent intent) {
        try {
            startActivity(intent);
        } catch (ActivityNotFoundException | SecurityException unavailable) {
            try {
                startActivity(new Intent(Settings.ACTION_SETTINGS));
            } catch (ActivityNotFoundException | SecurityException noSettings) {
                message("请在手机设置中手动调整权限");
            }
        }
    }

    void notificationAccess() {
        Intent general = new Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS);
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
            settings(general);
            return;
        }
        Intent detail = new Intent(Settings.ACTION_NOTIFICATION_LISTENER_DETAIL_SETTINGS);
        ComponentName service = new ComponentName(this, PaymentListener.class);
        detail.putExtra(Settings.EXTRA_NOTIFICATION_LISTENER_COMPONENT_NAME, service.flattenToString());
        try {
            startActivity(detail);
        } catch (ActivityNotFoundException | SecurityException unavailable) {
            settings(general);
        }
    }

    void switchAutomatic() {
        Options options = app.options();
        if (options.enabled()) {
            options.enable(false);
            app.rates().request(false);
            WechatPageService.stopReading();
            AlipayPageService.stopReading();
            stopService(new Intent(this, GuardService.class));
            render();
            return;
        }
        new AlertDialog.Builder(this)
            .setTitle("开启本机自动记账")
            .setMessage("系统的通知使用权允许应用读取多种通知。静账只处理勾选的来源，微信仅匹配支付或银行提醒标题。"
                + "通知使用权本身范围较宽，请在了解后授权。\n\n"
                + "交易在本机解析，不保存通知正文。开启外卖和购物来源时，可用配送进度为已有付款补充店名。"
                + "外币消费可联网下载公开汇率表，本机折算，不上传账单。"
                + "汇率和应用更新可在守护中分别设置。暂停后停止自动记账，也可随时撤销系统权限。"
                + "仅从启用时起接收，不扫描历史消息。")
            .setNegativeButton("暂不开启", null)
            .setPositiveButton(options.access() ? "同意并开启" : "同意，去授权", (dialog, which) -> {
                options.enable(true);
                app.rates().request(false);
                if (options.access()) {
                    Startup.restore(this);
                } else {
                    notificationAccess();
                }
                render();
            }).show();
    }

    void guard() {
        Options options = app.options();
        if (options.guard()) {
            options.setGuard(false);
            stopService(new Intent(this, GuardService.class));
            render();
        } else if (!options.enabled() || !options.access()) {
            message("请先开启自动记账并授予通知使用权");
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
            && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, NOTIFICATION_PERMISSION);
        } else {
            enableGuard();
        }
    }

    private void enableGuard() {
        if (!getSystemService(NotificationManager.class).areNotificationsEnabled()) {
            message("请先在应用信息中允许静账发送状态通知");
            settings(new Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                .putExtra(Settings.EXTRA_APP_PACKAGE, getPackageName()));
            return;
        }
        app.options().setGuard(true);
        if (!Startup.restore(this)) {
            app.options().setGuard(false);
            message("守护启动受限，通知监听仍可独立运行");
        }
        render();
    }

    /**
     * 提醒和常驻守护共用系统通知权限，但申请结果不能代替用户开启另一项功能。
     */
    void switchReviewAlerts() {
        boolean enabled = !app.options().reviewAlerts();
        app.alerts().enabled(enabled);
        if (enabled && !app.alerts().available()) {
            allowReviewAlerts();
        }
        render();
    }

    void allowReviewAlerts() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
            && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, REVIEW_PERMISSION);
        } else {
            reviewSettings();
        }
    }

    /**
     * 总开关被系统拦截时先打开应用通知权限，其他情况直达待核对频道。
     */
    void reviewSettings() {
        Intent intent = new Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
            .putExtra(Settings.EXTRA_APP_PACKAGE, getPackageName());
        if (app.alerts().hasChannelSettings()) {
            intent.setAction(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS);
            intent.putExtra(Settings.EXTRA_CHANNEL_ID, ReviewAlerts.CHANNEL);
        }
        settings(intent);
    }

    void testReviewAlert() {
        if (app.alerts().test()) {
            message("已发送测试提醒，请查看通知栏");
        } else {
            message("请允许静账发送待核对提醒");
            allowReviewAlerts();
        }
    }

    @Override
    public void onRequestPermissionsResult(int request, String[] permissions, int[] grants) {
        super.onRequestPermissionsResult(request, permissions, grants);
        if (request == REVIEW_PERMISSION) {
            if (!app.alerts().available()) {
                new AlertDialog.Builder(this)
                    .setTitle("待核对提醒尚未生效")
                    .setMessage("自动记账仍可使用。要收到提醒，请允许静账发送通知并打开「待核对提醒」。")
                    .setNegativeButton("稍后", null)
                    .setPositiveButton("通知设置", (dialog, which) -> reviewSettings()).show();
            }
            render();
            return;
        }
        if (request != NOTIFICATION_PERMISSION) {
            return;
        }
        if (grants.length > 0 && grants[0] == PackageManager.PERMISSION_GRANTED) {
            enableGuard();
        } else {
            message("未开启常驻状态通知，自动记账仍可独立使用");
        }
    }

    @Override
    public Object onRetainNonConfigurationInstance() {
        return pendingExport;
    }

    /**
     * 要求系统选择本地输出文档，不申请存储权限，不发起分享。
     */
    void createExport(AnalysisExport file) {
        if (pendingExport != null) {
            message("请完成上次文件选择");
            return;
        }
        pendingExport = file;
        Intent picker = new Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
            .setType("application/json").putExtra(Intent.EXTRA_TITLE, file.fileName())
            .putExtra(Intent.EXTRA_LOCAL_ONLY, true);
        try {
            startActivityForResult(picker, EXPORT_DOCUMENT);
        } catch (ActivityNotFoundException | SecurityException unavailable) {
            pendingExport = null;
            message("无法打开系统文件选择器");
        }
    }

    void chooseBill() {
        if (importing || !app.ready()) {
            message(importing ? "正在核对文件" : "账本暂不可用");
            return;
        }
        new AlertDialog.Builder(this)
            .setTitle("从个人账单补漏")
            .setMessage("从微信或支付宝账单中选择「用于个人对账」，下载并在本机解压。请选择里面的 CSV 或 XLSX 文件。"
                + "\n\n先预览再导入。同一笔可补商品和分类，保留手选分类和个人备注。"
                + "仅支持人民币和中国大陆时间。不会获取邮箱密码或上传文件。")
            .setNegativeButton("取消", null)
            .setPositiveButton("选择文件", (dialog, which) -> {
                Intent picker = new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                    .setType("*/*").putExtra(Intent.EXTRA_LOCAL_ONLY, true);
                try {
                    startActivityForResult(picker, FILE_PICKER);
                } catch (ActivityNotFoundException unavailable) {
                    message("没有找到系统文件选择器");
                }
            }).show();
    }

    @Override
    protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        AnalysisExport export = null;
        if (request == EXPORT_DOCUMENT) {
            export = pendingExport;
            pendingExport = null;
        }
        if (result != RESULT_OK) {
            return;
        }
        if (data == null || data.getData() == null) {
            return;
        }
        Uri uri = data.getData();
        if (!ContentResolver.SCHEME_CONTENT.equals(uri.getScheme())) {
            message("仅支持系统文件选择器提供的文档");
            return;
        }
        if (request == EXPORT_DOCUMENT) {
            if (export == null) {
                message("导出选项已失效，请重新选择范围");
            } else {
                app.export(uri, export, this::message);
            }
            return;
        }
        if (request != FILE_PICKER) {
            return;
        }
        importing = true;
        message("正在本机对账…");
        app.preview(uri, this::preview, failure -> {
            importing = false;
            message(failure);
        });
    }

    private void preview(LedgerApp.Plan plan) {
        importing = false;
        if (isFinishing() || isDestroyed()) {
            return;
        }
        AlertDialog.Builder builder = new AlertDialog.Builder(this)
            .setTitle("导入预览")
            .setMessage(plan.details())
            .setNegativeButton(plan.empty() ? "关闭" : "取消", null);
        if (!plan.empty()) {
            builder.setPositiveButton("确认导入", (dialog, which) -> app.accept(plan, result -> {
                message(result);
                navigate(LEDGER);
            }));
        }
        builder.show();
    }
}
