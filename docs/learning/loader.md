# LEARNING — Загрузчик: ELF/bionic, TLS, перехваты функций игры, смещения в бинарнике, SDL-прослойка

Часть LEARNING.md (указатель — там). Записи перенесены как были, по дате.

- 2026-11-16: bionic `__cxa_thread_atexit_impl` падает с «Couldn't find soinfo by dso_handle»,
  если dso_handle не из известной библиотеки. Передавать `__dso_handle` загрузчика (shim.c).
- 2026-11-16, proot: SDL3 Android-сборка не грузится из proot (libandroid → libicu/libvendorutils
  вне namespace). Для тестов в proot — work/sdl3-host (Linux-вариант на bionic, -U__ANDROID__,
  offscreen + patches/sdl3-offscreen-default-display.patch).
- 2026-11-16: в Android-сборке SDL3 dynapi выключен в SDL_dynapi.h (`SDL_DYNAMIC_API 0`),
  `SDL_DYNAPI_entry` нет. libfnsdl заполняет таблицу через dlsym по SDL_dynapi_procs.h
  (все 1270 функций экспортированы). С dynapi-сборкой SDL (proot-тест) dlsym даёт переходники
  → бесконечный цикл; в proot нужен путь через SDL_DYNAPI_entry.
- 2026-11-16: proot-воспроизведение графики телефона: FN_OFFSCREEN_SIZE=WxH (патч host SDL,
  patches/sdl3-offscreen-host-test.patch) + настройки video-memory-usage=all, texture-streaming=false.
  --window-size не меняет pbuffer. Сводка снимков: tools/contact_sheet.py.
- 2026-11-16 (v0.15): выходное разрешение = SurfaceHolder.setFixedSize (масштабирует композитор).
  SurfaceView после setFixedSize меряет себя по буферу (картинка в углу, сжатие при поворотах) — onMeasure в SDLSurface.
  SDLSurface нормировал касания по размеру буфера (mWidth) — в нашей копии SDL Java нормировка по
  размеру view и toBufferX/Y для мыши/пера/ПКМ. При обновлении SDL Java правку перенести.
- 2026-11-16 (v0.18): UPS = счётчик вызовов функции тика (переход в начале функции на трамплин).
  2026-11-17: в 2.1.25 Scenario::update() встроена — UPS=0. Список кандидатов в elf.c: Scenario::update (2.1.19),
  Scenario::updateStep (2.1.25), Map::updateEntities(bool); проверка: --benchmark N тиков = N вызовов.
  Загрузчик 2.1.25 запустил без правок (299 мест TLS).
- 2026-11-17: Java-xz (tukaani) в 4 раза медленнее системного xz: демо 1,68 ГиБ — 118 с против 28,5 с (proot, HotSpot).
  Полная распаковка демо в proot 8,3 мин, из них большая часть — запись 8450 файлов через proot. На телефоне не замерено.
  Быстрее — нативный xz (с 0.255 — fnxz/fnxz.c, см. запись «распаковка .xz» ниже).
- 2026-11-18 панель быстрого доступа из памяти игры (loader/quickbar.c; проверено в proot на 2.1.24 по сейву пользователя,
  имена совпали: burner-mining-drill, stone-furnace, wood, iron-plate / iron-ore, coal, copper-ore…): QuickBar* = x1
  конструктора `_ZN11QuickBarGuiC2ER8QuickBar10GuiContext` (перехват fn_hook_store); страницы vector<vector<QuickBarSlot>>
  в QuickBar+0x10 (10×10), слот 0x90 байт, ID предмета u16 в +0x08 (не +0x50!), тип u8 в +0x88 (1 = предмет);
  ID → `PrototypeList<ItemPrototype>::indexToPrototype` (vector), имя std::string в прототипе +0x08.
  Указатели кучи Android с тегом 0xb4 в старшем байте — проверки адресов без тега. Второй ряд панели в игре без клавиш
  по умолчанию (quick-bar-button-N-secondary пусто), Shift+цифра занята action-bar-select-page; свободно CONTROL + цифра.
  QuickBar+0x28 (vector<u8>, 10 шт.) — предположительно страница каждого ряда, не подтверждено.
- 2026-11-19 мышь (видео с телефона): в нашей копии SDL Java клики мыши шли через SDLSurface.onTouch с toBufferX/Y, а
  движение (ACTION_HOVER_MOVE в SDLGenericMotionListener) — без пересчёта; при выходном разрешении < 100 % и при подъёме
  картинки курсор игры и клики расходились. Большая стрелка — курсор Factorio, SDL ставит его как PointerIcon. v0.96:
  мышь целиком в GameActivity.dispatchGenericMotionEvent/dispatchTouchEvent → onNativeMouse с пересчётом; PointerIcon
  TYPE_NULL на наших View и в SDLActivity.setCustomCursor/setSystemCursor (fnHidePointer); свой курсор поверх всего.
- 2026-11-20 способ ввода Factorio 2.1.24: config.ini [input] input-method=keyboard-and-mouse|game-controller (0/1);
  в памяти — пункт настроек global→+496 +192 (значение +152 = байт +344). Сменить на ходу = как игра в
  InInputMethodNotFoundNotification::process: значение, флаг «изменено» (vtable +40 → +136), Signal<> (+0x48). Делать
  в главном потоке (fnsdl SDL_PollEvent → fn_game_poll). Игра вызывает SDL через jump_table (0x3eb4470): номер =
  порядок в SDL_dynapi_procs.h (проверено: 0x3eb5c50 = SDL_RumbleGamepad).
