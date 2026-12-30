package cn.jingzhang.local;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;

import java.util.List;

/**
 * 仅接收静账自己的不可变通知操作，不启动界面。
 *
 * @author Codex
 * @date 2026/12/30
 */
public final class CategoryAction extends BroadcastReceiver {
    static final String SCHEME = "jingzhang";
    static final String AUTHORITY = "category";
    private static final int SEGMENTS = 3;

    @Override
    public void onReceive(Context context, Intent intent) {
        Uri uri = intent.getData();
        if (uri == null || !SCHEME.equals(uri.getScheme())) {
            return;
        }
        if (!AUTHORITY.equals(uri.getAuthority())) {
            return;
        }
        List<String> parts = uri.getPathSegments();
        if (parts.size() != SEGMENTS) {
            return;
        }
        int index;
        try {
            index = Integer.parseInt(parts.get(2));
        } catch (NumberFormatException invalid) {
            return;
        }
        LedgerApp app = (LedgerApp) context.getApplicationContext();
        PendingResult pending = goAsync();
        app.chooseCategory(parts.get(0), parts.get(1), index, pending::finish);
    }
}
