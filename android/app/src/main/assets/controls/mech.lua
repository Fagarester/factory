-- FNative: библиотека механик кнопок. Это наше управление, перенесённое на Lua: кнопки могут вызывать
-- функции отсюда; стандартные кнопки и шаблоны её не используют. Видна во вкладке «Библиотека» справки (только чтение).
-- Каждая функция возвращает таблицу обработчиков: setup(k), down(k, x, y), move(k, x, y), up(k, x, y, ok).

mech = {}

local HOLD_MS = 300  -- удержание: столько мс без движения
local sqrt, abs, max, min, atan, cos, sin = math.sqrt, math.abs, math.max, math.min, math.atan, math.cos, math.sin

-- ---- простые

-- Клавиша держится, пока палец на кнопке.
function mech.key(name)
  return {
    down = function(k) k:paint(true); key(name, true) end,
    up = function(k) k:paint(false); key(name, false) end,
  }
end

-- Залипание: касание нажимает клавишу, следующее отпускает (например, бег без пальца).
function mech.toggle(name)
  local on = false
  return {
    down = function() end,
    up = function(k, x, y, ok)
      if not ok then return end
      on = not on
      key(name, on)
      k:paint(on)
    end,
  }
end

-- Сочетание клавиш одним касанием: mech.chord("ctrl", "c").
function mech.chord(...)
  local names = {...}
  return {
    down = function(k) k:paint(true) end,
    up = function(k, x, y, ok)
      k:paint(false)
      if ok then chord(table.unpack(names)) end
    end,
  }
end

-- Кнопка мыши держится, пока палец на кнопке: mech.mouse("left").
function mech.mouse(button)
  return {
    down = function(k) k:paint(true); mouse(button, true) end,
    up = function(k) k:paint(false); mouse(button, false) end,
  }
end

-- Макрос: шаги по очереди. Строка — нажать клавишу, число — пауза в мс, таблица — сочетание.
-- mech.macro{"e", 150, "q", {"ctrl", "c"}}
function mech.macro(steps)
  return {
    down = function(k) k:paint(true) end,
    up = function(k, x, y, ok)
      k:paint(false)
      if not ok then return end
      local i = 0
      local function step()
        i = i + 1
        local s = steps[i]
        if s == nil then return end
        if type(s) == "number" then after(s, step); return end
        if type(s) == "table" then chord(table.unpack(s)) else press(s) end
        step()
      end
      step()
    end,
  }
end

-- ---- палец как стик: W A S D вокруг точки касания, на поводке 60 dp

function mech.steerer()
  local s = {cx = 0, cy = 0, shown = false, held = {}}
  local names = {"w", "a", "s", "d"}

  local function set(i, on)
    if (s.held[i] or false) == on then return end
    s.held[i] = on
    key(names[i], on)
  end

  function s.start(x, y)
    s.cx, s.cy = x, y
  end

  -- палец отошёл от точки касания на столько пикселей
  function s.dist(x, y)
    local dx, dy = x - s.cx, y - s.cy
    return sqrt(dx * dx + dy * dy)
  end

  function s.update(x, y)
    local dx, dy = x - s.cx, y - s.cy
    local len, r = sqrt(dx * dx + dy * dy), dp(60)
    if len > r then  -- на поводке: центр идёт за пальцем на радиус позади
      s.cx = s.cx + dx / len * (len - r)
      s.cy = s.cy + dy / len * (len - r)
      dx, dy, len = x - s.cx, y - s.cy, r
    end
    stick(s.cx, s.cy, s.cx + dx, s.cy + dy)
    s.shown = true
    local live = len > dp(14)
    local a = atan(dy, dx)
    local c, si = cos(a), sin(a)
    set(1, live and si < -0.38)  -- вверх = W
    set(3, live and si > 0.38)   -- вниз = S
    set(2, live and c < -0.38)   -- влево = A
    set(4, live and c > 0.38)    -- вправо = D
  end

  function s.stop()
    for i = 1, 4 do set(i, false) end
    if s.shown then stick() end
    s.shown = false
  end

  return s
end

-- ---- наши кнопки

-- Две клавиши в одной: касание — tap, удержание (или свайп вправо на ширину кнопки) — hold, пока палец не поднят.
-- mech.tap_hold{tap = "q", hold = "enter", mark = "Enter"}
function mech.tap_hold(o)
  local held, timer, x0 = false, nil, 0
  local function hold()
    held = true
    key(o.hold, true)
  end
  return {
    setup = function(k)
      k:corner(o.mark or o.hold)
      k:marks("right")
    end,
    down = function(k, x, y)
      k:stop()
      k:paint(true)
      held, x0 = false, x
      timer = after(HOLD_MS, hold)
    end,
    move = function(k, x, y)
      -- свайп вправо: кнопка едет по рельсу; за её шириной включается hold и кнопка пружинит назад
      if held then return end
      local dx = x - x0
      if dx > dp(10) then cancel(timer) end
      local tx = max(0, min(dx, k.w * 1.1))
      k:move(tx, 0)
      if tx >= k.w then
        hold()
        k:back(260)
      end
    end,
    up = function(k, x, y, ok)
      cancel(timer)
      k:paint(false)
      local tx = k:offset()
      local slid = tx > dp(8)  -- свайп, не дотянутый до конца: ничего
      if tx ~= 0 then k:back(220) end
      if slid and not held then return end
      if held then
        key(o.hold, false)
      elseif ok then
        press(o.tap)
      end
      held = false
    end,
  }
