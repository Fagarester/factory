package com.factorynative;

import android.graphics.Color;
import android.graphics.Typeface;
import android.text.InputType;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * The editor of the own controls (the pencil next to "Своё управление"), over the running game: the keys of a
 * working copy of the layout are moved with a finger, resized at the corner handle, added (from templates), copied,
 * deleted; each key's Lua code and the mechanics library are edited beside the game and applied at once ("Применить"
 * rebuilds the live keys from the working copy). "Проба" lets the touches through to the live keys; "Готово" saves
 * controls.json, "Отмена" brings back the layout as it was when the editor opened.
 */
final class ControlsEditor extends FrameLayout {
    private final GameActivity a;
    private final CustomKeys keys;
    private CustomLayout work, original;
    private final FrameLayout board;  // the key previews
    private final Map<String, MarkedKey> previews = new LinkedHashMap<>();
    private String selected;
    private final View handle;  // resizes the selected key
    private final LinearLayout bar;
    private final HorizontalScrollView barScroll;
    private final TextView info;
    private boolean barBottom, testing;
    private final TextView editBtn;  // "Правка" while testing
    // the code panel
    private final LinearLayout codePanel;  // "Параметры кнопки": its fields, its code, the console
    private final TextView codeTitle, codeStatus, consoleView, consoleLabel;
    private final EditText code;
    private final CodeScroller codeScroll;
    private final LinearLayout paramsBox;
    private final EditText labelField, idField, widthField, heightField;
    private final ScrollView consoleScroll;
    private String codeFor;  // a key's ID, LIB for the library, null: closed
    private String backTo;  // the library opened by a key's "Справка": that key (its unapplied text in draft)
    private String[] draft;  // code, label, ID, width, height as typed
    private TextView helpChip, moreHelpChip, backChip, copyChip, clearChip;

    private static final String LIB = "\u0000lib";
    private static final int GRID = 1;  // dp

    /** The new key's templates: name, label, file in assets controls/templates (full code, no library calls). */
    static final String[][] TEMPLATES = {
        {"Клавиша (держать)", "G", "key"},
        {"Касание / удержание", "Q", "tap_hold"},
        {"Залипание", "W", "toggle"},
        {"Сочетание", "Ctrl+Z", "chord"},
        {"Кнопка мыши", "ЛКМ", "mouse"},
        {"Колесо", "R", "wheel"},
        {"Макрос", "M", "macro"},
        {"Свой код", "F", "own"},
    };

    ControlsEditor(GameActivity a, CustomKeys keys) {
        super(a);
        this.a = a;
        this.keys = keys;
        setBackgroundColor(0x99000000);
        setClickable(true);  // the game gets nothing while editing
        setVisibility(GONE);

        board = new FrameLayout(a);
        board.setClipChildren(false);
        board.setOnTouchListener((v, e) -> {  // a tap beside the keys: nothing selected
            if (e.getActionMasked() == MotionEvent.ACTION_UP) select(null);
            return true;
        });
        addView(board, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));

        handle = new View(a) {
            private final android.graphics.Paint p = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
            private final android.graphics.Path t = new android.graphics.Path();

            @Override
            protected void onDraw(android.graphics.Canvas c) {
                p.setColor(0xFFFF9F1C);
                t.reset();
                t.moveTo(getWidth(), 0);
                t.lineTo(getWidth(), getHeight());
                t.lineTo(0, getHeight());
                t.close();
                c.drawPath(t, p);
            }
        };
        handle.setVisibility(GONE);
        handle.setOnTouchListener(this::resizeTouch);
        addView(handle, new LayoutParams(a.dp(22), a.dp(22)));

