package com.operit.qqxposed.workbench;

import android.content.Context;
import android.graphics.*;
import android.util.AttributeSet;
import android.view.View;
import android.view.accessibility.AccessibilityNodeInfo;

/** Material 3 开关：52x32dp，滑块随状态放大。点击判定交给系统（滑出即取消）。 */
public class QSwitch extends View {
    public interface OnCheckedChangeListener { void onCheckedChanged(QSwitch v, boolean isChecked); }

    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final android.animation.ArgbEvaluator argb = new android.animation.ArgbEvaluator();
    private android.animation.ValueAnimator anim;
    private boolean checked;
    private float pos;
    private OnCheckedChangeListener listener;

    public QSwitch(Context c) { this(c, null); }
    public QSwitch(Context c, AttributeSet a) { super(c, a); setClickable(true); setFocusable(true); }

    public boolean isChecked() { return checked; }
    public void setOnCheckedChangeListener(OnCheckedChangeListener l) { listener = l; }
    public void setChecked(boolean v) { setChecked(v, true); }

    public void setChecked(boolean v, boolean animate) {
        if (checked == v) return;
        checked = v;
        if (anim != null) anim.cancel();
        if (!animate) { pos = v ? 1f : 0f; invalidate(); return; }
        anim = android.animation.ValueAnimator.ofFloat(pos, v ? 1f : 0f).setDuration(200);
        anim.addUpdateListener(a -> { pos = (float) a.getAnimatedValue(); invalidate(); });
        anim.start();
    }

    private float dp(float v) { return v * getResources().getDisplayMetrics().density; }
    private int color(int id) { return getResources().getColor(id); }
    private int mix(int off, int on) { return (Integer) argb.evaluate(pos, off, on); }

    @Override protected void onMeasure(int w, int h) { setMeasuredDimension((int) dp(56), (int) dp(48)); }

    @Override protected void onDraw(Canvas c) {
        ThemeManager.Palette p = ThemeManager.palette(getContext());
        float l = dp(2), t = dp(8), r = l + dp(52), b = t + dp(32), cy = dp(24);
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(mix(color(R.color.switchOff), p.primary));
        c.drawRoundRect(l, t, r, b, dp(16), dp(16), paint);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(dp(2));
        paint.setColor(mix(color(R.color.switchOutline), p.primary));
        c.drawRoundRect(l + dp(1), t + dp(1), r - dp(1), b - dp(1), dp(15), dp(15), paint);
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(mix(color(R.color.switchOutline), p.onPrimary));
        c.drawCircle(l + dp(16) + pos * dp(20), cy, dp(isPressed() ? 14 : 8 + 4 * pos), paint);
    }

    @Override protected void drawableStateChanged() { super.drawableStateChanged(); invalidate(); }

    @Override public boolean performClick() {
        setChecked(!checked);
        if (listener != null) listener.onCheckedChanged(this, checked);
        return super.performClick();
    }

    @Override public void onInitializeAccessibilityNodeInfo(AccessibilityNodeInfo i) {
        super.onInitializeAccessibilityNodeInfo(i);
        i.setClassName("android.widget.Switch");
        i.setCheckable(true);
        i.setChecked(checked);
    }
}