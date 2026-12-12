package ru.artmobile.tvtool

/** Насколько безопасно убирать приложение. */
enum class Risk(val title: String) {
    SAFE("можно убрать"),
    CAUTION("по желанию клиента"),
    DANGER("не трогать"),
}

/** [keepIfUserInstalled]: если клиент поставил приложение сам — не отмечать автоматически. */
data class JunkInfo(val description: String, val risk: Risk, val keepIfUserInstalled: Boolean = false)

/**
 * Встроенная база пакетов, которые встречаются на Android TV / Google TV, Xiaomi,
 * китайских приставках, Яндекс ТВ и Салют ТВ. Совпадение — только по точному имени
 * или префиксу, так что пакеты, которых нет на ТВ, ни на что не влияют.
 */
object JunkDb {
    private val exact: Map<String, JunkInfo> = buildMap {
        fun safe(p: String, d: String) = put(p, JunkInfo(d, Risk.SAFE))
        fun maybe(p: String, d: String) = put(p, JunkInfo(d, Risk.CAUTION))
        fun keep(p: String, d: String) = put(p, JunkInfo(d, Risk.DANGER))
        // Предустановленный платный кинотеатр: убрать, если клиент сам его не ставил
        fun promo(p: String, d: String) = put(p, JunkInfo(d, Risk.SAFE, keepIfUserInstalled = true))

        // --- Системное: удаление ломает ТВ или пульт ---
        keep("android", "ядро системы")
        keep("com.android.systemui", "системный интерфейс")
        keep("com.android.settings", "настройки")
        keep("com.android.tv.settings", "настройки ТВ")
        keep("com.android.shell", "оболочка — через неё работает это приложение")
        keep("com.android.packageinstaller", "установщик приложений")
        keep("com.google.android.packageinstaller", "установщик приложений")
        keep("com.android.permissioncontroller", "управление разрешениями")
        keep("com.google.android.permissioncontroller", "управление разрешениями")
        keep("com.google.android.gms", "сервисы Google — без них не работают многие приложения")
        keep("com.google.android.gsf", "сервисы Google")
        keep("com.android.vending", "Google Play — магазин и обновления")
        keep("com.google.android.webview", "WebView — нужен многим приложениям")
        keep("com.android.webview", "WebView — нужен многим приложениям")
        keep("com.google.android.tvlauncher", "главный экран Android TV")
        keep("com.google.android.apps.tv.launcherx", "главный экран Google TV")
        keep("com.google.android.tungsten.setupwraith", "мастер первичной настройки")
        keep("com.google.android.tv.remote.service", "сопряжение пульта")
        keep("com.android.bluetooth", "Bluetooth — пульт и колонки")
        keep("com.google.android.leanback.ime", "экранная клавиатура")
        keep("com.android.externalstorage", "доступ к памяти и флешкам")
        keep("com.android.keychain", "хранилище сертификатов")
        keep("com.android.certinstaller", "установка сертификатов")
        keep("com.android.location.fused", "служба местоположения")
        keep("com.mitv.tvhome", "PatchWall — главный экран Xiaomi")

        // --- Google TV / Android TV ---
        safe("com.google.android.youtube.tvmusic", "YouTube Music")
        safe("com.google.android.youtube.tvkids", "YouTube Kids")
        safe("com.google.android.play.games", "Play Игры")
        safe("com.google.android.videos", "Google Play Фильмы")
        safe("com.google.android.feedback", "отправка отзывов в Google")
        safe("com.google.android.tv.bugreportsender", "отправка отчётов об ошибках")
        safe("com.google.android.marvin.talkback", "TalkBack — озвучка для слабовидящих")
        maybe("com.google.android.backdrop", "фоновая заставка — после удаления смените заставку в настройках")
        safe("com.google.android.apps.tv.dreamx", "заставка Google TV")
        keep("com.android.dreams.basic", "запасная заставка — без неё ТВ может не засыпать")
        safe("com.android.printspooler", "печать — на ТВ не нужна")
        safe("com.netflix.ninja", "Netflix — в РФ не работает")
        safe("com.netflix.mediaclient", "Netflix — в РФ не работает")
        safe("com.amazon.amazonvideo.livingroom", "Prime Video — в РФ не работает")
        safe("com.disney.disneyplus", "Disney+ — в РФ не работает")
        safe("com.spotify.tv.android", "Spotify — в РФ не работает")
        safe("com.facebook.katana", "Facebook")
        maybe("com.google.android.youtube.tv", "YouTube")
        maybe("com.google.android.katniss", "Google Ассистент — голосовой поиск с пульта")
        maybe("com.google.android.apps.mediashell", "Chromecast — трансляция с телефона")
        maybe("com.google.android.tvrecommendations", "рекомендации на главном экране")
        maybe("com.android.tv", "Live TV / ТВ-каналы")

        safe("com.google.android.partnersetup", "партнёрская настройка Google")
        safe("android.autoinstalls.config.google.gtvpai", "автоустановка рекламных приложений")
        safe("com.google.android.youtube.tvunplugged", "YouTube TV — в РФ не работает")
        safe("com.hulu.livingroomplus", "Hulu — в РФ не работает")
        safe("com.tubitv", "Tubi — в РФ не работает")
        safe("com.wbd.stream", "HBO Max — в РФ не работает")
        safe("com.dazn", "DAZN — в РФ не работает")
        safe("tv.wuaki.apptv", "Rakuten TV — в РФ не работает")
        safe("au.com.stan.and", "Stan — австралийский сервис")
        safe("com.eros.now", "Eros Now — индийский сервис")
        safe("com.graymatrix.did", "индийский видеосервис")
        safe("com.linecorp.linetv", "LINE TV — азиатский сервис")
        safe("rtve.tablet.android", "RTVE — испанское ТВ")
        maybe("com.google.android.katniss.tv", "Google Ассистент — голосовой поиск")
        maybe("tv.twitch.android.app", "Twitch")
        maybe("com.nvidia.geforcenow", "GeForce NOW — облачные игры")
        // Слежка за тем, что смотрят (для рекламы)
        safe("tv.samba.ssm.ui", "Samba TV — слежка за просмотром для рекламы")
        safe("com.samba.tv", "Samba TV — слежка за просмотром для рекламы")
        safe("com.inscape.tv", "Inscape — слежка за просмотром для рекламы")
        safe("com.alphonso.service", "Alphonso — слежка за просмотром для рекламы")
        safe("tv.alphonso.alphonso_eula", "Alphonso — слежка за просмотром для рекламы")
        maybe("fusion.android.tv.demo", "демо-режим (на части ТВ держит кнопку Input)")
        safe("com.teamsmart.videomanager.tv", "старый SmartTube — замените на новый")
        maybe("mobi.zona", "Zona — висит в фоне и тормозит ТВ")
        maybe("mobi.zona.lite", "Zona Lite")
        maybe("de.benzac.msx", "Media Station X")
        safe("com.cltv.fast", "FAST-каналы с рекламой")
        safe("com.avo.vpn", "встроенный VPN производителя")
        // Сторонние лаунчеры: если стоят — это главный экран клиента
        keep("com.spocky.projengmenu", "Projectivy — главный экран")
        keep("me.efesser.flauncher", "FLauncher — главный экран")
        keep("com.leanbitlab.ltvL", "LTvLauncher — главный экран")
        keep("tw.hungmi.justalauncher", "главный экран")
        keep("com.dolby.android.audio.service", "звук Dolby — без него может пропасть звук")

        // --- Xiaomi ---
        keep("mitv.service", "служба ТВ Xiaomi — без неё виснут настройки")
        keep("com.xiaomi.android.tvsetup.partnercustomizer", "кнопка Mi и цветные кнопки пульта")
        keep("com.mitv.tvhome.atv", "PatchWall — главный экран Xiaomi")
        keep("com.mitv.tvhome.mitvplus", "PatchWall+ — часть главного экрана")
        keep("com.mitv.tvhome.michannel", "каналы PatchWall")
        safe("com.xiaomi.floatingframe", "всплывающая реклама Xiaomi")
        safe("com.xiaomi.statistic", "статистика Xiaomi")
        safe("com.miui.tv.analytics", "аналитика Xiaomi")
        maybe("com.xiaomi.mitv.upgrade", "обновление прошивки Xiaomi")
        maybe("com.xiaomi.mitv.tvmanager", "TV Manager Xiaomi — «очистка памяти»")
        maybe("com.mitv.videoplayer", "видеоплеер Xiaomi")
        maybe("com.xiaomi.mitv.appstore", "магазин приложений Xiaomi")

        // --- TCL ---
        safe("com.tcl.waterfall.overseas", "рекламная лента TCL")
        safe("com.tcl.bootadservice", "реклама при включении")
        safe("com.tcl.bi", "телеметрия TCL")
        safe("com.tcl.esticker", "наклейки для витрины")
        safe("com.tcl.exhibit", "демо-режим для магазина")
        safe("com.tcl.hotelmenu", "гостиничный режим")
        safe("com.tcl.factory.view", "заводское тестовое меню")
        safe("com.tcl.repairguide", "гид по ремонту")
        safe("com.tcl.useragreement", "экран соглашения TCL")
        safe("com.tcl.usercenter", "аккаунт TCL")
        safe("com.tcl.logkit", "отправка логов TCL")
        safe("com.tcl.messagebox", "уведомления с рекламой")
        safe("com.tcl.notereminder", "заметки TCL")
        safe("com.tcl.ttvs", "аналитика TCL")
        safe("com.tcl.tvweishi", "«Safety Guard» — фоновая проверка, тормозит")
        safe("com.tcl.gamebar", "игровая панель TCL")
        safe("com.tcl.smartalexa", "Alexa — в РФ не работает")
        safe("com.tcl.ocean.instructions", "инструкция TCL")
        maybe("com.tcl.appmarket2", "магазин приложений TCL")
        maybe("com.tcl.assistant", "ассистент TCL")
        maybe("com.tcl.magiconnectfree", "трансляция с телефона TCL")
        maybe("com.tcl.ui_mediaCenter", "медиаплеер TCL")
        maybe("com.tcl.guard", "TGuard — закрывает фоновые приложения")
        keep("com.tcl.tv", "эфирное ТВ и HDMI")
        keep("com.tcl.tvinput", "входы HDMI")
        keep("com.tcl.channelplus", "HDMI и Live TV — без него чёрный экран")
        keep("com.tcl.partnercustomizer", "настройки партнёра (на новых TCL — системное)")
        keep("com.tcl.tv.tclhome_master", "главный экран TCL")
        keep("com.tcl.tv.tclhome_passive", "главный экран TCL")

        // --- Haier / Candy / MediaTek ---
        safe("ru.haier.evo", "реклама Haier EVO")
        safe("com.haier.apps.evoSmart", "Haier EVO — фон и телеметрия")
        safe("com.haierubic.usmartdevice", "умный дом Haier")
        keep("com.cltv.mal", "системное ТВ Haier — без него бутлуп")
        keep("com.mediatek.wwtv.tvcenter", "эфирное ТВ и HDMI")
        keep("com.heytap.tv.support", "входы HDMI (OnePlus/OPPO)")
        keep("com.smartdevice.global.service", "системная служба Skyworth")

        // --- Яндекс ТВ (YaOS: DEXP, Hartens, Hyundai, Leff, Novex, Starwind, Tuvio…) ---
        safe("com.yandex.android.advid", "рекламные баннеры Яндекса")
        safe("com.yandex.tv.bugreportsender", "отправка отчётов Яндексу")
        keep("com.yandex.tv.home", "главный экран Яндекс ТВ")
        keep("com.yandex.tv.services", "система Яндекс ТВ — без неё чёрный экран")
        keep("com.yandex.tv.services.platform", "система Яндекс ТВ — без неё чёрный экран")
        keep("com.yandex.tv.live", "телеканалы и HDMI")
        keep("com.yandex.tv.input.efir", "телеканалы и HDMI")
        keep("com.yandex.tv.settings", "настройки (Wi-Fi, Bluetooth)")
        keep("ru.yandex.androidkeyboard.tv", "единственная клавиатура")
        maybe("com.yandex.tv.alice", "Алиса — голосовой помощник")
        maybe("com.yandex.io.sdk", "нужен Алисе; без Алисы можно убрать")
        maybe("com.yandex.tv.music", "Яндекс Музыка")
        maybe("com.yandex.browser.tv", "Яндекс Браузер")
        maybe("com.yandex.tv.daydream", "заставка Яндекса")
        maybe("ru.kinopoisk.yandex.tv", "Кинопоиск")
        maybe("com.yandex.tv.ytplayer", "YouTube (Яндекс ТВ)")
        maybe("com.yandex.launcher.updaterapp", "обновления Яндекс ТВ")
        maybe("com.yandex.tv.appudater", "обновления приложений Яндекса")

        // --- Салют ТВ (Сбер, StarOS) ---
        keep("ru.sberdevices.starlauncher", "главный экран — без него ТВ уходит в бесконечное восстановление")
        keep("ru.sberdevices.SberDevicesServiceSystem", "система Салют ТВ")
        keep("ru.sberdevices.services", "система Салют ТВ (пульт, ассистент)")
        keep("ru.sberdevices.services.core", "система Салют ТВ")
        keep("ru.sberdevices.settings", "настройки")
        keep("ru.sberdevices.starlivetv", "телеканалы и HDMI")
        keep("ru.sberdevices.tvinputs", "входы HDMI")
        keep("ru.sberdevices.rcfupdater", "прошивка пульта")
        keep("ru.sberdevices.gamepad.service", "пульт в телефоне")
        keep("ru.sberdevices.TvFactoryHelper", "заводская служба")
        keep("ru.sberdevices.assistant", "кнопка «Салют» на пульте")
        keep("com.cvte.sber.onekey", "кнопки пульта")
        keep("ru.sberdevices.app.starkeyboard", "клавиатура")
        keep("ru.sberdevices.webview", "WebView — нужен приложениям")
        safe("ru.sberdevices.crashreporter", "отправка ошибок Сберу")
        safe("ru.sberdevices.bugreporter", "отправка отчётов Сберу")
        safe("ru.sberdevices.survey", "опросы Сбера")
        safe("ru.sberdevices.smarthome.promo", "реклама «Умного дома»")
        safe("ru.sberdevices.trafficwidget", "виджет пробок")
        safe("ru.sberdevices.newswidget", "виджет новостей")
        safe("ru.sberdevices.starscreensaver", "заставка Сбера")
        safe("ru.sberdevices.starcleaner", "«очистка памяти» — всплывает поверх")
        safe("ru.sberdevices.openbeta", "бета-обновления")
        safe("ru.sberdevices.app.setup", "доустановка приложений Сбера")
        maybe("ru.sberdevices.starmarket", "магазин приложений Сбера")
        maybe("ru.sberdevices.starbrowser", "браузер Сбера")
        maybe("ru.sberdevices.starprofile", "профиль Сбер ID")
        maybe("ru.sberdevices.subscriptions", "подписки Сбера (СберПрайм)")
        maybe("ru.sberdevices.parentcontrol", "родительский контроль")
        maybe("ru.sberdevices.starkidsroom.prod", "детская комната")
        maybe("ru.sberdevices.videos", "Видео Сбера")
        maybe("ru.sberdevices.music", "Звук — музыка Сбера")
        maybe("ru.sberdevices.sberplay", "SberPlay — кинотеатры Сбера")
        maybe("ru.sberdevices.TV", "SberPlay — кинотеатры Сбера")
        maybe("ru.sberdevices.huaweicast", "трансляция с телефона")
        maybe("ru.sberdevices.startube", "YouTube Сбера")
        maybe("com.salute.star", "умный дом Сбера")
        maybe("com.sberbank.settings", "настройки СберБанка")
        maybe("tv.lfstrm.smotreshka_stb", "Смотрёшка — ТВ-каналы")

        // --- Китайские приставки ---
        safe("cm.aptoidetv.pt", "Aptoide TV — сторонний магазин")
        safe("com.android.browser", "старый встроенный браузер")
        safe("com.android.gallery3d", "галерея")
        safe("com.android.music", "старый музыкальный плеер")
        maybe("org.xbmc.kodi", "Kodi — медиацентр")

        // --- Российские платные кинотеатры (часто стоят «в подарок» от производителя) ---
        promo("ru.ivi.client", "ivi — платный кинотеатр")
        promo("ru.more.play", "Okko — платный кинотеатр")
        promo("ru.rt.video.app.tv", "Wink — платный кинотеатр")
        promo("gpm.tnt_premier", "PREMIER — платный кинотеатр")
        promo("one.premier.sbertv", "PREMIER — платный кинотеатр")
        promo("ru.mts.mtstv", "KION (МТС) — платный кинотеатр")
        promo("ru.start.androidmobile", "START — платный кинотеатр")
        promo("ru.start.tv", "START — платный кинотеатр")
        promo("com.apple.atve.androidtv.appletv", "Apple TV — платный сервис")
        promo("ru.more.play.tv", "Okko — платный кинотеатр")
        maybe("com.vgtrk.smotrim", "Смотрим — каналы ВГТРК")
        maybe("com.vk.tv", "VK Видео")
        maybe("ru.kinopoisk.tv", "Кинопоиск — платный кинотеатр")

        // --- Philips (TP Vision) ---
        safe("org.droidtv.demome", "демо-режим для магазина")
        safe("org.droidtv.sticker", "рекламная наклейка демо-режима")
        safe("org.droidtv.usagelogger", "сбор статистики Philips")
        safe("org.droidtv.tv.frameworklogger", "сбор статистики Philips")
        safe("org.droidtv.candeebug", "служебная отладка")
        safe("org.droidtv.amazonalexa", "Alexa — в РФ не работает")
        safe("org.droidtv.dropboxprovider", "Dropbox")
        safe("org.droidtv.freeviewplayers", "Freeview — британское ТВ, в РФ не работает")
        safe("org.droidtv.nettvregistration", "регистрация в клубе Philips")
        safe("org.droidtv.nettvrecommender", "рекомендации Philips")
        safe("org.droidtv.alhuewizard", "мастер Ambilight + Hue")
        maybe("org.droidtv.ambihuecommon", "Ambilight + лампы Philips Hue")
        maybe("org.droidtv.recommendation", "рекомендации на главном экране")
        maybe("org.droidtv.nettv.market", "магазин приложений Philips")
        maybe("org.droidtv.nettvapps", "приложения Philips Smart TV")
        maybe("org.droidtv.nettvbrowser", "браузер Philips")
        maybe("com.vewd.core.browserui", "браузер Vewd")
        safe("com.android.dynsystem", "установка образов системы — для разработчиков")
        safe("com.google.android.syncadapters.calendar", "синхронизация календаря")
        maybe("com.google.android.tts", "синтез речи Google — озвучка")
    }

