-- Ctrl: держится, пока палец на кнопке.
-- Перетащить на Shift — Ctrl + Shift (чертежи, постройка поверх); вниз — Ctrl + ПКМ;
-- свайп вправо — панель предметов.
return mech.modifier{
  own = "ctrl",
  keep_own = true,
  onto = {
    {key = "shift", hold = "shift", card = "Ctrl\nShift"},
  },
  down_rmb = "Ctrl\nПКМ",
  right = "quickbar",
}
