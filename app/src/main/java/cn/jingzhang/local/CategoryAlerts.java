package cn.jingzhang.local;

import android.app.KeyguardManager;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.service.notification.StatusBarNotification;
import android.util.Log;

import java.util.List;
import java.util.UUID;

/**
 * 只在用户开启后为新消费发一次静音通知。操作绑定到当时显示的按钮，换组或划掉后旧按钮立即失效。
 *
 * @author Codex
 * @date 2026/12/30
 */
final class CategoryAlerts {
    static final String CHANNEL = "ledger_category";
    static final long DELAY = 30_000L;
    private static final int NOTICE = 45;
    private static final int PAGE_SIZE = 2;
    private static final long RECENT = 2L * 60_000;
    private static final long LIFETIME = 2L * 60 * 60_000;
    private static final String TOKEN = "category_page";
    private static final String OFFSET = "category_offset";
    private static final String HIDDEN = "category_amount_hidden";

    /**
     * 只在账本线程读取最新快照，通知不携带商户、原文或账户。
     */
    private final LedgerApp app;

    CategoryAlerts(LedgerApp app) {
        this.app = app;
    }

    private NotificationManager manager() {
        return app.getSystemService(NotificationManager.class);
    }

    boolean available() {
        try {
            NotificationChannel channel = manager().getNotificationChannel(CHANNEL);
            return manager().areNotificationsEnabled()
                && (channel == null || channel.getImportance() != NotificationManager.IMPORTANCE_NONE);
        } catch (RuntimeException unavailable) {
            return false;
        }
    }

    private void register() {
        NotificationChannel channel = new NotificationChannel(CHANNEL, "快捷分类", NotificationManager.IMPORTANCE_LOW);
        channel.setDescription("仅提醒新入账且缺少分类的消费");
        channel.setSound(null, null);
        channel.enableVibration(false);
        manager().createNotificationChannel(channel);
    }

    static boolean eligible(Entry row) {
        if (!Book.canFillCategory(row)) {
            return false;
        }
        return !row.from(Source.Family.BILL) && (row.fromNotification() || row.from(Source.Family.RECEIPT));
    }

    static boolean recent(Entry row) {
        long age = System.currentTimeMillis() - row.getTime();
        return age >= 0 && age <= RECENT;
    }

    /**
     * 冷启动和写入后只清理失效卡片，绝不重发已划掉的提醒。
     */
    void refresh() {
        try {
            for (StatusBarNotification notice : manager().getActiveNotifications()) {
                if (notice.getId() != NOTICE) {
                    continue;
                }
                boolean sensitive = app.options().privateMode() && !notice.getNotification().extras.getBoolean(HIDDEN);
                if (sensitive || target(notice.getTag()) == null) {
                    manager().cancel(notice.getTag(), NOTICE);
                }
            }
        } catch (RuntimeException unavailable) {
            Log.w("Ledger", "暂时无法撤回分类提醒");
        }
    }

    private Entry target(String id) {
        Options options = app.options();
        if (!app.ready() || !options.categoryAlerts()) {
            return null;
        }
        if (!options.listening()) {
            return null;
        }
        for (Entry row : app.entries()) {
            if (!row.getId().equals(id)) {
                continue;
            }
            if (!eligible(row) || System.currentTimeMillis() - row.getTime() >= LIFETIME) {
                return null;
            }
            return row.sources().stream().anyMatch(options::allowed) ? row : null;
        }
        return null;
    }

    void show(String id) {
        try {
            Entry row = target(id);
            if (row == null || !recent(row)) {
                return;
            }
            if (available()) {
                register();
                publish(row, 0);
            }
        } catch (RuntimeException unavailable) {
            Log.w("Ledger", "无法显示快捷分类，账目已保存");
        }
    }

    private void publish(Entry row, int offset) {
        List<String> choices = CategoryHistory.choices(row, app.entries(), app.rules());
        int start = offset >= choices.size() ? 0 : offset;
        String id = row.getId();
        String token = UUID.randomUUID().toString();
        Bundle extras = new Bundle();
        extras.putString(TOKEN, token);
        extras.putInt(OFFSET, start);
        String time = Ui.CLOCK.format(Ui.local(row.getTime()));
        String method = row.getChannel().isEmpty() ? "支出" : row.getChannel();
        boolean hidden = app.options().privateMode();
        extras.putBoolean(HIDDEN, hidden);
        String amount = hidden ? "" : "   " + Ui.yuan(row.getCents());
        Notification.Builder builder = new Notification.Builder(app, CHANNEL)
            .setSmallIcon(R.drawable.v_tags)
            .setContentTitle(method + amount)
            .setContentText(time + "  ·  已入账，选个分类")
            .setOnlyAlertOnce(true)
            .setLocalOnly(true)
            .setVisibility(Notification.VISIBILITY_SECRET)
            .setTimeoutAfter(Math.max(1L, row.getTime() + LIFETIME - System.currentTimeMillis()))
            .setExtras(extras);
        for (int i = 0; i < PAGE_SIZE; i++) {
            String label = choices.get((start + i) % choices.size());
            builder.addAction(action(id, token, i, label));
        }
        builder.addAction(action(id, token, PAGE_SIZE, "换一组"));
        manager().notify(id, NOTICE, builder.build());
    }

    private Notification.Action action(String id, String token, int index, String label) {
        Uri data = new Uri.Builder().scheme(CategoryAction.SCHEME).authority(CategoryAction.AUTHORITY)
            .appendPath(id).appendPath(token).appendPath(String.valueOf(index)).build();
        Intent intent = new Intent(app, CategoryAction.class).setData(data);
        PendingIntent pending = PendingIntent.getBroadcast(app, 0, intent, PendingIntent.FLAG_IMMUTABLE);
        Notification.Action.Builder builder = new Notification.Action.Builder(null, label, pending);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            builder.setAuthenticationRequired(true);
        }
        return builder.build();
    }

    /**
     * 从系统当前显示的通知读取选项，避免排序变化后把用户的点击解释成另一个分类。
     */
    Entry choose(String id, String token, int index) {
        if (index < 0 || index > PAGE_SIZE) {
            return null;
        }
        if (app.getSystemService(KeyguardManager.class).isDeviceLocked()) {
            return null;
        }
        Entry current = target(id);
        if (current == null) {
            return null;
        }
        for (StatusBarNotification notice : manager().getActiveNotifications()) {
            if (notice.getId() != NOTICE || !id.equals(notice.getTag())) {
                continue;
            }
            Notification card = notice.getNotification();
            if (!token.equals(card.extras.getString(TOKEN))) {
                return null;
            }
            if (card.actions == null || index >= card.actions.length) {
                return null;
            }
            if (index == PAGE_SIZE) {
                publish(current, card.extras.getInt(OFFSET) + PAGE_SIZE);
                return null;
            }
            String path = card.actions[index].title.toString();
            if (app.rules().choices("").contains(path)) {
                Entry copy = current.copy();
                Categories.assign(copy, path, PurchaseDetails.USER);
                return copy;
            }
        }
        return null;
    }
}