    private val prefixes: List<Pair<String, JunkInfo>> = listOf(
        "com.android.providers." to JunkInfo("системное хранилище данных", Risk.DANGER),
        "com.android.inputmethod" to JunkInfo("клавиатура", Risk.DANGER),
        "com.google.android.inputmethod" to JunkInfo("клавиатура", Risk.DANGER),
        "com.android.networkstack" to JunkInfo("сеть", Risk.DANGER),
        "com.android.wifi" to JunkInfo("Wi-Fi", Risk.DANGER),
        "com.android.server." to JunkInfo("системная служба", Risk.DANGER),
        "com.droidlogic." to JunkInfo("системное ПО Amlogic", Risk.DANGER),
        "com.amlogic." to JunkInfo("системное ПО Amlogic", Risk.DANGER),
        "com.mediatek." to JunkInfo("системное ПО MediaTek", Risk.DANGER),
        "com.realtek." to JunkInfo("системное ПО Realtek", Risk.DANGER),
        "com.rockchip." to JunkInfo("системное ПО Rockchip", Risk.DANGER),
        "org.droidtv." to JunkInfo("системное ПО Philips", Risk.DANGER),
        "uk.co.freeview." to JunkInfo("британское ТВ Freeview — в РФ не работает", Risk.SAFE),
        "com.phorus.playfi" to JunkInfo("DTS Play-Fi — беспроводные колонки", Risk.CAUTION),
        "com.tpv." to JunkInfo("системное ПО Philips/TPV", Risk.DANGER),
        "ru.zvuk." to JunkInfo("Звук — платный музыкальный сервис", Risk.SAFE, keepIfUserInstalled = true),
        // Незнакомые пакеты системы Салют ТВ / Яндекс ТВ не трогаем: часть из них даёт бутлуп
        "ru.sberdevices." to JunkInfo("служба Салют ТВ — неизвестно, лучше не трогать", Risk.DANGER),
        "com.yandex.tv." to JunkInfo("служба Яндекс ТВ — неизвестно, лучше не трогать", Risk.DANGER),
        "com.cvte." to JunkInfo("системное ПО платы CVTE", Risk.DANGER),
        "com.cultraview." to JunkInfo("системное ПО платы Cultraview", Risk.DANGER),
        "com.ctv." to JunkInfo("системное ПО платы", Risk.DANGER),
        "com.tcl." to JunkInfo("системное ПО TCL", Risk.DANGER),
        "com.xiaomi." to JunkInfo("системное ПО Xiaomi", Risk.DANGER),
        "com.mitv." to JunkInfo("системное ПО Xiaomi", Risk.DANGER),
        "com.dolby." to JunkInfo("звук Dolby", Risk.DANGER),
        "android.autoinstalls.config.xiaomi" to JunkInfo("автоустановка рекламных приложений Xiaomi", Risk.SAFE),
        "android.autoinstalls.config.ktc" to JunkInfo("автоустановка рекламных приложений", Risk.SAFE),
        "android.autoinstalls.config." to JunkInfo("список приложений для автоустановки", Risk.CAUTION),
        "tv.anoki.acr" to JunkInfo("слежка за просмотром для рекламы", Risk.SAFE),
        "com.yandex." to JunkInfo("сервис Яндекса", Risk.CAUTION),
        "ru.kinopoisk" to JunkInfo("Кинопоиск", Risk.CAUTION),
    )

