# LEARNING — Сборка и проверки: APK, NDK, подпись, proot-тесты, инструменты

Часть LEARNING.md (указатель — там). Записи перенесены как были, по дате.

- 2026-11-16: Termux/proot не читает Android/data (Permission denied), adb не подключён. Журналы и write-data приложения — в Download/FactorioNative.
- 2026-11-16, пользователь: APK проверяет он сам на телефоне; не воспроизводить Android-условия в proot.
- 2026-11-16: отключение ARB_buffer_storage (v0.5) НЕ убрало «чужие спрайты» на телефоне — гипотеза опровергнута.
  Игра пишет вершины через glMapBufferRange(WRITE|UNSYNCHRONIZED=0x22) без fence (трассировка в proot).
  v0.6 (fence, CPU не дальше 1 кадра) на телефоне НЕ помог — опровергнуто.
- 2026-11-16 ПРИЧИНА «чужих спрайтов»/чёрных блоков найдена (воспроизведено в proot при 1216x2688,
  FN_OFFSCREEN_SIZE): потоковые буферы 1 МБ, игра делает glBufferData(NULL) и затем
  glMapBufferRange(off 0, WRITE|UNSYNCHRONIZED). Adreno при такой записи не даёт новое хранилище.
  Без UNSYNCHRONIZED — чисто, но 21 fps. Исправление (FNGL_SYNC_MAPS=2): карта с offset 0 →
  INVALIDATE_BUFFER без UNSYNCHRONIZED; 12 сцен меню чистые, 55–59 fps. Артефакт зависит от размера кадра.
- 2026-11-16 (v0.7–v0.10): трассирующие обёртки (draw/copy/readpixels) включались вместе с FNGL_SYNC_MAPS —
  лишняя функция на каждом draw. Разделено в v0.11: без FNGL_TRACE обёрнут только glMapBufferRange.
- 2026-11-17 подпись: свой ключ /root/factorio-native-keys (не в git), SHA-256 09dd73cc…; смена с debug-ключа
  требует удалить старое приложение. Имя приложения FNative, package com.factorynative прежний.
- 2026-11-17 (v0.47): офлайн-сборка не разрешает commons-compress 1.21 (нет родительских POM в кэше Gradle); 1.28 есть,
  но тянет commons-io/codec/lang3. Распаковка tar — свой короткий читатель в FirstRun (ustar, GNU 'L', pax path),
  xz — org.tukaani:xz:1.7 (в кэше). Проверено на factorio-demo 2.1.23: 8450 файлов, имена и размеры = `tar -tvJf`,
  содержимое выборки = `tar -xJf`.
