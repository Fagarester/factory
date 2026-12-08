# Profile controls (профили элементов)

Gear menu → "Управление" → "Кастомное управление" (one of three kinds: standard keys, profiles, own Lua keys; pref
`controlsKind` 0/1/2 in prefs "game", before 0.216 only `customControls`). ✎ opens the editor over the game; the line
"Профиль: … ▾" picks the profile in use (pref `padProfile` = file name). Since 0.216; drawer and own menu since 0.217.

Origin: the user's layouts and element types of Factory (/root/factory, com.factory.inputcontrols, Winlator-based).
Factory is GPL-3 with LGPL-2.1 Winlator code, FNative is MIT: the code is written anew, not copied. Copied as data:
the user's profile "control" (the only bundled one; since 0.250 as .fnp), the user's letters and words (pictures),
the id → game file table of the game icons. Factory's own file format (.icp) is not read since 0.250.

## Parts

| Part | Where |
|---|---|
| Model, files | `PadProfile.java`: profile, element, style, own-menu node, look; the profiles folder (*.fnp only) |
| File format | `PadFormat.java`: FNative's .fnp ("fnative-profile", version 2) — its structure is in the class comment |
| Bindings | `PadBinding.java`: names (KEY_Q, MOUSE_RIGHT_BUTTON, MOUSE_SCROLL_UP, MOUSE_MOVE_LEFT …) → key codes, mouse, wheel, cursor; GAMEPAD_* inert |
| Runtime | `PadControls.java`: one PadView per element straight in the keys' overlay, counted presses, catcher for open menus |
| Element | `PadView.java`: drawing and touches of all 9 types |
| Icons | `PadIcons.java`: 1..63 drawn signs (Enter, mouse buttons, menu), 64..999 game icons from the game folder by `assets/pads/game-icons.txt`, 1000+ letters/words in `assets/pads/letters`, `words` |
| Look and windows | `PadLook.java` (the gear menu's look: Factorio theme sprites or the key theme), `PadDialog.java` (lists, a text, a question, any view in that look) |
| Colour picker | `PadColor.java`: hue ring, saturation, lightness, transparency, #RRGGBB; applied live, "Отмена" restores |
| Editor | `PadEditor.java`: a button's panel has two tabs in its fixed head, "Общая" and "Слои"; move (1 % grid), add, copy, delete, element panel, style panel, own-menu buttons, profiles (choose, new, copy, rename, delete) |
| Export / import | profiles window: ⤴ writes Download/FNative-profiles/<name>.fnp; "Импорт" lists .fnp in Download and Download/FNative-profiles, adds the chosen one as a new profile |
| Bundled profile | `assets/pads/profiles/controls-1.fnp` ("control"; made with `tests/pads/run.sh --to-fnp IN OUT`) → `Download/FactorioNative/profiles/` (a file the player saved, `userModified`, is kept on update; controls-2…5 of 0.216–0.220 are removed unless saved) |

## Look of a button (0.219–0.232)

`PadProfile.Look` ("look" in the .fnp, buttons and own-menu roots): `base` (half size in steps), the transition time,
two states — the editor's tabs "До нажатия" / "При нажатии", set alike — and the background shape behind the button in
both states (tab "Фон формы", the same settings; unseen by default). Each state (`Layer`): form (corner 0..1 — 1 is a
circle or a capsule, rotation, aspect, size), fill (a colour with alpha, or a radial gradient centre → edge with the
reach of each), line (own colour, or "style": the profile style's), neon (colour, size, over/under), effect (bloom =
light inside from the centre; linear or radial gradient = the fill). A press flows from rest into pressed (form,
colours, glow mix; a part unseen in one state takes its colour from the other; two different effects cross-fade); the
text and icon follow the size. The touch follows the rest state (Region of the path, 8 % bigger).

## Kinds (0.253)

New elements: button, stick, wheel, radial menu, drawer, own menu (PadProfile.NEW_TYPES); a d-pad, a trackpad, a row of
keys of older files still work. The stick is FNative's own stick in a zone (zoneW, zoneH of the screen): the touch puts
it under the finger, on a leash, 8 ways, a tap clicks there; its knob is the look's form, its ring the background; the
pressed state is the look when pushed all the way. The wheel is a strip in its look (high: up and down). The drawer's
buttons are the form, its panel the background. A button of an own menu has a face (an Element of type BUTTON: keys,
label, look) and is chosen and moved in the editor by touch.

Transport (0.347–0.348, type "vehicle", `"drive": "keys" | "finger" | "stick"`): seen only in the editor (a dashed
square 🚗; the finger's way: a dashed circle, the element itself, its size the finger drive's dead circle). Its parts
are ordinary elements with `"part"`: four buttons W S A D ("keys", made with the element; a train's always) and a stick
("stick", made when the way is first set to it; it steers as DriveKeys' stick drive, not by its keys). In the editor
only the parts of the way now show; in the game they show only while that way drives (PadControls.hiddenNow /
setDriving ← DriveKeys.riding), the profile's other sticks hide while driving. The stick and the circle steer through
DriveKeys.steer (the same drive as the standard finger and stick drives). Deleting the last transport element deletes
its parts. The first such element counts.

## The game's look (0.349)

FactorioPad: the game's button (gui-new.png, read pixel by pixel): grey 0x8E8E8E with the effect «Рамка» (BEVEL: light
along the top, darker sides, dark bottom — blurred outline lines inside the form, so any form), orange 0xF0BE63 with
«Вдавленная» (INSET: dark top and sides) while pressed, a dark line, a dark slot behind, dark labels (0.353; 0.349: a
linear gradient). Every new element of the editor gets it (FactorioPad.fresh: a button
also nearly square, pushed in a little), new own-menu buttons and the transport's parts too; "Профиль ▾" → «Стиль
Factorio» puts a whole profile in it (colours, lines and effects only; forms and sizes stay). The bundled "Factorio"
profile (controls-2) is made with it; a player's saved copy is kept as it is (installBundled).

## Looks and the gamepad's profiles (0.367)

FactorioPad.LOOKS: FACTORIO (above), ORANGE (dark see-through, orange line and labels, orange pressed in), GLASS (faint
white with a gleam, white line and labels, a glow pressed). A profile keeps its look ("look" in the file, Factorio not
written): the editor's new elements take it; "Профиль ▾" → «Стиль» (the gamepad editor: «Стиль») puts all in one.
Bundled: controls-2 "Factorio", controls-3 "Оранжевый", controls-4 "Стекло" (the same layout). The on-screen gamepad
has profiles too: *.fnpad in the profiles' folder, GamepadView.BUNDLED (gamepad-factorio/-orange/-glass, made from
GamepadView.standard() in code, written when missing or not saved by the player), the old gamepad.fnpad is one of them;
prefs gamepadProfile (default gamepad-factorio); the gear menu's «Профиль: … ▾» beside the gamepad's pencil.

## Rules

- Each element is its own view in the overlay: a full-screen layer that holds a finger gets every further finger
  inside its bounds from Android without asking (ViewGroup touch targets), so the game would lose them.
- The dynamic stick of the left side is off with profiles (they bring their own stick).
- Sizes: unit u = 1 % of the screen width; x, y = the element's centre as a part of the screen (Factory's sizes).
- A closed drawer is moved past its edge (translation), so its hidden panel takes no touches.
- An open radial or own menu adds a full-screen catcher below the menu: a tap on a menu button is taken, a tap
  beside it closes the menu and goes on to the game.
