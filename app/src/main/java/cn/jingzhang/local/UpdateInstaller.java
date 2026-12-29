package cn.jingzhang.local;

import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.content.pm.PackageInstaller;
import android.content.pm.PackageManager;
import android.content.pm.Signature;
import android.os.Build;

import java.io.File;
import java.io.IOException;
import java.io.OutputStream;
import java.net.ProtocolException;
import java.nio.file.Files;

/**
 * 只把同一应用、同一签名的更高版本交给系统安装器，最终由用户确认。
 *
 * @author Codex
 * @date 2026/12/29
 */
public final class UpdateInstaller extends BroadcastReceiver {
    /**
     * 系统填写安装结果时，保留静账发起请求时的会话编号。
     */
    private static final String REQUEST = "update_session";

    /**
     * 读取已安装的静账身份，不接受其他应用传入的包名或证书。
     */
    static PackageInfo installed(Context context) {
        try {
            return context.getPackageManager().getPackageInfo(context.getPackageName(),
                PackageManager.GET_SIGNING_CERTIFICATES);
        } catch (PackageManager.NameNotFoundException unavailable) {
            throw new IllegalStateException("无法核对当前版本", unavailable);
        }
    }

    /**
     * 用本机签名作信任依据。版本名必须对应发布标签，版本代码也必须严格递增。
     */
    static boolean accepts(PackageInfo current, PackageInfo next, String version) {
        if (current == null || next == null) {
            return false;
        }
        boolean sameApp = current.packageName != null && current.packageName.equals(next.packageName);
        if (!sameApp || next.getLongVersionCode() <= current.getLongVersionCode()) {
            return false;
        }
        if (!GitHubRelease.newer(version, current.versionName) || !version.equals(next.versionName)) {
            return false;
        }
        if (next.applicationInfo == null || (next.applicationInfo.flags & ApplicationInfo.FLAG_DEBUGGABLE) != 0) {
            return false;
        }
        Signature trusted = signer(current);
        return trusted != null && trusted.equals(signer(next));
    }

    /**
     * 静账使用单一签名，证书缺失或签名数量变化时停止升级。
     */
    private static Signature signer(PackageInfo info) {
        if (info.signingInfo == null) {
            return null;
        }
        Signature[] signers = info.signingInfo.getApkContentsSigners();
        return signers != null && signers.length == 1 ? signers[0] : null;
    }

    /**
     * 在独立线程下载并验证文件，只向系统提供通过验证的字节。
     *
     * @throws IOException 下载、校验或写入失败
     */
    static int prepare(Context context, GitHubRelease release) throws IOException {
        File directory = context.getCacheDir();
        if (directory == null) {
            throw new IOException("无法使用应用缓存");
        }
        File apk = new File(directory, "jingzhang-update.apk");
        try {
            UpdateDownload.fetch(release, apk);
            PackageManager manager = context.getPackageManager();
            PackageInfo next = manager.getPackageArchiveInfo(apk.getPath(), PackageManager.GET_SIGNING_CERTIFICATES);
            if (!accepts(installed(context), next, release.version())) {
                throw new ProtocolException("安装包与当前静账不匹配");
            }
            return stage(manager.getPackageInstaller(), context.getPackageName(), apk);
        } catch (IOException | RuntimeException error) {
            Files.deleteIfExists(apk.toPath());
            throw error;
        }
    }

    /**
     * 先完整写入会话，回到前台确认用户仍在等待后再提交。
     *
     * @throws IOException 无法创建或完整写入安装会话
     */
    private static int stage(PackageInstaller installer, String name, File apk) throws IOException {
        PackageInstaller.SessionParams params = new PackageInstaller.SessionParams(
            PackageInstaller.SessionParams.MODE_FULL_INSTALL);
        params.setAppPackageName(name);
        params.setSize(apk.length());
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            params.setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_REQUIRED);
        }
        int id = installer.createSession(params);
        try (PackageInstaller.Session session = installer.openSession(id);
            OutputStream stream = session.openWrite("base.apk", 0, apk.length())) {
            Files.copy(apk.toPath(), stream);
            session.fsync(stream);
            Files.deleteIfExists(apk.toPath());
            return id;
        } catch (IOException | RuntimeException error) {
            installer.abandonSession(id);
            throw error;
        }
    }

    /**
     * 安装器需要填入结果和系统确认界面。回调显式指向本应用未导出的接收器。
     *
     * @throws IOException 会话不可用
     */
    static void submit(Context context, int id) throws IOException {
        Intent result = new Intent(context, UpdateInstaller.class).putExtra(REQUEST, id);
        int flags = PendingIntent.FLAG_UPDATE_CURRENT;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            flags |= PendingIntent.FLAG_MUTABLE;
        }
        PendingIntent callback = PendingIntent.getBroadcast(context, id, result, flags);
        PackageInstaller installer = context.getPackageManager().getPackageInstaller();
        try (PackageInstaller.Session session = installer.openSession(id)) {
            session.commit(callback.getIntentSender());
        }
    }

    /**
     * 将系统回执交给当前更新流程，接收器本身不启动界面。
     *
     * @param context 应用上下文
     * @param intent 安装器返回的会话状态
     */
    @Override
    public void onReceive(Context context, Intent intent) {
        int id = intent.getIntExtra(REQUEST, -1);
        int status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE);
        Intent confirmation = null;
        if (status == PackageInstaller.STATUS_PENDING_USER_ACTION) {
            confirmation = intent.getParcelableExtra(Intent.EXTRA_INTENT);
        }
        LedgerApp app = (LedgerApp) context.getApplicationContext();
        app.updates().result(id, status, confirmation);
    }
}
