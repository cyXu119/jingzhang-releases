package cn.jingzhang.local;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Intent;
import android.os.Handler;
import android.os.SystemClock;
import android.service.notification.StatusBarNotification;
import android.util.Log;

import java.util.Collections;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Executor;

/**
 * 只为已经写入账本、需要用户判断的记录发送提醒。所有队列变更和通知发送都在账本线程执行。
 *
 * @author Codex
 * @date 2026/12/28
 */
final class ReviewAlerts {
    static final String CHANNEL = "ledger_review";
    static final String OPEN = "cn.jingzhang.local.OPEN_REVIEW";
    static final String FOCUS = "review_focus";
    private static final int REVIEW_ID = 43;
    private static final int TEST_ID = 44;
    private static final long PAIR_WAIT_MS = 5_000L;
    private static final long TEST_DURATION_MS = 30_000L;

    /**
     * 已提交的只读快照和本机开关。
     */
    private final LedgerApp app;

    /**
     * 与写入账本共用队列，避免刚合并的凭证又被提醒。
     */
    private final Executor worker;

    /**
     * 仅用于短暂等待同一笔消费的其他凭证。
     */
    private final Handler timer;

    /**
     * 一次只唤起最早到期的检查。
     */
    private final Runnable wake;

    /**
     * 仅在内存中保留编号和最早可提醒的开机毫秒数。
     */
    private final Map<String, Long> waiting = new LinkedHashMap<>();

    /**
     * 当前提醒指向的记录。点击或划掉通知不会改变账本状态。
     */
    private String focus = "";

    /**
     * 通知上次显示的待核对总数。
     */
    private int shown;

    ReviewAlerts(LedgerApp app, Executor worker, Handler timer) {
        this.app = app;
        this.worker = worker;
        this.timer = timer;
        wake = () -> worker.execute(() -> committed(app.entries(), Collections.emptyList()));
    }

    /**
     * 重放、编辑已有核对项、撤销整理恢复旧凭证时都不重复提醒。
     */
    static boolean newReview(Entry previous, Entry row) {
        if (!row.needsReview()) {
            return false;
        }
        return previous == null || !previous.getIgnored() && !previous.needsReview();
    }

    private NotificationManager manager() {
        return app.getSystemService(NotificationManager.class);
    }

    /**
     * 使用独立的高重要性渠道，默认静音，系统通知设置中的用户选择优先。
     */
    private void register() {
        NotificationChannel channel = new NotificationChannel(CHANNEL, "待核对提醒",
            NotificationManager.IMPORTANCE_HIGH);
        channel.setDescription("新账目需要判断时提醒，点按查看，不显示金额或商户");
        channel.setSound(null, null);
        channel.enableVibration(false);
        manager().createNotificationChannel(channel);
    }

    /**
     * 仅核对进程退出前仍在通知栏的提醒。升级或重新加载时不会为存量记录发新通知。
     */
    void loaded(List<Entry> rows) {
        try {
            register();
            if (!app.options().reviewAlerts()) {
                clear();
                return;
            }
            int count = activeCount();
            if (count > 0) {
                shown = count;
                focus = "";
            }
            committed(rows, Collections.emptyList());
        } catch (RuntimeException unavailable) {
            Log.w("Ledger", "暂时无法检查核对通知，仍可在账本内处理");
        }
    }

    /**
     * 同时检查应用通知权限和此频道的设置。系统未允许时不影响通知监听和记账。
     */
    boolean available() {
        try {
            NotificationChannel channel = manager().getNotificationChannel(CHANNEL);
            boolean enabled = channel != null && channel.getImportance() != NotificationManager.IMPORTANCE_NONE;
            return enabled && manager().areNotificationsEnabled();
        } catch (RuntimeException unavailable) {
            return false;
        }
    }

    /**
     * 总权限关闭或频道尚未创建时，先显示应用的通知设置。
     */
    boolean hasChannelSettings() {
        try {
            return manager().areNotificationsEnabled() && manager().getNotificationChannel(CHANNEL) != null;
        } catch (RuntimeException unavailable) {
            return false;
        }
    }

    /**
     * 只检查静账自身发出的这张卡片，用户划掉后不因无关记录更新而重新弹出。
     */
    private int activeCount() {
        for (StatusBarNotification status : manager().getActiveNotifications()) {
            if (status.getId() == REVIEW_ID) {
                return status.getNotification().number;
            }
        }
        return 0;
    }

    /**
     * 持久化已结束，通知权限或系统服务异常不能把成功入账误报为保存失败。
     */
    void committed(List<Entry> rows, List<Entry> added) {
        boolean idle = waiting.isEmpty() && shown == 0;
        if (added.isEmpty() && idle) {
            return;
        }
        try {
            if (!app.options().reviewAlerts() || !available()) {
                clear();
                return;
            }
            long now = SystemClock.uptimeMillis();
            for (Entry row : added) {
                long delay = Book.POSSIBLE_DUPLICATE.equals(row.getReview()) ? PAIR_WAIT_MS : 0L;
                waiting.putIfAbsent(row.getId(), now + delay);
            }
            update(rows, now);
        } catch (RuntimeException unavailable) {
            Log.w("Ledger", "无法显示核对通知，账目仍在本机");
        }
    }