- 2026-11-24 TLS-трамплины — не узкое место (замер в proot, 2.1.19, 2m_final, --benchmark, счётчики в копии загрузчика
  work/tls-native): ~53 обращения к TLS за тик (Surface::update 18, getThreadLocalInstance ~20), при загрузке карты ~346 тыс.
  (Inventory::load, ssprintf). Это микросекунды на фоне тика 23 мс. TLS игры 1448 байт, align 8; в 240 из 294 мест
  после mrs стоит `add xD, xR, #0, lsl #12` (можно заменить на ldr из слота без перехода), остальные 54 — tp в стеке,
  TLSDESC-форма OpenSSL и т.п. Замена «на месте» требует заранее выделять блок TLS каждому потоку (нет cbz). Не делать
  ради скорости. Shim (72 из 437 импортов) — в основном прямые псевдонимы или редкие функции; число вызовов не замерено.
- 2026-11-25 звук игры (0.173): Factorio 2.1.19 открывает вывод через SDL_OpenAudioDevice*/Stream (перехват в libfnsdl,
  proot: «game audio device 21»), SDL_SetAudioDeviceGain на этом устройстве срабатывает («gain 0.30 on 1 of 1»).
  Проверять в proot без --disable-audio (run-offscreen.sh его ставит) и с SDL_AUDIO_DRIVER=dummy. Функции libfnative
  искать в libfnsdl с запасным dlsym(RTLD_DEFAULT, …): в proot dlopen("libfnative.so", NOLOAD) не находит библиотеку —
  без этого громкость молча не менялась (первый прогон).
- 2026-11-27 mimalloc purge_delay 0 против 10 мс (--benchmark 2m_final 3000 тиков, 2 круга): 23,0/24,2 против
  22,3/23,8 мс/тик (~2–3 %, в пределах разброса кругов); system 25,6/25,9. Рост 7→10 Вт у пользователя этим не
  объясняется. Данные: /tmp/fn-pw/b-*.log.
- 2026-11-30 (refactor) слой VK_LAYER_KHRONOS_validation в proot не загрузить (загрузчик Android ищет слои в папке
  библиотек приложения); в proot проверены только VK_EXT_debug_utils (мессенджер создаётся, драйвер молчит) и запасной
  путь без слоя. На телефоне слой из APK не проверен.
- 2026-12-02, распаковка .xz (0.255): fnxz/fnxz.c + NativeXz.java написаны заново по API liblzma (lzma/base.h,
  lzma/container.h, пример doc/examples/02_decompress.c). liblzma 5.8 умеет многопоточную распаковку
  (lzma_stream_decoder_mt): у архива игры 697 блоков. Подтверждение: tests/xz/run.sh — SHA-256 2,19 ГБ распакованного
  factorio_linux_arm64_2.1.24.tar.xz = xz -dc; склеенные потоки, обрезанный, повреждённый, не-xz — ошибки без падения.
- 2026-12-07, вылет игры (SIGSEGV): обработчик игры пишет в factorio-current.log (Download/factorio) только
  «Generating symbolized stacktrace» и процесс умирает до стека; LogFox такой вылет не ловит. Стек дал свой
  отчёт загрузчика (0.343–0.345, loader/crash.c, убран в 0.346; есть в истории git, коммит 2134e7d): обработчик
  перед обработчиком игры, писал crash.txt; игра ставит свой через signal(), не sigaction.
- 2026-12-07, деструкторы: у ShortcutButton игра удаляет через D0, а D0 содержит тело D2 внутри и D2 не вызывает
  (objdump 2.1.25). Перехват одного D2 пропускал удаление → обращение к освобождённому объекту, SIGSEGV
  (crash.txt 0.343: pc 0x14 из fn_shortcut_poll). Перехват D0 тоже не помог (0.344: снова освобождённый объект) —
  у игры есть и другие пути удаления. Вывод: не хранить указатели на объекты игры по деструкторам; читать объект
  только в его собственном вызове (0.345: ShortcutButton::update). Базовый agui::Widget::D2 вызывается всегда.
- 2026-12-08, ShortcutButton (2.1.25, objdump): ShortcutBarGui::update сама удаляет кнопки (тело деструктора внутри, без
  D0/D2) и обновляет кнопки из трёх списков: панели (+3848), второго в панели (+15184, кнопка на +0x6c0 объекта) и
  GameView::update (+22824) — скрытые копии. Состояние переключателя брать с кнопки на экране (флаги +0x88 и родители,
  как sidemenu.c): копия может отставать (0.350: щелчок курсором по панели — наша кнопка осталась «вкл»). Исправление
  0.351 проверено пользователем 2026-12-08: подсветка совпадает с игрой.
- 2026-12-17 риск: Factorio 2.1.28 меняет панель быстрого доступа (закреплённые ярлыки, которые не помещаются,
  скрываются; кнопки развёрнутого меню остаются активными). loader/quickbar.c читает панель из памяти игры — после
  обновления игры до 2.1.28 проверить быструю панель FNative и QuickBarPanel (источник: объявление r/factorio).
