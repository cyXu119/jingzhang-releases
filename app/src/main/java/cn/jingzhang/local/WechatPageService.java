package cn.jingzhang.local;

import android.accessibilityservice.AccessibilityService;
import android.content.Intent;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;

import java.util.List;

/**
 * 只在用户主动授权的微信交易结果窗口内，短暂读取可见的非敏感文字。
 * 未识别的窗口一律忽略，不做任何点击、手势或截屏。
 */
public final class WechatPageService extends AccessibilityService {
    private static final int NO_WINDOW = -1;
    private static final int READ_LIMIT = 5;
    private static final long[] READ_DELAYS = {40L, 200L, 610L, 1350L};
    private static final long CHANGE_MS = 150L;
    private static final long SHARED_CHANGE_MS = 650L;
    private static final long FIRST_CHANGE_MS = 240L;
    private static final long WINDOW_MS = 6500L;
    private static final int PANE_CHANGE = AccessibilityEvent.CONTENT_CHANGE_TYPE_PANE_APPEARED
        | AccessibilityEvent.CONTENT_CHANGE_TYPE_PANE_TITLE;
    private static volatile WechatPageService current;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable inspect = this::inspect;
    private LedgerApp app;
    private WechatReceipt.Page page;
    /**
     * 共用窗口每次都要重新匹配交易标记，不能沿用上一次检查的结果。
     */
    private boolean shared;
    private int window = NO_WINDOW;
    private WechatVisit visit;
    private long opened;
    private long lastProbe;
    private long scheduledAt;
    private int attempts;
    private boolean queued;
    /**
     * 上一次只取得空白页面。下次核对时重新向同一微信窗口请求内容。
     */
    private boolean refreshBlank;

    static boolean connected() {
        return current != null;
    }

    static boolean authorized(Options options, long time) {
        return connected() && options.pageAllowed(time);
    }

    static void stopReading() {
        WechatPageService service = current;
        if (service != null) {
            service.clearWindow();
            service.disableSelf();
        }
    }

    @Override
    protected void onServiceConnected() {
        super.onServiceConnected();
        app = (LedgerApp) getApplication();
        current = this;
        app.refresh();
    }

    @Override
    public void onAccessibilityEvent(AccessibilityEvent event) {
        if (app == null || event == null) {
            return;
        }
        long now = System.currentTimeMillis();
        if (!authorized(app.options(), now) || !WechatWindow.wechat(event.getPackageName())) {
            clearWindow();
            return;
        }
        String type = String.valueOf(event.getClassName());
        if (excluded(event, type)) {
            // 后台窗口刷新输入框时，不能取消前台结果页已经排队的核对。
            if (event.getWindowId() == window || event.getEventType() == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
                clearWindow();
            }
            return;
        }
        app.capture().wechatEvent(app.options().pageStart());
        if (event.getEventType() == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
            boolean sameContainer = shared && window == event.getWindowId();
            if (sameContainer && paneChanged(event, type)) {
                sharedState(event);
                return;
            }
            enter(event, type, now);
            return;
        }
        if (window != event.getWindowId() || window == NO_WINDOW) {
            if (WechatReceipt.window(type) != null || WechatWindow.shared(type)) {
                enter(event, type, now);
            }
            return;
        }
        if (shared) {
            if (refreshBlank && readyForChange()) {
                handler.removeCallbacks(inspect);
                inspect(event);
                return;
            }
            sharedChanged();
        } else if (now - opened > WINDOW_MS) {
            clearWindow();
        } else if (attempts < READ_LIMIT && !queued) {
            schedule(CHANGE_MS);
        }
    }

    private boolean readyForChange() {
        // 首次空白后，首个变化可能就是短暂的转账成功页。其余变化按间隔合并。
        return attempts == 1 || SystemClock.uptimeMillis() - lastProbe >= CHANGE_MS;
    }

    private static boolean paneChanged(AccessibilityEvent event, String type) {
        boolean known = type.startsWith("android.") || WechatWindow.shared(type);
        return known && (event.getContentChangeTypes() & PANE_CHANGE) != 0;
    }

