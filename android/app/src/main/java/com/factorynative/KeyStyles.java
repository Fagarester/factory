package com.factorynative;

/**
 * The looks of the on-screen keys (184 styles in 16 tabs): colours, edges, icons, effects. Data only; drawing is in
 * GameActivity (background, paintKey) and KeyIcon / Effect.
 */
final class KeyStyles {
    private KeyStyles() {}


    static final int FX_NONE = 0, FX_RIVETS = 1, FX_STRIPES = 2, FX_GRID = 3, FX_GLOW = 4, FX_SLATS = 5, FX_SCAN = 6,
            FX_DOTS = 7, FX_HATCH = 8, FX_TILES = 9, FX_LEFTBAR = 10,
            FX_CORNERS = 11, FX_WAVES = 12, FX_CIRCUIT = 13, FX_SHINE = 14, FX_NOISE = 15, FX_DOUBLE = 16,
            FX_TOPBAR = 17, FX_CHEVRON = 18;

    /** Colours of one look (argb ints, sizes in dp). Set with the chained methods. */
    static final class KeyStyle {
        final String name;
        final int top, bottom, stroke, text;        // normal key: fill gradient, edge, label
        final int pTop, pBottom, pStroke, pText;    // pressed key
        final int radius, strokeDp;
        int highlight, lowlight;                    // 1 dp lines inside the top / bottom edge (0 = none)
        boolean bold, shadow, mono, icons;
        int iconSet;                                // icon look, see KeyIcon
        int iconColor, iconDp = 20;                 // icon colour (0 = label colour), icon size
        boolean caps, noLabel, circle;              // CAPS labels; icon without label; round key
        int effect = FX_NONE, effectColor;          // rivets / hazard stripes / grid / glow on the key
        int ring, knob, wheelBg, wheelFg, accent;   // stick, wheel popup, checkbox tint
        int panelTop, panelBottom, panelText;       // background of the picker and touch/cursor switch

        KeyStyle(String name, int top, int bottom, int stroke, int text,
                 int pTop, int pBottom, int pStroke, int pText, int radius, int strokeDp) {
            this.name = name; this.top = top; this.bottom = bottom; this.stroke = stroke; this.text = text;
            this.pTop = pTop; this.pBottom = pBottom; this.pStroke = pStroke; this.pText = pText;
            this.radius = radius; this.strokeDp = strokeDp;
            ring = (stroke & 0xFFFFFF) | 0xAA000000;
            knob = (pTop & 0xFFFFFF) | 0x88000000;
            wheelBg = bottom;
            wheelFg = text;
            accent = pTop | 0xFF000000;
            panelTop = top; panelBottom = bottom; panelText = text;
        }

        KeyStyle bevel(int hi, int lo) { highlight = hi; lowlight = lo; return this; }
        KeyStyle bold() { bold = true; return this; }
        KeyStyle shadow() { shadow = true; return this; }
        KeyStyle mono() { mono = true; return this; }
        KeyStyle icons() { return icons(0); }
        KeyStyle icons(int set) { icons = true; iconSet = set; return this; }
        KeyStyle iconColor(int c) { iconColor = c; return this; }
        KeyStyle iconDp(int d) { iconDp = d; return this; }
        KeyStyle caps() { caps = true; return this; }
        KeyStyle noLabel() { noLabel = true; return this; }
        KeyStyle circle() { circle = true; return this; }
        KeyStyle fx(int e, int c) { effect = e; effectColor = c; return this; }
        KeyStyle stick(int r, int k) { ring = r; knob = k; return this; }
        KeyStyle accent(int a) { accent = a; return this; }
        KeyStyle panel(int t, int b, int txt) { panelTop = t; panelBottom = b; panelText = txt; wheelBg = b; wheelFg = txt; return this; }
        /** The dark grey game frame with cream text. */
        KeyStyle gameFrame() { return panel(0xF0414041, 0xF0313031, 0xFFFFE6C0); }
    }

