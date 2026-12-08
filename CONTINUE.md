# FNative — текущее состояние (2026-12-04), начать отсюда

Рабочая копия /root/factorio-native, ветка master → origin main (github.com/Fagarester/factory). Последний релиз
**v0.325** (main 39f20bc). APK: out/FNative-<версия>-native-test.apk (копия в /sdcard/Download), подпись — ключ
/root/factorio-native-keys (не печатать, не коммитить). Push и релиз — только по команде пользователя.
История по версиям: docs/history/ (до 12-01 и 12-01…12-04). Уроки: LEARNING.md (указатель по темам).

## Что есть (где читать до работы)

- **Шестерёнка → Управление:** «Стандартные кнопки» (обычный столбец или свои кнопки Lua: ✎ = редактор кода,
  controls.json; «Сбросить» — обратно) + «Темы», обучение; «Кастомное управление» — профили элементов (PadEditor,
  .fnp, встроенные controls-1 «control» и controls-2 «Factorio»); Тач/Курсор; Геймпад (своя раскладка gamepad.fnpad,
  тот же редактор). Устройство: docs/CONTROLS.md (Lua), docs/PADS.md (профили, геймпад).
- **Транспорт (эксперимент):** loader/vehicle.c (вид и курс), DriveKeys (кнопки — своя Lua-раскладка drive.json,
  езда за пальцем / стиком в машине и танке). docs/CONTROLS.md «The driving keys».
- **Быстрая панель:** loader/quickbar.c (предметы, количество, значки чертежей), QuickBarPanel.
- **Ввод:** NumPad — цифры для полей NumberInputGui (loader/textnum.c); KeyPicker — выбор клавиши в редакторе и
  нажатие клавиш при назначении в настройках игры (loader/keywait.c); FactorioKeyboard — клавиатура в стиле игры.
- **HUD, Производительность, Графика, Сеть, Чат** — вкладки шестерёнки (Hud, GraphicsPage, NetPage, NetChat);
  сеть — NETWORK.md, Vulkan — VULKAN.md / NVK.md, журналы — docs/LOGS.md.

## Сборка и проверки

`tools/javac-check.sh` (Java), `tools/build-loader.sh` (libfnative), `tools/build-apk.sh` (APK, versionCode в
android/app/build.gradle). Тесты на ПК: `tests/pads/run.sh`, `tests/lua/run.sh`, `tests/xz/run.sh`.
Поведение на телефоне проверяет пользователь по скриншотам; в proot игру ради UI не гонять.

## Дальше

0.326: HUD — галочка «Название ГП» (первая): плашка слева от полосы, вне её центровки (Hud.placeGpuName по левому краю
column), имя — GL_RENDERER из своего 1×1 EGL-контекста один раз (prefs gpuRenderer). Проверено пользователем.
0.327: встроенный «control» убран (PadProfile.RETIRED: неизменённая копия удаляется, выбранный → controls-2); радиальное меню —
🎒 у каждой кнопки: слот быстрой панели QUICKBAR_1..20 (PadBinding), на секторе картинка слота (QuickBarPanel.slotPicture,
серая без предмета), нажатие = QuickBarPanel.pressSlot. tests/pads берёт org.json из work/test-libs (кэш Gradle его потерял). 0.327 проверено пользователем.
0.328: радиальное меню — ярлыки игры SHORTCUT_<имя> (loader/shortcut.c: кнопки панели ярлыков из ShortcutButton::update до D2,
имя прототипа, actuate() поведения в fn_game_poll; иконки — prototypes/shortcuts.lua → shortcut-toolbar/mip/*-x56.png),
блок «Ярлыки» в окне 🎒. 0.329: цвета ярлыков по style в shortcuts.lua (blue/red/green) в окне и на секторе. 0.331: иконки ярлыков — только
квадрат 56×56 (файл 84×56 с мипами). 0.332: кнопки у мини-карты SIDE_<имя> — loader/sidemenu.c (IconButton с подсказкой
из setToolTip до agui::Widget D2; щелчок dispatchClick, событие +0xc=1), опознание по переводу gui-side-menu.* языка игры
(config.ini locale), иконки side-menu-buttons.png (строка×64); третья группа в окне 🎒. 0.332 на телефоне: не срабатывали
(подсказка ставится в конструкторе IconButton, не setToolTip). 0.333: ловятся конструкторы IconButton с подсказкой и все
setToolTip, семейство IconButton/TipIconButton/IconButtonWithNumber; в окне 🎒 число найденных. Ярлыки-переключатели
подсвечиваются оранжевым (ShortcutBehavior::isToggleable/isToggled, слоты из vtable). 0.333 на телефоне: найдено 10, подсветка
работает, щелчок не срабатывал. 0.334: dispatchClick всем кнопкам с той же подсказкой (скрытые копии быстрой панели
геймпада), с проверкой, что кнопка жива; список 256. 0.334: тоже не сработало. 0.335: щелчок по месту — загрузчик
находит видимую копию (флаги +0x88: бит 2 и не бит 17, у всех родителей +0x50), центр getAbsoluteRectangle → приложение
шлёт onNativeMouse в эти пиксели игры (как палец).
0.336: радиальное меню — центр с видом кнопки (LOOKS + LOOKED, вкладка «Слои: центр», поворот значка работает), «Слои:
кнопки» — общий вид кнопок круга (Element.sectorLook, файл radial.buttonsLook; «Обычные сектора» — null), «Показывать» у
каждой кнопки (radialHidden, бит на кнопку, место остаётся). 0.337: «Слои: кнопки» + «Сектора» — дуги со скруглёнными
углами (PadView.roundedSector, corner = доля половины толщины), заливка/контур из вида; «Пузыри» — формы вида. 0.338: шторка у края — 🎒 у каждой кнопки (PadEditor.bagRow, общий с радиальным), картинки
на ячейках (PadView.drawPicture, общий). 0.339: кнопки радиального и шторки как кнопки — до 4 горячих клавиш вместе
(bindings[i] + itemMore[i], файл items.moreKeys), свой значок (itemIcons, items.icons) поверх картинки 🎒; PadEditor.itemRows.
0.342–0.346: вылет ~1 с после нажатий в игре — use-after-free в loader/shortcut.c (кнопки ярлыков хранились до D2, игра
удаляет их иначе); теперь кнопка читается только в своём update(). Проверено пользователем: вылетов нет, ярлыки работают.
Временный отчёт crash.txt (loader/crash.c) убран в 0.346. 0.347: элемент профиля «Транспорт» (VEHICLE, drive
keys/finger/stick, docs/PADS.md) — работает, но кнопки не настраивались. 0.348: части транспорта — обычные элементы
(4 кнопки, стик; круг пальца = сам элемент), видны только при езде — ждёт проверки на телефоне.
0.349: стиль Factorio (FactorioPad) — у всех новых элементов редактора; «Профиль ▾» → «Стиль Factorio» для всего
профиля; встроенный controls-2 перекрашен (объём сверху вниз, тёмная рамка, оранжевый при нажатии). Ждёт проверки.
0.350: обычная кнопка и кнопки своего меню — 🎒 в «Горячих клавишах» (PadEditor.pickSlot(now, got), общий с радиальным
и шторкой): слот / ярлык / кнопка у мини-карты заменяет клавиши; на кнопке без своей надписи и значка — родная картинка
(PadView.drawFace → drawPicture), такие элементы перерисовываются 2 раза в секунду (PadControls.pictures). Ждёт проверки.
0.351: подсветка ярлыка — состояние с видимой кнопки панели (loader/shortcut.c on_screen), не со скрытой копии. Ждёт проверки.
