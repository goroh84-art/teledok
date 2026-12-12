package ru.artmobile.tvtool

import android.content.Context
import android.os.Build
import io.github.muntashirakon.adb.AbsAdbConnectionManager
import io.github.muntashirakon.adb.AdbStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import org.bouncycastle.asn1.x500.X500Name
import org.bouncycastle.cert.jcajce.JcaX509CertificateConverter
import org.bouncycastle.cert.jcajce.JcaX509v3CertificateBuilder
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder
import java.io.File
import java.math.BigInteger
import java.net.Inet4Address
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.Socket
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.PrivateKey
import java.security.cert.Certificate
import java.security.cert.CertificateFactory
import java.security.spec.PKCS8EncodedKeySpec
import java.util.Date
import java.util.concurrent.TimeUnit

/**
 * Ключ ADB этого телефона. Создаётся один раз и хранится в личной папке приложения,
 * поэтому галочка «Всегда разрешать с этого компьютера» на ТВ продолжает работать.
 */
private class AdbKeys(dir: File) {
    val privateKey: PrivateKey
    val certificate: Certificate

    init {
        val keyFile = File(dir, "adb_key.pk8")
        val certFile = File(dir, "adb_cert.der")
        if (keyFile.exists() && certFile.exists()) {
            privateKey = KeyFactory.getInstance("RSA")
                .generatePrivate(PKCS8EncodedKeySpec(keyFile.readBytes()))
            certificate = certFile.inputStream().use {
                CertificateFactory.getInstance("X.509").generateCertificate(it)
            }
        } else {
            val kpg = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }
            val kp = kpg.generateKeyPair()
            val name = X500Name("CN=TV-master")
            val now = Date()
            val until = Date(now.time + 3650L * 24 * 3600 * 1000)
            val holder = JcaX509v3CertificateBuilder(
                name, BigInteger.valueOf(now.time), now, until, name, kp.public
            ).build(JcaContentSignerBuilder("SHA256withRSA").build(kp.private))
            privateKey = kp.private
            certificate = JcaX509CertificateConverter().getCertificate(holder)
            keyFile.writeBytes(privateKey.encoded)
            certFile.writeBytes(certificate.encoded)
        }
    }
}

private class TvConnectionManager(private val keys: AdbKeys) : AbsAdbConnectionManager() {
    init {
        setApi(Build.VERSION.SDK_INT)
        // Ждём, пока мастер нажмёт «Разрешить» на экране ТВ
        setTimeout(90, TimeUnit.SECONDS)
    }

    override fun getPrivateKey(): PrivateKey = keys.privateKey
    override fun getCertificate(): Certificate = keys.certificate
    override fun getDeviceName(): String = "TeleDok"
}

/** Подключение к одному телевизору и выполнение команд оболочки на нём. */
class TvAdb(context: Context) {
    private val filesDir = context.filesDir
    private val keys by lazy { AdbKeys(filesDir) }
    private var manager: TvConnectionManager? = null
    @Volatile private var running: AdbStream? = null
    private var host: String? = null
    private var port: Int = 5555

    val isConnected: Boolean get() = manager?.isConnected == true

    suspend fun connect(host: String, port: Int): Boolean = withContext(Dispatchers.IO) {
        disconnect()
        val m = TvConnectionManager(keys)
        val ok = m.connect(host, port)
        if (ok) {
            manager = m
            this@TvAdb.host = host
            this@TvAdb.port = port
        } else runCatching { m.close() }
        ok
    }

    /** Переподключиться к тому же ТВ, если связь оборвалась (ТВ «Всегда разрешать» уже помнит телефон). */
    @Synchronized
    private fun reconnect(): TvConnectionManager {
        val h = host ?: throw IllegalStateException("Телевизор не подключён")
        runCatching { manager?.close() }
        manager = null
        val m = TvConnectionManager(keys)
        val ok = runCatching { m.connect(h, port) }.getOrDefault(false)
        if (!ok) {
            runCatching { m.close() }
            throw java.io.IOException("Связь с ТВ пропала и не восстановилась. Проверьте, что ТВ включён и в той же сети, и подключитесь заново.")
        }
        manager = m
        return m
    }

    /** Открыть канал к ТВ; если связь оборвалась — один раз переподключиться и повторить. */
    private fun open(destination: String): AdbStream {
        val m = manager?.takeIf { it.isConnected } ?: reconnect()
        return try {
            m.openStream(destination)
        } catch (e: Exception) {
            reconnect().openStream(destination)
        }
    }

    suspend fun disconnect() = withContext(Dispatchers.IO) {
        runCatching { manager?.close() }
        manager = null
        host = null
    }

    /**
     * Выполнить команду на ТВ. [onChunk] получает вывод по мере поступления.
     * Возвращает весь вывод.
     */
    suspend fun shell(command: String, onChunk: ((String) -> Unit)? = null): String =
        withContext(Dispatchers.IO) {
            val stream = open("shell:$command")
            running = stream
            try {
                readAll(stream, onChunk)
            } finally {
                running = null
                runCatching { stream.close() }
            }
        }