    private static boolean excluded(AccessibilityEvent event, String type) {
        if (event.isPassword() || Facts.any(type, "Chatting", "ChatRoom", "Conversation", "LauncherUI",
            "Password", "Pwd", "EditText", "InputMethod", "Keyboard", "Verify", "Cashier")) {
            return true;
        }
        return Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE && event.isAccessibilityDataSensitive();
    }

    /**
     * 账单列表和单笔详情可能复用一个窗口。初次重试结束后，仅响应内容变化，空闲时不轮询。
     */
    private void sharedChanged() {
        long now = SystemClock.uptimeMillis();
        long interval = attempts < READ_DELAYS.length ? FIRST_CHANGE_MS : SHARED_CHANGE_MS;
        long delay = Math.max(CHANGE_MS, lastProbe + interval - now);
        if (!queued || scheduledAt > now + delay) {
            handler.removeCallbacks(inspect);
            schedule(delay);
        }
    }

    /**
     * 共用窗口再次展示时重新给页面加载留出时间。保留同一次访问的识别码，避免重绘造成重复入账。
     */
    private void sharedState(AccessibilityEvent event) {
        boolean idle = !queued && SystemClock.uptimeMillis() - lastProbe >= SHARED_CHANGE_MS;
        if (idle && attempts >= READ_DELAYS.length) {
            attempts = 0;
            refreshBlank = false;
            app.capture().sharedWindow(app.options().pageStart(), WechatWindow.Miss.SWITCHED);
            inspect(event);
            return;
        }
        sharedChanged();
    }

    private void enter(AccessibilityEvent event, String type, long now) {
        WechatReceipt.Page next = WechatReceipt.window(type);
        boolean candidate = WechatWindow.shared(type);
        if (next == null && WechatReceipt.titledResult(type)) {
            next = resultByTitle(event, type);
            if (next == null) {
                app.capture().observe(Source.WECHAT_PAGE, now, "遇到未适配的支付窗口，未读取内容");
            }
        }
        if (!candidate && next == null) {
            clearWindow();
            return;
        }
        if (event.getWindowId() == NO_WINDOW) {
            app.capture().observe(Source.WECHAT_PAGE, now, "交易窗口标识不可用");
            clearWindow();
            return;
        }
        boolean samePage = next == page && shared == candidate;
        if (samePage && window == event.getWindowId()) {
            if (shared) {
                sharedState(event);
            }
            return;
        }
        clearWindow();
        page = next;
        shared = candidate;
        window = event.getWindowId();
        opened = now;
        visit = new WechatVisit();
        if (shared) {
            app.capture().sharedWindow(app.options().pageStart(), WechatWindow.Miss.SWITCHED);
            inspect(event);
        } else {
            app.capture().observe(Source.WECHAT_PAGE, opened, "交易页停留过短或已切换");
            schedule(READ_DELAYS[0]);
        }
    }

    private static WechatReceipt.Page resultByTitle(AccessibilityEvent event, String type) {
        // 只处理微信支付组件的结果类窗口标题，不查询通用网页或聊天窗口的任何文字。
        List<CharSequence> titles = event.getText();
        if (titles.size() != 1 || titles.get(0) == null) {
            return null;
        }
        return WechatReceipt.titledPage(type, titles.get(0).toString().trim());
    }

    private void schedule(long after) {
        scheduledAt = SystemClock.uptimeMillis() + after;
        queued = handler.postAtTime(inspect, scheduledAt);
    }

    /**
     * 窗口很快关闭时，事件来源可能是唯一可见的结果控件。只在当前共用窗口内当场核对，
     * 要求支付成功、待对方收款和完成三个标记齐全。不保留事件，不拼接不同来源的文字。
     */
    private void checkTransferSource(AccessibilityEvent event) {
        try {
            AccessibilityNodeInfo source = event.getSource();
            if (!sameWindow(source) || !WechatWindow.allowed(source)) {
                return;
            }
            if (WechatWindow.visibleMarkers(source).completeTransfer()) {
                submit(source, WechatReceipt.Page.PAYMENT);
            }
        } catch (IllegalStateException | SecurityException unavailable) {
            // 来源已失效时，仍按正常时序检查当前窗口，不使用失效事件的文字。
            return;
        }
    }

