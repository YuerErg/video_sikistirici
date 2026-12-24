package com.yuererg.videokucultucu.core

import android.content.Context
import android.os.Process
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import java.io.File
import java.io.RandomAccessFile
import java.util.concurrent.atomic.AtomicInteger

class FfmpegException(val code: Int, val log: String) : Exception("FFmpeg $code: ${log.takeLast(300)}")

/**
 * Pakete konan FFmpeg programını ayrı bir süreç olarak çalıştırır.
 *
 * Android, ekran kapanınca uygulamanın kendi iş parçacıklarını az sayıda yavaş çekirdeğe sıkıştırabiliyor.
 * Alt süreçler ise başlatıldıkları andaki çekirdek grubunda kalır. Bu yüzden programlar, sıra başlatılırken
 * (uygulama ekrandayken) açılan bir kabuktan başlatılır: gece sıradaki videolar da bütün çekirdekleri kullanır.
 * Düşük öncelik (nice) sayesinde telefon kullanılırken öndeki uygulama önce gelir.
 */
object Ffmpeg {
    private const val TAG = "Ffmpeg"
    private const val SIGCONT = 18
    private const val SIGSTOP = 19

    private val counter = AtomicInteger()
    private var shell: java.lang.Process? = null
    private var cleaned = false

    private fun program(context: Context) = File(context.applicationInfo.nativeLibraryDir, "libffmpeg.so")

    /** Program yalnızca 64 bit ARM telefonlar için paketlenir. */
    fun available(context: Context) = program(context).canExecute()

    private fun dir(context: Context) = File(context.cacheDir, "ffmpeg").apply { mkdirs() }

    /** Uygulama ekrandayken çağrılmalı. Çalışan işler eski kabuktan bağımsızdır, etkilenmez. */
    @Synchronized
    fun warmUp() {
        shell?.destroy()
        shell = open()
    }

    private fun open(): java.lang.Process =
        ProcessBuilder("/system/bin/sh").redirectErrorStream(true).redirectOutput(File("/dev/null")).start()

    @Synchronized
    private fun launch(context: Context, script: File) {
        if (!cleaned) {
            cleaned = true
            killLeftovers(context, keep = script)
        }
        val line = "/system/bin/sh ${quote(script.path)} &\n".toByteArray()
        fun send(p: java.lang.Process) = p.outputStream.run { write(line); flush() }
        val current = shell?.takeIf { it.isAlive } ?: open().also { shell = it }
        try {
            send(current)
        } catch (e: java.io.IOException) {
            send(open().also { shell = it })
        }
    }

    /** Uygulama işin ortasında kapandıysa geride kalan süreçleri ve dosyaları temizler. */
    private fun killLeftovers(context: Context, keep: File) {
        dir(context).listFiles()?.filter { it.nameWithoutExtension != keep.nameWithoutExtension }?.forEach { f ->
            if (f.extension == "pid" || f.extension == "sar") {
                val pid = f.readText().trim().toIntOrNull()
                val command = pid?.let { runCatching { File("/proc/$it/cmdline").readText() }.getOrNull() }.orEmpty()
                if ("libffmpeg" in command || dir(context).path in command) Process.sendSignal(pid!!, Process.SIGNAL_KILL)
            }
            f.delete()
        }
    }

    /**
     * Bitene kadar bekler ve programın standart çıktısını döndürür; hata kodunda [FfmpegException] atar.
     * @param paused true iken süreç dondurulur, false olunca kaldığı yerden sürer
     * @param onTick çalışırken düzenli aralıkla çıktının son bölümü ve duraklamalar hariç geçen süre (ms)
     */
    suspend fun run(
        context: Context, args: List<String>, paused: StateFlow<Boolean>? = null, onTick: suspend (String, Long) -> Unit = { _, _ -> },
    ): String = withContext(Dispatchers.IO) {
        val base = File(dir(context), "is-${System.currentTimeMillis()}-${counter.incrementAndGet()}").path
        val script = File("$base.sh")
        val out = File("$base.out")
        val err = File("$base.err")
        val pid = File("$base.pid")
        val wrapper = File("$base.sar")
        val exit = File("$base.son")
        val command = (listOf(program(context).path) + args).joinToString(" ", transform = ::quote)
        script.writeText(
            """
            echo ${'$'}${'$'} > ${quote(wrapper.path)}
            N=
            command -v nice >/dev/null 2>&1 && N='nice -n 10'
            ${'$'}N $command > ${quote(out.path)} 2> ${quote(err.path)} < /dev/null &
            echo ${'$'}! > ${quote(pid.path)}
            wait ${'$'}!
            echo ${'$'}? > ${quote("${exit.path}.tmp")}
            mv ${quote("${exit.path}.tmp")} ${quote(exit.path)}
            """.trimIndent() + "\n"
        )
        fun number(f: File) = runCatching { f.readText().trim().toInt() }.getOrNull()
        var frozen = false
        var activeMs = 0L
        var missing = 0
        try {
            launch(context, script)
            while (!exit.exists()) {
                val step = System.nanoTime()
                delay(400)
                val want = paused?.value == true
                val child = number(pid)
                val parent = number(wrapper)
                if (want != frozen && child != null && parent != null) {
                    // Önce bekleyen kabuk durur, en son o uyanır: programın durmasını "bitti" sanmasın.
                    if (want) {
                        Process.sendSignal(parent, SIGSTOP)
                        Process.sendSignal(child, SIGSTOP)
                    } else {
                        Process.sendSignal(child, SIGCONT)
                        Process.sendSignal(parent, SIGCONT)
                    }
                    frozen = want
                    Log.i(TAG, if (want) "Duraklatıldı" else "Sürüyor")
                }
                if (!frozen) {
                    activeMs += (System.nanoTime() - step) / 1_000_000
                    onTick(tail(out), activeMs)
                }
                // Sistem süreci öldürdüyse çıkış kodu hiç yazılmaz.
                missing = if (parent == null || !File("/proc/$parent").exists()) missing + 1 else 0
                if (missing > 12 && !exit.exists()) throw FfmpegException(-1, "Android işlemi durdurdu")
            }
            val code = number(exit) ?: -1
            if (code != 0) {
                val log = runCatching { err.readText().trim() }.getOrDefault("")
                Log.e(TAG, "$code: $log")
                throw FfmpegException(code, log)
            }
            out.readText()
        } finally {
            if (!exit.exists()) {
                // İptal, program daha başlarken geldiyse numarası henüz yazılmamış olabilir.
                script.delete()
                var tries = 0
                while (number(wrapper) != null && number(pid) == null && tries++ < 20) Thread.sleep(25)
                listOfNotNull(number(pid), number(wrapper)).forEach { Process.sendSignal(it, Process.SIGNAL_KILL) }
            }
            listOf(script, out, err, pid, wrapper, exit).forEach { it.delete() }
        }
    }

    private fun tail(f: File): String = runCatching {
        RandomAccessFile(f, "r").use { r ->
            val n = minOf(r.length(), 2048L).toInt()
            r.seek(r.length() - n)
            ByteArray(n).also(r::readFully).decodeToString()
        }
    }.getOrDefault("")

    private fun quote(s: String) = "'" + s.replace("'", "'\\''") + "'"
}
