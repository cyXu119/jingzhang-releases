package cn.jingzhang.local;

import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageInstaller;
import android.os.Handler;
import android.os.Looper;

import org.json.JSONException;

import java.io.IOException;
import java.net.ProtocolException;
import java.time.LocalDate;

/**
 * 管理静账的更新状态。联网和验包在独立线程运行，不占用写账队列。
 *
 * @author Codex
 * @date 2026/12/29
 */
final class AppUpdates {
    /**
     * 用户是否选择在打开应用时检查。
     */
    private static final String AUTO = "automatic";

    /**
     * 上次发起检查的本地日期。
     */
    private static final String DAY = "checked_day";

    /**
     * 只保存发现的版本号，下载前重新核对发布信息。
     */
    private static final String FOUND = "found";

    /**
     * 此时没有等待系统确认的安装会话。
     */
    private static final int NONE = -1;

    /**
     * 仅用应用上下文读包信息和访问私有缓存。
     */
    private final Context context;

    /**
     * 更新偏好与账本、汇率开关独立。
     */
    private final SharedPreferences preferences;

    /**
     * 本次进程对应的已安装版本。
     */
    private final String installed;

    /**
     * 串行处理界面与安装器回调。
     */
    private final Handler main = new Handler(Looper.getMainLooper());

    /**
     * 仅持有当前可见页面，离开前台时解除引用。
     */
    private UpdateDialog screen;

    /**
     * 本次检查到的可用版本。
     */
    private GitHubRelease release;

    /**
     * 当前版本查询是否正在进行。
     */
    private boolean checking;

    /**
     * 下载或安装的状态提示，不包含网络异常原文。
     */
    private String status = "";

    /**
     * 正在下载并验包的任务。
     */
    private Thread download;

    /**
     * 即便下载已经完成并在等待主线程处理，也尊重用户刚刚点下的取消。
     */
    private boolean cancelled;

    /**
     * 已提交、等待系统回执的会话编号。
     */
    private int session = NONE;

    /**
     * 从已安装包获取版本，避免展示文案与发版信息脱节。
     */
    AppUpdates(Context context) {
        this.context = context;
        preferences = context.getSharedPreferences("app_updates", Context.MODE_PRIVATE);
        installed = version(context);
    }

    /**
     * 包管理器异常时仅停用更新，保留正常记账入口。
     */
    private static String version(Context context) {
        try {
            String name = UpdateInstaller.installed(context).versionName;
            return name == null ? "" : name;
        } catch (RuntimeException unavailable) {
            return "";
        }
    }

    /**
     * 仅在用户开启后，每天首次回到前台查询一次，不自动下载。
     */
    void resume(UpdateDialog view) {
        screen = view;
        if (automatic() && preferences.getLong(DAY, -1) != today()) {
            check();
        }
    }

    /**
     * 防止后台任务唤起界面。
     */
    void pause(UpdateDialog view) {
        if (screen == view) {
            screen = null;
        }
    }

    /**
     * 与账本的日期口径保持一致。
     */
    private static long today() {
        return LocalDate.now(Ui.ZONE).toEpochDay();
    }

    String installed() {
        return installed;
    }

    boolean automatic() {
        return preferences.getBoolean(AUTO, false);
    }

    void automatic(boolean enabled) {
        preferences.edit().putBoolean(AUTO, enabled).apply();
    }

    /**
     * 已升级或安装版本更高时，旧标记自动失效。
     */
    boolean available() {
        return GitHubRelease.newer(preferences.getString(FOUND, ""), installed);
    }

    boolean busy() {
        return checking || download != null || session != NONE;
    }

    String status() {
        return status;
    }

    GitHubRelease release() {
        return release;
    }

    /**
     * 手动和自动检查共享同一次请求。
     */
    void check() {
        if (busy()) {
            return;
        }
        if (installed.isEmpty()) {
            status = "无法读取当前版本，请重新打开静账后再试。";
            refresh();
            return;
        }
        preferences.edit().putLong(DAY, today()).apply();
        checking = true;
        release = null;
        status = "正在检查正式版…";
        refresh();
        new Thread(this::lookup, "jingzhang-check").start();
    }

    /**
     * 联网失败时保留原来的新版提示，不误报为最新版本。
     */
    private void lookup() {
        try {
            GitHubRelease latest = UpdateDownload.latest();
            main.post(() -> checked(latest, ""));
        } catch (JSONException | ProtocolException invalid) {
            main.post(() -> checked(null, "发布信息不完整，暂时无法验证更新。请稍后重试。"));
        } catch (IOException | RuntimeException unavailable) {
            main.post(() -> checked(null, "暂时无法获取 GitHub 正式版，请检查网络或稍后重试。"));
        }
    }

