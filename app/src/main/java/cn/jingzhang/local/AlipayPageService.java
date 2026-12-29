package cn.jingzhang.local;

import android.accessibilityservice.AccessibilityService;
import android.content.Intent;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.text.TextUtils;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;

/**
 * 单独授权的支付宝付款结果识别。只响应支付宝窗口变化，不监听输入、截屏或执行操作。
 */
public final class AlipayPageService extends AccessibilityService {
    private static final int NO_WINDOW = -1;
    private static final int NODE_LIMIT = 180;
    private static final int DEPTH_LIMIT = 24;
    private static final long FIRST_MS = 45L;
    private static final long CHECK_MS = 190L;
    private static final long IDLE_MS = 680L;
    private static final int INITIAL_CHECKS = 2;
    private static final int CHECK_LIMIT = 5;
    private static final int RECENT_WINDOWS = 6;
    private static final long LEAVE_MS = 480L;
    private static final String NO_ROOT = "A0 · 收到支付宝事件，未取得对应页面";
    private static final String BLOCKED = "A3 · 输入、敏感或复杂页面已跳过";
    private static volatile AlipayPageService current;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable inspect = this::inspect;
    private final LinkedHashMap<Integer, AlipayVisit> recent = new LinkedHashMap<>();
    private LedgerApp app;
    private int window = NO_WINDOW;
    private int attempts;
    private boolean queued;
    private boolean excluded;
    private boolean leaving;
    private long lastCheck;
    private long session;
    private long opened;
    private AlipayVisit visit;

    static boolean connected() {
        return current != null;
    }

    static boolean authorized(Options options, long time) {
        return connected() && options.alipayAllowed(time);
    }

