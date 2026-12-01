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
| Model, files | `PadProfile.java`: profile, element, style, own-menu node; reads/writes Factory's .icp JSON, keeps unknown fields |
| Bindings | `PadBinding.java`: Factory's names (KEY_Q, MOUSE_RIGHT_BUTTON, MOUSE_SCROLL_UP, MOUSE_MOVE_LEFT …) → key codes, mouse, wheel, cursor; GAMEPAD_* kept, inert |
| Runtime | `PadControls.java`: one PadView per element straight in the keys' overlay, counted presses, catcher for open menus |
| Element | `PadView.java`: drawing and touches of all 9 types |
| Icons | `PadIcons.java`: 1..63 drawn signs (Enter, mouse buttons, menu), 64..999 game icons from the game folder by `assets/pads/game-icons.txt`, 1000+ letters/words in `assets/pads/letters`, `words` |
| Colour picker | `PadColor.java`: hue ring, saturation, lightness, transparency, #RRGGBB; applied live, "Отмена" restores |
| Editor | `PadEditor.java`: a button's panel has two tabs in its fixed head, "Общая" and "Слои"; move (1 % grid), add, copy, delete, element panel, style panel, own-menu buttons, profiles (choose, new, copy, rename, delete) |
| Bundled profile | `assets/pads/profiles/controls-1.icp` ("control") → `Download/FactorioNative/profiles/` (a file the player saved, `userModified`, is kept on update; controls-2…5 of 0.216–0.220 are removed unless saved) |

## Look of a button (0.219–0.222)

`PadProfile.Look` (JSON "look", buttons and own-menu roots): `base` (half size in steps; old shapes: CIRCLE 3, SQUARE
2.5, RECT / ROUND_RECT 4 x 2), `morphMs`, and the layers `all` (0 = the button, 1.. copies under it, 1 nearest). Each
`Layer`: form (corner 0..1 — 1 is a circle or a capsule, rotation, aspect, scale), fill (colour, alpha), line (style's
or own colour), press (size change −1..1) or `morph` = the index of the layer it flows into while pressed (that one,
marked ◆, is only a pressed look), neon (colour, size, only while pressed — fades in with the press, over/under), effect
(bloom = light inside the shape from its centre, added over the fill; linear or radial gradient = the fill; two different ones cross-fade in a morph), idle animation (PULSE, BREATHE, SPIN,
FLICKER, WAVE; speed, amount — only an animated button redraws every frame). Older looks (0.219 form/under, 0.221
top/layers) are read into this. "shape" is still written (the nearest of the four) for Factory. The touch follows the
button's layer at rest (Region of the path, 8 % bigger). The editor's "Тест" in the fixed panel head shows the press.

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
