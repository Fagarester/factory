package com.factorynative;

import android.app.AlertDialog;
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
 * The editor of the profile controls (the pencil next to "Профили элементов"), over the running game: the profile's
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
    private final TextView info;
    private final ScrollView panelScroll;
    private final LinearLayout panelBox, headBox;  // the panel: its fixed head (name, Тест, ✕) over the scrolled rows
    private final LinearLayout panel;
    private boolean barBottom;
    // dragging
    private PadView dragged;
    private float downX, downY, startX, startY;
    private boolean moved;


    PadEditor(GameActivity a, PadControls pads) {
        super(a);
        this.a = a;
        this.pads = pads;
        setClickable(true);  // the game gets nothing while editing
        setVisibility(GONE);

        LinearLayout top = new LinearLayout(a);
        top.setOrientation(LinearLayout.VERTICAL);
        bar = new LinearLayout(a);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        HorizontalScrollView barScroll = new HorizontalScrollView(a);
        barScroll.setHorizontalScrollBarEnabled(false);
        barScroll.addView(bar);
        top.addView(barScroll);
        info = new TextView(a);
        info.setTextSize(12);
        info.setTextColor(0xFFEEEEEE);
        info.setShadowLayer(a.dp(2f), 0, a.dp(1f), 0xFF000000);
        info.setPadding(a.dp(6), a.dp(2), a.dp(6), a.dp(2));
        top.addView(info);
        tool("＋ " + Tr.t("Элемент"), this::add);
        tool(Tr.t("Настроить"), () -> { if (needSelected()) openPanel(); });
        tool(Tr.t("Копия"), () -> { if (needSelected()) duplicate(); });
        tool(Tr.t("Удалить"), () -> { if (needSelected()) delete(); });
        tool(Tr.t("Стиль"), this::stylePanel);
        tool(Tr.t("Профиль ▾"), this::profileMenu);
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
        panelBox.addView(panelScroll, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));
        addView(panelBox, new LayoutParams(a.dp(330), LayoutParams.MATCH_PARENT, Gravity.END));
    }

    boolean shown() {
        return getVisibility() == VISIBLE;
    }

    void open() {
        original = pads.profile.copy();
        work = pads.profile.copy();
        pads.editing = true;
        pads.apply(work);
        a.padsForEditor(true);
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
        select(null);
        closePanel();
        pads.editing = false;
        setVisibility(GONE);
        a.padsForEditor(null);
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
            PadControls.choose(a, work.file);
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
                dragged = at(e.getRawX(), e.getRawY());
                select(dragged);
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
                if (dragged == null) return true;
                View parent = (View) dragged.getParent();
                float w = parent.getWidth(), h = parent.getHeight(), u = Math.max(1, w / 100);
                float dx = e.getRawX() - downX, dy = e.getRawY() - downY;
                if (!moved && Math.abs(dx) + Math.abs(dy) < a.dp(4)) return true;
                moved = true;
                float cx = Math.round((startX * w + dx) / u) * u, cy = Math.round((startY * h + dy) / u) * u;  // on the 1 % grid
                dragged.e.x = Math.max(0, Math.min(1, cx / w));
                dragged.e.y = Math.max(0, Math.min(1, cy / h));
                pads.place();
                showInfo();
                return true;
            }
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                dragged = null;
                return true;
        }
        return true;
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

    private void select(PadView v) {
        if (selected != null && selected != v) selected.setTest(false);
        if (selected != null) {
            selected.marked = false;
            selected.invalidate();
        }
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
        pads.apply(work);
        selected = null;
        for (PadView v : pads.views) if (v.e == keep) select(v);
        if (keep == null) select(null);
    }

    private void add() {
        String[] names = new String[PadProfile.TYPES.length];
        for (int i = 0; i < names.length; i++) names[i] = typeName(PadProfile.TYPES[i]);
        new AlertDialog.Builder(a).setTitle(Tr.t("Новый элемент")).setItems(names, (d, i) -> {
            PadProfile.Element e = PadProfile.Element.of(PadProfile.TYPES[i]);
            work.elements.add(e);
            rebuild(e);
            openPanel();
        }).show();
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
        rebuild(null);
    }

    // ---- the element's panel

    private boolean panelIsElement;

    private void closePanel() {
        panelBox.setVisibility(GONE);
        panel.removeAllViews();
    }

    private String panelTitle;
    private int panelTab;  // a button's panel: 0 "Общая", 1 "Слои"
    private PadView testView;
    private final Runnable testUp = () -> {
        if (testView != null) testView.setTest(false);
        testView = null;
    };

    private void startPanel(String title, boolean element) {
        panelIsElement = element;
        String key = title + (element ? "/" + panelTab : "");  // another tab: from the top
        int keep = key.equals(panelTitle) && panelBox.getVisibility() == VISIBLE ? panelScroll.getScrollY() : 0;
        panelTitle = key;
        panel.removeAllViews();
        panelScroll.post(() -> panelScroll.scrollTo(0, keep));
        LinearLayout head = headBox;
        head.removeAllViews();
        TextView t = new TextView(a);
        t.setText(title);
        t.setSingleLine(true);
        t.setEllipsize(android.text.TextUtils.TruncateAt.END);
        t.setTextSize(15);
        t.setTextColor(Color.WHITE);
        head.addView(t, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        if (element && selected != null && (selected.e.type.equals("BUTTON") || selected.e.type.equals("CUSTOM_MENU"))) {
            // the panel's tabs: "Общая" (what the button does, its text, icon, size) and "Слои" (its look)
            String[] tabNames = {Tr.t("Общая"), Tr.t("Слои")};
            for (int k = 0; k < 2; k++) {
                final int tab = k;
                TextView c = chip(tabNames[k], () -> {
                    panelTab = tab;
                    openPanel();
                });
                if (k == panelTab) {
                    android.graphics.drawable.GradientDrawable g = new android.graphics.drawable.GradientDrawable();
                    g.setColor(0xE0FF9F1C);
                    g.setCornerRadius(a.dp(6f));
                    c.setBackground(g);
                    c.setTextColor(0xFF1E1E1E);
                }
                head.addView(c);
            }
            TextView test = chip(Tr.t("Тест"), () -> { });
            test.setOnClickListener(null);
            final PadView tv = selected;
            test.setOnTouchListener((v, ev) -> {  // held: pressed; a tap: pressed for half a second
                switch (ev.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        removeCallbacks(testUp);
                        testView = tv;
                        tv.setTest(true);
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
        head.addView(x, new LinearLayout.LayoutParams(a.dp(40), a.dp(40)));
        // the panel stays clear of the selected element: on the left if the element is on the right
        LayoutParams lp = (LayoutParams) panelBox.getLayoutParams();
        lp.gravity = selected != null && element && selected.e.x > 0.55f ? Gravity.START : Gravity.END;
        panelBox.setLayoutParams(lp);
        panelBox.setVisibility(VISIBLE);
    }

    private void openPanel() {
        if (selected == null) return;
        reopen = this::openPanel;
        PadProfile.Element e = selected.e;
        startPanel(typeName(e.type), true);
        boolean looks = e.type.equals("BUTTON") || e.type.equals("CUSTOM_MENU");
        if (looks && panelTab == 1) {
            lookSection(e);
            return;
        }
        choice(Tr.t("Вид"), typeName(e.type), () -> pick(Tr.t("Вид"), PadProfile.TYPES, this::typeName, t -> {
            if (t.equals(e.type)) return;
            PadProfile.Element n = PadProfile.Element.of(t);
            PadProfile.forgetExtras(e);
            n.x = e.x;
            n.y = e.y;
            n.scale = e.scale;
            n.opacity = e.opacity;
            n.style = e.style;
            n.extra = e.extra;
            work.elements.set(work.elements.indexOf(e), n);
            rebuild(n);
            openPanel();
        }));
        switch (e.type) {
            case "BUTTON":
                hotkeys(e);
                check(Tr.t("Залипание (касание — нажать, ещё касание — отпустить)"), e.toggle, v -> e.toggle = v);
                check(Tr.t("Пока держишь — палец двигает мышь"), e.mouseMoveMode, v -> e.mouseMoveMode = v);
                break;
            case "D_PAD":
            case "STICK":
            case "TRACKPAD": {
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
                break;
            }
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
                choice(Tr.t("Вид колеса"), scrollName(e.scrollStyle), () -> pick(Tr.t("Вид колеса"), PadProfile.SCROLL_STYLES,
                        this::scrollName, sStyle -> {
                            e.scrollStyle = sStyle;
                            changed(e);
                        }));
                check(Tr.t("Вертикально"), e.orientation == 1, v -> e.orientation = v ? 1 : 0);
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
                for (int i = 0; i < e.bindings.length; i++) bindingRow(e, i, Tr.t("Кнопка") + " " + (i + 1));
                break;
            case "SIDE_DRAWER": {
                String[] sides = {"0", "1", "2", "3"};
                choice(Tr.t("Край экрана"), sideName(String.valueOf(e.drawerSide)), () -> pick(Tr.t("Край экрана"), sides, this::sideName, v -> {
                    e.drawerSide = Integer.parseInt(v);
                    changed(e);
                    openPanel();
                }));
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
                for (int i = 0; i < e.bindings.length; i++) bindingRow(e, i, Tr.t("Кнопка") + " " + (i + 1));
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
        if (e.type.equals("BUTTON") || e.type.equals("RADIAL_MENU") || e.type.equals("TRACKPAD") || e.type.equals("CUSTOM_MENU")) {
            text(Tr.t("Надпись (пусто — по клавишам)"), e.text, v -> {
                e.text = v;
                changed(e);
            });
            choice(Tr.t("Значок"), e.iconId == 0 ? Tr.t("нет") : "№ " + e.iconId, () -> pickIcon(e.iconId, id -> {
                e.iconId = id;
                changed(e);
                openPanel();
            }));
            slider(Tr.t("Размер значка, %"), 30, 200, Math.round(e.iconScale * 100), v -> {
                e.iconScale = v / 100f;
                changed(e);
            });
        }
        if (e.type.equals("BUTTON") || e.type.equals("CUSTOM_MENU")) {
            header(Tr.t("Размер и видимость"));
            slider(Tr.t("Общий размер, %"), 25, 300, Math.round(e.scale * 100), v -> {
                e.scale = v / 100f;
                changed(e);
                showInfo();
            });
            slider(Tr.t("Общая видимость, %"), 10, 100, Math.round(e.opacity * 100), v -> {
                e.opacity = v / 100f;
                selected.setAlpha(e.opacity);
            });
            return;  // size and visibility are in the form section
        }
        sizeAndVisibility(e);
    }

    private void sizeAndVisibility(PadProfile.Element e) {
        slider(Tr.t("Размер, %"), 25, 300, Math.round(e.scale * 100), v -> {
            e.scale = v / 100f;
            changed(e);
            showInfo();
        });
        slider(Tr.t("Видимость, %"), 10, 100, Math.round(e.opacity * 100), v -> {
            e.opacity = v / 100f;
            selected.setAlpha(e.opacity);
        });
    }

    // ---- the look of a button (PadProfile.Look): layer tabs; each layer its form, colours, press, glow, animation

    /** Which layer the look part of the panel sets: 0 the button, 1.. the layers under it. */
    private int layerTab;

    private static final int[] LAYER_COLORS = {0xFF4FC3F7, 0xFFBA68C8, 0xFF81C784, 0xFFFFB74D, 0xFFF06292, 0xFF90A4AE};

    private String layerName(int i) {
        return i == 0 ? Tr.t("Кнопка") : Tr.t("Слой") + " " + i;
    }

    private void lookSection(PadProfile.Element e) {
        PadProfile.Look l = e.look;
        if (layerTab >= l.layers.size()) layerTab = l.layers.size() - 1;
        // the tabs: the button, layer 1, 2 … (under it, 1 nearest; ◆ = a pressed look of another), "+" a new layer
        LinearLayout tabs = new LinearLayout(a);
        HorizontalScrollView ts = new HorizontalScrollView(a);
        ts.setHorizontalScrollBarEnabled(false);
        ts.addView(tabs);
        for (int i = 0; i < l.layers.size(); i++) {
            final int k = i;
            TextView t = chip((l.target(i) ? "◆ " : "") + layerName(i), () -> {
                layerTab = k;
                openPanel();
            });
            if (i == layerTab) {
                android.graphics.drawable.GradientDrawable g = new android.graphics.drawable.GradientDrawable();
                g.setColor(LAYER_COLORS[i % LAYER_COLORS.length]);
                g.setCornerRadius(a.dp(6f));
                t.setBackground(g);
                t.setTextColor(0xFF1E1E1E);
            }
            tabs.addView(t);
        }
        tabs.addView(chip("＋ " + Tr.t("Слой"), () -> {
            PadProfile.Layer n = PadProfile.Layer.copy(), lowest = l.layers.get(l.layers.size() - 1);
            n.corner = l.top().corner;
            n.rotation = l.top().rotation;
            n.aspect = l.top().aspect;
            n.scale = l.layers.size() == 1 ? 1.12f : lowest.scale + 0.12f;  // a bit bigger than the lowest
            l.layers.add(n);
            layerTab = l.layers.size() - 1;
            changed(e);
            openPanel();
        }));
        panel.addView(ts);
        final int i = layerTab;
        PadProfile.Layer y = l.layers.get(i);
        layerHeader((l.target(i) ? "◆ " : "") + layerName(i) + (i == 0 ? "" : " — " + Tr.t("под кнопкой")), LAYER_COLORS[i % LAYER_COLORS.length],
                i == 0 ? null : () -> {
                    l.layers.remove(i);
                    for (PadProfile.Layer o : l.layers) {  // the morphs keep pointing at the same layers
                        if (o.morph == i) o.morph = -1;
                        else if (o.morph > i) o.morph--;
                    }
                    layerTab = Math.min(i, l.layers.size() - 1);
                    changed(e);
                    openPanel();
                }, () -> {
                    try {
                        PadProfile.Layer n = new PadProfile.Layer().load(y.json());
                        n.morph = -1;
                        l.layers.add(n);
                        layerTab = l.layers.size() - 1;
                        changed(e);
                        openPanel();
                    } catch (org.json.JSONException ignored) {
                        // the layer's own values: no error
                    }
                });
        if (l.target(i)) note(Tr.t("◆ Это вид нажатия другого слоя: сам по себе не рисуется. Его видно кнопкой «Тест»."));

        panel.addView(title(Tr.t("Форма")));
        slider(Tr.t("Скругление, % (100 — круг)"), 0, 100, Math.round(y.corner * 100), v -> {
            y.corner = v / 100f;
            changed(e);
        });
        slider(Tr.t("Поворот, °"), 0, 359, Math.round(((y.rotation % 360) + 360) % 360), v -> {
            y.rotation = v;
            changed(e);
        });
        // −100 … 100: flat (wide, low) … stretched (narrow, high); 0 = as wide as high
        slider(Tr.t("Сплюснуть ↔ растянуть"), -100, 100, Math.round((float) (-Math.log(y.aspect) / Math.log(2) * 50)), v -> {
            y.aspect = (float) Math.pow(2, -v / 50.0);
            changed(e);
        });
        slider(Tr.t("Размер слоя, %"), 25, 250, Math.round(y.scale * 100), v -> {
            y.scale = v / 100f;
            changed(e);
        });

        header(Tr.t("Цвет"));
        colorRowA(Tr.t("Заливка (прозрачная — нет заливки)"), y.color, y.alpha, c -> y.color = c, v -> y.alpha = v);
        check(Tr.t("Контур"), y.line, v -> y.line = v);
        if (y.line) {
            segment(new String[] {"STYLE", "OWN"}, new String[] {Tr.t("Как в стиле профиля"), Tr.t("Свой цвет")},
                    y.lineColor < 0 ? "STYLE" : "OWN", v -> {
                        y.lineColor = v.equals("STYLE") ? -1 : 0xFFFFFF;
                        changed(e);
                    });
            if (y.lineColor >= 0) {
                colorRowA(Tr.t("Цвет контура"), y.lineColor, y.lineAlpha, c -> y.lineColor = c, v -> y.lineAlpha = v);
            }
        }

        header(Tr.t("При нажатии"));
        java.util.List<String> vals = new java.util.ArrayList<>(), names = new java.util.ArrayList<>();
        vals.add("-1");
        names.add(Tr.t("Нет"));
        for (int k = 0; k < l.layers.size(); k++) if (k != i) {
            vals.add(String.valueOf(k));
            names.add(layerName(k));
        }
        panel.addView(title(Tr.t("Превращается в (форма, цвета и свечение плавно перетекают):")));
        String cur = y.morph >= 0 && y.morph < l.layers.size() && y.morph != i ? String.valueOf(y.morph) : "-1";
        segmentScroll(vals.toArray(new String[0]), names.toArray(new String[0]), cur, v -> {
            y.morph = Integer.parseInt(v);
            if (y.morph >= 0 && l.layers.get(y.morph).morph == i) l.layers.get(y.morph).morph = -1;  // no loop of two
            changed(e);
        });
        if (cur.equals("-1")) slider(Tr.t("Размер при нажатии, % (минус — сжимается, плюс — растёт)"), -100, 100, Math.round(y.press * 100), v -> {
            y.press = v / 100f;
            changed(e);
        });
        slider(Tr.t("Время нажатия и превращения, мс"), 30, 1000, l.morphMs, v -> l.morphMs = v);

        header(Tr.t("Неон и эффект"));
        layerSection(e, y);

        header(Tr.t("Анимация в покое"));
        choice(Tr.t("Вид анимации"), animName(y.anim), () -> pick(Tr.t("Анимация"), PadProfile.ANIMS, this::animName, v -> {
            y.anim = v;
            changed(e);
        }));
        if (!y.anim.equals("NONE")) {
            slider(Tr.t("Скорость, оборотов в 10 с"), 1, 30, Math.max(1, Math.round(y.animSpeed * 10)), v -> {
                y.animSpeed = v / 10f;
                changed(e);
            });
            if (!y.anim.equals("SPIN")) slider(Tr.t("Сила, %"), 0, 100, Math.round(y.animAmount * 100), v -> {
                y.animAmount = v / 100f;
                changed(e);
            });
        }
    }

    private String animName(String v) {
        switch (v) {
            case "PULSE": return Tr.t("Пульс (дышит размером)");
            case "BREATHE": return Tr.t("Дыхание (яркость)");
            case "SPIN": return Tr.t("Вращение");
            case "FLICKER": return Tr.t("Мерцание (как неоновая лампа)");
            case "WAVE": return Tr.t("Волна (блик пробегает)");
            default: return Tr.t("Нет");
        }
    }

    /** As segment, but a row that scrolls sideways (many choices). */
    private void segmentScroll(String[] values, String[] names, String current, Got<String> got) {
        LinearLayout row = new LinearLayout(a);
        for (int k = 0; k < values.length; k++) {
            final String v = values[k];
            TextView c = chip(names[k], () -> {
                got.got(v);
                if (reopen != null) reopen.run();
            });
            if (v.equals(current)) {
                android.graphics.drawable.GradientDrawable g = new android.graphics.drawable.GradientDrawable();
                g.setColor(0xE0FF9F1C);
                g.setCornerRadius(a.dp(6f));
                c.setBackground(g);
                c.setTextColor(0xFF1E1E1E);
            }
            row.addView(c);
        }
        HorizontalScrollView sv = new HorizontalScrollView(a);
        sv.setHorizontalScrollBarEnabled(false);
        sv.addView(row);
        panel.addView(sv);
    }

    /** A coloured band with the layer's name (and its bin): the rows under it set that layer. */
    private void layerHeader(String s, int color, Runnable delete, Runnable copy) {
        LinearLayout row = new LinearLayout(a);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setBackgroundColor(color);
        TextView t = new TextView(a);
        t.setText(s);
        t.setTextSize(14);
        t.setTextColor(0xFF1E1E1E);
        t.setPadding(a.dp(8), a.dp(4), a.dp(8), a.dp(4));
        row.addView(t, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        if (copy != null) {
            TextView cp = chip("⧉", copy);
            cp.setContentDescription(Tr.t("Копия слоя"));
            row.addView(cp);
        }
        if (delete != null) {
            TextView bin = chip("🗑", delete);
            bin.setContentDescription(Tr.t("Удалить слой"));
            row.addView(bin);
        }
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.topMargin = a.dp(8);
        panel.addView(row, lp);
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
            segment(new String[] {"PRESS", "ALWAYS"}, new String[] {Tr.t("При нажатии"), Tr.t("Всегда")}, y.neonPress ? "PRESS" : "ALWAYS",
                    v -> {
                        y.neonPress = v.equals("PRESS");
                        changed(e);
                    });
            segment(new String[] {"UNDER", "OVER"}, new String[] {Tr.t("Под фигурой"), Tr.t("Поверх")}, y.neonOver ? "OVER" : "UNDER", v -> {
                y.neonOver = v.equals("OVER");
                changed(e);
            });
        }
        panel.addView(title(Tr.t("Эффект")));
        segment(PadProfile.FX, new String[] {Tr.t("Нет"), Tr.t("Блум"), Tr.t("Градиент"), Tr.t("Круговой")}, y.fx, v -> {
            y.fx = v;
            changed(e);
        });
        if (!y.fx.equals("NONE")) {
            slider(Tr.t("Сила эффекта, %"), 0, 100, Math.round(y.fxStrength * 100), v -> {
                y.fxStrength = v / 100f;
                changed(e);
            });
            colorRow(y.fx.equals("BLOOM") ? Tr.t("Цвет свечения") : Tr.t("Второй цвет градиента"), y.fxColor, c -> {
                y.fxColor = c;
                changed(e);
            });
        }
    }

    /** A bold line between the panel's parts. */
    private void header(String s) {
        TextView t = new TextView(a);
        t.setText(s);
        t.setTextSize(14);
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
            if (v.equals(current)) {
                android.graphics.drawable.GradientDrawable g = new android.graphics.drawable.GradientDrawable();
                g.setColor(0xE0FF9F1C);
                g.setCornerRadius(a.dp(6f));
                c.setBackground(g);
                c.setTextColor(0xFF1E1E1E);
            }
            row.addView(c, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        }
        panel.addView(row);
    }

    private void changed(PadProfile.Element e) {
        pads.place();
        for (PadView v : pads.views) v.invalidate();
    }

    // ---- the style panel: the whole profile, or the selected element's own (empty fields: the profile's)

    private void stylePanel() {
        reopen = this::stylePanel;
        boolean own = selected != null;
        PadProfile.Style s = own ? selected.e.style : work.style;
        PadProfile.Style eff = PadProfile.Style.resolve(work.style, own ? s : null);
        startPanel(own ? Tr.t("Стиль элемента") : Tr.t("Стиль профиля"), false);
        note(own ? Tr.t("Только для выбранного элемента. Сбросить — взять стиль профиля.")
                : Tr.t("Для всех элементов. Чтобы менять один элемент — выбери его и нажми «Стиль»."));
        check(Tr.t("Контур"), eff.showOutline, v -> { s.showOutline = v; redraw(); });
        colorRowA(Tr.t("Цвет контура"), eff.outlineColor, eff.outlineAlpha, c -> s.outlineColor = c, v -> s.outlineAlpha = v);
        colorRowA(Tr.t("Цвет надписи и значка"), eff.contentColor, eff.contentAlpha, c -> s.contentColor = c, v -> s.contentAlpha = v);
        check(Tr.t("Значки в цвет надписи"), eff.iconFilter, v -> { s.iconFilter = v; redraw(); });
        check(Tr.t("Значки чёрно-белые"), eff.iconGray, v -> { s.iconGray = v; redraw(); });
        colorRow(Tr.t("Цвет подсветки"), eff.glowColor, c -> { s.glowColor = c; redraw(); });
        slider(Tr.t("Подсветка, %"), 0, 100, Math.round(eff.glowStrength * 100), v -> { s.glowStrength = v / 100f; redraw(); });
        if (!own) slider(Tr.t("Скорость курсора, %"), 25, 400, Math.round(work.cursorSpeed * 100), v -> work.cursorSpeed = v / 100f);
        TextView reset = chip(own ? Tr.t("Сбросить к стилю профиля") : Tr.t("Сбросить стиль профиля"), () -> {
            if (own) selected.e.style = new PadProfile.Style();
            else work.style = new PadProfile.Style();
            redraw();
            stylePanel();
        });
        panel.addView(reset);
    }

    private void redraw() {
        for (PadView v : pads.views) v.invalidate();
    }

    // ---- profiles

    private void profileMenu() {
        String[] items = {Tr.t("Выбрать другой"), Tr.t("Новый пустой"), Tr.t("Копия этого"), Tr.t("Переименовать"), Tr.t("Удалить этот")};
        new AlertDialog.Builder(a).setTitle(work.name).setItems(items, (d, i) -> {
            switch (i) {
                case 0: {
                    List<PadProfile> list = PadProfile.list();
                    String[] names = new String[list.size()];
                    for (int k = 0; k < names.length; k++) names[k] = list.get(k).name;
                    new AlertDialog.Builder(a).setTitle(Tr.t("Профиль")).setItems(names, (d2, k) -> switchTo(list.get(k))).show();
                    break;
                }
                case 1: {
                    PadProfile p = new PadProfile();
                    p.name = Tr.t("Новый профиль");
                    p.file = PadProfile.freeFile();
                    saveNew(p);
                    break;
                }
                case 2: {
                    PadProfile p = work.copy();
                    p.name = work.name + " " + Tr.t("(копия)");
                    p.file = PadProfile.freeFile();
                    saveNew(p);
                    break;
                }
                case 3:
                    ask(Tr.t("Имя профиля"), work.name, n -> {
                        if (!n.trim().isEmpty()) work.name = n.trim();
                        showInfo();
                    });
                    break;
                default:
                    new AlertDialog.Builder(a).setMessage(Tr.t("Удалить профиль «") + work.name + "»?")
                            .setPositiveButton(Tr.t("Удалить"), (d3, w) -> {
                                if (!new java.io.File(PadProfile.dir(), work.file).delete()) toast(Tr.t("Не удалён"));
                                List<PadProfile> rest = PadProfile.list();
                                if (rest.isEmpty()) {
                                    PadProfile.installBundled(a);
                                    rest = PadProfile.list();
                                }
                                if (!rest.isEmpty()) switchTo(rest.get(0));
                            })
                            .setNegativeButton(Tr.t("Нет"), null).show();
                    break;
            }
        }).show();
    }

    /** The profile p in the editor (the current one's changes are dropped). */
    private void switchTo(PadProfile p) {
        PadControls.choose(a, p.file);
        original = p.copy();
        work = p.copy();
        pads.apply(work);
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
            String t = !n.text.isEmpty() ? n.text : n.binding.equals(PadBinding.NONE) ? Tr.t("(пусто)") : PadBinding.label(n.binding);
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
            list.add(n);
            changed(e);
            openNode(e, n);
        }));
    }

    private void openNode(PadProfile.Element e, PadProfile.Node n) {
        reopen = () -> openNode(e, n);
        startPanel(Tr.t("Кнопка меню"), true);
        panel.addView(chip("← " + (n.parent == null ? Tr.t("К меню") : Tr.t("К родительской кнопке")), () -> {
            if (n.parent == null) openPanel();
            else openNode(e, n.parent);
        }));
        String b = n.binding;
        choice(Tr.t("Клавиша"), b.equals(PadBinding.NONE) ? Tr.t("нет") : PadBinding.label(b) + "  (" + b + ")", () -> {
            String[] vals = PadBinding.all().toArray(new String[0]);
            pick(Tr.t("Клавиша"), vals, v -> v.equals(PadBinding.NONE) ? Tr.t("— нет —") : PadBinding.label(v) + "   " + v, v -> {
                n.binding = v;
                changed(e);
                openNode(e, n);
            });
        });
        text(Tr.t("Надпись (пусто — по клавише)"), n.text, v -> {
            n.text = v;
            changed(e);
        });
        choice(Tr.t("Значок"), n.iconId == 0 ? Tr.t("нет") : "№ " + n.iconId, () -> pickIcon(n.iconId, id -> {
            n.iconId = id;
            changed(e);
            openNode(e, n);
        }));
        choice(Tr.t("Форма"), shapeName(n.shape), () -> pick(Tr.t("Форма"), PadProfile.SHAPES, this::shapeName, v -> {
            n.shape = v;
            changed(e);
        }));
        slider(Tr.t("Размер"), 10, 80, Math.round(n.size * 10), v -> {
            n.size = v / 10f;
            changed(e);
        });
        slider(Tr.t("Сдвиг вбок (−20…20)"), -40, 40, Math.round(n.dx * 2), v -> {
            n.dx = v / 2f;
            changed(e);
        });
        slider(Tr.t("Сдвиг вниз (−20…20)"), -40, 40, Math.round(n.dy * 2), v -> {
            n.dy = v / 2f;
            changed(e);
        });
        nodeList(e, n, n.children);
        panel.addView(chip(Tr.t("Удалить кнопку"), () -> {
            (n.parent == null ? e.nodes : n.parent.children).remove(n);
            changed(e);
            if (n.parent == null) openPanel();
            else openNode(e, n.parent);
        }));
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
        new AlertDialog.Builder(a).setTitle(title).setItems(names, (d, i) -> {
            got.got(values[i]);
            if (reopen != null && panelBox.getVisibility() == VISIBLE) reopen.run();
        }).show();
    }

    /** Makes the panel shown now again (after a pick its rows show the new values). */
    private Runnable reopen;

    /**
     * A button's hot keys, pressed together: a row per key (its name, "Выбрать", the bin) and "＋ Горячая клавиша".
     * The file keeps Factory's four places: the keys first, NONE after them.
     */
    private void hotkeys(PadProfile.Element e) {
        panel.addView(title(Tr.t("Горячие клавиши (нажимаются вместе)")));
        java.util.List<String> keys = new java.util.ArrayList<>();
        for (String b : e.bindings) if (!b.equals(PadBinding.NONE)) keys.add(b);
        if (keys.isEmpty()) note(Tr.t("Нет клавиш: кнопка ничего не нажимает."));
        for (int i = 0; i < keys.size(); i++) {
            final int at = i;
            LinearLayout row = new LinearLayout(a);  // the bin, "Выбрать", the key
            row.setGravity(Gravity.CENTER_VERTICAL);
            TextView bin = chip("🗑", () -> {
                keys.remove(at);
                setHotkeys(e, keys);
                openPanel();
            });
            bin.setContentDescription(Tr.t("Удалить"));
            row.addView(bin);
            row.addView(chip(Tr.t("Выбрать"), () -> pickBinding(Tr.t("Горячая клавиша"), v -> {
                keys.set(at, v);
                setHotkeys(e, keys);
            })));
            TextView name = new TextView(a);
            name.setText(PadBinding.label(keys.get(i)) + "  (" + keys.get(i) + ")");
            name.setTextSize(14);
            name.setTextColor(Color.WHITE);
            name.setPadding(a.dp(6), 0, 0, 0);
            row.addView(name, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
            panel.addView(row);
        }
        if (keys.size() < 4) panel.addView(chip("＋ " + Tr.t("Горячая клавиша"), () -> pickBinding(Tr.t("Горячая клавиша"), v -> {
            keys.add(v);
            setHotkeys(e, keys);
        })));
    }

    private void setHotkeys(PadProfile.Element e, java.util.List<String> keys) {
        String[] b = new String[Math.max(4, keys.size())];
        java.util.Arrays.fill(b, PadBinding.NONE);
        for (int i = 0; i < keys.size(); i++) b[i] = keys.get(i);
        e.bindings = b;
        changed(e);
    }

    /** The list of keys and mouse actions (no "none": a key is removed with the bin). */
    private void pickBinding(String title, Got<String> got) {
        java.util.List<String> all = PadBinding.all();
        all.remove(PadBinding.NONE);
        pick(title, all.toArray(new String[0]), v -> PadBinding.label(v) + "   " + v, got);
    }

    private void bindingRow(PadProfile.Element e, int i, String title) {
        String b = e.binding(i);
        choice(title, b.equals(PadBinding.NONE) ? Tr.t("нет") : PadBinding.label(b) + "  (" + b + ")", () -> {
            List<String> all = PadBinding.all();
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
        String[] rows = new String[PadIcons.ROW_NAMES.length + 1];
        rows[0] = Tr.t("— без значка —");
        for (int i = 0; i < PadIcons.ROW_NAMES.length; i++) rows[i + 1] = Tr.t(PadIcons.ROW_NAMES[i]);
        new AlertDialog.Builder(a).setTitle(Tr.t("Значок")).setItems(rows, (d, i) -> {
            if (i == 0) {
                got.got(0);
                return;
            }
            List<Integer> ids = pads.icons.row(i - 1);
            if (ids.isEmpty()) {
                toast(Tr.t("Значков нет: игра не найдена"));
                return;
            }
            android.widget.GridLayout grid = new android.widget.GridLayout(a);
            grid.setColumnCount(6);
            ScrollView sv = new ScrollView(a);
            sv.addView(grid);
            AlertDialog dlg = new AlertDialog.Builder(a).setTitle(rows[i]).setView(sv).setNegativeButton(Tr.t("Отмена"), null).create();
            int size = a.dp(46);
            for (int id : ids) {
                View cell;
                android.graphics.Bitmap bm = pads.icons.get(id);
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
                cell.setBackgroundColor(id == current ? 0x66FF9F1C : 0x22000000);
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
        }).show();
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
            default: return t;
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
        bar.addView(chip(text, r));
    }

    private TextView chip(String text, Runnable r) {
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
        EditText e = new EditText(a);
        e.setText(value);
        e.setSingleLine(true);
        e.setSelectAllOnFocus(true);
        new AlertDialog.Builder(a).setTitle(title).setView(e)
                .setPositiveButton("OK", (d, w) -> got.got(e.getText().toString()))
                .setNegativeButton(Tr.t("Отмена"), null).show();
    }

    private void toast(String s) {
        android.widget.Toast.makeText(a, s, android.widget.Toast.LENGTH_SHORT).show();
    }
}
