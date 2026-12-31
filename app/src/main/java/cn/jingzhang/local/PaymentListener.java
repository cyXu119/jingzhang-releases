package cn.jingzhang.local;

import android.app.Notification;
import android.os.Bundle;
import android.service.notification.NotificationListenerService;
import android.service.notification.StatusBarNotification;

import java.util.regex.Pattern;

/**
 * 系统持有绑定；断开后只请求系统重连，不轮询其他应用。
 */
public final class PaymentListener extends NotificationListenerService {
    private static final long LOOKBACK = 12L * 60 * 60 * 1000;
    private static final Pattern RECEIPT_FIELD = Pattern.compile("^(?:商户全称|商户名称|商家名称|商品说明|商品名称|商品信息)"
        + "\\s*:\\s*[\\p{L}0-9()·& -]{2,46}$");
    private static final Pattern PRIVATE_FIELD = Pattern.compile("电话|地址|联系人|姓名|账户|密码|验证码|单号|小区|楼栋|"
        + "优惠|领取|点击|提醒|支付|付款|收款|扣款|退款|订单|尾号|\\d(?:[- ]?\\d){3,}|\\d元");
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
            } else if (source == Source.ALIPAY || source == Source.WECHAT) {
                text = paymentText(extras, title, text);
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
     * 仅接受当前付款的标准字段。完整标题可补空正文，副标题只能补明确标注的单个商品或商户，
     * 不借它确定金额或支付状态。微信仍须先通过发送者检查，不读消息列表和会话摘要。
     */
    private static String paymentText(Bundle data, String title, String text) {
        String expanded = value(data, Notification.EXTRA_TITLE_BIG, 160);
        boolean singleTitle = !expanded.contains("\n") && !title.contains(expanded);
        if (text.isEmpty() && singleTitle) {
            if (Facts.any(expanded, "支付成功", "付款成功", "扣款成功", "收款到账", "退款到账", "元的支出")) {
                return expanded;
            }
        }
        String field = Facts.tidy(value(data, Notification.EXTRA_SUB_TEXT, 64));
        if (text.isEmpty() || !RECEIPT_FIELD.matcher(field).matches()) {
            return text;
        }
        boolean repeated = title.contains(field) || text.contains(field);
        if (repeated || PRIVATE_FIELD.matcher(field).find()) {
            return text;
        }
        boolean product = field.startsWith("商品");
        boolean exists = product ? Facts.any(text, "商品", "订单内容", "消费项目") : !PaymentParser.merchant(text).isEmpty();
        return exists ? text : text + "，" + field;
    }

    /**
     * 仅在已识别的配送进度里查找系统给出的副标题，不读取自定义布局。
     */
    private static String deliveryText(Bundle data, String title, String text) {
        String visible = (title + " " + text).trim();
        if (!DeliveryHint.isProgress(visible)) {
            return text;
        }
        boolean accepted = visible.endsWith("商家已接单") || visible.endsWith("订单已接单");
        StringBuilder result = new StringBuilder(text);
        for (String key : new String[]{Notification.EXTRA_TEXT, Notification.EXTRA_SUB_TEXT,
            Notification.EXTRA_TITLE_BIG, Notification.EXTRA_SUMMARY_TEXT}) {
            String detail = value(data, key, 120);
            boolean additional = !detail.isEmpty() && !title.contains(detail);
            if (additional && result.indexOf(detail) < 0) {
                if (DeliveryHint.describesOrder(detail)) {
                    result.append('，').append(detail);
                } else if (accepted && result.length() == text.length()) {
                    if (!DeliveryHint.plainStoreLine(detail)) {
                        continue;
                    }
                    // 部分闪购把接单状态和店名分放在两行。后续仍需校验店名及订单归属。
                    result.append(' ').append(detail);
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
