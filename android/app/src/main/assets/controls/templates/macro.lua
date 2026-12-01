-- Макрос: шаги по очереди после касания.
-- Строка — нажать клавишу, число — пауза в мс, таблица — сочетание.
local STEPS = {"e", 150, "e"}

function down(self)
  self:paint(true)
end

function up(self, x, y, ok)
  self:paint(false)
  if not ok then return end
  local i = 0
  local function step()
    i = i + 1
    local s = STEPS[i]
    if s == nil then return end                    -- шаги кончились
    if type(s) == "number" then after(s, step); return end  -- пауза, потом дальше
    if type(s) == "table" then chord(table.unpack(s)) else press(s) end
    step()
  end
  step()
end
