package com.tjlauncher.app.settings_backup

internal data class NamedColor(val hex: String, val en: String, val ru: String, val tg: String)

internal val colorPalette = listOf(
    NamedColor("", "Default", "По умолчанию", "Пешфарз"),
    NamedColor("#F44336", "Red", "Красный", "Сурх"),
    NamedColor("#A42635", "Burgundy", "Бордовый", "Сурхи тира"),
    NamedColor("#FF9800", "Orange", "Оранжевый", "Норанҷӣ"),
    NamedColor("#FFEB3B", "Yellow", "Жёлтый", "Зард"),
    NamedColor("#4CAF50", "Green", "Зелёный", "Сабз"),
    NamedColor("#00875A", "Emerald", "Изумрудный", "Зумуррадӣ"),
    NamedColor("#E2F2E8", "Light mint", "Светло-мятный", "Сабзи равшан"),
    NamedColor("#00BFA5", "Turquoise", "Бирюзовый", "Фирӯзӣ"),
    NamedColor("#64B5F6", "Sky blue", "Голубой", "Осмонӣ"),
    NamedColor("#1565C0", "Blue", "Синий", "Кабуд"),
    NamedColor("#7B1FA2", "Purple", "Фиолетовый", "Бунафш"),
    NamedColor("#F48FB1", "Pink", "Розовый", "Гулобӣ"),
    NamedColor("#FFFFFF", "White", "Белый", "Сафед"),
    NamedColor("#DDDDDD", "Light gray", "Светло-серый", "Хокистарии равшан"),
    NamedColor("#424242", "Dark gray", "Тёмно-серый", "Хокистарии тира"),
    NamedColor("#000000", "Black", "Чёрный", "Сиёҳ")
)

internal fun namedColor(hex: String) = colorPalette.firstOrNull { it.hex.equals(hex, true) }
    ?: NamedColor(hex, "Custom ($hex)", "Свой цвет ($hex)", "Ранги дигар ($hex)")