    fun lookup(pkg: String): JunkInfo? {
        exact[pkg]?.let { return it }
        // Главный экран и мастер настройки не трогаем ни у какого производителя (в том числе Сбер и Яндекс)
        val p = pkg.lowercase()
        if ("launcher" in p || "tvhome" in p || p.endsWith(".home") || ".home." in p) {
            return JunkInfo("похоже на главный экран (лаунчер)", Risk.DANGER)
        }
        if ("factory" in p || "facmenu" in p || "testpq" in p) {
            return JunkInfo("заводское сервисное меню — не трогать и не запускать", Risk.DANGER)
        }
        if ("setupwizard" in p || "provision" in p) {
            return JunkInfo("мастер настройки / служебное", Risk.DANGER)
        }
        return prefixes.firstOrNull { pkg.startsWith(it.first) }?.second
    }
}

/** Распознавание опасных команд терминала. Возвращает описание риска или null. */
object DangerCheck {
    private val rules: List<Pair<Regex, String>> = listOf(
        Regex("""\bpm\s+(uninstall|clear)\b""") to "удаление приложения или его данных",
        Regex("""\bcmd\s+package\s+(uninstall|clear)\b""") to "удаление приложения или его данных",
        Regex("""\bpm\s+disable""") to "отключение приложения",
        Regex("""\breboot\b.*\b(recovery|bootloader|fastboot|edl)\b""") to "перезагрузка в режим восстановления/прошивки",
        Regex("""\breboot\b""") to "перезагрузка ТВ",
        Regex("""\b(wipe|recovery\s+--wipe|--wipe_data)\b""") to "сброс данных",
        Regex("""\bam\s+broadcast\b.*MASTER_CLEAR""") to "сброс до заводских",
        Regex("""\brm\s""") to "удаление файлов",
        Regex("""\b(dd|mkfs|format)\b""") to "запись на разделы диска",
        Regex("""\bsettings\s+(put|delete)\b""") to "изменение системных настроек",
        Regex("""\bsetprop\b""") to "изменение системных свойств",
        Regex("""\b(svc\s+\w+\s+disable|ifconfig\s+\w+\s+down)\b""") to "отключение сети — связь с ТВ может пропасть",
    )

