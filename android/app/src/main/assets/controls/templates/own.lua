-- Свой код: функции вызываются при касании.
-- self — эта кнопка, x и y — палец в пикселях экрана, ok — палец поднят (не отмена).
-- Все функции и примеры — кнопка «Справка».

local x0

function down(self, x, y)
  self:paint(true)
  x0 = x
end

function move(self, x, y)
  -- кнопка едет за пальцем вправо
  self:move(math.max(0, x - x0), 0)
end

function up(self, x, y, ok)
  self:paint(false)
  self:back()
  if not ok then return end
  if x - x0 > dp(40) then press("f") else press("g") end  -- свайп — F, касание — G
end
