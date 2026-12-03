# Own controls (своё управление)

Gear menu → "Управление" → "Редактор с помощью кода" (radio in the box of the standard keys) and ✎ (the editor). Off: the standard key column of
GameActivity, unchanged. On: the keys of a layout, each run by its Lua code. Since 0.209.

## Parts

| Part | Where |
|---|---|
| Lua 5.4.9 + JNI bridge | `fnlua/lua_jni.c`, `tools/build-lua.sh` → `libfnlua.so` (source in `work/`, SHA-256 checked) |
| Java side of the bridge | `Lua.java` (state handles, `host(name, ...)` calls back into Java) |
| Script API (read-only) | `assets/controls/api.lua`: keys, mouse, wheel, timers, stick, ring, quick bar, card, key looks |
| Mechanics library | `assets/controls/mech.lua`: key, toggle, chord, mouse, macro, tap_hold, rmb, r_wheel, alt_space, modifier — optional for own code; the default keys and templates do not use it (since 0.212) |
| Default keys | `assets/controls/keys/*.lua`: the standard column (Q, E, ПКМ, R, Alt, Shift, Ctrl), each with its whole mechanic in its own code (the user's wish 2026-12-01: open a key, see all of it) |
| Help | `assets/controls/help.txt`: the "Функции" tab of the help (functions, key names, limits, an example), copyable for an AI chat |
| Templates | `assets/controls/templates/*.lua`: full code of the new key's templates |
| Old short codes | `assets/controls/old-short/*.lua`: 0.209–0.211 defaults (one library call); an untouched one in controls.json is replaced by the full code on load |
| Layout | `CustomLayout.java`: `Download/FactorioNative/controls.json` (keys: id, label, x, y, w, h in dp, code; lib) |
| Runtime | `CustomKeys.java`: the key views, touches → `__event`, `host` calls → the game, errors, console |
| Editor | `ControlsEditor.java`: move, resize, add (templates), copy, delete, "Редактировать" panel (label, ID, size and the code; "Справка" = two tabs: functions (help.txt) and the library, read-only), test |
| Code view | `CodeScroller.java`: scrolls both ways at once with a fling, two fingers zoom the text (7..28 sp, remembered) |

## Rules

- A key's code returns a table of handlers (`setup`, `down`, `move`, `up`) or defines them as globals. Handlers
  get the key (`self`), the finger in raw screen pixels, and for `up` whether the finger was lifted (not cancelled).
- Scripts have no files, no `os`, no `load`; one call from Java may run 20 M instructions, a state 32 MB.
- An error lets go of everything the scripts hold (keys, mouse, stick, ring, card, timers), gives the key a red
  frame and stops that key until the code is applied again; the text goes to the editor's console.
- The console under the code folds (folded by default; remembered).
- "Применить" in the "Параметры" panel takes the fields and the code and rebuilds the live keys from the working copy; "Готово" writes controls.json,
  "Отмена" brings back the layout as it was when the editor opened.

## Tests

`HOST=1 tools/build-lua.sh && tests/lua/run.sh`: the default keys' mechanics (the same key sequences as the Java
ones), the templates, a broken key, the instruction and memory limits, no `io`. The phone UI is not covered.

## The driving keys (0.309)

Gear menu → "Кнопки транспорта" ✎ opens this same editor (ControlsEditor with `drive` on) for a second layout,
`drive.json` (CustomLayout.driveFile, its own CustomKeys in DriveKeys): shown only while the player rides a car, a
tank or a train (loader/vehicle.c). By default four keys, `forward` `back` `left` `right` (templates/key.lua holding
W S A D), placed where the 0.304–0.308 driving keys were put (prefs driveKeyN). "Сбросить" brings the four back.
The finger and stick drives press W S A D themselves and light the key of that ID, if it is still there.
