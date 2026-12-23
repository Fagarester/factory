package com.factorynative;

import android.content.Context;
import android.view.View;
import android.view.ViewGroup;

/**
 * A row of the gear menu's kinds of controls: the first child (the radio and its name) on the left, the rest (the
 * profile button, the tutorial, the pencil) on the right. When they do not fit side by side (a narrow, upright
 * screen) the rest go under the name, at the right, on as many lines as they need: the name is never broken in the
 * middle of a word, no button is cut.
 */
final class KindRow extends ViewGroup {
    private boolean twoLines;
    private int[] lineOf = new int[0];  // the line of each of the rest (two-line mode: 0, 1, … under the name)
    private int[] lineH = new int[0];

    KindRow(Context c) {
        super(c);
    }

    private android.widget.TextView shortable;  // a button whose text gets shorter when the buttons do not fit a line
    private CharSequence longText, shortText;

    /** Button t says shorter (its short text) when the buttons under the name do not fit one line with its long one. */
    void shortWhenNarrow(android.widget.TextView t, CharSequence shorter) {
        shortable = t;
        longText = t.getText();
        shortText = shorter;
    }

    @Override
    protected void onMeasure(int wSpec, int hSpec) {
        int w = MeasureSpec.getSize(wSpec), free = MeasureSpec.getMode(wSpec) == MeasureSpec.UNSPECIFIED ? Integer.MAX_VALUE : w;
        int n = getChildCount(), rest = 0, restH = 0;
        lineOf = new int[n];
        for (int i = 1; i < n; i++) {
            View v = getChildAt(i);
            if (v.getVisibility() == GONE) continue;
            measureChildWithMargins(v, MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED), 0, hSpec, 0);
            rest += outerW(v);
            restH = Math.max(restH, outerH(v));
        }
        View name = getChildAt(0);
        name.measure(MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED), MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED));
        twoLines = rest > 0 && name.getMeasuredWidth() + rest > free;
        if (shortable != null) {  // the long text while all fits beside the name or on one line under it, else the short
            // decided on the long text's width (whichever is shown now): the same answer every time, no back and forth
            android.text.TextPaint tp = shortable.getPaint();
            int restLong = rest;
            if (!shortable.getText().toString().equals(longText.toString()))
                restLong += Math.round(tp.measureText(longText.toString()) - tp.measureText(shortable.getText().toString()));
            boolean fits = name.getMeasuredWidth() + restLong <= free || restLong <= w;
            CharSequence want = fits ? longText : shortText;
            if (!shortable.getText().toString().equals(want.toString())) {
                shortable.setText(want);
                rest = 0;  // measured anew with that text
                for (int i = 1; i < n; i++) {
                    View v = getChildAt(i);
                    if (v.getVisibility() == GONE) continue;
                    measureChildWithMargins(v, MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED), 0, hSpec, 0);
                    rest += outerW(v);
                }
                twoLines = rest > 0 && name.getMeasuredWidth() + rest > free;
            }
        }
        int nameW = twoLines ? w : Math.max(0, w - rest);
        name.measure(MeasureSpec.makeMeasureSpec(nameW, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED));
        int h;
        if (!twoLines) {
            lineH = new int[] {Math.max(name.getMeasuredHeight(), restH)};
            h = lineH[0];
        } else {  // the rest under the name, as many lines as they need (each line at the right)
            java.util.List<Integer> heights = new java.util.ArrayList<>();
            int line = 0, used = 0, lh = 0;
            for (int i = 1; i < n; i++) {
                View v = getChildAt(i);
                if (v.getVisibility() == GONE) continue;
                if (used > 0 && used + outerW(v) > w) {
                    heights.add(lh);
                    line++;
                    used = lh = 0;
                }
                lineOf[i] = line;
                used += outerW(v);
                lh = Math.max(lh, outerH(v));
            }
            heights.add(lh);
            lineH = new int[heights.size()];
            h = name.getMeasuredHeight();
            for (int k = 0; k < lineH.length; k++) h += lineH[k] = heights.get(k);
        }
        setMeasuredDimension(MeasureSpec.getMode(wSpec) == MeasureSpec.UNSPECIFIED ? name.getMeasuredWidth() + rest : w,
                resolveSize(h, hSpec));
    }

    private static int outerW(View v) {
        MarginLayoutParams lp = (MarginLayoutParams) v.getLayoutParams();
        return v.getMeasuredWidth() + lp.leftMargin + lp.rightMargin;
    }

    private static int outerH(View v) {
        MarginLayoutParams lp = (MarginLayoutParams) v.getLayoutParams();
        return v.getMeasuredHeight() + lp.topMargin + lp.bottomMargin;
    }

    @Override
    protected void onLayout(boolean changed, int l, int t, int r, int b) {
        int w = r - l, h = b - t, n = getChildCount();
        View name = getChildAt(0);
        int firstH = twoLines ? name.getMeasuredHeight() : lineH[0];
        int ny = (firstH - name.getMeasuredHeight()) / 2;
        name.layout(0, ny, name.getMeasuredWidth(), ny + name.getMeasuredHeight());
        // each line of the rest from the right edge, in their order
        int lines = twoLines ? lineH.length : 1;
        int top = twoLines ? name.getMeasuredHeight() : 0;
        for (int line = 0; line < lines; line++) {
            int lh = lineH[line], x = w;
            for (int i = n - 1; i >= 1; i--) {
                View v = getChildAt(i);
                if (v.getVisibility() == GONE || (twoLines && lineOf[i] != line)) continue;
                MarginLayoutParams lp = (MarginLayoutParams) v.getLayoutParams();
                x -= lp.rightMargin + v.getMeasuredWidth();
                int y = top + (lh - v.getMeasuredHeight()) / 2;
                v.layout(x, y, x + v.getMeasuredWidth(), y + v.getMeasuredHeight());
                x -= lp.leftMargin;
            }
            top += lh;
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
