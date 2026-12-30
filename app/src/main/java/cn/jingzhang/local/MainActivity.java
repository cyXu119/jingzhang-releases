package cn.jingzhang.local;

import android.Manifest;
import android.animation.ValueAnimator;
import android.app.Activity;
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
import android.view.inputmethod.InputMethodManager;
import android.view.animation.DecelerateInterpolator;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Toast;

import java.time.LocalDate;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Map;

/**
 * 静账的单一界面入口。所有账目仅从同一份已提交快照展示。
 */
public final class MainActivity extends Activity {
    static final int HOME = 1;
    static final int LEDGER = 2;
    static final int AI = 3;
    static final int GUARD = 4;
    static final int SETTINGS = 5;
    static final int REVIEW = 6;
    static final int DETAIL = 7;
    static final int SUMMARY = 9;
    static final int OBSERVE = 10;
    static final int ESTIMATE = 11;
    static final int PRIVACY = 12;
    static final int DIAGNOSE = 14;
    static final int RENEW = 15;
    static final int RECAP = 16;
    static final int TODAY = 17;
    static final int RESULT = 18;
    static final int SEARCH = 19;
    static final int SOURCES = 20;
    static final int CATEGORY = 21;
    static final int COMPARE = 22;
    static final int ACCOUNTS = 23;
    static final int METHODS = 24;
    static final int ALERTS = 25;
    static final int BACKGROUND = 26;

