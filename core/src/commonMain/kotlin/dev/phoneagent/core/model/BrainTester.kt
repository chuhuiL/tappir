package dev.phoneagent.core.model

import dev.phoneagent.core.contract.BrainFailure
import dev.phoneagent.core.contract.BrainFailure.Kind
import dev.phoneagent.core.contract.BrainSetup
import dev.phoneagent.core.contract.Lang
import io.ktor.client.HttpClient
import kotlin.io.encoding.Base64

/**
 * Finds out with one small request whether a brain can be used: key, credit, model name, tools and pictures.
 * The model has to read a number from a picture, because some services drop pictures without a word.
 */
class BrainTester(private val http: HttpClient, private val lang: () -> Lang) {
    /** Null means that everything works. */
    suspend fun test(setup: BrainSetup, key: String?): BrainFailure? {
        val lang = lang()
        val picture = if (setup.strong && setup.seesPictures) SentPicture(Base64.decode(PICTURE), 256, 128) else null
        val question = if (picture != null) "Read the number in the picture." else "The number is $NUMBER."
        val how = if (setup.strong) "Then call answer with it." else "Repeat it and write nothing else."
        val reply = try {
            Caller(setup, key, http).call(
                ModelRequest(
                    rules = "This is a short connection test.", brief = "$question $how", picture = picture,
                    tool = if (setup.strong) ANSWER else null, maxTokens = 2_000,
                ),
                lang,
            )
        } catch (e: BrainFailure) {
            return e
        }
        val called = reply.calls.firstOrNull { it.name == ANSWER.name }
        val right = NUMBER in (called?.arguments ?: reply.text).filter { it.isDigit() }
        return when {
            reply.end == End.Refused -> declined(lang, reply.text, key)
            right && (called != null || !setup.strong) -> null
            reply.end == End.OutOfRoom -> BrainFailure(Kind.BadAnswer, lang.say(
                "模型想得太久，没有答完。换一个模型，或者让它少想一点。", "The model thought for too long and didn't finish. Choose another one or let it think less.",
            ))
            setup.strong && called == null -> BrainFailure(Kind.Other, lang.say(
                "模型能回答，但不会用工具。换一个模型，或者把它设成小模型。", "The model answers but doesn't use tools. Choose another one, or set it up as a small one.",
            ))
            picture != null -> BrainFailure(Kind.NoPictures, lang.say(
                "模型能回答，但没看清图里的数字。换一个模型，或者在设置里关掉图片。",
                "The model answers but couldn't read the number in the picture. Choose another one, or turn pictures off in the settings.",
            ))
            else -> BrainFailure(Kind.BadAnswer, lang.say("模型连得上，但答非所问。", "The model answers, but not what was asked."))
        }
    }

