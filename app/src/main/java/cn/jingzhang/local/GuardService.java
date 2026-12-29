package cn.jingzhang.local;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Intent;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;

/**
 * 用户选开的常驻状态提示。检查连接时不唤醒休眠设备，不轮询交易。
 */
public final class GuardService extends Service {
    private static final int STATUS_ID = 42;
    private static final String CHANNEL = "listener_health";
    private static final long CHECK_INTERVAL = 5L * 60_000;
    private static GuardService current;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable check = this::checkConnection;
    private LedgerApp app;
    private String lastText = "";

    @Override
    public void onCreate() {
        super.onCreate();
        app = (LedgerApp) getApplication();
        current = this;
        NotificationChannel channel = new NotificationChannel(CHANNEL, "后台守护", NotificationManager.IMPORTANCE_LOW);
        channel.setDescription("只显示自动记账连接状态，不展示账目");
        channel.setSound(null, null);
        channel.setShowBadge(false);
        getSystemService(NotificationManager.class).createNotificationChannel(channel);
    }

    static boolean active() {
        return current != null;
    }

    static void refreshState() {
        if (current != null) {
            current.handler.post(current.check);
        }
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        lastText = statusText();
        startForeground(STATUS_ID, statusNotification(lastText));
        checkConnection();
        app.refresh();
        return START_STICKY;
    }

    private void checkConnection() {
        handler.removeCallbacks(check);
        Options options = app.options();
        if (!options.guard() || !options.listening()) {
            stopForeground(STOP_FOREGROUND_REMOVE);
            stopSelf();
            return;
        }
        options.reconnect();
        String text = statusText();
        if (!text.equals(lastText)) {
            getSystemService(NotificationManager.class).notify(STATUS_ID, statusNotification(text));
            lastText = text;
        }
        handler.postDelayed(check, CHECK_INTERVAL);
    }

    private String statusText() {
        if (app.failed()) {
            return "账本暂不可用，点此检查";
        }
        return PaymentListener.connected() ? "自动记账已连接 · 仅在本机处理" : "正在恢复通知连接";
    }

    private Notification statusNotification(String text) {
        Intent open = new Intent(this, MainActivity.class).putExtra("show_guard", true);
        PendingIntent content = PendingIntent.getActivity(this, 0, open,
            PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        return new Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_guard)
            .setContentTitle("静账 · 后台守护")
            .setContentText(text)
            .setOngoing(true)
            .setShowWhen(false)
            .setOnlyAlertOnce(true)
            .setCategory(Notification.CATEGORY_SERVICE)
            .setVisibility(Notification.VISIBILITY_SECRET)
            .setContentIntent(content)
            .build();
    }

    @Override
    public void onDestroy() {
        handler.removeCallbacks(check);
        current = null;
        app.refresh();
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
