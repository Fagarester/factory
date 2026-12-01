-- R: касание — поворот; удержание или ведение вверх/вниз — колесо мыши рядом с кнопкой
-- (щелчок на каждые 24 dp; вверх — приблизить).
local TAP = "r"
local HOLD_MS = 300  -- удержание: столько мс без движения

local wheel_on, last_y, start_y, acc, timer = false, 0, 0, 0, nil

local function start_wheel(self)
  if wheel_on then return end
  wheel_on = true
  self:wheel_show(true)
end

function setup(self)
  self:marks("plusminus")  -- значки: + сверху, − снизу
end

function down(self, x, y)
  self:paint(true)
  wheel_on, last_y, start_y, acc = false, y, y, 0
  timer = after(HOLD_MS, function() start_wheel(self) end)
end

function move(self, x, y)
  if not wheel_on and math.abs(y - start_y) > dp(12) then  -- повели до конца удержания: колесо сразу
    cancel(timer)
    start_wheel(self)
  end
  if not wheel_on then return end
  local dy = y - last_y
  last_y = y
  acc = acc + dy
  self:wheel_scroll(dy)
  local step = dp(24)
  while acc <= -step do wheel(1); acc = acc + step end  -- палец вверх = колесо вверх
  while acc >= step do wheel(-1); acc = acc - step end
end

function up(self, x, y, ok)
  cancel(timer)
  self:paint(false)
  if wheel_on then
    self:wheel_show(false)
  elseif ok then
    press(TAP)
  end
  wheel_on = false
end
