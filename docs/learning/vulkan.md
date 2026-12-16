# LEARNING — Vulkan (nvk), драйверы Adreno/Mali, Turnip, adrenotools

Читать до работы с fnsdl/nvk/*, vk_core, выбором драйвера. ASTC в Vulkan — в textures.md. Соседние темы: textures.md (форматы, ASTC/ETC2/BC, кэш атласов), vulkan.md (Vulkan/nvk, драйверы), graphics.md (GL/GLES, апскейл, производительность).

- 2026-11-17: системный ANGLE: /system/lib64/lib{EGL,GLESv2}_angle.so (зависимости только публичные NDK). В proot Vulkan не инициализируется (не показатель). FN_ANGLE обрабатывать ПОСЛЕ разбора --fn-env.
- 2026-11-23 Масштаб рендера на ходу (0.135): апскейлер не должен заводить свой кадр при 100 % (fn_upscale_begin
  ранний выход) — иначе кадр уходит в невидимый буфер; смена применяется ПОСЛЕ swap, затем игре шлются
  SDL_EVENT_WINDOW_RESIZED и PIXEL_SIZE_CHANGED — Factorio пересоздаёт буферы сама (проверено в proot: 100→50→100→75 %,
  FN_UPSCALE_TEST). С Vulkan не применяется (нет GL-контекста). Настройки лаунчера читаются MODE_MULTI_PROCESS: игра
  (процесс :game) пишет их из «Графики».
- 2026-11-23 (Vulkan, телефон пользователя nubia NX789J / Adreno 830, FNative 0.136, lab-20261123-174454, 2 круга,
  _autosave2, mimalloc вкл): OpenGL ES 59,2 UPS / 59,2 FPS / 4,65 Вт (4,62–4,68); Vulkan 60,0 / 60,0 / 4,90 Вт
  (4,81–5,00) — Vulkan на 5 % ватт ДОРОЖЕ, разбросы не пересекаются; энергия на кадр 0,079 против 0,082 Дж. ГП 38 %
  против 35 %. Шаг симуляции 11,3 против 9,9 мс ЦП (у базы большой разброс 10,3–12,3). Vulkan: 16 проходов на кадр,
  7 загрузок цвета. Итог на Adreno: Vulkan не выгоднее OpenGL ES по энергии.
- 2026-11-23 (nvk): методы GraphicsInterfaceOpenGL::create* и copyToMemoryBitmap возвращают std::unique_ptr через x8
  (косвенный результат C++); из C его не взять — переходники fnsdl/nvk/nvk_thunk.S кладут x8 в следующий свободный регистр
  аргумента (ошибка регистра дала SIGSEGV в createUniformBuffer). Глобальные счётчики игры: VideoResource::nextSequentialId,
  VideoBufferOpenGL::nextUniqueId (символы есть). Проверено запуском в proot (/tmp/fn-nvk/run3.log).
- 2026-11-24 nvk pre-rotation: проверять без экрана через NVK_FAKE_WINDOW=0..3 (окно рисуется в повёрнутый образ,
  снимок поворачивается обратно); на неподвижной карте (пауза под диалогом) снимки совпадают пиксель в пиксель с
  обычным режимом — точная проверка формул. Меню для сравнения не годится: фоновая карта случайная. 25 фрагментных
  шейдеров игры читают gl_FragCoord, 8 — dFdx/dFdy: при повороте их нужно возвращать в координаты GL
  (vk_shader.cpp window_prelude). Android отдаёт currentExtent в повёрнутой ориентации: для 90/270 менять местами.
- 2026-11-24 nvk апскейл: раскладка набора дескрипторов для vkCmdPushDescriptorSetKHR обязана иметь флаг
  VK_DESCRIPTOR_SET_LAYOUT_CREATE_PUSH_DESCRIPTOR_BIT_KHR — без него Adreno падает SIGSEGV в драйвере (proot, up-b1.log).
  glslang не принимает квалификатор точности у конструктора («coord + highp vec2(...)» в sgsr1.h), драйверы GLES
  принимали — для Vulkan он убирается в gsr_source.
- 2026-11-26 выход из игры: после возврата main игры только _exit. exit() запускал деструкторы игры и выгружал драйвер
  Mali, пока hwui ещё рисовал оверлей → SIGSEGV в eglQuerySurface, обработчик игры писал в закрытый лог (FORTIFY:
  fwrite null FILE*, destroyed mutex) и процесс висел (fnative.log 9300+, 0.179). Признак: «EGLDisplay … not properly terminated».
- 2026-11-26 ANR без остановки UI-потока: на 9300+ (nvk) Android показывал «не отвечает», а сторож UI-потока (anr.log,
  порог 2 с) молчал. Признак ANR в prof.log — поток «Signal Catcher» (ART снимает дамп стеков). Причину ANR видно только
  в записи Android: ApplicationExitInfo (exits.log, с 0.184).
- 2026-12-08, Vulkan-рендер на 2.1.25: молча уходил в OpenGL ES (layout check). В 2.1.25 у VideoBitmapArrayOpenGL
  после слоёв новое поле u32 (+0x18 = 1): 48 байт вместо 40, уровни/формат/имя на 4 дальше (0x1d/0x20/0x28);
  остальные 24 проверки и все 49 символов совпадают (проверено скриптом по бинарнику). nvk_ba_shift из кода
  createVideoBitmapArray. Отказ Vulkan теперь виден: vk-status.txt → «Графика» → «Сейчас работает».
- 2026-12-16 Vulkan, апскейл включён на ходу после старта на 100 %: картинка крупнее кадра, держится за левый нижний
  угол, с каждым шагом сильнее; после перезапуска верно. Подмена SDL_GetWindowSize* / мыши (fnsdl.c) в Vulkan ставилась
  только при масштабе < 1 со старта — игра продолжала брать полный размер окна. Теперь всегда (как в GLES).
  Стенд: NVK_FAKE_WINDOW=1 + FN_UPSCALE_TEST со старта 1.0 воспроизводит; со старта 0.75 — нет.
