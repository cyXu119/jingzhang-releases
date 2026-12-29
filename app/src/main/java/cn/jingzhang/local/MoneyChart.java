package cn.jingzhang.local;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Shader;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.List;
import java.util.Map;

/**
 * 绘制真实的累计净支出和消费构成。趋势图包含零点，退款可以使折线向下。
 *
 * @author Codex
 * @date 2026/12/29
 */
final class MoneyChart extends View {
    /**
     * 图例与圆环使用相同的颜色。
     */
    private static final int[] COLORS = {0xFF5969EF, 0xFFA899F6, 0xFF40BEA8, 0xFFFFB875, 0xFF8AB2FA, 0xFFF18F91};

    /**
     * 按时间排列的累计净支出，单位分。
     */
    private final long[] values;
    private final Paint brush = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path line = new Path();
    private final Path shade = new Path();
    private final float density;
    private Shader gradient;
    private float lastY;

    /**
     * 布局预览与空账本以零为基线。
     */
    public MoneyChart(Context context) {
        this(context, new long[]{0, 0});
    }

    MoneyChart(Context context, long[] values) {
        super(context);
        this.values = values;
        density = getResources().getDisplayMetrics().density;
        setContentDescription("累计净支出趋势，期末 " + Ui.yuan(values[values.length - 1]));
    }

    @Override
    protected void onSizeChanged(int width, int height, int oldWidth, int oldHeight) {
        if (width == 0 || height == 0) {
            return;
        }
        long min = 0;
        long max = 0;
        for (long value : values) {
            min = Math.min(min, value);
            max = Math.max(max, value);
        }
        float padding = 6 * density;
        float scale = (height - 2 * padding) / Math.max(1L, max - min);
        float step = (width - 2 * padding) / Math.max(1, values.length - 1);
        line.reset();
        for (int i = 0; i < values.length; i++) {
            float x = padding + step * i;
            float y = padding + (max - values[i]) * scale;
            if (i == 0) {
                line.moveTo(x, y);
            } else {
                line.cubicTo(x - step / 2, lastY, x - step / 2, y, x, y);
            }
            lastY = y;
        }
        shade.set(line);
        shade.lineTo(width - padding, height);
        shade.lineTo(padding, height);
        shade.close();
        gradient = new LinearGradient(0, 0, 0, height, 0x395564F8, 0x015564F8, Shader.TileMode.CLAMP);
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        brush.setStyle(Paint.Style.FILL);
        brush.setShader(gradient);
        canvas.drawPath(shade, brush);
        brush.setShader(null);
        brush.setColor(Ui.GREEN);
        brush.setStyle(Paint.Style.STROKE);
        brush.setStrokeWidth(2.3f * density);
        brush.setStrokeCap(Paint.Cap.ROUND);
        canvas.drawPath(line, brush);
        brush.setStyle(Paint.Style.FILL);
        canvas.drawCircle(getWidth() - 6 * density, lastY, 4 * density, brush);
    }

    /**
     * 没有上月记录时不把缺失数据当成零元消费。
     */
    static String comparison(LedgerStats current, LedgerStats previous) {
        if (!previous.hasActivity() || !current.hasActivity()) {
            return "同期记录不足，暂不比较";
        }
        long difference = current.net() - previous.net();
        if (difference == 0) {
            return "净支出与上月同期持平";
        }
        String change = difference > 0 ? "增加" : "减少";
        return "较上月同期" + change + " " + Money.format(Math.abs(difference)) + " 元";
    }

    /**
     * 图例全部保留，可下钻到具体类别。
     */
    static void distribution(Ui ui, LinearLayout box, List<Map.Entry<String, Long>> items, long total,
        boolean accounts, java.time.YearMonth month) {
        ui.gap(box, 12);
        LinearLayout area = ui.row();
        boolean compact = accounts || ui.host.getResources().getConfiguration().screenWidthDp < 365;
        if (!compact) {
            area.addView(ring(ui, items, total), ui.dp(112), ui.dp(112));
            ui.gap(area, 14);
        }
        LinearLayout legend = ui.column();
        ui.fill(area, legend);
        ui.add(box, area);
        for (int i = 0; i < items.size(); i++) {
            Map.Entry<String, Long> part = items.get(i);
            String name = part.getKey();
            LinearLayout line = ui.row();
            line.setMinimumHeight(ui.dp(accounts ? 43 : 40));
            View dot = new View(ui.host);
            dot.setBackground(ui.surface(COLORS[i % COLORS.length], 5));
            line.addView(dot, ui.dp(8), ui.dp(8));
            ui.gap(line, 6);
            ui.fill(line, ui.single(name, 13, Ui.INK, false));
            ui.gap(line, 3);
            String value = Money.format(part.getValue());
            TextView number = ui.single(value, 13, Ui.INK, true);
            line.addView(number);
            TextView ratio = ui.single(LedgerStats.percent(part.getValue(), total), 12, Ui.SUB, false);
            ratio.setGravity(Gravity.END);
            line.addView(ratio, ui.dp(54), Ui.WRAP);
            if (accounts) {
                ui.tap(line, 0, 10, () -> ui.host.account(name, month));
            } else {
                ui.tap(line, 0, 10, () -> ui.host.openCategory(name));
            }
            ui.add(legend, line);
        }
    }

    private static FrameLayout ring(Ui ui, List<Map.Entry<String, Long>> items, long total) {
        FrameLayout frame = new FrameLayout(ui.host);
        Paint ink = new Paint(Paint.ANTI_ALIAS_FLAG);
        ink.setStyle(Paint.Style.STROKE);
        ink.setStrokeWidth(ui.dp(13));
        RectF bounds = new RectF(ui.dp(8), ui.dp(8), ui.dp(104), ui.dp(104));
        View donut = new View(ui.host) {
            @Override
            protected void onDraw(Canvas canvas) {
                super.onDraw(canvas);
                float angle = -90f;
                for (int i = 0; i < items.size(); i++) {
                    float sweep = items.get(i).getValue() * 360f / total;
                    ink.setColor(COLORS[i % COLORS.length]);
                    canvas.drawArc(bounds, angle, sweep, false, ink);
                    angle += sweep;
                }
            }
        };
        frame.addView(donut, Ui.FILL, Ui.FILL);
        LinearLayout center = ui.column();
        center.setGravity(Gravity.CENTER);
        ui.center(center, items.get(0).getKey(), 12, Ui.SUB, false);
        ui.center(center, LedgerStats.percent(items.get(0).getValue(), total), 16, Ui.INK, true);
        frame.addView(center, new FrameLayout.LayoutParams(ui.dp(76), ui.dp(76), Gravity.CENTER));
        return frame;
    }
}
