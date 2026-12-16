package com.factorynative;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;

/**
 * A SeekBar with marks: a short vertical line on the track and its label under it at each mark's progress
 * ("Графика" → screen resolution: 480p, 720p, 1080p, 2K, 4K, the native size). Let go near a mark (within
 * `snap`), the thumb goes onto it; between the marks any value can be set by hand.
 */
final class TickSeekBar extends android.widget.SeekBar {
    private int[] at = new int[0];
    private String[] labels = new String[0];
    private int snap = 2;
    private final Paint line = new Paint(Paint.ANTI_ALIAS_FLAG), text = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final float dp;

    TickSeekBar(Context c) {
        super(c);
        dp = c.getResources().getDisplayMetrics().density;
        line.setStrokeWidth(2 * dp);
        line.setColor(0xCCE8E8E8);
        text.setColor(0xFFE8E8E8);
        text.setTextSize(11 * dp);
        text.setTextAlign(Paint.Align.CENTER);
        setPadding(getPaddingLeft(), getPaddingTop(), getPaddingRight(), (int) (16 * dp));  // room for the labels
    }

    /** The marks: progress values and their labels (same length); snap: how near a release goes onto one. */
    void setMarks(int[] at, String[] labels, int snap) {
        this.at = at;
        this.labels = labels;
        this.snap = snap;
        invalidate();
    }

    /** The mark nearest to progress p within snap, else p. */
    int snapped(int p) {
        int best = p, bestD = snap + 1;
        for (int m : at) {
            int d = Math.abs(m - p);
            if (d < bestD) {
                bestD = d;
                best = m;
            }
        }
        return best;
    }

    @Override
    protected synchronized void onDraw(Canvas c) {
        int left = getPaddingLeft(), right = getWidth() - getPaddingRight();
        float mid = (getHeight() - getPaddingBottom() + getPaddingTop()) / 2f;
        for (int i = 0; i < at.length && getMax() > 0; i++) {
            float x = left + (right - left) * (at[i] / (float) getMax());
            c.drawLine(x, mid - 7 * dp, x, mid + 7 * dp, line);
            c.drawText(labels[i], x, getHeight() - 3 * dp, text);
        }
        super.onDraw(c);  // the thumb over the marks
    }
}
