package ru.artmobile.tvtool

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SafetyTest {
    @Test fun dangerousCommandsAreCaught() {
        listOf(
            "pm uninstall -k --user 0 com.netflix.ninja",
            "pm disable-user --user 0 com.foo",
            "pm clear com.foo",
            "reboot recovery",
            "reboot",
            "rm -rf /sdcard/Download",
            "rm /data/local/tmp/x",
            "settings put global adb_enabled 0",
            "am broadcast -a android.intent.action.MASTER_CLEAR",
            "svc wifi disable",
        ).forEach { assertNotNull("должна быть опасной: $it", DangerCheck.check(it)) }
    }

    @Test fun readOnlyCommandsPass() {
        listOf(
            "getprop ro.product.model",
            "pm list packages -s",
            "logcat -d -t 300",
            "df -h",
            "top -n 1 -b | head -30",
            "dumpsys meminfo",
            "ls -la /sdcard",
        ).forEach { assertNull("не должна быть опасной: $it", DangerCheck.check(it)) }
    }

    @Test fun recoveryRebootIsDescribedAsRecovery() {
        assertTrue(DangerCheck.check("reboot bootloader")!!.contains("восстановления"))
    }

    @Test fun junkDbClassifies() {
        assertEquals(Risk.SAFE, JunkDb.lookup("com.netflix.ninja")?.risk)
        assertEquals(Risk.DANGER, JunkDb.lookup("com.google.android.tvlauncher")?.risk)
        assertEquals(Risk.DANGER, JunkDb.lookup("com.droidlogic.tvinput")?.risk)
        assertEquals(Risk.DANGER, JunkDb.lookup("com.android.providers.settings")?.risk)
        assertEquals(Risk.DANGER, JunkDb.lookup("com.example.launcher3")?.risk)
        assertEquals(Risk.DANGER, JunkDb.lookup("ru.sberdevices.something")?.risk)
        assertEquals(Risk.DANGER, JunkDb.lookup("ru.sberdevices.starlauncher")?.risk)
        assertEquals(Risk.SAFE, JunkDb.lookup("ru.sberdevices.crashreporter")?.risk)
        assertEquals(Risk.DANGER, JunkDb.lookup("com.yandex.tv.services.platform")?.risk)
        assertEquals(Risk.SAFE, JunkDb.lookup("com.yandex.android.advid")?.risk)
        assertEquals(Risk.DANGER, JunkDb.lookup("com.tcl.channelplus")?.risk)
        assertEquals(Risk.SAFE, JunkDb.lookup("com.tcl.bootadservice")?.risk)
        assertEquals(Risk.DANGER, JunkDb.lookup("com.cvte.fac.menu")?.risk)
        assertEquals(Risk.SAFE, JunkDb.lookup("android.autoinstalls.config.xiaomi.mitv")?.risk)
        assertNull(JunkDb.lookup("com.example.unknown"))
    }

    @Test fun clipMarksCut() {
        val s = "x".repeat(20000)
        val c = AiPrompts.clip(s)
        assertTrue(c.length < s.length)
        assertTrue(c.contains("пропущено"))
        assertEquals("short", AiPrompts.clip("short"))
    }

    @Test fun gigaChatCommandParsing() {
        val answer = "Проверим память.\n<cmd>adb shell free -m</cmd>\n<danger>нет</danger>\n<rollback>не требуется</rollback>"
        val p = GigaChatEngine.parseCommand(answer)
        assertEquals("Проверим память.", p.text)
        assertEquals("free -m", p.request!!.command)
        assertNull(p.request!!.danger)

        val bad = GigaChatEngine.parseCommand("Удаляю.<cmd>pm uninstall --user 0 com.x</cmd><danger>нет</danger><rollback>-</rollback>")
        assertNotNull("встроенная проверка сильнее мнения ИИ", bad.request!!.danger)

        assertNull(GigaChatEngine.parseCommand("Просто ответ без команды").request)
    }

    @Test fun parsePicksFromNoisyText() {
        val picks = AiPrompts.parsePicks("Вот список:\n[{\"package\":\"a.b\",\"action\":\"uninstall\",\"risk\":\"safe\",\"reason\":\"реклама\"}]\nГотово")
        assertEquals(Risk.SAFE, picks["a.b"]!!.risk)
    }

    @Test fun prettyNamesAndIcons() {
        assertEquals("Netflix", AppLooks.of("com.netflix.ninja", JunkDb.lookup("com.netflix.ninja")).title)
        assertEquals("Coolplayer", AppLooks.prettyName("com.example.coolplayer"))
        assertEquals("🎬", AppLooks.of("com.netflix.ninja", JunkDb.lookup("com.netflix.ninja")).icon)
    }

    @Test fun launchersAreNeverJunk() {
        assertEquals(Risk.DANGER, JunkDb.lookup("ru.sberdevices.launcher")?.risk)
        assertEquals(Risk.DANGER, JunkDb.lookup("org.droidtv.nettv_launcherapp")?.risk)
        assertEquals(Risk.DANGER, JunkDb.lookup("com.yandex.tv.home")?.risk)
    }

    @Test fun philipsAndPromo() {
        assertEquals(Risk.SAFE, JunkDb.lookup("org.droidtv.demome")?.risk)
        assertEquals(Risk.DANGER, JunkDb.lookup("org.droidtv.settings")?.risk)
        assertEquals(Risk.SAFE, JunkDb.lookup("uk.co.freeview.bbc")?.risk)
        assertTrue(JunkDb.lookup("ru.ivi.client")!!.keepIfUserInstalled)
    }

    @Test fun utf8ChunksDoNotCutLetters() {
        val b = "Да".toByteArray(Charsets.UTF_8) // 4 байта
        assertEquals(4, TvAdb.utf8Boundary(b))
        assertEquals(2, TvAdb.utf8Boundary(b.copyOf(3)))
        assertEquals(3, TvAdb.utf8Boundary("abc".toByteArray()))
    }

    @Test fun yandexFinder() {
        val page = "Облако b1gcloud000000000001 https://aistudio.yandex.cloud/platform/folders/b1gfolder00000000002/keys"
        assertEquals(listOf("b1gfolder00000000002", "b1gcloud000000000001"), YandexFinder.folders(page))
        assertEquals("AQVNabcdefghijklmnopqrstuvwxyz0123456789", YandexFinder.key("Секретный ключ: AQVNabcdefghijklmnopqrstuvwxyz0123456789 скопируйте"))
        assertNull(YandexFinder.key("нет ключа"))
    }

    @Test fun catalogPicksRightApk() {
        val names = listOf("SmartTube_32.80_arm64-v8a.apk", "SmartTube_32.80_armeabi-v7a.apk", "SmartTube_32.80_universal.apk")
        assertEquals("SmartTube_32.80_universal.apk", Catalog.pickAsset(names, listOf("universal", "armeabi-v7a", "")))
        assertEquals("only.apk", Catalog.pickAsset(listOf("only.apk"), listOf("universal", "armeabi-v7a", "")))
        assertTrue(Catalog.compareVersions("21.3", "18.9") > 0)
        assertTrue(Catalog.compareVersions("3.7.1", "3.10") < 0)
        assertEquals("RuStoreTV.apk", Catalog.fileNameOf("https://static.rustore.ru/release/RuStoreTV.apk?x=1"))
    }
}
