import java.net.URI
import java.security.MessageDigest
import javax.inject.Inject
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.androidApplication)
    alias(libs.plugins.composeCompiler)
}

/**
 * Listening needs an engine and two models, 205 MB together. They are not in git: `-Ptappir.voice=true` fetches them once,
 * checks them and puts them into the APK. Without it the app has no microphone permission and shows nothing about voice.
 */
val withVoice = providers.gradleProperty("tappir.voice").map { it.toBoolean() }.getOrElse(false)
fun FetchVoice.common() {
    cache = gradle.gradleUserHomeDir.resolve("caches/tappir-voice")
    offline = gradle.startParameter.isOffline
}
/** 40 MB. Enough to compile and test the voice code, which is all that the checks on GitHub need. */
val fetchVoiceEngine = tasks.register<FetchVoiceEngine>("fetchVoiceEngine") {
    common()
    engine = layout.buildDirectory.file("voice/sherpa-onnx.aar")
}
/** 167 MB more. Only an APK needs them. */
val fetchVoiceModels = tasks.register<FetchVoiceModels>("fetchVoiceModels") {
    common()
    models = layout.buildDirectory.dir("voice/models")
}

android {
    namespace = "app.tappir"
    compileSdk { version = release(37) { minorApiLevel = 1 } }

    defaultConfig {
        applicationId = "app.tappir"
        minSdk = 30
        targetSdk = 36
        versionCode = 1
        versionName = "0.1"
    }
    buildFeatures { compose = true }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    lint {
        // A text that exists in one language only is a bug here.
        error += listOf("MissingTranslation", "ExtraTranslation")
        disable += "UseKtx"
    }
    // Lets plain unit tests pass over android.util.Log.
    testOptions { unitTests.isReturnDefaultValues = true }
    // Only for RealModelsTest, see there.
    providers.gradleProperty("tappir.voice.library").orNull?.let { folder ->
        testOptions.unitTests.all {
            it.jvmArgs("-Djava.library.path=$folder", "-Xmx3g")
            it.environment("PATH", "$folder${File.pathSeparator}${System.getenv("PATH")}")
            it.testLogging.showStandardStreams = true
            it.outputs.upToDateWhen { false }
        }
    }
    // The language can be changed in the app, so every install needs all of them.
    bundle { language { enableSplit = false } }

    if (withVoice) {
        // Phones have arm64. The emulator on a PC needs x86_64, but only in debug builds.
        buildTypes {
            debug { ndk.abiFilters += listOf("arm64-v8a", "x86_64") }
            release { ndk.abiFilters += "arm64-v8a" }
        }
        packaging { jniLibs.useLegacyPackaging = true } // Compressed in the APK: 15 MB less to download.
        // The big models are read in one piece; stored as they are, that needs no second copy in memory.
        androidResources { noCompress += "onnx" }
        sourceSets["main"].assets.directories += "src/voice/assets"
        sourceSets["test"].kotlin.directories += "src/voiceTest/kotlin"
    }
    sourceSets["main"].kotlin.directories += if (withVoice) "src/voice/kotlin" else "src/novoice/kotlin"
}

kotlin { compilerOptions { jvmTarget.set(JvmTarget.JVM_17) } }

dependencies {
    implementation(project(":ui"))
    implementation(libs.androidx.activity.compose)

    if (withVoice) implementation(files(fetchVoiceEngine.map { it.engine }))

    testImplementation("org.jetbrains.kotlin:kotlin-test-junit:${libs.versions.kotlin.get()}")
    testImplementation(libs.coroutines.test)
}

if (withVoice) androidComponents.onVariants { variant ->
    variant.sources.assets!!.addGeneratedSourceDirectory(fetchVoiceModels) { it.models }
    // The microphone and its service exist only in an app that can listen.
    variant.sources.manifests.addStaticManifestFile("src/voice/AndroidManifest.xml")
}

/** A file from the internet, and what we need out of it. Everything is pinned by its SHA-256. */
class Fetched(val url: String, val sha256: String, val files: List<Wanted> = emptyList())

/** [from]: where it lies in the archive. [to]: its name in the APK. */
class Wanted(val from: String, val to: String, val sha256: String)

abstract class FetchVoiceEngine @Inject constructor(archives: ArchiveOperations) : FetchVoice(archives) {
    @get:OutputFile abstract val engine: RegularFileProperty

    // Apache-2.0, with ONNX Runtime (MIT) inside. Versions before 2.0 contained GPL code: never go back.
    private val library = Fetched("$releases/v2.0.3/sherpa-onnx-static-link-onnxruntime-2.0.3.aar", "7744a3a8f08f017d59c2d8ed8d9b700345561f5abe9f4e06dc6eaef3a0b977b4")

    @TaskAction fun fetch() {
        kept(library.sha256) { download(library, it) }.copyTo(engine.get().asFile, overwrite = true)
    }
}

abstract class FetchVoiceModels @Inject constructor(archives: ArchiveOperations) : FetchVoice(archives) {
    @get:OutputDirectory abstract val models: DirectoryProperty

