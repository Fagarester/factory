# LEARNING — Графика: GL/GLES-слой (fngl), ANGLE, апскейл, разрешение, производительность

Читать до работы с fnsdl GL-слоем, апскейлом, размером окна. Соседние темы: textures.md (форматы, ASTC/ETC2/BC, кэш атласов), vulkan.md (Vulkan/nvk, драйверы), graphics.md (GL/GLES, апскейл, производительность).

- 2026-11-16, бинарник 2.1.19: DWARF собран как line-tables-only (в .debug_abbrev нет типов).
  Раскладки классов рендера из DWARF не достать. Подтверждение: `llvm-dwarfdump --debug-abbrev`.
- 2026-11-16: glad (v1) в игре возвращает ошибку при 0 расширений GL (malloc(0) == NULL).
  Список расширений не может быть пустым (fngl.c, build_extensions).
- 2026-11-16: GLES не знает `GL_TEXTURE_LOD_BIAS` у сэмплеров: INVALID_ENUM в createSamplerState.
  Параметр отбрасывается; смещение −0,48 одного сэмплера теряется.
- 2026-11-16: снимки по номеру кадра ненадёжны (загрузка 40–150 с). Использовать FN_SHOT_EVERY.
  Одиночный снимок с «мозаикой» в первые секунды меню не воспроизвёлся (не подтверждено).
- 2026-11-16 апскейл (fn_upscale.c, v0.12): игре сообщается меньшее окно (SDL GetWindowSize*/события/мышь),
  framebuffer 0 подменён внешним FBO (glBindFramebuffer, GL_*FRAMEBUFFER_BINDING, GL_BACK→ATTACHMENT0,
  InvalidateFramebuffer), при SwapWindow — проход Snapdragon GSR v1 (BSD-3, ESSL 3.10: textureGather
  с константным компонентом). Проверено в proot (0.6 и 0.75, без ошибок GL). Интерфейс игры при этом
  крупнее — UI раскладывается под уменьшенное окно.
- 2026-11-17 Mali 9300+ замер (v0.35, 2m_final): FPS=UPS ≈29.5, макс. частота ядра ~1,7 ГГц, 4,8 Вт → упор в
  ограничение частот прошивкой. ANGLE на Xiaomi Android 14 нет в /system/lib64 (фолбэк сработал).
  Варианты по частотам: /sdcard/Download/FNative-CPU-frequency-options-2026-11-17.md.
- 2026-11-24 ADPF (fnsdl.c) и загрузка карты, 9300+ (журналы threads.log/prof.log): сессия с 300-го кадра сообщала
  время кадра экрана загрузки (~2 мс) — поток загрузки карты сидел на A720 2,0 ГГц, X4 на 800-900 МГц: level.dat 66,5 с;
  без ADPF 31,6 с, но в игре 30 FPS против 46. 0.140: сессия только пока игра тикает (после 3 с тиков, закрыть после 1 с
  без) — загрузка 31,5 с и в игре 40-50 FPS (журнал кадров, без замера bench). Загрузка карты — один поток игры
  (EntitiesOnMapIterator::moveToNextValid ~28 %, MapSetupHelper, Map::checkConsistency).
- 2026-11-25 работа в фоне (0.176, по коду SDL3 и SDLActivity; на телефоне не проверено): с SDL_ANDROID_BLOCK_ON_PAUSE=0
  SDL не блокирует и не ставит звук на паузу, но всё равно отпускает GL-контекст (android_egl_context_backup). Своё
  «продолжить» SDL делает только при готовой поверхности И фокусе, а это позже Activity.onResume — ждать надо возврата
  контекста (eglGetCurrentContext), а не флага из Java, иначе игра рисует без контекста.
- 2026-11-25 фон (fnative.log 0.177 с телефона пользователя, Adreno 830, 2.1.19): Factorio делает 1–2 тика на кадр —
  при ~5 кадрах/с в фоне меню шло 4,8 тика/с, загрузка спрайтов 146 с. Причины: свой пейсинг 10 FPS и SDL_PumpEvents,
  который при паузе SDL (BLOCK_ON_PAUSE=0) ждёт до 100 мс каждый вызов. В фоне — 30 FPS и редкий опрос (0.178, ждёт лога).
  Игра создаёт один GL-контекст (проверено в proot): лишних SDL_GL_CreateContext при загрузке нет.
- 2026-11-27 замер энергии в proot (этот телефон, nubia Adreno 830): /sys/class/power_supply/battery/current_now
  сильно сглажен (под нагрузкой растёт десятки секунд) — за окно 60–90 с ватты недостоверны, рост от прогона к прогону
  (нагрев). Сравнивать мс/тик (--benchmark) или ЦП-время процесса. В proot бинарник fnative из /tmp не создаёт окно
  (eglQueryDevicesEXT missing) — запускать из /root (work/pw). Offscreen с --load-game 2m_final: 60 FPS, 0 тиков/с
  даже с FN_TEST_FOCUS_AT — симуляцию так не нагрузить, нужен --benchmark.
- 2026-11-30 (refactor) eglGetProcAddress на Adreno 830 (proot, tests: /tmp/fnr/t/egltime.c): промах 0,5–0,9 мс, первый
  вызов в процессе ~310 мс; dlsym из libGLESv3 ~0,15 мс. Игра спрашивает ~100 функций настольного GL, которых нет в
  GLES: 4 поиска на каждую (имя, EXT, OES, KHR) стоили 0,43 с запуска. Суффикс KHR не нашёл ни одной (KHR_debug — ядро
  GLES 3.2), EXT/OES нужны (glMapBufferOES, glQueryCounterEXT, glMultiDrawArraysEXT…). Имя без суффикса через EGL
  тоже нужно: Adreno отдаёт там glPointSize, glLogicOp, glPointParameterf(v).
- 2026-12-12 MIUI (Xiaomi 14T Pro, HyperOS/Android 14): окно «Сталася помилка» во время игры — сторож
  ScoutDisplayMemoryManager (miui-services.jar): память ГП процесса > 1 572 864 кБ (порог зашит) → отчёт
  GpuMemory_leak и окно; в фоне может убить процесс. Мега-база просит 3,46 ГБ (FN_GL_MEM=1 — дублей нет), ниже порога
  только снижением качества. Не путать с ANR: exit-info без записей ANR, окно MiuiWarning в `dumpsys window`.
- 2026-12-12 Нагрев на Mali-телефоне: прежде чем искать в FNative, смотреть весь телефон (`top -H`, /proc/vmstat).
  На 9300+ фоновое приложение (Tencent 应用宝) в цикле убийство/перезапуск MIUI брало ~245 % ЦП — столько же,
  сколько игра; kswapd 20–45 %, подкачка 100–170 МБ/с. Счётчики только своего процесса (threads.log) этого не видят.
- 2026-12-12 FN_GPU_PASSES (fngl.c) пишет по проходам отрисовки, clear, invalidate, тесты глубины/трафарета и вложения
  буферов. Мега-база: глубина и трафарет не включаются; у главного буфера (RGBA8) их нет — экономить там нечего.
