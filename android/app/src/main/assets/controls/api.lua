-- FNative: API кнопок своего управления (часть приложения, в редакторе только для чтения).
-- Код каждой кнопки работает в своей таблице глобальных имён; чего в ней нет, берётся отсюда и из библиотеки mech.
-- Координаты — пиксели экрана (как у пальца); dp(n) переводит размер из dp в пиксели.

local host, load, setmetatable, type, error, tostring, select = host, load, setmetatable, type, error, tostring, select
local concat = table.concat
_G.host, _G.load = nil, nil  -- код кнопок не загружает чужой код и не обращается к приложению в обход API

-- ---- клавиатура и мышь игры

-- key("q", true) — нажать и держать, key("q", false) — отпустить.
-- Имена: a…z, 0…9, f1…f12, shift, ctrl, alt, space, enter, tab, esc, backspace, delete, up, down, left, right,
-- home, end, pageup, pagedown, insert, grave (`), minus, equals, comma, period, slash.
function key(name, down) host("key", name, down ~= false) end

-- press("q") — нажать и сразу отпустить.
function press(name)
  host("key", name, true)
  host("key", name, false)
end

-- chord("ctrl", "c") — нажать вместе: по порядку вниз, в обратном порядке вверх.
function chord(...)
  local n = select("#", ...)
  for i = 1, n do host("key", (select(i, ...)), true) end
  for i = n, 1, -1 do host("key", (select(i, ...)), false) end
end

-- mouse("left" | "right" | "middle", true / false) — кнопка мыши там, где курсор (режим «Курсор»)
-- или где было последнее касание игры (режим «Тач»).
function mouse(button, down) host("mouse", button or "left", down ~= false) end

function click(button)
  mouse(button, true)
  mouse(button, false)
end

-- wheel(1) — колесо вверх (приблизить), wheel(-1) — вниз.
function wheel(n) host("wheel", n or 1) end

-- Правая кнопка мыши там, где мышь игры: right_at_game(true) — нажать, right_at_game(false) — отпустить.
function right_at_game(down) host("rmb_game", down ~= false) end

-- ---- состояние

function mode() return host("mode") end        -- "touch" или "cursor"
function now() return host("now") end          -- миллисекунды
function dp(n) return host("dp", n) end        -- dp → пиксели

-- ---- таймеры: after(мс, функция) → номер; cancel(номер)

local timers, last_timer = {}, 0

function after(ms, fn)
  last_timer = last_timer + 1
  timers[last_timer] = fn
  host("after", last_timer, ms)
  return last_timer
end

function cancel(t)
  if t and timers[t] then
    timers[t] = nil
    host("cancel", t)
  end
end

function __timer(_, t)
  local f = timers[t]
  timers[t] = nil
  if f then f() end
end

-- ---- то, что рисует приложение

-- Стик на экране: центр (cx, cy), ручка в (x, y); stick() — убрать.
function stick(cx, cy, x, y) host("stick", cx, cy, x, y) end

-- Кольцо кнопок (как у Shift вправо): открыть в точке, вести за пальцем, закрыть (номер выбранной или -1).
function ring_open(x, y) host("ring_open", x, y) end
function ring_move(x, y) host("ring_move", x, y) end
function ring_close(ok) return host("ring_close", ok ~= false) end

-- Панель предметов (как у Ctrl вправо).
function quickbar() host("quickbar") end

-- Карточка над кнопкой k с текстом; card() — убрать.
function card(k, text) host("card", k and k.id, text) end

-- Касание «Тач» как правая кнопка: следующее касание игры будет правым кликом. Возвращает, включено ли.
function arm_right_click() return host("arm") end
function right_click_armed() return host("armed") end

-- Строка в консоль редактора (Код → внизу); print делает то же.
function log(...)
  local t = {}
  for i = 1, select("#", ...) do t[i] = tostring((select(i, ...))) end
  host("log", concat(t, " "))
end
print = log

-- ---- кнопки на экране

local keys, handlers = {}, {}

-- button("ctrl") — другая кнопка по её ID (или nil).
function button(id) return keys[id] end

local Key = {}

-- k.w, k.h — размер кнопки в пикселях
local function key_index(k, name)
  if name == "w" or name == "h" then
    local _, _, w, h = host("k_rect", k.id)
    return name == "w" and w or h
  end
  return Key[name]
end

function Key:paint(pressed) host("k_paint", self.id, pressed ~= false) end  -- вид нажатой / отпущенной
function Key:move(x, y) host("k_move", self.id, x, y) end                 -- сдвиг от своего места
function Key:offset() return host("k_offset", self.id) end                -- текущий сдвиг: x, y
function Key:back(ms) host("k_back", self.id, ms or 260) end              -- пружиной на место (и размер, прозрачность)
function Key:stop() host("k_stop", self.id) end                           -- остановить анимацию
function Key:scale(s) host("k_scale", self.id, s) end
function Key:alpha(a) host("k_alpha", self.id, a) end
function Key:raise(on) host("k_raise", self.id, on ~= false) end          -- поверх других кнопок
function Key:shrink() host("k_shrink", self.id) end                       -- исчезнуть, сжимаясь
function Key:rect() return host("k_rect", self.id) end                    -- место на экране: x, y, w, h
function Key:text(t) host("k_text", self.id, t) end
function Key:corner(t) host("k_corner", self.id, t) end                   -- маленькая надпись в углу
-- значки справа: "up", "down", "right", "cross" (ведёт как стик), "drum" (кольцо), "plusminus" (колесо)
function Key:marks(...) host("k_marks", self.id, concat({...}, " ")) end
function Key:wheel_show(on) host("k_wheel", self.id, on ~= false) end     -- колесо рядом с кнопкой
function Key:wheel_scroll(dy) host("k_wheel_scroll", self.id, dy) end
function Key:as_rmb() host("k_rmb", self.id) end                          -- это кнопка ПКМ (её вид в «Тач»)

-- ---- загрузка и события (их вызывает приложение)

function __load(id)
  local k = setmetatable({id = id}, {__index = key_index})
  keys[id] = k
  local env = setmetatable({self = k}, {__index = _G})
  local f, err = load(host("code", id), "=" .. id, "t", env)
  if not f then error(err, 0) end
  local h = f()
  if type(h) ~= "table" then h = {setup = env.setup, down = env.down, move = env.move, up = env.up} end
  handlers[id] = h
  if h.setup then h.setup(k) end
end

-- kind: 0 палец лёг, 1 палец двигается, 2 палец поднят, 3 касание отменено (up с ok = false)
function __event(id, kind, x, y)
  local h, k = handlers[id], keys[id]
  if not h then return end
  if kind == 0 then
    if h.down then h.down(k, x, y) end
  elseif kind == 1 then
    if h.move then h.move(k, x, y) end
  elseif h.up then
    h.up(k, x, y, kind == 2)
  end
end
