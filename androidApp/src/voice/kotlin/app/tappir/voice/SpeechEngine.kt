package app.tappir.voice

import android.content.Context
import android.content.res.AssetManager
import com.k2fsa.sherpa.onnx.FeatureConfig
import com.k2fsa.sherpa.onnx.KeywordSpotter
import com.k2fsa.sherpa.onnx.KeywordSpotterConfig
import com.k2fsa.sherpa.onnx.OnlineModelConfig
import com.k2fsa.sherpa.onnx.OnlineRecognizer
import com.k2fsa.sherpa.onnx.OnlineRecognizerConfig
import com.k2fsa.sherpa.onnx.OnlineStream
import com.k2fsa.sherpa.onnx.OnlineTransducerModelConfig

fun speechEngine(app: Context): Engine? = SherpaEngine(app.assets)

/** How many guesses the search keeps at once. More of them hear a soft voice better and are fooled more often. */
private const val WIDTH = 8

/**
 * sherpa-onnx with two models out of the APK; build.gradle.kts says which. Everything is computed on this phone.
 * The library ends the process when a file is missing or broken, so nothing in here may come from outside the APK.
 *
 * assets/voice/wake/keywords.txt has one word per line: its sounds from tokens.txt, ":" how much the search favours it,
 * "#" how sure the model must be, and "@" which [Word] it is. Several lines are different ways to say the same.
 */
class SherpaEngine(private val assets: AssetManager?, private val folder: String = "voice", private val width: Int = WIDTH) : Engine {
    override fun spotter(): Spotter {
        val config = KeywordSpotterConfig(
            featConfig = FeatureConfig(RATE, 80, 0f),
            modelConfig = model("wake", threads = 1),
            maxActivePaths = width,
            keywordsFile = "$folder/wake/keywords.txt",
            numTrailingBlanks = 1,
        )
        return object : Spotter {
            private val model = KeywordSpotter(assets, config)
            private var stream = model.createStream()

            override fun hear(sound: FloatArray): Word? {
                stream.acceptWaveform(sound, RATE)
                var word: Word? = null
                while (model.isReady(stream)) {
                    model.decode(stream)
                    val name = model.getResult(stream).keyword
                    if (name.isNotEmpty()) {
                        word = Word.entries.firstOrNull { it.name == name }
                        model.reset(stream)
                    }
                }
                return word
            }

            override fun forget() {
                stream.release()
                stream = model.createStream()
            }

            override fun close() {
                stream.release()
                model.release()
            }
        }
    }

    override fun scribes(): Scribes {
        val model = OnlineRecognizer(assets, OnlineRecognizerConfig(featConfig = FeatureConfig(RATE, 80, 0f), modelConfig = model("words", threads = 2), enableEndpoint = false))
        return object : Scribes {
            override fun start(): Scribe = SherpaScribe(model, model.createStream())
            override fun close() = model.release()
        }
    }

    private fun model(name: String, threads: Int) = OnlineModelConfig(
        transducer = OnlineTransducerModelConfig("$folder/$name/encoder.onnx", "$folder/$name/decoder.onnx", "$folder/$name/joiner.onnx"),
        tokens = "$folder/$name/tokens.txt",
        numThreads = threads,
        modelType = "zipformer2",
    )
}

private class SherpaScribe(private val model: OnlineRecognizer, private val stream: OnlineStream) : Scribe {
    private var written = Written("")

    override fun hear(sound: FloatArray): Written {
        stream.acceptWaveform(sound, RATE)
        return read()
    }

    override fun end(): Written {
        // The model writes a word only when it has heard what comes after it.
        stream.acceptWaveform(FloatArray(RATE / 2), RATE)
        stream.inputFinished()
        return read()
    }

    private fun read(): Written {
        if (!model.isReady(stream)) return written
        while (model.isReady(stream)) model.decode(stream)
        written = model.getResult(stream).run { Written(text, tokens.asList(), timestamps.asList()) }
        return written
    }

    override fun close() = stream.release()
}
