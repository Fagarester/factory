-- Сочетание клавиш одним касанием: нажать по порядку, отпустить в обратном.
local KEYS = {"ctrl", "z"}

function down(self)
  self:paint(true)
end

function up(self, x, y, ok)
  self:paint(false)
  if ok then chord(table.unpack(KEYS)) end
end
