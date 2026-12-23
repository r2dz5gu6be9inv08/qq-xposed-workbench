package com.operit.qqxposed.workbench;

import android.content.Context;
import android.util.AttributeSet;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewParent;

import java.util.HashMap;

/** 垂直排列的子项容器，支持「句柄按下 → 拖拽重排」，其它子项平滑让位。 */
public class ReorderLayout extends ViewGroup {

    public interface OnOrderChangedListener {
        void onOrderChanged();
    }

    private OnOrderChangedListener listener;
    private boolean dragEnabled = true;

    private View dragView;
    private int dragIndex = -1;
    private float downRawY;
    private float startVisualTop;

    public ReorderLayout(Context c) { super(c); }
    public ReorderLayout(Context c, AttributeSet a) { super(c, a); }

    public void setOnOrderChangedListener(OnOrderChangedListener l) { listener = l; }
    public void setDragEnabled(boolean b) { dragEnabled = b; }

    @Override
    public LayoutParams generateLayoutParams(AttributeSet attrs) {
        return new MarginLayoutParams(getContext(), attrs);
    }

    @Override
    protected LayoutParams generateDefaultLayoutParams() {
        return new MarginLayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT);
    }

    @Override
    protected LayoutParams generateLayoutParams(LayoutParams p) {
        return new MarginLayoutParams(p);
    }

    @Override
    protected boolean checkLayoutParams(LayoutParams p) {
        return p instanceof MarginLayoutParams;
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        int width = MeasureSpec.getSize(widthMeasureSpec);
        int total = getPaddingTop() + getPaddingBottom();
        for (int i = 0; i < getChildCount(); i++) {
            View c = getChildAt(i);
            if (c.getVisibility() == GONE) continue;
            measureChildWithMargins(c, widthMeasureSpec, 0, heightMeasureSpec, 0);
            MarginLayoutParams lp = (MarginLayoutParams) c.getLayoutParams();
            total += c.getMeasuredHeight() + lp.topMargin + lp.bottomMargin;
        }
        setMeasuredDimension(resolveSize(width, widthMeasureSpec), resolveSize(total, heightMeasureSpec));
    }

    @Override
    protected void onLayout(boolean changed, int l, int t, int r, int b) {
        layoutChildren();
    }

    private void layoutChildren() {
        int y = getPaddingTop();
        for (int i = 0; i < getChildCount(); i++) {
            View c = getChildAt(i);
            if (c.getVisibility() == GONE) continue;
            MarginLayoutParams lp = (MarginLayoutParams) c.getLayoutParams();
            y += lp.topMargin;
            int left = getPaddingLeft() + lp.leftMargin;
            c.layout(left, y, left + c.getMeasuredWidth(), y + c.getMeasuredHeight());
            y += c.getMeasuredHeight() + lp.bottomMargin;
        }
    }

    /** 把行的拖拽句柄接上（long-press 拖拽用按下即拖）。 */
    public void attachHandle(View handle, final View row) {
        handle.setOnTouchListener(new OnTouchListener() {
            @Override
            public boolean onTouch(View v, MotionEvent ev) {
                if (!dragEnabled) return false;
                switch (ev.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN: {
                        dragView = row;
                        dragIndex = indexOfChild(row);
                        downRawY = ev.getRawY();
                        startVisualTop = row.getTop();
                        v.performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS);
                        row.setElevation(dp(6));
                        row.setScaleX(1.01f);
                        row.setScaleY(1.01f);
                        row.setAlpha(0.96f);
                        invalidate();
                        ViewParent p = getParent();
                        if (p != null) p.requestDisallowInterceptTouchEvent(true);
                        return true;
                    }
                    case MotionEvent.ACTION_MOVE: {
                        if (dragView == null) return false;
                        dragView.setTranslationY(startVisualTop + (ev.getRawY() - downRawY) - dragView.getTop());
                        trySwap();
                        return true;
                    }
                    case MotionEvent.ACTION_UP:
                    case MotionEvent.ACTION_CANCEL: {
                        finishDrag();
                        return true;
                    }
                }
                return false;
            }
        });
    }

    private void trySwap() {
        if (dragView == null) return;
        float centerY = dragView.getTop() + dragView.getHeight() / 2f + dragView.getTranslationY();
        int n = getChildCount();
        int newIndex = dragIndex;
        for (int i = 0; i < n; i++) {
            if (i == dragIndex) continue;
            View c = getChildAt(i);
            if (c.getVisibility() == GONE) continue;
            float cCenter = c.getTop() + c.getHeight() / 2f;
            if (i < dragIndex && centerY < cCenter) {
                newIndex = i;
                break;
            }
            if (i > dragIndex && centerY > cCenter) newIndex = i;
        }
        if (newIndex != dragIndex && newIndex >= 0 && newIndex < n) {
            moveChild(dragIndex, newIndex);
        }
    }

    private void moveChild(int from, int to) {
        HashMap<View, Integer> oldTops = new HashMap<View, Integer>();
        for (int i = 0; i < getChildCount(); i++) {
            View c = getChildAt(i);
            oldTops.put(c, c.getTop());
        }
        View moved = getChildAt(from);
        if (moved == null) return;
        float t = moved.getTranslationY();
        ViewGroup.LayoutParams lp = moved.getLayoutParams();
        // detach/attach 不会取消正在进行的触摸；remove/add 会
        detachViewFromParent(from);
        attachViewToParent(moved, to, lp);
        requestLayout();
        invalidate();
        layoutChildren();
        for (int i = 0; i < getChildCount(); i++) {
            View c = getChildAt(i);
            if (c == moved) continue;
            Integer old = oldTops.get(c);
            if (old != null) {
                c.setTranslationY(old - c.getTop());
                c.animate().translationY(0f).setDuration(170).start();
            }
        }
        Integer oldMoved = oldTops.get(moved);
        if (oldMoved != null) {
            moved.setTranslationY(oldMoved + t - moved.getTop());
        }
        dragIndex = to;
    }

    private void finishDrag() {
        if (dragView == null) return;
        final View v = dragView;
        dragView = null;
        dragIndex = -1;
        v.animate().translationY(0f).setDuration(120).start();
        v.setElevation(0f);
        v.setScaleX(1f);
        v.setScaleY(1f);
        v.setAlpha(1f);
        ViewParent p = getParent();
        if (p != null) p.requestDisallowInterceptTouchEvent(false);
        if (listener != null) listener.onOrderChanged();
    }

    private int dp(int v) {
        return (int) (v * getResources().getDisplayMetrics().density);
    }
}