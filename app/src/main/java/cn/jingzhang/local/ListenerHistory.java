package cn.jingzhang.local;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.StringJoiner;

/**
 * 仅记录自动记账开启期间可观察到的通知监听断线。时间为毫秒，不推测进程被杀的时刻。
 *
 * @author Codex
 * @date 2026/12/29
 */
final class ListenerHistory {
    private static final long MIN_GAP = 2L * 60_000;
    private static final int LIMIT = 128;
    private static final int PAIR = 2;
    /**
     * 最早实际观察到连接的时刻。
     */
    private long first;
    /**
     * 正在进行的断线，零表示没有未结束的断线。
     */
    private long open;
    /**
     * 已结束的区间，左闭右开。
     */
    private final List<long[]> closed = new ArrayList<>();

    /**
     * 连接、重连或手动暂停时结束已观察到的中断。
     */
    void connected(long now) {
        finish(now);
        if (first == 0 || first > now) {
            first = now;
        }
    }

    void disconnected(long now) {
        boolean monitoring = first > 0 && now >= first;
        if (open == 0 && monitoring) {
            open = now;
        }
    }

    void finish(long now) {
        if (open == 0) {
            return;
        }
        if (now - open >= MIN_GAP) {
            if (closed.size() >= LIMIT) {
                first = closed.remove(0)[1];
            }
            closed.add(new long[]{open, now});
        }
        open = 0;
    }

    /**
     * 只把与查询范围相交的时长计入该期，跨月中断分别裁剪。
     */
    Report report(LocalDate start, LocalDate end, long now) {
        long from = start == null ? 0 : start.atStartOfDay(Ui.ZONE).toInstant().toEpochMilli();
        long until = end == null ? now : end.plusDays(1).atStartOfDay(Ui.ZONE).toInstant().toEpochMilli();
        long cutoff = Math.min(until, now);
        boolean observed = first > 0 && first < cutoff;
        Report result = new Report(observed && from < cutoff);
        if (!result.observed()) {
            return result;
        }
        for (long[] range : closed) {
            result.include(range[0], range[1], from, cutoff);
        }
        if (open > 0) {
            result.include(open, now, from, cutoff);
        }
        return result;
    }

    /**
     * 持久化内容仅含时间戳，不含渠道、通知或账目信息。
     */
    String encode() {
        StringJoiner data = new StringJoiner(",");
        data.add(Long.toString(first)).add(Long.toString(open));
        for (long[] range : closed) {
            data.add(Long.toString(range[0])).add(Long.toString(range[1]));
        }
        return data.toString();
    }

    static ListenerHistory restore(String value) {
        ListenerHistory result = new ListenerHistory();
        if (value == null || value.isEmpty()) {
            return result;
        }
        String[] parts = value.split(",");
        boolean malformed = parts.length % PAIR != 0 || parts.length > PAIR * (LIMIT + 1);
        if (malformed || parts.length < PAIR) {
            return result;
        }
        try {
            result.first = Long.parseLong(parts[0]);
            result.open = Long.parseLong(parts[1]);
            long previous = result.first;
            for (int index = PAIR; index < parts.length; index += PAIR) {
                long start = Long.parseLong(parts[index]);
                long end = Long.parseLong(parts[index + 1]);
                if (start < previous || end <= start) {
                    return new ListenerHistory();
                }
                result.closed.add(new long[]{start, end});
                previous = end;
            }
            if (result.open != 0 && result.open < previous) {
                return new ListenerHistory();
            }
            return result;
        } catch (NumberFormatException invalid) {
            return new ListenerHistory();
        }
    }

    /**
     * 界面与分析导出共用的区间统计，最近断线时刻仅用于本机提示。
     *
     * @author Codex
     * @date 2026/12/29
     */
    static final class Report {
        /**
         * 此前是否开始过监测。
         */
        private final boolean observed;
        /**
         * 持续至少两分钟的中断次数。
         */
        private int count;
        /**
         * 所选期间的累计中断毫秒数。
         */
        private long duration;
        /**
         * 最近中断在所选区间内的开始时间。
         */
        private long latest;

        private Report(boolean observed) {
            this.observed = observed;
        }

        private void include(long start, long end, long from, long cutoff) {
            long left = Math.max(start, from);
            long right = Math.min(end, cutoff);
            if (end - start < MIN_GAP || left >= right) {
                return;
            }
            count++;
            duration += right - left;
            latest = Math.max(latest, left);
        }

        boolean observed() {
            return observed;
        }

        int count() {
            return count;
        }

        long duration() {
            return duration;
        }

        long latest() {
            return latest;
        }
    }
}
