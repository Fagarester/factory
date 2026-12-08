package com.factorynative;

import android.graphics.Color;
import android.text.InputType;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;
import java.util.List;

/**
 * The editor of the profile controls (the pencil next to "Кастомное управление"), over the running game: the profile's
 * elements (the live PadViews, inactive while editing) are moved with a finger; "Настроить" opens the element's
 * panel (type, shape, bindings, text, icon, size, the type's own settings), "Стиль" the look of all elements or of
 * the selected one; profiles are chosen, made, copied, renamed and deleted here. "Готово" writes the profile file,
 * "Отмена" brings back the profile as it was when the editor opened.
 */
final class PadEditor extends FrameLayout {
    private final GameActivity a;
    private final PadControls pads;
    private PadProfile work, original;
    private PadView selected;
    private final LinearLayout bar;
    private LinearLayout toolTop;  // the tool bar and the line under it: hidden while a panel is open
    private final FrameLayout barStrip;
    private final TextView info;
    private final ScrollView panelScroll;
    private final LinearLayout panelBox, headBox, subHeadBox, tabStrip, pageBox;  // subHeadBox: a second fixed row (the state tabs)  // the panel: its fixed head (name, Тест, ✕) over the scrolled rows
    private final LinearLayout panel;
    private boolean barBottom;
    // dragging
    private PadView dragged;
    private float downX, downY, startX, startY;
    private boolean moved;


    /** The on-screen gamepad's layout (one file, its controls only), not a profile. */
    private final boolean gamepad;

    PadEditor(GameActivity a, PadControls pads) {
        this(a, pads, false);
    }

    PadEditor(GameActivity a, PadControls pads, boolean gamepad) {
        super(a);
        this.gamepad = gamepad;
        setWillNotDraw(false);  // the grid is drawn under the tools a while after it is chosen
        this.a = a;
        this.pads = pads;
        setClickable(true);  // the game gets nothing while editing
        setVisibility(GONE);

        LinearLayout top = new LinearLayout(a);
        toolTop = top;
        top.setOrientation(LinearLayout.VERTICAL);
        bar = new LinearLayout(a);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        HorizontalScrollView barScroll = new HorizontalScrollView(a);
        barScroll.setHorizontalScrollBarEnabled(false);
        barScroll.addView(bar);
        barStrip = new FrameLayout(a);  // the task bar: the tools on a framed strip
        barStrip.addView(barScroll);
        LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        sp.gravity = Gravity.END;
        top.addView(barStrip, sp);
        info = new TextView(a);
        info.setTextSize(12);
        info.setTextColor(0xFFEEEEEE);
        info.setShadowLayer(a.dp(2f), 0, a.dp(1f), 0xFF000000);
        info.setPadding(a.dp(6), a.dp(2), a.dp(6), a.dp(2));
        top.addView(info);
        // the grid, copy and delete are in the rail at the panel (an element is chosen there)
        iconTool("↶", Tr.t("Шаг назад"), this::undo);
        iconTool("↷", Tr.t("Шаг вперёд"), this::redo);
        iconTool("＋", Tr.t("Элемент"), this::add);
        if (gamepad) tool(Tr.t("Сбросить"), () -> PadDialog.confirm(a, Tr.t("Вернуть стандартную раскладку геймпада (в стиле этого профиля)?"),
                Tr.t("Сбросить"), () -> {
                    String file = work.file, look = work.look;
                    work = GamepadView.bundled(look);
                    work.file = file;
                    rebuild(null);
                    edited();
                }));
        else tool(Tr.t("Профиль ▾"), this::profileMenu);
        if (gamepad) tool(Tr.t("Стиль"), this::styleMenu);
        tool("⇅", () -> {
            barBottom = !barBottom;
            ((LayoutParams) top.getLayoutParams()).gravity = (barBottom ? Gravity.BOTTOM : Gravity.TOP) | Gravity.END;
            top.requestLayout();
        });
        tool(Tr.t("Отмена"), this::cancel);
        tool(Tr.t("Готово"), this::done);
        addView(top, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT, Gravity.TOP | Gravity.END));

