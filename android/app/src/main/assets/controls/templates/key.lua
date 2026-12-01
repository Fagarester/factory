-- Клавиша держится, пока палец на кнопке.
local KEY = "g"

function down(self)
  self:paint(true)
  key(KEY, true)
end

function up(self)
  self:paint(false)
  key(KEY, false)
end