    /**
     * Установить APK на ТВ. [open] открывает файл с телефона, [size] — его размер в байтах.
     * Сначала пробуем передать файл прямо в установщик (Android 7+), иначе — через временный файл.
     */
    suspend fun installApk(open: () -> java.io.InputStream, size: Long, onProgress: (Long) -> Unit): String =
        withContext(Dispatchers.IO) {
            val direct = runCatching {
                val stream = open("exec:cmd package install -r -S $size")
                try {
                    copy(open, stream.openOutputStream(), onProgress)
                    readAll(stream, null)
                } finally {
                    runCatching { stream.close() }
                }
            }.getOrElse { "Ошибка: ${it.message}" }
            if (direct.contains("Success")) return@withContext direct.trim()
            // Если установщик понял файл, но отказал (например, нет места) — сообщаем как есть
            if (direct.contains("Failure [")) return@withContext direct.trim()

            // Запасной путь для старых ТВ: копируем во временную папку и ставим через pm
            val tmp = "/data/local/tmp/tvmaster_install.apk"
            val stream = open("exec:cat > $tmp")
            try {
                copy(open, stream.openOutputStream(), onProgress)
            } finally {
                runCatching { stream.close() }
            }
            // Ждём, пока файл целиком запишется на ТВ
            var written = -1L
            for (attempt in 1..30) {
                written = shell("stat -c %s $tmp 2>/dev/null").trim().toLongOrNull() ?: -1L
                if (written >= size) break
                kotlinx.coroutines.delay(500)
            }
            if (written < size) {
                shell("rm -f $tmp")
                return@withContext "Не удалось передать файл на ТВ (передано $written из $size байт)"
            }
            val result = shell("pm install -r $tmp 2>&1")
            shell("rm -f $tmp")
            result.trim()
        }

    private fun copy(open: () -> java.io.InputStream, out: java.io.OutputStream, onProgress: (Long) -> Unit) {
        open().use { input ->
            val buf = ByteArray(64 * 1024)
            var total = 0L
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                out.write(buf, 0, n)
                total += n
                onProgress(total)
            }
            out.flush()
        }
    }

    /** Прервать текущую команду (как Ctrl+C). */
    fun stopRunning() {
        runCatching { running?.close() }
    }

    companion object {
        /**
         * Обход ошибки libadb 3.1.1: если ТВ закрыл канал, пока часть ответа ещё лежит в очереди,
         * обычный read() засыпает навсегда (так зависали список приложений, терминал и установка).
         * Поэтому читаем только то, что уже пришло, и сами проверяем, закрыт ли канал.
         */
        private val pendingClose = runCatching {
            AdbStream::class.java.getDeclaredField("mPendingClose").apply { isAccessible = true }
        }.getOrNull()

        private fun AdbStream.closing(): Boolean =
            isClosed || runCatching { pendingClose?.getBoolean(this) == true }.getOrDefault(false)

        private fun AdbStream.ready(): Int = try { available() } catch (e: java.io.IOException) { -1 }

        fun readAll(stream: AdbStream, onChunk: ((String) -> Unit)?): String {
            val input = stream.openInputStream()
            val all = java.io.ByteArrayOutputStream()
            val buf = ByteArray(64 * 1024)
            var tail = ByteArray(0) // незаконченная русская буква на границе кусков
            fun emit(bytes: ByteArray, final: Boolean) {
                if (onChunk == null) return
                val data = tail + bytes
                val cut = if (final) data.size else utf8Boundary(data)
                tail = data.copyOfRange(cut, data.size)
                if (cut > 0) onChunk(String(data, 0, cut, Charsets.UTF_8))
            }
            while (true) {
                val avail = stream.ready()
                if (avail < 0) break                      // канал закрыт
                if (avail > 0) {
                    val n = try { input.read(buf, 0, minOf(buf.size, avail)) } catch (e: Exception) { -1 }
                    if (n < 0) break
                    all.write(buf, 0, n)
                    emit(buf.copyOf(n), false)
                    continue
                }
                if (stream.closing() && stream.ready() <= 0) break
                Thread.sleep(15)
            }
            emit(ByteArray(0), true)
            return all.toString("UTF-8")
        }

        /** Сколько байт с начала можно безопасно превратить в текст, не разрезав букву UTF-8. */
        fun utf8Boundary(b: ByteArray): Int {
            var i = b.size - 1
            var back = 0
            while (i >= 0 && back < 4) {
                val c = b[i].toInt() and 0xFF
                if (c and 0xC0 != 0x80) {
                    val need = when { c >= 0xF0 -> 4; c >= 0xE0 -> 3; c >= 0xC0 -> 2; else -> 1 }
                    return if (b.size - i >= need) b.size else i
                }
                i--; back++
            }
            return b.size
        }

        /** Поиск устройств с открытым ADB-портом в той же Wi-Fi сети, что и телефон. */
        suspend fun scanNetwork(port: Int = 5555): List<String> = withContext(Dispatchers.IO) {
            val myIps = NetworkInterface.getNetworkInterfaces().toList()
                .filter { it.isUp && !it.isLoopback }
                .flatMap { it.inetAddresses.toList() }
                .filterIsInstance<Inet4Address>()
                .filter { it.isSiteLocalAddress }
                .map { it.hostAddress!! }
            val prefixes = myIps.map { it.substringBeforeLast('.') }.distinct()
            val gate = Semaphore(64)
            coroutineScope {
                prefixes.flatMap { prefix ->
                    (1..254).map { "$prefix.$it" }
                }.filter { it !in myIps }.map { ip ->
                    async {
                        gate.withPermit {
                            runCatching {
                                Socket().use { s -> s.connect(InetSocketAddress(ip, port), 400) }
                                ip
                            }.getOrNull()
                        }
                    }
                }.awaitAll().filterNotNull()
            }
        }
    }
}
