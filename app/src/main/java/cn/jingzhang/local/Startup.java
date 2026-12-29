package cn.jingzhang.local;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.util.Log;

/**
 * 重启解锁后按用户原有选择恢复，不申请新的权限。
 */
public final class Startup extends BroadcastReceiver {
    @Override
    public void onReceive(Context context, Intent intent) {
        String action = intent.getAction();
        if (!Intent.ACTION_BOOT_COMPLETED.equals(action) && !Intent.ACTION_MY_PACKAGE_REPLACED.equals(action)) {
            return;
        }
        restore(context);
    }

    static boolean restore(Context context) {
        Options options = ((LedgerApp) context.getApplicationContext()).options();
        if (!options.listening()) {
            return false;
        }
        options.reconnect();
        if (!options.guard() || GuardService.active()) {
            return true;
        }
        try {
            context.startForegroundService(new Intent(context, GuardService.class));
            return true;
        } catch (IllegalStateException | SecurityException blocked) {
            Log.w("Ledger", "系统暂未允许启动常驻守护");
            return false;
        }
    }
}