    /**
     * 未升级时只给出应用内提示，不推送通知。
     */
    private void checked(GitHubRelease latest, String error) {
        checking = false;
        status = error;
        if (latest != null) {
            preferences.edit().putString(FOUND, latest.version()).apply();
            if (GitHubRelease.newer(latest.version(), installed)) {
                release = latest;
                status = "可更新到 " + latest.version();
            } else {
                status = "当前已是最新版本";
            }
        }
        refresh();
    }

    /**
     * 只响应用户在更新窗口中的下载操作。
     */
    void download() {
        if (busy() || release == null) {
            return;
        }
        if (!visible()) {
            return;
        }
        cancelled = false;
        GitHubRelease target = release;
        status = "正在下载并核对安装包…";
        download = new Thread(() -> prepare(target), "jingzhang-apk");
        refresh();
        download.start();
    }

    /**
     * 验证失败时拒绝安装，不向外展示临时下载地址。
     */
    private void prepare(GitHubRelease target) {
        try {
            int id = UpdateInstaller.prepare(context, target);
            main.post(() -> prepared(id, ""));
        } catch (ProtocolException invalid) {
            main.post(() -> prepared(NONE, "安装包校验失败，已停止更新。请重新检查版本。"));
        } catch (IOException | RuntimeException unavailable) {
            main.post(() -> prepared(NONE, "下载或准备安装失败，请检查网络、剩余空间和安装权限后重试。"));
        }
    }

    /**
     * 已离开更新窗口或取消时，丢弃尚未提交的会话。
     */
    private void prepared(int id, String error) {
        download = null;
        if (cancelled || !visible()) {
            discard(id, "已停止更新");
        } else if (id == NONE) {
            release = null;
            status = error;
        } else {
            session = id;
            status = "等待系统确认安装…";
            try {
                UpdateInstaller.submit(context, id);
            } catch (IOException | RuntimeException unavailable) {
                discard(id, "暂时无法打开系统安装器，请检查安装权限。");
            }
        }
        refresh();
    }

    /**
     * 关闭窗口时取消尚未交给系统的操作。
     */
    void cancel() {
        if (download != null) {
            cancelled = true;
            status = "正在取消下载…";
            download.interrupt();
        }
        if (session != NONE) {
            discard(session, "已取消本次安装");
        }
    }

    /**
     * 回收本次申请的安装会话，系统可能已在取消时回收。
     */
    private void discard(int id, String message) {
        session = NONE;
        status = message;
        if (id != NONE) {
            try {
                context.getPackageManager().getPackageInstaller().abandonSession(id);
            } catch (SecurityException | IllegalStateException expired) {
                status = "安装会话已结束，可重新检查更新";
            }
        }
    }

    /**
     * 只在同一会话的前台窗口中打开系统确认页。
     */
    void result(int id, int code, Intent confirmation) {
        if (id == NONE || session != id) {
            return;
        }
        if (code == PackageInstaller.STATUS_PENDING_USER_ACTION) {
            boolean allowed = confirmation != null && visible();
            if (!allowed || !screen.confirm(confirmation)) {
                discard(id, "未能打开系统安装界面，请回到静账重试。");
            }
        } else {
            session = NONE;
            status = resultMessage(code);
        }
        refresh();
    }

    /**
     * 区分自行取消、系统限制和空间不足。
     */
    private static String resultMessage(int code) {
        return switch (code) {
            case PackageInstaller.STATUS_SUCCESS -> "已安装新版，请重新打开静账";
            case PackageInstaller.STATUS_FAILURE_ABORTED -> "已取消安装";
            case PackageInstaller.STATUS_FAILURE_BLOCKED -> "系统未允许安装，请检查应用安装权限。";
            case PackageInstaller.STATUS_FAILURE_STORAGE -> "手机剩余空间不足，请清理后重试。";
            default -> "安装未完成，请保留当前应用，稍后重试。";
        };
    }

    /**
     * 下载和安装必须由前台的更新窗口发起。
     */
    private boolean visible() {
        return screen != null && screen.visible();
    }

    /**
     * 异步结果只回到当前页面。
     */
    private void refresh() {
        if (screen != null) {
            screen.refresh();
        }
    }
}
