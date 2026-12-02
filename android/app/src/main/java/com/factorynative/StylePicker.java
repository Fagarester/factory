package com.factorynative;

import static com.factorynative.KeyStyles.*;
import com.factorynative.KeyStyles.KeyStyle;
import android.graphics.Color;
import java.io.File;
import android.os.Bundle;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.RelativeLayout;
import android.widget.TextView;
import org.libsdl.app.SDLActivity;

/** The key themes (the gear menu → Управление → «Темы», a window): tabs that scroll sideways (a swipe on the list goes to the next tab) and the styles of a tab, each with a sample key. */
final class StylePicker {
    private final GameActivity a;

    StylePicker(GameActivity a) {
        this.a = a;
    }

    private int pickerTab;
    private TextView[] tabViews;

    void paintTabs() {
        if (tabViews == null) return;
        for (int t = 0; t < tabViews.length; t++) {
            boolean on = t == pickerTab;
            if (a.skinned()) a.skinTab(tabViews[t], on);
            else {
                tabViews[t].setBackground(a.background(a.style, on, false, false));
                a.styleText(tabViews[t], a.style, on ? a.style.pText : a.style.text, !on);
            }
        }
    }

    /**
     * The key themes window («Темы» by the standard keys): a row of tabs (scrolls left/right), and the
     * styles of the chosen tab (scrolls up/down): checkbox with the name and a
     * sample key in that style. Only one style is on. A sideways swipe over the
     * list goes to the next / previous tab.
     */
    View stylePicker() {
        android.content.SharedPreferences prefs = a.getSharedPreferences("game", a.MODE_PRIVATE);
        LinearLayout box = new LinearLayout(a);
        box.setOrientation(LinearLayout.VERTICAL);

        android.widget.HorizontalScrollView tabScroll = new android.widget.HorizontalScrollView(a);
        tabScroll.setHorizontalScrollBarEnabled(false);
        LinearLayout tabRow = new LinearLayout(a);
        tabRow.setOrientation(LinearLayout.HORIZONTAL);
        tabViews = new TextView[TABS.length];
        LinearLayout list = new LinearLayout(a);
        list.setOrientation(LinearLayout.VERTICAL);
        android.widget.ScrollView[] scrollRef = new android.widget.ScrollView[1];
        a.styleBoxes = new android.widget.CheckBox[STYLES.length];

        java.util.function.IntConsumer showTab = new java.util.function.IntConsumer() {
            @Override
            public void accept(int t) {
                pickerTab = (t + TABS.length) % TABS.length;
                prefs.edit().putInt("keyStyleTab", pickerTab).apply();
                paintTabs();
                View tv = tabViews[pickerTab];
                tabScroll.post(() -> tabScroll.smoothScrollTo(Math.max(0, tv.getLeft() - a.dp(24)), 0));
                list.removeAllViews();
                java.util.Arrays.fill(a.styleBoxes, null);
                int chosenRow = -1;
                for (int k = 1; k < TABS[pickerTab].length; k++) {
                    final int n = styleIndex(TABS[pickerTab][k]);
                    LinearLayout row = new LinearLayout(a);
                    row.setOrientation(LinearLayout.HORIZONTAL);
                    row.setGravity(Gravity.CENTER_VERTICAL);
                    android.widget.CheckBox b = new android.widget.CheckBox(a);
                    b.setText(Tr.t(STYLES[n].name));
                    b.setTextSize(13);
                    b.setChecked(STYLES[n] == a.style);
                    if (STYLES[n] == a.style) chosenRow = k - 1;
                    View.OnClickListener pick = v -> {
                        for (android.widget.CheckBox o : a.styleBoxes) if (o != null) o.setChecked(o == a.styleBoxes[n]);  // a tap on the current one keeps it on
                        a.applyStyle(n);
                    };
                    b.setOnClickListener(pick);
                    a.styleBoxes[n] = b;
                    row.addView(b, new LinearLayout.LayoutParams(a.dp(150), a.dp(40)));
                    TextView sample = new TextView(a);
                    sample.setTag("preview");
                    sample.setText("R");
                    sample.setGravity(Gravity.CENTER);
                    a.paintKeyAs(sample, STYLES[n], false);
                    sample.setOnClickListener(pick);
                    LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(a.dp(48), a.dp(36));
                    sp.setMargins(a.dp(4), a.dp(2), a.dp(2), a.dp(2));
                    row.addView(sample, sp);
                    list.addView(row);
                }
                a.tintGroup(list);
                if (a.skinned()) a.skin.skin(list);
                final int rowIndex = chosenRow;
                android.widget.ScrollView scroll = scrollRef[0];
                scroll.post(() -> {  // show the chosen style, else the top
                    View r = rowIndex >= 0 ? list.getChildAt(rowIndex) : null;
                    scroll.scrollTo(0, r != null ? Math.max(0, r.getTop() - scroll.getHeight() / 3) : 0);
                });
            }
        };

        for (int t = 0; t < TABS.length; t++) {
            final int n = t;
            TextView tv = new TextView(a);
            tv.setTag("tab");
            tv.setText(Tr.t(TABS[t][0]));
            tv.setTextSize(13);
            tv.setGravity(Gravity.CENTER);
            tv.setPadding(a.dp(10), 0, a.dp(10), 0);
            tv.setOnClickListener(v -> showTab.accept(n));
            tabViews[t] = tv;
            LinearLayout.LayoutParams tp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, a.dp(34));
            tp.setMargins(a.dp(2), a.dp(2), a.dp(2), a.dp(4));
            tabRow.addView(tv, tp);
        }
        tabScroll.addView(tabRow);
        box.addView(tabScroll, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        // sideways swipe over the list = next / previous tab; up/down still scrolls
        android.view.GestureDetector swipe = new android.view.GestureDetector(a, new android.view.GestureDetector.SimpleOnGestureListener() {
            @Override
            public boolean onFling(MotionEvent e1, MotionEvent e2, float vx, float vy) {
                if (e1 == null || Math.abs(vx) < a.dp(400) || Math.abs(vx) < Math.abs(vy) * 1.5f) return false;
                showTab.accept(pickerTab + (vx < 0 ? 1 : -1));
                return true;
            }
        });
        android.widget.ScrollView scroll = new android.widget.ScrollView(a) {
            @Override
            public boolean dispatchTouchEvent(MotionEvent e) {
                if (swipe.onTouchEvent(e)) {  // a swipe is not a tap on the row under the finger
                    MotionEvent c = MotionEvent.obtain(e);
                    c.setAction(MotionEvent.ACTION_CANCEL);
                    super.dispatchTouchEvent(c);
                    c.recycle();
                    return true;
                }
                return super.dispatchTouchEvent(e);
            }
        };
        scroll.setScrollbarFadingEnabled(false);
        scrollRef[0] = scroll;
        scroll.addView(list);
        box.addView(scroll, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));
        showTab.accept(prefs.getInt("keyStyleTab", tabOf(a.style.name)));
        return box;
    }
}