    private companion object {
        const val NUMBER = "5827"

        val ANSWER = Tool(
            "answer", "Your answer.",
            parseObject("""{"type":"object","required":["number"],"properties":{"number":{"type":"string"}}}""")!!,
        )

        /** Our own drawing: the number in black on white, 256 by 128. */
        const val PICTURE =
            "/9j/4AAQSkZJRgABAQAAAQABAAD/2wBDACgcHiMeGSgjISMtKygwPGRBPDc3PHtYXUlkkYCZlo+AjIqgtObDoKrarYqMyP/L2u71////m8H////6/+b9//j/" +
            "wAALCACAAQABAREA/8QAGgABAAMBAQEAAAAAAAAAAAAAAAQFBgIDAf/EADwQAAICAQIBBwoEBQQDAAAAAAABAgMEBRFBEhUhIjFx0RMUMlFSU2GBorEzQnLh" +
            "BiNko8E0NYKRkqHx/9oACAEBAAA/ALkAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAABvZNvsRD52wvf/RLwHO2F7/6JeA52wvf/RLwHO2F" +
            "7/6JeBM7QcW210w5Vs4wj62yFPWsSL2XLn8Yx8T5HW8ST6VZHvj4EyjJpyFvTZGXwXavkeoOLr6qI8q2yMF8WQZ61iRey8pL4qPifa9ZxJvZucP1R8CdXZC2" +
            "ClXJSi+Ke50eWRk040VK6fJTey6G/seHO2F7/wCiXgOdsL3/ANEvAc7YXv8A6JeA52wvf/RLwPfHyqcpSdM+Uo9D6GvueoAAAPk/w5dzMaADZx9FdxxfbGii" +
            "dsuyK3Mrk5NmVa7LZbvguCJGPpWVkQU1GMIvsc3tufb9JyqYOXJjNLt5D3Iddk6rFOuTjJdjRqcLI86xYW7bN9El8T7lyuhjTlRFSsS6EzK2WWXWOVknKT4s" +
            "kQ03Msjyo0S2+Oy+54XU2UT5NsHCXxPXBzJ4dylFtwfpR9aNTGSlFSi901umVX8QfgVfq/wUQAL3+H/wbv1ItgAAAfJ/hy7mY01Wm/7fR+kkgEHWd+bp7etb" +
            "/wDZm12mwqnCyqM62nGS3Wx9lJRi5SeyS3bMhY1K2corZNtpGg0SDjp6b/NJtfb/AAWB4QwqK8iV8a1y5dO/q7j3IOs1RswJya60Nmn8zNGq05t6fQ37OxJA" +
            "IGsZPkMRwi+vZ1V3cTOJNtJLds1WDjrFxYV/m7Zd5IAAAB8n+HLuZjSwo1fIophVGFbjFbLdPf7nvDXrE/5lEX+l7FjiajRlvkxbjP2ZEs4uqjdVOufoyWzM" +
            "tl4tmJa4WLo4S4NHeJn34j/ly3g+2L7D1zdUty48hLydfFJ77/M4wcCzMmtk41J9afgaauEa64wgtoxWyR9AKzXMhQxlQn1rH0r4IoIxcpKMVu29kjX49Xka" +
            "K6/ZikdgGX1LJ86y5ST6kerHuPbRcby2V5SS6lXT8+BogAAABJbxa9aKbmD+p/t/ufHoD4ZKf/D9yHl6Zfix5b2nD2o8O8hxk4yUotprpTRqdPyXlYkLH6XZ" +
            "LvJLey3ZQ6pqcb1KimKcOM2t9+4r6Me3InyaYOT47cDmyudU3CyLjJcGiVg6lbiNRb5dXGL4dxpKrIXVRsre8ZLdM6B4ZmVXiUuyfS/yx4tmYvvnkXStse8p" +
            "f+i00bAe6yrV0fkT+5dAEHV8nzfDcYvr2dVf5M2anTsbzXEhBrrvrS7ySAAAAADmyMZVyjP0Wmn3GONBoG/mc/V5R/ZHetXurC5MXs7HyX3cTP1wdlsK12ya" +
            "S+ZrMeivGpjXWtkuPrfrOcrFqyq3C2PdLijLXVum6dcu2LaLrQLHKi2t9kJJr5//AAtTwy8uvEq5dj6fyx4tmZysmzKudlj6eC4JFhpmlu1q7IW1fbGL/N+x" +
            "e9nYADMapk+c5kmnvCHVj4nej43l8tSkupX1n38DSAAAAA4utjTVOyW/Jit3sQ46xhvtnKPfFnT1fCS/Fb7ovwK/P1jy1cqseLjGXQ5Pt2KqMXOSjFNtvZJG" +
            "qwMfzXEhW/S7Zd5E12pzxITS35EunuZQ1zddkZx7YtNfI0tGp4t0E3ZGuXGM3tsfbtSxaYN+VjN8FB77mbutd107Zds22XmhUuvGnZJbeUfR3Im5eTHFx5Wy" +
            "Te3YlxZmMnIsyrXZa92+xcEhjW102qdtPlUuyPK2X2LTn/8Apv7n7Dn/APpv7n7E7T87z6M35PkclpelvuSyHquT5thy5L2nPqx8TMGo0zG82w4pracutIlg" +
            "AAAA8cyErcS2EFvKUWkjNywMuPbj2fJbnKwspv8A09v/AIMkU6Rl2PrQVa9cmXGFptWJ1vTs9p8O4mHycYzi4yScWtmnxKTK0SyMnLGalH2W9miDLAy4vZ49" +
            "nyjv9hDT8ub2WPZ81t9ywxNEfKUsqS29iL7e9l1FKMVGKSS6EkRNUosyMN11R5Ut09t9ik5pzfcfXHxHNOb7j64+I5pzfcfXHxHNOb7j64+Ja6Pi3YsLVdDk" +
            "uTW3Sn9ixKbVMTNy8neFW9cVtHrLp+PaeWFpN6yoSyK+TXF7vrJ7/AvgAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA" +
            "AAAAAAAAAAAAAAAAAAD/2Q=="
    }
}