    static final KeyStyle[] STYLES = {
        // As the original game GUI: light grey bevelled buttons with black bold text,
        // orange when pressed; panels are the dark grey game frames with cream titles.
        new KeyStyle("Factorio", 0xF29A9A9A, 0xF27C7C7C, 0xFF1E1E1E, 0xFF000000,
                0xFFFFC85A, 0xFFF29A1F, 0xFF1E1E1E, 0xFF000000, 2, 1)
                .bevel(0xB0E0E0E0, 0x70000000).bold().gameFrame().stick(0xAAE0E0E0, 0xCCF29A1F).accent(0xFFF29A1F),
        // Factorio-like dark: grey panels, orange when pressed
        new KeyStyle("Завод", 0xDD5C5C5C, 0xDD363636, 0xFF141414, 0xFFFFFFFF,
                0xFFFFB347, 0xFFE0880F, 0xFF5A3300, 0xFF1A1000, 3, 1)
                .bevel(0x50FFFFFF, 0).bold().shadow().stick(0x99D8D8D8, 0xCCE8962A).accent(0xFFFFA52E),
        // Frosted glass: light, rounded, thin white edge
        new KeyStyle("Стекло", 0x40FFFFFF, 0x26FFFFFF, 0x99FFFFFF, 0xFFFFFFFF,
                0xCCFFFFFF, 0xB3FFFFFF, 0xFFFFFFFF, 0xFF111111, 14, 1)
                .shadow().stick(0xAAFFFFFF, 0x66FFFFFF).accent(0xFFFFFFFF),
        // Neon: dark pills with a cyan outline, filled cyan when pressed
        new KeyStyle("Неон", 0xC00A1218, 0xC0060A0E, 0xFF19E3FF, 0xFF8AF4FF,
                0xF019E3FF, 0xF012B8D0, 0xFFC8FAFF, 0xFF00141A, 21, 2).bold(),
        // Shadow: flat dark, no edge
        new KeyStyle("Тень", 0x88000000, 0x88000000, 0x00000000, 0xFFFFFFFF,
                0xE6FFFFFF, 0xE6FFFFFF, 0x00000000, 0xFF000000, 8, 0)
                .stick(0x88FFFFFF, 0x66FFFFFF).accent(0xFFFFFFFF),
        // Outline: almost transparent, thick white edge
        new KeyStyle("Контур", 0x14000000, 0x14000000, 0xCCFFFFFF, 0xFFFFFFFF,
                0xDDFFFFFF, 0xDDFFFFFF, 0xFFFFFFFF, 0xFF000000, 6, 2)
                .bold().shadow().panel(0x66000000, 0x66000000, 0xFFFFFFFF),
        // Khaki: olive military panels, sand when pressed
        new KeyStyle("Хаки", 0xD8525A26, 0xD8363C17, 0xFF15170A, 0xFFEDE6B8,
                0xFFDCC872, 0xFFB9A24A, 0xFF3A3210, 0xFF1A1806, 4, 1)
                .bevel(0x40FFFFE0, 0x50000000).bold().shadow(),
        // Space: navy with a blue edge
        new KeyStyle("Космос", 0xD81E2E52, 0xD80F1932, 0xFF4F82D6, 0xFFD3E3FF,
                0xFF5AA0F0, 0xFF3478D0, 0xFFCFE4FF, 0xFF06142A, 10, 1).shadow(),
        // Signal: dark red, bright red when pressed
        new KeyStyle("Сигнал", 0xD8481414, 0xD8280808, 0xFFE04848, 0xFFFFD6D6,
                0xFFFF5A4A, 0xFFD02E22, 0xFFFFD0C8, 0xFF200000, 6, 1).bold(),
        // Terminal: black with green monospace text
        new KeyStyle("Терминал", 0xD8000A02, 0xD8000A02, 0xFF33FF66, 0xFF33FF66,
                0xFF33FF66, 0xFF22CC4C, 0xFF33FF66, 0xFF001A06, 0, 1).mono().bold(),
        // Copper: copper plates
        new KeyStyle("Медь", 0xE6C27C42, 0xE6814A22, 0xFF3A1E0A, 0xFFFFFFFF,
                0xFFFFCB8A, 0xFFE89A50, 0xFF3A1E0A, 0xFF2A1404, 4, 1)
                .bevel(0x70FFE0C0, 0x60000000).bold().shadow(),
        // Steel: light steel plates with dark text, yellow when pressed
        new KeyStyle("Сталь", 0xE6C4CBD2, 0xE67E868F, 0xFF22262A, 0xFF101418,
                0xFFFFE27A, 0xFFF0C030, 0xFF22262A, 0xFF101418, 4, 1)
                .bevel(0xA0FFFFFF, 0x60000000).bold().accent(0xFFF0C030),
        // Belt: yellow transport belt, dark when pressed
        new KeyStyle("Конвейер", 0xE6F5C842, 0xE6CC9C1C, 0xFF261C00, 0xFF1A1200,
                0xFF3A3A3A, 0xFF242424, 0xFFF5C842, 0xFFF5C842, 3, 1)
                .bevel(0x80FFF0B0, 0x50000000).bold()
                .panel(0xE0303030, 0xE0242424, 0xFFF5C842).accent(0xFFF5C842),

        // ---- Factorio set: icons on the keys, game frames, borders and effects
        // Inventory slot: recessed dark square, cream icons
        new KeyStyle("Ф: Слот", 0xF0232323, 0xF0353535, 0xFF101010, 0xFFE8DCC0,
                0xFFFFC85A, 0xFFF29A1F, 0xFF1E1E1E, 0xFF000000, 0, 1)
                .bevel(0xA0000000, 0x40FFFFFF).bold().icons().gameFrame().accent(0xFFF29A1F),
        // Window: dark frame with rivets, cream text, orange when pressed
        new KeyStyle("Ф: Окно", 0xF0464546, 0xF0313031, 0xFF0E0E0E, 0xFFFFE6C0,
                0xFFFFC85A, 0xFFF29A1F, 0xFF1E1E1E, 0xFF000000, 2, 1)
                .bevel(0x50FFFFFF, 0x90000000).bold().icons().fx(FX_RIVETS, 0xFF9A9A9A).gameFrame().accent(0xFFF29A1F),
        // Green confirm button of the game
        new KeyStyle("Ф: Зелёная", 0xF270C062, 0xF2469E3A, 0xFF1E1E1E, 0xFF000000,
                0xFFA8EC84, 0xFF74C850, 0xFF1E1E1E, 0xFF000000, 2, 1)
                .bevel(0xB0D8F8C8, 0x70000000).bold().icons().gameFrame().accent(0xFF74C850),
        // Red cancel button of the game
        new KeyStyle("Ф: Красная", 0xF2E2523F, 0xF2B0301F, 0xFF1E1E1E, 0xFF000000,
                0xFFFF8A6A, 0xFFE2523F, 0xFF1E1E1E, 0xFF000000, 2, 1)
                .bevel(0xB0FFC8B8, 0x70000000).bold().icons().gameFrame().accent(0xFFFF6A50),
        // Hazard concrete: yellow and black stripes around a dark key
        new KeyStyle("Ф: Опасность", 0xF0303030, 0xF0262626, 0xFF101010, 0xFFF5C842,
                0xFFF5C842, 0xFFD8A820, 0xFF101010, 0xFF101010, 2, 1)
                .bold().icons().fx(FX_STRIPES, 0xFFF5C842).gameFrame().accent(0xFFF5C842),
        // Blueprint: blue paper with a grid, white lines
        new KeyStyle("Ф: Чертёж", 0xE02A5486, 0xE01C3C66, 0xFFB8D4F4, 0xFFFFFFFF,
                0xFFE8F2FF, 0xFFC4DCF8, 0xFFFFFFFF, 0xFF1C3C66, 2, 1)
                .bold().icons().fx(FX_GRID, 0x30FFFFFF).panel(0xE02A5486, 0xE01C3C66, 0xFFFFFFFF).accent(0xFFB8D4F4),
        // Vulcanus: dark rock with lava glow
        new KeyStyle("Вулканус", 0xF02C1610, 0xF0180A06, 0xFFE0602A, 0xFFFFB070,
                0xFFFF8A3A, 0xFFD24E12, 0xFFFFD0A0, 0xFF1A0600, 3, 1)
                .bold().shadow().icons().fx(FX_GLOW, 0xC0FF5A10).gameFrame().accent(0xFFFF7A2A),
        // Fulgora: purple night with lightning blue
        new KeyStyle("Фулгора", 0xF02A1A3C, 0xF0160C26, 0xFFB078FF, 0xFFE4D0FF,
                0xFFC898FF, 0xFF8E52E8, 0xFFF0E4FF, 0xFF10041E, 3, 1)
                .bold().shadow().icons().fx(FX_GLOW, 0x907AA8FF).gameFrame().accent(0xFFB078FF),
        // Gleba: organic green with pink edges, round
        new KeyStyle("Глеба", 0xF02A3C1E, 0xF0182612, 0xFFD87A9C, 0xFFCCEAA4,
                0xFFF0A4C0, 0xFFD87A9C, 0xFFFFE0EA, 0xFF1E0A12, 12, 1)
                .bold().shadow().icons().fx(FX_GLOW, 0x8070C040).gameFrame().accent(0xFFD87A9C),
        // Aquilo: ice blue with frost on top, dark text
        new KeyStyle("Аквило", 0xF0D8E8F4, 0xF094B0CC, 0xFF2A4058, 0xFF102030,
                0xFF5AB4EC, 0xFF2E86C4, 0xFFE8F6FF, 0xFFFFFFFF, 3, 1)
                .bevel(0xE0FFFFFF, 0x60000000).bold().icons().fx(FX_RIVETS, 0xFF5A7894)
                .panel(0xF03A5470, 0xF0243A52, 0xFFE8F6FF).accent(0xFF5AB4EC),
        // Night: dark key, lamp light from above, cream icons
        new KeyStyle("Ф: Ночь", 0xF0141414, 0xF00A0A0A, 0xFF3A3A3A, 0xFFFFE6A0,
                0xFFFFE07A, 0xFFE8B430, 0xFF3A3A3A, 0xFF000000, 4, 1)
                .bold().icons().fx(FX_GLOW, 0x60FFD27A).gameFrame().stick(0x88FFE6A0, 0x88FFD060).accent(0xFFFFD060),

        // ---- materials: icon set 1 (thick blocky lines)
        new KeyStyle("Железо", 0xF08C9AA8, 0xF0586674, 0xFF1C2228, 0xFF0E141A,
                0xFFC8D6E4, 0xFF9AAABA, 0xFF1C2228, 0xFF000000, 2, 1)
                .bevel(0xB0E0ECF8, 0x70000000).bold().icons(1).gameFrame().accent(0xFF9AAABA),
        new KeyStyle("Уголь", 0xF0262626, 0xF0101010, 0xFF000000, 0xFFC4C4C4,
                0xFF6A6A6A, 0xFF484848, 0xFF000000, 0xFFFFFFFF, 4, 1)
                .bevel(0x40FFFFFF, 0).bold().shadow().icons(1).fx(FX_GLOW, 0x30FFFFFF).gameFrame().accent(0xFFC4C4C4),
        new KeyStyle("Камень", 0xF0B8A882, 0xF0857654, 0xFF2A2418, 0xFF1E180C,
                0xFFE2D4AE, 0xFFC0B088, 0xFF2A2418, 0xFF000000, 3, 1)
                .bevel(0x90F0E8D0, 0x60000000).bold().icons(1).gameFrame().accent(0xFFE2D4AE),
        new KeyStyle("Уран", 0xF0142614, 0xF00A160A, 0xFF5CFF4A, 0xFF9CFF8A,
                0xFF7CFF5A, 0xFF40D02A, 0xFFD0FFC8, 0xFF052005, 6, 1)
                .bold().icons(1).fx(FX_GLOW, 0x9050FF30).gameFrame(),
        new KeyStyle("Пластик", 0xF0F4F4F4, 0xF0CFCFCF, 0xFF5A5A5A, 0xFF202020,
                0xFFFFC85A, 0xFFF29A1F, 0xFF5A5A5A, 0xFF000000, 10, 1)
                .bevel(0xFFFFFFFF, 0x40000000).bold().icons(1).panel(0xF0E8E8E8, 0xF0C4C4C4, 0xFF202020).accent(0xFFF29A1F),

        // ---- science packs: icon set 2 (icons in a round badge)
        new KeyStyle("Кр. наука", 0xF0C83228, 0xF08A1A12, 0xFF2A0806, 0xFFFFE0D8,
                0xFFFF6A5A, 0xFFD83A2C, 0xFF2A0806, 0xFF000000, 4, 1)
                .bevel(0x70FFB0A0, 0x70000000).bold().shadow().icons(2).gameFrame(),
        new KeyStyle("Зел. наука", 0xF04AB03A, 0xF02A7020, 0xFF0A2006, 0xFFE8FFE0,
                0xFF8AE870, 0xFF5AC040, 0xFF0A2006, 0xFF000000, 4, 1)
                .bevel(0x70C8FFB0, 0x70000000).bold().shadow().icons(2).gameFrame(),
        new KeyStyle("Син. наука", 0xF02A6ED8, 0xF01A4490, 0xFF061430, 0xFFE0ECFF,
                0xFF6AA8FF, 0xFF3A7AE0, 0xFF061430, 0xFF000000, 4, 1)
                .bevel(0x70B0D0FF, 0x70000000).bold().shadow().icons(2).gameFrame(),
        new KeyStyle("Фиол. наука", 0xF09A3AC8, 0xF0622080, 0xFF1E0628, 0xFFF4E0FF,
                0xFFC87AF0, 0xFF9A4AD0, 0xFF1E0628, 0xFF000000, 4, 1)
                .bevel(0x70E8C0FF, 0x70000000).bold().shadow().icons(2).gameFrame(),
        new KeyStyle("Жёлт. наука", 0xF0E8C030, 0xF0A88418, 0xFF2A2006, 0xFF201800,
                0xFFFFE680, 0xFFF0C840, 0xFF2A2006, 0xFF000000, 4, 1)
                .bevel(0x90FFF4C0, 0x60000000).bold().icons(2).gameFrame().accent(0xFFF0C840),

        // ---- buildings: icon set 3 (dark icons on a filled signal square)
        new KeyStyle("Сборщик", 0xF0606A72, 0xF03C444C, 0xFF14181C, 0xFFF0D060,
                0xFFF0D060, 0xFFD0A830, 0xFF14181C, 0xFF000000, 3, 1)
                .bevel(0x60FFFFFF, 0x80000000).bold().icons(3).fx(FX_RIVETS, 0xFF8A949C).gameFrame().accent(0xFFF0D060),
        new KeyStyle("Печь", 0xF05A4A3A, 0xF0302418, 0xFF140E08, 0xFFFFC890,
                0xFFFFA040, 0xFFE07020, 0xFF140E08, 0xFF000000, 4, 1)
                .bold().shadow().icons(3).fx(FX_GLOW, 0xB0FF7A20).gameFrame(),
        new KeyStyle("Ж/д", 0xF04A443A, 0xF02C2822, 0xFF100E0A, 0xFFE0D8C8,
                0xFFC8C0B0, 0xFF9A9284, 0xFF100E0A, 0xFF000000, 1, 1)
                .bevel(0x30FFFFFF, 0x80000000).bold().icons(3).fx(FX_SLATS, 0x50000000).gameFrame().accent(0xFFC8C0B0),
        new KeyStyle("Солн. панель", 0xF0202C48, 0xF0141C30, 0xFF8A94A8, 0xFFC8D8FF,
                0xFF6A8AD8, 0xFF4A68B8, 0xFFC8D8FF, 0xFFFFFFFF, 1, 1)
                .bold().icons(3).fx(FX_GRID, 0x50A0B8F0).gameFrame().accent(0xFF6A8AD8),
        new KeyStyle("Реактор", 0xF0384238, 0xF0222A22, 0xFF0E120E, 0xFFB8FF9A,
                0xFF9AFF6A, 0xFF60D040, 0xFF0E120E, 0xFF000000, 6, 1)
                .bevel(0x40FFFFFF, 0x80000000).bold().icons(3).fx(FX_RIVETS, 0xFF6A7A6A).gameFrame().accent(0xFF9AFF6A),

        // ---- moods: icon set 4 (thin glowing lines)
        new KeyStyle("Кусаки", 0xF03A2018, 0xF0201008, 0xFFC0603A, 0xFFFFB090,
                0xFFE07A4A, 0xFFB04A20, 0xFFFFD0B0, 0xFF000000, 12, 1)
                .bold().shadow().icons(4).fx(FX_GLOW, 0x80B03A1A).gameFrame(),
        new KeyStyle("Пустыня", 0xF0D8B880, 0xF0B08A50, 0xFF4A3418, 0xFF3A2410,
                0xFFFFE0A0, 0xFFE8C070, 0xFF4A3418, 0xFF2A1808, 6, 1)
                .bevel(0x90FFF4D8, 0x50000000).bold().icons(4).panel(0xF0806040, 0xF0604428, 0xFFFFE8C0).accent(0xFFE8C070),
        new KeyStyle("Сумерки", 0xF0503A70, 0xF0B0603A, 0xFF201028, 0xFFFFE8D0,
                0xFFFFB070, 0xFFE07A40, 0xFF201028, 0xFF000000, 8, 1)
                .bold().shadow().icons(4).gameFrame().accent(0xFFFFB070),
        new KeyStyle("Монитор", 0xF0140C00, 0xF0140C00, 0xFFFFB000, 0xFFFFB000,
                0xFFFFB000, 0xFFD08C00, 0xFFFFD880, 0xFF1A0E00, 2, 1)
                .mono().bold().icons(4).fx(FX_SCAN, 0x38FFB000).panel(0xF0140C00, 0xF0140C00, 0xFFFFB000).accent(0xFFFFB000),
        new KeyStyle("Платформа", 0xF0D0D4DA, 0xF0A4AAB2, 0xFF30363E, 0xFF1A2028,
                0xFF4AA8FF, 0xFF2A80E0, 0xFF30363E, 0xFFFFFFFF, 3, 1)
                .bevel(0xF0FFFFFF, 0x60000000).bold().icons(4).fx(FX_RIVETS, 0xFF7A828C)
                .panel(0xF0464C56, 0xF02E343C, 0xFFE8F0FF).accent(0xFF4AA8FF),
        // ---- more science packs: icon set 6 (diamond badge)
        new KeyStyle("Воен. наука", 0xF04A4A4A, 0xF02A2A2A, 0xFF0E0E0E, 0xFFE8E8E8,
                0xFFA0A0A0, 0xFF787878, 0xFF0E0E0E, 0xFF000000, 4, 1)
                .bevel(0x60FFFFFF, 0x70000000).bold().shadow().icons(6).gameFrame().accent(0xFFA0A0A0),
        new KeyStyle("Косм. наука", 0xF0F0F0F0, 0xF0C0C8D0, 0xFF303840, 0xFF101010,
                0xFF9AD0FF, 0xFF6AAAE8, 0xFF303840, 0xFF000000, 4, 1)
                .bevel(0xFFFFFFFF, 0x50000000).bold().icons(6).gameFrame().accent(0xFF6AAAE8),
        new KeyStyle("Металлург.", 0xF0E07A28, 0xF09A4A10, 0xFF2A1004, 0xFFFFFFFF,
                0xFFFFAA60, 0xFFE07A28, 0xFF2A1004, 0xFF000000, 4, 1)
                .bevel(0x70FFD0A0, 0x70000000).bold().shadow().icons(6).gameFrame(),
        new KeyStyle("Электромаг.", 0xF0D03A9A, 0xF0901A68, 0xFF2A0618, 0xFFFFFFFF,
                0xFFFF7ACA, 0xFFD03A9A, 0xFF2A0618, 0xFF000000, 4, 1)
                .bevel(0x70FFB0E0, 0x70000000).bold().shadow().icons(6).gameFrame(),
        new KeyStyle("Агро наука", 0xF0A8C83A, 0xF0708A20, 0xFF1A2006, 0xFF1A2006,
                0xFFD8F07A, 0xFFA8C83A, 0xFF1A2006, 0xFF000000, 4, 1)
                .bevel(0x80F0FFC0, 0x60000000).bold().icons(6).gameFrame(),
        new KeyStyle("Крио наука", 0xF03AA8E0, 0xF01A6A9A, 0xFF06202E, 0xFFFFFFFF,
                0xFF8AD8FF, 0xFF3AA8E0, 0xFF06202E, 0xFF000000, 4, 1)
                .bevel(0x80C8F0FF, 0x60000000).bold().shadow().icons(6).gameFrame(),
        new KeyStyle("Прометий", 0xF03A1A5A, 0xF01A0A2E, 0xFFB070FF, 0xFFE0C8FF,
                0xFF9A60E8, 0xFF6A30C0, 0xFFE0C8FF, 0xFFFFFFFF, 4, 1)
                .bold().shadow().icons(6).fx(FX_GLOW, 0x80A050FF).gameFrame(),

        // ---- more buildings: icon set 5 (double outline)
        new KeyStyle("Лаборатория", 0xF0D8DCE0, 0xF0989CA4, 0xFF22262A, 0xFF14181C,
                0xFF6AC8FF, 0xFF3A9AE0, 0xFF22262A, 0xFF000000, 6, 1)
                .bevel(0xE0FFFFFF, 0x60000000).bold().icons(5).fx(FX_RIVETS, 0xFF7A828C).gameFrame().accent(0xFF3A9AE0),
        new KeyStyle("Буровая", 0xF07A5A3A, 0xF04A3420, 0xFF1A1006, 0xFFFFD890,
                0xFFFFB347, 0xFFE0880F, 0xFF1A1006, 0xFF000000, 3, 1)
                .bold().shadow().icons(5).fx(FX_HATCH, 0x30000000).gameFrame(),
        new KeyStyle("Трубы", 0xF0506878, 0xF0304250, 0xFF0A1218, 0xFFC8E8FF,
                0xFF7AC8F0, 0xFF4A9AC8, 0xFF0A1218, 0xFF000000, 8, 1)
                .bevel(0x50FFFFFF, 0x70000000).bold().shadow().icons(5).fx(FX_LEFTBAR, 0xFF7AC8F0).gameFrame(),
        new KeyStyle("Сундук", 0xF09A6A3A, 0xF06A4420, 0xFF2A1A08, 0xFFFFE8C0,
                0xFFFFC870, 0xFFE09A3A, 0xFF2A1A08, 0xFF000000, 2, 1)
                .bevel(0x50FFE0B0, 0x70000000).bold().shadow().icons(5).fx(FX_SCAN, 0x28000000).gameFrame(),
        new KeyStyle("Манипулятор", 0xF0404040, 0xF0282828, 0xFF0E0E0E, 0xFFF0C030,
                0xFFF0C030, 0xFFD0A020, 0xFF0E0E0E, 0xFF000000, 3, 1)
                .bevel(0x40FFFFFF, 0x80000000).bold().icons(5).fx(FX_LEFTBAR, 0xFFF0C030).gameFrame().accent(0xFFF0C030),
        new KeyStyle("Бетон", 0xF0909090, 0xF0727272, 0xFF202020, 0xFF141414,
                0xFFFFC85A, 0xFFF29A1F, 0xFF202020, 0xFF000000, 1, 1)
                .bold().icons(5).fx(FX_TILES, 0x40000000).gameFrame().accent(0xFFF29A1F),
        new KeyStyle("Радар", 0xF03A4A3A, 0xF0202C20, 0xFF0A120A, 0xFF9AFF9A,
                0xFF7AE07A, 0xFF4AB04A, 0xFF0A120A, 0xFF000000, 10, 1)
                .bold().icons(5).fx(FX_DOTS, 0x409AFF9A).gameFrame().accent(0xFF7AE07A),
        new KeyStyle("Ракетная шахта", 0xF0E8E8E8, 0xF0A8A8A8, 0xFF202020, 0xFF101010,
                0xFFFF6A4A, 0xFFD83A20, 0xFF202020, 0xFFFFFFFF, 2, 1)
                .bevel(0xF0FFFFFF, 0x60000000).bold().icons(5).fx(FX_HATCH, 0x18000000).gameFrame().accent(0xFFFF6A4A),

        // ---- more planets: icon set 7 (hexagon badge)
        new KeyStyle("Нувис", 0xF04A6A2A, 0xF02A4018, 0xFF101A08, 0xFFE8F0C8,
                0xFFA8D870, 0xFF78B040, 0xFF101A08, 0xFF000000, 4, 1)
                .bold().shadow().icons(7).fx(FX_DOTS, 0x30000000).gameFrame(),
        new KeyStyle("Пепел", 0xF0302826, 0xF0181412, 0xFF6A3A20, 0xFFFF8A4A,
                0xFFFF8A4A, 0xFFD85A20, 0xFF2A1004, 0xFF000000, 3, 1)
                .bold().shadow().icons(7).fx(FX_HATCH, 0x30FF6A20).gameFrame(),
        new KeyStyle("Руины", 0xF05A4A60, 0xF0302838, 0xFF14101A, 0xFFFFE0A0,
                0xFFFFE0A0, 0xFFE0B860, 0xFF14101A, 0xFF000000, 2, 1)
                .bold().shadow().icons(7).fx(FX_TILES, 0x30000000).gameFrame().accent(0xFFFFE0A0),
        new KeyStyle("Болото", 0xF03A4A2A, 0xF01E2A16, 0xFFF0A0C8, 0xFFF0A0C8,
                0xFFF0A0C8, 0xFFC87AA0, 0xFFFFE0F0, 0xFF1E0A12, 14, 1)
                .bold().shadow().icons(7).fx(FX_DOTS, 0x40F0A0C8).gameFrame(),
        new KeyStyle("Аммиак", 0xF0A8E0E0, 0xF06AA8B0, 0xFF0A2028, 0xFF0A2028,
                0xFF4ACAD8, 0xFF2A9AA8, 0xFF0A2028, 0xFFFFFFFF, 3, 1)
                .bevel(0xE0FFFFFF, 0x50000000).bold().icons(7).fx(FX_SCAN, 0x30FFFFFF)
                .panel(0xF03A6A70, 0xF0244A50, 0xFFE0FAFF).accent(0xFF4ACAD8),
        new KeyStyle("Орбита", 0xF0080810, 0xF0000004, 0xFF6A7AA0, 0xFFE0E8FF,
                0xFF6A8AD8, 0xFF3A5AB0, 0xFFE0E8FF, 0xFFFFFFFF, 6, 1)
                .bold().icons(7).fx(FX_DOTS, 0x70FFFFFF).gameFrame().accent(0xFF8AA0E0),
        new KeyStyle("Астероид", 0xF06A5A4A, 0xF03A3028, 0xFF14100C, 0xFFFFE0C0,
                0xFFC8B8A0, 0xFF9A8A70, 0xFF14100C, 0xFF000000, 8, 1)
                .bevel(0x40FFFFFF, 0x80000000).bold().shadow().icons(7).fx(FX_HATCH, 0x25000000).gameFrame(),

        // ---- more moods: icon set 8 (two-colour shifted lines)
        new KeyStyle("Рассвет", 0xF0FFB08A, 0xF0E06A7A, 0xFF4A1A24, 0xFF2A0A14,
                0xFFFFE0A0, 0xFFFFB070, 0xFF4A1A24, 0xFF2A0A14, 10, 1)
                .bold().icons(8).gameFrame().accent(0xFFFFB08A),
        new KeyStyle("Океан", 0xF01A6A8A, 0xF00A3A5A, 0xFF04141E, 0xFFC8F4FF,
                0xFF6AD0F0, 0xFF3AA0C8, 0xFFE0F8FF, 0xFF001018, 10, 1)
                .bold().shadow().icons(8).fx(FX_SCAN, 0x18FFFFFF).gameFrame(),
        new KeyStyle("Лес", 0xF02A5A2A, 0xF0143014, 0xFF061006, 0xFFC8F0B0,
                0xFF8AD06A, 0xFF5AA040, 0xFF061006, 0xFF000000, 6, 1)
                .bold().shadow().icons(8).fx(FX_GLOW, 0x5090FF60).gameFrame(),
        new KeyStyle("Шоколад", 0xF06A3A20, 0xF03A1E10, 0xFF1A0A04, 0xFFFFE0C0,
                0xFFC88A5A, 0xFF9A5A30, 0xFF1A0A04, 0xFFFFFFFF, 8, 1)
                .bevel(0x40FFD0A0, 0x80000000).bold().shadow().icons(8).gameFrame(),
        new KeyStyle("Лаванда", 0xF0B8A0E0, 0xF08A70C0, 0xFF2A1A40, 0xFF1A1030,
                0xFFE0D0FF, 0xFFC0A8F0, 0xFF2A1A40, 0xFF1A1030, 12, 1)
                .bevel(0x80FFFFFF, 0x40000000).bold().icons(8).panel(0xF06A5090, 0xF04A3870, 0xFFF0E8FF).accent(0xFFC0A8F0),
        new KeyStyle("Мята", 0xF0A0F0D0, 0xF060C0A0, 0xFF0A2A1E, 0xFF0A2A1E,
                0xFFE0FFF0, 0xFFA0F0D0, 0xFF0A2A1E, 0xFF0A2A1E, 12, 1)
                .bevel(0x90FFFFFF, 0x40000000).bold().icons(8).panel(0xF03A7A64, 0xF0245A48, 0xFFE8FFF6).accent(0xFF60C0A0),
        new KeyStyle("Ретро", 0xF0E8D8B0, 0xF0C8B888, 0xFF3A2010, 0xFF3A2010,
                0xFFD04A2A, 0xFFA83418, 0xFF3A2010, 0xFFFFF0D8, 4, 1)
                .bevel(0x90FFFFFF, 0x50000000).bold().icons(8).fx(FX_LEFTBAR, 0xFFD04A2A)
                .panel(0xF05A4030, 0xF03A2818, 0xFFFFF0D8).accent(0xFFD04A2A),
        new KeyStyle("Синтвейв", 0xF02A0A4A, 0xF0A02A7A, 0xFFFF5AC8, 0xFFFFF0FF,
                0xFFFF5AC8, 0xFFC02A98, 0xFFFFE0F8, 0xFF1A0020, 4, 1)
                .bold().icons(8).fx(FX_SCAN, 0x20FFFFFF).gameFrame().accent(0xFFFF5AC8),

        // ---- more simple ones
        new KeyStyle("Белый", 0xD8FFFFFF, 0xD8FFFFFF, 0x00000000, 0xFF000000,
                0xFF404040, 0xFF404040, 0x00000000, 0xFFFFFFFF, 8, 0)
                .bold().panel(0xD0FFFFFF, 0xD0FFFFFF, 0xFF000000).stick(0xAAFFFFFF, 0x88FFFFFF).accent(0xFF404040),
        new KeyStyle("Чёрный", 0xF0000000, 0xF0000000, 0x00000000, 0xFFFFFFFF,
                0xFFFFFFFF, 0xFFFFFFFF, 0x00000000, 0xFF000000, 8, 0)
                .bold().stick(0xAAFFFFFF, 0x88FFFFFF).accent(0xFFFFFFFF),
        new KeyStyle("Пилюля", 0xB0505050, 0xB0303030, 0x60FFFFFF, 0xFFFFFFFF,
                0xE0FFFFFF, 0xE0E0E0E0, 0xFFFFFFFF, 0xFF000000, 21, 1)
                .shadow().icons(0).accent(0xFFFFFFFF),
        new KeyStyle("Квадрат", 0x90000000, 0x90000000, 0xEEFFFFFF, 0xFFFFFFFF,
                0xEEFFFFFF, 0xEEFFFFFF, 0xFFFFFFFF, 0xFF000000, 0, 2)
                .bold().icons(5).accent(0xFFFFFFFF),
        new KeyStyle("Дымка", 0x30000000, 0x30000000, 0x00000000, 0xFFFFFFFF,
                0x80FFFFFF, 0x80FFFFFF, 0x00000000, 0xFF000000, 10, 0)
                .shadow().panel(0x55000000, 0x55000000, 0xFFFFFFFF).stick(0x66FFFFFF, 0x44FFFFFF).accent(0xFFFFFFFF),

        // ---- more game GUI looks
        new KeyStyle("Ф: Подсказка", 0xF0242324, 0xF0242324, 0xFF0E0E0E, 0xFFFFE6C0,
                0xFFFFC85A, 0xFFF29A1F, 0xFF0E0E0E, 0xFF000000, 2, 1)
                .bold().icons(0).fx(FX_LEFTBAR, 0xFFF29A1F).gameFrame().accent(0xFFF29A1F),
        new KeyStyle("Ф: Вкладка", 0xF0313031, 0xF0262526, 0xFF0E0E0E, 0xFFFFE6C0,
                0xFFC8C8C8, 0xFF9A9A9A, 0xFF0E0E0E, 0xFF000000, 2, 1)
                .bevel(0x30FFFFFF, 0x90000000).bold().icons(5).gameFrame().accent(0xFFC8C8C8),
        new KeyStyle("Ф: Карта", 0xF0263A26, 0xF0182618, 0xFF0A120A, 0xFFC8F0C8,
                0xFF8AD08A, 0xFF5AA05A, 0xFF0A120A, 0xFF000000, 2, 1)
                .bold().icons(7).fx(FX_GRID, 0x2050FF50).gameFrame().accent(0xFF8AD08A),
        new KeyStyle("Ф: Тревога", 0xF03A1010, 0xF0260808, 0xFF100404, 0xFFFFD040,
                0xFFFFD040, 0xFFE0A820, 0xFF100404, 0xFF000000, 2, 1)
                .bold().icons(6).fx(FX_STRIPES, 0xFFE03A2A).gameFrame().accent(0xFFFFD040),
        new KeyStyle("Ф: Достижение", 0xF0E8C060, 0xF0A8842A, 0xFF2A1A00, 0xFF2A1A00,
                0xFFFFF0A0, 0xFFF0D060, 0xFF2A1A00, 0xFF000000, 4, 1)
                .bevel(0xC0FFF8D0, 0x70000000).bold().icons(8).gameFrame().accent(0xFFE8C060),
        // ---- generated from a base colour and an accent: tone(name, base, accent, icon set, effect, effect colour, radius)
        // metals
        tone("Золото", 0xFFD4A82A, 0xFFFFE07A, 1, FX_SHINE, 0x60FFFFFF, 3),
        tone("Серебро", 0xFFB8BEC6, 0xFF7AC8FF, 5, FX_SHINE, 0x70FFFFFF, 3),
        tone("Бронза", 0xFF9A6A30, 0xFFFFB060, 12, FX_SHINE, 0x40FFFFFF, 3),
        tone("Латунь", 0xFFC8A04A, 0xFFFFD070, 0, FX_RIVETS, 0xFF8A7030, 2),
        tone("Титан", 0xFF6A7078, 0xFF9AD0FF, 11, FX_HATCH, 0x20FFFFFF, 2),
        tone("Хром", 0xFFD8DCE0, 0xFF3A9AE0, 13, FX_SHINE, 0x90FFFFFF, 8),
        tone("Ржавчина", 0xFF8A4A26, 0xFFE07A3A, 9, FX_NOISE, 0x60301008, 2),
        tone("Вольфрам", 0xFF3A3E4A, 0xFF8AA0C8, 12, FX_DOUBLE, 0x508AA0C8, 2),
        tone("Литий", 0xFFD0C8D8, 0xFFE88AB8, 10, FX_DOTS, 0x30000000, 4),
        tone("Голмий", 0xFFC86AA8, 0xFFFFA0D8, 6, FX_GLOW, 0x60FF80D0, 4),
        // fluids
        tone("Нефть", 0xFF1A1418, 0xFF8A6AA0, 10, FX_SHINE, 0x30FFFFFF, 10),
        tone("Вода", 0xFF2A7AC8, 0xFF8AD0FF, 4, FX_WAVES, 0x40FFFFFF, 10),
        tone("Пар", 0xFFC8D0D8, 0xFFFFFFFF, 13, FX_WAVES, 0x50FFFFFF, 12),
        tone("Кислота", 0xFFC8C83A, 0xFFF0F07A, 9, FX_DOTS, 0x40000000, 6),
        tone("Смазка", 0xFF3A8A3A, 0xFF8AE08A, 2, FX_WAVES, 0x30000000, 12),
        tone("Лава", 0xFF5A1A08, 0xFFFF7A20, 12, FX_GLOW, 0xC0FF5A10, 4),
        tone("Тяж. нефть", 0xFF8A3A10, 0xFFE09A4A, 7, FX_SHINE, 0x30FFFFFF, 10),
        tone("Лёгк. нефть", 0xFFC89A3A, 0xFFFFD07A, 1, FX_WAVES, 0x30000000, 10),
        tone("Петрогаз", 0xFF4A3A5A, 0xFFB08AD8, 11, FX_DOTS, 0x30FFFFFF, 10),
        tone("Фторкетон", 0xFF3AA8B0, 0xFFA0F0F8, 6, FX_SHINE, 0x50FFFFFF, 8),
        // logistics
        tone("Жёлтая лента", 0xFFD8A820, 0xFFFFE070, 0, FX_CHEVRON, 0x50000000, 2),
        tone("Красная лента", 0xFFB8301E, 0xFFFF7A5A, 0, FX_CHEVRON, 0x50000000, 2),
        tone("Синяя лента", 0xFF2A70C0, 0xFF7AC0FF, 0, FX_CHEVRON, 0x50000000, 2),
        tone("Турбо лента", 0xFF5AA83A, 0xFFB0F07A, 0, FX_CHEVRON, 0x50000000, 2),
        tone("Робот", 0xFF5A6068, 0xFFFFC85A, 11, FX_RIVETS, 0xFF9AA0A8, 8),
        tone("Сеть", 0xFF2A2A30, 0xFFB070E0, 7, FX_CIRCUIT, 0x60B070E0, 3),
        tone("Поезд", 0xFF6A2A20, 0xFFE0A050, 3, FX_SLATS, 0x30000000, 4),
        tone("Цистерна", 0xFF7A8088, 0xFF5AB0E0, 5, FX_TOPBAR, 0xFF5AB0E0, 10),
        tone("Строитель", 0xFF3A3A40, 0xFFF0C030, 12, FX_STRIPES, 0xFFF0C030, 4),
        tone("Запрос", 0xFF3A5A9A, 0xFF8AB8FF, 10, FX_TOPBAR, 0xFF8AB8FF, 2),
        // military
        tone("Турель", 0xFF5A5A30, 0xFFE0C860, 1, FX_RIVETS, 0xFF8A8A50, 2),
        tone("Лазер", 0xFF201010, 0xFFFF3A3A, 4, FX_GLOW, 0x90FF2A2A, 2),
        tone("Огнемёт", 0xFF3A1A08, 0xFFFF9A2A, 12, FX_GLOW, 0xA0FF7A10, 4),
        tone("Танк", 0xFF4A5230, 0xFFC8D07A, 9, FX_NOISE, 0x40000000, 2),
        tone("Артиллерия", 0xFF3A3A3A, 0xFFFF6A3A, 11, FX_CORNERS, 0xFFFF6A3A, 0),
        tone("Ракета", 0xFF6A2018, 0xFFFFB04A, 10, FX_TOPBAR, 0xFFFFB04A, 2),
        tone("Броня", 0xFF3A4048, 0xFF9AB8D8, 5, FX_DOUBLE, 0x609AB8D8, 4),
        tone("Стена", 0xFF8A8A80, 0xFFFFC85A, 1, FX_TILES, 0x50000000, 0),
        tone("Мина", 0xFF2A2A20, 0xFFFF3A2A, 6, FX_STRIPES, 0xFFE0A020, 12),
        tone("Камуфляж", 0xFF4A5A30, 0xFFA8B870, 9, FX_NOISE, 0x60202A10, 3),
        // power and circuits
        tone("Провод", 0xFF8A4A20, 0xFFFFA060, 13, FX_WAVES, 0x40FFA060, 4),
        tone("Красный провод", 0xFF4A0E0E, 0xFFFF4A4A, 13, FX_CIRCUIT, 0x80FF4A4A, 3),
        tone("Зелёный провод", 0xFF0E3A14, 0xFF4AFF6A, 13, FX_CIRCUIT, 0x804AFF6A, 3),
        tone("Комбинатор", 0xFF3A3A3A, 0xFFFFC85A, 3, FX_CIRCUIT, 0x50FFC85A, 2),
        tone("Аккумулятор", 0xFF4A4A50, 0xFF7AE0FF, 1, FX_TOPBAR, 0xFF7AE0FF, 2),
        tone("Подстанция", 0xFF5A5A60, 0xFFFFE07A, 11, FX_CORNERS, 0xFFFFE07A, 2),
        tone("Двигатель", 0xFF5A4A3A, 0xFFE0C8A0, 12, FX_RIVETS, 0xFF9A8A70, 6),
        tone("Молния", 0xFF1A1A3A, 0xFFB0C8FF, 8, FX_GLOW, 0x907AA8FF, 3),
        tone("Плазма", 0xFF3A0A4A, 0xFFFF7AFF, 4, FX_GLOW, 0xA0E04AFF, 21),
        tone("Лампа", 0xFF2A2A1A, 0xFFFFF0A0, 4, FX_GLOW, 0xA0FFF0A0, 10),
        // nature
        tone("Дерево", 0xFF6A4A2A, 0xFFC8A070, 9, FX_SCAN, 0x30000000, 4),
        tone("Трава", 0xFF3A7A2A, 0xFFA8E07A, 0, FX_NOISE, 0x40204010, 6),
        tone("Песок", 0xFFE0C890, 0xFFFFE8B0, 12, FX_NOISE, 0x40806040, 6),
        tone("Скала", 0xFF6A6460, 0xFFC8C0B8, 1, FX_NOISE, 0x50000000, 2),
        tone("Снег", 0xFFF0F4F8, 0xFF8AC8F0, 13, FX_DOTS, 0x30A0B0C0, 10),
        tone("Глубина", 0xFF0A2A4A, 0xFF4AA0E0, 4, FX_WAVES, 0x304AA0E0, 10),
        tone("Мох", 0xFF4A6A30, 0xFF9AC86A, 10, FX_DOTS, 0x40203010, 14),
        tone("Осень", 0xFFB8601E, 0xFFFFB04A, 8, FX_NOISE, 0x50601E08, 8),
        tone("Сакура", 0xFFF0B8C8, 0xFFFF7AA8, 7, FX_DOTS, 0x50FFFFFF, 14),
        tone("Пещера", 0xFF2A2420, 0xFFE0A050, 12, FX_GLOW, 0x50E0A050, 2),
        // plain colours
        tone("Красный", 0xFFD02A2A, 0xFFFF8A8A, 0, FX_SHINE, 0x40FFFFFF, 10),
        tone("Оранжевый", 0xFFE07A1A, 0xFFFFC07A, 1, FX_SHINE, 0x40FFFFFF, 10),
        tone("Жёлтый", 0xFFE8C81A, 0xFFFFF07A, 5, FX_SHINE, 0x40FFFFFF, 10),
        tone("Лайм", 0xFF8AD02A, 0xFFD0FF8A, 9, FX_SHINE, 0x40FFFFFF, 10),
        tone("Бирюза", 0xFF1AB8A0, 0xFF8AF0E0, 10, FX_SHINE, 0x40FFFFFF, 10),
        tone("Голубой", 0xFF3AB0F0, 0xFFB0E8FF, 11, FX_SHINE, 0x40FFFFFF, 10),
        tone("Синий", 0xFF2A4AD0, 0xFF8AA8FF, 12, FX_SHINE, 0x40FFFFFF, 10),
        tone("Индиго", 0xFF4A2AA0, 0xFFA88AFF, 13, FX_SHINE, 0x40FFFFFF, 10),
        tone("Пурпур", 0xFFA02AC0, 0xFFE88AFF, 6, FX_SHINE, 0x40FFFFFF, 10),
        tone("Розовый", 0xFFF07AB0, 0xFFFFC8E0, 7, FX_SHINE, 0x40FFFFFF, 10),
        // tech
        tone("HUD", 0xFF0A1A20, 0xFF4AE0FF, 11, FX_CORNERS, 0xFF4AE0FF, 0).mono(),
        tone("Голограмма", 0xFF0A2A3A, 0xFF7AF0FF, 8, FX_SCAN, 0x307AF0FF, 4),
        tone("Матрица", 0xFF001400, 0xFF3AFF5A, 9, FX_SCAN, 0x203AFF5A, 0).mono(),
        tone("Киберпанк", 0xFF1A0A2A, 0xFFFFE01A, 8, FX_CORNERS, 0xFFFF2A8A, 0),
        tone("Карбон", 0xFF1A1A1A, 0xFFE0E0E0, 5, FX_HATCH, 0x18FFFFFF, 4),
        tone("Хайтек", 0xFFE8ECF0, 0xFF2A8AE0, 11, FX_DOUBLE, 0x602A8AE0, 6),
        tone("Нуар", 0xFF101010, 0xFFF0F0F0, 12, FX_DOUBLE, 0x80FFFFFF, 0),
        tone("Вейпор", 0xFFFF8AD0, 0xFF7AE8FF, 8, FX_SHINE, 0x50FFFFFF, 6),
        tone("Эскиз", 0xFFF4F0E8, 0xFF2A4A8A, 13, FX_GRID, 0x302A4A8A, 2),
        tone("Пиксель", 0xFF2A2A3A, 0xFFFFC85A, 9, FX_NONE, 0, 0).mono(),

        // ---- console / mobile game look: big glyphs, CAPS labels, square or round keys
        new KeyStyle("Пульт тёмный", 0xF04A4A4A, 0xF02E2E2E, 0xFF101010, 0xFFF0F0F0,
                0xFFFFC444, 0xFFEC9A1E, 0xFF101010, 0xFF101010, 3, 1)
                .bevel(0x50FFFFFF, 0x90000000).bold().icons(14).caps().fx(FX_DOUBLE, 0x40000000)
                .panel(0xF0262626, 0xF01A1A1A, 0xFFF0F0F0).stick(0xAAB0B0B0, 0xCCD8D8D8).accent(0xFFEC9A1E),
        new KeyStyle("Пульт светлый", 0xF8DCDCDC, 0xF8A8A8A8, 0xFF1A1A1A, 0xFF141414,
                0xFFFFC444, 0xFFEC9A1E, 0xFF1A1A1A, 0xFF101010, 3, 1)
                .bevel(0xF0FFFFFF, 0x80000000).bold().icons(15).iconDp(24).caps()
                .panel(0xF0262626, 0xF01A1A1A, 0xFFF0F0F0).stick(0xAAB0B0B0, 0xCCE0E0E0).accent(0xFFEC9A1E),
        new KeyStyle("Пульт оранж.", 0xFFFFC04A, 0xFFE8961E, 0xFF2A1A00, 0xFF141414,
                0xFFFFE0A0, 0xFFFFC04A, 0xFF2A1A00, 0xFF101010, 3, 1)
                .bevel(0xC0FFF0C0, 0x70000000).bold().icons(14).caps()
                .panel(0xF0262626, 0xF01A1A1A, 0xFFF0F0F0).accent(0xFFFFC04A),
        new KeyStyle("Индастриал", 0xF0383C42, 0xF01E2024, 0xFF60656B, 0xFFF0F0F0,
                0xFFFFB040, 0xFFE88A10, 0xFF2A1800, 0xFF101010, 4, 1)
                .bevel(0x40FFFFFF, 0xA0000000).bold().shadow().icons(14).iconColor(0xFFFFA530).caps()
                .fx(FX_DOUBLE, 0x30FFA530).gameFrame().stick(0xCCFFA530, 0xCCFFB040).accent(0xFFFFA530),
        new KeyStyle("Индастр. круг", 0xF0383C42, 0xF01E2024, 0xFFFFA530, 0xFFF0F0F0,
                0xFFFFB040, 0xFFE88A10, 0xFFFFD090, 0xFF101010, 21, 2)
                .bevel(0x40FFFFFF, 0).bold().shadow().icons(14).iconColor(0xFFFFA530).caps().circle()
                .gameFrame().stick(0xCCFFA530, 0xCCFFB040).accent(0xFFFFA530),
        new KeyStyle("Индастр. оранж", 0xFFFFAA3A, 0xFFD87A14, 0xFF3A2000, 0xFF1A0E00,
                0xFFFFD890, 0xFFFFAA3A, 0xFF3A2000, 0xFF1A0E00, 6, 1)
                .bevel(0xC0FFE0B0, 0x80000000).bold().icons(14).caps().gameFrame().stick(0xCCFFA530, 0xCCFFAA3A).accent(0xFFFFAA3A),
        new KeyStyle("Пульт синий", 0xF0263A5A, 0xF0162438, 0xFF0A1220, 0xFFE0ECFF,
                0xFF7ADAFF, 0xFF3AA8E0, 0xFF0A1220, 0xFF101010, 4, 1)
                .bevel(0x40FFFFFF, 0x90000000).bold().shadow().icons(14).iconColor(0xFF5AD0FF).caps().gameFrame().accent(0xFF5AD0FF),
        new KeyStyle("Пульт зелёный", 0xFF6ADA4A, 0xFF3AA024, 0xFF0E2A08, 0xFFFFFFFF,
                0xFFB0FF90, 0xFF6ADA4A, 0xFF0E2A08, 0xFF101010, 4, 1)
                .bevel(0x80E0FFD0, 0x80000000).bold().shadow().icons(14).caps().gameFrame().accent(0xFF6ADA4A),
        new KeyStyle("Хотбар", 0xF0242424, 0xF0303030, 0xFF6A6A6A, 0xFFE8E8E8,
                0xFFFFC444, 0xFFEC9A1E, 0xFF6A6A6A, 0xFF101010, 2, 1)
                .bevel(0xA0000000, 0x30FFFFFF).bold().icons(15).iconDp(26).noLabel().gameFrame().accent(0xFFEC9A1E),
        new KeyStyle("Только значки", 0xF04A4A4A, 0xF02E2E2E, 0xFF101010, 0xFFF0F0F0,
                0xFFFFC444, 0xFFEC9A1E, 0xFF101010, 0xFF101010, 3, 1)
                .bevel(0x50FFFFFF, 0x90000000).bold().icons(14).iconDp(26).noLabel()
                .panel(0xF0262626, 0xF01A1A1A, 0xFFF0F0F0).stick(0xAAB0B0B0, 0xCCD8D8D8).accent(0xFFEC9A1E),
        new KeyStyle("Значки светлые", 0xF8DCDCDC, 0xF8A8A8A8, 0xFF1A1A1A, 0xFF141414,
                0xFFFFC444, 0xFFEC9A1E, 0xFF1A1A1A, 0xFF101010, 3, 1)
                .bevel(0xF0FFFFFF, 0x80000000).bold().icons(15).iconDp(26).noLabel()
                .panel(0xF0262626, 0xF01A1A1A, 0xFFF0F0F0).stick(0xAAB0B0B0, 0xCCE0E0E0).accent(0xFFEC9A1E),
        new KeyStyle("Круг светлый", 0xF8E4E4E4, 0xF8A0A0A0, 0xFF1A1A1A, 0xFF141414,
                0xFFFFC444, 0xFFEC9A1E, 0xFF1A1A1A, 0xFF101010, 21, 1)
                .bevel(0xC0FFFFFF, 0).bold().icons(15).caps().circle()
                .panel(0xF0262626, 0xF01A1A1A, 0xFFF0F0F0).stick(0xAAE0E0E0, 0xCCE0E0E0).accent(0xFFEC9A1E),
        new KeyStyle("Круг оранж.", 0xFFFFC04A, 0xFFD8801A, 0xFF2A1A00, 0xFF141414,
                0xFFFFE6B0, 0xFFFFC04A, 0xFF2A1A00, 0xFF101010, 21, 1)
                .bevel(0xC0FFF0C0, 0).bold().icons(14).caps().circle().gameFrame().accent(0xFFFFC04A),
        new KeyStyle("Круг неон", 0xF00C1A20, 0xF0060C10, 0xFF3AE0FF, 0xFFFFFFFF,
                0xFF7AF0FF, 0xFF3AC8E8, 0xFFD0FAFF, 0xFF041418, 21, 2)
                .bold().icons(14).iconColor(0xFF3AE0FF).caps().circle().gameFrame().accent(0xFF3AE0FF),
        new KeyStyle("Алерт", 0xF0301414, 0xF01C0A0A, 0xFF6A2A2A, 0xFFF0F0F0,
                0xFFFF6A50, 0xFFE03A2A, 0xFF2A0606, 0xFF101010, 3, 1)
                .bevel(0x30FFFFFF, 0x90000000).bold().shadow().icons(14).iconColor(0xFFFF5A3A).caps().gameFrame().accent(0xFFFF5A3A),
        new KeyStyle("Пульт стекло", 0x90303030, 0x90181818, 0x60FFFFFF, 0xFFFFFFFF,
                0xE0FFFFFF, 0xD0E0E0E0, 0xFFFFFFFF, 0xFF101010, 6, 1)
                .bold().shadow().icons(14).caps().panel(0x80202020, 0x80101010, 0xFFFFFFFF).accent(0xFFFFFFFF),
        new KeyStyle("Пульт матовый", 0xF01A1A1A, 0xF01A1A1A, 0xFF3A3A3A, 0xFFA8A8A8,
                0xFFE0E0E0, 0xFFC0C0C0, 0xFF3A3A3A, 0xFF101010, 2, 1)
                .bold().icons(14).iconColor(0xFFD8D8D8).caps().gameFrame().accent(0xFFC0C0C0),
        new KeyStyle("Стальной круг", 0xF0D0D4D8, 0xF08A9096, 0xFF2A2E32, 0xFF141414,
                0xFFFFC444, 0xFFEC9A1E, 0xFF2A2E32, 0xFF101010, 21, 1)
                .bevel(0xE0FFFFFF, 0).bold().icons(15).caps().circle().gameFrame().accent(0xFFEC9A1E),
        new KeyStyle("Пульт жёлтый", 0xFFFFD84A, 0xFFE0B020, 0xFF2A2000, 0xFF141000,
                0xFF4A4A4A, 0xFF2A2A2A, 0xFFFFD84A, 0xFFFFD84A, 3, 1)
                .bevel(0xC0FFF4C0, 0x70000000).bold().icons(14).caps()
                .panel(0xF0303030, 0xF0222222, 0xFFFFD84A).accent(0xFFFFD84A),
        new KeyStyle("Пульт ретро", 0xF02A2010, 0xF0181008, 0xFFC88A2A, 0xFFFFC870,
                0xFFFFC870, 0xFFE0A040, 0xFF3A2000, 0xFF1A0E00, 3, 1)
                .bold().mono().icons(15).iconColor(0xFFFFB040).caps().fx(FX_SCAN, 0x20FFB040).gameFrame().accent(0xFFFFB040),
    };