end

-- ПКМ. «Тач»: касание взводит правый клик для следующего касания игры. «Курсор»: правая кнопка держится у
-- курсора (через 120 мс; быстрое касание — клик). Палец повели — ведёт как стик (в «Курсоре» с зажатой ПКМ:
-- добыча на бегу).
function mech.rmb()
  local pressed, steer, timer, K = false, false, nil, nil
  local s = mech.steerer()
  local function press_right()
    pressed = true
    K:paint(true)
    mouse("right", true)
  end
  return {
    setup = function(k)
      k:marks("cross")
      k:as_rmb()
    end,
    down = function(k, x, y)
      K = k
      s.start(x, y)
      pressed, steer = false, false
      if mode() == "cursor" then timer = after(120, press_right) end
    end,
    move = function(k, x, y)
      if not steer and s.dist(x, y) > dp(14) then
        steer = true
        if mode() == "cursor" and not pressed then  -- повели раньше 120 мс: правая кнопка сейчас
          cancel(timer)
          press_right()
        end
        if mode() ~= "cursor" then k:paint(true) end
      end
      if steer then s.update(x, y) end
    end,
    up = function(k, x, y, ok)
      cancel(timer)
      s.stop()
      if mode() == "cursor" then
        if not pressed and not steer and ok then press_right() end  -- быстрое касание: клик
        k:paint(false)
        mouse("right", false)
      elseif steer then
        k:paint(right_click_armed())
      elseif ok then
        k:paint(arm_right_click())  -- «Тач»: взвести (или снять) для следующего касания
      end
      pressed, steer = false, false
    end,
  }
end

-- R и колесо: касание — tap (поворот); удержание или ведение вверх/вниз — колесо рядом с кнопкой
-- (щелчок на каждые 24 dp; вверх — приблизить).
function mech.r_wheel(o)
  local tap = o and o.tap or "r"
  local on, last, y0, acc, timer, K = false, 0, 0, 0, nil, nil
  local function start()
    if on then return end
    on = true
    K:wheel_show(true)
  end
  return {
    setup = function(k) k:marks("plusminus") end,
    down = function(k, x, y)
      K = k
      k:paint(true)
      on, last, y0, acc = false, y, y, 0
      timer = after(HOLD_MS, start)
    end,
    move = function(k, x, y)
      if not on and abs(y - y0) > dp(12) then  -- повели до конца удержания: колесо сразу
        cancel(timer)
        start()
      end
      if not on then return end
      local dy = y - last
      last = y
      acc = acc + dy
      k:wheel_scroll(dy)
      local step = dp(24)
      while acc <= -step do wheel(1); acc = acc + step end  -- палец вверх = колесо вверх
      while acc >= step do wheel(-1); acc = acc - step end
    end,
    up = function(k, x, y, ok)
      cancel(timer)
      k:paint(false)
      if on then
        k:wheel_show(false)
      elseif ok then
        press(tap)
      end
      on = false
    end,
  }
end

-- Alt / Пробел / стик: касание — tap (Alt); удержание — hold (Пробел, стрельба), пока палец не поднят;
-- нажали и повели — hold держится, а палец ведёт как стик (стрельба на бегу одним пальцем).
function mech.alt_space(o)
  o = o or {}
  local tap, hold = o.tap or "alt", o.hold or "space"
  local held, steer, timer = false, false, nil
  local s = mech.steerer()
  local function hold_now()
    held = true
    key(hold, true)
  end
  return {
    setup = function(k)
      k:corner(o.mark or "Пробел")
      k:marks("cross")
    end,
    down = function(k, x, y)
      k:paint(true)
      held, steer = false, false
      s.start(x, y)
      timer = after(HOLD_MS, hold_now)
    end,
    move = function(k, x, y)
      if not steer and s.dist(x, y) > dp(14) then  -- повели: hold сразу, дальше палец — стик
        cancel(timer)
        if not held then hold_now() end
        steer = true
      end
      if steer then s.update(x, y) end
    end,
    up = function(k, x, y, ok)
      cancel(timer)
      k:paint(false)
      s.stop()
      if held then
        key(hold, false)
      elseif ok then
        press(tap)
      end
      held, steer = false, false
    end,
  }
end

