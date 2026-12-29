package cn.jingzhang.local;

import android.app.Notification;
import android.os.Bundle;
import android.service.notification.NotificationListenerService;
import android.service.notification.StatusBarNotification;

/**
 * 系统持有绑定；断开后只请求系统重连，不轮询其他应用。
 */
public final class PaymentListener extends NotificationListenerService {
    private static final long LOOKBACK = 12L * 60 * 60 * 1000;
    private static volatile boolean live;
    private LedgerApp app;

    static boolean connected() {
        return live;
    }

    @Override
    public void onCreate() {
        super.onCreate();
        app = (LedgerApp) getApplication();
    }

    @Override
    public void onListenerConnected() {
        live = true;
        app.options().listenerState(true);
        app.refresh();
        GuardService.refreshState();
        if (!app.options().enabled()) {
            return;
        }
        try {
            StatusBarNotification[] active = getActiveNotifications();
            if (active != null) {
                for (StatusBarNotification item : active) {
                    process(item);
                }
            }
        } catch (SecurityException revoked) {
            lostConnection();
        }
    }

    @Override
    public void onListenerDisconnected() {
        lostConnection();
        app.options().reconnect();
        GuardService.refreshState();
    }

    @Override
    public void onDestroy() {
        lostConnection();
        super.onDestroy();
    }

    private void lostConnection() {
        if (live) {
            live = false;
            app.options().listenerState(false);
            app.refresh();
        }
    }

    @Override
    public void onNotificationPosted(StatusBarNotification item) {
        process(item);
    }

    private void process(StatusBarNotification item) {
        if (item == null || !app.options().enabled()) {
            return;
        }
        Source source = Source.find(item.getPackageName());
        long posted = item.getPostTime();
        if (!app.options().accepts(source, posted) || posted < System.currentTimeMillis() - LOOKBACK) {
            return;
        }
        Notification info = item.getNotification();
        if (info == null || info.extras == null) {
            return;
        }
        if ((info.flags & Notification.FLAG_GROUP_SUMMARY) != 0) {
            return;
        }
        // 短信分组可能重建旧通知、改变通知键和投递时间，原消息时间仍然不变。
        long time = info.when > 0 && info.when <= posted ? info.when : posted;
        if (!app.options().accepts(source, time) || time < System.currentTimeMillis() - LOOKBACK) {
            return;
        }
        try {
            Bundle extras = info.extras;
            String title = value(extras, Notification.EXTRA_TITLE, 100);
            if (!PaymentParser.isPaymentSender(source, title)) {
                return;
            }
            String text = body(extras, source);
            if (source.family() == Source.Family.ORDER) {
                text = deliveryText(extras, title, text);
            }
            boolean titleOnly = !title.isEmpty() && source != Source.MESSAGE;
            if (text.isEmpty() && !titleOnly) {
                app.capture().observe(source, time, "无可读正文");
                return;
            }
            String key = source == Source.MESSAGE ? item.getPackageName() : item.getKey();
            app.notice(source, title, text, time, key);
        } catch (android.os.BadParcelableException | ClassCastException unreadable) {
            // 某些自定义通知并不提供标准文本字段，不读取通知布局或聊天历史。
            return;
        }
    }

    /**
     * 仅在已识别的配送进度里查找系统给出的副标题，不读取自定义布局。
     */
    private static String deliveryText(Bundle data, String title, String text) {
        String visible = title + " " + text;
        if (!DeliveryHint.isProgress(visible)) {
            return text;
        }
        StringBuilder result = new StringBuilder(text);
        for (String key : new String[]{Notification.EXTRA_TEXT, Notification.EXTRA_SUB_TEXT,
            Notification.EXTRA_TITLE_BIG, Notification.EXTRA_SUMMARY_TEXT}) {
            String detail = value(data, key, 120);
            boolean additional = !detail.isEmpty() && !title.contains(detail);
            if (additional && result.indexOf(detail) < 0) {
                if (DeliveryHint.describesOrder(detail)) {
                    result.append('，').append(detail);
                }
            }
        }
        return result.toString();
    }

    private static String body(Bundle data, Source source) {
        String text = value(data, Notification.EXTRA_TEXT, 900);
        // 展开后的聊天或短信可能包含同一会话的多条历史内容，只看当前一条。
        if (source == Source.MESSAGE) {
            return text;
        }
        String extended = value(data, Notification.EXTRA_BIG_TEXT, 900);
        if (source == Source.WECHAT) {
            // 只选择同一条支付提醒的完整版本，不读取消息数组或历史会话。
            return WechatReceipt.currentText(text, extended);
        }
        return extended.length() > text.length() ? extended : text;
    }

    private static String value(Bundle data, String key, int max) {
        CharSequence content = data.getCharSequence(key);
        if (content == null || content.length() > max) {
            return "";
        }
        return content.toString();
    }
}
