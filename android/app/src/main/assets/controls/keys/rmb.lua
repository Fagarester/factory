-- ПКМ. «Тач»: касание взводит правый клик для следующего касания игры.
-- «Курсор»: правая кнопка у курсора, пока палец на кнопке (через 120 мс; быстрое касание — клик).
-- Нажать и повести — палец ведёт как стик (в «Курсоре» с зажатой ПКМ — добыча на бегу).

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

local pressed, steering, timer = false, false, nil

local function press_right(self)
  pressed = true
  self:paint(true)
  mouse("right", true)
end

function setup(self)
  self:marks("cross")  -- значок: ведёт как стик
  self:as_rmb()        -- её вид показывает взведённый правый клик («Тач»)
end

function down(self, x, y)
  steer_start(x, y)
  pressed, steering = false, false
  if mode() == "cursor" then timer = after(120, function() press_right(self) end) end
end

function move(self, x, y)
  if not steering and steer_dist(x, y) > dp(14) then
    steering = true
    if mode() == "cursor" and not pressed then  -- повели раньше 120 мс: правая кнопка сейчас
      cancel(timer)
      press_right(self)
    end
    if mode() ~= "cursor" then self:paint(true) end
  end
  if steering then steer(x, y) end
end

function up(self, x, y, ok)
  cancel(timer)
  steer_stop()
  if mode() == "cursor" then
    if not pressed and not steering and ok then press_right(self) end  -- быстрое касание: клик
    self:paint(false)
    mouse("right", false)
  elseif steering then
    self:paint(right_click_armed())
  elseif ok then
    self:paint(arm_right_click())  -- «Тач»: взвести (или снять) для следующего касания
  end
  pressed, steering = false, false
end