-- Модификатор (Shift, Ctrl): держится, пока палец на кнопке. Перетащить на другую кнопку — сочетание:
--   own        клавиша самой кнопки ("shift")
--   keep_own   держать own во время сочетания (Ctrl на Shift = Ctrl + Shift) или отпустить (Shift на Ctrl = Z)
--   onto       {{key = "ctrl", hold = "z", card = "Z"}, ...}: ID кнопки, клавиша сочетания, надпись карточки
--   down_rmb   вниз на высоту кнопки — own + правая кнопка мыши там, где мышь игры (надпись карточки)
--   right      свайп вправо: "ring" — кольцо кнопок, "quickbar" — панель предметов
-- Кнопка едет по рельсу к цели; сочетание включается на 80 % пути. Отпустили — всё отпускается, кнопка на место.
function mech.modifier(o)
  local start_x, start_y, axis = 0, 0, 0       -- axis: 0 ещё нет, 1 к цели, 2 вправо
  local over, ring, slid_right, qb, rmb = nil, false, false, false, false

  -- рельсы к целям: единичное направление и длина (от центра до центра)
  local function rails(k)
    local x, y, w, h = k:rect()
    local cx, cy = x + w / 2, y + h / 2
    local list = {}
    for _, t in ipairs(o.onto or {}) do
      local b = button(t.key)
      if b then
        local bx, by, bw, bh = b:rect()
        local dx, dy = bx + bw / 2 - cx, by + bh / 2 - cy
        local len = sqrt(dx * dx + dy * dy)
        if len > 0 then list[#list + 1] = {ux = dx / len, uy = dy / len, len = len, target = t, b = b} end
      end
    end
    if o.down_rmb then list[#list + 1] = {ux = 0, uy = 1, len = h, rmb = true} end
    return list
  end

  local function leave(k)
    if over then
      key(over.target.hold, false)
      over.b:paint(false)
      if not o.keep_own then key(o.own, true) end  -- снова просто own
      over = nil
    end
  end

  return {
    setup = function(k)
      local m = {}
      if o.onto and #o.onto > 0 or o.down_rmb then m[#m + 1] = "up"; m[#m + 1] = "down" end
      if o.right then m[#m + 1] = "right" end
      k:marks(table.unpack(m))
    end,
    down = function(k, x, y)
      k:stop()
      local tx, ty = k:offset()
      start_x, start_y = x - tx, y - ty
      over, ring, slid_right, qb, rmb, axis = nil, false, false, false, false, 0
      k:alpha(1)
      k:scale(1)
      k:raise(true)
      k:paint(true)
      key(o.own, true)
    end,
    move = function(k, x, y)
      if qb then return end
      if ring then ring_move(x, y); return end
      local dx, dy = x - start_x, y - start_y
      if axis == 0 and sqrt(dx * dx + dy * dy) > dp(10) then axis = (o.right and dx > abs(dy)) and 2 or 1 end

      if axis == 2 then
        local tx = max(0, min(dx, k.w * 1.1))
        k:move(tx, 0)
        if o.right == "ring" then
          -- к кольцу: own не держится; кнопка сжимается на второй половине ширины, потом кольцо
          if not slid_right then
            slid_right = true
            key(o.own, false)
          end
          local half = k.w / 2
          local t = min(tx, k.w)
          k:scale(t <= half and 1 or 1 - 0.45 * (t - half) / half)
          if dx > k.w then
            ring = true
            k:shrink()
            ring_open(x, y)
          end
        elseif o.right == "quickbar" and tx >= k.w then
          qb = true
          key(o.own, false)
          k:paint(false)
          k:back(260)
          quickbar()
        end
        return
      end
      if axis ~= 1 then return end

      -- к цели: рельс, по которому палец ушёл дальше всего
      local best, along = nil, 0
      for _, r in ipairs(rails(k)) do
        local t = dx * r.ux + dy * r.uy
        if t > along then best, along = r, t end
      end
      if not best then
        k:move(0, 0)
        leave(k)
        card()
        return
      end
      local t = min(along, best.len)
      k:move(best.ux * t, best.uy * t)
      local reached = t >= 0.8 * best.len

      if best.rmb then  -- own + ПКМ
        leave(k)
        if reached ~= rmb then
          rmb = reached
          right_at_game(reached)
          if reached then card(k, o.down_rmb) else card() end
        end
        return
      end
      if rmb then
        rmb = false
        right_at_game(false)
        card()
      end
      local now = reached and best or nil
      if (now and now.b) ~= (over and over.b) then
        leave(k)
        if now then
          if not o.keep_own then key(o.own, false) end
          now.b:paint(true)
          key(now.target.hold, true)
          card(now.b, now.target.card or now.target.hold)
          over = now
        else
          card()
        end
      end
    end,
    up = function(k, x, y, ok)
      if qb then
        qb = false
        return
      end
      if rmb then
        rmb = false
        right_at_game(false)
        card()
      end
      if ring or slid_right then
        if ring then ring_close(ok) end
        ring, slid_right = false, false
        k:paint(false)
        k:back(260)
        return
      end
      if over then
        key(over.target.hold, false)
        over.b:paint(false)
        if o.keep_own then key(o.own, false) end
        over = nil
      else
        key(o.own, false)
      end
      card()
      k:paint(false)
      k:back(260)
    end,
  }
end
