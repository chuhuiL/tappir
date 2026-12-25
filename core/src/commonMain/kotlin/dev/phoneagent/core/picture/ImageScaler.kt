package dev.phoneagent.core.picture

/** Longest side becomes at most [maxSide]; smaller pictures are only re-encoded. [quality] is 1..100. */
expect fun downscaleToJpeg(image: ByteArray, maxSide: Int, quality: Int): ByteArray

internal fun fitWithin(width: Int, height: Int, maxSide: Int): Pair<Int, Int> {
    val longest = maxOf(width, height)
    if (longest <= maxSide) return width to height
    val scale = maxSide.toDouble() / longest
    return maxOf(1, (width * scale).toInt()) to maxOf(1, (height * scale).toInt())
}
