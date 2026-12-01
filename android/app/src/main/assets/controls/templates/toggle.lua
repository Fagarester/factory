-- Залипание: касание нажимает клавишу, следующее отпускает (например, бег без пальца).
local KEY = "w"
local on = false

function up(self, x, y, ok)
  if not ok then return end
  on = not on
  key(KEY, on)
  self:paint(on)  -- кнопка выглядит нажатой, пока клавиша держится
end
