package cn.jingzhang.local;

import android.graphics.Canvas;
import android.graphics.Paint;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 净支出按时段、日期或自然周展示。退款落在零线下方，点选柱子可查看组成金额的记录。
 *
 * @author Codex
 * @date 2026/12/30
 */
final class MoneyChart extends Ui {
    /**
     * 每个时段四小时，覆盖一整天。
     */
    private static final int HOURS = 4;
    /**
     * 分类条形和图例沿用账本主题色。
     */
    private static final int[] COLORS = {0xFF5969EF, 0xFF9983DC, 0xFF40B199, 0xFFF3A55D, 0xFF739CE4, 0xFFE6848A};
    /**
     * 日期明细同时保留星期。
     */
    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("M月d日 EEE", Locale.CHINA);
    /**
     * 相邻区间左闭右开，零点的消费只属于新的一天。
     */
    private final List<LocalDateTime> edges = new ArrayList<>();
    /**
     * 每一列的交易列表，按原账本顺序排列。
     */
    private final List<List<Entry>> groups = new ArrayList<>();
    /**
     * 当前展示的净支出，单位为分。
     */
    private final long[] values;
    /**
     * 有明确日、周或月边界的统计期间。
     */
    private final LedgerPeriod period;
    /**
     * 月度按自然周分组，月初和月末只算当月天数。
     */
    private final boolean weekly;
    /**
     * 选中时段的起止和金额。
     */
    private final TextView caption;
    /**
     * 当前选中列下方的汇总金额。
     */
    private final TextView amount;
    /**
     * 默认显示绝对金额最大的时段。
     */
    private int selected;

    MoneyChart(MainActivity host, LedgerPeriod period, LedgerStats stats, boolean byWeek) {
        super(host);
        this.period = period;
        weekly = byWeek && period.unit() == LedgerPeriod.Unit.MONTH;
        caption = single("", 13, INK, true);
        amount = single("", 15, GREEN, true);
        intervals();
        values = new long[groups.size()];
        for (Entry item : stats.rows()) {
            if (item.getKind() != Entry.Kind.EXPENSE && item.getKind() != Entry.Kind.REFUND) {
                continue;
            }
            int index = bucket(local(item.getTime()));
            values[index] += item.expense();
            groups.get(index).add(item);
        }
        for (int i = 0; i < values.length; i++) {
            if (Math.abs(values[i]) >= Math.abs(values[selected]) && !groups.get(i).isEmpty()) {
                selected = i;
            }
        }
    }

    private void intervals() {
        LocalDateTime start = period.first().atStartOfDay();
        LocalDateTime end = period.last().plusDays(1).atStartOfDay();
        while (start.isBefore(end)) {
            edges.add(start);
            groups.add(new ArrayList<>());
            if (period.unit() == LedgerPeriod.Unit.DAY) {
                start = start.plusHours(HOURS);
            } else if (weekly) {
                start = LedgerPeriod.monday(start.toLocalDate()).plusWeeks(1).atStartOfDay();
            } else {
                start = start.plusDays(1);
            }
        }
        edges.add(end);
    }

    private int bucket(LocalDateTime date) {
        if (period.unit() == LedgerPeriod.Unit.DAY) {
            return date.getHour() / HOURS;
        }
        int days = (int) (date.toLocalDate().toEpochDay() - period.first().toEpochDay());
        return weekly ? (days + period.first().getDayOfWeek().getValue() - 1) / 7 : days;
    }

    /**
     * 月图按日期对齐刻度，周图和日图给每一列独立的标签。
     */
    private String tick(int index) {
        LocalDateTime date = edges.get(index);
        if (period.unit() == LedgerPeriod.Unit.DAY) {
            return String.format(Locale.CHINA, "%02d时", date.getHour());
        }
        if (period.unit() == LedgerPeriod.Unit.WEEK) {
            return "周" + "一二三四五六日".charAt(index);
        }
        if (weekly) {
            int last = edges.get(index + 1).minusDays(1).getDayOfMonth();
            int first = date.getDayOfMonth();
            return first == last ? first + "日" : first + "–" + last;
        }
        int number = date.getDayOfMonth();
        boolean last = index == values.length - 1;
        boolean visible = number == 1 || last || number % 5 == 0 && number < values.length - 2;
        return visible ? Integer.toString(number) : "";
    }

