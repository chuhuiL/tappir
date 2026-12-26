package app.tappir.voice

import java.io.File
import java.lang.management.ManagementFactory
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.Executors
import java.util.concurrent.Future
import kotlin.test.Test

/**
 * The same code and models as on the phone, on a PC, over any number of WAV files. Does nothing unless it is asked to:
 *
 *     TAPPIR_WAVS=list.txt TAPPIR_OUT=heard.tsv ./gradlew :androidApp:fetchVoiceModels :androidApp:testDebugUnitTest -Ptappir.voice=true \
 *         -Ptappir.voice.library=<folder with sherpa-onnx-jni for this PC> --tests '*RealModelsTest' --no-configuration-cache --no-build-cache
 *
 * Without the last two switches Gradle may hand over the list of an earlier run. So the answer begins with the list, the
 * search width (TAPPIR_WIDTH, else that of the app) and the time, and has a line "heard" for every file: compare them.
 *
 * The library is in sherpa-onnx-native-lib-<system>-2.0.3.jar of the same release as the AAR. Every line of the list is a
 * duty (Name or Stop), a tab and a path. A line that starts with "+" goes on in the same running sound as the line before.
 * Every line of the answer is the path, the second in that file, and what was caught there.
 */
class RealModelsTest {
    @Test fun hearTheList() {
        val list = System.getenv("TAPPIR_WAVS")?.let(::File) ?: return
        val out = File(System.getenv("TAPPIR_OUT") ?: "${list.path}.tsv")
        // Windows has an older onnxruntime.dll of its own and would take that one.
        System.getenv("PATH").split(File.pathSeparator).map { File(it, "onnxruntime.dll") }.firstOrNull { it.exists() }?.let { System.load(it.absolutePath) }
        val folder = File("build/voice-test").apply { gather(this) }.path
        val width = System.getenv("TAPPIR_WIDTH")?.toInt()
        val engine = if (width == null) SherpaEngine(null, folder) else SherpaEngine(null, folder, width)
        val scribes = engine.scribes()
        val runs = mutableListOf<MutableList<Pair<Duty, File>>>()
        for (line in list.readLines().filter { it.isNotBlank() }) {
            val (duty, path) = line.removePrefix("+").split('\t')
            if (!line.startsWith("+")) runs += mutableListOf<Pair<Duty, File>>()
            runs.last() += Duty.valueOf(duty) to File(path)
        }
        val pool = Executors.newFixedThreadPool(System.getenv("TAPPIR_THREADS")?.toInt() ?: 4)
        val spotters = ThreadLocal<Spotter>()
        val cpu = ManagementFactory.getOperatingSystemMXBean() as com.sun.management.OperatingSystemMXBean
        val before = cpu.processCpuTime
        val answers: List<Future<Pair<List<String>, Double>>> = runs.map { run -> pool.submit<Pair<List<String>, Double>> { hear(run, spotters.get()?.apply { forget() } ?: engine.spotter().also(spotters::set), scribes) } }
        var seconds = 0.0
        out.printWriter().use { w -> w.println("list ${list.path}\twidth ${width ?: "of the app"}\t${java.time.LocalDateTime.now()}"); for (a in answers) a.get().let { (lines, s) -> lines.forEach(w::println); seconds += s } }
        pool.shutdown()
        println("%.1f hours of sound, %.0f seconds of computing".format(seconds / 3600, (cpu.processCpuTime - before) / 1e9))
    }

    private fun hear(run: List<Pair<Duty, File>>, spotter: Spotter, scribes: Scribes): Pair<List<String>, Double> {
        val listener = Listener(spotter) { scribes.start() }
        val lines = mutableListOf<String>()
        var blocks = 0
        for ((duty, file) in run) {
            val sound = samples(file)
            for (at in 0 until sound.size / BLOCK) {
                val caught = listener.hear(FloatArray(BLOCK) { sound[at * BLOCK + it] / 32768f }, Order(0, duty))
                if (caught != null && caught !is Caught.Words) lines += "${file.path}\t${(at + 1) / 10f}\t$caught"
            }
            blocks += sound.size / BLOCK
            lines += "${file.path}\t${sound.size / RATE}\theard"
        }
        listener.close()
        return lines to blocks / 10.0
    }

    /** The models of the build and our own words, in one folder as in the APK. */
    private fun gather(folder: File) {
        for (from in listOf("build/voice/models/voice", "src/voice/assets/voice")) File(from).copyRecursively(folder, overwrite = true)
    }

    /** 16 kHz, one channel, 16 bit, with the usual header of 44 bytes. */
    private fun samples(file: File): ShortArray {
        val all = ByteBuffer.wrap(file.readBytes()).order(ByteOrder.LITTLE_ENDIAN)
        require(all.getInt(24) == RATE && all.getShort(22).toInt() == 1 && all.getShort(34).toInt() == 16) { "$file is not 16 kHz, mono, 16 bit" }
        return ShortArray((all.limit() - 44) / 2) { all.getShort(44 + 2 * it) }
    }
}
