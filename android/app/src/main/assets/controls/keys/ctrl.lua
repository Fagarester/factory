-- Ctrl: держится, пока палец на кнопке.
-- Перетащить на Shift — Ctrl + Shift (чертежи, постройка поверх); вниз — Ctrl + ПКМ;
-- свайп вправо — панель предметов.

-- ---- настройки
local OWN = "ctrl"           -- своя клавиша
local KEEP_OWN = true        -- на цели своя клавиша держится (Ctrl на Shift = Ctrl + Shift)
local ONTO = {               -- цели: ID кнопки, клавиша сочетания, надпись карточки
  {key = "shift", hold = "shift", card = "Ctrl\nShift"},
}
local DOWN_RMB = "Ctrl\nПКМ" -- вниз на высоту кнопки — Ctrl + ПКМ (надпись карточки)
local RIGHT = "quickbar"     -- свайп вправо: "ring" — кольцо, "quickbar" — панель предметов, nil — ничего

-- ---- механика: кнопка едет по рельсу к цели; сочетание включается на 80 % пути.
-- Отпустили — всё отпускается, кнопка пружиной на место.

local start_x, start_y, axis = 0, 0, 0  -- axis: 0 ещё нет, 1 к цели, 2 вправо
local over, ring, slid_right, qb, rmb = nil, false, false, false, false

-- рельсы к целям: единичное направление и длина (от центра до центра)
local function rails(self)
  local x, y, w, h = self:rect()
  local cx, cy = x + w / 2, y + h / 2
  local list = {}
  for _, t in ipairs(ONTO) do
    local b = button(t.key)
    if b then
      local bx, by, bw, bh = b:rect()
      local dx, dy = bx + bw / 2 - cx, by + bh / 2 - cy
      local len = math.sqrt(dx * dx + dy * dy)
      if len > 0 then list[#list + 1] = {ux = dx / len, uy = dy / len, len = len, target = t, b = b} end
    end
  end
  if DOWN_RMB then list[#list + 1] = {ux = 0, uy = 1, len = h, rmb = true} end
  return list
end

-- сошли с цели: её клавиша отпускается, своя снова держится
local function leave()
  if over then
    key(over.target.hold, false)
    over.b:paint(false)
    if not KEEP_OWN then key(OWN, true) end
    over = nil
  end
end

function setup(self)
  local m = {}
  if #ONTO > 0 or DOWN_RMB then m[#m + 1] = "up"; m[#m + 1] = "down" end
  if RIGHT then m[#m + 1] = "right" end
  self:marks(table.unpack(m))  -- значки: куда можно тащить
end

function down(self, x, y)
  self:stop()
  local tx, ty = self:offset()
  start_x, start_y = x - tx, y - ty
  over, ring, slid_right, qb, rmb, axis = nil, false, false, false, false, 0
  self:alpha(1)
  self:scale(1)
  self:raise(true)  -- поверх других кнопок, пока её тащат
  self:paint(true)
  key(OWN, true)
end

function move(self, x, y)
  if qb then return end
  if ring then ring_move(x, y); return end
  local dx, dy = x - start_x, y - start_y
  -- первое заметное движение выбирает рельс: вправо или к цели
  if axis == 0 and math.sqrt(dx * dx + dy * dy) > dp(10) then axis = (RIGHT and dx > math.abs(dy)) and 2 or 1 end

  if axis == 2 then
    local tx = math.max(0, math.min(dx, self.w * 1.1))
    self:move(tx, 0)
    if RIGHT == "ring" then
      -- к кольцу: своя клавиша не держится; кнопка сжимается на второй половине ширины, потом кольцо
      if not slid_right then
        slid_right = true
        key(OWN, false)
      end
      local half = self.w / 2
      local t = math.min(tx, self.w)
      self:scale(t <= half and 1 or 1 - 0.45 * (t - half) / half)
      if dx > self.w then
        ring = true
        self:shrink()
        ring_open(x, y)
      end
    elseif RIGHT == "quickbar" and tx >= self.w then
      qb = true
      key(OWN, false)
      self:paint(false)
      self:back(260)
      quickbar()
    end
    return
  end
  if axis ~= 1 then return end

  -- к цели: рельс, по которому палец ушёл дальше всего
  local best, along = nil, 0
  for _, r in ipairs(rails(self)) do
    local t = dx * r.ux + dy * r.uy
    if t > along then best, along = r, t end
  end
  if not best then
    self:move(0, 0)
    leave()
    card()
    return
  end
  local t = math.min(along, best.len)
  self:move(best.ux * t, best.uy * t)
  local reached = t >= 0.8 * best.len

  if best.rmb then  -- своя клавиша + правая кнопка мыши там, где мышь игры
    leave()
    if reached ~= rmb then
      rmb = reached
      right_at_game(reached)
      if reached then card(self, DOWN_RMB) else card() end
    end
    return
  end
  if rmb then
    rmb = false
    right_at_game(false)
    card()
  end
  local now = reached and best or nil
  if (now and now.b) ~= (over and over.b) then
    leave()
    if now then
      if not KEEP_OWN then key(OWN, false) end
      now.b:paint(true)
      key(now.target.hold, true)
      card(now.b, now.target.card or now.target.hold)  -- карточка над целью: что держится
      over = now
    else
      card()
    end
  end
end

function up(self, x, y, ok)
  if qb then  -- панель открыта, своя клавиша уже отпущена
    qb = false
    return
  end
  if rmb then
    rmb = false
    right_at_game(false)
    card()
  end
  if ring or slid_right then
    if ring then ring_close(ok) end
    ring, slid_right = false, false
    self:paint(false)
    self:back(260)
    return
  end
  if over then
    key(over.target.hold, false)
    over.b:paint(false)
    if KEEP_OWN then key(OWN, false) end
    over = nil
  else
    key(OWN, false)
  end
  card()
  self:paint(false)
  self:back(260)
end