        // the tool bar: one row that scrolls sideways, at the top (or at the bottom, ⇅)
        LinearLayout top = new LinearLayout(a);
        top.setOrientation(LinearLayout.VERTICAL);
        bar = new LinearLayout(a);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        barScroll = new HorizontalScrollView(a);
        barScroll.setHorizontalScrollBarEnabled(false);
        barScroll.addView(bar);
        top.addView(barScroll);
        info = new TextView(a);
        info.setTextSize(12);
        info.setTextColor(0xFFEEEEEE);
        info.setShadowLayer(a.dp(2f), 0, a.dp(1f), 0xFF000000);
        info.setPadding(a.dp(6), a.dp(2), a.dp(6), a.dp(2));
        top.addView(info);
        tool("＋ " + Tr.t("Кнопка"), this::addKey);
        tool(Tr.t("Редактировать"), () -> { if (needSelected()) openCode(selected); });
        tool(Tr.t("Копия"), () -> { if (needSelected()) duplicate(); });
        tool(Tr.t("Удалить"), () -> { if (needSelected()) delete(); });
        tool(Tr.t("Библиотека"), () -> {
            backTo = null;
            openCode(LIB);
        });
        tool(Tr.t("Проба"), () -> test(true));
        tool(Tr.t("Сброс"), this::reset);
        tool("⇅", () -> {
            barBottom = !barBottom;
            placeBar();
        });
        tool(Tr.t("Отмена"), this::cancel);
        tool(Tr.t("Готово"), this::done);
        LayoutParams tl = new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT, Gravity.TOP | Gravity.END);
        addView(top, tl);
        barScroll.setTag(top);

        editBtn = chip("✎ " + Tr.t("Правка"));
        editBtn.setOnClickListener(v -> test(false));
        editBtn.setVisibility(GONE);
        addView(editBtn, new LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT, Gravity.TOP | Gravity.CENTER_HORIZONTAL));

        // "Параметры кнопки": the right part of the screen — the key's fields on top, its code, the console
        codePanel = new LinearLayout(a);
        codePanel.setOrientation(LinearLayout.VERTICAL);
        codePanel.setBackgroundColor(0xF0202124);
        codePanel.setPadding(a.dp(8), a.dp(6), a.dp(8), a.dp(6));
        codePanel.setClickable(true);
        codePanel.setVisibility(GONE);
        codeTitle = new TextView(a);
        codeTitle.setTextColor(Color.WHITE);
        codeTitle.setTextSize(14);
        codeTitle.setTypeface(Typeface.DEFAULT_BOLD);
        LinearLayout titleRow = new LinearLayout(a);
        titleRow.setOrientation(LinearLayout.HORIZONTAL);
        titleRow.setGravity(Gravity.CENTER_VERTICAL);
        codeTitle.setMaxLines(2);
        titleRow.addView(codeTitle, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        LinearLayout codeBar = new LinearLayout(a);
        codeBar.setOrientation(LinearLayout.HORIZONTAL);
        HorizontalScrollView codeBarScroll = new HorizontalScrollView(a);
        codeBarScroll.setHorizontalScrollBarEnabled(false);
        codeBarScroll.addView(codeBar);
        // a key: Применить, Копировать, Справка (its mechanic in the library, or the API); the library: ← К кнопке,
        // Применить, Копировать, Доп. справка (the API); ✕ alone in the corner
        backChip = chip("← " + Tr.t("К кнопке"), this::backToKey);
        codeBar.addView(backChip);
        codeBar.addView(chip(Tr.t("Применить"), this::applyCode));
        copyChip = chip(Tr.t("Копировать"), this::copyCode);
        codeBar.addView(copyChip);
        helpChip = chip(Tr.t("Справка"), this::showMechanic);
        codeBar.addView(helpChip);
        moreHelpChip = chip(Tr.t("Доп. справка"), this::help);
        codeBar.addView(moreHelpChip);
        titleRow.addView(codeBarScroll, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1.6f));
        TextView closeX = new TextView(a);
        closeX.setText("✕");
        closeX.setTextSize(20);
        closeX.setTextColor(Color.WHITE);
        closeX.setGravity(Gravity.CENTER);
        closeX.setOnClickListener(v -> closeCode());
        LinearLayout.LayoutParams xl = new LinearLayout.LayoutParams(a.dp(40), a.dp(40));
        xl.leftMargin = a.dp(4);
        titleRow.addView(closeX, xl);
        codePanel.addView(titleRow);
        // the key's fields in one row: label (\n = two lines), ID, width, height
        paramsBox = new LinearLayout(a);
        paramsBox.setOrientation(LinearLayout.HORIZONTAL);
        labelField = param(paramsBox, Tr.t("Надпись") + " (\\n = ↵)", false, 1.5f);
        idField = param(paramsBox, "ID", false, 1f);
        widthField = param(paramsBox, Tr.t("Ширина, dp"), true, 0.8f);
        heightField = param(paramsBox, Tr.t("Высота, dp"), true, 0.8f);
        codePanel.addView(paramsBox);
        code = new EditText(a);
        code.setTypeface(Typeface.MONOSPACE);
        code.setTextColor(0xFFE8E8E8);
        code.setBackgroundColor(0xFF111214);
        code.setGravity(Gravity.TOP | Gravity.START);
        code.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        code.setImeOptions(EditorInfo.IME_FLAG_NO_EXTRACT_UI | EditorInfo.IME_FLAG_NO_FULLSCREEN);
        code.setPadding(a.dp(6), a.dp(6), a.dp(6), a.dp(6));
        codeScroll = new CodeScroller(a, code, a.gamePrefs().getFloat("codeTextSize", 12f),
                sp -> a.gamePrefs().edit().putFloat("codeTextSize", sp).apply());
        codeScroll.setBackgroundColor(0xFF111214);
        LinearLayout.LayoutParams cl = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f);
        cl.topMargin = a.dp(4);
        codePanel.addView(codeScroll, cl);
        codeStatus = new TextView(a);
        codeStatus.setTextSize(12);
        codeStatus.setMaxLines(3);
        codeStatus.setPadding(0, a.dp(4), 0, a.dp(2));
        codePanel.addView(codeStatus);
        // the console: folded by default (more room for the code), a tap on its title opens it
        LinearLayout consoleHead = new LinearLayout(a);
        consoleHead.setOrientation(LinearLayout.HORIZONTAL);
        consoleHead.setGravity(Gravity.CENTER_VERTICAL);
        consoleLabel = chip("");  // looks like a button: it folds and unfolds the console
        consoleLabel.setTextSize(12);
        consoleLabel.setGravity(Gravity.CENTER_VERTICAL | Gravity.START);
        consoleLabel.setOnClickListener(v -> showConsole(consoleScrollHidden()));
        LinearLayout.LayoutParams chl = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        chl.setMargins(0, a.dp(3), a.dp(3), a.dp(3));
        consoleHead.addView(consoleLabel, chl);
        clearChip = chip(Tr.t("Очистить"), keys::clearConsole);  // only with the console open
        consoleHead.addView(clearChip);
        codePanel.addView(consoleHead);
        consoleScroll = new ScrollView(a);
        consoleView = new TextView(a);
        consoleView.setTypeface(Typeface.MONOSPACE);
        consoleView.setTextSize(10);
        consoleView.setTextColor(0xFFB0BEC5);
        consoleView.setTextIsSelectable(true);
        consoleScroll.addView(consoleView);
        codePanel.addView(consoleScroll, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, a.dp(90)));
        keys.onConsole = () -> {
            consoleView.setText(keys.consoleText());
            consoleScroll.post(() -> consoleScroll.fullScroll(View.FOCUS_DOWN));
            consoleTitle();
        };
        showConsole(a.gamePrefs().getBoolean("editorConsoleOpen", false));
        addView(codePanel, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT, Gravity.END));
        addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> {
            if (r - l != or - ol) post(this::placeCodePanel);
        });
    }

    // ---- small parts

    private TextView chip(String text) {
        TextView t = new TextView(a);
        t.setText(text);
        t.setTextSize(13);
        t.setTextColor(Color.WHITE);
        t.setGravity(Gravity.CENTER);
        t.setMinHeight(a.dp(36));
        t.setPadding(a.dp(10), a.dp(4), a.dp(10), a.dp(4));
        android.graphics.drawable.GradientDrawable g = new android.graphics.drawable.GradientDrawable();
        g.setColor(0xE0383A3F);
        g.setCornerRadius(a.dp(6f));
        g.setStroke(a.dp(1), 0xFF5F6368);
        t.setBackground(g);
        return t;
    }

    private TextView chip(String text, Runnable r) {
        TextView t = chip(text);
        t.setOnClickListener(v -> r.run());
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.setMargins(a.dp(3), a.dp(3), a.dp(3), a.dp(3));
        t.setLayoutParams(lp);
        return t;
    }

    /** A labelled field of the key in a row: small title above, the field below. */
    private EditText param(LinearLayout row, String title, boolean number, float weight) {
        LinearLayout cell = new LinearLayout(a);
        cell.setOrientation(LinearLayout.VERTICAL);
        TextView t = new TextView(a);
        t.setText(title);
        t.setTextSize(11);
        t.setTextColor(0xFF9E9E9E);
        cell.addView(t);
        EditText e = new EditText(a);
        e.setTextSize(14);
        e.setTextColor(Color.WHITE);
        e.setSingleLine(true);
        e.setInputType(number ? InputType.TYPE_CLASS_NUMBER : InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        e.setImeOptions(EditorInfo.IME_FLAG_NO_EXTRACT_UI | EditorInfo.IME_FLAG_NO_FULLSCREEN);
        e.setPadding(a.dp(4), a.dp(2), a.dp(4), a.dp(6));
        cell.addView(e);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, weight);
        lp.setMargins(0, 0, a.dp(8), 0);
        row.addView(cell, lp);
        return e;
    }

    private boolean consoleScrollHidden() {
        return consoleScroll.getVisibility() != VISIBLE;
    }

    private void showConsole(boolean on) {
        consoleScroll.setVisibility(on ? VISIBLE : GONE);
        clearChip.setVisibility(on ? VISIBLE : GONE);
        a.gamePrefs().edit().putBoolean("editorConsoleOpen", on).apply();
        consoleTitle();
    }

    private void consoleTitle() {
        String t = keys.consoleText();
        int lines = t.isEmpty() ? 0 : t.split("\n").length;
        boolean folded = consoleScrollHidden();
        consoleLabel.setText((folded ? "▸  " : "▾  ") + Tr.t("Консоль (print, ошибки)") + (lines > 0 ? ": " + lines : "")
                + (folded ? Tr.t(" — развернуть") : Tr.t(" — свернуть")));
    }

    private void tool(String text, Runnable r) {
        bar.addView(chip(text, r));
    }

    private void toast(String s) {
        android.widget.Toast.makeText(a, s, android.widget.Toast.LENGTH_SHORT).show();
    }

    private boolean needSelected() {
        if (selected != null) return true;
        toast(Tr.t("Сначала выбери кнопку: коснись её"));
        return false;
    }

    private void placeBar() {
        View top = (View) barScroll.getTag();
        LayoutParams lp = (LayoutParams) top.getLayoutParams();
        lp.gravity = (barBottom ? Gravity.BOTTOM : Gravity.TOP) | Gravity.END;
        lp.leftMargin = a.dp(80);  // clear of the standard column
        top.setLayoutParams(lp);
    }

    private void placeCodePanel() {
        LayoutParams lp = (LayoutParams) codePanel.getLayoutParams();
        int w = getWidth();
        lp.width = w > getHeight() ? (int) (w * 0.6f) : LayoutParams.MATCH_PARENT;  // landscape: the right 60 %
        codePanel.setLayoutParams(lp);
    }

    // ---- open / close

    boolean shown() {
        return getVisibility() == VISIBLE;
    }

    void open() {
        original = keys.layout != null ? keys.layout.copy() : CustomLayout.load(a);
        work = original.copy();
        if (keys.layout == null) keys.apply(work.copy());
        testing = false;
        selected = null;
        setVisibility(VISIBLE);
        bringToFront();
        a.customKeysForEditor(false);
        rebuild();
        placeBar();
        placeCodePanel();
        keys.onConsole.run();
        info.setText(Tr.t("Перетащи кнопку — сдвинуть; уголок — размер; «Код» — что она делает"));
    }

    private void close() {
        closeCode();
        setVisibility(GONE);
        a.customKeysForEditor(null);
    }

    /** Back: the code panel closes, testing ends, else the editor asks what to do with the changes. */
    void back() {
        if (backTo != null && LIB.equals(codeFor)) {
            backToKey();
            return;
        }
        if (codeFor != null) {
            closeCode();
            return;
        }
        if (testing) {
            test(false);
            return;
        }
        new android.app.AlertDialog.Builder(a)
                .setMessage(Tr.t("Сохранить изменения управления?"))
                .setPositiveButton(Tr.t("Сохранить"), (d, w) -> done())
                .setNegativeButton(Tr.t("Не сохранять"), (d, w) -> cancel())
                .setNeutralButton(Tr.t("Отмена"), null)
                .show();
    }

    private void done() {
        if (codeFor != null) applyCode();
        try {
            work.save();
        } catch (Exception e) {
            toast(Tr.t("Не удалось сохранить: ") + e.getMessage());
            return;
        }
        keys.apply(work.copy());
        toast(Tr.t("Управление сохранено"));
        close();
    }

    private void cancel() {
        keys.apply(original.copy());
        close();
    }

    private void reset() {
        new android.app.AlertDialog.Builder(a)
                .setMessage(Tr.t("Вернуть наше управление по умолчанию? Свои кнопки и правки библиотеки пропадут (после «Готово»)."))
                .setPositiveButton(Tr.t("Вернуть"), (d, w) -> {
                    work = CustomLayout.defaults(a);
                    selected = null;
                    keys.apply(work.copy());
                    rebuild();
                })
                .setNegativeButton(Tr.t("Отмена"), null)
                .show();
    }

    /** Testing: the live keys get the touches (the working copy applied), the editor only shows "Правка". */
    private void test(boolean on) {
        testing = on;
        if (on) {
            closeCode();
            keys.apply(work.copy());
        }
        setBackgroundColor(on ? 0 : 0x99000000);
        setClickable(!on);
        board.setVisibility(on ? GONE : VISIBLE);
        ((View) barScroll.getTag()).setVisibility(on ? GONE : VISIBLE);
        handle.setVisibility(!on && selected != null ? VISIBLE : GONE);
        editBtn.setVisibility(on ? VISIBLE : GONE);
        a.customKeysForEditor(on);
        if (!on) rebuild();
    }

    // ---- the previews

    private void rebuild() {
        board.removeAllViews();
        previews.clear();
        for (CustomLayout.Spec s : work.keys) {
            MarkedKey k = new MarkedKey(a);
            k.setText(s.label);
            k.setContentDescription(s.label);
            k.setGravity(Gravity.CENTER);
            a.paintKeyAs(k, a.style, false);
            MarkedKey live = keys.views.get(s.id);
            if (live != null) {
                k.corner = live.corner;
                k.marks = live.marks;
                k.broken = live.broken;
            }
            final String id = s.id;
            k.setOnTouchListener((v, e) -> moveTouch(id, v, e));
            board.addView(k, new FrameLayout.LayoutParams(a.dp((int) s.w), a.dp((int) s.h)));
            place(k, s);
            previews.put(id, k);
        }
        if (selected != null && work.find(selected) == null) selected = null;
        select(selected);
    }

    private void place(View k, CustomLayout.Spec s) {
        FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) k.getLayoutParams();
        lp.width = a.dp((int) s.w);
        lp.height = a.dp((int) s.h);
        lp.leftMargin = a.dp((int) s.x);
        lp.topMargin = a.dp((int) s.y);
        k.setLayoutParams(lp);
        if (s.id.equals(selected)) placeHandle(s);
    }

    private void placeHandle(CustomLayout.Spec s) {
        LayoutParams lp = (LayoutParams) handle.getLayoutParams();
        lp.gravity = Gravity.TOP | Gravity.START;
        lp.leftMargin = a.dp((int) (s.x + s.w)) - a.dp(14);
        lp.topMargin = a.dp((int) (s.y + s.h)) - a.dp(14);
        handle.setLayoutParams(lp);
    }

    private void select(String id) {
        selected = id;
        for (Map.Entry<String, MarkedKey> e : previews.entrySet()) {
            boolean on = e.getKey().equals(id);
            if (on) {
                android.graphics.drawable.GradientDrawable g = new android.graphics.drawable.GradientDrawable();
                g.setColor(0);
                g.setStroke(a.dp(2), 0xFFFF9F1C);
                g.setCornerRadius(a.dp(4f));
                e.getValue().setForeground(g);
            } else {
                e.getValue().setForeground(null);
            }
        }
        CustomLayout.Spec s = id != null ? work.find(id) : null;
        handle.setVisibility(s != null && !testing ? VISIBLE : GONE);
        if (s != null) {
            placeHandle(s);
            handle.bringToFront();
            String err = keys.errors.get(id);
            info.setText(s.label.replace("\n", " ") + "  (ID " + s.id + ")  " + Math.round(s.w) + "×" + Math.round(s.h) + " dp"
                    + (err != null ? "  ⚠ " + Tr.t("ошибка в коде") : ""));
        }
    }

    private final float[] drag = new float[4];  // finger at the touch (raw), the key's place then (dp)

    private boolean moveTouch(String id, View v, MotionEvent e) {
        CustomLayout.Spec s = work.find(id);
        if (s == null) return true;
        float density = a.getResources().getDisplayMetrics().density;
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                select(id);
                drag[0] = e.getRawX();
                drag[1] = e.getRawY();
                drag[2] = s.x;
                drag[3] = s.y;
                return true;
            case MotionEvent.ACTION_MOVE: {
                float x = drag[2] + (e.getRawX() - drag[0]) / density, y = drag[3] + (e.getRawY() - drag[1]) / density;
                float maxX = getWidth() / density - s.w, maxY = getHeight() / density - s.h;
                s.x = Math.round(Math.max(0, Math.min(x, maxX)) / GRID) * GRID;
                s.y = Math.round(Math.max(0, Math.min(y, maxY)) / GRID) * GRID;
                place(v, s);
                return true;
            }
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                select(id);
                return true;
        }
        return true;
    }

    private boolean resizeTouch(View v, MotionEvent e) {
        CustomLayout.Spec s = selected != null ? work.find(selected) : null;
        if (s == null) return true;
        float density = a.getResources().getDisplayMetrics().density;
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                drag[0] = e.getRawX();
                drag[1] = e.getRawY();
                drag[2] = s.w;
                drag[3] = s.h;
                return true;
            case MotionEvent.ACTION_MOVE:
                s.w = Math.round(Math.max(32, Math.min(drag[2] + (e.getRawX() - drag[0]) / density, 240)));
                s.h = Math.round(Math.max(28, Math.min(drag[3] + (e.getRawY() - drag[1]) / density, 240)));
                MarkedKey k = previews.get(s.id);
                if (k != null) place(k, s);
                return true;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                select(s.id);
                return true;
        }
        return true;
    }

    // ---- keys: add, copy, delete

    private void addKey() {
        String[] names = new String[TEMPLATES.length];
        for (int i = 0; i < names.length; i++) names[i] = Tr.t(TEMPLATES[i][0]);
        new android.app.AlertDialog.Builder(a)
                .setTitle(Tr.t("Новая кнопка"))
                .setItems(names, (d, i) -> {
                    CustomLayout.Spec s = new CustomLayout.Spec();
                    s.label = TEMPLATES[i][1];
                    s.id = work.freeId(s.label.toLowerCase(java.util.Locale.ROOT).replaceAll("[^a-z0-9_]", "").isEmpty() ? "key"
                            : s.label.toLowerCase(java.util.Locale.ROOT).replaceAll("[^a-z0-9_]", ""));
                    s.code = CustomLayout.asset(a, "templates/" + TEMPLATES[i][2] + ".lua");
                    float density = a.getResources().getDisplayMetrics().density;
                    s.w = 56;
                    s.h = 42;
                    s.x = Math.round(getWidth() / density / 2 - s.w / 2);
                    s.y = Math.round(getHeight() / density / 2 - s.h / 2);
                    work.keys.add(s);
                    selected = s.id;
                    keys.apply(work.copy());
                    rebuild();
                })
                .show();
    }

    private void duplicate() {
        CustomLayout.Spec s = work.find(selected).copy();
        s.id = work.freeId(s.id);
        s.x += 12;
        s.y += 12;
        work.keys.add(s);
        selected = s.id;
        keys.apply(work.copy());
        rebuild();
    }

    private void delete() {
        final String id = selected;
        new android.app.AlertDialog.Builder(a)
                .setMessage(Tr.t("Удалить кнопку ") + work.find(id).label.replace("\n", " ") + "?")
                .setPositiveButton(Tr.t("Удалить"), (d, w) -> {
                    work.keys.remove(work.find(id));
                    selected = null;
                    keys.apply(work.copy());
                    rebuild();
                })
                .setNegativeButton(Tr.t("Отмена"), null)
                .show();
    }

    // ---- the code panel

    private void openCode(String id) {
        if (!LIB.equals(id)) backTo = null;
        codeFor = id;
        boolean lib = LIB.equals(id);
        helpChip.setVisibility(lib ? GONE : VISIBLE);
        moreHelpChip.setVisibility(lib ? VISIBLE : GONE);
        backChip.setVisibility(lib && backTo != null ? VISIBLE : GONE);
        if (lib) {
            codeTitle.setText(Tr.t("Библиотека механик (mech.lua)"));
            code.setText(work.libCode(a));
            paramsBox.setVisibility(GONE);
        } else {
            CustomLayout.Spec s = work.find(id);
            codeTitle.setText(Tr.t("Параметры кнопки: ") + s.label.replace("\n", " "));
            code.setText(s.code);
            labelField.setText(s.label.replace("\n", "\\n"));
            idField.setText(s.id);
            widthField.setText(String.valueOf(Math.round(s.w)));
            heightField.setText(String.valueOf(Math.round(s.h)));
            paramsBox.setVisibility(VISIBLE);
        }
        codeScroll.scrollTo(0, 0);
        showStatus();
        placeCodePanel();
        codePanel.setVisibility(VISIBLE);
        codePanel.bringToFront();
        code.requestFocus();
        code.setSelection(0);
    }

    private void closeCode() {
        if (codeFor == null) return;
        codeFor = null;
        backTo = null;
        codePanel.setVisibility(GONE);
        ((InputMethodManager) a.getSystemService(android.content.Context.INPUT_METHOD_SERVICE))
                .hideSoftInputFromWindow(code.getWindowToken(), 0);
    }

    private void showStatus() {
        String err = codeFor == null ? null : LIB.equals(codeFor) ? keys.errors.get("lib") : keys.errors.get(codeFor);
        codeStatus.setTextColor(err != null ? 0xFFFF6E6E : 0xFF7BD88F);
        codeStatus.setText(err != null ? "⚠ " + err : Tr.t("✓ работает"));
    }

    /** The text into the working copy and the live keys rebuilt from it: the change works at once (also in a game). */
    private void applyCode() {
        if (codeFor == null) return;
        String text = code.getText().toString();
        String err = keys.check(LIB.equals(codeFor) ? "mech" : codeFor, text);
        if (err != null) {
            codeStatus.setTextColor(0xFFFF6E6E);
            codeStatus.setText("⚠ " + err);
            return;
        }
        if (LIB.equals(codeFor)) {
            work.lib = text.equals(CustomLayout.asset(a, "mech.lua")) ? null : text;
        } else {
            CustomLayout.Spec s = work.find(codeFor);
            String newId = idField.getText().toString().trim();
            if (!newId.matches("[A-Za-z_][A-Za-z0-9_]*")) {
                toast(Tr.t("ID: латиница, цифры и _, не с цифры"));
                return;
            }
            if (!newId.equals(s.id) && work.find(newId) != null) {
                toast(Tr.t("Такой ID уже есть"));
                return;
            }
            String label = labelField.getText().toString().replace("\\n", "\n");
            s.label = label.trim().isEmpty() ? newId : label;
            s.id = newId;
            try {
                s.w = Math.max(32, Math.min(Integer.parseInt(widthField.getText().toString().trim()), 240));
                s.h = Math.max(28, Math.min(Integer.parseInt(heightField.getText().toString().trim()), 240));
            } catch (NumberFormatException ignored) {
                // the old size stays
            }
            widthField.setText(String.valueOf(Math.round(s.w)));
            heightField.setText(String.valueOf(Math.round(s.h)));
            s.code = text;
            codeFor = selected = s.id;
            codeTitle.setText(Tr.t("Параметры кнопки: ") + s.label.replace("\n", " "));
        }
        keys.apply(work.copy());
        rebuild();
        showStatus();
        for (Map.Entry<String, MarkedKey> e : previews.entrySet()) {  // marks and red frames from the new code
            MarkedKey live = keys.views.get(e.getKey());
            if (live == null) continue;
            e.getValue().corner = live.corner;
            e.getValue().marks = live.marks;
            e.getValue().broken = live.broken;
            e.getValue().invalidate();
        }
    }

    /**
     * "Справка" of a key: the library at the mechanic its code calls (mech.xxx), the key's unapplied text kept for
     * "← К кнопке"; a key with its whole mechanic in its code (the default ones): the list of what it may call.
     */
    private void showMechanic() {
        if (codeFor == null || LIB.equals(codeFor)) return;
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("mech\\.([A-Za-z_]+)").matcher(code.getText());
        String fn = m.find() ? m.group(1) : null;
        if (fn == null) {  // the key's whole mechanic is in its own code: the list of what it may call
            help();
            return;
        }
        draft = new String[] {code.getText().toString(), labelField.getText().toString(), idField.getText().toString(),
                widthField.getText().toString(), heightField.getText().toString()};
        backTo = codeFor;
        openCode(LIB);
        if (fn == null) return;
        int at = code.getText().toString().indexOf("function mech." + fn + "(");
        if (at < 0) return;
        // the comment above the function too
        String t = code.getText().toString();
        int start = at;
        while (start > 0) {
            int prev = t.lastIndexOf('\n', start - 2);
            if (prev < 0 || !t.startsWith("--", prev + 1)) break;
            start = prev + 1;
        }
        final int s = start;
        code.post(() -> {
            code.setSelection(s);
            android.text.Layout l = code.getLayout();
            if (l != null) codeScroll.scrollTo(0, Math.max(0, l.getLineTop(l.getLineForOffset(s)) - a.dp(8)));
        });
    }

    /** From the library back to the key whose "Справка" opened it, with what was typed there. */
    private void backToKey() {
        String id = backTo;
        if (id == null || work.find(id) == null) {
            closeCode();
            return;
        }
        String[] d = draft;
        openCode(id);
        if (d == null) return;
        code.setText(d[0]);
        labelField.setText(d[1]);
        idField.setText(d[2]);
        widthField.setText(d[3]);
        heightField.setText(d[4]);
        draft = null;
    }

    /** The help for writing a key's code (assets controls/help.txt): for people, and to paste into an AI chat. */
    private void help() {
        final String text = CustomLayout.asset(a, "help.txt");
        TextView t = new TextView(a);
        t.setText(text);
        t.setTypeface(Typeface.MONOSPACE);
        t.setTextSize(11);
        t.setTextIsSelectable(true);
        t.setPadding(a.dp(12), a.dp(8), a.dp(12), a.dp(8));
        HorizontalScrollView hs = new HorizontalScrollView(a);
        hs.addView(t);
        ScrollView sv = new ScrollView(a);
        sv.addView(hs);
        android.app.AlertDialog d = new android.app.AlertDialog.Builder(a)
                .setTitle(Tr.t("Справка: функции для кода кнопки"))
                .setView(sv)
                .setNeutralButton(Tr.t("Копировать"), null)
                .setPositiveButton("OK", null)
                .show();
        // copying keeps the help open
        d.getButton(android.app.AlertDialog.BUTTON_NEUTRAL).setOnClickListener(v -> copy(text, Tr.t("Справка скопирована")));
    }

    private void copyCode() {
        copy(code.getText().toString(), LIB.equals(codeFor) ? Tr.t("Библиотека скопирована") : Tr.t("Код скопирован"));
    }

    /** The text into the clipboard (the user's tap only), said on screen. */
    private void copy(String text, String done) {
        android.content.ClipboardManager cm = (android.content.ClipboardManager) a.getSystemService(android.content.Context.CLIPBOARD_SERVICE);
        if (cm == null) return;
        cm.setPrimaryClip(android.content.ClipData.newPlainText("FNative", text));
        toast(done);
    }
}