- Trackpad with mouse moves: the finger moves the cursor (also in touch mode: the mouse buttons go there), a short
  tap clicks. Stick / d-pad with mouse moves: the cursor moves while held.

## Tests

`tests/pads/run.sh`: the bundled profile and tests/pads/data/controls-5.fnp (a drawer, an own menu, a radial menu, a
wheel) read, every binding is known, write → read → write is the same, every part of an element and of a look survives a
round trip, a file that is not .fnp is refused. Drawing and touches (PadView, PadEditor) are not covered: phone only.

## The on-screen gamepad's layout (0.296)

Gear menu → "Управление" → "Геймпад" ✎ opens the same editor (PadEditor with `gamepad` on) for one layout:
`PadProfile.dir()/gamepad.fnpad` (not `.fnp`: not listed among the profiles), the standard one made by
`GamepadView.standard()` (as the old fixed gamepad) until the player saves; "Сбросить" brings it back.

- Bindings `GAMEPAD_A B X Y LB RB LT RT BACK START L3 R3 DPAD_UP/RIGHT/DOWN/LEFT` on buttons (PadBinding.padKey,
  the triggers as axes: padTrigger), `GAMEPAD_LSTICK` / `GAMEPAD_RSTICK` as a stick's first binding: its axes,
  analog, a 4 dp dead zone, no tap click (PadView.stickSteer, PadControls.stick).
- They go to the virtual SDL gamepad (GamepadView: attachPad, button, axis, trigger); the rest value is sent first on
  each touch (SDL takes the first value as the rest). Elsewhere (profiles) GAMEPAD_ bindings do nothing.
- "＋" offers the gamepad's controls only; the binding pickers offer the gamepad's buttons; no "Вид" row.
- Test: tests/pads/run.sh (gamepad bindings and their round trip).
