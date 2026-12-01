-- E: касание — E (инвентарь); удержание или свайп вправо — Tab (закрывает подсказки игры), пока палец на кнопке.
local TAP, HOLD = "e", "tab"  -- клавиши: касание, удержание
local HOLD_MS = 300            -- удержание: столько мс без движения

local held, timer, x0 = false, nil, 0

local function hold()
  held = true
  key(HOLD, true)
end

function setup(self)
  self:corner("Tab")  -- маленькая надпись в углу
  self:marks("right")  -- значок: свайп вправо
end

function down(self, x, y)
  self:stop()
  self:paint(true)
  held, x0 = false, x
  timer = after(HOLD_MS, hold)
end

function move(self, x, y)
  -- свайп вправо: кнопка едет по рельсу; за её шириной включается HOLD, кнопка пружинит назад
  if held then return end
  local dx = x - x0
  if dx > dp(10) then cancel(timer) end  -- палец поехал: это не удержание
  local tx = math.max(0, math.min(dx, self.w * 1.1))
  self:move(tx, 0)
  if tx >= self.w then
    hold()
    self:back(260)
  end
end

function up(self, x, y, ok)
  cancel(timer)
  self:paint(false)
  local tx = self:offset()
  local slid = tx > dp(8)  -- свайп, не дотянутый до конца: ничего
  if tx ~= 0 then self:back(220) end
  if slid and not held then return end
  if held then
    key(HOLD, false)
  elseif ok then
    press(TAP)
  end
  held = false
end