- 2026-11-19 локализация (v0.114): новый текст интерфейса пишется в коде по-русски в Tr.t("…") и добавляется строкой
  «исходник<TAB>перевод» во ВСЕ assets/i18n/*.tsv (ключ — как в исходнике Java, \n буквально). Строку, у которой перевод
  совпадает с исходником, тоже писать: без неё Tr.t берёт английский (так чуть не потерялись украинские названия тем).
  Названия тем, вкладок и 'ПКМ', 'Пробел', 'Колесо' — внутренние ключи (prefs, значки): их переводить только при показе
  (Tr.t(label)), не в объявлении. Tr.t нельзя звать в static/полях класса — до Tr.init вернётся русский.
- 2026-11-20 мышь с захватом (requestPointerCapture): 1) суммировать e.getHistoricalX/Y — при 1000 Гц в одном событии
  много сдвигов (иначе «очень медленно»); 2) захват оконный, но события идут View с фокусом; не принятые уходят в
  Activity.dispatchTrackballEvent (SOURCE_MOUSE_RELATIVE) — ловить там; 3) события без захвата несут место системного
  указателя — не ставить туда свой курсор (скачок). Основание: видео с телефона и код AOSP ViewRootImpl; v0.127 подтверждена на телефоне 2026-11-20.
- 2026-11-26 NDK здесь = обёртки над системным clang 21 с заголовками NDK: arm_neon.h не совпадает со встроенными
  функциями («incompatible constant for this __builtin_neon function»). Брать arm_*.h системного clang через -I
  (tools/build-astcenc.sh); весь resource-dir подключать нельзя (ломает <stddef.h> libc++).
- 2026-11-27 логи вырезаны по решению пользователя («жрёт много», 0.204). ЗАМЕНЕНО 2026-11-30 (ветка refactor): пользователь
  попросил галочки логирования в «Тестах». Теперь логи — категории во время работы (FN_LOG, common/fnlog.h), по
  умолчанию всё выключено: ничего не пишется, выключенная категория стоит одну проверку бита. Сборки FN_LOG=1 больше
  нет. Справка: docs/LOGS.md.
- 2026-11-27 Android Lint: нужен JAVA_HOME=/usr/lib/jvm/java-17-openjdk-arm64 (с Java 25 Gradle падает на javaCompiler);
  первый запуск без --offline (lint-gradle 32.3.1 не было в кеше), дальше можно --offline. Отчёт:
  android/app/build/intermediates/lint_intermediate_text_report/debug/lintReportDebug/lint-results-debug.txt.
  Ошибки MissingPermission в org.libsdl — вендорный SDL, не наши.
- 2026-11-30, перенос рефакторинга: javac при внутреннем сбое пишет javac.<дата>.args в текущую папку; три таких файла
  попали в коммит ветки refactor (android/app/src/main/java/...). Теперь `javac.*.args` в .gitignore; перед коммитом
  смотреть `git status` на неожиданные файлы. Подтверждение: коммит 19cd82d (удаление).
- 2026-12-08, релизы и окно обновления: приложение (Updates.java, с 0.371) берёт короткий список из раздела
  «### Коротко» описания последнего релиза (иначе — жирные заголовки ниже первого «###»). В описание каждого релиза
  включать «### Коротко»: 5–10 строк «- …» по-русски, только нововведения и исправления.
- 2026-12-12, стенд proot (tools/run-offscreen.sh) падал: libfnsdl с -landroid тянул libandroid, а экспортированный
  символ linkernsbypass из libadrenotools перехватывал загрузку — сначала нет eglQueryDevicesEXT, затем SIGSEGV в
  android_get_exported_namespace. Исправление: без -landroid, `-Wl,--exclude-libs,ALL`, linkernsbypass_init() лениво
  (std::call_once) перед adrenotools_open_libvulkan. Найдено бисекцией по старым библиотекам APK и gdb (87cb79c).
  Путь своего драйвера Turnip после этой правки проверять на 8 Элит.
- 2026-12-13, Android 10 (Pocophone F1, SD 845): «dlopen failed: cannot locate symbol sem_clockwait … libSDL3.so».
  work/sdl3-build был настроен с ANDROID_PLATFORM=android-30 при minSdk 29. SDL3 собирать с android-29 в чистой папке
  (смена уровня в старом кэше не перепроверяет HAVE_*), патч patches/sdl3-android-sem-monotonic.patch сохраняет
  монотонное ожидание. Проверка APK: в .so нет версий символов @LIBC_R и новее (llvm-readelf --dyn-syms). Запуск на
  Android 10 ещё не подтверждён.
- 2026-12-15 свой драйвер Vulkan (Turnip) падал на Mi 10T Pro: SIGSEGV pc 0 в libhook_impl.so
  (hook_android_load_sphal_library → android_create_namespace). После 87cb79c инициализация linkernsbypass ленивая,
  а у libhook_impl.so своя копия кода, и её никто не вызывал. В hook_impl.cpp — конструктор с linkernsbypass_init().
  build-apk.sh пересобирает хуки только без out/libmain_hook.so: после правок libadrenotools удалить его.
- 2026-12-16 проверочные сборки с UBSan (стенд proot): компилировать наши .c с `-fsanitize=undefined
  -fno-sanitize=vptr,function -fsanitize-minimal-runtime`, а линковать БЕЗ -fsanitize, добавив
  libclang_rt.ubsan_minimal-aarch64-android.a явно: с -fsanitize (и даже -static-libsan) в .so попадает
  NEEDED libclang_rt.ubsan_minimal…so, и окно не создаётся («eglQueryDevicesEXT is missing», как при libandroid).
  Исполняемый файл и libfnsdl класть под /root (из /tmp загрузчик Android не открывает: namespace "(default)").
  Проверка, что ловит: тестовая программа с переполнением печатает «ubsan: add-overflow by 0x…». Итог 2026-12-16:
  0 нарушений — GLES из кэша и первая загрузка с ASTC, nvk, загрузчик (2m_final до открытия карты).
- 2026-12-23 libSDL3.so до 0.465 собиралась БЕЗ NEON: из-за чужого arm_neon.h (см. 2026-11-26) проверка CMake молча ставила
  SDL_DISABLE_NEON. Теперь tools/build-sdl3.sh (чистая папка, свои arm_*.h, отказ без NEON). Стенд микшера: пересчёт
  частоты в 1,6 раза быстрее; в самой игре разница в пределах шума (таких звуков мало). work/sdl3-host (стенд) — ещё без NEON.
