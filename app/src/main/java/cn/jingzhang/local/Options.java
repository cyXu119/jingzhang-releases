package cn.jingzhang.local;

import android.app.NotificationManager;
import android.content.ComponentName;
import android.content.Context;
import android.content.SharedPreferences;
import android.service.notification.NotificationListenerService;
import android.util.Log;

import java.time.LocalDate;

/**
 * 这里只保存授权选项和服务状态，不保存通知或交易详情。
 */
final class Options {
    private static final String ENABLED = "listening";
    private static final String START = "since";
    private static final String GUARD = "guard";
    private static final String REVIEW_ALERTS = "review_alerts";
    private static final String WECHAT_PAGES = "wechat_page_since";
    private static final String ALIPAY_PAGES = "alipay_result_since";
    private static final String CONNECTION_TIMES = "listener_times";
    private final SharedPreferences prefs;
    private final Context context;
    /**
     * 与开关同步的通知监听中断记录，主线程更新。
     */
    private final ListenerHistory history;

    Options(Context context) {
        this.context = context.getApplicationContext();
        prefs = context.getSharedPreferences("settings", Context.MODE_PRIVATE);
        history = ListenerHistory.restore(prefs.getString(CONNECTION_TIMES, ""));
    }

    boolean enabled() {
        return prefs.getBoolean(ENABLED, false);
    }

    boolean allowed(Source source) {
        return prefs.getBoolean(source.switchKey(), source != Source.MESSAGE);
    }

    long since(Source source) {
        return Math.max(prefs.getLong(START, Long.MAX_VALUE), prefs.getLong("since_" + source.switchKey(), 0L));
    }

    boolean accepts(Source source, long time) {
        return source != null && enabled() && allowed(source) && time >= since(source);
    }

    void setSource(Source source, boolean on) {
        prefs.edit().putBoolean(source.switchKey(), on)
            .putLong("since_" + source.switchKey(), System.currentTimeMillis()).apply();
    }

    void enable(boolean on) {
        if (on == enabled()) {
            return;
        }
        SharedPreferences.Editor change = prefs.edit().putBoolean(ENABLED, on);
        long now = System.currentTimeMillis();
        if (on) {
            change.putLong(START, now);
            if (PaymentListener.connected()) {
                history.connected(now);
            }
        } else {
            history.finish(now);
            change.putBoolean(GUARD, false);
            change.remove(WECHAT_PAGES);
            change.remove(ALIPAY_PAGES);
        }
        change.putString(CONNECTION_TIMES, history.encode()).apply();
    }

    void listenerState(boolean connected) {
        if (!enabled()) {
            return;
        }
        long now = System.currentTimeMillis();
        if (connected) {
            history.connected(now);
        } else {
            history.disconnected(now);
        }
        prefs.edit().putString(CONNECTION_TIMES, history.encode()).apply();
    }

    ListenerHistory.Report gaps(LocalDate start, LocalDate end) {
        return history.report(start, end, System.currentTimeMillis());
    }

    boolean guard() {
        return prefs.getBoolean(GUARD, false);
    }

    boolean reviewAlerts() {
        return prefs.getBoolean(REVIEW_ALERTS, true);
    }

    void reviewAlerts(boolean enabled) {
        prefs.edit().putBoolean(REVIEW_ALERTS, enabled).apply();
    }

    boolean onlineRates() {
        return prefs.getBoolean("online_rates", true);
    }

    void onlineRates(boolean enabled) {
        prefs.edit().putBoolean("online_rates", enabled).apply();
    }

    boolean pages() {
        return prefs.contains(WECHAT_PAGES);
    }

    long pageStart() {
        return Math.max(since(Source.WECHAT), prefs.getLong(WECHAT_PAGES, Long.MAX_VALUE));
    }

    boolean pageAllowed(long time) {
        return accepts(Source.WECHAT, time) && time >= pageStart();
    }

    boolean alipayPages() {
        return prefs.contains(ALIPAY_PAGES);
    }

    long alipayStart() {
        return Math.max(since(Source.ALIPAY), prefs.getLong(ALIPAY_PAGES, Long.MAX_VALUE));
    }

    boolean alipayAllowed(long time) {
        return accepts(Source.ALIPAY, time) && time >= alipayStart();
    }

    void alipayPages(boolean on) {
        if (on) {
            prefs.edit().putLong(ALIPAY_PAGES, System.currentTimeMillis()).apply();
        } else {
            prefs.edit().remove(ALIPAY_PAGES).apply();
        }
    }

    void pages(boolean on) {
        if (on) {
            prefs.edit().putLong(WECHAT_PAGES, System.currentTimeMillis()).apply();
        } else {
            prefs.edit().remove(WECHAT_PAGES).apply();
        }
    }

    void setGuard(boolean on) {
        prefs.edit().putBoolean(GUARD, on).apply();
    }

    boolean access() {
        return context.getSystemService(NotificationManager.class)
            .isNotificationListenerAccessGranted(component());
    }

    boolean listening() {
        return enabled() && access();
    }

    void reconnect() {
        if (!listening() || PaymentListener.connected()) {
            return;
        }
        try {
            NotificationListenerService.requestRebind(component());
        } catch (SecurityException revoked) {
            Log.w("Ledger", "无法重新连接通知服务，请检查授权");
        }
    }

    boolean privateMode() {
        return prefs.getBoolean("screen", false);
    }

    void privateMode(boolean enabled) {
        prefs.edit().putBoolean("screen", enabled).apply();
    }

    private ComponentName component() {
        return new ComponentName(context, PaymentListener.class);
    }
}