    /** Colour toward white (f > 0) or black (f < 0); alpha kept. */
    static int shade(int c, float f) {
        int a = c >>> 24, r = (c >> 16) & 255, g = (c >> 8) & 255, b = c & 255;
        if (f >= 0) {
            r += (int) ((255 - r) * f); g += (int) ((255 - g) * f); b += (int) ((255 - b) * f);
        } else {
            r = (int) (r * (1 + f)); g = (int) (g * (1 + f)); b = (int) (b * (1 + f));
        }
        return a << 24 | r << 16 | g << 8 | b;
    }

    static float lum(int c) {
        return (0.299f * ((c >> 16) & 255) + 0.587f * ((c >> 8) & 255) + 0.114f * (c & 255)) / 255f;
    }

    /** WCAG relative luminance and contrast ratio. */
    static double relLum(int c) {
        double[] v = {((c >> 16) & 255) / 255.0, ((c >> 8) & 255) / 255.0, (c & 255) / 255.0};
        for (int i = 0; i < 3; i++) v[i] = v[i] <= 0.03928 ? v[i] / 12.92 : Math.pow((v[i] + 0.055) / 1.055, 2.4);
        return 0.2126 * v[0] + 0.7152 * v[1] + 0.0722 * v[2];
    }

    static double contrast(int a, int b) {
        double x = relLum(a), y = relLum(b);
        return (Math.max(x, y) + 0.05) / (Math.min(x, y) + 0.05);
    }

