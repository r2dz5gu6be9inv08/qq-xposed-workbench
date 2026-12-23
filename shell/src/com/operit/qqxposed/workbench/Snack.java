package com.operit.qqxposed.workbench;

import android.app.Activity;
import android.graphics.Typeface;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

/** M3 轻提示：底部黑底一条，最右是蓝色文字动作（撤销）。 */
public final class Snack {

    private Snack() {}

    private static final Handler H = new Handler(Looper.getMainLooper());
    private static View current;
    private static Runnable dismissTask;

    private static int dp(Activity a, int v) {
        return (int) (v * a.getResources().getDisplayMetrics().density);
    }

    private static void removeNow() {
        if (dismissTask != null) {
            H.removeCallbacks(dismissTask);
            dismissTask = null;
        }
        if (current != null) {
            ViewGroup p = (ViewGroup) current.getParent();
            if (p != null) p.removeView(current);
            current = null;
        }
    }

    public static void show(final Activity act, String message, String actionLabel,
                            final Runnable action) {
        removeNow();
        final FrameLayout content = act.findViewById(android.R.id.content);
        if (content == null) return;

        final LinearLayout bar = new LinearLayout(act);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setBackgroundResource(R.drawable.bg_snackbar);
        bar.setMinimumHeight(dp(act, 48));
        bar.setPadding(dp(act, 16), dp(act, 8), dp(act, 8), dp(act, 8));
        bar.setElevation(dp(act, 6));

        TextView msg = new TextView(act);
        msg.setText(message);
        msg.setTextSize(14);
        msg.setMaxLines(2);
        msg.setTextColor(act.getResources().getColor(R.color.snackText));
        bar.addView(msg, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        if (actionLabel != null && !actionLabel.isEmpty() && action != null) {
            TextView btn = new TextView(act);
            btn.setText(actionLabel);
            btn.setTextSize(14);
            btn.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
            btn.setTextColor(act.getResources().getColor(R.color.snackAction));
            btn.setPadding(dp(act, 14), dp(act, 10), dp(act, 14), dp(act, 10));
            btn.setBackgroundResource(R.drawable.bg_snack_action);
            btn.setClickable(true);
            btn.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    removeNow();
                    action.run();
                }
            });
            bar.addView(btn);
        }

        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.gravity = Gravity.BOTTOM;
        lp.setMargins(dp(act, 16), 0, dp(act, 16), dp(act, 16));
        content.addView(bar, lp);
        current = bar;

        bar.setAlpha(0f);
        bar.setTranslationY(dp(act, 24));
        bar.animate().alpha(1f).translationY(0f).setDuration(200).start();

        dismissTask = new Runnable() {
            @Override public void run() {
                dismissTask = null;
                if (current == bar) animateOut(bar);
            }
        };
        H.postDelayed(dismissTask, 4000);
    }

    private static void animateOut(final View bar) {
        if (current == bar) current = null;
        bar.animate().alpha(0f).translationY(dp((Activity) bar.getContext(), 24)).setDuration(160)
                .withEndAction(new Runnable() {
                    @Override public void run() {
                        ViewGroup p = (ViewGroup) bar.getParent();
                        if (p != null) p.removeView(bar);
                    }
                }).start();
    }
}