package cn.jingzhang.local;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Shader;
import android.widget.FrameLayout;

/**
 * 账本月卡的本地矢量背景。
 */
final class Landscape extends FrameLayout {
    private static final int RIPPLE_COUNT = 5;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path path = new Path();

    Landscape(Context context) {
        super(context);
        setWillNotDraw(false);
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
    }

    @Override
    protected void onSizeChanged(int width, int height, int oldWidth, int oldHeight) {
        super.onSizeChanged(width, height, oldWidth, oldHeight);
        int start = 0xFF103E35;
        int end = 0xFF186352;
        paint.setShader(new LinearGradient(0, 0, width, height, start, end, Shader.TileMode.CLAMP));
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        canvas.drawRect(0, 0, getWidth(), getHeight(), paint);
        Shader background = paint.getShader();
        paint.setShader(null);
        float w = getWidth();
        float h = getHeight();
        float unit = Math.min(w / 360f, h / 185f);
        float horizon = h * 0.6f;
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(0xFFFFC989);
        canvas.drawCircle(w * 0.842f, horizon - unit * 40, unit * 16, paint);
        ridge(canvas, w, horizon, unit, 0xFF38826A, 0);
        ridge(canvas, w, horizon, unit, 0xFF256F5D, 1);
        ridge(canvas, w, horizon, unit, 0xFF175541, 2);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(0.75f * unit);
        paint.setColor(0x3AA3E4C5);
        for (int i = 0; i < RIPPLE_COUNT; i++) {
            float y = horizon + (4 + i * 3) * unit;
            canvas.drawLine(w * 0.79f + i * 3 * unit, y, w * 0.89f - i * 2 * unit, y, paint);
        }
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(Color.WHITE);
        paint.setShader(background);
    }

    private void ridge(Canvas canvas, float w, float y, float u, int color, int layer) {
        path.reset();
        path.moveTo(w * 0.55f, y);
        if (layer == 0) {
            path.cubicTo(w * 0.65f, y, w * 0.68f, y - 52 * u, w * 0.755f, y - 38 * u);
            path.cubicTo(w * 0.83f, y - 29 * u, w * 0.89f, y, w, y - 32 * u);
        } else if (layer == 1) {
            path.cubicTo(w * 0.66f, y, w * 0.76f, y - 6 * u, w * 0.855f, y - 30 * u);
            path.cubicTo(w * 0.96f, y - 56 * u, w * 0.99f, y - 40 * u, w, y - 38 * u);
        } else {
            path.cubicTo(w * 0.63f, y, w * 0.66f, y - 27 * u, w * 0.74f, y - 18 * u);
            path.cubicTo(w * 0.84f, y - 5 * u, w * 0.86f, y - 18 * u, w, y - 7 * u);
        }
        path.lineTo(w, y + 1);
        path.close();
        paint.setColor(color);
        canvas.drawPath(path, paint);
    }
}