    private val packs = listOf(
        // Waits for the wake word. Origin: modelscope.cn/models/pkufool/icefall-kws-zipformer-zh-en-3M-2025-12-20, Apache-2.0
        Fetched(
            "$releases/kws-models/sherpa-onnx-kws-zipformer-zh-en-3M-2025-12-20.tar.bz2", "68447f4fbc67e70eee3a93961f36e81e98f47aef73ce7e7ca00885c6cd3616a6",
            listOf(
                Wanted("encoder-epoch-13-avg-2-chunk-16-left-64.int8.onnx", "voice/wake/encoder.onnx", "408bbd740838c42d5bf6d1c5b80b3c88b616c7860b92d980328b5b068c76ae48"),
                Wanted("decoder-epoch-13-avg-2-chunk-16-left-64.onnx", "voice/wake/decoder.onnx", "63a22dd60f40fff082ac3e09afa507f6787da36df76ded2fbe145fa233e22c21"),
                Wanted("joiner-epoch-13-avg-2-chunk-16-left-64.int8.onnx", "voice/wake/joiner.onnx", "190d4067b4cc20b72a42a1916e69d92052000fb7051a427ebb1bc72a69207dc1"),
                Wanted("tokens.txt", "voice/wake/tokens.txt", "2d3f32311f9b692b964da3c90e830258d3e78e013cb0c992dbfb15cd5a1a71b0"),
            ),
        ),
        // Writes the sentence down. Origin: huggingface.co/GilgameshWind/X-ASR-zh-en, Apache-2.0
        Fetched(
            "$releases/asr-models/sherpa-onnx-x-asr-480ms-streaming-zipformer-transducer-zh-en-punct-int8-2026-06-05.tar.bz2", "fa5f63d618e5a01526e275a358bb7772e403f84808a4769fba52cffd8160bf74",
            listOf(
                Wanted("encoder.int8.onnx", "voice/words/encoder.onnx", "908596dcc137a73b95be908ca55e88caa1b3dbbe8027c171615f4b0609c5eb1e"),
                Wanted("decoder.onnx", "voice/words/decoder.onnx", "a1cbc9eac2d5e3fb6617a218c67ad6daaa7f4e0fd225f08b2c22ab0413c8c257"),
                Wanted("joiner.int8.onnx", "voice/words/joiner.onnx", "aedb7fa697b2ab43f20499826fff7c997eea7d67db77be97769aeeeb726e63b3"),
                Wanted("tokens.txt", "voice/words/tokens.txt", "b818a60878b9aae978cbb8ad594acbd403d76d1af2e31ef4197c84e2dbdba27c"),
            ),
        ),
    )

    @TaskAction fun fetch() {
        for (pack in packs) for (file in pack.files) {
            val here = kept(file.sha256) { unpack(pack) }
            here.copyTo(models.get().asFile.resolve(file.to), overwrite = true)
        }
    }
}

abstract class FetchVoice(private val archives: ArchiveOperations) : DefaultTask() {
    @get:Internal abstract val cache: DirectoryProperty
    @get:Internal abstract val offline: Property<Boolean>

    @get:Internal protected val releases = "https://github.com/k2-fsa/sherpa-onnx/releases/download"

    /** The file with this hash. Named by it, so anyone without a way to GitHub can also put it there by hand. */
    protected fun kept(sha256: String, make: (File) -> Unit): File {
        val file = cache.get().asFile.resolve(sha256)
        if (!file.exists()) {
            file.parentFile.mkdirs()
            make(file)
        }
        check(hash(file) == sha256) { "$file is damaged. Delete it and build again." }
        return file
    }

    protected fun unpack(pack: Fetched) {
        val archive = cache.get().asFile.resolve("${pack.sha256}.part")
        download(pack, archive)
        val tree = archives.tarTree(archives.bzip2(archive))
        for (file in pack.files) tree.single { it.name == file.from }.copyTo(cache.get().asFile.resolve(file.sha256), overwrite = true)
        archive.delete()
    }

    protected fun download(what: Fetched, to: File) {
        check(!offline.get()) { "Voice needs ${what.url}, and Gradle is offline. Build with -Ptappir.voice=false, or go online once." }
        logger.lifecycle("Fetching ${what.url}")
        val part = to.resolveSibling(to.name + ".tmp")
        URI(what.url).toURL().openStream().use { from -> part.outputStream().use { from.copyTo(it) } }
        val found = hash(part)
        if (found != what.sha256) {
            part.delete()
            error("${what.url} is not the file it was: expected ${what.sha256}, found $found")
        }
        part.copyTo(to, overwrite = true)
        part.delete()
    }

    private fun hash(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { from ->
            val buffer = ByteArray(1 shl 16)
            while (true) digest.update(buffer, 0, from.read(buffer).also { if (it < 0) return digest.digest().joinToString("") { b -> "%02x".format(b) } })
        }
    }
}
