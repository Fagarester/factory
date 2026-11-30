-- Shift: держится, пока палец на кнопке.
-- Перетащить на Ctrl — Z (выбросить), на Alt — F (подобрать); свайп вправо — кольцо кнопок.
return mech.modifier{
  own = "shift",
  keep_own = false,
  onto = {
    {key = "ctrl", hold = "z", card = "Z"},
    {key = "alt", hold = "f", card = "F"},
  },
  right = "ring",
}