        panel = new LinearLayout(a);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setPadding(a.dp(10), a.dp(6), a.dp(10), a.dp(10));
        panelScroll = new ScrollView(a);
        panelScroll.addView(panel);
        panelBox = new LinearLayout(a);
        panelBox.setOrientation(LinearLayout.VERTICAL);
        panelBox.setBackgroundColor(0xF0202124);
        panelBox.setClickable(true);
        panelBox.setVisibility(GONE);
        headBox = new LinearLayout(a);
        headBox.setGravity(Gravity.CENTER_VERTICAL);
        headBox.setPadding(a.dp(10), a.dp(4), a.dp(4), a.dp(2));
        headBox.setBackgroundColor(0xFF2A2B2F);
        panelBox.addView(headBox);
        tabStrip = new LinearLayout(a);  // "Общая / Слои": tabs on the page below, as the gear menu's
        tabStrip.setGravity(Gravity.BOTTOM);
        tabStrip.setVisibility(GONE);
        panelBox.addView(tabStrip);
        pageBox = new LinearLayout(a);
        pageBox.setOrientation(LinearLayout.VERTICAL);
        subHeadBox = new LinearLayout(a);
        subHeadBox.setPadding(a.dp(6), a.dp(4), a.dp(6), a.dp(2));
        subHeadBox.setVisibility(GONE);
        pageBox.addView(subHeadBox);
        pageBox.addView(panelScroll, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));
        panelBox.addView(pageBox, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));
        addView(panelBox, new LayoutParams(a.dp(330), LayoutParams.MATCH_PARENT, Gravity.TOP | Gravity.START));
        // the rail stuck to the panel's side: back, forward, delete, add, copy, the grid
        rail = new LinearLayout(a);
        rail.setOrientation(LinearLayout.VERTICAL);
        rail.setPadding(a.dp(3), a.dp(3), a.dp(3), a.dp(3));
        rail.setVisibility(GONE);
        rail.setClickable(true);  // a touch between its tools is not a tap on the empty screen
        // ☑ held: pick several; ▦ the grid shown, ■ a black background (switches: pressed while on)
        pickBtn = railTool("☑", Tr.t("Выбрать несколько (держать)"), () -> { });
        pickBtn.setOnClickListener(null);
        pickBtn.setOnTouchListener(this::pickTouch);
        gridBtn = railTool("▦", Tr.t("Показать сетку"), () -> {
            gridPinned = !gridPinned;
            choiceLook(gridBtn, gridPinned);
            invalidate();
        });
        railTool("⊞", Tr.t("Плотность сетки"), this::gridMenu);
        darkBtn = railTool("■", Tr.t("Чёрный фон"), () -> {
            blackBg = !blackBg;
            choiceLook(darkBtn, blackBg);
            pads.backdrop(blackBg);
        });
        railTool("↶", Tr.t("Шаг назад"), this::undo);
        railTool("↷", Tr.t("Шаг вперёд"), this::redo);
        TextView bin = binChip(() -> { if (needSelected()) delete(); });
        railHint(bin, Tr.t("Удалить"));
        rail.addView(bin, railSize());
        railTool("＋", Tr.t("Элемент"), this::add);
        railTool("⧉", Tr.t("Копия"), () -> { if (needSelected()) duplicate(); });
        addView(rail, new LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT, Gravity.TOP | Gravity.START));
        // each frame the rail follows the panel: its place, shown and hidden with it
        getViewTreeObserver().addOnPreDrawListener(() -> {
            syncRail();
            return true;
        });
    }

    // ---- the grid the elements move on: its step a part of the screen width (pref "padGrid", per mille; 0 free)

    private static final int[] GRID = {0, 25, 50, 100, 200, 400};  // 1/10000 of the width: free, 0.25 … 4 %
    private long gridShownUntil;

    private int gridSetting() {
        return a.getSharedPreferences("game", android.content.Context.MODE_PRIVATE).getInt("padGrid", 100);
    }

    /** The grid's step in pixels for the screen width w (0: free, pixel by pixel). */
    private float gridStep(float w) {
        int g = gridSetting();
        return g <= 0 ? 0 : Math.max(1, w * g / 10000f);
    }

    private String gridName(int g) {
        if (g <= 0) return Tr.t("Свободно (без сетки)");
        String pct = g % 100 == 0 ? String.valueOf(g / 100) : String.valueOf(g / 100f).replace('.', ',');
        return Tr.t("Шаг") + " " + pct + " %" + (g == 100 ? "  (" + Tr.t("обычная") + ")" : "");
    }

    private void gridMenu() {
        String[] names = new String[GRID.length];
        int cur = -1;
        for (int i = 0; i < GRID.length; i++) {
            names[i] = gridName(GRID[i]);
            if (GRID[i] == gridSetting()) cur = i;
        }
        PadDialog.list(a, Tr.t("Плотность сетки"), names, cur, i -> {
            a.getSharedPreferences("game", android.content.Context.MODE_PRIVATE).edit().putInt("padGrid", GRID[i]).apply();
            gridShownUntil = android.os.SystemClock.uptimeMillis() + 2000;  // shown for 2 s, then it fades
            invalidate();
        });
    }

    @Override
    protected void onDraw(android.graphics.Canvas c) {
        super.onDraw(c);
        long left = gridPinned ? 1000 : gridShownUntil - android.os.SystemClock.uptimeMillis();  // pinned: shown while on
        if (left <= 0) return;
        float w = getWidth(), h = getHeight(), step = gridStep(w);
        android.graphics.Paint p = new android.graphics.Paint();
        float fade = Math.min(1f, left / 400f);  // the last 0.4 s fade out
        if (step <= 0) {  // free: no lines, a word in the middle
            p.setAntiAlias(true);
            p.setColor((Math.round(220 * fade) << 24) | 0xFFFFFF);
            p.setTextSize(a.dp(16f));
            p.setTextAlign(android.graphics.Paint.Align.CENTER);
            p.setShadowLayer(a.dp(2f), 0, a.dp(1f), 0xFF000000);
            c.drawText(Tr.t("Свободно: без сетки"), w / 2, h / 2, p);
        } else {
            while (step < a.dp(3f)) step *= 2;  // a very fine grid: every second line, still readable
            p.setStrokeWidth(Math.max(1, a.dp(0.6f)));
            for (int i = 0; i * step <= w; i++) {
                boolean major = i % 5 == 0;
                p.setColor((Math.round((major ? 150 : 70) * fade) << 24) | 0xFF9F1C);
                c.drawLine(i * step, 0, i * step, h, p);
            }
            for (int i = 0; i * step <= h; i++) {
                boolean major = i % 5 == 0;
                p.setColor((Math.round((major ? 150 : 70) * fade) << 24) | 0xFF9F1C);
                c.drawLine(0, i * step, w, i * step, p);
            }
        }
        postInvalidateOnAnimation();
    }

    boolean shown() {
        return getVisibility() == VISIBLE;
    }

    void open() {
        // the tool bar in the gear menu's look now (the theme may have changed since)
        for (int i = 0; i < bar.getChildCount(); i++) if (bar.getChildAt(i) instanceof TextView) {
            TextView t = (TextView) bar.getChildAt(i);
            CharSequence text = t.getText();
            buttonLook(t);
            t.setText(text);
        }
        frameLook();
        original = pads.profile.copy();
        work = pads.profile.copy();
        for (PadProfile.Element x : work.elements)  // a transport element of 0.347 had no parts yet
            if (x.type.equals("VEHICLE")) {
                vehicleParts(x);
                break;
            }
        pads.editing = true;
        pads.apply(work);
        resetHistory();
        if (gamepad) a.gamepadForEditor(true);
        else a.padsForEditor(true);
        select(null);
        closePanel();
        setBackgroundColor(0x1A000000);  // barely dimmed: colours and glows show as in the game
        setVisibility(VISIBLE);
        bringToFront();
    }

    /** The back key: the panel closes, else the editor as "Отмена" would. */
    void back() {
        if (panelBox.getVisibility() == VISIBLE) closePanel();
        else cancel();
    }

    private void close() {
        endMulti();
        panelPlaced = false;
        java.util.Arrays.fill(place, Float.NaN);
        gridPinned = false;
        blackBg = false;
        pads.backdrop(false);
        select(null);
        closePanel();
        pads.editing = false;
        setVisibility(GONE);
        if (gamepad) a.gamepadForEditor(false);
        else a.padsForEditor(null);
    }

    private void cancel() {
        select(null);
        pads.editing = false;
        pads.apply(original);
        close();
    }

    private void done() {
        work.userModified = true;
        try {
            work.save();
            if (!gamepad) PadControls.choose(a, work.file);
            select(null);
            pads.editing = false;
            pads.apply(work);
            close();
        } catch (Exception e) {
            toast(Tr.t("Не записано: ") + e.getMessage());
        }
    }

    // ---- elements: pick, move

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN: {
                nodeDrag = null;
                if (nodeAt(e.getRawX(), e.getRawY())) {  // a button of an own menu: chosen (its panel at once), moved after
                    if (panelBox.getVisibility() != VISIBLE) openPanel();
                    return true;
                }
                dragged = at(e.getRawX(), e.getRawY());
                select(dragged);
                // an element: its panel at once; the empty screen: the panel closes (the tool bar comes back)
                if (dragged != null && panelBox.getVisibility() != VISIBLE) openPanel();
                if (dragged == null) closePanel();
                if (dragged != null) {
                    downX = e.getRawX();
                    downY = e.getRawY();
                    startX = dragged.e.x;
                    startY = dragged.e.y;
                    moved = false;
                }
                return true;
            }
            case MotionEvent.ACTION_MOVE: {
                if (nodeDrag != null) {  // a button of an own menu moves on half steps from its parent
                    float k = Math.max(1e-3f, selected.unit());
                    float ddx = (e.getRawX() - downX) / k, ddy = (e.getRawY() - downY) / k;
                    if (!moved && Math.abs(ddx) + Math.abs(ddy) < 0.5f) return true;
                    moved = true;
                    hideForDrag();
                    nodeDrag.dx = Math.round((startX + ddx) * 2) / 2f;
                    nodeDrag.dy = Math.round((startY + ddy) * 2) / 2f;
                    selected.invalidate();
                    return true;
                }
                if (dragged == null) return true;
                View parent = (View) dragged.getParent();
                float w = parent.getWidth(), h = parent.getHeight(), step = gridStep(w);
                float dx = e.getRawX() - downX, dy = e.getRawY() - downY;
                if (!moved && Math.abs(dx) + Math.abs(dy) < a.dp(4)) return true;
                moved = true;
                hideForDrag();
                float cx = startX * w + dx, cy = startY * h + dy;
                if (step > 0) {  // on the grid
                    cx = Math.round(cx / step) * step;
                    cy = Math.round(cy / step) * step;
                }
                dragged.e.x = Math.max(0, Math.min(1, cx / w));
                dragged.e.y = Math.max(0, Math.min(1, cy / h));
                pads.place();
                showInfo();
                return true;
            }
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                if (moved && (dragged != null || nodeDrag != null)) edited();  // a move is a step of the history
                dragged = null;
                if (hiddenForDrag) {  // let go: the panel shows again
                    hiddenForDrag = false;
                    panelBox.setVisibility(VISIBLE);
                }
                return true;
        }
        return true;
    }

    private boolean hiddenForDrag;

    /** While an element is moved its panel is out of the way (not closed: it shows again when the finger lets go). */
    private void hideForDrag() {
        if (hiddenForDrag || panelBox.getVisibility() != VISIBLE) return;
        hiddenForDrag = true;
        panelBox.setVisibility(INVISIBLE);
    }

    /** The topmost element under the raw screen point (its whole box: also the transparent part of a round one). */
    private PadView at(float rx, float ry) {
        int[] loc = new int[2];
        for (int i = pads.views.size() - 1; i >= 0; i--) {
            PadView v = pads.views.get(i);
            v.getLocationOnScreen(loc);
            if (rx >= loc[0] && rx < loc[0] + v.getWidth() && ry >= loc[1] && ry < loc[1] + v.getHeight()) return v;
        }
        return null;
    }

    // the chosen button of an own menu (its panel is a button's), and the one the finger moves
    private PadProfile.Node selNode, nodeDrag;

    /** A button of an own menu under the raw point: chosen (its own menu chosen too), true; else false. */
    private boolean nodeAt(float rx, float ry) {
        int[] loc = new int[2];
        for (int i = pads.views.size() - 1; i >= 0; i--) {
            PadView v = pads.views.get(i);
            if (!v.e.type.equals("CUSTOM_MENU")) continue;
            v.getLocationOnScreen(loc);
            PadProfile.Node n = v.nodeAt(rx - loc[0], ry - loc[1]);
            if (n == null) continue;
            select(v);
            selNode = n;
            v.markedNode = n;
            nodeDrag = n;
            downX = rx;
            downY = ry;
            startX = n.dx;
            startY = n.dy;
            moved = false;
            v.invalidate();
            showInfo();
            if (panelBox.getVisibility() == VISIBLE) openPanel();
            return true;
        }
        return false;
    }

    private void select(PadView v) {
        if (!picking) endMulti();
        if (selected != null && selected != v) selected.setTest(false);
        if (selected != null) selected.showPanel = false;
        if (selected != null) {
            selected.marked = false;
            selected.markedNode = null;
            selected.invalidate();
        }
        selNode = null;
        selected = v;
        if (v != null) {
            v.marked = true;
            v.invalidate();
        }
        showInfo();
        if (panelBox.getVisibility() == VISIBLE && panelIsElement) {
            if (v != null) openPanel();
            else closePanel();
        }
    }

    private void showInfo() {
        if (picking || multi.size() >= 2) {
            info.setText(work.name + " — " + Tr.t("выбрано: ") + multi.size());
            return;
        }
        if (selected == null) {
            info.setText(work.name + " — " + Tr.t("коснись элемента, чтобы выбрать; веди, чтобы двигать"));
            return;
        }
        PadProfile.Element e = selected.e;
        info.setText(work.name + " — " + typeName(e.type) + "  x " + Math.round(e.x * 100) + "%  y " + Math.round(e.y * 100)
                + "%  ×" + String.format(java.util.Locale.ROOT, "%.2f", e.scale));
    }

    private boolean needSelected() {
        if (selected != null) return true;
        toast(Tr.t("Сначала выбери элемент"));
        return false;
    }

    private void rebuild(PadProfile.Element keep) {
        endMulti();
        pads.apply(work);
        edited();
        selected = null;
        for (PadView v : pads.views) if (v.e == keep) select(v);
        if (keep == null) select(null);
    }

    private void add() {
        if (gamepad) {  // the gamepad's controls: a button (its label as on a gamepad) or a stick
            String[] vals = new String[PadBinding.GAMEPAD.length];
            for (int i = 0; i < vals.length; i++) vals[i] = "GAMEPAD_" + PadBinding.GAMEPAD[i];
            pick(Tr.t("Новый элемент"), vals, PadBinding::label, b -> {
                PadProfile.Element e;
                if (PadBinding.padStick(b) >= 0) {
                    e = PadProfile.Element.of("STICK");
                    e.bindings = new String[] {b, PadBinding.NONE, PadBinding.NONE, PadBinding.NONE};
                    e.stickShown = true;
                } else {
                    e = PadProfile.Element.of("BUTTON");
                    e.bindings[0] = b;
                    e.text = PadBinding.label(b);
                }
                FactorioPad.fresh(e, work.look);  // in the layout's look
                work.elements.add(e);
                rebuild(e);
                openPanel();
            });
            return;
        }
        String[] names = new String[PadProfile.NEW_TYPES.length];
        for (int i = 0; i < names.length; i++) names[i] = typeName(PadProfile.NEW_TYPES[i]);
        PadDialog.list(a, Tr.t("Новый элемент"), names, -1, i -> {
            PadProfile.Element e = PadProfile.Element.of(PadProfile.NEW_TYPES[i]);
            FactorioPad.fresh(e, work.look);  // every new element in the profile's look
            work.elements.add(e);
            if (e.type.equals("VEHICLE")) vehicleParts(e);
            rebuild(e);
            openPanel();
        });
    }

    private void duplicate() {
        PadProfile.Element e = selected.e.copy();
        e.x = Math.min(1, e.x + 0.04f);
        e.y = Math.min(1, e.y + 0.04f);
        work.elements.add(e);
        rebuild(e);
    }

    private void delete() {
        work.elements.remove(selected.e);
        if (selected.e.type.equals("VEHICLE")) dropVehicleParts();
        rebuild(null);
    }

    /** The transport element's parts for its way now, made if the profile has none yet (the keys: a train's too). */
    private void vehicleParts(PadProfile.Element ve) {
        boolean keys = false, stick = false;
        for (PadProfile.Element x : work.elements) {
            keys |= "KEYS".equals(x.vehiclePart);
            stick |= "STICK".equals(x.vehiclePart);
        }
        List<PadProfile.Element> made = new java.util.ArrayList<>();
        if (!keys) made.addAll(PadProfile.Element.vehicleKeys());
        if (!stick && ve.drive.equals("STICK")) made.add(PadProfile.Element.vehicleStick());
        for (PadProfile.Element x : made) FactorioPad.fresh(x, work.look);
        work.elements.addAll(made);
    }

    /** No transport element left: its parts go too. */
    private void dropVehicleParts() {
        for (PadProfile.Element x : work.elements) if (x.type.equals("VEHICLE")) return;
        work.elements.removeIf(x -> x.vehiclePart != null);
    }

    // ---- the element's panel

    private boolean panelIsElement;
    private boolean handleShown;  // the drawer's panel shows the handle's slider

    private void closePanel() {
        if (selected != null) {
            selected.showPanel = false;
            selected.invalidate();
        }
        panelBox.setVisibility(GONE);
        panel.removeAllViews();
        toolTop.setVisibility(VISIBLE);  // the panel closed: the tool bar back
    }

    private String panelTitle;
    // the panel window moved by its title: where the finger took it, where the window was; whether it was moved by hand
    private float grabX, grabY, winX, winY;
    private boolean panelPlaced;

    /**
     * The panel window's top-left as parts of the screen, one place per orientation (they may lie past the edges);
     * NaN: not placed yet (on the side away from the chosen element; portrait: at the bottom).
     */
    private final float[] place = {Float.NaN, Float.NaN, Float.NaN, Float.NaN};  // landscape x, y; portrait x, y
    private boolean startLeft;

    private boolean portrait() {
        return getHeight() > getWidth();
    }

    /** The panel window at its place: portrait half the height, landscape the whole height; anywhere. */
    private void placePanel() {
        int w = getWidth(), h = getHeight();
        if (w <= 0 || h <= 0) return;
        LayoutParams lp = (LayoutParams) panelBox.getLayoutParams();
        boolean port = portrait();
        int pw = Math.min(a.dp(330), w), ph = port ? h / 2 : h;
        if (lp.width != pw || lp.height != ph) {
            lp.width = pw;
            lp.height = ph;
            panelBox.setLayoutParams(lp);
        }
        int k = port ? 2 : 0;
        if (Float.isNaN(place[k])) {
            place[k] = startLeft ? 0 : (w - pw) / (float) w;
            place[k + 1] = (h - ph) / (float) h;
        }
        panelBox.setX(keepX(place[k] * w, pw));
        panelBox.setY(keepY(place[k + 1] * h));
    }

    // a strip of the window stays on the screen, its title never goes above the top (something to take it by)
    private float keepX(float x, float pw) {
        float keep = a.dp(60f);
        return Math.max(keep - pw, Math.min(getWidth() - keep, x));
    }

    private float keepY(float y) {
        return Math.max(0, Math.min(getHeight() - a.dp(48f), y));
    }

    /** Moves the panel window after the finger on its title, anywhere (past the edges too). */
    private boolean dragPanel(View v, MotionEvent e) {
        float w = getWidth(), h = getHeight(), pw = panelBox.getWidth();
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                grabX = e.getRawX();
                grabY = e.getRawY();
                winX = panelBox.getX();
                winY = panelBox.getY();
                return true;
            case MotionEvent.ACTION_MOVE:
                moveWindow(e.getRawX(), e.getRawY());
                return true;
            default:
                return true;
        }
    }

    /** The window after a finger at (rawX, rawY) that took it at (grabX, grabY) when it was at (winX, winY). */
    private void moveWindow(float rawX, float rawY) {
        float w = getWidth(), h = getHeight(), pw = panelBox.getWidth();
        float x = keepX(winX + rawX - grabX, pw), y = keepY(winY + rawY - grabY);
        panelBox.setX(x);
        panelBox.setY(y);
        int k = portrait() ? 2 : 0;
        place[k] = x / w;
        place[k + 1] = y / h;
        panelPlaced = true;
    }

    // ---- several elements at once: while ☑ is held, a second finger picks elements (or moves the window by its title);
    //      let go with two or more picked, they share one look (reset to the kind's defaults first), set together

    private final java.util.LinkedHashSet<PadView> multi = new java.util.LinkedHashSet<>();
    private boolean picking;
    private int pickPointer = -1, dragPointer = -1;
    private float pickX, pickY;  // where the finger on ☑ came down; it slides the window once it moves 8 dp
    private boolean pickSlides;
    private TextView titleView;

    private boolean pickTouch(View b, MotionEvent ev) {
        int i = ev.getActionIndex(), id = ev.getPointerId(i);
        switch (ev.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                endMulti();
                picking = true;
                pickPointer = id;
                pickX = ev.getRawX();
                pickY = ev.getRawY();
                pickSlides = false;
                if (selected != null) multi.add(selected);
                choiceLook(pickBtn, true);
                toast(Tr.t("Держи ☑ и касайся других элементов"));
                return true;
            case MotionEvent.ACTION_POINTER_DOWN: {
                float rx = ev.getRawX(i), ry = ev.getRawY(i);
                if (onTitle(rx, ry)) {  // the window moved by this finger
                    dragPointer = id;
                    grabX = rx;
                    grabY = ry;
                    winX = panelBox.getX();
                    winY = panelBox.getY();
                    return true;
                }
                PadView t = at(rx, ry);
                if (t != null) togglePick(t);
                return true;
            }
            case MotionEvent.ACTION_MOVE: {
                int k = dragPointer >= 0 ? ev.findPointerIndex(dragPointer) : -1;
                if (k >= 0) {
                    moveWindow(ev.getRawX(k), ev.getRawY(k));
                    return true;
                }
                // the finger on ☑ itself slides: the window goes with it (the other finger keeps picking)
                int own = ev.findPointerIndex(pickPointer);
                if (own >= 0) {
                    float rx = ev.getRawX(own), ry = ev.getRawY(own);
                    if (!pickSlides && Math.abs(rx - pickX) + Math.abs(ry - pickY) > a.dp(8f)) {
                        pickSlides = true;
                        grabX = rx;
                        grabY = ry;
                        winX = panelBox.getX();
                        winY = panelBox.getY();
                    }
                    if (pickSlides) moveWindow(rx, ry);
                }
                return true;
            }
            case MotionEvent.ACTION_POINTER_UP:
                if (id == dragPointer) dragPointer = -1;
                else if (id == pickPointer) finishPick((TextView) b);
                return true;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                dragPointer = -1;
                if (picking) finishPick((TextView) b);
                return true;
        }
        return true;
    }

    private boolean onTitle(float rx, float ry) {
        if (titleView == null || titleView.getParent() == null) return false;
        int[] at = new int[2];
        titleView.getLocationOnScreen(at);
        return rx >= at[0] && rx < at[0] + titleView.getWidth() && ry >= at[1] && ry < at[1] + titleView.getHeight();
    }

    private void togglePick(PadView t) {
        PadView first = multi.isEmpty() ? null : multi.iterator().next();
        if (first != null && !first.e.type.equals(t.e.type)) {
            toast(Tr.t("Только элементы одного вида: ") + typeName(first.e.type));
            return;
        }
        if (multi.contains(t) && t != first) {
            multi.remove(t);
            t.marked = false;
        } else {
            multi.add(t);
            t.marked = true;
        }
        t.invalidate();
        showInfo();
    }

    private void finishPick(TextView b) {
        picking = false;
        pickPointer = -1;
        if (multi.size() >= 2) startMulti();
        else {
            PadView one = multi.isEmpty() ? null : multi.iterator().next();
            multi.clear();
            if (one != null) select(one);
        }
        choiceLook(pickBtn, multi.size() >= 2);
    }

    /** The picked ones: their look reset to their kind's defaults and shared, size and visibility to 100 %. */
    private void startMulti() {
        PadView first = multi.iterator().next();
        PadProfile.Look shared = PadProfile.Element.of(first.e.type).look;
        for (PadView v : multi) {
            v.e.look = shared;
            v.e.scale = 1f;
            v.e.opacity = 1f;
            v.seen(1f);
            v.marked = true;
            v.invalidate();
        }
        selected = first;
        selNode = null;
        changed(first.e);
        showInfo();
        openPanel();
    }

    /** Back to one element: each picked one gets its own copy of the shared look. */
    private void endMulti() {
        if (multi.size() >= 2) {
            PadView first = multi.iterator().next();
            for (PadView v : multi) {
                if (v != first) v.e.look = copyLook(v.e.type, v.e.look);
                v.marked = v == selected;
                v.invalidate();
            }
        }
        multi.clear();
    }

    private static PadProfile.Look copyLook(String type, PadProfile.Look l) {
        try {
            PadProfile.Element t = PadProfile.Element.of(type);
            t.look = l;
            return PadFormat.readElement(PadFormat.writeElement(t)).look;
        } catch (org.json.JSONException e) {
            throw new IllegalStateException(e);
        }
    }

    /** The panel of the picked elements: "Общая" their size and visibility, "Слои" their shared look. */
    private void multiPanel() {
        PadProfile.Element e = selected.e;
        startPanel(Tr.t("Выбрано: ") + multi.size(), true);
        if (PadProfile.LOOKS.contains(e.type) && panelTab == 1) {
            lookSection(e);
            return;
        }
        note(Tr.t("Вид («Слои»), размер и видимость — общие для всех выбранных; клавиши, надписи и значки у каждого свои. "
                + "Касание по одному элементу — снова по одному."));
        header(Tr.t("Размер и видимость"));
        slider(Tr.t("Общий размер, %"), 25, 300, Math.round(e.scale * 100), v -> {
            for (PadView m : multi) m.e.scale = v / 100f;
            changed(e);
        });
        slider(Tr.t("Общая видимость, %"), 10, 100, Math.round(e.opacity * 100), v -> {
            for (PadView m : multi) {
                m.e.opacity = v / 100f;
                m.seen(m.e.opacity);
            }
            edited();
        });
    }

    // ---- the history (↶ ↷): the profile as its file after each step; a run of quick changes (a slider) is one step

    private final java.util.ArrayDeque<String> undoStack = new java.util.ArrayDeque<>(), redoStack = new java.util.ArrayDeque<>();
    private String committed;  // the state the history knows now
    private final Runnable commit = () -> {
        String now = stateNow();
        if (now == null) return;
        if (committed != null && !now.equals(committed)) {
            undoStack.push(committed);
            while (undoStack.size() > 60) undoStack.removeLast();
            redoStack.clear();
        }
        committed = now;
    };

    private String stateNow() {
        try {
            return work.json();
        } catch (org.json.JSONException e) {
            return null;
        }
    }

    private void resetHistory() {
        removeCallbacks(commit);
        undoStack.clear();
        redoStack.clear();
        committed = stateNow();
    }

    /** Something changed: a step of the history once the changes rest for 0.4 s. */
    private void edited() {
        removeCallbacks(commit);
        postDelayed(commit, 400);
    }

    private void undo() {
        removeCallbacks(commit);
        commit.run();
        if (undoStack.isEmpty()) {
            toast(Tr.t("Назад некуда"));
            return;
        }
        redoStack.push(committed);
        restore(undoStack.pop());
    }

    private void redo() {
        removeCallbacks(commit);
        commit.run();
        if (redoStack.isEmpty()) {
            toast(Tr.t("Вперёд некуда"));
            return;
        }
        undoStack.push(committed);
        restore(redoStack.pop());
    }

    /** The profile as a step of the history had it (the chosen element is let go, the panel closes). */
    private void restore(String state) {
        try {
            PadProfile p = PadProfile.parse(state);
            p.file = work.file;
            // the same element stays chosen (by its place in the profile) and its panel open, if it is still there
            int at = selected != null ? work.elements.indexOf(selected.e) : -1;
            boolean open = panelBox.getVisibility() == VISIBLE;
            endMulti();
            picking = false;
            selected = null;
            selNode = null;
            work = p;
            pads.apply(work);
            committed = state;
            PadView again = null;
            if (at >= 0 && at < work.elements.size())
                for (PadView v : pads.views) if (v.e == work.elements.get(at)) again = v;
            if (again != null) {
                select(again);  // an open panel shows it again (same tab, same scroll)
                if (open && panelBox.getVisibility() != VISIBLE) openPanel();
            } else closePanel();
            showInfo();
        } catch (Exception e) {
            toast(Tr.t("Шаг не восстановлен: ") + e.getMessage());
        }
    }

    @Override
    protected void onSizeChanged(int w, int h, int ow, int oh) {
        super.onSizeChanged(w, h, ow, oh);
        post(this::placePanel);  // the screen turned: the same place across, the whole height again
    }
    private boolean gridPinned, blackBg;  // the panel head's switches: the grid shown, a black background

    private int panelTab;  // a button's panel: 0 "Общая", 1 "Слои"
    private PadView testView;
    private final Runnable testUp = () -> {
        if (testView != null) testView.setTest(testView == selected && tabPressed());  // back to what the tab shows
        testView = null;
    };

    /** Whether the panel shows the pressed state ("Слои" → "При нажатии"). */
    private boolean tabPressed() {
        return panelTab == 1 && layerTab == 1;
    }

    private void startPanel(String title, boolean element) {
        panelIsElement = element;
        String key = title + (element ? "/" + panelTab + "/" + layerTab : "");  // another tab: from the top
        int keep = key.equals(panelTitle) && panelBox.getVisibility() == VISIBLE ? panelScroll.getScrollY() : 0;
        panelTitle = key;
        panel.removeAllViews();
        panelScroll.post(() -> panelScroll.scrollTo(0, keep));
        LinearLayout head = headBox;
        head.removeAllViews();
        subHeadBox.removeAllViews();
        subHeadBox.setVisibility(GONE);
        tabStrip.removeAllViews();
        tabStrip.setVisibility(GONE);
        frameLook();
        panel.post(() -> {  // once the rows are made (this panel's maker runs on): the gear menu's look
            themeRows(panel);
            themeRows(headBox);
        });
        TextView t = new TextView(a);
        t.setText(title);
        t.setSingleLine(true);
        t.setEllipsize(android.text.TextUtils.TruncateAt.END);
        t.setTextSize(16);  // the panel's title: a heading
        t.setTextColor(Color.WHITE);
        if (a.skinned()) t.setTypeface(a.skin.bold);
        head.addView(t, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        t.setMinHeight(a.dp(40));
        t.setGravity(Gravity.CENTER_VERTICAL);
        t.setOnTouchListener(this::dragPanel);  // the title is the window's handle
        titleView = t;
        boolean looks = element && selected != null && (PadProfile.LOOKS.contains(selected.e.type) || selNode != null);
        if (looks) {
            // the panel's tabs: "Общая" (what the button does, its text, icon, size) and "Слои" (its look)
            // a radial menu: its middle button's look and its ring's buttons' one look, each a tab
            boolean radial = selNode == null && selected.e.type.equals("RADIAL_MENU");
            String[] tabNames = radial ? new String[] {Tr.t("Общая"), Tr.t("Слои: центр"), Tr.t("Слои: кнопки")}
                    : new String[] {Tr.t("Общая"), Tr.t("Слои")};
            if (panelTab >= tabNames.length) panelTab = tabNames.length - 1;
            for (int k = 0; k < tabNames.length; k++) {
                final int tab = k;
                TextView c = chip(tabNames[k], () -> {
                    panelTab = tab;
                    openPanel();
                });
                tabLook(c, k == panelTab);
                LinearLayout.LayoutParams tp = new LinearLayout.LayoutParams(0, a.dp(k == panelTab ? 40 : 36), 1f);
                tp.setMargins(k == 0 ? 0 : a.dp(2), 0, 0, 0);  // tabs side by side, a little gap; the chosen one taller
                tabStrip.addView(c, tp);
            }
            tabStrip.setVisibility(VISIBLE);
        }
        if (looks) {
            TextView test = chip(Tr.t("Тест"), () -> { });
            test.setOnClickListener(null);
            final PadView tv = selected;
            test.setOnTouchListener((v, ev) -> {  // held: pressed; a tap: pressed for half a second
                switch (ev.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        removeCallbacks(testUp);
                        testView = tv;
                        // the opposite of what the tab shows: "При нажатии" plays it backwards (let go, then pressed again)
                        tv.setTest(!tabPressed());
                        v.setAlpha(0.6f);
                        return true;
                    case MotionEvent.ACTION_UP:
                    case MotionEvent.ACTION_CANCEL:
                        v.setAlpha(1f);
                        long held = ev.getEventTime() - ev.getDownTime();
                        postDelayed(testUp, held < 400 ? 500 - held : 0);
                        return true;
                }
                return true;
            });
            head.addView(test);
        }
        TextView x = new TextView(a);
        x.setText("✕");
        x.setTextSize(20);
        x.setTextColor(Color.WHITE);
        x.setGravity(Gravity.CENTER);
        x.setOnClickListener(v -> closePanel());
        if (a.skinned()) {  // the game's close mark, as the gear menu's
            x.setText("");
            x.setBackground(a.skin.frameButton());
            android.graphics.drawable.Drawable ci = a.skin.closeIcon();
            if (ci != null) {
                ci.setBounds(0, 0, a.dp(20), a.dp(20));
                x.setCompoundDrawables(ci, null, null, null);
                x.setPadding(a.dp(10), 0, 0, 0);
            } else x.setText("✕");
            x.setTag("tab");
        }
        head.addView(x, new LinearLayout.LayoutParams(a.dp(40), a.dp(40)));
        // the panel stays clear of the selected element: on the left if the element is on the right
        // the whole screen high, its rows scroll; until it is moved by hand, on the side away from the element
        if (!panelPlaced) {  // not moved yet: on the side away from the chosen element
            startLeft = selected != null && element && selected.e.x > 0.55f;
            java.util.Arrays.fill(place, Float.NaN);
        }
        placePanel();
        panelBox.setVisibility(VISIBLE);
        toolTop.setVisibility(GONE);  // the panel open: the tool bar out of the way of the elements
    }

    private void openPanel() {
        if (selected == null) return;
        reopen = this::openPanel;
        PadProfile.Element e = selected.e;
        if (multi.size() >= 2) {
            multiPanel();
            return;
        }
        if (selNode != null) {
            nodePanel(e, selNode);
            return;
        }
        startPanel(typeName(e.type), true);
        boolean looks = PadProfile.LOOKS.contains(e.type);
        selected.setTest(looks && tabPressed());  // "При нажатии" shows it pressed
        selected.showPanel = false;
        if (looks && panelTab == 2 && e.type.equals("RADIAL_MENU")) {
            lookSection(e, sectorLook(e));
            panel.addView(chip(Tr.t("Обычные сектора (без своего вида кнопок)"), () -> {  // back to the plain pie / bubbles
                e.sectorLook = null;
                changed(e);
                panelTab = 0;
                openPanel();
            }));
            return;
        }
        if (looks && panelTab == 1) {
            lookSection(e);
            return;
        }
        if (gamepad && e.type.equals("STICK")) {  // the gamepad's stick: which of the two, its zone
            choice(Tr.t("Стик"), PadBinding.label(e.binding(0)), () -> pick(Tr.t("Стик"),
                    new String[] {"GAMEPAD_LSTICK", "GAMEPAD_RSTICK"}, PadBinding::label, v -> {
                        e.bindings = new String[] {v, PadBinding.NONE, PadBinding.NONE, PadBinding.NONE};
                        changed(e);
                        openPanel();
                    }));
            check(Tr.t("Показывать стик"), e.stickShown, v -> e.stickShown = v);
            check(Tr.t("Режим следования (центр тянется за пальцем)"), e.stickFollow, v -> e.stickFollow = v);
            header(Tr.t("Зона стика"));
            note(Tr.t("Касание в зоне ставит стик под палец, им и управляешь."));
            slider(Tr.t("Ширина зоны, % экрана"), 5, 100, Math.round(e.zoneW * 100), v -> {
                e.zoneW = v / 100f;
                changed(e);
            });
            slider(Tr.t("Высота зоны, % экрана"), 5, 100, Math.round(e.zoneH * 100), v -> {
                e.zoneH = v / 100f;
                changed(e);
            });
            return;
        }
        if (!gamepad) choice(Tr.t("Вид"), typeName(e.type), () -> pick(Tr.t("Вид"), PadProfile.NEW_TYPES, this::typeName, t -> {
            if (t.equals(e.type)) return;
            PadProfile.Element n = PadProfile.Element.of(t);
            FactorioPad.fresh(n, work.look);
            n.x = e.x;
            n.y = e.y;
            n.scale = e.scale;
            n.opacity = e.opacity;
            n.style = e.style;
            work.elements.set(work.elements.indexOf(e), n);
            if (e.type.equals("VEHICLE")) dropVehicleParts();
            if (n.type.equals("VEHICLE")) vehicleParts(n);
            rebuild(n);
            openPanel();
        }));
        switch (e.type) {
            case "BUTTON":
                if (e.vehiclePart != null) note(Tr.t("Кнопка «Транспорта»: в игре видна только в машине, танке и поезде."));
                hotkeys(e);
                check(Tr.t("Залипание (касание — нажать, ещё касание — отпустить)"), e.toggle, v -> e.toggle = v);
                if (!gamepad) check(Tr.t("Пока держишь — палец двигает мышь"), e.mouseMoveMode, v -> e.mouseMoveMode = v);
                break;
            case "VEHICLE":
                note(Tr.t("В машине, танке и поезде включает езду, как «Кнопки транспорта» у минимального управления; стики "
                        + "профиля на это время прячутся. В игре сам элемент не виден."));
                choice(Tr.t("Машина и танк"), driveName(e.drive), () -> pick(Tr.t("Машина и танк"), PadProfile.DRIVES,
                        this::driveName, d -> {
                            if (d.equals(e.drive)) return;
                            e.drive = d;
                            if (d.equals("FINGER")) {  // the circle where the game keeps the car: the screen's middle
                                e.x = 0.5f;
                                e.y = 0.5f;
                            }
                            vehicleParts(e);
                            rebuild(e);
                            openPanel();
                        }));
                note(e.drive.equals("FINGER") ? Tr.t("Круг — этот элемент: коснись в нём и тяни наружу — машина едет за "
                        + "пальцем, вперёд или задом. Размер круга — ниже.")
                        : e.drive.equals("STICK") ? Tr.t("Стик транспорта — отдельный элемент на экране (выбери его): "
                        + "машина едет туда, куда стик. Настраивается как стик.")
                        : Tr.t("Четыре кнопки транспорта — отдельные элементы на экране (▲▼◀▶): выбери кнопку — "
                        + "вид, размер, клавиши как у кнопки."));
                note(Tr.t("Поезд — всегда кнопками (их видно в редакторе при «Кнопки»). Части транспорта видны в игре "
                        + "только в транспорте."));
                break;
            case "STICK":
                if (e.vehiclePart == null) {
                    stickRows(e);
                    break;
                }
                note(Tr.t("Стик «Транспорта»: в игре виден только в машине и танке, машина едет туда, куда стик."));
                check(Tr.t("Показывать стик (в покое — в середине зоны)"), e.stickShown, v -> e.stickShown = v);
                stickZone(e);
                break;
            case "D_PAD":
            case "TRACKPAD":
                stickRows(e);
                break;
            case "RANGE_BUTTON":
                choice(Tr.t("Клавиши"), rangeName(e.range), () -> pick(Tr.t("Клавиши"), PadProfile.RANGES, this::rangeName, r -> {
                    e.range = r;
                    changed(e);
                }));
                slider(Tr.t("Видно клавиш"), 2, 10, e.bindings.length, v -> {
                    e.bindings = new String[v];
                    java.util.Arrays.fill(e.bindings, PadBinding.NONE);
                    changed(e);
                });
                check(Tr.t("Вертикально"), e.orientation == 1, v -> e.orientation = v ? 1 : 0);
                note(Tr.t("Веди по ряду — листать; касание — клавиша; удержание — держать клавишу."));
                break;
            case "SCROLL_WHEEL":
                note(Tr.t("Лента: веди пальцем. Высокая лента крутится вверх-вниз, широкая — влево-вправо (вкладка «Слои»)."));
                bindingRow(e, 0, Tr.t("Шаг вверх"));
                bindingRow(e, 1, Tr.t("Шаг вниз"));
                break;
            case "RADIAL_MENU":
                choice(Tr.t("Открытие"), triggerName(e.trigger), () -> pick(Tr.t("Открытие"), PadProfile.TRIGGERS, this::triggerName, t -> {
                    e.trigger = t;
                    changed(e);
                }));
                choice(Tr.t("Вид меню"), e.radialStyle.equals("PIE") ? Tr.t("Сектора") : Tr.t("Пузыри"), () -> pick(Tr.t("Вид меню"),
                        PadProfile.RADIAL_STYLES, s -> s.equals("PIE") ? Tr.t("Сектора") : Tr.t("Пузыри"), s -> {
                            e.radialStyle = s;
                            changed(e);
                        }));
                if (e.radialParts == 1) {
                    String[] counts = new String[11];
                    for (int k = 0; k < counts.length; k++) counts[k] = String.valueOf(k + 2);
                    choice(Tr.t("Кнопок"), String.valueOf(e.radialPartCounts[0]), () -> pick(Tr.t("Кнопок"), counts, n -> n, n -> {
                        e.radialPartCounts = new int[] {Integer.parseInt(n)};
                        e.fitRadialBindings();
                        changed(e);
                        openPanel();
                    }));
                } else note(Tr.t("Меню из нескольких частей (из Factory): число кнопок меняется только там."));
                slider(Tr.t("Поворот, °"), 0, 359, Math.round(((e.radialAngle % 360) + 360) % 360), v -> {
                    e.radialAngle = v;
                    changed(e);
                });
                slider(Tr.t("Отступ, %"), 50, 250, Math.round(e.radialDistance * 100), v -> {
                    e.radialDistance = v / 100f;
                    changed(e);
                });
                for (int i = 0; i < e.bindings.length; i++) {  // a key, or (🎒) a slot, a shortcut, a side menu button
                    itemRows(e, i, Tr.t("Кнопка") + " " + (i + 1));
                    final int k = i;
                    if (k < 32) check(Tr.t("Показывать"), (e.radialHidden & (1 << k)) == 0, v -> {  // hidden: its place stays
                        if (v) e.radialHidden &= ~(1 << k);
                        else e.radialHidden |= 1 << k;
                    });
                }
                note(Tr.t("🎒 — слот быстрой панели игры (на кнопке его предмет, серый, если его нет в инвентаре) или ярлык игры."));
                break;
            case "SIDE_DRAWER": {
                String[] sides = {"0", "1", "2", "3"};
                choice(Tr.t("Край экрана"), sideName(String.valueOf(e.drawerSide)), () -> pick(Tr.t("Край экрана"), sides, this::sideName, v -> {
                    e.drawerSide = Integer.parseInt(v);
                    changed(e);
                    openPanel();
                }));
                // the handle along the edge, where the panel is longer than it (a row at the top or bottom, a column
                // at a side, a grid wide or high enough); else it stays in the middle
                handleShown = selected.handleRoom > 1;
                if (handleShown) slider(Tr.t("Ручка вдоль края, % (0 — середина)"), -100, 100, Math.round(e.handleAt * 100), v -> {
                    e.handleAt = v / 100f;
                    changed(e);
                });
                else note(Tr.t("Ручку можно сдвинуть, когда шторка вдоль края длиннее ручки: сверху и снизу — строкой, "
                        + "сбоку — столбцом (или сеткой пошире)."));
                choice(Tr.t("Раскладка"), layoutName(e.drawerLayout), () -> pick(Tr.t("Раскладка"), PadProfile.DRAWER_LAYOUTS,
                        this::layoutName, v -> {
                            e.drawerLayout = v;
                            changed(e);
                            openPanel();
                        }));
                if (e.drawerLayout.equals("GRID")) slider(Tr.t("Столбцов"), 1, 6, e.gridColumns, v -> {
                    e.gridColumns = v;
                    e.gridByRows = false;
                    changed(e);
                    boolean room = selected.handleRoom > 1;
                    if (room != handleShown) panel.post(this::openPanel);  // the handle's slider comes or goes
                });
                String[] counts = new String[12];
                for (int k = 0; k < counts.length; k++) counts[k] = String.valueOf(k + 1);
                choice(Tr.t("Кнопок"), String.valueOf(e.bindings.length), () -> pick(Tr.t("Кнопок"), counts, n -> n, n -> {
                    int k = Integer.parseInt(n);
                    String[] nb = java.util.Arrays.copyOf(e.bindings, k);
                    for (int j = e.bindings.length; j < k; j++) nb[j] = PadBinding.NONE;
                    e.bindings = nb;
                    changed(e);
                    openPanel();
                }));
                check(Tr.t("Закрывать после нажатия"), e.autoClose, v -> e.autoClose = v);
                note(Tr.t("Ручка у края открывает и закрывает шторку. Двигай шторку вдоль края."));
                for (int i = 0; i < e.bindings.length; i++) itemRows(e, i, Tr.t("Кнопка") + " " + (i + 1));  // as a button
                break;
            }
            case "CUSTOM_MENU":
                choice(Tr.t("Открытие"), triggerName(e.trigger), () -> pick(Tr.t("Открытие"), PadProfile.TRIGGERS, this::triggerName, t -> {
                    e.trigger = t;
                    changed(e);
                    openPanel();
                }));
                check(Tr.t("Закрывать после нажатия"), e.autoClose, v -> e.autoClose = v);
                if (e.trigger.equals("HOLD")) {
                    check(Tr.t("Корень — тоже кнопка (касание — клавиша, удержание — меню)"), e.rootAsButton, v -> e.rootAsButton = v);
                    if (e.rootAsButton) bindingRow(e, 0, Tr.t("Клавиша корня"));
                }
                nodeList(e, null, e.nodes);
                break;
            default:
                break;
        }
        if (e.type.equals("BUTTON") || e.type.equals("RADIAL_MENU") || e.type.equals("TRACKPAD") || e.type.equals("CUSTOM_MENU"))
            faceLabel(e);
        if (e.type.equals("BUTTON") || e.type.equals("CUSTOM_MENU")) {
            textColour(e);
            header(Tr.t("Размер и видимость"));
            slider(Tr.t("Общий размер, %"), 25, 300, Math.round(e.scale * 100), v -> {
                e.scale = v / 100f;
                changed(e);
                showInfo();
            });
            slider(Tr.t("Общая видимость, %"), 10, 100, Math.round(e.opacity * 100), v -> {
                e.opacity = v / 100f;
                selected.seen(e.opacity);
            });
            return;  // size and visibility are in the form section
        }
        sizeAndVisibility(e);
    }

    /** A face's text and icon: an element's, or a button's of an own menu. */
    private void faceLabel(PadProfile.Element f) {
        text(Tr.t("Надпись (пусто — по клавишам)"), f.text, v -> {
            f.text = v;
            changed(f);
        });
        choice(Tr.t("Значок"), f.iconId == 0 ? Tr.t("нет") : PadIcons.isSign(f.iconId) ? Tr.t("Знак ") + signName(f.iconId) + " (№ " + f.iconId + ")" : "№ " + f.iconId, () -> pickIcon(f.iconId, id -> {
            f.iconId = id;
            changed(f);
            openPanel();
        }));
        if (f.iconId > 0 && !PadIcons.isSign(f.iconId)) {
            // shown as it draws now: the own choice, else the old rule (coloured items as they are, the rest tinted)
            boolean on = f.style.iconFilter != null ? f.style.iconFilter : !pads.icons.keepsColors(f.iconId);
            check(Tr.t("Фильтр значка (в цвет надписи)"), on, v -> f.style.iconFilter = v);
            if (on) slider(Tr.t("Сила фильтра, % (0 — оригинал, 100 — цвет надписи)"), 0, 100, Math.round(f.iconTint * 100), v -> {
                f.iconTint = v / 100f;
                changed(f);
            });
            slider(Tr.t("Пикселизация, % (0 — нет)"), 0, 100, Math.round(f.iconPixel * 100), v -> {
                f.iconPixel = v / 100f;
                changed(f);
            });
        }
        // the turn of the icon (and the text): bound to the button's turn, plus its own
        check(Tr.t("Значок привязан к кнопке (вращается вместе с ней)"), f.iconBound, v -> f.iconBound = v);
        slider(Tr.t("Поворот значка, ° (минус — против часовой)"), -360, 360, Math.round(Math.max(-360, Math.min(360, f.iconRotation))), v -> {
            f.iconRotation = v;
            changed(f);
        });
        slider(Tr.t("Размер значка, %"), 30, 200, Math.round(f.iconScale * 100), v -> {
            f.iconScale = v / 100f;
            changed(f);
        });
    }

    private void textColour(PadProfile.Element f) {
        PadProfile.Style ps = PadProfile.Style.resolve(work.style, f.style);
        colorRowA(Tr.t("Цвет надписи и значка"), ps.contentColor, ps.contentAlpha, c -> f.style.contentColor = c,
                v -> f.style.contentAlpha = v);
    }

    private void sizeAndVisibility(PadProfile.Element e) {
        slider(Tr.t("Размер, %"), 25, 300, Math.round(e.scale * 100), v -> {
            e.scale = v / 100f;
            changed(e);
            showInfo();
        });
        slider(Tr.t("Видимость, %"), 10, 100, Math.round(e.opacity * 100), v -> {
            e.opacity = v / 100f;
            selected.seen(e.opacity);
        });
    }

    // ---- the look of a button (PadProfile.Look): two state tabs, "До нажатия" and "При нажатии", set alike

    /** The state the "Слои" tab sets: 0 at rest, 1 pressed; and its part: 0 the shape, 1 the background shape. */
    private int layerTab, partTab;

    private void lookSection(PadProfile.Element e) {
        lookSection(e, e.look);
    }

    /** "Слои: кнопки" of a radial menu: the ring's buttons' one look (made the first time, as the bubbles were). */
    private PadProfile.Look sectorLook(PadProfile.Element e) {
        if (e.sectorLook == null) {
            PadProfile.Look l = new PadProfile.Look();
            l.base = 1.6f;
            l.rest.corner = 1f;
            l.rest.color = 0x000000;
            l.rest.alpha = 0.45f;
            l.pressed = PadProfile.Look.pressedOf(l.rest);
            l.pressed.color = 0xFFFFFF;
            l.pressed.alpha = 0.6f;
            e.sectorLook = l;
        }
        return e.sectorLook;
    }

    private void lookSection(PadProfile.Element e, PadProfile.Look l) {
        // the state tabs, fixed under the head (as "Общая / Слои"); the rows below scroll
        String[] names = stateNames(e.type), parts = partNames(e.type);
        for (int k = 0; k < 2; k++) {
            final int tab = k;
            TextView c = chip(names[k], () -> {
                layerTab = tab;
                openPanel();
            });
            choiceLook(c, k == layerTab);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
            lp.setMargins(a.dp(3), a.dp(3), a.dp(3), a.dp(3));
            subHeadBox.addView(c, lp);
        }
        subHeadBox.setVisibility(VISIBLE);
        slider(Tr.t("Время перехода, мс"), 30, 1000, l.morphMs, v -> l.morphMs = v);
        // the parts of the state: the button's shape and the background shape behind it (they scroll with the rows)
        segment(new String[] {"0", "1"}, parts, String.valueOf(partTab),
                v -> partTab = Integer.parseInt(v));
        boolean bgPart = partTab == 1;
        PadProfile.Layer y = bgPart ? (layerTab == 0 ? l.bgRest : l.bgPressed) : (layerTab == 0 ? l.rest : l.pressed);
        // the drawer's panel: it always fits the drawer (no turn, aspect, size); seen only with a fill, a line or a glow
        boolean drawerPanel = bgPart && e.type.equals("SIDE_DRAWER");
        if (selected != null && selected.e == e) {
            selected.showPanel = drawerPanel;
            selected.invalidate();
        }
        if (bgPart && y.alpha <= 0 && y.alpha2 <= 0 && !y.line && !y.neon && y.fx.equals("NONE"))
            note("⚠ " + Tr.t("Сейчас эта часть прозрачная — её не видно. Задай «Заливку» или включи «Контур» в разделе «Цвет» ниже,")
                    + " " + Tr.t("тогда станет видно и форму."));
        if (drawerPanel && layerTab == 1) note(Tr.t("«При нажатии» — вид панели, пока держишь кнопку шторки."));
        if (bgPart && !drawerPanel) panel.addView(chip("⧉ " + Tr.t("Взять форму") + " «" + parts[0] + "»", () -> {  // the button's corners, turn and aspect
            PadProfile.Layer f = layerTab == 0 ? l.rest : l.pressed;
            y.corner = f.corner;
            y.rotation = f.rotation;
            y.aspect = f.aspect;
            changed(e);
            openPanel();
        }));

        slider(Tr.t("Скругление, % (100 — круг)"), 0, 100, Math.round(y.corner * 100), v -> {
            y.corner = v / 100f;
            changed(e);
        });
        if (!drawerPanel) {
            // −720 … 720: a press turns from one state's angle to the other's all the way (360 = a whole turn)
            slider(Tr.t("Поворот, ° (минус — против часовой)"), -720, 720, Math.round(Math.max(-720, Math.min(720, y.rotation))), v -> {
                y.rotation = v;
                changed(e);
            });
            // −100 … 100: flat (wide, low) … stretched (narrow, high); 0 = as wide as high
            slider(Tr.t("Сплюснуть ↔ растянуть"), -100, 100, Math.round((float) (-Math.log(y.aspect) / Math.log(2) * 50)), v -> {
                y.aspect = (float) Math.pow(2, -v / 50.0);
                changed(e);
            });
            slider(Tr.t("Размер, %"), 25, 250, Math.round(y.scale * 100), v -> {
                y.scale = v / 100f;
                changed(e);
            });
        }

        header(Tr.t("Цвет"));
        panel.addView(title(Tr.t("Заливка")));
        segment(new String[] {"SOLID", "GRAD"}, new String[] {Tr.t("Цвет"), Tr.t("Градиент")}, y.fillGrad ? "GRAD" : "SOLID", v -> {
            if (v.equals("GRAD") && !y.fillGrad) {  // the first time: from the fill's colour to its clear self
                y.color2 = y.color;
                y.alpha2 = 0;
                if (y.alpha == 0) y.alpha = 1;
            }
            y.fillGrad = v.equals("GRAD");
            changed(e);
        });
        if (y.fillGrad) {
            colorRowA(Tr.t("Центр"), y.color, y.alpha, c -> y.color = c, v -> y.alpha = v);
            colorRowA(Tr.t("Край"), y.color2, y.alpha2, c -> y.color2 = c, v -> y.alpha2 = v);
            // how far each colour reaches solid: the centre outwards, the edge inwards; the blend is what is left between
            slider(Tr.t("Центр, % (сплошной от центра наружу)"), 0, 100, Math.round(y.gradIn * 100), v -> {
                y.gradIn = v / 100f;
                changed(e);
            });
            slider(Tr.t("Край, % (сплошной от края внутрь)"), 0, 100, Math.round(y.gradOut * 100), v -> {
                y.gradOut = v / 100f;
                changed(e);
            });
        } else colorRowA(Tr.t("Цвет заливки"), y.color, y.alpha, c -> y.color = c, v -> y.alpha = v);
        check(Tr.t("Контур"), y.line, v -> y.line = v);
        if (y.line) {
            // a line of the profile's colour (lineColor -1, files before 0.228) shows that colour; a pick makes it its own
            PadProfile.Style ps = PadProfile.Style.resolve(work.style, e.style);
            int lc = y.lineColor >= 0 ? y.lineColor : ps.outlineColor;
            float la = y.lineColor >= 0 ? y.lineAlpha : ps.outlineAlpha;
            colorRowA(Tr.t("Цвет контура"), lc, la, c -> y.lineColor = c, v -> y.lineAlpha = v);
        }

        header(Tr.t("Неон и эффект"));
        layerSection(e, y);

        panel.addView(chip("⧉ " + (layerTab == 0 ? Tr.t("Скопировать в «При нажатии»") : Tr.t("Скопировать в «До нажатия»")), () -> {
            PadProfile.Layer c = PadProfile.Look.cloneOf(y);
            if (bgPart) {
                if (layerTab == 0) l.bgPressed = c;
                else l.bgRest = c;
            } else if (layerTab == 0) l.pressed = c;
            else l.rest = c;
            changed(e);
            toast(Tr.t("Скопировано"));
        }));
    }

    private void layerSection(PadProfile.Element e, PadProfile.Layer y) {
        check(Tr.t("Неон"), y.neon, v -> y.neon = v);
        if (y.neon) {
            colorRow(Tr.t("Цвет неона"), y.neonColor, c -> {
                y.neonColor = c;
                changed(e);
            });
            slider(Tr.t("Сила неона, %"), 5, 100, Math.round(y.neonSize * 100), v -> {
                y.neonSize = v / 100f;
                changed(e);
            });
            segment(new String[] {"UNDER", "OVER"}, new String[] {Tr.t("Под фигурой"), Tr.t("Поверх")}, y.neonOver ? "OVER" : "UNDER", v -> {
                y.neonOver = v.equals("OVER");
                changed(e);
            });
        }
        panel.addView(title(Tr.t("Эффект")));
        segment(new String[] {"NONE", "BLOOM", "GRADIENT_L"}, new String[] {Tr.t("Нет"), Tr.t("Блум"), Tr.t("Градиент")}, y.fx, v -> {
            y.fx = v;
            changed(e);
        });
        segment(new String[] {"GRADIENT_R", "BEVEL", "INSET"}, new String[] {Tr.t("Круговой"), Tr.t("Рамка"), Tr.t("Вдавленная")}, y.fx, v -> {
            y.fx = v;
            changed(e);
        });
        if (y.fx.equals("BEVEL") || y.fx.equals("INSET")) note(Tr.t("Рамка как у кнопок игры: светлый верх, тень по краям "
                + "и снизу; вдавленная — как нажатая кнопка."));
        if (!y.fx.equals("NONE")) {
            slider(Tr.t("Сила эффекта, %"), 0, 100, Math.round(y.fxStrength * 100), v -> {
                y.fxStrength = v / 100f;
                changed(e);
            });
            if (y.fx.equals("BEVEL") || y.fx.equals("INSET")) slider(Tr.t("Ширина рамки, %"), 0, 100, Math.round(y.fxSize * 100), v -> {
                y.fxSize = v / 100f;
                changed(e);
            });
            if (!y.fx.equals("BEVEL") && !y.fx.equals("INSET")) colorRow(y.fx.equals("BLOOM") ? Tr.t("Цвет свечения") : Tr.t("Второй цвет градиента"), y.fxColor, c -> {
                y.fxColor = c;
                changed(e);
            });
        }
    }

    /** The two states of a kind's look, as its tabs say them. */
    private static String[] stateNames(String type) {
        switch (type) {
            case "STICK": return new String[] {Tr.t("В центре"), Tr.t("Отклонён")};
            case "SCROLL_WHEEL": return new String[] {Tr.t("Без касания"), Tr.t("При касании")};
            default: return new String[] {Tr.t("До нажатия"), Tr.t("При нажатии")};
        }
    }

    /** The two parts of a kind's look: its form and the background. */
    private static String[] partNames(String type) {
        switch (type) {
            case "STICK": return new String[] {Tr.t("Ручка"), Tr.t("Окружность")};
            case "SCROLL_WHEEL": return new String[] {Tr.t("Лента"), Tr.t("Фон")};
            case "SIDE_DRAWER": return new String[] {Tr.t("Кнопки"), Tr.t("Панель")};
            default: return new String[] {Tr.t("Форма"), Tr.t("Фон формы")};
        }
    }

    /** A bold line between the panel's parts. */
    private void header(String s) {
        TextView t = new TextView(a);
        t.setText(s);
        t.setTextSize(15);  // a heading: the game's caption colour in the Factorio theme
        t.setTextColor(0xFFFF9F1C);
        t.setPadding(0, a.dp(12), 0, a.dp(2));
        panel.addView(t);
    }

    /** One choice of a few, as a row of chips (the chosen one lit); a choice makes the panel again. */
    private void segment(String[] values, String[] names, String current, Got<String> got) {
        LinearLayout row = new LinearLayout(a);
        for (int i = 0; i < values.length; i++) {
            final String v = values[i];
            TextView c = chip(names[i], () -> {
                got.got(v);
                if (reopen != null) reopen.run();
            });
            choiceLook(c, v.equals(current));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
            lp.setMargins(a.dp(3), a.dp(3), a.dp(3), a.dp(3));  // apart: each a button of its own
            row.addView(c, lp);
        }
        panel.addView(row);
    }

    private void changed(PadProfile.Element e) {
        pads.place();
        for (PadView v : pads.views) v.invalidate();
        edited();
    }

    private void redraw() {
        for (PadView v : pads.views) v.invalidate();
    }

    // ---- profiles

    /**
     * The profiles: a row each — its name (a tap: this profile; a long press: a new name), ⤴ export, ⧉ a copy, the bin;
     * at the bottom right "Импорт" and "＋" (a new empty one). The one in the editor is lit.
     */
    private void profileMenu() {
        PadDialog w = new PadDialog(a, Tr.t("Профили"));
        Runnable[] fill = new Runnable[1];
        fill[0] = () -> {
            LinearLayout list = new LinearLayout(a);
            list.setOrientation(LinearLayout.VERTICAL);
            list.setBackground(PadLook.page(a));
            list.setPadding(a.dp(4), a.dp(4), a.dp(4), a.dp(4));
            for (PadProfile p : PadProfile.list()) {
                LinearLayout row = new LinearLayout(a);
                row.setGravity(Gravity.CENTER_VERTICAL);
                boolean current = p.file.equals(work.file);
                TextView name = chip(current ? work.name : p.name, () -> {
                    if (!current) switchTo(p);
                    w.dismiss();
                });
                name.setGravity(Gravity.CENTER_VERTICAL | Gravity.START);
                PadLook.choice(a, name, current);
                name.setOnLongClickListener(v -> {  // a new name
                    PadDialog.ask(a, Tr.t("Имя профиля"), current ? work.name : p.name, n -> {
                        if (n.trim().isEmpty()) return;
                        if (current) {
                            work.name = n.trim();
                            showInfo();
                        } else {
                            p.name = n.trim();
                            try {
                                p.save();
                            } catch (Exception e) {
                                toast(Tr.t("Не записано: ") + e.getMessage());
                            }
                        }
                        fill[0].run();
                    });
                    return true;
                });
                LinearLayout.LayoutParams np = new LinearLayout.LayoutParams(0, a.dp(40), 1f);
                np.setMargins(a.dp(2), a.dp(2), a.dp(2), a.dp(2));
                row.addView(name, np);
                TextView copy = chip("⧉", () -> {
                    PadProfile c = (current ? work : p).copy();
                    c.name = c.name + " " + Tr.t("(копия)");
                    c.file = PadProfile.freeFile();
                    c.userModified = true;
                    try {
                        c.save();
                    } catch (Exception e) {
                        toast(Tr.t("Не записано: ") + e.getMessage());
                    }
                    fill[0].run();
                });
                copy.setContentDescription(Tr.t("Копия"));
                TextView out = chip("⤴", () -> exportProfile(current ? work : p));
                out.setContentDescription(Tr.t("Экспорт"));
                out.setOnLongClickListener(v -> {
                    toast(Tr.t("Экспорт в Download/FNative-profiles"));
                    return true;
                });
                row.addView(out, square());
                row.addView(copy, square());
                TextView bin = binChip(() -> PadDialog.confirm(a, Tr.t("Удалить профиль «") + p.name + "»?", Tr.t("Удалить"), () -> {
                    if (!new java.io.File(PadProfile.dir(), p.file).delete()) toast(Tr.t("Не удалён"));
                    else PadProfile.forget(a, p.file);  // a bundled one is not brought back by the next list
                    List<PadProfile> rest = PadProfile.list();
                    if (rest.isEmpty()) {  // never none: the bundled one comes back
                        PadProfile.installBundled(a, true);
                        rest = PadProfile.list();
                    }
                    if (current && !rest.isEmpty()) switchTo(rest.get(0));
                    fill[0].run();
                }));
                row.addView(bin, square());
                list.addView(row);
            }
            w.content(list);
            PadLook.rows(a, list);
        };
        fill[0].run();
        w.button(Tr.t("Стиль"), this::styleMenu);
        w.button(Tr.t("Импорт"), this::importProfile);
        w.button("＋", () -> {  // a new empty profile, open in the editor
            PadProfile n = new PadProfile();
            n.name = Tr.t("Новый профиль");
            n.file = PadProfile.freeFile();
            saveNew(n);
        });
        w.show();
    }

    static String lookName(String look) {
        switch (look) {
            case "ORANGE": return Tr.t("Оранжевый");
            case "GLASS": return Tr.t("Стекло");
            default: return "Factorio";
        }
    }

    /** The whole profile in one of the looks (FactorioPad): colours, lines, effects; the forms stay. «Отмена» undoes. */
    private void styleMenu() {
        int now = java.util.Arrays.asList(FactorioPad.LOOKS).indexOf(work.look);
        String[] names = new String[FactorioPad.LOOKS.length];
        for (int i = 0; i < names.length; i++) names[i] = lookName(FactorioPad.LOOKS[i]);
        PadDialog.list(a, Tr.t("Стиль всех элементов (цвета, контуры, эффекты; формы и места остаются)"), names, now, i -> {
            FactorioPad.profile(work, FactorioPad.LOOKS[i]);
            rebuild(selected != null ? selected.e : null);
        });
    }

    // ---- export and import: .fnp files in Download (FNative-profiles, or Download itself for files from elsewhere)

    private static java.io.File shareDir() {
        return new java.io.File(android.os.Environment.getExternalStoragePublicDirectory(android.os.Environment.DIRECTORY_DOWNLOADS),
                "FNative-profiles");
    }

    /** A profile (the one in the editor: with its unsaved changes) as Download/FNative-profiles/<name>.fnp. */
    private void exportProfile(PadProfile which) {
        java.io.File d = shareDir();
        if (!d.isDirectory() && !d.mkdirs()) {
            toast(Tr.t("Нет папки ") + d);
            return;
        }
        String base = which.name.replaceAll("[\\\\/:*?\"<>|]", "_").trim();
        if (base.isEmpty()) base = "profile";
        java.io.File f = new java.io.File(d, base + PadProfile.EXT);
        for (int i = 2; f.exists(); i++) f = new java.io.File(d, base + " (" + i + ")" + PadProfile.EXT);
        try {
            PadProfile c = which.copy();
            c.userModified = false;
            java.nio.file.Files.write(f.toPath(), c.json().getBytes("UTF-8"));
            android.widget.Toast.makeText(a, Tr.t("Сохранено: ") + "Download/FNative-profiles/" + f.getName(),
                    android.widget.Toast.LENGTH_LONG).show();
        } catch (Exception e) {
            toast(Tr.t("Не записано: ") + e.getMessage());
        }
    }

    /** A .fnp from Download (or its FNative-profiles) added as a new profile; the ones there are not touched. */
    private void importProfile() {
        List<java.io.File> files = new java.util.ArrayList<>();
        java.io.File dl = android.os.Environment.getExternalStoragePublicDirectory(android.os.Environment.DIRECTORY_DOWNLOADS);
        for (java.io.File d : new java.io.File[] {shareDir(), dl}) {
            java.io.File[] fs = d.listFiles((dd, n) -> n.endsWith(PadProfile.EXT));
            if (fs != null) files.addAll(java.util.Arrays.asList(fs));
        }
        files.sort((x, y) -> Long.compare(y.lastModified(), x.lastModified()));  // the newest first
        if (files.isEmpty()) {
            android.widget.Toast.makeText(a, Tr.t("Нет файлов .fnp: положи профиль в Download или Download/FNative-profiles"),
                    android.widget.Toast.LENGTH_LONG).show();
            return;
        }
        // a row per file: the profile's name, under it where the file lies (Download/…)
        PadDialog w = new PadDialog(a, Tr.t("Импорт профиля"));
        LinearLayout box = new LinearLayout(a);
        box.setOrientation(LinearLayout.VERTICAL);
        TextView where = new TextView(a);
        where.setText(Tr.t("Ищу файлы .fnp в Download и Download/FNative-profiles, новые сверху."));
        where.setTextSize(12);
        where.setPadding(a.dp(4), 0, a.dp(4), a.dp(6));
        box.addView(where);
        LinearLayout list = new LinearLayout(a);
        list.setOrientation(LinearLayout.VERTICAL);
        list.setBackground(PadLook.page(a));
        list.setPadding(a.dp(4), a.dp(4), a.dp(4), a.dp(4));
        String root = dl.getParentFile() != null ? dl.getParentFile().getPath() + "/" : "";
        for (java.io.File f : files) {
            // the file's whole name up to ".fnp" (two exports of one profile differ only there), under it the folder
            String n = f.getName(), dir = f.getParent() != null ? f.getParent() + "/" : "";
            String name = n.substring(0, n.length() - PadProfile.EXT.length());
            String path = dir.startsWith(root) ? dir.substring(root.length()) : dir;
            LinearLayout row = new LinearLayout(a);
            row.setOrientation(LinearLayout.VERTICAL);
            row.setTag("tab");
            row.setBackground(a.skinned() ? a.skin.button() : a.background(a.style, false, false, false));
            row.setPadding(a.dp(12), a.dp(6), a.dp(12), a.dp(6));
            row.setClickable(true);
            TextView top = new TextView(a), under = new TextView(a);
            top.setText(name);
            top.setTextSize(15);
            under.setText(path);
            under.setTextSize(12);
            for (TextView t : new TextView[] {top, under}) {
                t.setTag("tab");
                if (a.skinned()) {
                    t.setTypeface(t == top ? a.skin.semibold : a.skin.regular);
                    t.setTextColor(t == top ? 0xFF000000 : 0xFF3C3C3C);
                    t.setShadowLayer(0, 0, 0, 0);
                } else {
                    a.styleText(t, a.style, a.style.text, true);
                    if (t == under) t.setAlpha(0.75f);
                }
                row.addView(t);
            }
            row.setOnClickListener(v -> {
                w.dismiss();
                try {
                    PadProfile pr = PadProfile.parse(PadProfile.read(f));
                    pr.file = PadProfile.freeFile();
                    pr.userModified = true;
                    pr.save();
                    toast(Tr.t("Добавлен профиль ") + pr.name);
                } catch (Exception e) {
                    toast(Tr.t("Не профиль FNative: ") + f.getName());
                }
                profileMenu();
            });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT);
            lp.setMargins(0, a.dp(2), 0, a.dp(2));
            row.setMinimumHeight(a.dp(48));
            row.setGravity(Gravity.CENTER_VERTICAL);
            list.addView(row, lp);
        }
        box.addView(list);
        w.content(box).button(Tr.t("Отмена"), null).show();
    }

    /** A square tool beside a row (copy, bin). */
    private LinearLayout.LayoutParams square() {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(a.dp(44), a.dp(40));
        lp.setMargins(a.dp(2), a.dp(2), a.dp(2), a.dp(2));
        return lp;
    }

    /** The profile p in the editor (the current one's changes are dropped). */
    private void switchTo(PadProfile p) {
        PadControls.choose(a, p.file);
        endMulti();
        original = p.copy();
        work = p.copy();
        pads.apply(work);
        resetHistory();
        select(null);
        closePanel();
    }

    private void saveNew(PadProfile p) {
        p.userModified = true;
        try {
            p.save();
            switchTo(p);
        } catch (Exception e) {
            toast(Tr.t("Не записано: ") + e.getMessage());
        }
    }

    // ---- the own menu's buttons: a list per level, a panel per button

    private void nodeList(PadProfile.Element e, PadProfile.Node parent, List<PadProfile.Node> list) {
        note(parent == null ? Tr.t("Кнопки меню (вылетают из корня):") : Tr.t("Вложенные кнопки (вылетают из этой):"));
        for (PadProfile.Node n : list) {
            String t = !n.face.text.isEmpty() ? n.face.text : n.binding().equals(PadBinding.NONE) ? Tr.t("(пусто)") : PadBinding.label(n.binding());
            TextView row = chip(t + (n.children.isEmpty() ? "" : "  (" + n.children.size() + ")") + "  ▸", () -> openNode(e, n));
            row.setGravity(Gravity.CENTER_VERTICAL | Gravity.START);
            panel.addView(row);
        }
        panel.addView(chip("＋ " + Tr.t("Кнопка"), () -> {
            PadProfile.Node n = new PadProfile.Node();
            n.parent = parent;
            int k = list.size();
            double ang = Math.toRadians(-90 + (parent == null ? 90 : 0) + (k - 1) * 40);
            float dist = parent == null ? 7 : 6;
            n.dx = Math.round(Math.cos(ang) * dist * 2) / 2f;
            n.dy = Math.round(Math.sin(ang) * dist * 2) / 2f;
            n.size = parent == null ? 2.5f : 2.2f;
            n.face = PadProfile.Element.menuButton(PadBinding.NONE);
            FactorioPad.style(n.face, work.look);  // a new button in the profile's look
            list.add(n);
            changed(e);
            openNode(e, n);
        }));
    }

    /** A button of an own menu chosen in the panel (as a tap on it would). */
    private void openNode(PadProfile.Element e, PadProfile.Node n) {
        if (selected == null) return;
        selected.markedNode = n;
        selNode = n;
        selected.invalidate();
        openPanel();
    }

    /** A button of an own menu: "Общая" (its keys, label, size, its own buttons) and "Слои" (its look), as a button. */
    private void nodePanel(PadProfile.Element e, PadProfile.Node n) {
        PadProfile.Element f = n.face;
        startPanel(Tr.t("Кнопка меню"), true);
        selected.setTest(tabPressed());
        if (panelTab == 1) {
            lookSection(f);
            return;
        }
        panel.addView(chip("← " + (n.parent == null ? Tr.t("К меню") : Tr.t("К родительской кнопке")), () -> {
            selNode = n.parent;
            selected.markedNode = n.parent;
            selected.invalidate();
            openPanel();
        }));
        // its own buttons and its removal first, at the top (the user's choice, 2026-12-07)
        nodeList(e, n, n.children);
        panel.addView(chip(Tr.t("Удалить кнопку"), () -> {
            (n.parent == null ? e.nodes : n.parent.children).remove(n);
            selNode = n.parent;
            selected.markedNode = n.parent;
            changed(e);
            openPanel();
        }));
        note(Tr.t("Кнопку меню можно двигать пальцем прямо на экране."));
        hotkeys(f);
        faceLabel(f);
        textColour(f);
        slider(Tr.t("Размер кнопки"), 10, 80, Math.round(n.size * 10), v -> {
            n.size = v / 10f;
            changed(e);
        });
    }

    private String sideName(String v) {
        switch (v) {
            case "1": return Tr.t("Справа");
            case "2": return Tr.t("Сверху");
            case "3": return Tr.t("Снизу");
            default: return Tr.t("Слева");
        }
    }

    private String layoutName(String v) {
        switch (v) {
            case "HORIZONTAL": return Tr.t("Строка");
            case "GRID": return Tr.t("Сетка");
            default: return Tr.t("Столбец");
        }
    }

    // ---- pickers

    private interface Got<T> {
        void got(T v);
    }

    private void pick(String title, String[] values, java.util.function.Function<String, String> name, Got<String> got) {
        String[] names = new String[values.length];
        for (int i = 0; i < names.length; i++) names[i] = name.apply(values[i]);
        PadDialog.list(a, title, names, -1, i -> {
            got.got(values[i]);
            if (reopen != null && panelBox.getVisibility() == VISIBLE) reopen.run();
        });
    }

    /** Makes the panel shown now again (after a pick its rows show the new values). */
    private Runnable reopen;

    /**
     * A button's hot keys, pressed together: a row per key (its name, "Выбрать", the bin) and "＋ Горячая клавиша".
     * The file keeps Factory's four places: the keys first, NONE after them.
     */
    private void hotkeys(PadProfile.Element e) {
        // in a framed box, as the gear menu's
        LinearLayout box = new LinearLayout(a);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setBackground(PadLook.choiceBox(a, false));
        box.setPadding(a.dp(6), a.dp(2), a.dp(6), a.dp(6));
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        blp.setMargins(0, a.dp(4), 0, a.dp(4));
        panel.addView(box, blp);
        box.addView(title(gamepad ? Tr.t("Кнопки геймпада (нажимаются вместе)") : Tr.t("Горячие клавиши (нажимаются вместе)")));
        java.util.List<String> keys = new java.util.ArrayList<>();
        for (String b : e.bindings) if (!b.equals(PadBinding.NONE)) keys.add(b);
        if (keys.isEmpty()) {
            TextView none = title(Tr.t("Нет клавиш: кнопка ничего не нажимает."));
            none.setTextSize(12);
            box.addView(none);
        }
        for (int i = 0; i < keys.size(); i++) {
            final int at = i;
            LinearLayout row = new LinearLayout(a);  // the bin, "Выбрать", the key
            row.setGravity(Gravity.CENTER_VERTICAL);
            TextView bin = binChip(() -> {
                keys.remove(at);
                setHotkeys(e, keys);
                openPanel();
            });
            bin.setContentDescription(Tr.t("Удалить"));
            row.addView(bin);
            row.addView(chip(Tr.t("Выбрать"), () -> pickBinding(Tr.t("Горячая клавиша"), keys.get(at), v -> {
                keys.set(at, v);
                setHotkeys(e, keys);
            })));
            TextView name = new TextView(a);
            String k = keys.get(i);
            boolean special = PadBinding.isShortcut(k) || PadBinding.isQuickBar(k) || PadBinding.isSide(k);
            name.setText(special ? PadBinding.label(k) : PadBinding.label(k) + "  (" + k + ")");
            name.setSingleLine(true);
            name.setEllipsize(android.text.TextUtils.TruncateAt.END);
            name.setTextSize(14);
            name.setTextColor(Color.WHITE);
            name.setGravity(Gravity.CENTER_VERTICAL);
            name.setBackground(PadLook.choiceBox(a, false));  // the key in a frame of its own
            name.setPadding(a.dp(8), a.dp(4), a.dp(8), a.dp(4));
            LinearLayout.LayoutParams nl = new LinearLayout.LayoutParams(0, a.dp(36), 1f);
            nl.setMargins(a.dp(4), a.dp(2), 0, a.dp(2));
            row.addView(name, nl);
            box.addView(row);
        }
        LinearLayout tools = new LinearLayout(a);
        tools.setGravity(Gravity.CENTER_VERTICAL);
        if (keys.size() < 4) tools.addView(chip(keys.isEmpty() ? "＋ " + Tr.t("Добавить клавишу") : "＋ " + Tr.t("Горячая клавиша"), () -> pickBinding(Tr.t("Горячая клавиша"), null, v -> {
            keys.add(v);
            setHotkeys(e, keys);
        })));
        if (!gamepad) {  // a quick bar slot, a shortcut, a button by the minimap: the button becomes that one, with its picture
            TextView bag = chip("🎒", () -> pickSlot(specialOf(e), v -> {
                setHotkeys(e, java.util.Collections.singletonList(v));
                openPanel();
            }));
            bag.setContentDescription(Tr.t("Быстрая панель и ярлыки"));
            tools.addView(bag);
        }
        box.addView(tools);
    }

    /** The button's quick bar slot / shortcut / side button now (for 🎒 to mark), or null. */
    private static String specialOf(PadProfile.Element e) {
        for (String k : e.bindings) if (PadBinding.isShortcut(k) || PadBinding.isQuickBar(k) || PadBinding.isSide(k)) return k;
        return null;
    }

    private void setHotkeys(PadProfile.Element e, java.util.List<String> keys) {
        String[] b = new String[Math.max(4, keys.size())];
        java.util.Arrays.fill(b, PadBinding.NONE);
        for (int i = 0; i < keys.size(); i++) b[i] = keys.get(i);
        e.bindings = b;
        changed(e);
    }

    /** A key or mouse action on a keyboard (KeyPicker; no "none": a key is removed with the bin); the gamepad's: a list. */
    private void pickBinding(String title, String current, Got<String> got) {
        if (!gamepad) {
            KeyPicker.show(a, title, current, false, v -> {
                got.got(v);
                openPanel();  // the rows show the new key (the list's pick did it, the keyboard did not: 0.313)
            });
            return;
        }
        java.util.List<String> all = PadBinding.padButtons();
        all.remove(PadBinding.NONE);
        pick(title, all.toArray(new String[0]), v -> PadBinding.label(v) + "   " + v, got);
    }

    /**
     * A radial menu's / side drawer's button i as a button: its keys pressed together (🗑, «Выбрать», the key in a
     * frame; ＋ up to 4), 🎒 (a quick bar slot, a shortcut, a side menu button: its keys become that one) and its own
     * icon (over the slot's / shortcut's picture).
     */
    private void itemRows(PadProfile.Element e, int i, String title) {
        panel.addView(title(title));
        java.util.List<String> keys = new java.util.ArrayList<>(java.util.Arrays.asList(e.itemKeys(i)));
        for (int j = 0; j < keys.size(); j++) {
            final int at = j;
            LinearLayout row = new LinearLayout(a);
            row.setGravity(Gravity.CENTER_VERTICAL);
            TextView bin = binChip(() -> {
                keys.remove(at);
                e.setItemKeys(i, keys);
                changed(e);
                openPanel();
            });
            bin.setContentDescription(Tr.t("Удалить"));
            row.addView(bin);
            row.addView(chip(Tr.t("Выбрать"), () -> pickBinding(title, keys.get(at), v -> {
                keys.set(at, v);
                e.setItemKeys(i, keys);
                changed(e);
            })));
            TextView name = new TextView(a);
            String k = keys.get(j);
            boolean special = PadBinding.isShortcut(k) || PadBinding.isQuickBar(k) || PadBinding.isSide(k);
            name.setText(special ? PadBinding.label(k) : PadBinding.label(k) + "  (" + k + ")");
            name.setTextSize(13);
            name.setTextColor(Color.WHITE);
            name.setSingleLine(true);
            name.setEllipsize(android.text.TextUtils.TruncateAt.END);
            name.setGravity(Gravity.CENTER_VERTICAL);
            name.setBackground(PadLook.choiceBox(a, false));
            name.setPadding(a.dp(8), a.dp(2), a.dp(8), a.dp(2));
            LinearLayout.LayoutParams nl = new LinearLayout.LayoutParams(0, a.dp(34), 1f);
            nl.setMargins(a.dp(4), a.dp(2), 0, a.dp(2));
            row.addView(name, nl);
            panel.addView(row);
        }
        LinearLayout tools = new LinearLayout(a);
        tools.setGravity(Gravity.CENTER_VERTICAL);
        if (keys.size() < 4) tools.addView(chip(keys.isEmpty() ? "＋ " + Tr.t("Добавить клавишу") : "＋ " + Tr.t("Горячая клавиша"), () -> pickBinding(title, null, v -> {
            keys.add(v);
            e.setItemKeys(i, keys);
            changed(e);
        })));
        TextView bag = chip("🎒", () -> pickSlot(e, i));
        bag.setContentDescription(Tr.t("Быстрая панель и ярлыки"));
        tools.addView(bag);
        tools.addView(chip(e.itemIcon(i) != 0 ? Tr.t("Значок ✓") : Tr.t("Значок"), () -> pickIcon(e.itemIcon(i), id -> {
            e.setItemIcon(i, id);
            changed(e);
            openPanel();
        })));
        panel.addView(tools);
    }

    /**
     * Binding i's row: the key (the keyboard) and at its right 🎒 (a quick bar slot, a shortcut, a side menu button);
     * a long name ends in …, 🎒 stays seen.
     */
    private void bagRow(PadProfile.Element e, int i, String title) {
        bindingRow(e, i, title);
        View keyChip = panel.getChildAt(panel.getChildCount() - 1);
        panel.removeView(keyChip);
        LinearLayout row = new LinearLayout(a);
        row.setGravity(Gravity.CENTER_VERTICAL);
        if (keyChip instanceof TextView) {
            TextView kc = (TextView) keyChip;
            String bd = e.binding(i);
            if (PadBinding.isShortcut(bd) || PadBinding.isQuickBar(bd) || PadBinding.isSide(bd)) kc.setText(PadBinding.label(bd) + "  ▾");
            kc.setSingleLine(true);
            kc.setEllipsize(android.text.TextUtils.TruncateAt.END);
        }
        row.addView(keyChip, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        TextView bag = chip("🎒", () -> pickSlot(e, i));
        bag.setContentDescription(Tr.t("Быстрая панель и ярлыки"));
        row.addView(bag);
        panel.addView(row);
    }

    /** A slot of the game's quick bar for binding i: its two rows (1–10 above, 11–20 below) with their pictures. */
    private void pickSlot(PadProfile.Element e, int i) {
        pickSlot(e.binding(i), v -> {
            e.setItemKeys(i, java.util.Collections.singletonList(v));
            changed(e);
            openPanel();
        });
    }

    /**
     * The window of the game's quick bar slots, shortcuts and buttons by the minimap (their pictures); got: the binding
     * picked (QUICKBAR_n, SHORTCUT_name, SIDE_name), current: the one now (marked).
     */
    private void pickSlot(String now, Got<String> got) {
        PadDialog w = new PadDialog(a, Tr.t("Быстрая панель и ярлыки"));
        a.qb.refreshSlots(true);
        int current = PadBinding.quickBarSlot(now);
        LinearLayout box = new LinearLayout(a);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setBackground(PadLook.page(a));
        box.setPadding(a.dp(4), a.dp(4), a.dp(4), a.dp(4));
        for (int r = 0; r < 2; r++) {
            LinearLayout row = new LinearLayout(a);
            for (int c = 0; c < 10; c++) {
                final int n = r * 10 + c;
                android.widget.FrameLayout slot = new android.widget.FrameLayout(a);
                TextView face = new TextView(a);
                PadLook.choice(a, face, n == current);
                slot.addView(face, new android.widget.FrameLayout.LayoutParams(-1, -1));
                android.widget.ImageView pic = new android.widget.ImageView(a);
                pic.setImageBitmap(a.qb.slotPicture(n));
                if (a.qb.slotNone(n)) {
                    pic.setColorFilter(QuickBarPanel.GREY_FILTER);
                    pic.setImageAlpha(110);
                }
                pic.setPadding(a.dp(4), a.dp(4), a.dp(4), a.dp(4));
                slot.addView(pic, new android.widget.FrameLayout.LayoutParams(-1, -1));
                TextView num = new TextView(a);
                num.setText(String.valueOf(c == 9 ? 0 : c + 1));
                num.setTextSize(9);
                num.setTextColor(0xFFFFFFFF);
                num.setShadowLayer(a.dp(2f), 0, 0, 0xFF000000);
                num.setPadding(a.dp(2), 0, 0, 0);
                slot.addView(num);
                slot.setOnClickListener(v -> {
                    w.dismiss();
                    got.got("QUICKBAR_" + (n + 1));
                });
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, a.dp(40), 1f);
                lp.setMargins(a.dp(1), a.dp(1), a.dp(1), a.dp(1));
                row.addView(slot, lp);
            }
            box.addView(row);
        }
        TextView hint = new TextView(a);
        hint.setText(Tr.t("Верхний ряд — клавиши 1…0, нижний — Ctrl + 1…0, как в игре."));
        hint.setTextSize(11);
        hint.setPadding(a.dp(4), a.dp(4), 0, 0);
        box.addView(hint);
        // the game's shortcut bar: alt mode, undo, copy, paste, blueprint, planners… (used as a click on it)
        TextView head = new TextView(a);
        head.setText(Tr.t("Ярлыки"));
        head.setTextSize(13);
        PadLook.heading(a, head);
        head.setPadding(a.dp(4), a.dp(8), 0, a.dp(2));
        box.addView(head);
        java.util.List<String> cuts = a.qb.shortcuts();
        String currentCut = PadBinding.shortcutName(now);
        LinearLayout row = null;
        for (int k = 0; k < cuts.size(); k++) {
            if (k % 10 == 0) {
                row = new LinearLayout(a);
                box.addView(row);
            }
            final String cut = cuts.get(k);
            android.widget.FrameLayout slot = new android.widget.FrameLayout(a);
            TextView face = new TextView(a);
            PadLook.choice(a, face, cut.equals(currentCut));
            int colour = a.qb.shortcutColour(cut);
            if (colour != 0) {  // the game's blue / red / green shortcut button
                android.graphics.drawable.GradientDrawable g = new android.graphics.drawable.GradientDrawable();
                g.setColor(colour);
                g.setCornerRadius(a.dp(2f));
                g.setStroke(a.dp(cut.equals(currentCut) ? 2 : 1), cut.equals(currentCut) ? 0xFFFFB55A : 0xFF1A1A1A);
                face.setBackground(g);
            }
            slot.addView(face, new android.widget.FrameLayout.LayoutParams(-1, -1));
            android.graphics.Bitmap icon = a.qb.shortcutIcon(cut);
            if (icon != null) {
                android.widget.ImageView pic = new android.widget.ImageView(a);
                pic.setImageBitmap(icon);
                pic.setPadding(a.dp(5), a.dp(5), a.dp(5), a.dp(5));
                slot.addView(pic, new android.widget.FrameLayout.LayoutParams(-1, -1));
            } else face.setText(cut);
            slot.setContentDescription(cut);
            slot.setOnClickListener(v -> {
                w.dismiss();
                got.got("SHORTCUT_" + cut);
            });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, a.dp(40), 1f);
            lp.setMargins(a.dp(1), a.dp(1), a.dp(1), a.dp(1));
            row.addView(slot, lp);
        }
        if (row != null) for (int k = cuts.size() % 10; k > 0 && k < 10; k++)  // the last row's keys as wide as above
            row.addView(new View(a), new LinearLayout.LayoutParams(0, a.dp(40), 1f));
        // the game's buttons by the minimap: production statistics, technology, factoriopedia… (clicked as by a mouse)
        TextView sideHead = new TextView(a);
        sideHead.setText(Tr.t("Кнопки у мини-карты"));
        sideHead.setTextSize(13);
        PadLook.heading(a, sideHead);
        sideHead.setPadding(a.dp(4), a.dp(8), 0, a.dp(2));
        box.addView(sideHead);
        java.util.Map<String, String> live = a.qb.sideButtons();
        sideHead.setText(Tr.t("Кнопки у мини-карты") + (live.isEmpty() ? Tr.t(" — в игре не найдены") : " — " + Tr.t("в игре") + ": " + live.size()));
        java.util.List<String> sides = new java.util.ArrayList<>();
        for (String[] sd : QuickBarPanel.SIDE) if (live.isEmpty() || live.containsKey(sd[0])) sides.add(sd[0]);
        String currentSide = PadBinding.sideName(now);
        LinearLayout srow = null;
        for (int k = 0; k < sides.size(); k++) {
            if (k % 10 == 0) {
                srow = new LinearLayout(a);
                box.addView(srow);
            }
            final String sd = sides.get(k);
            android.widget.FrameLayout slot = new android.widget.FrameLayout(a);
            TextView face = new TextView(a);
            PadLook.choice(a, face, sd.equals(currentSide));
            slot.addView(face, new android.widget.FrameLayout.LayoutParams(-1, -1));
            android.graphics.Bitmap icon = a.qb.sideIcon(sd);
            if (icon != null) {
                android.widget.ImageView pic = new android.widget.ImageView(a);
                pic.setImageBitmap(icon);
                pic.setPadding(a.dp(5), a.dp(5), a.dp(5), a.dp(5));
                slot.addView(pic, new android.widget.FrameLayout.LayoutParams(-1, -1));
            } else face.setText(sd);
            slot.setContentDescription(sd);
            slot.setOnClickListener(v -> {
                w.dismiss();
                got.got("SIDE_" + sd);
            });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, a.dp(40), 1f);
            lp.setMargins(a.dp(1), a.dp(1), a.dp(1), a.dp(1));
            srow.addView(slot, lp);
        }
        if (srow != null) for (int k = sides.size() % 10; k > 0 && k < 10; k++)
            srow.addView(new View(a), new LinearLayout.LayoutParams(0, a.dp(40), 1f));
        w.closeMark();
        w.content(box).show();
        w.width(560);
    }

    private void bindingRow(PadProfile.Element e, int i, String title) {
        String b = e.binding(i);
        choice(title, b.equals(PadBinding.NONE) ? Tr.t("нет") : PadBinding.label(b) + "  (" + b + ")", () -> {
            if (!gamepad) {  // the keyboard, with "— нет —"
                KeyPicker.show(a, title, b, true, v -> {
                    if (i >= e.bindings.length) {
                        String[] nb = java.util.Arrays.copyOf(e.bindings, i + 1);
                        for (int k = e.bindings.length; k < nb.length; k++) nb[k] = PadBinding.NONE;
                        e.bindings = nb;
                    }
                    e.bindings[i] = v;
                    changed(e);
                    openPanel();
                });
                return;
            }
            List<String> all = gamepad ? PadBinding.padButtons() : PadBinding.all();
            String[] vals = all.toArray(new String[0]);
            pick(title, vals, v -> v.equals(PadBinding.NONE) ? Tr.t("— нет —") : PadBinding.label(v) + "   " + v, v -> {
                if (i >= e.bindings.length) {
                    String[] nb = java.util.Arrays.copyOf(e.bindings, i + 1);
                    for (int k = e.bindings.length; k < nb.length; k++) nb[k] = PadBinding.NONE;
                    e.bindings = nb;
                }
                e.bindings[i] = v;
                changed(e);
                openPanel();
            });
        });
    }

    private void pickIcon(int current, Got<Integer> got) {
        // "no icon", then the rows: the drawn signs (Enter, the mouse buttons, the menu), the game's icons, the letters
        String[] rows = new String[PadIcons.ROW_NAMES.length + 1];
        rows[0] = Tr.t("— без значка —");
        for (int i = 0; i < PadIcons.ROW_NAMES.length; i++) rows[i + 1] = Tr.t(PadIcons.ROW_NAMES[i]);
        PadDialog.list(a, Tr.t("Значок"), rows, -1, pick -> {
            if (pick == 0) {
                got.got(0);
                return;
            }
            int i = pick - 1;  // the icons' row
            List<Integer> ids = pads.icons.row(i);
            if (ids.isEmpty()) {
                toast(Tr.t("Значков нет: игра не найдена"));
                return;
            }
            android.widget.GridLayout grid = new android.widget.GridLayout(a);
            grid.setColumnCount(6);
            grid.setBackground(PadLook.page(a));
            grid.setPadding(a.dp(4), a.dp(4), a.dp(4), a.dp(4));
            PadDialog dlg = new PadDialog(a, rows[pick]).content(grid).button("← " + Tr.t("Назад"), () -> pickIcon(current, got))
                    .button(Tr.t("Отмена"), null);
            int size = a.dp(46);
            for (int id : ids) {
                View cell;
                android.graphics.Bitmap bm = pads.icons.get(id);
                if (bm == null && PadIcons.isSign(id) && !pads.views.isEmpty()) bm = pads.views.get(0).signPicture(id, size);  // drawn
                if (bm != null) {
                    android.widget.ImageView iv = new android.widget.ImageView(a);
                    iv.setImageBitmap(bm);
                    iv.setScaleType(android.widget.ImageView.ScaleType.FIT_CENTER);
                    cell = iv;
                } else {
                    TextView tv = new TextView(a);
                    tv.setText(signName(id));
                    tv.setTextSize(10);
                    tv.setGravity(Gravity.CENTER);
                    cell = tv;
                }
                cell.setPadding(a.dp(4), a.dp(4), a.dp(4), a.dp(4));
                cell.setBackgroundColor(id == current ? 0x99FF9F1C : 0x33000000);
                cell.setOnClickListener(v -> {
                    dlg.dismiss();
                    got.got(id);
                });
                android.widget.GridLayout.LayoutParams lp = new android.widget.GridLayout.LayoutParams();
                lp.width = PadIcons.isWide(id) ? size * 2 : size;
                lp.height = size;
                lp.setMargins(a.dp(2), a.dp(2), a.dp(2), a.dp(2));
                if (PadIcons.isWide(id)) lp.columnSpec = android.widget.GridLayout.spec(android.widget.GridLayout.UNDEFINED, 2);
                grid.addView(cell, lp);
            }
            dlg.show();
        });
    }

    private String signName(int id) {
        switch (id) {
            case PadIcons.SIGN_ENTER: return "Enter";
            case PadIcons.SIGN_MOUSE_LEFT: return "ЛКМ";
            case PadIcons.SIGN_MOUSE_RIGHT: return "ПКМ";
            case PadIcons.SIGN_MOUSE_MIDDLE: return "СКМ";
            case PadIcons.SIGN_MENU: return "☰";
            default: return "№" + id;
        }
    }

    // ---- names

    String typeName(String t) {
        switch (t) {
            case "BUTTON": return Tr.t("Кнопка");
            case "D_PAD": return Tr.t("Крестовина");
            case "STICK": return Tr.t("Стик");
            case "TRACKPAD": return Tr.t("Трекпад");
            case "RANGE_BUTTON": return Tr.t("Ряд клавиш");
            case "SCROLL_WHEEL": return Tr.t("Колесо прокрутки");
            case "RADIAL_MENU": return Tr.t("Радиальное меню");
            case "SIDE_DRAWER": return Tr.t("Шторка у края");
            case "CUSTOM_MENU": return Tr.t("Своё меню");
            case "VEHICLE": return Tr.t("Транспорт");
            default: return t;
        }
    }

    /** A d-pad's, stick's or trackpad's four ways and, for a stick, its look at rest and its zone. */
    private void stickRows(PadProfile.Element e) {
        String[] sides = {Tr.t("Вверх"), Tr.t("Вправо"), Tr.t("Вниз"), Tr.t("Влево")};
        for (int i = 0; i < 4; i++) bindingRow(e, i, sides[i]);
        choice(Tr.t("Готовое"), "WASD / " + Tr.t("стрелки") + " / " + Tr.t("мышь"), () -> pick(Tr.t("Готовое"),
                new String[] {"WASD", "ARROWS", "MOUSE"}, k -> k.equals("WASD") ? "W A S D" : k.equals("ARROWS") ? Tr.t("Стрелки")
                        : Tr.t("Движение мыши"), k -> {
                    e.bindings = k.equals("WASD") ? new String[] {"KEY_W", "KEY_D", "KEY_S", "KEY_A"}
                            : k.equals("ARROWS") ? new String[] {"KEY_UP", "KEY_RIGHT", "KEY_DOWN", "KEY_LEFT"}
                            : new String[] {"MOUSE_MOVE_UP", "MOUSE_MOVE_RIGHT", "MOUSE_MOVE_DOWN", "MOUSE_MOVE_LEFT"};
                    changed(e);
                    openPanel();
                }));
        if (e.type.equals("TRACKPAD")) note(Tr.t("С движением мыши: палец водит курсор, короткое касание — клик."));
        if (e.type.equals("STICK")) {
            check(Tr.t("Показывать стик (в покое — в середине зоны)"), e.stickShown, v -> e.stickShown = v);
            stickZone(e);
        }
    }

    private void stickZone(PadProfile.Element e) {
        header(Tr.t("Зона стика"));
        note(e.vehiclePart != null ? Tr.t("Касание в зоне ставит стик под палец, им и управляешь.")
                : Tr.t("Касание в зоне ставит стик под палец, им и управляешь; короткое касание — клик в этом месте."));
        slider(Tr.t("Ширина зоны, % экрана"), 5, 100, Math.round(e.zoneW * 100), v -> {
            e.zoneW = v / 100f;
            changed(e);
        });
        slider(Tr.t("Высота зоны, % экрана"), 5, 100, Math.round(e.zoneH * 100), v -> {
            e.zoneH = v / 100f;
            changed(e);
        });
    }

    private String driveName(String d) {
        switch (d) {
            case "FINGER": return Tr.t("Езда за пальцем");
            case "STICK": return Tr.t("Езда стиком");
            default: return Tr.t("Кнопки");
        }
    }

    private String shapeName(String s) {
        switch (s) {
            case "CIRCLE": return Tr.t("Круг");
            case "RECT": return Tr.t("Прямоугольник");
            case "ROUND_RECT": return Tr.t("Капсула");
            default: return Tr.t("Квадрат");
        }
    }

    private String rangeName(String r) {
        switch (r) {
            case "FROM_A_TO_Z": return "A … Z";
            case "FROM_F1_TO_F12": return "F1 … F12";
            case "FROM_NP0_TO_NP9": return Tr.t("Цифры справа (Num)");
            default: return "1 … 0";
        }
    }

    private String scrollName(String s) {
        switch (s) {
            case "DIAL": return Tr.t("Ручка (крутить)");
            case "BUTTONS": return Tr.t("Две кнопки");
            default: return Tr.t("Лента (вести)");
        }
    }

    private String triggerName(String t) {
        switch (t) {
            case "HOLD": return Tr.t("Держать и вести");
            case "HYBRID": return Tr.t("Касание или удержание");
            default: return Tr.t("Касание");
        }
    }

    // ---- widgets of the panels

    private void tool(String text, Runnable r) {
        bar.addView(chip(text, r), toolSize());
    }

    /** Every tool as high as the others (signs and words in one line). */
    private LinearLayout.LayoutParams toolSize() {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, a.dp(40));
        lp.setMargins(a.dp(3), a.dp(3), a.dp(3), a.dp(3));
        return lp;
    }

    // ---- the look of the gear menu (GameActivity: the "Factorio" theme's game sprites, else the key theme's colours)

    private void buttonLook(TextView t) {
        PadLook.button(a, t);
    }

    private void tabLook(TextView t, boolean on) {
        PadLook.tab(a, t, on);
    }

    private void choiceLook(TextView t, boolean on) {
        PadLook.choice(a, t, on);
    }

    private void themeRows(View root) {
        PadLook.rows(a, root);
    }

    /** The panel's frame: the game's window (Factorio theme) or the theme's panel. */
    private void frameLook() {
        if (a.skinned()) {
            panelBox.setBackground(a.skin.frame());
            panelBox.setPadding(a.skin.px(12), a.skin.px(6), a.skin.px(12), a.skin.px(12));
        } else {
            panelBox.setBackground(a.background(a.style, false, true));
            panelBox.setPadding(0, 0, 0, 0);
        }
        headBox.setBackground(null);
        subHeadBox.setBackground(null);
        // the page under the tabs: the game's tabbed pane, or the theme's panel a shade darker with an edge
        pageBox.setBackground(PadLook.page(a));
        int pp = a.skinned() ? a.skin.px(8) : a.dp(2);
        pageBox.setPadding(pp, pp, pp, pp);
        // the tool bar's strip: the game's window frame, or the theme's panel with an edge
        if (a.skinned()) {
            barStrip.setBackground(a.skin.frame());
            barStrip.setPadding(a.skin.px(6), a.skin.px(6), a.skin.px(6), a.skin.px(6));
        } else {
            android.graphics.drawable.GradientDrawable g = new android.graphics.drawable.GradientDrawable(
                    android.graphics.drawable.GradientDrawable.Orientation.TOP_BOTTOM, new int[] {a.style.panelTop, a.style.panelBottom});
            g.setCornerRadius(a.dp(6f));
            g.setStroke(a.dp(1), a.style.stroke);
            barStrip.setBackground(g);
            barStrip.setPadding(a.dp(3), a.dp(2), a.dp(3), a.dp(2));
        }
    }



    /** A white bin (the colour of the button's text), drawn: the emoji bin is coloured. */
    private TextView binChip(Runnable r) {
        TextView t = chip(" ", r);
        int ink = t.getCurrentTextColor();
        float s = a.dp(18f);
        android.graphics.drawable.Drawable bin = new android.graphics.drawable.Drawable() {
            private final android.graphics.Paint p = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);

            @Override
            public void draw(android.graphics.Canvas c) {
                android.graphics.Rect b = getBounds();
                float w = b.width(), h = b.height(), x = b.left, y = b.top, lw = w * 0.1f;
                p.setColor(ink);
                p.setStyle(android.graphics.Paint.Style.STROKE);
                p.setStrokeWidth(lw);
                p.setStrokeCap(android.graphics.Paint.Cap.ROUND);
                p.setStrokeJoin(android.graphics.Paint.Join.ROUND);
                c.drawLine(x + w * 0.12f, y + h * 0.24f, x + w * 0.88f, y + h * 0.24f, p);  // the lid
                c.drawLine(x + w * 0.4f, y + h * 0.1f, x + w * 0.6f, y + h * 0.1f, p);       // its handle
                android.graphics.Path body = new android.graphics.Path();
                body.moveTo(x + w * 0.22f, y + h * 0.32f);
                body.lineTo(x + w * 0.28f, y + h * 0.92f);
                body.lineTo(x + w * 0.72f, y + h * 0.92f);
                body.lineTo(x + w * 0.78f, y + h * 0.32f);
                c.drawPath(body, p);
                c.drawLine(x + w * 0.42f, y + h * 0.42f, x + w * 0.43f, y + h * 0.8f, p);
                c.drawLine(x + w * 0.58f, y + h * 0.42f, x + w * 0.57f, y + h * 0.8f, p);
            }

            @Override public void setAlpha(int al) {}
            @Override public void setColorFilter(android.graphics.ColorFilter cf) {}
            @Override public int getOpacity() { return android.graphics.PixelFormat.TRANSLUCENT; }
        };
        bin.setBounds(0, 0, Math.round(s), Math.round(s));
        android.text.SpannableString sp = new android.text.SpannableString(" ");
        sp.setSpan(new android.text.style.ImageSpan(bin, android.text.style.DynamicDrawableSpan.ALIGN_CENTER), 0, 1, 0);
        t.setText(sp);
        t.setContentDescription(Tr.t("Удалить"));
        return t;
    }

    /** A tool shown as a sign; its name for the screen reader and as a hint on a long press. */
    private LinearLayout rail;

    private TextView pickBtn, gridBtn, darkBtn;

    private TextView railTool(String sign, String name, Runnable r) {
        TextView t = chip(sign, r);
        t.setTextSize(18);
        railHint(t, name);
        rail.addView(t, railSize());
        return t;
    }

    private void railHint(TextView t, String name) {
        t.setContentDescription(name);
        t.setOnLongClickListener(v -> {
            toast(name);
            return true;
        });
    }

    /** The rail's tools share its height evenly (the rail is as high as the panel). */
    private LinearLayout.LayoutParams railSize() {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(a.dp(42), 0, 1f);
        lp.setMargins(0, a.dp(2), 0, a.dp(2));
        return lp;
    }

    /** The rail at the panel's left side (its right side when there is no room left), shown as the panel is. */
    private void syncRail() {
        int vis = panelBox.getVisibility();
        if (rail.getVisibility() != vis) {
            rail.setVisibility(vis);
            if (vis == VISIBLE) {
                rail.setBackground(PadLook.frame(a));
                for (int i = 0; i < rail.getChildCount(); i++) {
                    View c = rail.getChildAt(i);
                    if (c instanceof TextView && !(((TextView) c).getText() instanceof android.text.Spanned)) {
                        CharSequence t = ((TextView) c).getText();
                        buttonLook((TextView) c);
                        ((TextView) c).setText(t);
                    }
                }
                choiceLook(pickBtn, picking || multi.size() >= 2);  // the switches show whether they are on
                choiceLook(gridBtn, gridPinned);
                choiceLook(darkBtn, blackBg);
            }
        }
        if (vis == GONE) return;
        LayoutParams rp = (LayoutParams) rail.getLayoutParams();
        if (rp.height != panelBox.getHeight() && panelBox.getHeight() > 0) {  // as high as the panel, its tools spread
            rp.height = panelBox.getHeight();
            rail.setLayoutParams(rp);
        }
        float rw = rail.getWidth(), x = panelBox.getX() - rw;
        if (x < 0) x = panelBox.getX() + panelBox.getWidth();  // no room on the left: on the right
        float y = panelBox.getY();
        if (rail.getX() != x) rail.setX(x);
        if (rail.getY() != y) rail.setY(y);
    }

    private void iconTool(String sign, String name, Runnable r) {
        TextView t = chip(sign, r);
        t.setTextSize(18);
        t.setMinWidth(a.dp(44));
        t.setContentDescription(name);
        t.setOnLongClickListener(v -> {
            toast(name);
            return true;
        });
        bar.addView(t, toolSize());
    }

    private TextView chip(String text, Runnable r) {
        TextView t = new TextView(a);
        t.setText(text);
        t.setTextSize(13);
        t.setTextColor(Color.WHITE);
        t.setGravity(Gravity.CENTER);
        t.setMinHeight(a.dp(36));
        t.setPadding(a.dp(10), a.dp(4), a.dp(10), a.dp(4));
        buttonLook(t);
        t.setOnClickListener(v -> r.run());
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.setMargins(a.dp(3), a.dp(3), a.dp(3), a.dp(3));
        t.setLayoutParams(lp);
        return t;
    }

    private TextView title(String s) {
        TextView t = new TextView(a);
        t.setText(s);
        t.setTextSize(11);
        t.setTextColor(0xFF9E9E9E);
        t.setPadding(0, a.dp(6), 0, 0);
        return t;
    }

    private void note(String s) {
        TextView t = title(s);
        t.setTextSize(12);
        panel.addView(t);
    }

    private void choice(String name, String value, Runnable click) {
        panel.addView(title(name));
        TextView v = chip(value + "  ▾", click);
        v.setGravity(Gravity.CENTER_VERTICAL | Gravity.START);
        panel.addView(v);
    }

    private void check(String name, boolean value, Got<Boolean> got) {
        CheckBox cb = new CheckBox(a);
        cb.setText(name);
        cb.setTextSize(13);
        cb.setTextColor(Color.WHITE);
        cb.setChecked(value);
        cb.setOnCheckedChangeListener((b, on) -> {
            got.got(on);
            if (selected != null) changed(selected.e);
            else redraw();
            if (reopen != null) post(reopen);  // rows that hang on the box come or go
        });
        panel.addView(cb);
    }

    private void slider(String name, int min, int max, int value, Got<Integer> got) {
        TextView t = title(name + ": " + value);
        panel.addView(t);
        SeekBar sb = new SeekBar(a);
        sb.setMax(max - min);
        sb.setProgress(Math.max(0, Math.min(max - min, value - min)));
        sb.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar s, int p, boolean user) {
                t.setText(name + ": " + (p + min));
                if (user) got.got(p + min);
            }
            @Override public void onStartTrackingTouch(SeekBar s) {}
            @Override public void onStopTrackingTouch(SeekBar s) {}
        });
        panel.addView(sb);
    }

    private void text(String name, String value, Got<String> got) {
        panel.addView(title(name));
        EditText e = new EditText(a);
        e.setText(value);
        e.setTextSize(14);
        e.setTextColor(Color.WHITE);
        e.setSingleLine(true);
        e.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        e.setImeOptions(EditorInfo.IME_FLAG_NO_EXTRACT_UI | EditorInfo.IME_FLAG_NO_FULLSCREEN | EditorInfo.IME_ACTION_DONE);
        e.addTextChangedListener(new android.text.TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int st, int c, int af) {}
            @Override public void onTextChanged(CharSequence s, int st, int b, int c) {}
            @Override public void afterTextChanged(android.text.Editable s) {
                got.got(s.toString());
            }
        });
        panel.addView(e);
    }

    /** A colour: its name and a swatch; a tap opens the picker (PadColor), the element follows it at once. */
    private void colorRow(String name, int rgb, Got<Integer> got) {
        colorPick(name, 0xFF000000 | rgb, false, argb -> got.got(argb & 0xFFFFFF));
    }

    /** A colour with its transparency (alpha 0..1), both chosen in the picker. */
    private void colorRowA(String name, int rgb, float alpha, Got<Integer> gotRgb, Got<Float> gotAlpha) {
        int argb = (Math.round(Math.max(0, Math.min(1, alpha)) * 255) << 24) | (rgb & 0xFFFFFF);
        colorPick(name, argb, true, c -> {
            gotAlpha.got(((c >>> 24) & 0xFF) / 255f);
            gotRgb.got(c & 0xFFFFFF);
        });
    }

    private void colorPick(String name, int argb, boolean alpha, Got<Integer> got) {
        LinearLayout row = new LinearLayout(a);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, a.dp(4), 0, a.dp(4));
        TextView t = new TextView(a);
        t.setText(name);
        t.setTextSize(13);
        t.setTextColor(0xFFE0E0E0);
        row.addView(t, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        PadColor.Swatch sw = new PadColor.Swatch(a, argb);
        row.addView(sw, new LinearLayout.LayoutParams(a.dp(56), a.dp(32)));
        View.OnClickListener open = v -> PadColor.show(a, name, sw.argb, alpha, c -> {
            sw.argb = c;
            sw.invalidate();
            got.got(c);
            if (selected != null) changed(selected.e);
            else redraw();
        });
        row.setOnClickListener(open);
        sw.setOnClickListener(open);
        panel.addView(row);
    }

    private void ask(String title, String value, Got<String> got) {
        PadDialog.ask(a, title, value, got::got);
    }

    private void toast(String s) {
        android.widget.Toast.makeText(a, s, android.widget.Toast.LENGTH_SHORT).show();
    }
}
