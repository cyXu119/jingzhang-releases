package cn.jingzhang.local;

import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.net.Uri;
import android.provider.Settings;
import android.view.View;
import android.widget.CheckBox;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.Locale;

/**
 * 在守护页查看新版、选择自动检查和发起本次安装。
 *
 * @author Codex
 * @date 2026/12/29
 */
final class UpdateDialog extends Ui {
    /**
     * 更新任务在应用中保留，旋转屏幕不启动第二次下载。
     */
    private final AppUpdates updates;

    /**
     * 仅在窗口打开时刷新。
     */
    private AlertDialog dialog;

    /**
     * 显示检查、下载及安装结果。
     */
    private TextView status;

    /**
     * 展示版本说明和下载大小。
     */
    private TextView detail;

    /**
     * 表明检查或下载尚未完成。
     */
    private ProgressBar progress;

    /**
     * 只在用户主动选择安装后等待设置结果。
     */
    private boolean waitingForPermission;

    /**
     * 只有新版标记改变时才重绘导航，避免网络回调打断正在查看的账目。
     */
    private boolean badge;

    /**
     * 沿用静账现有的隐私和界面设置。
     */
    UpdateDialog(MainActivity host) {
        super(host);
        updates = host.ledger().updates();
    }

    /**
     * 返回前台时只继续刚才用户选择的那一次安装。
     */
    void resume() {
        badge = updates.available();
        updates.resume(this);
        if (waitingForPermission && visible()) {
            waitingForPermission = false;
            if (allowed()) {
                updates.download();
            } else {
                host.message("尚未允许安装，当前版本可以继续使用");
            }
        }
        if (visible()) {
            content();
        }
    }

    /**
     * 页面暂停后禁止自动拉起安装器。
     */
    void pause() {
        updates.pause(this);
    }

    /**
     * 释放旧窗口并清理尚未确认的任务。
     */
    void close() {
        if (dialog != null) {
            dialog.dismiss();
        }
    }

    /**
     * 只有用户直接点开入口才展示更新窗口。
     */
    void show() {
        if (visible()) {
            return;
        }
        ScrollView scroll = new ScrollView(host);
        LinearLayout list = column();
        pad(list, 22, 12);
        scroll.addView(list);
        String current = updates.installed().isEmpty() ? "未知" : updates.installed();
        add(list, small("当前版本  " + current + "    ·    正式版"));
        gap(list, 12);
        status = text("", 17, GREEN, true);
        add(list, status);
        progress = new ProgressBar(host, null, android.R.attr.progressBarStyleHorizontal);
        progress.setIndeterminate(true);
        add(list, progress);
        detail = text("", 14, INK, false);
        add(list, detail);
        gap(list, 14);
        rule(list);
        CheckBox automatic = new CheckBox(host);
        automatic.setText("每天首次打开时检查更新");
        automatic.setTextColor(INK);
        automatic.setChecked(updates.automatic());
        automatic.setOnCheckedChangeListener((view, enabled) -> updates.automatic(enabled));
        add(list, automatic);
        add(list, small("有新版时在「守护」显示提示，不会自动下载。仅访问 GitHub 的公开发布信息和安装包，不上传账单。"));
        dialog = showPrivate(new AlertDialog.Builder(host).setTitle("静账更新")
            .setView(scroll).setNegativeButton("关闭", null).setPositiveButton("检查更新", null));
        dialog.setOnDismissListener(closed -> {
            if (closed != dialog) {
                return;
            }
            waitingForPermission = false;
            updates.cancel();
            dialog = null;
        });
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(view -> next());
        updates.check();
        content();
    }

    /**
     * 更新守护标记及已打开的对话框。
     */
    void refresh() {
        if (host.isFinishing() || host.isDestroyed()) {
            return;
        }
        if (badge != updates.available()) {
            badge = updates.available();
            host.render();
        }
        if (visible()) {
            content();
        }
    }

    /**
     * 系统确认只允许从可见的更新窗口发起。
     */
    boolean visible() {
        return dialog != null && dialog.isShowing() && !host.isFinishing() && !host.isDestroyed();
    }

    /**
     * 自动检查、主动检查共用一个结果，避免下载时重复操作。
     */
    private void content() {
        status.setText(updates.status());
        progress.setVisibility(updates.busy() ? View.VISIBLE : View.GONE);
        GitHubRelease release = updates.release();
        TextView button = dialog.getButton(AlertDialog.BUTTON_POSITIVE);
        button.setEnabled(!updates.busy());
        if (release == null) {
            detail.setVisibility(View.GONE);
            button.setText("重新检查");
            return;
        }
        String size = String.format(Locale.CHINA, "%.2f MB", release.size() / 1_000_000.0);
        String description = "\n" + size + "  ·  覆盖安装，保留本机账本\n" + release.notes();
        boolean authorized = allowed();
        if (!authorized) {
            description += "\n\n请在系统设置中允许静账安装应用。返回后将下载并校验，由你确认安装。";
        }
        detail.setText(description);
        detail.setVisibility(View.VISIBLE);
        button.setText(authorized ? "下载并安装" : "去授权并更新");
    }

    /**
     * 不在检查更新时索取安装权限。
     */
    private void next() {
        if (updates.busy()) {
            return;
        }
        if (updates.release() == null) {
            updates.check();
        } else if (allowed()) {
            updates.download();
        } else {
            waitingForPermission = true;
            host.settings(new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                Uri.parse("package:" + host.getPackageName())));
        }
    }

    /**
     * 某些系统策略会直接拒绝查询安装权限。
     */
    private boolean allowed() {
        try {
            return host.getPackageManager().canRequestPackageInstalls();
        } catch (SecurityException restricted) {
            return false;
        }
    }

    /**
     * 仅打开系统安装器为当前会话提供的确认页。
     */
    boolean confirm(Intent intent) {
        try {
            host.startActivity(intent);
            return true;
        } catch (ActivityNotFoundException | SecurityException unavailable) {
            return false;
        }
    }
}