    static int alpha(int c, int a) {
        return (c & 0xFFFFFF) | (a << 24);
    }

    /** A whole style from a base colour and an accent (pressed key, stick, checkboxes). */
    static KeyStyle tone(String name, int base, int accent, int iconSet, int fx, int fxColor, int radius) {
        int top = shade(base, 0.14f), bottom = shade(base, -0.22f);
        // label: dark shade of the base or light tint of the accent, whichever reads better on both gradient ends
        int dark = shade(base, -0.85f), lightText = shade(accent, 0.75f);
        boolean light = Math.min(contrast(dark, top), contrast(dark, bottom))
                > Math.min(contrast(lightText, top), contrast(lightText, bottom));
        int edge = alpha(shade(base, -0.75f), 0xFF);
        int text = alpha(light ? dark : lightText, 0xFF);
        int pText = lum(accent) > 0.55f ? 0xFF101010 : 0xFFFFFFFF;
        KeyStyle s = new KeyStyle(name, alpha(top, 0xF0), alpha(bottom, 0xF0), edge, text,
                alpha(shade(accent, 0.2f), 0xFF), alpha(accent, 0xFF), edge, pText, radius, 1)
                .bevel(light ? 0xB0FFFFFF : 0x40FFFFFF, 0x70000000).bold().icons(iconSet).gameFrame()
                .stick(alpha(accent, 0xAA), alpha(accent, 0x88)).accent(alpha(accent, 0xFF));
        if (!light) s.shadow();
        if (fx != FX_NONE) s.fx(fx, fxColor);
        return s;
    }

