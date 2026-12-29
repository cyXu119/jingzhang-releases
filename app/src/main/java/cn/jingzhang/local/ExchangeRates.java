package cn.jingzhang.local;

import android.content.Context;
import android.content.SharedPreferences;
import android.net.ConnectivityManager;
import android.net.Network;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;

import org.json.JSONException;

import java.io.IOException;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.concurrent.Executor;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

/**
 * 汇率下载不占用账本队列。仅在需要折算或用户主动更新时请求，断网时保留原币并等网络恢复。
 */
final class ExchangeRates {
    private static final String BODY = "table";
    private static final String SAVED = "saved";
    private static final long FRESH_MS = TimeUnit.HOURS.toMillis(12);
    private static final long RETRY_MS = TimeUnit.MINUTES.toMillis(30);
    private static final String EMPTY = "有外币消费时自动更新，金额只在本机换算";
    private final LedgerApp app;
    private final Executor ledger;
    private final Executor download = Executors.newSingleThreadExecutor();
    private final SharedPreferences cache;
    private final ConnectivityManager network;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable retry = () -> request(false);
    private final ConnectivityManager.NetworkCallback connection = new ConnectivityManager.NetworkCallback() {
        @Override
        public void onAvailable(Network available) {
            request(false);
        }
    };

    private RateTable table;
    private long saved;
    private long nextTry;
    private boolean watching;
    private boolean busy;
    private volatile String status = EMPTY;

    ExchangeRates(LedgerApp app, Executor ledger) {
        this.app = app;
        this.ledger = ledger;
        cache = app.getSharedPreferences("reference_rates", Context.MODE_PRIVATE);
        network = app.getSystemService(ConnectivityManager.class);
    }

    void load() {
        String raw = cache.getString(BODY, "");
        if (raw.isEmpty()) {
            return;
        }
        try {
            table = RateTable.read(raw, today());
            saved = cache.getLong(SAVED, 0L);
            status = description();
        } catch (JSONException | RuntimeException invalid) {
            table = null;
            status = EMPTY;
        }
    }

    private static LocalDate today() {
        return LocalDate.now(ZoneOffset.UTC);
    }

    private String description() {
        return table == null ? EMPTY : "参考汇率日期 " + table.date() + " · 点击可更新";
    }

    String status() {
        return status;
    }

    void request(boolean manual) {
        ledger.execute(() -> update(manual));
    }

    private boolean allowed() {
        return app.options().enabled() && app.options().onlineRates();
    }

    private boolean fresh() {
        long age = System.currentTimeMillis() - saved;
        if (age < 0 || age >= FRESH_MS) {
            return false;
        }
        return table != null && table.usable(today());
    }

    void useCache(Entry entry) {
        if (entry.awaitingRate() && fresh()) {
            table.apply(entry);
        }
    }

    private void update(boolean manual) {
        if (!app.ready() || busy) {
            return;
        }
        boolean waiting = app.entries().stream().anyMatch(Entry::awaitingRate);
        if (waiting && fresh()) {
            app.convertWaiting(table);
            waiting = false;
        }
        boolean needed = manual || waiting;
        if (!allowed() || !needed) {
            stopWaiting();
            status = description();
            return;
        }
        if (!manual && SystemClock.elapsedRealtime() < nextTry) {
            return;
        }
        if (offline()) {
            if (waiting) {
                waitForNetwork();
            }
            show("未联网，已记录的外币消费将在联网后重试");
            return;
        }
        stopWaiting();
        busy = true;
        show("正在下载公开汇率表…");
        download.execute(() -> {
            try {
                String raw = RateFeed.download();
                RateTable fetched = RateTable.read(raw, today());
                ledger.execute(() -> complete(fetched, raw));
            } catch (IOException | JSONException | RuntimeException unavailable) {
                ledger.execute(this::failed);
            }
        });
    }

    private void complete(RateTable fetched, String raw) {
        busy = false;
        if (!allowed()) {
            show(description());
            return;
        }
        if (table != null && fetched.date().compareTo(table.date()) < 0) {
            failed();
            return;
        }
        nextTry = 0L;
        table = fetched;
        saved = System.currentTimeMillis();
        cache.edit().putString(BODY, raw).putLong(SAVED, saved).apply();
        app.convertWaiting(fetched);
        show(description());
    }

    private void failed() {
        busy = false;
        if (!allowed()) {
            show(description());
            return;
        }
        boolean waiting = app.entries().stream().anyMatch(Entry::awaitingRate);
        if (waiting) {
            if (offline()) {
                waitForNetwork();
            } else {
                nextTry = SystemClock.elapsedRealtime() + RETRY_MS;
                handler.postDelayed(retry, RETRY_MS);
            }
        }
        show(waiting ? "汇率暂不可用，已保留原币，将自动重试" : "更新未成功，点击可重试");
    }

    private void show(String message) {
        status = message;
        app.refresh();
    }

    private boolean offline() {
        try {
            return network.getActiveNetwork() == null;
        } catch (SecurityException unavailable) {
            return true;
        }
    }

    private void waitForNetwork() {
        if (watching) {
            return;
        }
        try {
            network.registerDefaultNetworkCallback(connection);
            watching = true;
        } catch (RuntimeException unavailable) {
            handler.removeCallbacks(retry);
            handler.postDelayed(retry, RETRY_MS);
        }
    }

    private void stopWaiting() {
        handler.removeCallbacks(retry);
        if (watching) {
            watching = false;
            try {
                network.unregisterNetworkCallback(connection);
            } catch (IllegalArgumentException | SecurityException alreadyGone) {
                // 回调已由系统取消。
            }
        }
    }
}
