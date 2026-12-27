package com.tjlauncher.app.core

import android.content.Context

internal val readerActions = setOf("previousLetter", "nextLetter", "allActions", "openFolder", "allFolderActions")

private val commonActions = listOf(
    "select", "shortcuts", "previews", "edit", "hide", "lock", "info", "play",
    "copyPlay", "sharePlay", "shareApk", "saveApk", "uninstall"
)

internal enum class MenuKind(val preference: String, val defaults: List<String>) {
    HOME("menuHome", listOf("move", "previous", "next", "page", "dock", "putFolder", "toHome",
        "dockPage", "remove", "within", "removeMember", "extract") + commonActions + "allActions"),
    DRAWER("menuDrawer", listOf("place", "addFolder", "addDock") + commonActions +
        listOf("previousLetter", "nextLetter", "allActions")),
    FOLDER("menuFolder", listOf("openFolder", "members", "select", "rename", "sort", "moveFolder",
        "dock", "toHome", "dockPage", "cover", "removeFolder", "allFolderActions"));

    fun read() = decode(Store.text(preference))

    // Older profiles gain new actions at the end. Ignore unknown or repeated keys.
    fun decode(value: String): MenuOrder {
        val entries = linkedMapOf<String, Boolean>()
        for (token in value.split(',')) {
            val key = token.removePrefix("-")
            if (key in defaults && key !in entries) entries[key] = !token.startsWith("-")
        }
        defaults.forEach { entries.putIfAbsent(it, true) }
        val hidden = entries.filterValues { !it }.keys
        return MenuOrder(entries.keys.toList(), if (entries.keys.all { it in hidden || it in readerActions }) emptySet() else hidden)
    }
}

internal data class MenuOrder(val keys: List<String>, val hidden: Set<String>) {
    fun encode() = keys.joinToString(",") { if (it in hidden) "-$it" else it }
    fun visible(key: String, show: Boolean): MenuOrder? {
        val next = if (show) hidden - key else hidden + key
        return if (keys.all { it in next || it in readerActions }) null else copy(hidden = next)
    }
    fun move(key: String, delta: Int): MenuOrder {
        val from = keys.indexOf(key)
        if (from < 0 || from + delta !in keys.indices) return this
        return copy(keys = keys.toMutableList().apply { add(from + delta, removeAt(from)) })
    }
    fun <T> arrange(items: List<T>, key: (T) -> String): List<T> {
        val groups = items.groupBy(key)
        return keys.filterNot(hidden::contains).flatMap { groups[it].orEmpty() }
    }
}

internal fun Context.menuLabel(key: String) = when (key) {
    "openFolder" -> tr("Open folder", "Открыть папку", "Кушодани ҷузвдон")
    "allFolderActions" -> tr("Folder actions", "Действия с папкой", "Амалҳои ҷузвдон")
    "previousLetter" -> tr("Previous letter", "Предыдущая буква", "Ҳарфи пешина")
    "nextLetter" -> tr("Next letter", "Следующая буква", "Ҳарфи навбатӣ")
    "allActions" -> tr("All app actions", "Все действия приложения", "Ҳамаи амалҳои барнома")
    "members" -> tr("Choose apps", "Выбрать приложения", "Интихоби барномаҳо")
    "rename" -> tr("Rename", "Переименовать", "Иваз кардани ном")
    "sort" -> tr("Sort A to Z", "Сортировать по алфавиту", "Мураттаб аз рӯи алифбо")
    "moveFolder" -> tr("Move folder", "Переместить папку", "Кӯчондани ҷузвдон")
    "cover" -> tr("Toggle cover mode", "Переключить режим обложки", "Иваз кардани ҳолати ҷилд")
    "removeFolder" -> tr("Remove folder", "Удалить папку", "Ҳазфи ҷузвдон")
    "within" -> tr("Move within folder", "Переместить внутри папки", "Кӯчондан дар дохили ҷузвдон")
    "removeMember" -> tr("Remove from folder", "Убрать из папки", "Аз ҷузвдон бардоштан")
    "extract" -> tr("Move to home screen", "Вынести на рабочий стол", "Ба мизи корӣ баровардан")
    "place" -> tr("Place on home screen", "Разместить на рабочем столе", "Ҷойгир кардан дар мизи корӣ")
    "addFolder" -> tr("Add to folder","Добавить в папку","Илова ба ҷузвдон")
    "addDock" -> tr("Add to dock", "Добавить в док-бар", "Илова ба лавҳаи поён")
    "previous" -> tr("Move to previous position", "Переместить на предыдущую позицию", "Кӯчондан ба ҷойи пеш")
    "next" -> tr("Move to next position", "Переместить на следующую позицию", "Кӯчондан ба ҷойи навбатӣ")
    "move" -> tr("Move","Переместить","Кӯчондан")
    "toHome" -> tr("Move to home", "Переместить на рабочий стол", "Кӯчондан ба мизи корӣ")
    "dockPage" -> tr("Move to a dock page", "Переместить на страницу док-бара", "Кӯчондан ба саҳифаи лавҳа")
    "page" -> tr("Move to a page", "Переместить на страницу", "Кӯчондан ба саҳифа")
    "dock" -> tr("Move to the dock", "Переместить в док-бар", "Кӯчондан ба лавҳаи поён")
    "putFolder" -> tr("Put in a folder", "Поместить в папку", "Гузоштан ба ҷузвдон")
    "remove" -> tr("Remove shortcut", "Убрать ярлык", "Ҳазфи миёнабур")
    "info" -> tr("App info", "О приложении", "Дар бораи барнома")
    "play" -> tr("Open in Google Play", "Открыть в Google Play", "Кушодан дар Google Play")
    "sharePlay" -> tr("Share Google Play link", "Отправить ссылку из Google Play", "Фиристодани пайванди Google Play")
    "shareApk" -> tr("Share app (APK)", "Поделиться приложением (отправка APK)", "Мубодилаи барнома (APK)")
    "saveApk" -> tr("Save APK to Downloads", "Получить APK-файл (сохранить в Загрузки)", "Сабти файли APK ба Боргириҳо")
    "uninstall" -> tr("Uninstall", "Удалить приложение", "Ҳазфи барнома")
    "edit" -> tr("Edit icon and name","Изменить значок и имя","Таҳрири нишона ва ном")
    "previews" -> tr("Notification previews", "Предпросмотр уведомлений", "Пешнамоиши огоҳиҳо")
    "select" -> tr("Select multiple", "Выбрать несколько", "Интихоби якчанд барнома")
    "shortcuts" -> tr("App shortcuts", "Системные ярлыки приложения", "Миёнабурҳои системавии барнома")
    "hide" -> tr("Hide or show app", "Скрыть или показать приложение", "Пинҳон ё намоён кардани барнома")
    "lock" -> tr("Lock or unlock app", "Заблокировать или разблокировать приложение", "Қулф ё боз кардани барнома")
    "copyPlay" -> tr("Copy Google Play link", "Копировать ссылку из Google Play", "Нусхабардории пайванди Google Play")
    else -> error("Unknown menu key $key")
}