    static int styleIndex(String name) {
        for (int i = 0; i < STYLES.length; i++) if (STYLES[i].name.equals(name)) return i;
        return 0;
    }

    /** Picker tabs: title, then the style names in it. Every style is in one tab. */
    static final String[][] TABS = {
        {"Игра", "Factorio", "Завод", "Ф: Слот", "Ф: Окно", "Ф: Зелёная", "Ф: Красная", "Ф: Опасность", "Ф: Чертёж",
                "Ф: Ночь", "Ф: Подсказка", "Ф: Вкладка", "Ф: Карта", "Ф: Тревога", "Ф: Достижение"},
        {"Пульт", "Пульт тёмный", "Пульт светлый", "Пульт оранж.", "Индастриал", "Индастр. круг", "Индастр. оранж",
                "Пульт синий", "Пульт зелёный", "Хотбар", "Только значки", "Значки светлые", "Круг светлый", "Круг оранж.",
                "Круг неон", "Алерт", "Пульт стекло", "Пульт матовый", "Стальной круг", "Пульт жёлтый", "Пульт ретро"},
        {"Простые", "Стекло", "Неон", "Тень", "Контур", "Хаки", "Космос", "Сигнал", "Терминал",
                "Белый", "Чёрный", "Пилюля", "Квадрат", "Дымка"},
        {"Материалы", "Медь", "Сталь", "Конвейер", "Железо", "Уголь", "Камень", "Уран", "Пластик"},
        {"Наука", "Кр. наука", "Зел. наука", "Син. наука", "Фиол. наука", "Жёлт. наука", "Воен. наука",
                "Косм. наука", "Металлург.", "Электромаг.", "Агро наука", "Крио наука", "Прометий"},
        {"Здания", "Сборщик", "Печь", "Ж/д", "Солн. панель", "Реактор", "Лаборатория", "Буровая", "Трубы",
                "Сундук", "Манипулятор", "Бетон", "Радар", "Ракетная шахта"},
        {"Планеты", "Вулканус", "Фулгора", "Глеба", "Аквило", "Платформа", "Нувис", "Пепел", "Руины",
                "Болото", "Аммиак", "Орбита", "Астероид"},
        {"Настроение", "Кусаки", "Пустыня", "Сумерки", "Монитор", "Рассвет", "Океан", "Лес", "Шоколад",
                "Лаванда", "Мята", "Ретро", "Синтвейв"},
        {"Металлы", "Золото", "Серебро", "Бронза", "Латунь", "Титан", "Хром", "Ржавчина", "Вольфрам", "Литий", "Голмий"},
        {"Жидкости", "Нефть", "Вода", "Пар", "Кислота", "Смазка", "Лава", "Тяж. нефть", "Лёгк. нефть", "Петрогаз", "Фторкетон"},
        {"Логистика", "Жёлтая лента", "Красная лента", "Синяя лента", "Турбо лента", "Робот", "Сеть", "Поезд",
                "Цистерна", "Строитель", "Запрос"},
        {"Война", "Турель", "Лазер", "Огнемёт", "Танк", "Артиллерия", "Ракета", "Броня", "Стена", "Мина", "Камуфляж"},
        {"Энергия", "Провод", "Красный провод", "Зелёный провод", "Комбинатор", "Аккумулятор", "Подстанция",
                "Двигатель", "Молния", "Плазма", "Лампа"},
        {"Природа", "Дерево", "Трава", "Песок", "Скала", "Снег", "Глубина", "Мох", "Осень", "Сакура", "Пещера"},
        {"Цвета", "Красный", "Оранжевый", "Жёлтый", "Лайм", "Бирюза", "Голубой", "Синий", "Индиго", "Пурпур", "Розовый"},
        {"Техно", "HUD", "Голограмма", "Матрица", "Киберпанк", "Карбон", "Хайтек", "Нуар", "Вейпор", "Эскиз", "Пиксель"},
    };

    static int tabOf(String name) {
        for (int t = 0; t < TABS.length; t++)
            for (int k = 1; k < TABS[t].length; k++) if (TABS[t][k].equals(name)) return t;
        return 0;
    }
}
