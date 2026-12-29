package cn.jingzhang.local;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.RadialGradient;
import android.graphics.Rect;
import android.graphics.Shader;
import android.graphics.drawable.Drawable;
import android.view.View;
import android.view.animation.LinearInterpolator;

/**
 * 柔光背景和可独立转动的三层星环。矢量图层由设计稿导出，中心星形保持正向。
 *
 * @author Codex
 * @date 2026/12/29
 */
final class SoftLight extends Drawable {
    /**
     * 背景只在尺寸变化时重建渐变。
     */
    private final Paint[] light = {new Paint(), new Paint(), new Paint()};

    @Override
    protected void onBoundsChange(Rect bounds) {
        float w = bounds.width();
        float h = Math.min(bounds.height(), 2.25f * w);
        if (w <= 0 || h <= 0) {
            return;
        }
        light[0].setShader(glow(0, 0, 0.95f * w, 0xFFC5F5FC));
        light[1].setShader(glow(w, 0, 0.85f * w, 0xFFFFEFD6));
        light[2].setShader(glow(w * 0.57f, h * 0.44f, w * 0.91f, 0xC3DDDFFF));
    }

    private Shader glow(float x, float y, float radius, int tone) {
        return new RadialGradient(x, y, radius, tone, tone & 0x00FFFFFF, Shader.TileMode.CLAMP);
    }

    @Override
    public void draw(Canvas canvas) {
        canvas.drawColor(Ui.PAPER);
        for (Paint paint : light) {
            canvas.drawRect(getBounds(), paint);
        }
    }

    @Override
    public void setAlpha(int alpha) {
        for (Paint paint : light) {
            paint.setAlpha(alpha);
        }
        invalidateSelf();
    }

    @Override
    public void setColorFilter(ColorFilter filter) {
        for (Paint paint : light) {
            paint.setColorFilter(filter);
        }
        invalidateSelf();
    }

    @Override
    public int getOpacity() {
        return PixelFormat.OPAQUE;
    }

    /**
     * 只在当前页面可见且系统允许动画时更新。关闭动效后仍有完整的静态图案。
     *
     * @author Codex
     * @date 2026/12/29
     */
    static final class Orbit extends View {
        /**
         * 每个图层独立持有矢量缓存，避免不同大小的星环相互重绘。
         */
        private final Drawable[] layers;

        /**
         * 页面离开前台后不再推进动画。
         */
        private final ValueAnimator animator = ValueAnimator.ofFloat(0f, 1f);

        /**
         * 关闭动效时不启动动画。
         */
        private final boolean motion;

        /**
         * 布局工具只渲染静态图案。
         */
        public Orbit(Context context) {
            this(context, false);
        }

        Orbit(Context context, boolean motion) {
            super(context);
            this.motion = motion;
            layers = new Drawable[]{
                context.getDrawable(R.drawable.orbit_blue).mutate(),
                context.getDrawable(R.drawable.orbit_peach).mutate(),
                context.getDrawable(R.drawable.orbit_violet).mutate(),
                context.getDrawable(R.drawable.orbit_shine).mutate()
            };
            animator.setDuration(104000L);
            animator.setRepeatCount(ValueAnimator.INFINITE);
            animator.setInterpolator(new LinearInterpolator());
            animator.addUpdateListener(frame -> invalidate());
            setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        }

        @Override
        protected void onSizeChanged(int width, int height, int oldWidth, int oldHeight) {
            int side = Math.min(width, height);
            int x = (width - side) / 2;
            int y = (height - side) / 2;
            for (Drawable layer : layers) {
                layer.setBounds(x, y, x + side, y + side);
            }
        }

        @Override
        protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            float angle = animator.getAnimatedFraction() * 360f;
            float cx = getWidth() / 2f;
            float cy = getHeight() / 2f;
            canvas.save();
            float breath = 1f + 0.025f * (float) Math.sin(Math.toRadians(angle * 22f));
            canvas.scale(breath, breath, cx, cy);
            canvas.rotate(angle * 4, cx, cy);
            layers[0].draw(canvas);
            canvas.rotate(-angle * 7, cx, cy);
            layers[1].draw(canvas);
            canvas.rotate(angle * 5, cx, cy);
            layers[2].draw(canvas);
            canvas.restore();
            layers[3].draw(canvas);
        }

        @Override
        public void onVisibilityAggregated(boolean visible) {
            super.onVisibilityAggregated(visible);
            boolean animate = visible && motion;
            boolean permitted = ValueAnimator.areAnimatorsEnabled() && !isInEditMode();
            if (animate && permitted) {
                if (!animator.isStarted()) {
                    animator.start();
                }
            } else {
                animator.cancel();
            }
        }

        @Override
        protected void onDetachedFromWindow() {
            animator.cancel();
            super.onDetachedFromWindow();
        }
    }
}
