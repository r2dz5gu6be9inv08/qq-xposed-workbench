package com.operit.qqxposed.workbench;

import android.animation.ValueAnimator;
import android.app.Dialog;
import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.drawable.ColorDrawable;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.view.animation.LinearInterpolator;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;

/**
 * Google / Material 3 风格下拉刷新容器。
 *
 * 行为对齐用户给的 HTML 示例：
 *  - 阻尼：pull = max * (1 - exp(-raw * resistance / max))
 *  - 下拉时圆环跟随进度旋转/描边，达到阈值后放大进入就绪态；松手转不确定态旋转
 *  - 两种内容跟随方式：悬浮圆环（内容不动）/ 面板下移（内容随下拉下移）
 *  - 配色风格：Google 四色（循环变色）/ 主题色（跟随当前主题）
 *  - 阈值 / 阻尼系数 / 配色 / 跟随方式 存在 SharedPreferences，可在三点菜单小窗里改
 */
public class PtrLayout extends FrameLayout {

    public static final String PREFS = "ptr_prefs";
    public static final String K_STYLE = "style";        // google | theme
    public static final String K_THRESHOLD = "threshold"; // dp
    public static final String K_RESISTANCE = "resistance"; // 30..80
    public static final String K_FOLLOW = "follow";      // overlay | push

    public interface OnRefreshListener { void onRefresh(); }

    private static final int[] GOOGLE_COLORS = {0xFF4285F4, 0xFFEA4335, 0xFFFBBC05, 0xFF34A853};

    private View content;
    private Spinner spinner;
    private OnRefreshListener listener;

    private boolean dragging;
    private boolean refreshing;
    private float startY;
    private float pull;      // current damped pull in px
    private int touchSlop;

    // 配置
    private boolean googleColors = true;
    private boolean pushContent = false;
    private int thresholdDp = 76;
    private float resistance = 0.52f;

    public PtrLayout(Context context) {
        super(context);
        touchSlop = ViewConfiguration.get(context).getScaledTouchSlop();
        setClipToPadding(false);
        loadConfig();
        spinner = new Spinner(context);
        FrameLayout.LayoutParams ilp = new FrameLayout.LayoutParams(dp(44), dp(44));
        ilp.gravity = Gravity.TOP | Gravity.CENTER_HORIZONTAL;
        addView(spinner, ilp);
        spinner.setVisibility(INVISIBLE);
    }