    static void stopReading() {
        AlipayPageService service = current;
        if (service != null) {
            service.clear();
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

    private static boolean alipay(CharSequence name) {
        return name != null && Source.find(name.toString()) == Source.ALIPAY;
    }

    @Override
    public void onAccessibilityEvent(AccessibilityEvent event) {
        if (app == null || event == null) {
            return;
        }
        long now = System.currentTimeMillis();
        if (!alipay(event.getPackageName()) || !authorized(app.options(), now)) {
            clear();
            return;
        }
        int id = event.getWindowId();
        long since = app.options().alipayStart();
        if (id == NO_WINDOW) {
            app.capture().alipayWindow(since, NO_ROOT);
            return;
        }
        boolean state = event.getEventType() == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED;
        if (session != since) {
            clear();
            session = since;
        }
        if (id != window) {
            enter(id);
            app.capture().alipayWindow(session, NO_ROOT);
        }
        if (state) {
            String type = String.valueOf(event.getClassName());
            excluded = Facts.any(type, "Password", "Pwd", "EditText", "InputMethod", "Keyboard", "Verify",
                "Passcode", "ChatActivity", "ChatRoom", "Conversation", "LoginActivity");
        }
        if (event.isPassword() || excluded) {
            leaving = false;
            cancel();
            return;
        }
        if (queued) {
            return;
        }
        int changes = event.getContentChangeTypes();
        boolean structural = state || (changes & AccessibilityEvent.CONTENT_CHANGE_TYPE_SUBTREE) != 0;
        if (finished() && !structural) {
            return;
        }
        boolean idle = finished() || attempts >= CHECK_LIMIT;
        long spacing = idle ? IDLE_MS : CHECK_MS;
        schedule(Math.max(FIRST_MS, lastCheck + spacing - SystemClock.uptimeMillis()));
    }

    /**
     * 弹窗关闭后可能重新收到原窗口的事件。仅恢复已经完成的访问，未核实的两帧不能跨窗口拼接。
     */
    private void enter(int id) {
        if (visit != null) {
            recent.put(window, visit);
        }
        AlipayVisit previous = recent.remove(id);
        if (recent.size() > RECENT_WINDOWS) {
            recent.remove(recent.keySet().iterator().next());
        }
        resetWindow();
        window = id;
        if (previous != null && previous.finished()) {
            visit = previous;
        }
    }

    private void schedule(long delay) {
        queued = handler.postDelayed(inspect, delay);
    }

    private boolean finished() {
        return visit != null && visit.finished();
    }

    private void inspect() {
        queued = false;
        if (window == NO_WINDOW || excluded) {
            return;
        }
        if (!authorized(app.options(), System.currentTimeMillis()) || session != app.options().alipayStart()) {
            clear();
            return;
        }
        lastCheck = SystemClock.uptimeMillis();
        attempts = Math.min(CHECK_LIMIT, attempts + 1);
        try {
            AccessibilityNodeInfo root = getRootInActiveWindow();
            if (root != null) {
                if (root.getWindowId() != window || !alipay(root.getPackageName())) {
                    return;
                }
                checkResult(root);
            }
        } catch (IllegalStateException | SecurityException inaccessible) {
            app.capture().alipayWindow(session, NO_ROOT);
            return;
        }
        // 只在刚进入窗口和首次命中时短暂复核。其余时间等待系统投递变化，不常驻轮询。
        if (finished() || queued) {
            return;
        }
        int limit = visit == null ? INITIAL_CHECKS : CHECK_LIMIT;
        if (attempts < limit) {
            schedule(CHECK_MS);
        }
    }

    private void checkResult(AccessibilityNodeInfo root) {
        AlipayMarkers markers = new AlipayMarkers();
        if (!inspectNode(root, markers, null, new int[]{NODE_LIMIT}, 0)) {
            leaving = false;
            app.capture().alipayWindow(session, BLOCKED);
            return;
        }
        if (visit != null && markers.outsideResult()) {
            verifyDeparture();
            return;
        }
        leaving = false;
        if (finished()) {
            return;
        }
        if (!markers.matches()) {
            app.capture().alipayWindow(session, markers.reason());
            return;
        }
        List<String> labels = new ArrayList<>();
        if (!inspectNode(root, null, labels, new int[]{NODE_LIMIT}, 0)) {
            app.capture().alipayWindow(session, BLOCKED);
            return;
        }
        if (visit == null) {
            visit = new AlipayVisit();
            opened = System.currentTimeMillis();
            attempts = 1;
        }
        app.alipayPage(labels, opened, visit);
    }

    /**
     * 同一个窗口也可能装载下一笔付款。两次都看见有文字、没有任何结果标记的界面才结束本次访问。
     */
    private void verifyDeparture() {
        if (!leaving) {
            leaving = true;
            schedule(LEAVE_MS);
            return;
        }
        leaving = false;
        visit = null;
        attempts = CHECK_LIMIT;
    }

    /**
     * 首次遍历仅比对固定标记。第二次仍逐个排除敏感控件，解析器再独立核对同一帧的付款结果。
     */
    private boolean inspectNode(AccessibilityNodeInfo node, AlipayMarkers markers, List<String> labels,
        int[] remaining, int depth) {
        if (--remaining[0] < 0 || depth > DEPTH_LIMIT) {
            return false;
        }
        if (node.getWindowId() != window || !alipay(node.getPackageName())) {
            return false;
        }
        if (!node.isVisibleToUser()) {
            return true;
        }
        if (node.isPassword() || node.isEditable()) {
            return false;
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE && node.isAccessibilityDataSensitive()) {
            return false;
        }
        CharSequence title = node.getPaneTitle();
        CharSequence text = node.getText();
        CharSequence description = node.getContentDescription();
        accept(title, markers, labels);
        if (!TextUtils.equals(title, text)) {
            accept(text, markers, labels);
        }
        if (!TextUtils.equals(text, description) && !TextUtils.equals(title, description)) {
            accept(description, markers, labels);
        }
        if (markers != null && markers.rejected()) {
            return false;
        }
        for (int i = 0; i < node.getChildCount(); i++) {
            AccessibilityNodeInfo child = node.getChild(i);
            if (child != null && !inspectNode(child, markers, labels, remaining, depth + 1)) {
                return false;
            }
        }
        return true;
    }

    private static void accept(CharSequence value, AlipayMarkers markers, List<String> labels) {
        if (TextUtils.isEmpty(value)) {
            return;
        }
        if (markers != null) {
            markers.check(value);
        } else if (value.length() <= AlipayMarkers.MAX_LABEL) {
            labels.add(value.toString());
        }
    }

    private void cancel() {
        handler.removeCallbacks(inspect);
        queued = false;
    }

    private void clear() {
        recent.clear();
        resetWindow();
    }

    private void resetWindow() {
        cancel();
        window = NO_WINDOW;
        attempts = 0;
        lastCheck = 0L;
        visit = null;
        leaving = false;
        excluded = false;
    }

    @Override
    public void onInterrupt() {
        clear();
    }

    private void detach() {
        clear();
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
