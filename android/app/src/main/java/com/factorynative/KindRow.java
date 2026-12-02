package com.factorynative;

import android.content.Context;
import android.view.View;
import android.view.ViewGroup;

/**
 * A row of the gear menu's kinds of controls: the first child (the radio and its name) on the left, the rest (the
 * profile button, the tutorial, the pencil) on the right. When they do not fit side by side (a narrow, upright
 * screen) the rest go to a second line at the right, so the name is never broken in the middle of a word.
 */
final class KindRow extends ViewGroup {
    private boolean twoLines;

    KindRow(Context c) {
        super(c);
    }

    @Override
    protected void onMeasure(int wSpec, int hSpec) {
        int w = MeasureSpec.getSize(wSpec), free = MeasureSpec.getMode(wSpec) == MeasureSpec.UNSPECIFIED ? Integer.MAX_VALUE : w;
        int rest = 0, restH = 0;
        for (int i = 1; i < getChildCount(); i++) {
            View v = getChildAt(i);
            if (v.getVisibility() == GONE) continue;
            measureChildWithMargins(v, MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED), 0, hSpec, 0);
            MarginLayoutParams lp = (MarginLayoutParams) v.getLayoutParams();
            rest += v.getMeasuredWidth() + lp.leftMargin + lp.rightMargin;
            restH = Math.max(restH, v.getMeasuredHeight() + lp.topMargin + lp.bottomMargin);
        }
        View name = getChildAt(0);
        name.measure(MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED), MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED));
        twoLines = rest > 0 && name.getMeasuredWidth() + rest > free;
        int nameW = twoLines ? w : Math.max(0, w - rest);
        name.measure(MeasureSpec.makeMeasureSpec(nameW, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED));
        int h = twoLines ? name.getMeasuredHeight() + restH : Math.max(name.getMeasuredHeight(), restH);
        setMeasuredDimension(MeasureSpec.getMode(wSpec) == MeasureSpec.UNSPECIFIED ? name.getMeasuredWidth() + rest : w,
                resolveSize(h, hSpec));
    }

    @Override
    protected void onLayout(boolean changed, int l, int t, int r, int b) {
        int w = r - l, h = b - t;
        View name = getChildAt(0);
        int lineH = twoLines ? name.getMeasuredHeight() : h;
        int ny = (lineH - name.getMeasuredHeight()) / 2;
        name.layout(0, ny, name.getMeasuredWidth(), ny + name.getMeasuredHeight());
        int top = twoLines ? name.getMeasuredHeight() : 0, lineB = twoLines ? h - top : h;
        int x = w;  // the rest from the right edge, in their order
        for (int i = getChildCount() - 1; i >= 1; i--) {
            View v = getChildAt(i);
            if (v.getVisibility() == GONE) continue;
            MarginLayoutParams lp = (MarginLayoutParams) v.getLayoutParams();
            x -= lp.rightMargin + v.getMeasuredWidth();
            int y = top + (lineB - v.getMeasuredHeight()) / 2;
            v.layout(x, y, x + v.getMeasuredWidth(), y + v.getMeasuredHeight());
            x -= lp.leftMargin;
        }
    }

    @Override
    protected boolean checkLayoutParams(ViewGroup.LayoutParams p) {
        return p instanceof MarginLayoutParams;
    }

    @Override
    protected ViewGroup.LayoutParams generateDefaultLayoutParams() {
        return new MarginLayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT);
    }

    @Override
    protected ViewGroup.LayoutParams generateLayoutParams(ViewGroup.LayoutParams p) {
        return p instanceof MarginLayoutParams ? new MarginLayoutParams((MarginLayoutParams) p) : new MarginLayoutParams(p);
    }

    @Override
    public ViewGroup.LayoutParams generateLayoutParams(android.util.AttributeSet a) {
        return new MarginLayoutParams(getContext(), a);
    }
}