    private void inspect() {
        inspect(null);
    }

    /**
     * 共用窗口首次展示时立即检查，后续定时检查不持有事件或控件。
     */
    private void inspect(AccessibilityEvent event) {
        queued = false;
        if (window == NO_WINDOW || !authorized(app.options(), opened)) {
            clearWindow();
            return;
        }
        long now = System.currentTimeMillis();
        if (!shared && now - opened > WINDOW_MS) {
            clearWindow();
            return;
        }
        lastProbe = SystemClock.uptimeMillis();
        attempts = Math.min(attempts + 1, READ_LIMIT);
        if (shared && now - opened > WINDOW_MS) {
            opened = now;
        }
        try {
            AccessibilityNodeInfo root = getRootInActiveWindow();
            if (root == null) {
                unavailable("未取得页面内容");
            } else if (sameWindow(root)) {
                if (fresh(root)) {
                    readTransaction(root, event);
                }
            } else if (attempts >= READ_DELAYS.length) {
                unavailable("已离开支付窗口，未继续读取");
                clearWindow();
                return;
            }
        } catch (IllegalStateException | SecurityException noAccess) {
            app.capture().observe(Source.WECHAT_PAGE, opened, "无法读取此页面");
            clearWindow();
            return;
        }
        if (attempts < READ_DELAYS.length) {
            schedule(READ_DELAYS[attempts]);
        }
    }

    private boolean sameWindow(AccessibilityNodeInfo node) {
        if (node == null || node.getWindowId() != window) {
            return false;
        }
        return WechatWindow.wechat(node.getPackageName());
    }

    private boolean fresh(AccessibilityNodeInfo root) {
        if (!refreshBlank) {
            return true;
        }
        refreshBlank = false;
        return root.refresh() && sameWindow(root);
    }

    private void unavailable(String reason) {
        // 共用窗口关闭时保留已确认的诊断结果，不能用离开页面的回调覆盖它。
        if (!shared) {
            app.capture().observe(Source.WECHAT_PAGE, opened, reason);
        }
    }

    private void readTransaction(AccessibilityNodeInfo root, AccessibilityEvent event) {
        WechatReceipt.Page target = page;
        if (shared) {
            WechatWindow result = WechatWindow.inspect(root);
            target = result.page();
            if (target == null) {
                WechatWindow.Miss miss = result.miss();
                app.capture().sharedWindow(app.options().pageStart(), miss);
                if (miss.blank()) {
                    blankPage(root, event);
                }
                return;
            }
        }
        submit(root, target);
    }

    private void blankPage(AccessibilityNodeInfo root, AccessibilityEvent event) {
        if (event != null) {
            checkTransferSource(event);
        }
        if (attempts < READ_DELAYS.length) {
            refreshBlank = true;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                clearCachedSubtree(root);
            }
        }
    }

    private void submit(AccessibilityNodeInfo root, WechatReceipt.Page target) {
        List<String> labels = WechatWindow.collect(root, shared);
        if (labels == null) {
            app.capture().observe(Source.WECHAT_PAGE, opened, "敏感或复杂页面已跳过");
            return;
        }
        if (shared) {
            app.capture().sharedMatch(app.options().pageStart());
        }
        app.paymentPage(labels, target, opened, visit, shared);
    }

    private void clearWindow() {
        handler.removeCallbacks(inspect);
        queued = false;
        refreshBlank = false;
        window = NO_WINDOW;
        page = null;
        shared = false;
        visit = null;
        attempts = 0;
    }

    @Override
    public void onInterrupt() {
        clearWindow();
    }

    private void detach() {
        clearWindow();
        if (current == this) {
            current = null;
            app.refresh();
        }
    }

    @Override
    public boolean onUnbind(Intent intent) {
        detach();
        return super.onUnbind(intent);
    }

    @Override
    public void onDestroy() {
        detach();
        super.onDestroy();
    }
}