    private static final int PAGE_SIZE = 50;
    private static final int FILE_PICKER = 51;
    private static final int NOTIFICATION_PERMISSION = 52;
    private static final int EXPORT_DOCUMENT = 53;
    private static final int REVIEW_PERMISSION = 54;
    private static final int CATEGORY_PERMISSION = 55;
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
    /**
     * 页面编号和滚动位置只记录导航状态，不缓存交易正文。
     */
    private final ArrayList<Integer> history = new ArrayList<>();
    private final Map<Integer, Integer> positions = new HashMap<>();
    private int screen = HOME;
    private String selectedId = "";
    private Advisor advisor;
    private SearchPage search;
    private ReviewPage reviewPage;
    /**
     * 仅在月统计里切换柱状图的日、周分组。
     */
    private boolean weekly;
    /**
     * 月份跨日时刷新首页，离开前台时暂停。
     */
    private final Runnable dayChanged = this::updateDay;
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
    /**
     * 账本、统计和分类明细始终共享选择的范围。
     */
    private LedgerPeriod period = LedgerPeriod.month(YearMonth.now(Ui.ZONE));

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
        advisor = new Advisor(this);
        search = new SearchPage(this);
        reviewPage = new ReviewPage(this);
        if (state != null) {
            restoreState(state);
        } else if (ReviewAlerts.OPEN.equals(getIntent().getAction())) {
            selectReview(getIntent());
        } else if (getIntent().getBooleanExtra("show_guard", false)) {
            screen = GUARD;
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            setRecentsScreenshotEnabled(false);
        }
        secure();
        LinearLayout layout = ui.column();
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            layout.setForceDarkAllowed(false);
        }
        layout.setBackground(new SoftLight());
        getWindow().setStatusBarColor(Color.TRANSPARENT);
        getWindow().setNavigationBarColor(Ui.PAPER);
        layout.setSystemUiVisibility(View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN | View.SYSTEM_UI_FLAG_LAYOUT_STABLE
            | View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR | View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR);
        layout.setOnApplyWindowInsetsListener((view, insets) -> {
            // 保留系统分配给内容区的键盘边距，滚动视图缩短后会将当前输入框移入视野。
            view.setPadding(0, insets.getSystemWindowInsetTop(), 0, insets.getSystemWindowInsetBottom());
            return insets;
        });
        scroller = new ScrollView(this);
        scroller.setVerticalScrollBarEnabled(false);
        scroller.setOverScrollMode(View.OVER_SCROLL_IF_CONTENT_SCROLLS);
        scroller.setFillViewport(true);
        page = ui.column();
        int edge = ui.dp(getResources().getConfiguration().screenWidthDp < Ui.NARROW_WIDTH ? 14 : 18);
        page.setPadding(edge, ui.dp(13), edge, ui.dp(16));
        scroller.addView(page, Ui.FILL, Ui.WRAP);
        layout.addView(scroller, new LinearLayout.LayoutParams(Ui.FILL, 0, 1f));
        nav = ui.row();
        nav.setBackground(ui.surface(0xFCFFFFFF, 35));
        nav.setElevation(ui.dp(4));
        nav.setOutlineSpotShadowColor(0x804A5190);
        ui.pad(nav, 5, 5);
        LinearLayout.LayoutParams navSize = new LinearLayout.LayoutParams(Ui.FILL, Ui.WRAP);
        navSize.setMargins(edge, ui.dp(4), edge, ui.dp(12));
        layout.addView(nav, navSize);
        setContentView(layout);
    }

    @Override
    protected void onResume() {
        super.onResume();
        app.observe(this::render);
        Startup.restore(this);
        app.rates().request(false);
        updateDialog.resume();
        updateDay();
    }

    @Override
    protected void onPause() {
        page.removeCallbacks(dayChanged);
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
     * 用户从守护下的设置页打开应用更新。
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
            navigate(GUARD);
        }
    }

    private void updateDay() {
        render();
        long tomorrow = LocalDate.now(Ui.ZONE).plusDays(1).atStartOfDay(Ui.ZONE).toInstant().toEpochMilli();
        page.removeCallbacks(dayChanged);
        page.postDelayed(dayChanged, Math.max(1000L, tomorrow - System.currentTimeMillis() + 100L));
    }

    private void restoreState(Bundle state) {
        screen = state.getInt("screen", HOME);
        ArrayList<Integer> saved = state.getIntegerArrayList("history");
        if (saved != null) {
            history.addAll(saved);
        }
        showReminders = state.getBoolean("showReminders");
        reviewFocus = state.getString(ReviewAlerts.FOCUS, "");
        selectedId = state.getString("selected", "");
        category = state.getString("category", "");
        hidden = state.getBoolean("hidden");
        byAccount = state.getBoolean("byAccount");
        weekly = state.getBoolean("weekly");
        visibleCount = Math.max(PAGE_SIZE, state.getInt("limit"));
        LedgerPeriod.Unit unit = LedgerPeriod.Unit.valueOf(state.getString("unit", LedgerPeriod.Unit.MONTH.name()));
        period = new LedgerPeriod(unit, LocalDate.parse(state.getString("date", period.anchor().toString())));
        String filter = state.getString("filter");
        if (filter != null) {
            kind = Entry.Kind.valueOf(filter);
        }
        advisor.restore(state);
        search.restore(state);
        if (screen == RESULT) {
            screen = REVIEW;
        }
    }

    @Override
    protected void onSaveInstanceState(Bundle out) {
        out.putInt("screen", screen);
        out.putIntegerArrayList("history", new ArrayList<>(history));
        out.putBoolean("showReminders", showReminders);
        out.putString(ReviewAlerts.FOCUS, reviewFocus);
        out.putString("selected", selectedId);
        out.putString("category", category);
        out.putBoolean("hidden", hidden);
        out.putBoolean("byAccount", byAccount);
        out.putBoolean("weekly", weekly);
        out.putInt("limit", visibleCount);
        out.putString("date", period.anchor().toString());
        out.putString("unit", period.unit().name());
        if (kind != null) {
            out.putString("filter", kind.name());
        }
        advisor.save(out);
        search.save(out);
        super.onSaveInstanceState(out);
    }

    @Override
    public void onBackPressed() {
        backPage();
    }

    void backPage() {
        if (!history.isEmpty()) {
            screen = history.remove(history.size() - 1);
            int y = positions.getOrDefault(screen, 0);
            renderTop();
            page.post(() -> scroller.scrollTo(0, y));
        } else if (screen != HOME) {
            navigate(HOME);
        } else {
            super.onBackPressed();
        }
    }

    void navigate(int index) {
        history.clear();
        positions.clear();
        screen = index;
        kind = null;
        category = "";
        visibleCount = PAGE_SIZE;
        reviewFocus = "";
        renderTop();
    }

    /**
     * 进入二级页，连续跳转到同一页时不会堆叠无穷多个返回步骤。
     */
    void open(int destination) {
        if (destination != screen) {
            if (!history.isEmpty() && history.contains(destination)) {
                int pos = history.indexOf(destination);
                history.subList(pos, history.size()).clear();
            } else {
                positions.put(screen, scroller.getScrollY());
                history.add(screen);
            }
            screen = destination;
        }
        visibleCount = PAGE_SIZE;
        renderTop();
    }

    void openReview(boolean reminders) {
        showReminders = reminders;
        if (reminders) {
            reviewFocus = "";
        }
        open(REVIEW);
    }

    /**
     * 通知可以定位任意月份，但只能匹配本机仍待核对的记录。
     */
    private void selectReview(Intent intent) {
        screen = REVIEW;
        history.clear();
        history.add(LEDGER);
        category = "";
        kind = null;
        visibleCount = PAGE_SIZE;
        showReminders = false;
        String focus = intent.getStringExtra(ReviewAlerts.FOCUS);
        reviewFocus = focus == null ? "" : focus;
        if (!reviewFocus.isEmpty()) {
            selectedId = reviewFocus;
        }
    }

    void renderTop() {
        getSystemService(InputMethodManager.class).hideSoftInputFromWindow(page.getWindowToken(), 0);
        scroller.scrollTo(0, 0);
        render();
        scroller.animate().cancel();
        if (motion()) {
            scroller.setTranslationY(ui.dp(7));
            scroller.setAlpha(0.78f);
            scroller.animate().alpha(1f).translationY(0f).setDuration(205)
                .setInterpolator(new DecelerateInterpolator()).start();
        } else {
            scroller.setAlpha(1f);
            scroller.setTranslationY(0f);
        }
    }

    boolean motion() {
        return !app.options().reducedMotion() && ValueAnimator.areAnimatorsEnabled();
    }

    /**
     * 从本月分析进入分类明细时不沿用此前在账本选中的其他日期。
     */
    void monthCategory(String name, YearMonth month) {
        period = LedgerPeriod.month(month);
        openCategory(name);
    }

    void openCategory(String name) {
        category = name;
        open(CATEGORY);
    }

    void closeCategory() {
        backPage();
    }

    void detail(Entry item) {
        if (masked()) {
            message("请先在首页显示金额，再打开账目详情");
            return;
        }
        if (item.pending() && !item.awaitingRate()) {
            if (item.needsReview() && Book.reviewPairs(app.entries()).containsKey(item)) {
                selectedId = item.getId();
                open(COMPARE);
            } else {
                editor(item);
            }
            return;
        }
        selectedId = item.getId();
        open(DETAIL);
    }

    void privacyChanged() {
        advisor = new Advisor(this);
        render();
    }

    void account(String name, LedgerPeriod range) {
        search.account(name, range);
        open(SEARCH);
    }

    void search(String text) {
        search.range(text, period);
        open(SEARCH);
    }

    void search(String text, YearMonth period) {
        search.reset(text, period);
        open(SEARCH);
    }

    void dayEntries(LocalDate date) {
        search.today(date);
        open(SEARCH);
    }

    void expenses(String path, YearMonth period) {
        search.expenses(path, period);
        open(SEARCH);
    }

    void observe(String path, YearMonth period) {
        advisor.focus(path, period);
        open(OBSERVE);
    }

    void report(YearMonth period) {
        advisor.period(period);
        open(RECAP);
    }

    void summary(YearMonth target) {
        period = LedgerPeriod.month(target);
        open(SUMMARY);
    }

    void ledgerMonth(YearMonth target) {
        period = LedgerPeriod.month(target);
        navigate(LEDGER);
    }

    void weekly(boolean enabled) {
        weekly = enabled;
        render();
    }

    /**
     * 仅把已加载的账号快照交给页面。守护异常时始终保留设置和恢复入口。
     */
    void render() {
        if (isFinishing() || isDestroyed()) {
            return;
        }
        page.removeAllViews();
        renderTabs();
        boolean settings = switch (screen) {
            case GUARD, SETTINGS, DIAGNOSE, SOURCES, PRIVACY, ACCOUNTS, METHODS, ALERTS, BACKGROUND -> true;
            default -> false;
        };
        if (settings) {
            new SettingsPage(this, page).show(screen, period);
        } else if (app.failed()) {
            ui.heading(page, "本地账本暂时无法打开");
            ui.add(page, ui.small("已停止写入，原始数据未被覆盖。请解锁设备并检查剩余空间。不要卸载或清除应用数据。"));
            ui.gap(page, 18);
            ui.add(page, ui.primary("重试", app::load));
            ui.add(page, ui.pill("返回首页", Ui.GREEN, Ui.WHITE, () -> navigate(HOME)));
        } else if (!app.ready()) {
            ui.heading(page, "正在打开本地账本…");
        } else {
            content();
        }
    }

    private void content() {
        switch (screen) {
            case HOME -> new HomePage(this).show(page);
            case LEDGER, SUMMARY, CATEGORY, REVIEW -> {
                LedgerPage view = new LedgerPage(this, page, app.entries(), period);
                if (screen == REVIEW) {
                    view.review(visibleCount, showReminders, reviewFocus);
                } else if (screen == CATEGORY) {
                    view.category(category, visibleCount);
                } else if (screen == SUMMARY) {
                    view.summary(byAccount, weekly);
                } else {
                    view.home(kind, visibleCount);
                }
            }
            case DETAIL -> new EntryPage(this).show(page, selectedId);
            case COMPARE -> reviewPage.compare(page, selectedId);
            case RESULT -> reviewPage.result(page);
            case SEARCH -> search.show(page);
            default -> advisor.show(page, screen);
        }
    }

    void reviewResult(String pendingId) {
        if (screen == COMPARE && selectedId.equals(pendingId)) {
            screen = RESULT;
            renderTop();
        }
    }

    void returnToReview() {
        if (screen == RESULT) {
            openReview(false);
        }
    }

    private void renderTabs() {
        nav.removeAllViews();
        nav.setVisibility(screen <= GUARD ? View.VISIBLE : View.GONE);
        if (screen > GUARD) {
            return;
        }
        addTab(HOME, R.drawable.v_dashboard, "首页");
        addTab(LEDGER, R.drawable.v_ledger, "账本");
        addTab(AI, R.drawable.v_sparkle, "AI");
        addTab(GUARD, R.drawable.v_safe, app.updates().available() ? "守护 · 新版" : "守护");
    }

    private void addTab(int index, int icon, String name) {
        boolean active = index == screen;
        LinearLayout target = ui.column();
        target.setGravity(Gravity.CENTER);
        target.setMinimumHeight(ui.dp(56));
        int tone = active ? Ui.GREEN : Ui.SUB;
        target.addView(ui.glyph(icon, tone, 22), ui.dp(22), ui.dp(22));
        ui.gap(target, 3);
        target.addView(ui.single(name, name.contains("新版") ? 10 : 12, tone, active), Ui.WRAP, Ui.WRAP);
        ui.tap(target, active ? Ui.MINT : Color.TRANSPARENT, 28, () -> navigate(index));
        target.setSelected(active);
        target.setContentDescription(name);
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

    /**
     * 补记后定位到所记日期，同时保留原有的日、周或月视图。
     */
    void reveal(LocalDate date) {
        selectPeriod(new LedgerPeriod(period.unit(), date));
    }

    void selectPeriod(LedgerPeriod target) {
        if (Facts.validYear(target.anchor().getYear())) {
            period = target;
            visibleCount = PAGE_SIZE;
            positions.remove(LEDGER);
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
            app.refreshCategoryAlerts();
            app.rates().request(false);
            WechatPageService.stopReading();
            AlipayPageService.stopReading();
            stopService(new Intent(this, GuardService.class));
            render();
            return;
        }
        new Sheet.Builder(this)
            .setTitle("开启本机自动记账")
            .setView(new Guides(this).automatic())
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

    void switchCategoryAlerts() {
        boolean enabled = !app.options().categoryAlerts();
        app.options().categoryAlerts(enabled);
        app.refreshCategoryAlerts();
        if (enabled && !app.categoryAlerts().available()) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
                && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, CATEGORY_PERMISSION);
            } else {
                settings(new Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                    .putExtra(Settings.EXTRA_APP_PACKAGE, getPackageName()));
            }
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
        if (request == CATEGORY_PERMISSION) {
            if (!app.categoryAlerts().available()) {
                message("通知未开启，仍可在账本中分类");
            }
            render();
            return;
        }
        if (request == REVIEW_PERMISSION) {
            if (!app.alerts().available()) {
                new Sheet.Builder(this)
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
        LinearLayout guide = ui.column();
        ui.add(guide, ui.option(R.drawable.v_download, "导出微信或支付宝账单", "选择「用于个人对账」", null));
        ui.rule(guide);
        ui.add(guide, ui.option(R.drawable.v_ledger, "解压后选择 CSV 或 XLSX", "人民币账单 · 北京时间", null));
        ui.rule(guide);
        ui.add(guide, ui.option(R.drawable.v_double_check, "预览后再导入", "保留手选分类和个人备注", null));
        ui.gap(guide, 10);
        LinearLayout local = ui.row();
        local.setBackground(ui.surface(Ui.PALE, 14));
        ui.pad(local, 12, 12);
        local.addView(ui.glyph(R.drawable.v_lock, Ui.SUCCESS, 18));
        ui.gap(local, 8);
        ui.fill(local, ui.text("仅在本机核对，文件不上传", 13, Ui.SUCCESS, true));
        ui.add(guide, local);
        new Sheet.Builder(this)
            .setTitle("账单补漏")
            .setView(guide)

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
        LinearLayout preview = ui.column();
        if (plan.empty()) {
            int icon = plan.unchanged() > 0 ? R.drawable.v_double_check : R.drawable.v_info;
            ui.add(preview, ui.option(icon, "没有新账目", "本次不会修改账本", null));
        } else {
            LinearLayout counts = ui.row();
            counts.setBackground(ui.surface(Ui.PAPER, 18));
            ui.pad(counts, 6, 16);
            ui.centeredMetric(counts, "新增", Integer.toString(plan.inserted()), 20);
            ui.centeredMetric(counts, "补全", Integer.toString(plan.matched()), 20);
            ui.centeredMetric(counts, "待核对", Integer.toString(plan.review()), 20);
            ui.add(preview, counts);
            ui.gap(preview, 10);
        }
        if (plan.unchanged() > 0) {
            ui.pair(preview, "已存在", plan.unchanged() + " 笔");
        }
        if (plan.skipped() > 0) {
            if (plan.unchanged() > 0) {
                ui.rule(preview);
            }
            ui.pair(preview, "非交易、失败或信息不全", plan.skipped() + " 行");
        }
        if (!plan.empty()) {
            ui.gap(preview, 6);
            String hint = plan.review() > 0 ? "保留手选分类，待核对暂不计入收支" : "保留手选分类和个人备注";
            ui.add(preview, ui.small(hint));
        }
        Sheet.Builder builder = new Sheet.Builder(this)
            .setTitle(plan.source() + " · 导入预览")
            .setView(preview);
        if (!plan.empty()) {
            builder.setPositiveButton("确认导入", (dialog, which) -> app.accept(plan, result -> {
                message(result);
                navigate(LEDGER);
            }));
        }
        builder.show();
    }
}
