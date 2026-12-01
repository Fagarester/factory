# Profile controls (профили элементов)

Gear menu → "Управление" → "Профили элементов" (one of three kinds: standard keys, profiles, own Lua keys; pref
`controlsKind` 0/1/2 in prefs "game", before 0.216 only `customControls`). ✎ opens the editor over the game; the line
"Профиль: … ▾" picks the profile in use (pref `padProfile` = file name). Since 0.216; drawer and own menu since 0.217.

Origin: the user's layouts and element types of Factory (/root/factory, com.factory.inputcontrols, Winlator-based).
Factory is GPL-3 with LGPL-2.1 Winlator code, FNative is MIT: the code is written anew, not copied. Copied as data:
the user's profile "control" (.icp; since 0.221 the only bundled one), the user's letters and words (pictures), the id → game file table of the game icons.

## Parts

| Part | Where |
|---|---|
| Model, files | `PadProfile.java`: profile, element, style, own-menu node; reads Factory's .icp, converts old .icp files (profiles/old) |
| File format | `PadFormat.java`: FNative's .fnp ("fnative-profile", version 2) — its structure is in the class comment |
| Bindings | `PadBinding.java`: Factory's names (KEY_Q, MOUSE_RIGHT_BUTTON, MOUSE_SCROLL_UP, MOUSE_MOVE_LEFT …) → key codes, mouse, wheel, cursor; GAMEPAD_* kept, inert |
| Runtime | `PadControls.java`: one PadView per element straight in the keys' overlay, counted presses, catcher for open menus |
| Element | `PadView.java`: drawing and touches of all 9 types |
| Icons | `PadIcons.java`: 1..63 drawn signs (Enter, mouse buttons, menu), 64..999 game icons from the game folder by `assets/pads/game-icons.txt`, 1000+ letters/words in `assets/pads/letters`, `words` |
| Look and windows | `PadLook.java` (the gear menu's look: Factorio theme sprites or the key theme), `PadDialog.java` (lists, a text, a question, any view in that look) |
| Colour picker | `PadColor.java`: hue ring, saturation, lightness, transparency, #RRGGBB; applied live, "Отмена" restores |
| Editor | `PadEditor.java`: a button's panel has two tabs in its fixed head, "Общая" and "Слои"; move (1 % grid), add, copy, delete, element panel, style panel, own-menu buttons, profiles (choose, new, copy, rename, delete) |
| Bundled profile | `assets/pads/profiles/controls-1.fnp` ("control"; made with `tests/pads/run.sh --to-fnp IN OUT`) → `Download/FactorioNative/profiles/` (a file the player saved, `userModified`, is kept on update; controls-2…5 of 0.216–0.220 are removed unless saved) |

## Look of a button (0.219–0.232)

`PadProfile.Look` (JSON "look", buttons and own-menu roots): `base` (half size in steps; old shapes: CIRCLE 3, SQUARE
2.5, RECT / ROUND_RECT 4 x 2), `morphMs`, two states `states` = [rest, pressed] — the editor's tabs "До нажатия" /
"При нажатии", set alike — and the background shape behind the button in both states `bgStates` (tab "Фон формы",
the same settings; unseen by default; the first old copy under the button is read into it). Each state (`Layer`): form (corner 0..1 — 1 is a circle or a capsule, rotation, aspect,
size), fill (colour with alpha), line (own colour; -1 = the profile style's, files before 0.228), neon (colour, size,
over/under), effect (bloom = light inside from the centre; linear or radial gradient = the fill). A press flows from
rest into pressed (form, colours, glow mix; two different effects cross-fade); the text and icon follow the size.
Older looks (0.219 form/under, 0.221 top/layers, 0.222–0.231 layers with press size/colour, neon only while pressed,
morph) are read into the two states; extra copies under the button are dropped. "shape" is still written (the
nearest of the four) for Factory. The touch follows the rest state (Region of the path, 8 % bigger).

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

`tests/pads/run.sh`: the bundled profile and tests/pads/data/controls-5.icp (Factory's, with a drawer and an own menu) parse, every binding is known, write → read is the same, Factory's fields
are kept, own menu and drawer read right. Drawing and touches (PadView, PadEditor) are not covered: phone only.
