-- Alt: касание — Alt; удержание — Пробел (стрельба), пока палец на кнопке;
-- нажать и повести — Пробел держится, а палец ведёт как стик (стрельба на бегу одним пальцем).
local TAP, HOLD = "alt", "space"
local HOLD_MS = 300  -- удержание: столько мс без движения

-- ---- палец как стик: W A S D вокруг точки касания, на поводке 60 dp

local stick_x, stick_y, stick_shown = 0, 0, false
local WASD, held_dir = {"w", "a", "s", "d"}, {}

local function dir_key(i, on)
  if (held_dir[i] or false) == on then return end
  held_dir[i] = on
  key(WASD[i], on)
end

local function steer_start(x, y)
  stick_x, stick_y = x, y
end

-- палец отошёл от точки касания на столько пикселей
local function steer_dist(x, y)
  local dx, dy = x - stick_x, y - stick_y
  return math.sqrt(dx * dx + dy * dy)
end

local function steer(x, y)
  local dx, dy = x - stick_x, y - stick_y
  local len, r = math.sqrt(dx * dx + dy * dy), dp(60)
  if len > r then  -- на поводке: центр идёт за пальцем на радиус позади
    stick_x = stick_x + dx / len * (len - r)
    stick_y = stick_y + dy / len * (len - r)
    dx, dy, len = x - stick_x, y - stick_y, r
  end
  stick(stick_x, stick_y, stick_x + dx, stick_y + dy)
  stick_shown = true
  local live = len > dp(14)
  local a = math.atan(dy, dx)
  local c, s = math.cos(a), math.sin(a)
  dir_key(1, live and s < -0.38)  -- вверх = W
  dir_key(3, live and s > 0.38)   -- вниз = S
  dir_key(2, live and c < -0.38)  -- влево = A
  dir_key(4, live and c > 0.38)   -- вправо = D
end

local function steer_stop()
  for i = 1, 4 do dir_key(i, false) end
  if stick_shown then stick() end
  stick_shown = false
end

-- ---- кнопка

local held, steering, timer = false, false, nil

local function hold()
  held = true
  key(HOLD, true)
end

function setup(self)
  self:corner("Пробел")  -- маленькая надпись в углу
  self:marks("cross")    -- значок: ведёт как стик
end

function down(self, x, y)
  self:paint(true)
  held, steering = false, false
  steer_start(x, y)
  timer = after(HOLD_MS, hold)
end

function move(self, x, y)
  if not steering and steer_dist(x, y) > dp(14) then  -- повели: Пробел сразу, дальше палец — стик
    cancel(timer)
    if not held then hold() end
    steering = true
  end
  if steering then steer(x, y) end
end

function up(self, x, y, ok)
  cancel(timer)
  self:paint(false)
  steer_stop()
  if held then
    key(HOLD, false)
  elseif ok then
    press(TAP)
  end
  held, steering = false, false
end
