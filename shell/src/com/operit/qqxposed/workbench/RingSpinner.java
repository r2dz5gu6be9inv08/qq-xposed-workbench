package com.operit.qqxposed.workbench;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.view.View;
import android.view.animation.LinearInterpolator;

/** 行内小圆环（Google 四色 / 主题色），刷新某个 QQ 号时显示在其左侧。 */
public class RingSpinner extends View {

    private static final int[] GOOGLE_COLORS = {0xFF4285F4, 0xFFEA4335, 0xFFFBBC05, 0xFF34A853};

    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF oval = new RectF();
    private ValueAnimator anim;
    private float angle;

    public RingSpinner(Context c) {
        super(c);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeCap(Paint.Cap.ROUND);
    }

    private int dp(float v) {
        return (int) (v * getResources().getDisplayMetrics().density + 0.5f);
    }

    @Override protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        start();
    }

    @Override protected void onDetachedFromWindow() {
        stop();
        super.onDetachedFromWindow();
    }

    public void start() {
        if (anim != null) return;
        anim = ValueAnimator.ofFloat(0f, 360f);
        anim.setDuration(1100);
        anim.setRepeatCount(ValueAnimator.INFINITE);
        anim.setInterpolator(new LinearInterpolator());
        anim.addUpdateListener(new ValueAnimator.AnimatorUpdateListener() {
            @Override public void onAnimationUpdate(ValueAnimator a) {
                angle = (Float) a.getAnimatedValue();
                invalidate();
            }
        });
        anim.start();
    }

    public void stop() {
        if (anim != null) {
            anim.cancel();
            anim = null;
        }
    }

    @Override protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        float w = getWidth(), h = getHeight();
        if (w <= 0 || h <= 0) return;
        float sw = dp(2.5f);
        paint.setStrokeWidth(sw);
        float inset = dp(4);
        oval.set(inset, inset, w - inset, h - inset);

        boolean google = !"theme".equals(
                getContext().getSharedPreferences(PtrLayout.PREFS, Context.MODE_PRIVATE)
                        .getString(PtrLayout.K_STYLE, "google"));
        int color = google
                ? GOOGLE_COLORS[(int) ((System.currentTimeMillis() / 700) % 4)]
                : ThemeManager.palette(getContext()).primary;
        paint.setColor(color);

        float t = (System.currentTimeMillis() % 1400) / 1400f;
        float sweep = 30f + 230f * (float) Math.abs(Math.sin(t * Math.PI));
        canvas.drawArc(oval, angle, sweep, false, paint);
    }
}