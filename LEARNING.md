# LEARNING — FNative (Factorio for Linux ARM64 on Android, natively)

Подтверждённые уроки проекта. Здесь только указатель и решения пользователя; сами уроки — по темам в docs/learning/.
Читать тему **до работы в её области** (не все сразу). Новый урок — в файл своей темы, по дате; состояние работы —
в CONTINUE.md.

| Тема | Файл | Читать, когда работа касается |
|---|---|---|
| Приложение | [docs/learning/app.md](docs/learning/app.md) | Java-интерфейса вне управления: меню-шестерёнки, темы Factorio, окон, файлов игры, звука, переводов |
| Управление | [docs/learning/controls.md](docs/learning/controls.md) | кнопок, профилей .fnp, PadEditor, геймпада, тача/курсора, клавиатур, NumPad/KeyPicker, транспорта (UI) |
| Графика | [docs/learning/graphics.md](docs/learning/graphics.md) | GL/GLES-слоя (fngl), ANGLE, апскейла, разрешения и соотношения сторон, производительности |
| Текстуры | [docs/learning/textures.md](docs/learning/textures.md) | форматов ETC2/ASTC/BC, TexFormat, кэша атласов, сжатия текстур и звука (fnsdl/tex, fntex) |
| Vulkan | [docs/learning/vulkan.md](docs/learning/vulkan.md) | Vulkan/nvk, драйверов Mali/Adreno, Turnip, adrenotools |
| Загрузчик | [docs/learning/loader.md](docs/learning/loader.md) | loader/*.c: ELF, bionic, TLS, перехватов функций игры, смещений в бинарнике, libfnsdl, распаковки |
| Сеть | [docs/learning/net.md](docs/learning/net.md) | NetPage/NetTunnel/NetChat: туннеля, приглашений, чата, рации, пинга |
| Сборка | [docs/learning/build.md](docs/learning/build.md) | сборки APK, NDK, подписи, proot-проверок, инструментов tools/ |

Общее для перехватов функций игры (подробности — loader.md): смещения полей и слоты vtable читать из инструкций
игры при запуске, не вписывать числами — они меняются между версиями (2.1.19 → 2.1.25).

## Решения пользователя

- 2026-11-25, решение пользователя (сеть): на экране приложения не показывать IP-адреса, порты и данные роутера (ни хосту,
  ни гостю) и ничего не класть в буфер обмена само — стримы, видео, скриншоты. Новые тексты статуса пропускать через
  NetTunnel.noAddr; подробности — docs/NETWORK.md «Приватность экрана». Пароль приглашения рядом с QR тоже утечка.
- Публикация на GitHub (push, релизы) — только по прямой команде пользователя.