    fun check(command: String): String? =
        rules.firstOrNull { it.first.containsMatchIn(command) }?.second
}

/** Как показать приложение мастеру: понятное название, пояснение и значок. */
data class AppLook(val title: String, val note: String, val icon: String)

object AppLooks {
    private val generic = setOf(
        "com", "ru", "org", "net", "tv", "android", "google", "app", "apps", "client", "mobile",
        "service", "services", "ui", "main", "leanback", "atv", "androidtv",
    )

    fun of(pkg: String, junk: JunkInfo?): AppLook {
        val desc = junk?.description
        val (title, note) = when {
            desc == null -> prettyName(pkg) to ""
            " — " in desc -> desc.substringBefore(" — ").cap() to desc.substringAfter(" — ")
            else -> desc.cap() to ""
        }
        return AppLook(title, note, icon(pkg, desc.orEmpty()))
    }

    private fun String.cap() = replaceFirstChar { it.uppercase() }

    /** com.example.coolplayer → Coolplayer */
    fun prettyName(pkg: String): String {
        val parts = pkg.split('.').filter { it.isNotBlank() }
        val meaningful = parts.drop(1).filter { it.lowercase() !in generic }
        val pick = meaningful.lastOrNull() ?: parts.lastOrNull() ?: pkg
        return pick.replace('_', ' ').cap()
    }

