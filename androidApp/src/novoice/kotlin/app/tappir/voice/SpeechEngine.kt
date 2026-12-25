package app.tappir.voice

import android.content.Context

/** This build was made without the voice models, see build.gradle.kts. The app then does not offer to listen. */
@Suppress("UNUSED_PARAMETER")
fun speechEngine(app: Context): Engine? = null