    public void setContentView(View v) {
        content = v;
        // 插到 0 层：spinner 是后加的 child，画在上面。
        // 原来 addView 追加在后面 → 内容（卡片）把圆环整个盖住 → 刷新中/下拉时根本看不到圆环。
        addView(v, 0, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));
    }

    public void setOnRefreshListener(OnRefreshListener l) { listener = l; }

    public void loadConfig() {
        SharedPreferences p = getContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        googleColors = !"theme".equals(p.getString(K_STYLE, "google"));
        pushContent = "push".equals(p.getString(K_FOLLOW, "overlay"));
        thresholdDp = p.getInt(K_THRESHOLD, 76);
        if (thresholdDp < 40) thresholdDp = 40;
        resistance = Math.max(0.30f, Math.min(0.80f, p.getInt(K_RESISTANCE, 52) / 100f));
    }

    private int thresholdPx() { return dp(thresholdDp); }

    private int dp(int v) {
        return (int) (v * getResources().getDisplayMetrics().density + 0.5f);
    }

    /** 由外部（例如批量刷新）进入“刷新中”状态。 */
    public void setRefreshing(boolean on) {
        if (refreshing == on) return;
        refreshing = on;
        if (on) {
            spinner.setVisibility(View.VISIBLE);
            spinner.startSpin();
            layOutSpinner(thresholdPx() * 0.92f, true);
        } else {
            pull = 0f;
            dragging = false;
            spinner.stopSpin();
            layOutSpinner(0f, true);
        }
    }

    public boolean isRefreshing() { return refreshing; }

    private boolean canScrollUp() {
        if (!(content instanceof ViewGroup)) return false;
        ScrollView sv = findScrollView((ViewGroup) content);
        // 只看能不能往上滚即可：canScrollVertically(-1) 已包含 scrollY > 0 的语义
        return sv != null && sv.canScrollVertically(-1);
    }

    private static ScrollView findScrollView(ViewGroup g) {
        // content 本身就是 ScrollView 的情况（SignHistoryActivity / SignatureAccountsActivity
        // 都是 ptr.setContentView(scroll) 直接塞 ScrollView）：必须先把 g 自己算进去，
        // 否则只遍历 children 永远返回 null → canScrollUp() 恒为 false →
        // 滚到下面往回滑（手指向下）时被当成下拉刷新拦掉，看不到上面的个签。
        if (g instanceof ScrollView) return (ScrollView) g;
        for (int i = 0; i < g.getChildCount(); i++) {
            View c = g.getChildAt(i);
            if (c instanceof ScrollView) return (ScrollView) c;
            if (c instanceof ViewGroup) {
                ScrollView r = findScrollView((ViewGroup) c);
                if (r != null) return r;
            }
        }
        return null;
    }

    private float computeDamped(float raw) {
        float max = thresholdPx() * 1.55f;
        return (float) (max * (1 - Math.exp((-raw * resistance) / max)));
    }

    @Override
    public boolean onInterceptTouchEvent(MotionEvent ev) {
        if (refreshing) return false;
        switch (ev.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                startY = ev.getY();
                dragging = false;
                break;
            case MotionEvent.ACTION_MOVE:
                float dy = ev.getY() - startY;
                if (dy > touchSlop && !canScrollUp()) {
                    dragging = true;
                    startY = ev.getY() - touchSlop;
                    // 截获的那一帧就给反馈，不然要等下一帧 MOVE 才出现圆环
                    pull = computeDamped(touchSlop);
                    layOutSpinner(pull, false);
                    return true;
                }
                break;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                dragging = false;
                break;
        }
        return false;
    }

    @Override
    public boolean onTouchEvent(MotionEvent ev) {
        if (refreshing) return false;
        switch (ev.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                startY = ev.getY();
                return true;
            case MotionEvent.ACTION_MOVE: {
                float raw = ev.getY() - startY;
                if (raw <= 0) {
                    pull = 0;
                    layOutSpinner(0, false);
                    return true;
                }
                pull = computeDamped(raw);
                layOutSpinner(pull, false);
                return true;
            }
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                if (dragging && pull >= thresholdPx()) {
                    dragging = false;
                    startRefresh();
                } else {
                    dragging = false;
                    pull = 0;
                    layOutSpinner(0, true);
                }
                return true;
        }
        return super.onTouchEvent(ev);
    }

    private void startRefresh() {
        refreshing = true;
        spinner.setVisibility(View.VISIBLE);
        spinner.startSpin();
        layOutSpinner(thresholdPx() * 0.92f, true);
        if (listener != null) listener.onRefresh();
    }

    private final Runnable hideSpinner = new Runnable() {
        @Override public void run() {
            if (!refreshing && pull <= 1f) spinner.setVisibility(INVISIBLE);
        }
    };

    /** 给内容补一个底部内缩：内容下移多少，底部就缩多少，避免被容器裁掉。 */
    private void setBottomInset(int px) {
        if (content == null) return;
        ViewGroup.LayoutParams p = content.getLayoutParams();
        if (p instanceof FrameLayout.LayoutParams) {
            FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) p;
            if (lp.bottomMargin != px) {
                lp.bottomMargin = px;
                content.setLayoutParams(lp);
            }
        }
    }

    private void layOutSpinner(float pullPx, boolean animate) {
        float shown = Math.min(pullPx, thresholdPx() * 1.45f);
        int threshold = thresholdPx();
        float progress = Math.min(shown / threshold, 1f);

        spinner.setTranslationY(shown - dp(44) - dp(8));

        if (animate) {
            spinner.animate().alpha(refreshing ? 1f : (shown > 2 ? 1f : 0f)).setDuration(180).start();
        } else {
            spinner.setAlpha(shown > 2 ? Math.min(progress * 1.35f, 1f) : 0f);
        }

        if (!refreshing) {
            spinner.setProgress(progress, googleColors);
        }

        if (content != null) {
            if (pushContent) {
                if (refreshing) {
                    // 刷新中内容常驻下移 shown：用 bottomMargin 等量补偿，让内容底部仍贴住容器底。
                    // 否则内容被 FrameLayout 裁掉 → 滚到最底时最下面那条个签被吞掉。
                    setBottomInset(Math.round(shown));
                    content.setTranslationY(shown);
                } else {
                    // 下拉/回弹过程：内容跟手走（临时，允许轻微裁剪）
                    setBottomInset(0);
                    if (animate) content.animate().translationY(shown).setDuration(220).start();
                    else content.setTranslationY(shown);
                }
            } else if (animate) {
                setBottomInset(0);
                content.animate().translationY(0f).setDuration(220).start();
            } else {
                setBottomInset(0);
                content.setTranslationY(0f);
            }
        }

        spinner.removeCallbacks(hideSpinner);
        if (shown > 1 || refreshing) {
            spinner.setVisibility(View.VISIBLE);
        } else if (animate) {
            spinner.postDelayed(hideSpinner, 200); // 等淡出动画走完再藏，否则直接就没了
        } else {
            spinner.setVisibility(View.INVISIBLE);
        }
    }

    // =====================================================================
    // 圆环指示器
    // =====================================================================

    private class Spinner extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF oval = new RectF();
        private float angle;
        private float sweep = 60f;
        private float progress;
        private ValueAnimator spinAnim;
        private boolean spinning;

        Spinner(Context c) {
            super(c);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(dp(3));
            paint.setStrokeCap(Paint.Cap.ROUND);
        }

        void setProgress(float p, boolean googleColors) {
            progress = p;
            angle = p * 270f;
            sweep = Math.max(18f, p * 270f);
            invalidate();
        }

        void startSpin() {
            if (spinning) return;
            spinning = true;
            spinAnim = ValueAnimator.ofFloat(0f, 360f);
            spinAnim.setDuration(1100);
            spinAnim.setRepeatCount(ValueAnimator.INFINITE);
            spinAnim.setInterpolator(new LinearInterpolator());
            spinAnim.addUpdateListener(new ValueAnimator.AnimatorUpdateListener() {
                @Override public void onAnimationUpdate(ValueAnimator a) {
                    angle = (Float) a.getAnimatedValue();
                    // 弧长伸缩：20° ↔ 260°
                    float t = (System.currentTimeMillis() % 1400) / 1400f;
                    sweep = 20f + 240f * (float) Math.abs(Math.sin(t * Math.PI));
                    invalidate();
                }
            });
            spinAnim.start();
        }

        void stopSpin() {
            spinning = false;
            if (spinAnim != null) {
                spinAnim.cancel();
                spinAnim = null;
            }
            angle = 0;
            sweep = 0;
        }

        @Override protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            float w = getWidth(), h = getHeight();
            if (w <= 0 || h <= 0) return;
            float inset = dp(6);
            oval.set(inset, inset, w - inset, h - inset);
            int color;
            // 读外层的 googleColors：三点菜单里改风格（loadConfig）时，正在转的圆环也跟着变
            if (PtrLayout.this.googleColors) {
                int idx;
                if (spinning) {
                    idx = (int) ((System.currentTimeMillis() / 700) % 4);
                } else {
                    idx = Math.min((int) (progress * 4), 3);
                }
                color = GOOGLE_COLORS[idx];
            } else {
                color = ThemeManager.palette(getContext()).primary;
            }
            paint.setColor(color);
            canvas.drawArc(oval, angle, sweep, false, paint);
        }
    }

    // =====================================================================
    // 三点菜单小窗：刷新交互参数
    // =====================================================================

    public static class ConfigUi {

        public static void show(final android.app.Activity act, final Runnable onChanged) {
            final SharedPreferences p = act.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
            final ThemeManager.Palette pal = ThemeManager.palette(act);
            final Dialog dlg = new Dialog(act);
            dlg.requestWindowFeature(Window.FEATURE_NO_TITLE);

            LinearLayout box = new LinearLayout(act);
            box.setOrientation(LinearLayout.VERTICAL);
            box.setBackgroundResource(R.drawable.bg_dialog);
            box.setPadding(dp2(act, 18), dp2(act, 16), dp2(act, 18), dp2(act, 16));

            TextView title = new TextView(act);
            title.setText(R.string.ptr_cfg_title);
            title.setTextSize(16);
            title.setTypeface(android.graphics.Typeface.create("sans-serif-medium",
                    android.graphics.Typeface.NORMAL));
            title.setTextColor(act.getResources().getColor(R.color.txt));
            box.addView(title);

            // 圆环配色风格
            addLabel(act, box, act.getString(R.string.ptr_cfg_style));
            final LinearLayout styleRow = new LinearLayout(act);
            styleRow.setOrientation(LinearLayout.HORIZONTAL);
            final TextView[] styleChips = new TextView[2];
            styleChips[0] = chip(act, act.getString(R.string.ptr_cfg_style_google), pal);
            styleChips[1] = chip(act, act.getString(R.string.ptr_cfg_style_theme), pal);
            styleRow.addView(styleChips[0], chipLp(act));
            styleRow.addView(styleChips[1], chipLp(act));
            box.addView(styleRow);
            final String curStyle = p.getString(K_STYLE, "google");
            paintChips(styleChips, pal, "theme".equals(curStyle));
            styleChips[0].setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    p.edit().putString(K_STYLE, "google").apply();
                    paintChips(styleChips, pal, false);
                    if (onChanged != null) onChanged.run();
                }
            });
            styleChips[1].setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    p.edit().putString(K_STYLE, "theme").apply();
                    paintChips(styleChips, pal, true);
                    if (onChanged != null) onChanged.run();
                }
            });

            // 触发刷新阈值
            final TextView thVal = addLabel(act, box, act.getString(R.string.ptr_cfg_threshold) + " · " + p.getInt(K_THRESHOLD, 76) + " dp");
            SeekBar th = new SeekBar(act);
            th.setMax(70); // 50..120
            th.setProgress(Math.max(0, p.getInt(K_THRESHOLD, 76) - 50));
            th.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
                @Override public void onProgressChanged(SeekBar s, int prog, boolean fromUser) {
                    thVal.setText(act.getString(R.string.ptr_cfg_threshold) + " · " + (50 + prog) + " dp");
                }
                @Override public void onStartTrackingTouch(SeekBar s) {}
                @Override public void onStopTrackingTouch(SeekBar s) {
                    p.edit().putInt(K_THRESHOLD, 50 + s.getProgress()).apply();
                    if (onChanged != null) onChanged.run();
                }
            });
            box.addView(th);

            // 阻尼弹性系数
            final TextView rsVal = addLabel(act, box, act.getString(R.string.ptr_cfg_resistance) + " · " + (p.getInt(K_RESISTANCE, 52) / 100f));
            SeekBar rs = new SeekBar(act);
            rs.setMax(50); // 30..80
            rs.setProgress(Math.max(0, p.getInt(K_RESISTANCE, 52) - 30));
            rs.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
                @Override public void onProgressChanged(SeekBar s, int prog, boolean fromUser) {
                    rsVal.setText(act.getString(R.string.ptr_cfg_resistance) + " · " + ((30 + prog) / 100f));
                }
                @Override public void onStartTrackingTouch(SeekBar s) {}
                @Override public void onStopTrackingTouch(SeekBar s) {
                    p.edit().putInt(K_RESISTANCE, 30 + s.getProgress()).apply();
                    if (onChanged != null) onChanged.run();
                }
            });
            box.addView(rs);

            // 内容跟随方式
            addLabel(act, box, act.getString(R.string.ptr_cfg_follow));
            final LinearLayout followRow = new LinearLayout(act);
            followRow.setOrientation(LinearLayout.HORIZONTAL);
            final TextView[] followChips = new TextView[2];
            followChips[0] = chip(act, act.getString(R.string.ptr_cfg_follow_float), pal);
            followChips[1] = chip(act, act.getString(R.string.ptr_cfg_follow_push), pal);
            followRow.addView(followChips[0], chipLp(act));
            followRow.addView(followChips[1], chipLp(act));
            box.addView(followRow);
            boolean push = "push".equals(p.getString(K_FOLLOW, "overlay"));
            paintChips(followChips, pal, push);
            followChips[0].setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    p.edit().putString(K_FOLLOW, "overlay").apply();
                    paintChips(followChips, pal, false);
                    if (onChanged != null) onChanged.run();
                }
            });
            followChips[1].setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    p.edit().putString(K_FOLLOW, "push").apply();
                    paintChips(followChips, pal, true);
                    if (onChanged != null) onChanged.run();
                }
            });

            dlg.setContentView(box);
            dlg.setCanceledOnTouchOutside(true);
            dlg.show();
            Window w = dlg.getWindow();
            if (w != null) {
                w.setBackgroundDrawable(new ColorDrawable(0));
                w.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
                w.setDimAmount(0.25f);
                WindowManager.LayoutParams lp = w.getAttributes();
                lp.width = dp2(act, 280);
                lp.height = WindowManager.LayoutParams.WRAP_CONTENT;
                lp.gravity = Gravity.TOP | Gravity.END;
                lp.x = dp2(act, 12);
                lp.y = dp2(act, 74) + statusBar(act);
                w.setAttributes(lp);
            }
            ThemeTint.apply(box, pal);
        }

        private static int statusBar(android.app.Activity a) {
            int id = a.getResources().getIdentifier("status_bar_height", "dimen", "android");
            return id > 0 ? a.getResources().getDimensionPixelSize(id) : 0;
        }

        private static int dp2(Context c, int v) {
            return (int) (v * c.getResources().getDisplayMetrics().density + 0.5f);
        }

        private static TextView addLabel(android.app.Activity act, LinearLayout box, String text) {
            TextView t = new TextView(act);
            t.setText(text);
            t.setTextSize(13);
            t.setTypeface(android.graphics.Typeface.create("sans-serif-medium",
                    android.graphics.Typeface.NORMAL));
            t.setTextColor(act.getResources().getColor(R.color.txt));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.topMargin = dp2(act, 14);
            lp.bottomMargin = dp2(act, 4);
            box.addView(t, lp);
            return t;
        }

        private static TextView chip(android.app.Activity act, String text, ThemeManager.Palette pal) {
            TextView t = new TextView(act);
            t.setText(text);
            t.setTextSize(13);
            t.setGravity(Gravity.CENTER);
            t.setPadding(dp2(act, 10), dp2(act, 8), dp2(act, 10), dp2(act, 8));
            t.setClickable(true);
            t.setFocusable(true);
            return t;
        }

        private static LinearLayout.LayoutParams chipLp(android.app.Activity act) {
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0,
                    ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            lp.rightMargin = dp2(act, 8);
            return lp;
        }

        private static void paintChips(TextView[] chips, ThemeManager.Palette pal, boolean secondSelected) {
            for (int i = 0; i < chips.length; i++) {
                boolean sel = (i == 1) == secondSelected;
                Context c = chips[i].getContext();
                chips[i].setBackground(ThemeTint.chip(c, pal, sel));
                chips[i].setTextColor(sel ? pal.onPrimary : pal.onSecondaryContainer);
            }
        }
    }
}