    /**
     * 金额待补、汇率待更新、已处理的记录不会进入提醒。新增记录各自计时，后来的不会推迟前面的提醒。
     */
    private void update(List<Entry> rows, long now) {
        timer.removeCallbacks(wake);
        Set<String> pending = new HashSet<>();
        for (Entry row : rows) {
            if (row.needsReview()) {
                pending.add(row.getId());
            }
        }
        waiting.keySet().retainAll(pending);
        String latest = takeDue(now);
        pending.removeAll(waiting.keySet());
        boolean resolved = !focus.isEmpty() && !pending.contains(focus);
        boolean changed = resolved || shown != pending.size();
        if (pending.isEmpty() && shown > 0) {
            dismiss();
        } else if (!latest.isEmpty()) {
            publish(latest, pending.size(), true);
        } else if (shown > 0 && changed) {
            updateExisting(rows, pending);
        }
    }

    /**
     * 同一批导入或同一时刻的多条提醒只发一张，保留最后到达的那一笔作为入口。
     */
    private String takeDue(long now) {
        long next = Long.MAX_VALUE;
        String latest = "";
        Iterator<Map.Entry<String, Long>> iterator = waiting.entrySet().iterator();
        while (iterator.hasNext()) {
            Map.Entry<String, Long> item = iterator.next();
            if (item.getValue() <= now) {
                latest = item.getKey();
                iterator.remove();
            } else {
                next = Math.min(next, item.getValue());
            }
        }
        if (next != Long.MAX_VALUE) {
            timer.postAtTime(wake, next);
        }
        return latest;
    }

    /**
     * 已处理的记录从提醒移除。还有其他待核对项时静默更新，全部完成时撤回。
     */
    private void updateExisting(List<Entry> rows, Set<String> pending) {
        if (activeCount() == 0) {
            shown = 0;
            focus = "";
            return;
        }
        if (!pending.contains(focus)) {
            for (Entry row : rows) {
                if (pending.contains(row.getId())) {
                    focus = row.getId();
                    break;
                }
            }
        }
        publish(focus, pending.size(), false);
    }

    private void publish(String id, int count, boolean fresh) {
        String title = "静账 · " + count + " 笔待核对";
        Notification notification = builder(id, REVIEW_ID)
            .setContentTitle(title)
            .setContentText("点此查看待核对账目，确认前不计入收支")
            .setNumber(count)
            .setOnlyAlertOnce(!fresh)
            .build();
        manager().notify(REVIEW_ID, notification);
        focus = id;
        shown = count;
    }

    /**
     * 通知正文不包含商户、账户、金额或原消息。点按只打开核对列表，不执行任何记账操作。
     */
    private Notification.Builder builder(String id, int request) {
        Intent intent = new Intent(app, MainActivity.class).setAction(OPEN)
            .putExtra(FOCUS, id)
            .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        PendingIntent open = PendingIntent.getActivity(app, request, intent,
            PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        return new Notification.Builder(app, CHANNEL)
            .setSmallIcon(R.drawable.v_bell)
            .setContentIntent(open)
            .setCategory(Notification.CATEGORY_REMINDER)
            .setVisibility(Notification.VISIBILITY_SECRET)
            .setLocalOnly(true)
            .setAutoCancel(true);
    }

    /**
     * 用单独的通知编号验证手机设置，不覆盖真实提醒，不向账本写测试数据。
     */
    boolean test() {
        try {
            register();
            if (!available() || !app.options().reviewAlerts()) {
                return false;
            }
            Notification sample = builder("", TEST_ID)
                .setContentTitle("静账 · 测试提醒")
                .setContentText("点此打开账目核对页。本次测试不会写入账本")
                .setTimeoutAfter(TEST_DURATION_MS)
                .build();
            manager().notify(TEST_ID, sample);
            return true;
        } catch (RuntimeException unavailable) {
            return false;
        }
    }

    /**
     * 关闭提醒后撤回通知和延时检查，不修改常驻守护或账目。
     */
    void enabled(boolean enabled) {
        app.options().reviewAlerts(enabled);
        if (!enabled) {
            worker.execute(() -> {
                try {
                    clear();
                } catch (RuntimeException unavailable) {
                    Log.w("Ledger", "暂时无法撤回核对通知");
                }
            });
        }
    }

    private void clear() {
        timer.removeCallbacks(wake);
        waiting.clear();
        manager().cancel(TEST_ID);
        dismiss();
    }

    private void dismiss() {
        manager().cancel(REVIEW_ID);
        shown = 0;
        focus = "";
    }
}
