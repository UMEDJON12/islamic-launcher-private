package com.tjlauncher.app.settings_backup

import android.content.Context
import com.tjlauncher.app.core.tr

internal fun Context.explanation(key: String): String = when (key) {
    "menus" -> tr("Choose and reorder actions for apps and folders, including screen reader actions.",
        "Настройте видимость и порядок действий для приложений и папок, в том числе для скринридера.",
        "Намоиш ва тартиби амалҳоро барои барномаҳо, ҷузвдонҳо ва экранхон танзим кунед.")
    "menuHome" -> tr("Applies to shortcuts on home pages, in the dock and inside folders.",
        "Для ярлыков на страницах рабочего стола, в док-баре и внутри папок.",
        "Барои миёнабурҳои мизи корӣ, лавҳаи поён ва дохили ҷузвдонҳо.")
    "menuDrawer" -> tr("Choose the actions available in All apps.",
        "Выберите действия для значков в списке «Все приложения».",
        "Амалҳои нишонаҳоро дар рӯйхати «Ҳамаи барномаҳо» интихоб кунед.")
    "menuFolder" -> tr("Choose actions for folders on the home screen and in the drawer.",
        "Выберите действия для папок на рабочем столе и в меню приложений.",
        "Амалҳои ҷузвдонҳоро дар мизи корӣ ва рӯйхати барномаҳо интихоб кунед.")
    "menuEdit" -> tr("Turn items on to show them. Use the arrows or screen reader actions to change their order. Unavailable actions are skipped.",
        "Включите нужные пункты. Меняйте порядок стрелками или действиями скринридера. Недоступные действия пропускаются.",
        "Бандҳои лозимиро фаъол кунед. Тартибро бо тирчаҳо ё амалҳои экранхон иваз кунед. Амалҳои дастнорас намоиш дода намешаванд.")
    "menuReset" -> tr("Show all items in their original order in this menu.",
        "Показать все пункты этого меню в исходном порядке.",
        "Ҳамаи бандҳои ин менюро бо тартиби аввала нишон диҳед.")
    "gesture_assist" -> tr("Choose what happens when Android calls TJ Launcher as the assistant from any app.",
        "Выберите действие при вызове TJ Launcher как помощника из любого приложения.",
        "Ҳангоми даъвати TJ Launcher ҳамчун ёвар аз ҳар барнома амалеро интихоб кунед.")
    "defaultAssist" -> tr("Choosing TJ Launcher replaces Google as your default assistant. Screen search depends on Google app support.",
        "Если выбрать TJ Launcher, он заменит Google как помощника по умолчанию. Поиск на экране зависит от поддержки приложения Google.",
        "Агар TJ Launcher-ро интихоб кунед, он ба ҷойи Google ёвари пешфарз мешавад. Ҷустуҷӯ дар экран аз дастгирии барномаи Google вобаста аст.")
    "home" -> tr("Choose the grid, wallpaper and page transitions.",
        "Настройте сетку, обои и перелистывание страниц.",
        "Тӯр, замина ва гузариши саҳифаҳоро танзим кунед.")
    "dockSection" -> tr("Set up the shortcuts that stay at the bottom of every page.",
        "Настройте ярлыки, которые остаются внизу на всех страницах.",
        "Миёнабурҳои поёни ҳамаи саҳифаҳоро танзим кунед.")
    "drawer" -> tr("Change the app list, search and notification badges.",
        "Настройте список приложений, поиск и индикаторы уведомлений.",
        "Рӯйхати барномаҳо, ҷустуҷӯ ва нишонаҳои огоҳиро танзим кунед.")
    "appearance" -> tr("Choose colors, icon shapes and label fonts.",
        "Выберите цвета, форму значков и шрифт подписей.",
        "Рангҳо, шакли нишонаҳо ва ҳуруфи номҳоро интихоб кунед.")
    "gestures" -> tr("Assign actions to gestures and protect selected apps.",
        "Назначьте действия жестам и защитите выбранные приложения.",
        "Барои имову ишора амал интихоб кунед ва барномаҳоро муҳофизат кунед.")
    "screenSearch" -> tr("Choose how to search for what is on the screen.",
        "Выберите, как запускать поиск по содержимому экрана.",
        "Тарзи оғози ҷустуҷӯ аз рӯйи муҳтавои экранро интихоб кунед.")
    "accessibility" -> tr("Set up spoken announcements and check notification access.",
        "Настройте озвучивание и проверьте доступ к уведомлениям.",
        "Овоздиҳиро танзим кунед ва дастрасиро ба огоҳиҳо санҷед.")
    "updates" -> tr("Check for a new version and choose when to download it.",
        "Проверьте наличие новой версии и выберите, когда её скачать.",
        "Версияи навро санҷед ва вақти зеркаширо интихоб кунед.")
    "diagnostics" -> tr("Record errors and delays to help find their cause.",
        "Запишите ошибки и задержки, чтобы найти их причину.",
        "Хатоҳо ва таъхирҳоро сабт кунед, то сабабашонро ёбед.")
    "defaultHome" -> tr("Choose which app opens when you press Home.",
        "Выберите, какой рабочий стол открывать кнопкой «Домой».",
        "Интихоб кунед, ки тугмаи хона кадом мизи кориро кушояд.")
    "permissions" -> tr("Check Android access for launcher actions.",
        "Проверьте системные разрешения для действий лаунчера.",
        "Иҷозатҳои системаро барои амалҳои лаунчер санҷед.")
    "backup" -> tr("Save a profile, restore it or reset your settings.",
        "Сохраните профиль, восстановите его или сбросьте настройки.",
        "Профилро сабт ё барқарор кунед ё танзимотро ба ҳолати аввала баргардонед.")
    "wizard" -> tr("Go through the initial setup again.",
        "Пройдите начальную настройку ещё раз.",
        "Танзими аввалияро аз нав гузаред.")
    "language" -> tr("Changes the language of menus and spoken hints.",
        "Меняет язык меню и голосовых подсказок.",
        "Забони меню ва роҳнамоиҳои овозиро иваз мекунад.")
    "screenSearchTile" -> tr("Lets the Quick Settings tile start screen search.",
        "Разрешает запускать поиск по экрану из шторки быстрых настроек.",
        "Ҷустуҷӯи экранро аз лавҳаи танзимоти зуд фаъол мекунад.")
    "screenSearchAccessButton" -> tr("Starts search on devices that let the launcher use the accessibility button.",
        "Запускает поиск на устройствах, где Android разрешает лаунчеру использовать кнопку спецвозможностей.",
        "Дар дастгоҳҳои мувофиқ ҷустуҷӯро бо тугмаи имкониятҳои махсус оғоз мекунад.")
    "screenSearchHold" -> tr("Hold the bottom edge to search. This gesture is disabled with a screen reader.",
        "Удерживайте нижний край для поиска. При работающем скринридере жест отключён.",
        "Барои ҷустуҷӯ канори поёнро нигоҳ доред. Ҳангоми кори экранхон ин ишора хомӯш аст.")
    "screenSearchBar" -> tr("Adds a screen search button to the search bar.",
        "Добавляет в строку поиска кнопку для поиска по экрану.",
        "Ба сатри ҷустуҷӯ тугмаи ҷустуҷӯ аз рӯйи экранро меафзояд.")
    "announceNavigation" -> tr("The screen reader announces when the drawer opens or the page changes.",
        "Скринридер сообщает об открытии меню и смене страницы рабочего стола.",
        "Экранхон кушодани меню ва иваз шудани саҳифаи мизи кориро эълон мекунад.")
    "announceEmptyCells" -> tr("When off, screen readers skip empty cells on the home screen and dock. Turn on to read empty spots.",
        "Когда выключено, скринридер пропускает пустые ячейки на рабочем столе и в док-баре. Включите, чтобы озвучивать пустые места.",
        "Ҳангоми хомӯш будан экранхон хонаҳои холиро дар мизи корӣ ва лавҳаи поён мегузаронад. Барои хондани ҷойҳои холӣ фаъол кунед.")
    "widgetActionsButton" -> tr("Adds a button for moving, resizing or removing a widget.",
        "Добавляет кнопку для перемещения, изменения размера и удаления виджета.",
        "Барои кӯчондан, тағйири андоза ва ҳазфи виҷет тугма меафзояд.")
    "widgetResizeMode" -> tr("Resize with handles or choose dimensions from lists. Automatic mode uses lists with a screen reader.",
        "Меняйте размер рамкой или выбирайте его из списков. В режиме «Авто» со скринридером открываются списки.",
        "Андозаро бо чорчӯба ё аз рӯйхат иваз кунед. Дар ҳолати худкор бо экранхон рӯйхат кушода мешавад.")
    "homeColumns" -> tr("Sets how many icons fit side by side on a page.",
        "Задаёт число значков в одном ряду рабочего стола.",
        "Шумораи нишонаҳоро дар як сатри мизи корӣ муайян мекунад.")
    "homeRows" -> tr("More rows leave less height for each icon and widget.",
        "Чем больше строк, тем меньше высота каждой ячейки для значков и виджетов.",
        "Бо зиёд шудани сатрҳо баландии ҳар хона барои нишона ва виҷет кам мешавад.")
    "margin" -> tr("Leaves space between the grid and the sides of the screen.",
        "Оставляет место между сеткой и боковыми краями экрана.",
        "Байни тӯр ва канорҳои экран фосила мегузорад.")
    "clockScale" -> tr("Scales the time and date together within the widget.",
        "Меняет размер времени и даты внутри виджета часов.",
        "Андозаи вақт ва санаро дар виҷети соат иваз мекунад.")
    "readerPlacement" -> tr("Drag while listening to positions or move focus to a cell and confirm.",
        "Перетаскивайте значок с подсказками или выберите ячейку фокусом и подтвердите.",
        "Нишонаро бо роҳнамоии овозӣ кашед ё бо фокус хонаеро интихоб ва тасдиқ кунед.")
    "doubleTapEmptyLock" -> tr("Double-tap an empty cell to lock the phone. Empty cell reading is configured in Accessibility.",
        "Двойное нажатие на свободную ячейку блокирует телефон. Озвучивание пустых ячеек настраивается в разделе «Доступность».",
        "Ду ламс ба хонаи холӣ телефонро қулф мекунад. Хондани хонаҳои холӣ дар бахши «Дастрасӣ» танзим мешавад.")
    "removeEmptyPages" -> tr("Moving or removing the last item deletes the empty page. The only remaining page is always kept.",
        "После переноса или удаления последнего элемента пустая страница удаляется. Единственная страница всегда сохраняется.",
        "Пас аз кӯчондан ё нест кардани унсури охирин саҳифаи холӣ нест мешавад. Саҳифаи ягона ҳамеша нигоҳ дошта мешавад.")
    "fillEmptyCells" -> tr("When a shortcut leaves this page, the icons and folders after it move up to fill the gap. Widgets stay in place.",
        "Если убрать ярлык со страницы, следующие значки и папки займут свободные ячейки. Виджеты останутся на месте.",
        "Агар миёнабурро аз саҳифа бардоред, нишонаҳо ва ҷузвдонҳои баъдӣ хонаҳои холиро пур мекунанд. Виҷетҳо дар ҷойи худ мемонанд.")
    "homeLocked" -> tr("Prevents accidental moves, additions and removals on the home screen.",
        "Защищает рабочий стол от случайного перемещения, добавления и удаления элементов.",
        "Мизи кориро аз кӯчондан, илова ва ҳазфи тасодуфии унсурҳо ҳифз мекунад.")
    "autoAddApps" -> tr("Places a shortcut on the home screen when you install an app.",
        "После установки приложения его ярлык появится на рабочем столе.",
        "Пас аз насби барнома миёнабури он дар мизи корӣ пайдо мешавад.")
    "keepPage" -> tr("Pressing Home keeps the current page open.",
        "Кнопка «Домой» оставляет открытой текущую страницу.",
        "Бо пахши тугмаи хона саҳифаи ҷорӣ кушода мемонад.")
    "rotate" -> tr("Lets the launcher turn when you rotate the phone.",
        "Рабочий стол меняет ориентацию при повороте телефона.",
        "Ҳангоми гардондани телефон самти мизи корӣ дигар мешавад.")
    "wallpaper" -> tr("Shows your system wallpaper behind the icons.",
        "Показывает системные обои за значками рабочего стола.",
        "Заминаи системаро паси нишонаҳо нишон медиҳад.")
    "wallpaperScroll" -> tr("Moves the wallpaper as you change pages if the wallpaper supports it.",
        "При перелистывании фон сдвигается, если обои это поддерживают.",
        "Агар замина дастгирӣ кунад, ҳангоми ивази саҳифа ҳаракат мекунад.")
    "wallpaperShade" -> tr("Darkens the edges to make light text easier to read.",
        "Затемняет края, чтобы светлые подписи было легче читать.",
        "Канорҳоро тира мекунад, то хондани матни равшан осон шавад.")
    "darkBars" -> tr("Makes system icons easier to see against a light background.",
        "Помогает различать системные значки на светлом фоне.",
        "Дидани нишонаҳои системаро дар заминаи равшан осон мекунад.")
    "immersion" -> tr("Choose which system bars to hide for more screen space.",
        "Выберите, какие системные панели скрыть, чтобы освободить место на экране.",
        "Барои зиёд кардани ҷой лавҳаҳои системавиро барои пинҳон кардан интихоб кунед.")
    "effect" -> tr("Changes how one page appears as another leaves.",
        "Выберите, как одна страница сменяет другую.",
        "Тарзи иваз шудани саҳифаҳоро интихоб кунед.")
    "pageSpeed" -> tr("Choose a preset speed or use the duration below.",
        "Выберите готовую скорость или укажите длительность ниже.",
        "Суръати омодаро интихоб кунед ё давомнокиро дар поён муайян намоед.")
    "animation" -> tr("Sets the custom transition time. Zero turns the animation off.",
        "Задаёт время перехода для своей скорости. Ноль отключает анимацию.",
        "Вақти гузариши фармоиширо муайян мекунад. Сифр аниматсияро хомӯш мекунад.")
    "launchAnimation" -> tr("Adds a transition when you open an app from the launcher.",
        "Добавляет плавный переход при открытии приложения из лаунчера.",
        "Ҳангоми кушодани барнома аз лаунчер гузариши ҳамвор меафзояд.")
    "fullWidgets" -> tr("Removes extra padding so widgets fill more of their cells.",
        "Убирает лишние поля, чтобы виджет занимал больше места в ячейках.",
        "Ҳошияҳоро кам мекунад, то виҷет ҷойи бештари хонаҳоро гирад.")
    "folderTitles" -> tr("Shows the folder name below its icon.",
        "Выводит название папки под её значком.",
        "Номи ҷузвдонро зери нишонааш нишон медиҳад.")
    "folderCorner" -> tr("Higher values make the folder icon rounder.",
        "Чем больше значение, тем круглее значок папки.",
        "Қимати калонтар нишонаи ҷузвдонро гирдтар мекунад.")
    "homeSearch" -> tr("Adds a bar above the grid to find apps.",
        "Добавляет строку для поиска приложений над сеткой значков.",
        "Болои тӯри нишонаҳо сатри ҷустуҷӯи барномаҳоро меафзояд.")
    "dockLabels" -> tr("Shows app names below shortcuts in the dock.",
        "Показывает названия приложений под ярлыками в док-баре.",
        "Номи барномаҳоро зери миёнабурҳои лавҳаи поён нишон медиҳад.")
    "dockRows" -> tr("Sets the number of rows on each dock page.",
        "Задаёт число рядов ярлыков на каждой странице док-бара.",
        "Шумораи сатрҳои миёнабурҳоро дар ҳар саҳифаи лавҳа муайян мекунад.")
    "dockPages" -> tr("Swipe sideways on the dock to switch sets of shortcuts.",
        "Листайте док-бар вбок, чтобы переключаться между наборами ярлыков.",
        "Лавҳаро ба паҳлу лағжонед, то гурӯҳи миёнабурҳоро иваз кунед.")
    "dockHeight" -> tr("Taller rows give dock icons more room and leave less space above.",
        "Высокие строки дают больше места значкам внизу и меньше рабочему столу.",
        "Сатрҳои баланд барои нишонаҳои поён ҷойи бештар ва барои мизи корӣ ҷойи камтар мегузоранд.")
    "dockCorner" -> tr("Rounds the corners of the dock background.",
        "Скругляет углы фона док-бара.",
        "Кунҷҳои заминаи лавҳаро гирд мекунад.")
    "dockColumns" -> tr("Sets how many shortcuts fit in one dock row.",
        "Задаёт число ярлыков в одном ряду док-бара.",
        "Шумораи миёнабурҳоро дар як сатри лавҳа муайян мекунад.")
    "dockOpacity" -> tr("At zero the dock background is transparent. At 100 it is solid.",
        "При нуле фон док-бара прозрачный, при 100 полностью закрывает обои.",
        "Дар сифр заминаи лавҳа шаффоф аст, дар 100 пурра заминаро мепӯшонад.")
    "dockColor" -> tr("Sets the background behind pinned shortcuts. Increase opacity to see the color.",
        "Меняет фон за закреплёнными ярлыками. Увеличьте непрозрачность, чтобы увидеть цвет.",
        "Ранги паси миёнабурҳоро иваз мекунад. Барои дидани ранг ношаффофиро зиёд кунед.")
    "dockShadow" -> tr("Adds a shadow to separate the dock from the wallpaper.",
        "Тень помогает отличить док-бар от обоев.",
        "Соя лавҳаро аз замина ҷудо мекунад.")
    "dockIndicator" -> tr("Shows which dock page is open when there are several.",
        "Показывает текущую страницу док-бара, если их несколько.",
        "Агар лавҳа чанд саҳифа дошта бошад, саҳифаи ҷориро нишон медиҳад.")
    "dockSearch" -> tr("Keeps app search within reach at the bottom of the screen.",
        "Добавляет поиск приложений в нижнюю часть экрана.",
        "Ҷустуҷӯи барномаҳоро ба поёни экран меафзояд.")
    "dockDrawer" -> tr("Adds a button in the dock to open all apps without a swipe.",
        "Добавляет в док-бар кнопку для открытия меню приложений без свайпа.",
        "Барои бе лағжиш кушодани рӯйхати барномаҳо ба лавҳа тугма меафзояд.")
    "drawerColumns" -> tr("Sets the number of apps in each row of the drawer.",
        "Задаёт число приложений в одном ряду меню.",
        "Шумораи барномаҳоро дар як сатри рӯйхат муайян мекунад.")
    "drawerSearchTop" -> tr("Moves the search field from the bottom to the top of the list.",
        "Переносит поле поиска снизу в начало списка.",
        "Майдони ҷустуҷӯро аз поён ба аввали рӯйхат мебарад.")
    "drawerOpacity" -> tr("Lower values reveal more of the screen behind the menu.",
        "Чем меньше значение, тем лучше виден фон за меню.",
        "Бо кам шудани қимат заминаи паси меню равшантар намоён мешавад.")
    "drawerColor" -> tr("Changes the background color of the app list.",
        "Меняет цвет фона списка приложений.",
        "Ранги заминаи рӯйхати барномаҳоро иваз мекунад.")
    "drawerBlur" -> tr("Softens details behind a translucent app list.",
        "Размывает детали за полупрозрачным списком приложений.",
        "Ҷузъиёти паси рӯйхати нимшаффофи барномаҳоро хира мекунад.")
    "drawerLegacyBackdrop" -> tr("Dim or blur the background so the icons stand out.",
        "Затемните или размойте фон, чтобы значки лучше выделялись.",
        "Заминаро тира ё хира кунед, то нишонаҳо равшантар намоён шаванд.")
    "drawerOverscroll" -> tr("Choose what happens visually when you scroll past the end.",
        "Выберите эффект при прокрутке за край списка.",
        "Ҳангоми расидан ба канори рӯйхат таъсири намоиширо интихоб кунед.")
    "hideIconPacks" -> tr("Removes icon pack shortcuts from the list. You can still apply the packs.",
        "Убирает ярлыки пакетов из меню. Сами пакеты по-прежнему можно выбрать.",
        "Миёнабурҳои бастаҳоро аз меню мебардорад. Худи бастаҳоро ҳанӯз интихоб кардан мумкин аст.")
    "drawerRemember" -> tr("Reopens the list where you stopped scrolling.",
        "При следующем открытии список останется на прежнем месте.",
        "Ҳангоми бозкушоӣ рӯйхат дар ҷойи пешина мемонад.")
    "drawerClose" -> tr("When off, Back returns to the app list. Home takes you to the home screen.",
        "Если выключено, «Назад» возвращает в список приложений. «Домой» открывает рабочий стол.",
        "Агар хомӯш бошад, «Бозгашт» рӯйхати барномаҳоро мекушояд. Тугмаи хона ба мизи корӣ мебарад.")
    "hideTabbed" -> tr("Keeps apps assigned to tabs out of the general list.",
        "Приложения из отдельных вкладок исчезнут из общего списка.",
        "Барномаҳои ҷадвалбандиҳои алоҳида аз рӯйхати умумӣ пинҳон мешаванд.")
    "frequent" -> tr("Shows apps you open often at the top of the menu.",
        "Показывает часто запускаемые приложения в начале меню.",
        "Барномаҳои зуд-зуд кушодашавандаро дар аввали меню нишон медиҳад.")
    "frequentDivider" -> tr("Draws a line between frequent apps and the rest of the list.",
        "Отделяет частые приложения от остального списка линией.",
        "Барномаҳои серистифодаро бо хат аз боқимондаи рӯйхат ҷудо мекунад.")
    "searchHidden" -> tr("Hidden apps will stay out of search results.",
        "Скрытые приложения не появятся в результатах поиска.",
        "Барномаҳои пинҳон дар натиҷаҳои ҷустуҷӯ намоён намешаванд.")
    "badges" -> tr("Marks icons with active notifications. Android notification access is required.",
        "Отмечает значки с активными уведомлениями. Нужен доступ к уведомлениям Android.",
        "Нишонаҳои дорои огоҳиро қайд мекунад. Дастрасӣ ба огоҳиҳои Android лозим аст.")
    "badgeNumber" -> tr("Shows a count on the icon instead of a dot.",
        "Вместо точки на значке появится число уведомлений.",
        "Ба ҷойи нуқта шумораи огоҳиҳо дар нишона пайдо мешавад.")
    "badgePosition" -> tr("Choose the corner of the icon for the dot or count.",
        "Выберите угол значка для точки или счётчика.",
        "Кунҷи нишонаро барои нуқта ё ҳисобкунак интихоб кунед.")
    "badgeSize" -> tr("Changes how much space the badge takes on an icon.",
        "Меняет размер отметки поверх значка.",
        "Андозаи аломати болои нишонаро иваз мекунад.")
    "badgeColor" -> tr("Choose a badge color that stands out against your icons.",
        "Выберите цвет индикатора, заметный на фоне значков.",
        "Барои аломат ранге интихоб кунед, ки дар рӯйи нишона намоён бошад.")
    "wallpaperColor" -> tr("Uses a color from your wallpaper when no custom accent is set.",
        "Берёт цвет из обоев, если свой цвет акцента не задан.",
        "Агар ранги махсус интихоб нашуда бошад, рангро аз замина мегирад.")
    "accent" -> tr("Sets the highlight color for selected items and controls.",
        "Задаёт цвет выделения выбранных пунктов и элементов управления.",
        "Ранги ҷудокунии бандҳои интихобшуда ва унсурҳои идораро муайян мекунад.")
    "iconSize" -> tr("Changes app icon size within each cell.",
        "Меняет размер значка приложения внутри ячейки.",
        "Андозаи нишонаи барномаро дар хона иваз мекунад.")
    "labelSize" -> tr("Changes the text size below icons.",
        "Меняет размер текста под значками.",
        "Андозаи матни зери нишонаҳоро иваз мекунад.")
    "labelLines" -> tr("Allow a second line to show more of a long name.",
        "Разрешите вторую строку, чтобы видеть больше текста длинного названия.",
        "Барои намоиши қисми бештари номи дароз сатри дуюмро иҷозат диҳед.")
    "labelColor" -> tr("Choose a text color that is easy to read over your wallpaper.",
        "Выберите цвет текста, который хорошо виден на обоях.",
        "Барои матн ранге интихоб кунед, ки дар замина хуб намоён бошад.")
    "labelShadow" -> tr("Adds contrast to app names on patterned wallpaper.",
        "Делает названия приложений заметнее на пёстрых обоях.",
        "Номи барномаҳоро дар заминаи рангоранг равшантар нишон медиҳад.")
    "iconBack" -> tr("Sets the fill color behind icons that need a background.",
        "Задаёт цвет подложки для значков без собственного фона.",
        "Ранги паси нишонаҳои бе заминаро муайян мекунад.")
    "styleLegacyIcons" -> tr("Applies the chosen shape and background to older icons.",
        "Применяет выбранную форму и подложку к значкам старого образца.",
        "Шакл ва заминаи интихобшударо ба нишонаҳои кӯҳна татбиқ мекунад.")
    "dynamicIcons" -> tr("Supported icons show the current time or day.",
        "Совместимые значки показывают текущее время или день месяца.",
        "Нишонаҳои мувофиқ вақт ё рӯзи ҷориро нишон медиҳанд.")
    "iconShape" -> tr("Changes the outline of supported app icons.",
        "Меняет контур значков, которые поддерживают смену формы.",
        "Ҳудуди нишонаҳои мувофиқро тағйир медиҳад.")
    "iconPack" -> tr("Use artwork from an installed icon pack.",
        "Заменяет значки изображениями из установленного пакета.",
        "Нишонаҳоро бо тасвирҳои бастаи насбшуда иваз мекунад.")
    "customFont" -> tr("Uses your imported TTF file for icon labels.",
        "Применяет загруженный шрифт TTF к подписям значков.",
        "Ҳуруфи воридшудаи TTF-ро ба номи нишонаҳо татбиқ мекунад.")
    "fontStyle" -> tr("Makes icon labels bold, italic or both.",
        "Выделяет подписи значков жирным, курсивом или обоими способами.",
        "Номи нишонаҳоро ғафс, моил ё ҳар ду мекунад.")
    "gestureVibration" -> tr("Gives a short vibration when a gesture triggers an action.",
        "Короткая вибрация подтверждает выполнение жеста.",
        "Ларзиши кӯтоҳ иҷрои ишораро тасдиқ мекунад.")
    "lockTimeout" -> tr("Sets how long an unlocked app can reopen without authentication. Zero asks every time.",
        "Задаёт время повторного входа без проверки. При нуле подтверждение нужно каждый раз.",
        "Муҳлати воридшавии дубора бе санҷишро муайян мекунад. Дар сифр ҳар дафъа тасдиқ лозим аст.")
    "protectedApps" -> tr("Choose which apps require authentication when opened here.",
        "Выберите приложения, для запуска которых из лаунчера нужно подтверждение личности.",
        "Барномаҳоро интихоб кунед, ки барои кушодан аз лаунчер тасдиқи шахсият мехоҳанд.")
    "dock" -> tr("Keeps pinned shortcuts visible as you switch pages.",
        "Закреплённые ярлыки остаются внизу при перелистывании страниц.",
        "Ҳангоми иваз кардани саҳифа миёнабурҳои собит дар поён мемонанд.")
    "theme" -> tr("Choose a light or dark interface, or follow Android.",
        "Выберите светлое или тёмное оформление либо следуйте настройкам Android.",
        "Намуди равшан, тира ё мувофиқ ба танзимоти Android-ро интихоб кунед.")
    "gesture_back" -> tr("Choose an action or app for Back on the default home page. On other pages, Back returns you to that page first.",
        "Выберите действие или приложение для кнопки «Назад» на главной странице. С другой страницы кнопка сначала вернёт вас на главную.",
        "Барои тугмаи «Бозгашт» дар саҳифаи асосӣ амал ё барнома интихоб кунед. Дар саҳифаҳои дигар ин тугма аввал шуморо ба саҳифаи асосӣ бармегардонад.")
    "gesture_up1" -> tr("TalkBack and Jieshuo use this gesture. Assign the action to Swipe up with two fingers instead.",
        "TalkBack и Jieshuo перехватывают этот жест. Назначьте действие на «Свайп вверх двумя пальцами».",
        "TalkBack ва Jieshuo ин ишораро истифода мебаранд. Амалро ба «Лағжиш бо ду ангушт ба боло» таъин кунед.")
    "gesture_down1" -> tr("TalkBack and Jieshuo use this gesture. Assign the action to Swipe down with two fingers instead.",
        "TalkBack и Jieshuo перехватывают этот жест. Назначьте действие на «Свайп вниз двумя пальцами».",
        "TalkBack ва Jieshuo ин ишораро истифода мебаранд. Амалро ба «Лағжиш бо ду ангушт ба поён» таъин кунед.")
    "gesture_double" -> tr("TalkBack and Jieshuo use double tap. Assign the action to Home, Back or Assistant instead.",
        "TalkBack и Jieshuo перехватывают двойное нажатие. Назначьте действие на «Домой», «Назад» или «Помощник».",
        "TalkBack ва Jieshuo ду бор ламсро истифода мебаранд. Амалро ба «Хона», «Бозгашт» ё «Ёвар» таъин кунед.")
    "gesture_up2", "gesture_down2" -> tr("This gesture also works with TalkBack or Jieshuo. Choose an action or app.",
        "Жест работает и с TalkBack или Jieshuo. Выберите действие или приложение.",
        "Ин ишора бо TalkBack ё Jieshuo низ кор мекунад. Амал ё барномаро интихоб кунед.")
    "gesture_tap2", "gesture_home" ->
        tr("Choose an action or app to open with this gesture on the home screen.",
            "Выберите действие или приложение для этого жеста на рабочем столе.",
            "Барои ин ишора дар мизи корӣ амал ё барнома интихоб кунед.")
    else -> error("Missing setting explanation for $key")
}