    private String label(int index) {
        LocalDateTime start = edges.get(index);
        LocalDateTime end = edges.get(index + 1);
        if (period.unit() == LedgerPeriod.Unit.DAY) {
            return CLOCK.format(start) + " – " + (end.getHour() == 0 ? "24:00" : CLOCK.format(end));
        }
        if (weekly) {
            return start.getMonthValue() + "月" + tick(index) + (tick(index).endsWith("日") ? "" : "日");
        }
        return DAY.format(start);
    }

    void show(LinearLayout parent) {
        ChartView chart = new ChartView();
        parent.addView(chart, FILL, dp(128));
        LinearLayout info = row();
        pad(info, 12, 10);
        info.setMinimumHeight(dp(46));
        fill(info, caption);
        gap(info, 4);
        fit(amount, 10, 15);
        amount.setMaxWidth(dp(host.getResources().getConfiguration().screenWidthDp * 0.36f));
        info.addView(amount);
        gap(info, 4);
        info.addView(glyph(R.drawable.v_next, GREEN, 15));
        gap(parent, 6);
        add(parent, tap(info, PAPER, 14, this::details));
        chart.select(selected);
    }

    private void details() {
        List<Entry> rows = groups.get(selected);
        LinearLayout body = column();
        pair(body, "净支出", shown(values[selected]));
        Sheet sheet = new Sheet.Builder(host).setTitle(label(selected)).setView(body).create();
        if (rows.isEmpty()) {
            add(body, small("这段时间没有支出或退款"));
        }
        for (Entry entry : rows) {
            rule(body);
            View item = transaction(entry, weekly);
            item.setOnClickListener(view -> {
                sheet.dismiss();
                host.detail(entry);
            });
            add(body, item);
        }
        sheet.show();
    }

    /**
     * 图形与触摸共用相同横向等分。竖向手势交给页面滚动，拖动时同步读数。
     */
    private final class ChartView extends View {
        /**
         * 使用抗锯齿绘制圆角柱和横轴。
         */
        private final Paint ink = new Paint(Paint.ANTI_ALIAS_FLAG);
        /**
         * 手势阈值沿用系统设置。
         */
        private final int slop;
        /**
         * 正、负极值共用同一缩放比例。
         */
        private long high;
        /**
         * 净退款的下界。
         */
        private long low;
        /**
         * 横向手势起点。
         */
        private float origin;
        /**
         * 纵向手势起点。
         */
        private float top;
        /**
         * 用户确定沿横轴滑动后才接管手势。
         */
        private boolean tracking;
        /**
         * 区间标签在大小变化前已确定。
         */
        private final String[] ticks = new String[values.length];

        ChartView() {
            super(host);
            setClickable(true);
            setFocusable(true);
            slop = ViewConfiguration.get(host).getScaledTouchSlop();
            for (int i = 0; i < values.length; i++) {
                high = Math.max(high, values[i]);
                low = Math.min(low, values[i]);
                ticks[i] = tick(i);
            }
        }

        @Override
        protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            float width = (float) getWidth() / values.length;
            float half = Math.min(dp(12), width * 0.32f);
            float height = getHeight() - dp(34);
            float scale = height / Math.max(1L, high - low);
            float zero = dp(7) + high * scale;
            ink.setTextAlign(Paint.Align.CENTER);
            ink.setTextSize(dp(11));
            ink.setStrokeWidth(dp(1));
            ink.setColor(LINE);
            canvas.drawLine(0, zero, getWidth(), zero, ink);
            for (int i = 0; i < values.length; i++) {
                float x = width * (i + 0.5f);
                float tip = zero - values[i] * scale;
                int color = values[i] < 0 ? SUCCESS : GREEN;
                ink.setColor(color);
                ink.setAlpha(i == selected ? 255 : 108);
                if (values[i] != 0) {
                    float radius = Math.min(half, Math.abs(tip - zero) / 2);
                    canvas.drawRoundRect(x - half, Math.min(zero, tip), x + half, Math.max(zero, tip),
                        radius, radius, ink);
                } else if (i == selected) {
                    canvas.drawCircle(x, zero, dp(3), ink);
                }
                ink.setColor(i == selected ? color : SUB);
                float padding = ink.measureText(ticks[i]) / 2;
                float pos = Math.max(padding, Math.min(x, getWidth() - padding));
                canvas.drawText(ticks[i], pos, getHeight() - dp(5), ink);
            }
        }