    fun icon(pkg: String, desc: String): String {
        val s = (pkg + " " + desc).lowercase()
        return when {
            listOf("youtube", "netflix", "video", "кинотеатр", "movie", "kino", "ivi", "okko", "wink", "premier", "prime", "disney", "player", "плеер", "mediashell", "chromecast").any { it in s } -> "🎬"
            listOf("music", "spotify", "audio", "radio").any { it in s } -> "🎵"
            listOf("game", "игры").any { it in s } -> "🎮"
            listOf("launcher", "tvhome", "главный экран", "home").any { it in s } -> "🏠"
            listOf("vending", "store", "market", "магазин", "aptoide").any { it in s } -> "🛒"
            listOf("analytics", "аналитика", "feedback", "bugreport", "отчёт", "отзывов", ".ads", "advert", "реклам").any { it in s } -> "📊"
            listOf("katniss", "assistant", "voice", "алис", "salute", "голос").any { it in s } -> "🎙"
            listOf("keyboard", "inputmethod", ".ime", "клавиатур").any { it in s } -> "⌨️"
            listOf("bluetooth", "remote", "пульт").any { it in s } -> "📡"
            listOf("wifi", "network", "сеть").any { it in s } -> "📶"
            listOf("dream", "backdrop", "заставк", "screensaver").any { it in s } -> "🌄"
            listOf("upgrade", "update", "обновлен").any { it in s } -> "🔄"
            listOf("settings", "настройк", "provider", "systemui", "shell", "packageinstaller", "permission", "droidlogic", "amlogic", "mediatek", "realtek", "системн").any { it in s } -> "⚙️"
            listOf("yandex", "яндекс").any { it in s } -> "🟡"
            listOf("sber", "сбер").any { it in s } -> "🟢"
            listOf("browser", "браузер", "webview").any { it in s } -> "🌐"
            listOf("gallery", "photo", "галере").any { it in s } -> "🖼"
            pkg.startsWith("com.google") -> "🔵"
            else -> "📦"
        }
    }
}
