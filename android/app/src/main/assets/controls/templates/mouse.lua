-- Кнопка мыши держится, пока палец на кнопке: "left", "right" или "middle".
-- Где: у курсора (режим «Курсор») или в месте последнего касания игры (режим «Тач»).
local BUTTON = "left"

function down(self)
  self:paint(true)
  mouse(BUTTON, true)
end

function up(self)
  self:paint(false)
  mouse(BUTTON, false)
end