        private void select(int index) {
            selected = index;
            caption.setText(label(index));
            amount.setText(shown(values[index]));
            amount.setTextColor(values[index] < 0 ? SUCCESS : GREEN);
            setContentDescription(label(index) + " 净支出 " + shown(values[index]) + "，查看明细");
            invalidate();
        }

        @Override
        public boolean onTouchEvent(MotionEvent event) {
            int index = Math.max(0, Math.min((int) (event.getX() * values.length / getWidth()), values.length - 1));
            int action = event.getActionMasked();
            if (action == MotionEvent.ACTION_DOWN) {
                tracking = false;
                origin = event.getX();
                top = event.getY();
            } else if (action == MotionEvent.ACTION_MOVE) {
                float dx = Math.abs(event.getX() - origin);
                boolean horizontal = dx > Math.max(slop, Math.abs(event.getY() - top));
                if (tracking || horizontal) {
                    getParent().requestDisallowInterceptTouchEvent(true);
                    tracking = true;
                    select(index);
                }
            } else if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
                if (tracking) {
                    getParent().requestDisallowInterceptTouchEvent(false);
                }
                boolean tap = Math.abs(event.getY() - top) <= slop && Math.abs(event.getX() - origin) <= slop;
                boolean selectOnRelease = tracking || tap;
                if (action == MotionEvent.ACTION_UP && selectOnRelease) {
                    select(index);
                    if (!tracking) {
                        performClick();
                    }
                }
                tracking = false;
            }
            return true;
        }

        @Override
        public boolean performClick() {
            super.performClick();
            details();
            return true;
        }
    }

    /**
     * 分类与账户使用同一金额列。用等宽底线比较份额，避免小屏圆环挤压商户名。
     */
    static void distribution(Ui ui, LinearLayout box, List<Map.Entry<String, Long>> items, long total,
        boolean accounts, LedgerPeriod period) {
        for (int i = 0; i < items.size(); i++) {
            Map.Entry<String, Long> part = items.get(i);
            String name = part.getKey();
            LinearLayout group = ui.column();
            ui.pad(group, 0, 10);
            LinearLayout line = ui.row();
            TextView title = ui.single(name, 14, INK, true);
            ui.fill(line, title);
            ui.gap(line, 4);
            TextView number = ui.single(Money.format(part.getValue()), 14, INK, true);
            ui.fit(number, 10, 14);
            number.setMaxWidth(ui.dp(ui.host.getResources().getConfiguration().screenWidthDp * 0.35f));
            line.addView(number);
            TextView ratio = ui.single(LedgerStats.percent(part.getValue(), total), 12, SUB, false);
            ratio.setGravity(Gravity.END);
            ui.fit(ratio, 10, 12);
            line.addView(ratio, ui.dp(56), WRAP);
            ui.add(group, line);
            ui.gap(group, 7);
            LinearLayout bar = ui.row();
            bar.setBackground(ui.surface(PAPER, 4));
            bar.setWeightSum(1f);
            View mark = new View(ui.host);
            mark.setBackground(ui.surface(COLORS[i % COLORS.length], 4));
            bar.addView(mark, new LinearLayout.LayoutParams(0, ui.dp(5), (float) part.getValue() / total));
            ui.add(group, bar);
            Runnable open = accounts ? () -> ui.host.account(name, period) : () -> ui.host.openCategory(name);
            ui.add(box, ui.tap(group, android.graphics.Color.TRANSPARENT, 10, open));
        }
    }
}
