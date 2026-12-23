package com.operit.qqxposed.workbench;

import android.animation.ValueAnimator;
import android.app.Activity;
import android.app.Dialog;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.util.DisplayMetrics;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

/** 底部动作表单（M3 bottom sheet）：拖拽条 + 标题 + 动作行 + 取消。 */
public final class ActionSheet {

    private ActionSheet() {}

    public static final class Item {
        public final String label;
        public final boolean danger;
        public final Runnable action;

        public Item(String label, boolean danger, Runnable action) {
            this.label = label;
            this.danger = danger;
            this.action = action;
        }

        public static Item of(String label, Runnable action) {
            return new Item(label, false, action);
        }

        public static Item danger(String label, Runnable action) {
            return new Item(label, true, action);
        }
    }

    private static int dp(Activity a, int v) {
        return (int) (v * a.getResources().getDisplayMetrics().density);
    }

    private static Typeface medium() {
        return Typeface.create("sans-serif-medium", Typeface.NORMAL);
    }

    public static void show(final Activity act, String title, final Item... items) {
        final Dialog dialog = new Dialog(act);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);

        LinearLayout root = new LinearLayout(act);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundResource(R.drawable.bg_sheet);
        root.setPadding(dp(act, 16), dp(act, 8), dp(act, 16), dp(act, 16));

        // M3 底部抽屉拖拽条（带可按住拖动的触控区）
        FrameLayout handleArea = new FrameLayout(act);
        View handle = new View(act);
        handle.setBackgroundResource(R.drawable.bg_sheet_handle);
        FrameLayout.LayoutParams hlp = new FrameLayout.LayoutParams(
                dp(act, 32), dp(act, 4), Gravity.CENTER);
        handleArea.addView(handle, hlp);
        root.addView(handleArea, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(act, 28)));

        if (title != null && !title.isEmpty()) {
            TextView t = new TextView(act);
            t.setText(title);
            t.setTextSize(13);
            t.setTypeface(medium());
            t.setTextColor(act.getResources().getColor(R.color.sub));
            t.setGravity(Gravity.CENTER);
            t.setSingleLine(true);
            t.setPadding(0, dp(act, 4), 0, dp(act, 4));
            root.addView(t, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        }

        for (int i = 0; i < items.length; i++) {
            final Item it = items[i];
            TextView v = new TextView(act);
            v.setText(it.label);
            v.setTextSize(15);
            v.setTypeface(medium());
            v.setTextColor(act.getResources().getColor(
                    it.danger ? R.color.onErrorContainer : R.color.sheetBtnText));
            v.setGravity(Gravity.CENTER);
            v.setBackgroundResource(it.danger
                    ? R.drawable.bg_sheet_item_danger : R.drawable.bg_sheet_item);
            v.setClickable(true);
            v.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View view) {
                    dialog.dismiss();
                    if (it.action != null) it.action.run();
                }
            });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, dp(act, 56));
            lp.topMargin = dp(act, 8);
            root.addView(v, lp);
        }

        TextView cancel = new TextView(act);
        cancel.setText(R.string.act_cancel);
        cancel.setTextSize(14);
        cancel.setTypeface(medium());
        cancel.setTextColor(act.getResources().getColor(R.color.primary));
        cancel.setGravity(Gravity.CENTER);
        cancel.setBackgroundResource(R.drawable.bg_sheet_btn);
        cancel.setClickable(true);
        cancel.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { dialog.dismiss(); }
        });
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(act, 48));
        clp.topMargin = dp(act, 8);
        root.addView(cancel, clp);

        dialog.setContentView(root);
        ThemeTint.apply(root, ThemeManager.palette(act));
        dialog.setCanceledOnTouchOutside(true);
        dialog.show();

        Window w = dialog.getWindow();
        if (w != null) {
            w.setBackgroundDrawable(new ColorDrawable(0));
            w.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
            w.setDimAmount(0.5f);
            WindowManager.LayoutParams lp = w.getAttributes();
            DisplayMetrics dm = act.getResources().getDisplayMetrics();
            lp.width = dm.widthPixels;
            lp.height = WindowManager.LayoutParams.WRAP_CONTENT;
            lp.gravity = Gravity.BOTTOM;
            w.setAttributes(lp);
            attachDrag(act, dialog, w, handleArea);
        }
    }

    /** 按住顶部横线往下拖：跟手移动，超过阈值松手关闭，否则回弹。 */
    private static void attachDrag(final Activity act, final Dialog dialog, final Window w,
                                   View handleArea) {
        final int threshold = dp(act, 90);
        handleArea.setOnTouchListener(new View.OnTouchListener() {
            float downRawY;
            int baseY;
            boolean dragging;

            @Override public boolean onTouch(View v, MotionEvent ev) {
                switch (ev.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        downRawY = ev.getRawY();
                        baseY = w.getAttributes().y;
                        dragging = true;
                        return true;
                    case MotionEvent.ACTION_MOVE: {
                        if (!dragging) return true;
                        float dy = ev.getRawY() - downRawY;
                        if (dy < 0) dy = 0;
                        WindowManager.LayoutParams p = w.getAttributes();
                        // gravity=BOTTOM 时 y 向上为正：往下拖必须减小 y
                        p.y = baseY - (int) dy;
                        w.setAttributes(p);
                        return true;
                    }
                    case MotionEvent.ACTION_UP:
                    case MotionEvent.ACTION_CANCEL: {
                        if (!dragging) return true;
                        dragging = false;
                        final int cur = w.getAttributes().y;
                        if (ev.getActionMasked() == MotionEvent.ACTION_UP
                                && baseY - cur > threshold) {
                            dialog.dismiss();
                        } else if (cur != baseY) {
                            ValueAnimator va = ValueAnimator.ofInt(cur, baseY);
                            va.setDuration(180);
                            va.addUpdateListener(new ValueAnimator.AnimatorUpdateListener() {
                                @Override public void onAnimationUpdate(ValueAnimator a) {
                                    WindowManager.LayoutParams p = w.getAttributes();
                                    p.y = (Integer) a.getAnimatedValue();
                                    w.setAttributes(p);
                                }
                            });
                            va.start();
                        }
                        return true;
                    }
                }
                return false;
            }
        });
    }
}